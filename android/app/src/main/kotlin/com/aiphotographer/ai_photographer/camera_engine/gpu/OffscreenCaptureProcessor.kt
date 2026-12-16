package com.aiphotographer.ai_photographer.camera_engine.gpu

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.storage.PrivateOriginalStore
import java.io.File

data class CaptureProcessResult(
    val processedPath: String,
    val originalPath: String,
    val width: Int,
    val height: Int,
)

/**
 * Phase 1 capture processor: preserves the untouched original JPEG via PrivateOriginalStore,
 * writes the processed copy (pass-through in Phase 1 before Phase A color science), and preserves EXIF.
 */
object OffscreenCaptureProcessor {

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
        store: PrivateOriginalStore,
        tempCaptureFile: File,
        photoId: String,
        @Suppress("UNUSED_PARAMETER") profile: ProcessingProfile,
    ): CaptureProcessResult {
        val originalFile = store.saveOriginal(tempCaptureFile, photoId)
        val processedFile = store.processedFileFor(photoId)
        tempCaptureFile.copyTo(processedFile, overwrite = true)
        copyExif(originalFile, processedFile)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(processedFile.absolutePath, bounds)
        return CaptureProcessResult(
            processedPath = processedFile.absolutePath,
            originalPath = originalFile.absolutePath,
            width = bounds.outWidth.coerceAtLeast(0),
            height = bounds.outHeight.coerceAtLeast(0),
        )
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
