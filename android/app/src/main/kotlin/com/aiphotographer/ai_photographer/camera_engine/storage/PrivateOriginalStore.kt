package com.aiphotographer.ai_photographer.camera_engine.storage

import java.io.File

/**
 * Stores untouched original captures in an app-private directory separately from processed JPEGs.
 */
class PrivateOriginalStore(private val rootDir: File) {

    private val originalsDir: File = File(rootDir, "originals").apply { mkdirs() }
    private val processedDir: File = File(rootDir, "photos").apply { mkdirs() }

    fun saveOriginal(sourceFile: File, photoId: String): File {
        originalsDir.mkdirs()
        val dest = File(originalsDir, "${photoId}_orig.jpg")
        sourceFile.copyTo(dest, overwrite = false)
        return dest
    }

    fun processedFileFor(photoId: String): File {
        processedDir.mkdirs()
        return File(processedDir, "$photoId.jpg")
    }
}
