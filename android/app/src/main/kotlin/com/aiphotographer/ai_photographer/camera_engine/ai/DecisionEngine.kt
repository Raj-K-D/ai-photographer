package com.aiphotographer.ai_photographer.camera_engine.ai

import com.aiphotographer.ai_photographer.camera_engine.bridge.AiTelemetryDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeHdrMode
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.HdrBackendTier
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingSystem
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode
import com.aiphotographer.ai_photographer.camera_engine.gpu.ProcessingUniforms
import kotlin.math.abs

data class FrameColorStats(
    val avgLuma: Double = 0.5,
    val p05: Double = 0.1,
    val p50: Double = 0.5,
    val p95: Double = 0.85,
    val rMean: Double = 0.5,
    val gMean: Double = 0.5,
    val bMean: Double = 0.5,
) {
    val dynamicRangeSpread: Double get() = (p95 - p05).coerceIn(0.0, 1.0)
}

data class AiDecision(
    val sceneLabel: String,
    val moodApplied: BridgeMood,
    val effectiveMood: BridgeMood,
    val hdrRecommended: Boolean,
    val shouldUseHdr: Boolean,
    val evBiasStops: Double,
    val avgLuma: Double,
    val uniforms: ProcessingUniforms,
    val profileSystem: ProcessingSystem,
    val qualityMode: RuntimeQualityMode,
) {
    fun toTelemetryDto(): AiTelemetryDto = AiTelemetryDto(
        sceneLabel = sceneLabel,
        moodApplied = effectiveMood,
        hdrRecommended = hdrRecommended,
        evBiasStops = evBiasStops,
        avgLuma = avgLuma,
    )
}

/**
 * Single shared photography & semantic color intelligence engine for STANDARD and ADVANCED.
 */
object DecisionEngine {

    fun lutIndexForMood(mood: BridgeMood): Int = when (mood) {
        BridgeMood.AUTO, BridgeMood.NATURAL -> 0
        BridgeMood.STUDIO -> 1
        BridgeMood.COZY -> 2
        BridgeMood.BW -> 3
    }

    fun decide(
        stats: FrameColorStats,
        prefs: LookPreferencesDto,
        profile: ProcessingProfile,
    ): AiDecision {
        val luma = stats.avgLuma.coerceIn(0.0, 1.0)
        val spread = stats.dynamicRangeSpread
        val scene = when {
            luma < 0.24 -> "Low Light"
            spread > 0.64 -> "High Contrast"
            luma > 0.72 -> "Bright Scene"
            else -> "Balanced"
        }

        // Auto mood never forces warmth onto neutral daylight scenes.
        val rbDiff = stats.bMean - stats.rMean
        val effectiveMood = when (prefs.mood) {
            BridgeMood.AUTO -> when {
                luma < 0.30 && rbDiff < -0.04 -> BridgeMood.COZY
                spread > 0.72 && luma > 0.62 -> BridgeMood.STUDIO
                else -> BridgeMood.NATURAL
            }
            else -> prefs.mood
        }

        // Adaptive white balance from channel ratios (gentle correction, never forced warm).
        val wbWarmth = when {
            rbDiff > 0.04 -> ((rbDiff - 0.04) * 0.75).toFloat().coerceIn(0f, 0.32f)
            rbDiff < -0.05 -> ((rbDiff + 0.05) * 0.45).toFloat().coerceIn(-0.26f, 0f)
            else -> 0.0f
        }
        val greenCast = stats.gMean - 0.5 * (stats.rMean + stats.bMean)
        val wbTint = if (abs(greenCast) > 0.025) (-greenCast * 0.55).toFloat().coerceIn(-0.18f, 0.18f) else 0.0f

        // Scene-appropriate brightness & highlight-safe tonal shaping.
        val baseExp = when {
            stats.p50 < 0.38 -> ((0.42 - stats.p50) * 1.15).toFloat().coerceIn(0f, 0.35f)
            stats.p50 > 0.68 -> ((0.64 - stats.p50) * 0.85).toFloat().coerceIn(-0.30f, 0f)
            else -> 0.0f
        }
        val expGain = if (stats.p95 > 0.90) baseExp.coerceAtMost(0.08f) else baseExp
        val shadowLift = if (stats.p05 < 0.08) ((0.09 - stats.p05) * 2.4).toFloat().coerceIn(0.08f, 0.32f) else 0.08f
        val highlightRolloff = ((stats.p95 - 0.65) * 1.8).toFloat().coerceIn(0.20f, 0.85f)

        val (lutIdx, lutStr, contrast, sat, moodWarmth, skinProt) = when (effectiveMood) {
            BridgeMood.NATURAL, BridgeMood.AUTO -> StylePreset(0, 0.48f, 0.14f, 0.04f, 0.0f, 0.82f)
            BridgeMood.STUDIO -> StylePreset(1, 0.60f, 0.22f, 0.05f, -0.02f, 0.90f)
            BridgeMood.COZY -> StylePreset(2, 0.62f, 0.16f, 0.08f, 0.10f, 0.85f)
            BridgeMood.BW -> StylePreset(3, 0.85f, 0.26f, -1.0f, 0.0f, 0.0f)
        }

        val uniforms = ProcessingUniforms(
            lutIndex = lutIdx,
            lutStrength = lutStr,
            exposureGain = expGain,
            contrast = contrast,
            saturation = sat,
            warmth = if (effectiveMood == BridgeMood.BW) 0.0f else (wbWarmth + moodWarmth),
            tint = if (effectiveMood == BridgeMood.BW) 0.0f else wbTint,
            skinProtect = skinProt,
            highlightRolloff = highlightRolloff,
            shadowLift = shadowLift,
            bypass = if (prefs.rawPreviewBypass) 1.0f else 0.0f,
        ).clamped()

        val hdrRec = spread >= 0.58 || (luma < 0.30 && spread >= 0.42)
        val useHdr = (profile.hdrTier != HdrBackendTier.OFF) && when (prefs.hdrMode) {
            BridgeHdrMode.OFF -> false
            BridgeHdrMode.ON -> true
            BridgeHdrMode.AUTO -> hdrRec
        }
        val evBias = when {
            luma > 0.78 -> -0.3
            luma < 0.22 -> 0.3
            else -> 0.0
        }

        return AiDecision(
            sceneLabel = scene,
            moodApplied = prefs.mood,
            effectiveMood = effectiveMood,
            hdrRecommended = hdrRec,
            shouldUseHdr = useHdr,
            evBiasStops = evBias,
            avgLuma = luma,
            uniforms = uniforms,
            profileSystem = profile.system,
            qualityMode = profile.qualityMode,
        )
    }

    private data class StylePreset(
        val lutIndex: Int,
        val lutStrength: Float,
        val contrast: Float,
        val saturation: Float,
        val warmth: Float,
        val skinProtect: Float,
    )
}
