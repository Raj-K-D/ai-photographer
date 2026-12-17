package com.aiphotographer.ai_photographer.camera_engine.ai

import androidx.camera.core.ImageProxy
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory

/**
 * Shared Layer 1 coordinator across STANDARD and ADVANCED profiles.
 * Samples lightweight luma percentiles & RGB balance, delegating decisions to DecisionEngine.
 */
class AiBrainCoordinator {

    @Volatile
    var activeProfile: ProcessingProfile = ProcessingProfileFactory.createDefaultStandard()
        private set

    @Volatile
    var lastDecision: AiDecision? = null
        private set

    private var lastAnalyzedAtMs: Long = 0L
    private val lumaBins = IntArray(16)

    fun updateProcessingProfile(profile: ProcessingProfile) {
        activeProfile = profile
    }

    fun shouldAnalyzeFrame(nowMs: Long): Boolean {
        val fps = activeProfile.aiCadence.targetAnalysisFps.coerceAtLeast(1)
        return (nowMs - lastAnalyzedAtMs) >= (1000L / fps)
    }

    fun processFrame(imageProxy: ImageProxy, prefs: LookPreferencesDto, nowMs: Long): AiDecision {
        val profile = activeProfile
        if (!shouldAnalyzeFrame(nowMs)) {
            lastDecision?.let { return it }
        }
        lastAnalyzedAtMs = nowMs
        val stats = sampleColorStats(imageProxy)
        return DecisionEngine.decide(stats, prefs, profile).also { lastDecision = it }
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
}
