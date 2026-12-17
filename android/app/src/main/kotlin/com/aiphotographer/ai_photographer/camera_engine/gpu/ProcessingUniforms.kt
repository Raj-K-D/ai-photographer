package com.aiphotographer.ai_photographer.camera_engine.gpu

import java.util.Properties

/**
 * Semantic Tone x Color, skin-protection, and optical clarity uniforms shared across
 * live preview, JPEG export, and non-destructive post-capture editing.
 */
data class ProcessingUniforms(
    val lutIndex: Int = 0,
    val lutStrength: Float = 0.55f,
    val exposureGain: Float = 0.0f,
    val contrast: Float = 0.14f,
    val saturation: Float = 0.06f,
    val warmth: Float = 0.0f,
    val tint: Float = 0.0f,
    val skinProtect: Float = 0.82f,
    val highlightRolloff: Float = 0.35f,
    val shadowLift: Float = 0.10f,
    val sharpenAmount: Float = 0.36f,
    val clarity: Float = 0.16f,
    val vibrance: Float = 0.14f,
    val bypass: Float = 0.0f,
) {
    fun clamped(): ProcessingUniforms = copy(
        lutIndex = lutIndex.coerceIn(0, 3),
        lutStrength = lutStrength.coerceIn(0.0f, 1.0f),
        exposureGain = exposureGain.coerceIn(-1.2f, 1.2f),
        contrast = contrast.coerceIn(-0.5f, 0.8f),
        saturation = saturation.coerceIn(-1.0f, 0.8f),
        warmth = warmth.coerceIn(-1.0f, 1.0f),
        tint = tint.coerceIn(-1.0f, 1.0f),
        skinProtect = skinProtect.coerceIn(0.0f, 1.0f),
        highlightRolloff = highlightRolloff.coerceIn(0.0f, 1.0f),
        shadowLift = shadowLift.coerceIn(0.0f, 1.0f),
        sharpenAmount = sharpenAmount.coerceIn(0.0f, 1.0f),
        clarity = clarity.coerceIn(0.0f, 0.6f),
        vibrance = vibrance.coerceIn(-0.5f, 0.8f),
        bypass = if (bypass >= 0.5f) 1.0f else 0.0f,
    )

    fun withUserOffsets(
        overrideLutIndex: Int? = null,
        exposureOffset: Float = 0.0f,
        contrastOffset: Float = 0.0f,
        saturationOffset: Float = 0.0f,
        warmthOffset: Float = 0.0f,
    ): ProcessingUniforms {
        val targetLut = overrideLutIndex ?: lutIndex
        val isBw = targetLut == 3
        return copy(
            lutIndex = targetLut,
            lutStrength = if (isBw) 0.85f else lutStrength,
            exposureGain = exposureGain + exposureOffset,
            contrast = contrast + contrastOffset,
            saturation = if (isBw) -1.0f else saturation + saturationOffset,
            vibrance = if (isBw) 0.0f else vibrance,
            warmth = if (isBw) 0.0f else warmth + warmthOffset,
            tint = if (isBw) 0.0f else tint,
            skinProtect = if (isBw) 0.0f else skinProtect,
            bypass = 0.0f,
        ).clamped()
    }

    fun writeToProperties(props: Properties) {
        props.setProperty("lutIndex", lutIndex.toString())
        props.setProperty("lutStrength", lutStrength.toString())
        props.setProperty("exposureGain", exposureGain.toString())
        props.setProperty("contrast", contrast.toString())
        props.setProperty("saturation", saturation.toString())
        props.setProperty("warmth", warmth.toString())
        props.setProperty("tint", tint.toString())
        props.setProperty("skinProtect", skinProtect.toString())
        props.setProperty("highlightRolloff", highlightRolloff.toString())
        props.setProperty("shadowLift", shadowLift.toString())
        props.setProperty("sharpenAmount", sharpenAmount.toString())
        props.setProperty("clarity", clarity.toString())
        props.setProperty("vibrance", vibrance.toString())
        props.setProperty("bypass", bypass.toString())
    }

    companion object {
        val DEFAULT_BALANCED = ProcessingUniforms()

        fun fromProperties(props: Properties): ProcessingUniforms = ProcessingUniforms(
            lutIndex = props.getProperty("lutIndex")?.toIntOrNull() ?: 0,
            lutStrength = props.getProperty("lutStrength")?.toFloatOrNull() ?: 0.55f,
            exposureGain = props.getProperty("exposureGain")?.toFloatOrNull() ?: 0.0f,
            contrast = props.getProperty("contrast")?.toFloatOrNull() ?: 0.14f,
            saturation = props.getProperty("saturation")?.toFloatOrNull() ?: 0.06f,
            warmth = props.getProperty("warmth")?.toFloatOrNull() ?: 0.0f,
            tint = props.getProperty("tint")?.toFloatOrNull() ?: 0.0f,
            skinProtect = props.getProperty("skinProtect")?.toFloatOrNull() ?: 0.82f,
            highlightRolloff = props.getProperty("highlightRolloff")?.toFloatOrNull() ?: 0.35f,
            shadowLift = props.getProperty("shadowLift")?.toFloatOrNull() ?: 0.10f,
            sharpenAmount = props.getProperty("sharpenAmount")?.toFloatOrNull() ?: 0.36f,
            clarity = props.getProperty("clarity")?.toFloatOrNull() ?: 0.16f,
            vibrance = props.getProperty("vibrance")?.toFloatOrNull() ?: 0.14f,
            bypass = props.getProperty("bypass")?.toFloatOrNull() ?: 0.0f,
        ).clamped()
    }
}

class UniformSmoother(private val alpha: Float = 0.20f) {
    private var current = ProcessingUniforms.DEFAULT_BALANCED

    fun stepToward(target: ProcessingUniforms, snapImmediate: Boolean = false): ProcessingUniforms {
        val t = target.clamped()
        if (snapImmediate) {
            current = t
            return current
        }
        fun lerp(a: Float, b: Float): Float = a + (b - a) * alpha
        current = ProcessingUniforms(
            lutIndex = t.lutIndex,
            lutStrength = lerp(current.lutStrength, t.lutStrength),
            exposureGain = lerp(current.exposureGain, t.exposureGain),
            contrast = lerp(current.contrast, t.contrast),
            saturation = lerp(current.saturation, t.saturation),
            warmth = lerp(current.warmth, t.warmth),
            tint = lerp(current.tint, t.tint),
            skinProtect = lerp(current.skinProtect, t.skinProtect),
            highlightRolloff = lerp(current.highlightRolloff, t.highlightRolloff),
            shadowLift = lerp(current.shadowLift, t.shadowLift),
            sharpenAmount = lerp(current.sharpenAmount, t.sharpenAmount),
            clarity = lerp(current.clarity, t.clarity),
            vibrance = lerp(current.vibrance, t.vibrance),
            bypass = t.bypass,
        ).clamped()
        return current
    }

    fun snapshot(): ProcessingUniforms = current
}
