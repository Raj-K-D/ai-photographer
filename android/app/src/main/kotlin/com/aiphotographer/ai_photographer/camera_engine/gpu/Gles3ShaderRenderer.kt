package com.aiphotographer.ai_photographer.camera_engine.gpu

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.aiphotographer.ai_photographer.camera_engine.capability.DeviceCapabilityManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phase 1 pass-through GLES 3.0 renderer: probes real EGL/GPU capabilities inside the active
 * GLES3 context, draws CameraX OES frames to Flutter's SurfaceTexture, and measures GPU frame time.
 */
class Gles3ShaderRenderer(
    private val onPreviewFrameRendered: () -> Unit = {},
) {

    private val glThread = HandlerThread("AiGlRenderer").apply { start() }
    private val glHandler = Handler(glThread.looper)
    private val released = AtomicBoolean(false)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var dummySurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var outputSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var outputWidth = 1
    private var outputHeight = 1

    private var programId = 0
    private var texLoc = -1
    private var matrixLoc = -1
    private var oesTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null
    private val stMatrix = FloatArray(16)
    private val quadBuf: FloatBuffer = ByteBuffer.allocateDirect(QUAD_VERTS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(QUAD_VERTS)
        .apply { position(0) }

    @Volatile
    private var gpuFrameEmaMs: Double = 0.0
    private var renderedFrames = 0

    init {
        runSync { initEglAndShader() }
    }

    fun latestGpuFrameTimeMs(): Double = gpuFrameEmaMs

    fun attachOutputSurface(surface: Surface, width: Int, height: Int) {
        if (released.get()) return
        runSync {
            destroyOutputSurface()
            outputWidth = width.coerceAtLeast(1)
            outputHeight = height.coerceAtLeast(1)
            if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglConfig != null && surface.isValid) {
                outputSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, intArrayOf(EGL14.EGL_NONE), 0)
                if (outputSurface == EGL14.EGL_NO_SURFACE) {
                    Log.w(TAG, "eglCreateWindowSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                }
            }
        }
    }

    fun createCameraInputSurface(width: Int, height: Int): Surface {
        var result: Surface? = null
        runSync {
            destroyCameraInput()
            makeCurrent(dummySurface)
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            oesTexId = ids[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(width.coerceAtLeast(1), height.coerceAtLeast(1))
                setOnFrameAvailableListener({ renderAvailableFrame() }, glHandler)
            }
            cameraSurfaceTexture = st
            result = Surface(st).also { cameraInputSurface = it }
        }
        return requireNotNull(result) { "Failed to allocate OES camera surface" }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runSync {
            destroyCameraInput()
            destroyOutputSurface()
            if (programId != 0) {
                GLES30.glDeleteProgram(programId)
                programId = 0
            }
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (dummySurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, dummySurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
        }
        glThread.quitSafely()
    }

    private fun renderAvailableFrame() {
        if (released.get()) return
        val st = cameraSurfaceTexture ?: return
        val target = if (outputSurface != EGL14.EGL_NO_SURFACE) outputSurface else dummySurface
        makeCurrent(target)
        try {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
        } catch (t: Throwable) {
            Log.w(TAG, "updateTexImage skipped: ${t.message}")
            return
        }
        if (outputSurface == EGL14.EGL_NO_SURFACE) return

        val tStart = System.nanoTime()
        GLES30.glViewport(0, 0, outputWidth, outputHeight)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(programId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glUniform1i(texLoc, 0)
        GLES30.glUniformMatrix4fv(matrixLoc, 1, false, stMatrix, 0)

        quadBuf.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        quadBuf.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        EGL14.eglSwapBuffers(eglDisplay, outputSurface)
        val ms = (System.nanoTime() - tStart) / 1_000_000.0
        renderedFrames++
        if (renderedFrames > 2) {
            gpuFrameEmaMs = if (gpuFrameEmaMs <= 0.0) ms else (0.2 * ms + 0.8 * gpuFrameEmaMs)
            DeviceCapabilityManager.recordLiveGpuFrameTimeMs(ms)
        }
        onPreviewFrameRendered()
    }

    private fun initEglAndShader() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "EGL display unavailable" }
        val ver = IntArray(2)
        check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "EGL init failed" }
        eglDisplay = display

        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, cfgs, 0, 1, count, 0) && count[0] > 0) { "No EGLConfig" }
        val cfg = requireNotNull(cfgs[0]).also { eglConfig = it }

        val ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "GLES3 EGLContext failed" }
        eglContext = ctx

        dummySurface = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0)
        makeCurrent(dummySurface)
        DeviceCapabilityManager.probeCurrentEglGpuCapabilities()

        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERT_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAG_SHADER)
        programId = GLES30.glCreateProgram().also { p ->
            GLES30.glAttachShader(p, vs)
            GLES30.glAttachShader(p, fs)
            GLES30.glBindAttribLocation(p, 0, "aPos")
            GLES30.glBindAttribLocation(p, 1, "aTex")
            GLES30.glLinkProgram(p)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
        }
        texLoc = GLES30.glGetUniformLocation(programId, "uTex")
        matrixLoc = GLES30.glGetUniformLocation(programId, "uTexMatrix")
    }

    private fun compileShader(type: Int, src: String): Int =
        GLES30.glCreateShader(type).also { id ->
            GLES30.glShaderSource(id, src)
            GLES30.glCompileShader(id)
            val status = IntArray(1)
            GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GLES30.GL_TRUE) { "Shader compile error: ${GLES30.glGetShaderInfoLog(id)}" }
        }

    private fun makeCurrent(surface: EGLSurface) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)
        }
    }

    private fun destroyOutputSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && outputSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, dummySurface, dummySurface, eglContext)
            EGL14.eglDestroySurface(eglDisplay, outputSurface)
            outputSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun destroyCameraInput() {
        cameraInputSurface?.release()
        cameraInputSurface = null
        cameraSurfaceTexture?.release()
        cameraSurfaceTexture = null
        if (oesTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            oesTexId = 0
        }
    }

    private fun runSync(block: () -> Unit) {
        if (Thread.currentThread() === glThread) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        var err: Throwable? = null
        glHandler.post {
            try {
                block()
            } catch (t: Throwable) {
                err = t
            } finally {
                latch.countDown()
            }
        }
        latch.await(4, TimeUnit.SECONDS)
        err?.let { throw it }
    }

    companion object {
        private const val TAG = "Gles3Renderer"
        private val QUAD_VERTS = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )
        private const val VERT_SHADER = """#version 300 es
in vec2 aPos;
in vec2 aTex;
uniform mat4 uTexMatrix;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTex = (uTexMatrix * vec4(aTex, 0.0, 1.0)).xy;
}"""
        private const val FRAG_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vTex;
uniform samplerExternalOES uTex;
out vec4 fragColor;
void main() {
    fragColor = texture(uTex, vTex);
}"""
    }
}
