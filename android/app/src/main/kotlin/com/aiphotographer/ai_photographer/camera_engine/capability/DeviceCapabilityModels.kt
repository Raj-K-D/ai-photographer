package com.aiphotographer.ai_photographer.camera_engine.capability

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeProcessingSystem
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeRuntimeQualityMode
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier

enum class ProcessingSystem {
    STANDARD,
    ADVANCED;

    fun toBridge(): BridgeProcessingSystem =
        if (this == STANDARD) BridgeProcessingSystem.STANDARD else BridgeProcessingSystem.ADVANCED
}

enum class RuntimeQualityMode(val rank: Int) {
    FULL(3),
    BALANCED(2),
    CONSERVATIVE(1),
    SAFE(0);

    fun stepUpOne(): RuntimeQualityMode = when (this) {
        SAFE -> CONSERVATIVE
        CONSERVATIVE -> BALANCED
        BALANCED, FULL -> FULL
    }

    fun toBridge(): BridgeRuntimeQualityMode = when (this) {
        FULL -> BridgeRuntimeQualityMode.FULL
        BALANCED -> BridgeRuntimeQualityMode.BALANCED
        CONSERVATIVE -> BridgeRuntimeQualityMode.CONSERVATIVE
        SAFE -> BridgeRuntimeQualityMode.SAFE
    }
}

enum class SegmentationProfileTier { DISABLED, BASIC, ENHANCED }

enum class HdrBackendTier { OFF, STANDARD_BRACKET, ADVANCED_HDR }

data class CpuCapabilitySnapshot(
    val availableCores: Int = 4,
    val maxFreqKhz: Long = 0L,
    val is64Bit: Boolean = true,
    val supportedAbis: List<String> = emptyList(),
)

data class GpuCapabilitySnapshot(
    val renderer: String = "unknown",
    val vendor: String = "unknown",
    val glesMajor: Int = 3,
    val glesMinor: Int = 0,
    val maxTextureSize: Int = 4096,
    val maxRenderbufferSize: Int = 4096,
    val supportsRgba16fFbo: Boolean = false,
    val supportsRgba16fLinearFilter: Boolean = false,
    val supportsColorBufferFloat: Boolean = false,
    val supportsColorBufferHalfFloat: Boolean = false,
    val measuredFrameTimeMs: Double = 0.0,
)

data class MemoryCapabilitySnapshot(
    val totalRamMb: Long = 4096L,
    val availableRamMb: Long = 1024L,
    val lowMemoryThresholdMb: Long = 256L,
    val isLowRamDevice: Boolean = false,
    val isLowMemoryActive: Boolean = false,
    val heapUsedRatio: Float = 0.0f,
)

data class CameraHardwareCapabilitySnapshot(
    val hardwareLevel: com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraHardwareLevel =
        com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraHardwareLevel.UNKNOWN,
    val supportsRawSensor: Boolean = false,
    val isZslSupported: Boolean = false,
    val supportsOis: Boolean = false,
    val hasFlashUnit: Boolean = false,
    val supportsExposureComp: Boolean = false,
    val minEvStops: Double = 0.0,
    val maxEvStops: Double = 0.0,
    val evStep: Double = 0.0,
    val supportsConcurrentAnalysis: Boolean = true,
    val supportsHdrExtension: Boolean = false,
)

data class PerformanceBenchmarkSnapshot(
    val measuredAiLatencyMs: Double = 0.0,
    val measuredPreviewFps: Double = 0.0,
    val measuredGpuFrameMs: Double = 0.0,
    val lut32BenchmarkPassed: Boolean = false,
)

data class FeatureCapabilityFlags(
    val supportsRgba16fFbo: Boolean = false,
    val supportsRgba16fLinearFilter: Boolean = false,
    val supports32CubeLut: Boolean = false,
    val supportsAdaptiveLiveBloom: Boolean = false,
    val supportsCaptureBloom: Boolean = true,
    val supportsEnhancedSegmentation: Boolean = false,
    val supportsPortraitRefinement: Boolean = false,
    val supportsAdvancedHdr: Boolean = false,
    val supportsHighCadenceAi: Boolean = false,
    val supportsRawSensor: Boolean = false,
    val supportsZsl: Boolean = false,
    val supportsOis: Boolean = false,
    val supportsConcurrentAnalysis: Boolean = true,
)

data class DeviceCapabilitySnapshot(
    val cpu: CpuCapabilitySnapshot,
    val gpu: GpuCapabilitySnapshot,
    val memory: MemoryCapabilitySnapshot,
    val camera: CameraHardwareCapabilitySnapshot,
    val performance: PerformanceBenchmarkSnapshot,
    val thermalTier: BridgeThermalTier = BridgeThermalTier.NOMINAL,
    val featureFlags: FeatureCapabilityFlags = FeatureCapabilityFlags(),
)

data class TierSelectionResult(
    val system: ProcessingSystem,
    val score: Int,
    val reasons: List<String>,
    val featureFlags: FeatureCapabilityFlags,
)

data class RuntimeTelemetrySample(
    val previewFps: Double = 0.0,
    val gpuFrameLatencyMs: Double = 0.0,
    val aiLatencyMs: Double = 0.0,
    val availableRamMb: Long = 1024L,
    val totalRamMb: Long = 4096L,
    val isLowMemoryActive: Boolean = false,
    val heapUsedRatio: Float = 0.0f,
    val thermalTier: BridgeThermalTier = BridgeThermalTier.NOMINAL,
    val timestampMs: Long = 0L,
)

data class AiCadenceProfile(
    val targetAnalysisFps: Int,
    val sceneIntervalMs: Long,
    val segmentationIntervalMs: Long,
    val enableFaceLandmarks: Boolean,
    val enableSceneClassifier: Boolean,
    val enableSegmentation: Boolean,
)

data class ProcessingProfile(
    val system: ProcessingSystem,
    val qualityMode: RuntimeQualityMode,
    val lutDimension: Int,
    val useRgba16f: Boolean,
    val aiCadence: AiCadenceProfile,
    val liveBloomEnabled: Boolean,
    val captureBloomEnabled: Boolean,
    val segmentationTier: SegmentationProfileTier,
    val portraitRefinementEnabled: Boolean,
    val hdrTier: HdrBackendTier,
    val enableLocalLightMap: Boolean,
    val enableDithering: Boolean,
    val featureFlags: FeatureCapabilityFlags,
)
