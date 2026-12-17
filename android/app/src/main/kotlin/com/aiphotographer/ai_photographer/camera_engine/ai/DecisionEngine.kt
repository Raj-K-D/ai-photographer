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

data class SceneAiContext(
    val faceCount: Int = 0,
    val faceSizeNorm: Float = 0.0f,
    val faceLuma: Double = 0.5,
    val bgLuma: Double = 0.5,
    val primaryFaceCenter: Pair<Float, Float>? = null,
    val sceneTags: Set<String> = emptySet(),
) {
    val isPortrait: Boolean get() = faceCount > 0 || sceneTags.any { it.equals("Selfie", true) || it.equals("Person", true) }
    val isDistantPortrait: Boolean get() = faceCount > 0 && faceSizeNorm in 0.01f..0.11f
    val isBacklit: Boolean get() = faceCount > 0 && (bgLuma - faceLuma) >= 0.28 && faceLuma < 0.42
    val isNature: Boolean get() = sceneTags.any {
        it.equals("Sky", true) || it.equals("Plant", true) || it.equals("Tree", true) ||
            it.equals("Nature", true) || it.equals("Mountain", true) || it.equals("Landscape", true)
    }
    val isFood: Boolean get() = sceneTags.any { it.equals("Food", true) || it.equals("Dish", true) || it.equals("Cuisine", true) }
    val isIndoor: Boolean get() = sceneTags.any { it.equals("Room", true) || it.equals("Indoor", true) || it.equals("Furniture", true) }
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
        sceneCtx: SceneAiContext,
        prefs: LookPreferencesDto,
        profile: ProcessingProfile,
    ): AiDecision {
        val luma = stats.avgLuma.coerceIn(0.0, 1.0)
        val spread = stats.dynamicRangeSpread
        val rbDiff = stats.bMean - stats.rMean

        val scene = when {
            sceneCtx.isBacklit -> "Backlit Portrait"
            sceneCtx.isPortrait -> "Portrait"
            luma < 0.24 -> "Low Light"
            sceneCtx.isNature -> "Nature / Sky"
            sceneCtx.isFood -> "Food"
            spread > 0.64 -> "High Contrast"
            sceneCtx.isIndoor -> "Indoor"
            luma > 0.72 -> "Bright Scene"
            else -> "Balanced"
        }

        // Smart mood selection in Auto mode driven by subject + lighting + tags (never forced warm).
        val effectiveMood = when (prefs.mood) {
            BridgeMood.AUTO -> when {
                sceneCtx.isBacklit || (sceneCtx.isPortrait && luma >= 0.42) -> BridgeMood.STUDIO
                (luma < 0.30 && rbDiff < -0.04) || (sceneCtx.isFood && rbDiff < 0.0) -> BridgeMood.COZY
                sceneCtx.isNature -> BridgeMood.NATURAL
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

        // Scene & subject-aware brightness, shadow recovery, highlight roll-off, and optical clarity.
        var expGain = when {
            sceneCtx.isBacklit -> ((0.40 - sceneCtx.faceLuma) * 1.1).toFloat().coerceIn(0.10f, 0.42f)
            stats.p50 < 0.38 -> ((0.42 - stats.p50) * 1.15).toFloat().coerceIn(0f, 0.35f)
            stats.p50 > 0.68 -> ((0.64 - stats.p50) * 0.85).toFloat().coerceIn(-0.30f, 0f)
            else -> 0.0f
        }
        if (stats.p95 > 0.90 && !sceneCtx.isBacklit) expGain = expGain.coerceAtMost(0.08f)

        val shadowLift = when {
            sceneCtx.isBacklit -> 0.28f
            stats.p05 < 0.08 -> ((0.09 - stats.p05) * 2.4).toFloat().coerceIn(0.10f, 0.32f)
            else -> 0.08f
        }
        val highlightRolloff = when {
            sceneCtx.isBacklit -> 0.68f
            sceneCtx.isNature -> (((stats.p95 - 0.60) * 1.8).toFloat()).coerceIn(0.40f, 0.88f)
            else -> ((stats.p95 - 0.65) * 1.8).toFloat().coerceIn(0.22f, 0.85f)
        }

        val preset = when (effectiveMood) {
            BridgeMood.NATURAL, BridgeMood.AUTO -> StylePreset(0, 0.52f, 0.15f, 0.04f, 0.0f, 0.84f, 0.38f, 0.16f, 0.16f)
            BridgeMood.STUDIO -> StylePreset(1, 0.64f, 0.22f, 0.05f, -0.02f, 0.90f, 0.48f, 0.22f, 0.18f)
            BridgeMood.COZY -> StylePreset(2, 0.62f, 0.16f, 0.07f, 0.10f, 0.86f, 0.34f, 0.14f, 0.18f)
            BridgeMood.BW -> StylePreset(3, 0.85f, 0.28f, -1.0f, 0.0f, 0.0f, 0.45f, 0.26f, 0.0f)
        }

        val sharpen = when {
            luma < 0.22 -> (preset.sharpen * 0.52f).coerceAtMost(0.22f)
            sceneCtx.isDistantPortrait -> (preset.sharpen + 0.16f).coerceIn(0.48f, 0.68f)
            else -> preset.sharpen
        }
        val clarity = when {
            luma < 0.22 -> preset.clarity * 0.6f
            sceneCtx.isDistantPortrait -> (preset.clarity + 0.08f).coerceAtMost(0.32f)
            else -> preset.clarity
        }
        val vibrance = when {
            effectiveMood == BridgeMood.BW -> 0.0f
            sceneCtx.isNature -> (preset.vibrance + 0.12f).coerceAtMost(0.36f)
            sceneCtx.isFood -> (preset.vibrance + 0.10f).coerceAtMost(0.34f)
            else -> preset.vibrance
        }

        val uniforms = ProcessingUniforms(
            lutIndex = preset.lutIndex,
            lutStrength = preset.lutStrength,
            exposureGain = expGain,
            contrast = preset.contrast,
            saturation = preset.saturation,
            warmth = if (effectiveMood == BridgeMood.BW) 0.0f else (wbWarmth + preset.warmth),
            tint = if (effectiveMood == BridgeMood.BW) 0.0f else wbTint,
            skinProtect = if (sceneCtx.isPortrait && effectiveMood != BridgeMood.BW) preset.skinProtect.coerceAtLeast(0.86f) else preset.skinProtect,
            highlightRolloff = highlightRolloff,
            shadowLift = shadowLift,
            sharpenAmount = sharpen,
            clarity = clarity,
            vibrance = vibrance,
            bypass = if (prefs.rawPreviewBypass) 1.0f else 0.0f,
        ).clamped()

        val hdrRec = sceneCtx.isBacklit || spread >= 0.58 || (luma < 0.30 && spread >= 0.42)
        val useHdr = (profile.hdrTier != HdrBackendTier.OFF) && when (prefs.hdrMode) {
            BridgeHdrMode.OFF -> false
            BridgeHdrMode.ON -> true
            BridgeHdrMode.AUTO -> hdrRec
        }
        val evBias = when {
            sceneCtx.isBacklit -> 0.3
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
        val sharpen: Float,
        val clarity: Float,
        val vibrance: Float,
    )
}
