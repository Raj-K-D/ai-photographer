package com.aiphotographer.ai_photographer.camera_engine.ai

import androidx.camera.core.ImageProxy
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory

/**
 * Shared Layer 1 coordinator across STANDARD and ADVANCED profiles.
 * Samples lightweight frame luminance and delegates all photographic decisions to DecisionEngine.
 */
class AiBrainCoordinator {

    @Volatile
    var activeProfile: ProcessingProfile = ProcessingProfileFactory.createDefaultStandard()
        private set

    @Volatile
    var lastDecision: AiDecision? = null
        private set

    private var lastAnalyzedAtMs: Long = 0L

    fun updateProcessingProfile(profile: ProcessingProfile) {
        activeProfile = profile
    }

    fun shouldAnalyzeFrame(nowMs: Long): Boolean {
        val fps = activeProfile.aiCadence.targetAnalysisFps.coerceAtLeast(1)
        val minIntervalMs = 1000L / fps
        return (nowMs - lastAnalyzedAtMs) >= minIntervalMs
    }

    fun processFrame(imageProxy: ImageProxy, prefs: LookPreferencesDto, nowMs: Long): AiDecision {
        val profile = activeProfile
        if (!shouldAnalyzeFrame(nowMs)) {
            lastDecision?.let { return it }
        }
        lastAnalyzedAtMs = nowMs
        val (avgLuma, spread) = sampleRgbaLumaStats(imageProxy)
        return DecisionEngine.decide(avgLuma, spread, prefs, profile).also { lastDecision = it }
    }

    private fun sampleRgbaLumaStats(image: ImageProxy): Pair<Double, Double> {
        val plane = image.planes.firstOrNull() ?: return 0.5 to 0.2
        val buf = plane.buffer
        val cap = buf.capacity()
        if (cap < 4) return 0.5 to 0.2
        val pixelStride = plane.pixelStride.coerceAtLeast(4)
        val totalPixels = cap / pixelStride
        val step = (totalPixels / 128).coerceAtLeast(1)
        var sum = 0.0
        var minL = 1.0
        var maxL = 0.0
        var count = 0
        var idx = 0
        while (idx < totalPixels && (idx * pixelStride + 2) < cap) {
            val base = idx * pixelStride
            val r = (buf.get(base).toInt() and 0xFF) / 255.0
            val g = (buf.get(base + 1).toInt() and 0xFF) / 255.0
            val b = (buf.get(base + 2).toInt() and 0xFF) / 255.0
            val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
            sum += luma
            if (luma < minL) minL = luma
            if (luma > maxL) maxL = luma
            count++
            idx += step
        }
        if (count == 0) return 0.5 to 0.2
        return (sum / count) to (maxL - minL).coerceIn(0.0, 1.0)
    }
}
