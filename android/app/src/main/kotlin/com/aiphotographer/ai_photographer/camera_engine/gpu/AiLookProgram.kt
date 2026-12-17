package com.aiphotographer.ai_photographer.camera_engine.gpu

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import com.aiphotographer.ai_photographer.camera_engine.capability.DeviceCapabilityManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Shared GLES 3.0 Tone x Color + Skin-Protect + 3D LUT shader program used by both
 * live preview (OES) and offscreen JPEG capture / post-capture re-editing (2D).
 */
class AiLookProgram private constructor(
    private val context: Context,
    private val programId: Int,
) {
    private val lut17TexIds = IntArray(4)
    private val lut32TexIds = IntArray(4)
    private val dummyTexId: Int = createBlackDummyTex()

    private val texLoc = GLES30.glGetUniformLocation(programId, "uTex")
    private val texMatrixLoc = GLES30.glGetUniformLocation(programId, "uTexMatrix")
    private val texelSizeLoc = GLES30.glGetUniformLocation(programId, "uTexelSize")
    private val lutTexLoc = GLES30.glGetUniformLocation(programId, "uLutTex")
    private val lutSizeLoc = GLES30.glGetUniformLocation(programId, "uLutSize")
    private val lutStrengthLoc = GLES30.glGetUniformLocation(programId, "uLutStrength")
    private val exposureLoc = GLES30.glGetUniformLocation(programId, "uExposureGain")
    private val contrastLoc = GLES30.glGetUniformLocation(programId, "uContrast")
    private val saturationLoc = GLES30.glGetUniformLocation(programId, "uSaturation")
    private val warmthLoc = GLES30.glGetUniformLocation(programId, "uWarmth")
    private val tintLoc = GLES30.glGetUniformLocation(programId, "uTint")
    private val skinProtectLoc = GLES30.glGetUniformLocation(programId, "uSkinProtect")
    private val highlightLoc = GLES30.glGetUniformLocation(programId, "uHighlightRolloff")
    private val shadowLoc = GLES30.glGetUniformLocation(programId, "uShadowLift")
    private val sharpenLoc = GLES30.glGetUniformLocation(programId, "uSharpenAmount")
    private val clarityLoc = GLES30.glGetUniformLocation(programId, "uClarity")
    private val vibranceLoc = GLES30.glGetUniformLocation(programId, "uVibrance")
    private val ditherLoc = GLES30.glGetUniformLocation(programId, "uDitherStrength")
    private val bypassLoc = GLES30.glGetUniformLocation(programId, "uBypass")

    private val quadBuf: FloatBuffer = ByteBuffer.allocateDirect(QUAD_VERTS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(QUAD_VERTS)
        .apply { position(0) }

    fun drawQuad(
        textureTarget: Int,
        textureId: Int,
        texMatrix: FloatArray,
        uniforms: ProcessingUniforms,
        preferredLutDimension: Int,
        sourceWidth: Int = 1440,
        sourceHeight: Int = 1080,
        ditherStrength: Float = 0.0f,
    ) {
        val u = uniforms.clamped()
        val (lutTex, lutDim) = resolveLut(u.lutIndex, preferredLutDimension)

        GLES30.glUseProgram(programId)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(textureTarget, textureId)
        GLES30.glUniform1i(texLoc, 0)
        GLES30.glUniformMatrix4fv(texMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniform2f(texelSizeLoc, 1f / sourceWidth.coerceAtLeast(1), 1f / sourceHeight.coerceAtLeast(1))

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lutTex)
        GLES30.glUniform1i(lutTexLoc, 1)
        GLES30.glUniform1f(lutSizeLoc, lutDim)
        GLES30.glUniform1f(lutStrengthLoc, if (lutDim > 0f) u.lutStrength else 0f)

        GLES30.glUniform1f(exposureLoc, u.exposureGain)
        GLES30.glUniform1f(contrastLoc, u.contrast)
        GLES30.glUniform1f(saturationLoc, u.saturation)
        GLES30.glUniform1f(warmthLoc, u.warmth)
        GLES30.glUniform1f(tintLoc, u.tint)
        GLES30.glUniform1f(skinProtectLoc, u.skinProtect)
        GLES30.glUniform1f(highlightLoc, u.highlightRolloff)
        GLES30.glUniform1f(shadowLoc, u.shadowLift)
        GLES30.glUniform1f(sharpenLoc, u.sharpenAmount)
        GLES30.glUniform1f(clarityLoc, u.clarity)
        GLES30.glUniform1f(vibranceLoc, u.vibrance)
        GLES30.glUniform1f(ditherLoc, ditherStrength)
        GLES30.glUniform1f(bypassLoc, u.bypass)

        quadBuf.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        quadBuf.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(textureTarget, 0)
    }

    /**
     * Benchmarks 32^3 LUT GPU sampling cost on a 512x512 offscreen FBO and records result.
     */
    fun runLut32MicroBenchmark(): Boolean {
        val lut32 = loadLut(0, 32)
        if (lut32 <= 0) {
            DeviceCapabilityManager.recordLut32BenchmarkResult(false)
            return false
        }
        lut32TexIds[0] = lut32
        val fbo = IntArray(1)
        val tex = IntArray(1)
        return try {
            GLES30.glGenTextures(1, tex, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 512, 512, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glGenFramebuffers(1, fbo, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0)
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                DeviceCapabilityManager.recordLut32BenchmarkResult(false)
                return false
            }

            GLES30.glViewport(0, 0, 512, 512)
            val prevFbo = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
            val t0 = System.nanoTime()
            repeat(6) {
                drawQuad(
                    textureTarget = GLES30.GL_TEXTURE_2D,
                    textureId = dummyTexId,
                    texMatrix = IDENTITY_MATRIX,
                    uniforms = ProcessingUniforms.DEFAULT_BALANCED,
                    preferredLutDimension = 32,
                )
            }
            GLES30.glFinish()
            val avgMs = (System.nanoTime() - t0) / 6_000_000.0
            val passed = avgMs <= 16.0
            DeviceCapabilityManager.recordLut32BenchmarkResult(passed, avgMs)
            passed
        } catch (_: Throwable) {
            DeviceCapabilityManager.recordLut32BenchmarkResult(false)
            false
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (fbo[0] != 0) GLES30.glDeleteFramebuffers(1, fbo, 0)
            if (tex[0] != 0) GLES30.glDeleteTextures(1, tex, 0)
        }
    }

    fun release() {
        val all = (lut17TexIds.filter { it > 0 } + lut32TexIds.filter { it > 0 } + dummyTexId).toIntArray()
        if (all.isNotEmpty()) GLES30.glDeleteTextures(all.size, all, 0)
        GLES30.glDeleteProgram(programId)
    }

    private fun resolveLut(lutIndex: Int, preferredDim: Int): Pair<Int, Float> {
        val idx = lutIndex.coerceIn(0, 3)
        if (preferredDim >= 32) {
            if (lut32TexIds[idx] == 0) lut32TexIds[idx] = loadLut(idx, 32)
            if (lut32TexIds[idx] > 0) return lut32TexIds[idx] to 32.0f
        }
        if (lut17TexIds[idx] == 0) lut17TexIds[idx] = loadLut(idx, 17)
        val t17 = lut17TexIds[idx]
        return if (t17 > 0) t17 to 17.0f else dummyTexId to 0.0f
    }

    private fun loadLut(idx: Int, dim: Int): Int {
        val name = LUT_NAMES[idx]
        val file = "lut_${name}_$dim.png"
        val paths = listOf("flutter_assets/assets/luts/$file", "assets/luts/$file")
        for (p in paths) {
            val bmp = runCatching { context.assets.open(p).use { BitmapFactory.decodeStream(it) } }.getOrNull() ?: continue
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            bmp.recycle()
            return ids[0]
        }
        return -1
    }

    private fun createBlackDummyTex(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val buf = ByteBuffer.allocateDirect(4).apply { put(byteArrayOf(0, 0, 0, -1)); flip() }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 1, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return ids[0]
    }

    companion object {
        private val LUT_NAMES = arrayOf("natural", "studio", "cozy", "bw")
        val IDENTITY_MATRIX = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
        private val QUAD_VERTS = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f,
        )

        fun compile(context: Context, externalOes: Boolean): AiLookProgram {
            val vertSrc = loadAsset(context, "assets/shaders/ai_look.vert")
            var fragSrc = loadAsset(context, "assets/shaders/ai_look.frag")
            if (externalOes) {
                fragSrc = fragSrc.replace("#version 300 es", "#version 300 es\n#define EXTERNAL_OES")
            }
            val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
            val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
            val prog = GLES30.glCreateProgram().also { p ->
                GLES30.glAttachShader(p, vs)
                GLES30.glAttachShader(p, fs)
                GLES30.glBindAttribLocation(p, 0, "aPos")
                GLES30.glBindAttribLocation(p, 1, "aTex")
                GLES30.glLinkProgram(p)
                GLES30.glDeleteShader(vs)
                GLES30.glDeleteShader(fs)
            }
            return AiLookProgram(context, prog)
        }

        private fun loadAsset(context: Context, relPath: String): String {
            for (candidate in listOf("flutter_assets/$relPath", relPath)) {
                val text = runCatching { context.assets.open(candidate).bufferedReader().use { it.readText() } }.getOrNull()
                if (text != null) return text
            }
            error("Missing shader asset: $relPath")
        }

        private fun compileShader(type: Int, src: String): Int =
            GLES30.glCreateShader(type).also { id ->
                GLES30.glShaderSource(id, src)
                GLES30.glCompileShader(id)
                val ok = IntArray(1)
                GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] == GLES30.GL_TRUE) { "GLSL compile error: ${GLES30.glGetShaderInfoLog(id)}" }
            }
    }
}
