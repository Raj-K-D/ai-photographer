package com.aiphotographer.ai_photographer.camera_engine.storage

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.gpu.ProcessingUniforms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PrivateOriginalStoreTest {

    @Test
    fun `saveOriginal preserves untouched bytes separately from processed output`() {
        val root = createTempDirectory("orig_store_test").toFile()
        try {
            val store = PrivateOriginalStore(root)
            val rawBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0x03, 0xFF.toByte(), 0xD9.toByte())
            val capturedTmp = File(root, "tmp_capture.jpg").apply { writeBytes(rawBytes) }

            val originalFile = store.saveOriginal(capturedTmp, "photo_001")
            val processedFile = store.processedFileFor("photo_001")
            processedFile.writeBytes(byteArrayOf(9, 8, 7))

            assertTrue(originalFile.exists())
            assertNotEquals(originalFile.absolutePath, processedFile.absolutePath)
            assertArrayEquals(rawBytes, originalFile.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `metadata sidecar persists AI uniforms and mood alongside untouched original`() {
        val root = createTempDirectory("orig_meta_test").toFile()
        try {
            val store = PrivateOriginalStore(root)
            val base = ProcessingUniforms(lutIndex = 1, exposureGain = 0.15f, warmth = -0.08f, skinProtect = 0.90f)
            store.saveMetadata("photo_002", base, BridgeMood.STUDIO)

            val loaded = store.loadMetadata("photo_002")
            assertNotNull(loaded)
            assertEquals(BridgeMood.STUDIO, loaded!!.mood)
            assertEquals(1, loaded.baseUniforms.lutIndex)
            assertEquals(0.15f, loaded.baseUniforms.exposureGain, 1e-5f)
            assertEquals(0.90f, loaded.baseUniforms.skinProtect, 1e-5f)
        } finally {
            root.deleteRecursively()
        }
    }
}
