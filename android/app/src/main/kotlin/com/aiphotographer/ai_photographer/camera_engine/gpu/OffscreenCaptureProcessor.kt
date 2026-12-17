package com.aiphotographer.ai_photographer.camera_engine.gpu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import androidx.exifinterface.media.ExifInterface
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.storage.PrivateOriginalStore
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class CaptureProcessResult(
    val photoId: String,
    val processedPath: String,
    val originalPath: String,
    val width: Int,
    val height: Int,
)

/**
 * Renders captured and post-capture re-edited JPEGs through the exact same GLES 3.0 AiLookProgram
 * used for live preview, while preserving untouched originals and EXIF metadata.
 */
object OffscreenCaptureProcessor {

    private const val TILE_SIZE = 2048
    private const val JPEG_QUALITY = 96

    private val EXIF_TAGS = arrayOf(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
    )

    fun processCapture(
        context: Context,
        store: PrivateOriginalStore,
        tempCaptureFile: File,
        photoId: String,
        uniforms: ProcessingUniforms,
        mood: BridgeMood,
        profile: ProcessingProfile,
    ): CaptureProcessResult {
        val originalFile = store.saveOriginal(tempCaptureFile, photoId)
        val processedFile = store.processedFileFor(photoId)
        store.saveMetadata(photoId, uniforms, mood)
        renderJpeg(context, originalFile, processedFile, uniforms, profile)
        return buildResult(photoId, processedFile, originalFile)
    }

    fun reprocessFromOriginal(
        context: Context,
        store: PrivateOriginalStore,
        photoId: String,
        editedUniforms: ProcessingUniforms,
        profile: ProcessingProfile,
    ): CaptureProcessResult {
        val originalFile = store.originalFileFor(photoId)
        check(originalFile.exists()) { "Original missing for $photoId" }
        val processedFile = store.processedFileFor(photoId)
        renderJpeg(context, originalFile, processedFile, editedUniforms, profile)
        return buildResult(photoId, processedFile, originalFile)
    }

    private fun buildResult(photoId: String, processed: File, original: File): CaptureProcessResult {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(processed.absolutePath, bounds)
        return CaptureProcessResult(
            photoId = photoId,
            processedPath = processed.absolutePath,
            originalPath = original.absolutePath,
            width = bounds.outWidth.coerceAtLeast(0),
            height = bounds.outHeight.coerceAtLeast(0),
        )
    }

