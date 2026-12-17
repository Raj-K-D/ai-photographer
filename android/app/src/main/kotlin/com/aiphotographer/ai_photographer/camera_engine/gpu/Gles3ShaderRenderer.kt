package com.aiphotographer.ai_photographer.camera_engine.gpu

import android.content.Context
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
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.aiphotographer.ai_photographer.camera_engine.capability.DeviceCapabilityManager
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live preview GLES 3.0 renderer running the shared AiLookProgram (Tone x Color, WB, Skin-Protect, 3D LUT).
 */
class Gles3ShaderRenderer(
    private val context: Context,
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

    private var program: AiLookProgram? = null
    private var benchProgram: AiLookProgram? = null
    private var oesTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null
    private var sourceWidth = 1440
    private var sourceHeight = 1080
    private val stMatrix = FloatArray(16)

    private val uniformLock = Any()
    private val smoother = UniformSmoother(alpha = 0.20f)
    private var targetUniforms = ProcessingUniforms.DEFAULT_BALANCED
    private var lastEmaStepMs = 0L

    @Volatile
    private var activeProfile: ProcessingProfile = ProcessingProfileFactory.createDefaultStandard()

    @Volatile
    private var gpuFrameEmaMs: Double = 0.0
    private var renderedFrames = 0

    init {
        runSync { initEglAndShader() }
    }

    fun updateProcessingProfile(profile: ProcessingProfile) {
        activeProfile = profile
    }

    fun setTargetUniforms(uniforms: ProcessingUniforms, snapImmediate: Boolean = false) {
        synchronized(uniformLock) {
            targetUniforms = uniforms.clamped()
            if (snapImmediate) smoother.stepToward(targetUniforms, snapImmediate = true)
        }
    }

    fun currentUniformsSnapshot(): ProcessingUniforms = synchronized(uniformLock) { smoother.snapshot() }

    fun latestGpuFrameTimeMs(): Double = gpuFrameEmaMs

    fun attachOutputSurface(surface: Surface, width: Int, height: Int) {
        if (released.get()) return
        runSync {
            destroyOutputSurface()
            outputWidth = width.coerceAtLeast(1)
            outputHeight = height.coerceAtLeast(1)
            if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglConfig != null && surface.isValid) {
                outputSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, intArrayOf(EGL14.EGL_NONE), 0)
            }
        }
    }

    fun createCameraInputSurface(width: Int, height: Int): Surface {
        var result: Surface? = null
        runSync {
            destroyCameraInput()
            sourceWidth = width.coerceAtLeast(1)
            sourceHeight = height.coerceAtLeast(1)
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
        return requireNotNull(result)
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runSync {
            destroyCameraInput()
            destroyOutputSurface()
            program?.release()
            program = null
            benchProgram?.release()
            benchProgram = null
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

        val uniforms = synchronized(uniformLock) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastEmaStepMs >= 80L || lastEmaStepMs == 0L) {
                lastEmaStepMs = now
                smoother.stepToward(targetUniforms)
            } else {
                smoother.snapshot().copy(bypass = targetUniforms.bypass)
            }
        }

        val profile = activeProfile
        val effectiveUniforms = if (profile.qualityMode == RuntimeQualityMode.SAFE) {
            uniforms.copy(lutStrength = 0.0f)
        } else {
            uniforms
        }

        val tStart = System.nanoTime()
        GLES30.glViewport(0, 0, outputWidth, outputHeight)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        program?.drawQuad(
            textureTarget = GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            textureId = oesTexId,
            texMatrix = stMatrix,
            uniforms = effectiveUniforms,
            preferredLutDimension = profile.lutDimension,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
        )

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

        val gpuCaps = DeviceCapabilityManager.probeCurrentEglGpuCapabilities()
        program = AiLookProgram.compile(context, externalOes = true)
        if (gpuCaps.maxTextureSize >= 4096) {
            benchProgram = AiLookProgram.compile(context, externalOes = false).also { bp ->
                val passed = bp.runLut32MicroBenchmark()
                Log.i(TAG, "LUT32_BENCHMARK passed=$passed")
                bp.release()
            }
            benchProgram = null
        }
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
    }
}
