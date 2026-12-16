package com.aiphotographer.ai_photographer.camera_engine.capability

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePerformanceAndProfileFactoryTest {

    private fun fullFlags() = FeatureCapabilityFlags(
        supportsRgba16fFbo = true,
        supportsRgba16fLinearFilter = true,
        supports32CubeLut = true,
        supportsAdaptiveLiveBloom = true,
        supportsCaptureBloom = true,
        supportsEnhancedSegmentation = true,
        supportsPortraitRefinement = true,
        supportsAdvancedHdr = true,
        supportsHighCadenceAi = true,
        supportsRawSensor = true,
        supportsZsl = true,
        supportsOis = true,
        supportsConcurrentAnalysis = true,
    )

    @Test
    fun `cold start and NaN telemetry do not trigger false degradation`() {
        val mgr = RuntimePerformanceManager(initialMode = RuntimeQualityMode.FULL)
        val cold = RuntimeTelemetrySample(availableRamMb = 1500L, totalRamMb = 8192L, thermalTier = BridgeThermalTier.NOMINAL)
        assertEquals(RuntimeQualityMode.FULL, mgr.evaluate(cold))
        val nanSample = cold.copy(previewFps = Double.NaN, gpuFrameLatencyMs = Double.POSITIVE_INFINITY, aiLatencyMs = Double.NaN)
        assertEquals(RuntimeQualityMode.FULL, mgr.evaluate(nanSample))
    }

    @Test
    fun `degrades rapidly under load and recovers step by step with hysteresis`() {
        val mgr = RuntimePerformanceManager(initialMode = RuntimeQualityMode.FULL, recoveryWindowsRequired = 3)
        val healthy = RuntimeTelemetrySample(previewFps = 30.0, gpuFrameLatencyMs = 8.0, aiLatencyMs = 30.0, availableRamMb = 2200L, totalRamMb = 8192L, heapUsedRatio = 0.30f, thermalTier = BridgeThermalTier.NOMINAL)
        assertEquals(RuntimeQualityMode.FULL, mgr.evaluate(healthy))
        assertEquals(RuntimeQualityMode.SAFE, mgr.evaluate(healthy.copy(thermalTier = BridgeThermalTier.SEVERE)))

        val moderateRecover = healthy.copy(previewFps = 22.0, thermalTier = BridgeThermalTier.MODERATE)
        assertEquals(RuntimeQualityMode.SAFE, mgr.evaluate(moderateRecover))
        assertEquals(RuntimeQualityMode.SAFE, mgr.evaluate(moderateRecover))
        assertEquals(RuntimeQualityMode.CONSERVATIVE, mgr.evaluate(moderateRecover))

        repeat(5) {
            assertEquals(RuntimeQualityMode.CONSERVATIVE, mgr.evaluate(healthy.copy(previewFps = 24.5)))
        }

        assertEquals(RuntimeQualityMode.CONSERVATIVE, mgr.evaluate(healthy))
        assertEquals(RuntimeQualityMode.CONSERVATIVE, mgr.evaluate(healthy))
        assertEquals(RuntimeQualityMode.BALANCED, mgr.evaluate(healthy))

        assertEquals(RuntimeQualityMode.BALANCED, mgr.evaluate(healthy))
        assertEquals(RuntimeQualityMode.BALANCED, mgr.evaluate(healthy))
        assertEquals(RuntimeQualityMode.FULL, mgr.evaluate(healthy))
    }

    @Test
    fun `low memory and GPU spikes trigger appropriate modes and hysteresis stops bloom jitter`() {
        val mgr = RuntimePerformanceManager(initialMode = RuntimeQualityMode.FULL, recoveryWindowsRequired = 3)
        val base = RuntimeTelemetrySample(previewFps = 30.0, gpuFrameLatencyMs = 10.0, aiLatencyMs = 30.0, availableRamMb = 1800L, totalRamMb = 8192L, heapUsedRatio = 0.35f, thermalTier = BridgeThermalTier.NOMINAL)
        val flags = fullFlags()

        val mode1 = mgr.evaluate(base.copy(gpuFrameLatencyMs = 17.8))
        assertEquals(RuntimeQualityMode.BALANCED, mode1)
        assertFalse(ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, mode1, flags).liveBloomEnabled)

        listOf(19.0, 15.0, 18.8, 15.5, 19.2).forEach { gpuMs ->
            val mode = mgr.evaluate(base.copy(gpuFrameLatencyMs = gpuMs))
            assertEquals(RuntimeQualityMode.BALANCED, mode)
            assertFalse(ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, mode, flags).liveBloomEnabled)
        }

        assertEquals(RuntimeQualityMode.CONSERVATIVE, mgr.evaluate(base.copy(gpuFrameLatencyMs = 26.0)))
        assertEquals(RuntimeQualityMode.SAFE, mgr.evaluate(base.copy(isLowMemoryActive = true)))
    }

    @Test
    fun `low-light 16-17 fps sensor AE stays BALANCED instead of trapping in SAFE`() {
        val mgr = RuntimePerformanceManager(initialMode = RuntimeQualityMode.FULL)
        val indoorNight = RuntimeTelemetrySample(
            previewFps = 16.8,
            gpuFrameLatencyMs = 4.8,
            aiLatencyMs = 1.2,
            availableRamMb = 2200L,
            totalRamMb = 5572L,
            heapUsedRatio = 0.25f,
            thermalTier = BridgeThermalTier.NOMINAL,
        )
        assertEquals(RuntimeQualityMode.BALANCED, mgr.evaluate(indoorNight))
    }

    @Test
    fun `ProcessingProfileFactory enforces STANDARD baseline and ADVANCED graceful fallbacks`() {
        val flags = fullFlags()
        val stdFull = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, flags)
        assertEquals(17, stdFull.lutDimension)
        assertFalse(stdFull.useRgba16f)
        assertFalse(stdFull.liveBloomEnabled)
        assertTrue(stdFull.captureBloomEnabled)
        assertEquals(SegmentationProfileTier.BASIC, stdFull.segmentationTier)
        assertEquals(HdrBackendTier.STANDARD_BRACKET, stdFull.hdrTier)

        val advFull = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.FULL, flags)
        assertEquals(32, advFull.lutDimension)
        assertTrue(advFull.useRgba16f)
        assertTrue(advFull.liveBloomEnabled)
        assertEquals(SegmentationProfileTier.ENHANCED, advFull.segmentationTier)
        assertTrue(advFull.portraitRefinementEnabled)
        assertEquals(HdrBackendTier.ADVANCED_HDR, advFull.hdrTier)

        val advBalanced = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.BALANCED, flags)
        assertFalse(advBalanced.liveBloomEnabled)
        assertTrue(advBalanced.captureBloomEnabled)

        val advSafe = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.SAFE, flags)
        assertEquals(SegmentationProfileTier.DISABLED, advSafe.segmentationTier)
        assertEquals(HdrBackendTier.OFF, advSafe.hdrTier)
        assertFalse(advSafe.enableLocalLightMap)
        assertFalse(advSafe.captureBloomEnabled)

        val partialFlags = flags.copy(supports32CubeLut = false, supportsRgba16fFbo = false, supportsAdvancedHdr = false)
        val advFallback = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.FULL, partialFlags)
        assertEquals(17, advFallback.lutDimension)
        assertFalse(advFallback.useRgba16f)
        assertEquals(HdrBackendTier.STANDARD_BRACKET, advFallback.hdrTier)
    }
}