    private fun renderJpeg(
        context: Context,
        sourceFile: File,
        outputFile: File,
        uniforms: ProcessingUniforms,
        profile: ProcessingProfile,
    ) {
        if (uniforms.bypass >= 0.5f) {
            sourceFile.copyTo(outputFile, overwrite = true)
            return
        }
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val srcBmp = BitmapFactory.decodeFile(sourceFile.absolutePath, opts)
            ?: error("Unable to decode JPEG ${sourceFile.name}")
        val outBmp = Bitmap.createBitmap(srcBmp.width, srcBmp.height, Bitmap.Config.ARGB_8888)
        try {
            renderBitmapTiles(context, srcBmp, outBmp, uniforms, profile)
            FileOutputStream(outputFile).use { out ->
                outBmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            copyExif(sourceFile, outputFile)
        } finally {
            if (!srcBmp.isRecycled) srcBmp.recycle()
            if (!outBmp.isRecycled) outBmp.recycle()
        }
    }

    private fun renderBitmapTiles(
        context: Context,
        srcBmp: Bitmap,
        outBmp: Bitmap,
        uniforms: ProcessingUniforms,
        profile: ProcessingProfile,
    ) {
        val totalW = srcBmp.width
        val totalH = srcBmp.height
        val tileMaxW = min(TILE_SIZE, totalW)
        val tileMaxH = min(TILE_SIZE, totalH)

        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
        var program: AiLookProgram? = null
        val srcTex = IntArray(1)
        val fboIds = IntArray(1)
        val fboTexIds = IntArray(1)

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, ver, 0, ver, 1)) { "EGL init failed" }
            val cfgAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
            )
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val cnt = IntArray(1)
            check(EGL14.eglChooseConfig(display, cfgAttribs, 0, cfgs, 0, 1, cnt, 0) && cnt[0] > 0) { "No EGLConfig" }
            val cfg = requireNotNull(cfgs[0])
            eglContext = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            pbuffer = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, tileMaxW, EGL14.EGL_HEIGHT, tileMaxH, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, eglContext)) { "eglMakeCurrent failed" }

            val maxTexArr = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            val maxTex = maxTexArr[0].coerceAtLeast(2048)
            val uploadBmp = if (totalW > maxTex || totalH > maxTex) {
                val scale = min(maxTex.toFloat() / totalW, maxTex.toFloat() / totalH)
                Bitmap.createScaledBitmap(srcBmp, (totalW * scale).toInt().coerceAtLeast(1), (totalH * scale).toInt().coerceAtLeast(1), true)
            } else {
                srcBmp
            }
            val uploadW = uploadBmp.width
            val uploadH = uploadBmp.height

            program = AiLookProgram.compile(context, externalOes = false)
            GLES30.glGenTextures(1, srcTex, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex[0])
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, uploadBmp, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            if (uploadBmp !== srcBmp && !uploadBmp.isRecycled) uploadBmp.recycle()

            GLES30.glGenTextures(1, fboTexIds, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboTexIds[0])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, tileMaxW, tileMaxH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glGenFramebuffers(1, fboIds, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboIds[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, fboTexIds[0], 0)

            val texMatrix = FloatArray(16)
            val canvas = Canvas(outBmp)
            val dither = if (profile.enableDithering) 0.35f else 0.0f
            val pixelBuf = ByteBuffer.allocateDirect(tileMaxW * tileMaxH * 4).order(ByteOrder.nativeOrder())

            var y = 0
            while (y < totalH) {
                val tileH = min(TILE_SIZE, totalH - y)
                var x = 0
                while (x < totalW) {
                    val tileW = min(TILE_SIZE, totalW - x)
                    Matrix.setIdentityM(texMatrix, 0)
                    Matrix.translateM(texMatrix, 0, x.toFloat() / totalW, y.toFloat() / totalH, 0f)
                    Matrix.scaleM(texMatrix, 0, tileW.toFloat() / totalW, tileH.toFloat() / totalH, 1f)

                    GLES30.glViewport(0, 0, tileW, tileH)
                    program.drawQuad(
                        textureTarget = GLES30.GL_TEXTURE_2D,
                        textureId = srcTex[0],
                        texMatrix = texMatrix,
                        uniforms = uniforms,
                        preferredLutDimension = profile.lutDimension,
                        sourceWidth = uploadW,
                        sourceHeight = uploadH,
                        ditherStrength = dither,
                    )

                    pixelBuf.position(0)
                    pixelBuf.limit(tileW * tileH * 4)
                    GLES30.glReadPixels(0, 0, tileW, tileH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuf)
                    pixelBuf.position(0)
                    val tileBmp = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
                    tileBmp.copyPixelsFromBuffer(pixelBuf)
                    canvas.drawBitmap(tileBmp, x.toFloat(), y.toFloat(), null)
                    tileBmp.recycle()
                    x += tileW
                }
                y += tileH
            }
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (fboIds[0] != 0) GLES30.glDeleteFramebuffers(1, fboIds, 0)
            if (fboTexIds[0] != 0) GLES30.glDeleteTextures(1, fboTexIds, 0)
            if (srcTex[0] != 0) GLES30.glDeleteTextures(1, srcTex, 0)
            program?.release()
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun copyExif(src: File, dst: File) {
        runCatching {
            val s = ExifInterface(src.absolutePath)
            val d = ExifInterface(dst.absolutePath)
            EXIF_TAGS.forEach { tag -> s.getAttribute(tag)?.let { d.setAttribute(tag, it) } }
            d.saveAttributes()
        }
    }
}
