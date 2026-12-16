package com.aiphotographer.ai_photographer.camera_engine.camera

import android.os.SystemClock
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier
import com.aiphotographer.ai_photographer.camera_engine.bridge.PipelineMetricsDto
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode
import java.util.concurrent.atomic.AtomicInteger

/**
 * Measures live preview/analysis FPS, AI latency, and dropped frames over 1-second windows.
 */
class FrameCadenceTracker(initialTargetFps: Int = 10) {

    @Volatile
    private var maxTargetFps: Int = initialTargetFps.coerceAtLeast(1)

    private var windowStartMs: Long = SystemClock.elapsedRealtime()
    private val previewFrames = AtomicInteger(0)
    private val analysisFrames = AtomicInteger(0)
    private val droppedFrames = AtomicInteger(0)
    private var aiLatencySumMs: Double = 0.0
    private var warmupWindowsRemaining = 1

    @Synchronized
    fun reset(nowMs: Long = SystemClock.elapsedRealtime()) {
        windowStartMs = nowMs
        previewFrames.set(0)
        analysisFrames.set(0)
        droppedFrames.set(0)
        aiLatencySumMs = 0.0
        warmupWindowsRemaining = 1
    }

    fun updateMaxTargetFps(fps: Int) {
        maxTargetFps = fps.coerceAtLeast(1)
    }

    fun targetFps(): Int = maxTargetFps

    fun onPreviewFrame() {
        previewFrames.incrementAndGet()
    }

    fun onFrameDropped() {
        droppedFrames.incrementAndGet()
    }

    @Synchronized
    fun onFrameAnalyzed(
        latencyMs: Double,
        gpuFrameMs: Double,
        availableRamMb: Long,
        thermalTier: BridgeThermalTier,
        qualityMode: RuntimeQualityMode,
        nowMs: Long = SystemClock.elapsedRealtime(),
    ): PipelineMetricsDto? {
        analysisFrames.incrementAndGet()
        aiLatencySumMs += latencyMs
        val elapsedMs = nowMs - windowStartMs
        if (elapsedMs < 1000L) return null

        val secs = elapsedMs / 1000.0
        val analyzed = analysisFrames.getAndSet(0).coerceAtLeast(1)
        val preview = previewFrames.getAndSet(0)
        val dropped = droppedFrames.getAndSet(0)
        val avgAiMs = aiLatencySumMs / analyzed
        aiLatencySumMs = 0.0
        windowStartMs = nowMs
        if (warmupWindowsRemaining > 0) {
            warmupWindowsRemaining--
            return null
        }

        return PipelineMetricsDto(
            previewFps = preview / secs,
            analysisFps = analyzed / secs,
            targetAnalysisFps = maxTargetFps.toLong(),
            aiLatencyMs = avgAiMs,
            gpuFrameMs = gpuFrameMs,
            availableRamMb = availableRamMb,
            thermalTier = thermalTier,
            qualityMode = qualityMode.toBridge(),
            framesDropped = dropped.toLong(),
        )
    }
}
