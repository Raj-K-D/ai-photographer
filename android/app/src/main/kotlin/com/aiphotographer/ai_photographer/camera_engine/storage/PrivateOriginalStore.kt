package com.aiphotographer.ai_photographer.camera_engine.storage

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.gpu.ProcessingUniforms
import java.io.File
import java.util.Properties

data class CaptureSidecarMetadata(
    val baseUniforms: ProcessingUniforms,
    val mood: BridgeMood,
)

/**
 * Stores untouched original captures and AI metadata sidecars separately from processed JPEGs.
 */
class PrivateOriginalStore(private val rootDir: File) {

    private val originalsDir: File = File(rootDir, "originals").apply { mkdirs() }
    private val processedDir: File = File(rootDir, "photos").apply { mkdirs() }
    private val metaDir: File = File(rootDir, "metadata").apply { mkdirs() }

    fun saveOriginal(sourceFile: File, photoId: String): File {
        originalsDir.mkdirs()
        val dest = originalFileFor(photoId)
        if (!dest.exists()) sourceFile.copyTo(dest, overwrite = false)
        return dest
    }

    fun originalFileFor(photoId: String): File {
        originalsDir.mkdirs()
        return File(originalsDir, "${photoId}_orig.jpg")
    }

    fun processedFileFor(photoId: String): File {
        processedDir.mkdirs()
        return File(processedDir, "$photoId.jpg")
    }

    fun saveMetadata(photoId: String, uniforms: ProcessingUniforms, mood: BridgeMood) {
        metaDir.mkdirs()
        val props = Properties().apply {
            setProperty("mood", mood.name)
            uniforms.writeToProperties(this)
        }
        File(metaDir, "$photoId.properties").outputStream().use { props.store(it, null) }
    }

    fun loadMetadata(photoId: String): CaptureSidecarMetadata? {
        val f = File(metaDir, "$photoId.properties")
        if (!f.exists()) return null
        return runCatching {
            val props = Properties().apply { f.inputStream().use { load(it) } }
            val mood = BridgeMood.valueOf(props.getProperty("mood", BridgeMood.AUTO.name))
            CaptureSidecarMetadata(ProcessingUniforms.fromProperties(props), mood)
        }.getOrNull()
    }
}
