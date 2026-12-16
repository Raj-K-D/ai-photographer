package com.aiphotographer.ai_photographer.camera_engine.capability

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier

/**
 * Dynamically adapts RuntimeQualityMode (FULL, BALANCED, CONSERVATIVE, SAFE) with fast
 * downgrade on load/thermal spikes and 3-window hysteresis recovery.
 */
class RuntimePerformanceManager(
    initialMode: RuntimeQualityMode = RuntimeQualityMode.FULL,
    private val recoveryWindowsRequired: Int = 3,
) {
    private var currentMode: RuntimeQualityMode = initialMode
    private var consecutiveHealthyWindows: Int = 0

    @Synchronized
    fun currentMode(): RuntimeQualityMode = currentMode

    @Synchronized
    fun reset(mode: RuntimeQualityMode = RuntimeQualityMode.FULL) {
        currentMode = mode
        consecutiveHealthyWindows = 0
    }

    @Synchronized
    fun evaluate(sample: RuntimeTelemetrySample): RuntimeQualityMode {
        val ceiling = computeDesiredCeiling(sample)
        if (ceiling.rank < currentMode.rank) {
            currentMode = ceiling
            consecutiveHealthyWindows = 0
            return currentMode
        }
        if (ceiling.rank > currentMode.rank) {
            val next = currentMode.stepUpOne()
            if (satisfiesRecoveryMargin(sample, next)) {
                consecutiveHealthyWindows++
                if (consecutiveHealthyWindows >= recoveryWindowsRequired.coerceAtLeast(1)) {
                    currentMode = next
                    consecutiveHealthyWindows = 0
                }
            } else {
                consecutiveHealthyWindows = 0
            }
        } else {
            consecutiveHealthyWindows = 0
        }
        return currentMode
    }

    private fun positiveOrNeg(v: Double): Double = if (v.isFinite() && v > 0.0) v else -1.0

    private fun computeDesiredCeiling(s: RuntimeTelemetrySample): RuntimeQualityMode {
        val fps = positiveOrNeg(s.previewFps)
        val gpuMs = positiveOrNeg(s.gpuFrameLatencyMs)
        val aiMs = positiveOrNeg(s.aiLatencyMs)
        val heap = if (s.heapUsedRatio.isFinite()) s.heapUsedRatio.coerceIn(0f, 1f) else 0f

        if (s.thermalTier == BridgeThermalTier.SEVERE || s.thermalTier == BridgeThermalTier.CRITICAL ||
            s.isLowMemoryActive || s.availableRamMb < 220L || heap > 0.90f ||
            (fps in 0.0..17.99) || gpuMs > 38.0 || aiMs > 160.0
        ) return RuntimeQualityMode.SAFE

        if (s.thermalTier == BridgeThermalTier.MODERATE || s.availableRamMb < 420L || heap > 0.80f ||
            (fps in 0.0..23.99) || gpuMs > 24.0 || aiMs > 105.0
        ) return RuntimeQualityMode.CONSERVATIVE

        if (s.availableRamMb < 650L || heap > 0.72f || (fps in 0.0..27.49) || gpuMs > 16.5 || aiMs > 65.0) {
            return RuntimeQualityMode.BALANCED
        }
        return RuntimeQualityMode.FULL
    }

    private fun satisfiesRecoveryMargin(s: RuntimeTelemetrySample, target: RuntimeQualityMode): Boolean {
        if (s.isLowMemoryActive) return false
        val fps = positiveOrNeg(s.previewFps)
        val gpuMs = positiveOrNeg(s.gpuFrameLatencyMs)
        val aiMs = positiveOrNeg(s.aiLatencyMs)
        val heap = if (s.heapUsedRatio.isFinite()) s.heapUsedRatio.coerceIn(0f, 1f) else 0f

        return when (target) {
            RuntimeQualityMode.SAFE -> true
            RuntimeQualityMode.CONSERVATIVE ->
                (s.thermalTier == BridgeThermalTier.NOMINAL || s.thermalTier == BridgeThermalTier.MODERATE) &&
                    s.availableRamMb >= 300L && heap <= 0.84f &&
                    (fps < 0.0 || fps >= 20.5) && (gpuMs < 0.0 || gpuMs <= 30.0) && (aiMs < 0.0 || aiMs <= 125.0)
            RuntimeQualityMode.BALANCED ->
                s.thermalTier == BridgeThermalTier.NOMINAL &&
                    s.availableRamMb >= 500L && heap <= 0.75f &&
                    (fps < 0.0 || fps >= 25.5) && (gpuMs < 0.0 || gpuMs <= 20.0) && (aiMs < 0.0 || aiMs <= 85.0)
            RuntimeQualityMode.FULL ->
                s.thermalTier == BridgeThermalTier.NOMINAL &&
                    s.availableRamMb >= 750L && heap <= 0.68f &&
                    (fps < 0.0 || fps >= 28.5) && (gpuMs < 0.0 || gpuMs <= 14.0) && (aiMs < 0.0 || aiMs <= 55.0)
        }
    }
}
