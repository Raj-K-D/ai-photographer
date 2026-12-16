package com.aiphotographer.ai_photographer.camera_engine.ai

import com.aiphotographer.ai_photographer.camera_engine.bridge.AiTelemetryDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeHdrMode
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.HdrBackendTier
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingSystem
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode

data class AiDecision(
    val sceneLabel: String,
    val moodApplied: BridgeMood,
    val hdrRecommended: Boolean,
    val shouldUseHdr: Boolean,
    val evBiasStops: Double,
    val avgLuma: Double,
    val profileSystem: ProcessingSystem,
    val qualityMode: RuntimeQualityMode,
) {
    fun toTelemetryDto(): AiTelemetryDto = AiTelemetryDto(
        sceneLabel = sceneLabel,
        moodApplied = moodApplied,
        hdrRecommended = hdrRecommended,
        evBiasStops = evBiasStops,
        avgLuma = avgLuma,
    )
}

/**
 * Single shared photography decision engine used identically by both STANDARD and ADVANCED systems.
 */
object DecisionEngine {

    fun decide(
        avgLuma: Double,
        dynamicRangeSpread: Double,
        prefs: LookPreferencesDto,
        profile: ProcessingProfile,
    ): AiDecision {
        val luma = avgLuma.coerceIn(0.0, 1.0)
        val spread = dynamicRangeSpread.coerceIn(0.0, 1.0)
        val scene = when {
            luma < 0.24 -> "Low Light"
            spread > 0.62 -> "High Contrast"
            luma > 0.72 -> "Bright Scene"
            else -> "Balanced"
        }
        val hdrRec = spread >= 0.58 || (luma < 0.30 && spread >= 0.42)
        val hdrAllowed = profile.hdrTier != HdrBackendTier.OFF
        val useHdr = hdrAllowed && when (prefs.hdrMode) {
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
            hdrRecommended = hdrRec,
            shouldUseHdr = useHdr,
            evBiasStops = evBias,
            avgLuma = luma,
            profileSystem = profile.system,
            qualityMode = profile.qualityMode,
        )
    }
}
