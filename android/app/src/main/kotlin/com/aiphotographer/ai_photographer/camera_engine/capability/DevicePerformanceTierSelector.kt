package com.aiphotographer.ai_photographer.camera_engine.capability

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraHardwareLevel
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier

/**
 * Multi-signal STANDARD vs ADVANCED classifier. Never relies on chipset/model names or Camera2 level alone.
 */
object DevicePerformanceTierSelector {

    private const val MIN_ADVANCED_RAM_MB = 5600L
    private const val MIN_ADVANCED_CORES = 4
    private const val MIN_ADVANCED_SCORE = 70
    private const val MAX_ADVANCED_AI_LATENCY_MS = 120.0
    private const val MIN_ADVANCED_PREVIEW_FPS = 22.0
    private const val MAX_ADVANCED_GPU_FRAME_MS = 28.0

    fun selectSystem(snapshot: DeviceCapabilitySnapshot): ProcessingSystem = evaluate(snapshot).system

    fun evaluate(snapshot: DeviceCapabilitySnapshot): TierSelectionResult {
        val reasons = mutableListOf<String>()
        val cpu = snapshot.cpu
        val gpu = snapshot.gpu
        val mem = snapshot.memory
        val cam = snapshot.camera
        val perf = snapshot.performance
        val flags = snapshot.featureFlags

        if (snapshot.thermalTier == BridgeThermalTier.SEVERE || snapshot.thermalTier == BridgeThermalTier.CRITICAL) {
            reasons += "thermal=${snapshot.thermalTier.name}"
        }
        if (mem.isLowRamDevice || mem.totalRamMb < MIN_ADVANCED_RAM_MB || mem.isLowMemoryActive) {
            reasons += "memory(total=${mem.totalRamMb}MB,lowRam=${mem.isLowRamDevice},activeLow=${mem.isLowMemoryActive})"
        }
        if (gpu.glesMajor < 3 || !flags.supportsRgba16fFbo || gpu.maxTextureSize < 4096) {
            reasons += "gpu(gles=${gpu.glesMajor},rgba16f=${flags.supportsRgba16fFbo},maxTex=${gpu.maxTextureSize})"
        }
        if (cpu.availableCores < MIN_ADVANCED_CORES) reasons += "cpuCores=${cpu.availableCores}"
        if (perf.measuredAiLatencyMs.isFinite() && perf.measuredAiLatencyMs > MAX_ADVANCED_AI_LATENCY_MS) {
            reasons += "aiLatency=${perf.measuredAiLatencyMs}ms"
        }
        if (perf.measuredPreviewFps.isFinite() && perf.measuredPreviewFps > 0.0 && perf.measuredPreviewFps < MIN_ADVANCED_PREVIEW_FPS) {
            reasons += "previewFps=${perf.measuredPreviewFps}"
        }
        if (perf.measuredGpuFrameMs.isFinite() && perf.measuredGpuFrameMs > MAX_ADVANCED_GPU_FRAME_MS) {
            reasons += "gpuFrame=${perf.measuredGpuFrameMs}ms"
        }
        if (!cam.supportsRawSensor && !cam.isZslSupported) reasons += "cameraCapture(raw=false,zsl=false)"

        val score = computeScore(cpu, gpu, mem, cam, perf, flags)
        if (reasons.isNotEmpty() || score < MIN_ADVANCED_SCORE) {
            if (score < MIN_ADVANCED_SCORE) reasons += "score=$score<$MIN_ADVANCED_SCORE"
            return TierSelectionResult(ProcessingSystem.STANDARD, score, reasons, flags)
        }
        return TierSelectionResult(ProcessingSystem.ADVANCED, score, listOf("multiSignalQualified(score=$score)"), flags)
    }

    private fun computeScore(
        cpu: CpuCapabilitySnapshot,
        gpu: GpuCapabilitySnapshot,
        mem: MemoryCapabilitySnapshot,
        cam: CameraHardwareCapabilitySnapshot,
        perf: PerformanceBenchmarkSnapshot,
        flags: FeatureCapabilityFlags,
    ): Int {
        var score = 0
        if (flags.supportsRgba16fFbo) score += 15
        score += if (gpu.maxTextureSize >= 8192) 10 else if (gpu.maxTextureSize >= 4096) 5 else 0
        score += if (mem.totalRamMb >= 7800L) 20 else if (mem.totalRamMb >= MIN_ADVANCED_RAM_MB) 14 else 0
        score += when {
            cpu.availableCores >= 8 -> 15
            cpu.availableCores >= 6 -> 10
            cpu.availableCores >= 4 -> 5
            else -> 0
        }
        if (cpu.is64Bit) score += 5
        if (cam.hardwareLevel == BridgeCameraHardwareLevel.FULL || cam.hardwareLevel == BridgeCameraHardwareLevel.LEVEL3) score += 10
        if (cam.supportsRawSensor) score += 5
        if (cam.isZslSupported) score += 5
        if (cam.supportsOis) score += 3
        if (cam.supportsConcurrentAnalysis) score += 2
        if (!perf.measuredAiLatencyMs.isFinite() || perf.measuredAiLatencyMs <= 65.0) score += 5
        if (!perf.measuredPreviewFps.isFinite() || perf.measuredPreviewFps <= 0.0 || perf.measuredPreviewFps >= 27.0) score += 5
        return score.coerceIn(0, 100)
    }
}
