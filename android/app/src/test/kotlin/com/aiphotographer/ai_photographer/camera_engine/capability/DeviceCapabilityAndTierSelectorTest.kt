package com.aiphotographer.ai_photographer.camera_engine.capability

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraHardwareLevel
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCapabilityAndTierSelectorTest {

    private fun advancedSnapshot(
        cpu: CpuCapabilitySnapshot = CpuCapabilitySnapshot(availableCores = 8, maxFreqKhz = 3000000L, is64Bit = true, supportedAbis = listOf("arm64-v8a")),
        gpu: GpuCapabilitySnapshot = GpuCapabilitySnapshot(
            renderer = "Generic-GPU-A",
            vendor = "Vendor",
            glesMajor = 3,
            glesMinor = 2,
            maxTextureSize = 16384,
            maxRenderbufferSize = 16384,
            supportsRgba16fFbo = true,
            supportsRgba16fLinearFilter = true,
            supportsColorBufferFloat = true,
            supportsColorBufferHalfFloat = true,
        ),
        memory: MemoryCapabilitySnapshot = MemoryCapabilitySnapshot(totalRamMb = 8192L, availableRamMb = 3200L, lowMemoryThresholdMb = 256L, isLowRamDevice = false, isLowMemoryActive = false, heapUsedRatio = 0.25f),
        camera: CameraHardwareCapabilitySnapshot = CameraHardwareCapabilitySnapshot(
            hardwareLevel = BridgeCameraHardwareLevel.LEVEL3,
            supportsRawSensor = true,
            isZslSupported = true,
            supportsOis = true,
            hasFlashUnit = true,
            supportsExposureComp = true,
            minEvStops = -2.0,
            maxEvStops = 2.0,
            evStep = 0.1,
            supportsConcurrentAnalysis = true,
            supportsHdrExtension = true,
        ),
        perf: PerformanceBenchmarkSnapshot = PerformanceBenchmarkSnapshot(measuredAiLatencyMs = 28.0, measuredPreviewFps = 30.0, measuredGpuFrameMs = 8.5, lut32BenchmarkPassed = true),
        thermal: BridgeThermalTier = BridgeThermalTier.NOMINAL,
    ): DeviceCapabilitySnapshot {
        val flags = DeviceCapabilityManager.deriveFeatureFlags(cpu, gpu, memory, camera, perf, thermal)
        return DeviceCapabilitySnapshot(cpu, gpu, memory, camera, perf, thermal, flags)
    }

    @Test
    fun `galaxy M31 baseline classifies as STANDARD with independent flags`() {
        val m31 = advancedSnapshot(
            cpu = CpuCapabilitySnapshot(availableCores = 8, is64Bit = true),
            gpu = GpuCapabilitySnapshot(renderer = "Mali-G72", glesMajor = 3, glesMinor = 2, maxTextureSize = 4096, supportsRgba16fFbo = false),
            memory = MemoryCapabilitySnapshot(totalRamMb = 5600L, availableRamMb = 1800L, isLowRamDevice = false),
            camera = CameraHardwareCapabilitySnapshot(hardwareLevel = BridgeCameraHardwareLevel.LIMITED, supportsRawSensor = false, isZslSupported = false, supportsExposureComp = true, minEvStops = -2.0, maxEvStops = 2.0, evStep = 0.1),
            perf = PerformanceBenchmarkSnapshot(measuredAiLatencyMs = 52.0, measuredPreviewFps = 30.0, measuredGpuFrameMs = 14.0, lut32BenchmarkPassed = false),
        )
        val result = DevicePerformanceTierSelector.evaluate(m31)
        assertEquals(ProcessingSystem.STANDARD, result.system)
        assertFalse(result.featureFlags.supportsRgba16fFbo)
        assertFalse(result.featureFlags.supports32CubeLut)
        assertTrue(result.featureFlags.supportsCaptureBloom)
    }

    @Test
    fun `never classifies by Camera2 hardware level or renderer name alone`() {
        val level3NoRgba16f = advancedSnapshot(gpu = GpuCapabilitySnapshot(renderer = "FlagshipMarketingName", glesMajor = 3, maxTextureSize = 16384, supportsRgba16fFbo = false))
        assertEquals(ProcessingSystem.STANDARD, DevicePerformanceTierSelector.selectSystem(level3NoRgba16f))

        val level3LowRam = advancedSnapshot(memory = MemoryCapabilitySnapshot(totalRamMb = 4096L, availableRamMb = 900L))
        assertEquals(ProcessingSystem.STANDARD, DevicePerformanceTierSelector.selectSystem(level3LowRam))

        val level3SlowFps = advancedSnapshot(perf = PerformanceBenchmarkSnapshot(measuredPreviewFps = 19.5, measuredAiLatencyMs = 30.0))
        assertEquals(ProcessingSystem.STANDARD, DevicePerformanceTierSelector.selectSystem(level3SlowFps))

        val capableLimited = advancedSnapshot(
            camera = CameraHardwareCapabilitySnapshot(hardwareLevel = BridgeCameraHardwareLevel.LIMITED, isZslSupported = true, supportsOis = true, supportsExposureComp = true, minEvStops = -2.0, maxEvStops = 2.0, evStep = 0.1),
        )
        assertEquals(ProcessingSystem.ADVANCED, DevicePerformanceTierSelector.selectSystem(capableLimited))
        assertEquals(ProcessingSystem.ADVANCED, DevicePerformanceTierSelector.selectSystem(capableLimited.copy(gpu = capableLimited.gpu.copy(renderer = "BudgetChipsetString"))))
    }

    @Test
    fun `maintains independent feature flags on ADVANCED devices`() {
        val partialAdvanced = advancedSnapshot(
            cpu = CpuCapabilitySnapshot(availableCores = 4, is64Bit = true),
            camera = CameraHardwareCapabilitySnapshot(hardwareLevel = BridgeCameraHardwareLevel.FULL, supportsRawSensor = true, isZslSupported = true, supportsExposureComp = false),
            perf = PerformanceBenchmarkSnapshot(measuredAiLatencyMs = 35.0, measuredPreviewFps = 30.0, measuredGpuFrameMs = 11.0, lut32BenchmarkPassed = false),
        )
        val result = DevicePerformanceTierSelector.evaluate(partialAdvanced)
        assertEquals(ProcessingSystem.ADVANCED, result.system)
        assertTrue(result.featureFlags.supportsRgba16fFbo)
        assertTrue(result.featureFlags.supportsAdaptiveLiveBloom)
        assertFalse(result.featureFlags.supports32CubeLut)
        assertFalse(result.featureFlags.supportsAdvancedHdr)
        assertFalse(result.featureFlags.supportsHighCadenceAi)
        assertFalse(result.featureFlags.supportsEnhancedSegmentation)
    }

    @Test
    fun `non-finite telemetry is ignored and latency jitter does not flicker feature flags`() {
        DeviceCapabilityManager.recordLivePerformanceMetrics(previewFps = 30.0, aiLatencyMs = 32.0, gpuFrameMs = 11.0)
        DeviceCapabilityManager.recordLivePerformanceMetrics(previewFps = Double.POSITIVE_INFINITY, aiLatencyMs = Double.NaN, gpuFrameMs = Double.POSITIVE_INFINITY)
        DeviceCapabilityManager.recordLut32BenchmarkResult(passed = false, frameLatencyMs = Double.POSITIVE_INFINITY)
        val snap = DeviceCapabilityManager.currentPerformanceSnapshot()
        assertEquals(30.0, snap.measuredPreviewFps, 1e-6)
        assertEquals(32.0, snap.measuredAiLatencyMs, 1e-6)
        assertEquals(11.0, snap.measuredGpuFrameMs, 1e-6)
        assertFalse(snap.lut32BenchmarkPassed)

        val base = advancedSnapshot()
        val jitterA = DeviceCapabilityManager.deriveFeatureFlags(base.cpu, base.gpu, base.memory, base.camera, base.performance.copy(measuredGpuFrameMs = 17.2, measuredAiLatencyMs = 58.0), BridgeThermalTier.NOMINAL)
        val jitterB = DeviceCapabilityManager.deriveFeatureFlags(base.cpu, base.gpu, base.memory, base.camera, base.performance.copy(measuredGpuFrameMs = 19.4, measuredAiLatencyMs = 77.0), BridgeThermalTier.NOMINAL)
        assertEquals(jitterA, jitterB)

        val nonFiniteSnap = advancedSnapshot(perf = PerformanceBenchmarkSnapshot(measuredAiLatencyMs = Double.NaN, measuredPreviewFps = Double.POSITIVE_INFINITY, measuredGpuFrameMs = Double.NaN, lut32BenchmarkPassed = true))
        assertEquals(ProcessingSystem.ADVANCED, DevicePerformanceTierSelector.selectSystem(nonFiniteSnap))
    }
}
