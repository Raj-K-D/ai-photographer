package com.aiphotographer.ai_photographer.camera_engine.ai

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared Layer 1 coordinator across STANDARD and ADVANCED profiles.
 * Combines fast RGBA frame statistics with non-blocking ML Kit Face Detection & Image Labeling
 * gated by ProcessingProfile.aiCadence.
 */
class AiBrainCoordinator {

    @Volatile
    var activeProfile: ProcessingProfile = ProcessingProfileFactory.createDefaultStandard()
        private set

    @Volatile
    var lastDecision: AiDecision? = null
        private set

    @Volatile
    var lastPrimaryFaceCenter: Pair<Float, Float>? = null
        private set

    @Volatile
    private var latestFacesNorm: List<RectFNorm> = emptyList()

    @Volatile
    private var latestTags: Set<String> = emptySet()

    private val mlBusy = AtomicBoolean(false)
    private var lastAnalyzedAtMs: Long = 0L
    private var lastMlRanAtMs: Long = 0L
    private val lumaBins = IntArray(16)

    private val faceDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.05f)
                .build(),
        )
    }

    private val imageLabeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.55f)
                .build(),
        )
    }

    fun updateProcessingProfile(profile: ProcessingProfile) {
        activeProfile = profile
    }

    fun shouldAnalyzeFrame(nowMs: Long): Boolean {
        val fps = activeProfile.aiCadence.targetAnalysisFps.coerceAtLeast(1)
        return (nowMs - lastAnalyzedAtMs) >= (1000L / fps)
    }

    fun processFrame(
        imageProxy: ImageProxy,
        isFrontCamera: Boolean,
        prefs: LookPreferencesDto,
        nowMs: Long,
    ): AiDecision {
        val profile = activeProfile
        if (!shouldAnalyzeFrame(nowMs)) {
            lastDecision?.let { return it }
        }
        lastAnalyzedAtMs = nowMs
        val stats = sampleColorStats(imageProxy)
        val sceneCtx = buildSceneContext(imageProxy, stats)
        lastPrimaryFaceCenter = sceneCtx.primaryFaceCenter
        scheduleMlIfReady(imageProxy, isFrontCamera, profile, nowMs)
        return DecisionEngine.decide(stats, sceneCtx, prefs, profile).also { lastDecision = it }
    }

    fun close() {
        runCatching { faceDetector.close() }
        runCatching { imageLabeler.close() }
    }

    private fun scheduleMlIfReady(
        imageProxy: ImageProxy,
        isFrontCamera: Boolean,
        profile: ProcessingProfile,
        nowMs: Long,
    ) {
        if (!profile.aiCadence.enableFaceLandmarks && !profile.aiCadence.enableSceneClassifier) {
            latestFacesNorm = emptyList()
            latestTags = emptySet()
            return
        }
        val minInterval = profile.aiCadence.sceneIntervalMs.coerceAtLeast(250L)
        if ((nowMs - lastMlRanAtMs) < minInterval || !mlBusy.compareAndSet(false, true)) return
        lastMlRanAtMs = nowMs

        val uprightBmp = runCatching {
            val raw = imageProxy.toBitmap()
            val rot = imageProxy.imageInfo.rotationDegrees
            val scale = 240f / maxOf(raw.width, raw.height).coerceAtLeast(1)
            val m = Matrix().apply {
                postScale(scale, scale)
                if (rot != 0) postRotate(rot.toFloat())
                if (isFrontCamera) postScale(-1f, 1f)
            }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false).also {
                if (it !== raw) raw.recycle()
            }
        }.getOrNull()

        if (uprightBmp == null) {
            mlBusy.set(false)
            return
        }

        val input = InputImage.fromBitmap(uprightBmp, 0)
        val w = uprightBmp.width.toFloat().coerceAtLeast(1f)
        val h = uprightBmp.height.toFloat().coerceAtLeast(1f)

        val faceTask = if (profile.aiCadence.enableFaceLandmarks) {
            faceDetector.process(input)
        } else null

        if (faceTask != null) {
            faceTask.addOnSuccessListener { faces ->
                latestFacesNorm = faces.map { f ->
                    val b: Rect = f.boundingBox
                    RectFNorm(
                        left = (b.left / w).coerceIn(0f, 1f),
                        top = (b.top / h).coerceIn(0f, 1f),
                        right = (b.right / w).coerceIn(0f, 1f),
                        bottom = (b.bottom / h).coerceIn(0f, 1f),
                    )
                }
            }.addOnCompleteListener {
                runLabelerOrRelease(profile, input, uprightBmp)
            }
        } else {
            latestFacesNorm = emptyList()
            runLabelerOrRelease(profile, input, uprightBmp)
        }
    }

    private fun runLabelerOrRelease(profile: ProcessingProfile, input: InputImage, bmp: Bitmap) {
        if (!profile.aiCadence.enableSceneClassifier) {
            latestTags = emptySet()
            bmp.recycle()
            mlBusy.set(false)
            return
        }
        imageLabeler.process(input)
            .addOnSuccessListener { labels ->
                latestTags = labels.map { it.text }.toSet()
            }
            .addOnCompleteListener {
                bmp.recycle()
                mlBusy.set(false)
            }
    }

    private fun buildSceneContext(image: ImageProxy, stats: FrameColorStats): SceneAiContext {
        val faces = latestFacesNorm
        if (faces.isEmpty()) {
            return SceneAiContext(bgLuma = stats.avgLuma, sceneTags = latestTags)
        }
        val primary = faces.maxByOrNull { it.area }!!
        val center = ((primary.left + primary.right) * 0.5f) to ((primary.top + primary.bottom) * 0.5f)
        val faceLuma = sampleRegionLuma(image, primary) ?: stats.avgLuma
        return SceneAiContext(
            faceCount = faces.size,
            faceSizeNorm = primary.area,
            faceLuma = faceLuma,
            bgLuma = stats.avgLuma,
            primaryFaceCenter = center,
            sceneTags = latestTags,
        )
    }

    private fun sampleRegionLuma(image: ImageProxy, rect: RectFNorm): Double? {
        val plane = image.planes.firstOrNull() ?: return null
        val buf = plane.buffer
        val w = image.width
        val h = image.height
        val rowStride = plane.rowStride
        val pxStride = plane.pixelStride.coerceAtLeast(4)
        val x0 = (rect.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (rect.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (rect.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (rect.bottom * h).toInt().coerceIn(y0 + 1, h)
        var sum = 0.0
        var count = 0
        val stepY = ((y1 - y0) / 6).coerceAtLeast(1)
        val stepX = ((x1 - x0) / 6).coerceAtLeast(1)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val off = y * rowStride + x * pxStride
                if (off + 2 < buf.capacity()) {
                    val r = (buf.get(off).toInt() and 0xFF) / 255.0
                    val g = (buf.get(off + 1).toInt() and 0xFF) / 255.0
                    val b = (buf.get(off + 2).toInt() and 0xFF) / 255.0
                    sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                    count++
                }
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) sum / count else null
    }

    private fun sampleColorStats(image: ImageProxy): FrameColorStats {
        val plane = image.planes.firstOrNull() ?: return FrameColorStats()
        val buf = plane.buffer
        val cap = buf.capacity()
        if (cap < 4) return FrameColorStats()
        lumaBins.fill(0)

        val pixelStride = plane.pixelStride.coerceAtLeast(4)
        val totalPixels = cap / pixelStride
        val step = (totalPixels / 192).coerceAtLeast(1)
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumL = 0.0
        var count = 0
        var idx = 0
        while (idx < totalPixels && (idx * pixelStride + 2) < cap) {
            val base = idx * pixelStride
            val r = (buf.get(base).toInt() and 0xFF) / 255.0
            val g = (buf.get(base + 1).toInt() and 0xFF) / 255.0
            val b = (buf.get(base + 2).toInt() and 0xFF) / 255.0
            val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
            sumR += r
            sumG += g
            sumB += b
            sumL += luma
            lumaBins[(luma * 15.999).toInt().coerceIn(0, 15)]++
            count++
            idx += step
        }
        if (count == 0) return FrameColorStats()

        return FrameColorStats(
            avgLuma = sumL / count,
            p05 = percentile(count, 0.05),
            p50 = percentile(count, 0.50),
            p95 = percentile(count, 0.95),
            rMean = sumR / count,
            gMean = sumG / count,
            bMean = sumB / count,
        )
    }

    private fun percentile(total: Int, q: Double): Double {
        val target = (total * q).toInt().coerceIn(0, total - 1)
        var acc = 0
        for (b in 0 until 16) {
            acc += lumaBins[b]
            if (acc > target) return (b + 0.5) / 16.0
        }
        return 0.95
    }

    private data class RectFNorm(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val area: Float get() = ((right - left) * (bottom - top)).coerceIn(0f, 1f)
    }
}
