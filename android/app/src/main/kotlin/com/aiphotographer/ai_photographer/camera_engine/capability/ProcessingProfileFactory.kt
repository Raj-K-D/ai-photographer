package com.aiphotographer.ai_photographer.camera_engine.capability

/**
 * Produces ProcessingProfile instances gated by both RuntimeQualityMode and independent FeatureCapabilityFlags.
 */
object ProcessingProfileFactory {

    fun create(
        system: ProcessingSystem,
        qualityMode: RuntimeQualityMode,
        flags: FeatureCapabilityFlags,
    ): ProcessingProfile = when (system) {
        ProcessingSystem.STANDARD -> buildStandard(qualityMode, flags)
        ProcessingSystem.ADVANCED -> buildAdvanced(qualityMode, flags)
    }

    fun createFromSnapshot(snapshot: DeviceCapabilitySnapshot, qualityMode: RuntimeQualityMode): ProcessingProfile {
        val sel = DevicePerformanceTierSelector.evaluate(snapshot)
        return create(sel.system, qualityMode, sel.featureFlags)
    }

    fun createDefaultStandard(): ProcessingProfile =
        create(ProcessingSystem.STANDARD, RuntimeQualityMode.BALANCED, FeatureCapabilityFlags())

    private fun buildStandard(mode: RuntimeQualityMode, flags: FeatureCapabilityFlags): ProcessingProfile {
        val notSafe = mode != RuntimeQualityMode.SAFE
        val cadence = when (mode) {
            RuntimeQualityMode.FULL -> AiCadenceProfile(12, 900L, 180L, true, true, true)
            RuntimeQualityMode.BALANCED -> AiCadenceProfile(10, 1100L, 220L, true, true, true)
            RuntimeQualityMode.CONSERVATIVE -> AiCadenceProfile(8, 1500L, 320L, true, true, true)
            RuntimeQualityMode.SAFE -> AiCadenceProfile(5, 2500L, 0L, true, false, false)
        }
        return ProcessingProfile(
            system = ProcessingSystem.STANDARD,
            qualityMode = mode,
            lutDimension = 17,
            useRgba16f = false,
            aiCadence = cadence,
            liveBloomEnabled = false,
            captureBloomEnabled = flags.supportsCaptureBloom && notSafe,
            segmentationTier = if (notSafe) SegmentationProfileTier.BASIC else SegmentationProfileTier.DISABLED,
            portraitRefinementEnabled = false,
            hdrTier = if (notSafe) HdrBackendTier.STANDARD_BRACKET else HdrBackendTier.OFF,
            enableLocalLightMap = notSafe,
            enableDithering = notSafe,
            featureFlags = flags,
        )
    }

    private fun buildAdvanced(mode: RuntimeQualityMode, flags: FeatureCapabilityFlags): ProcessingProfile {
        val allowHigh = mode == RuntimeQualityMode.FULL || mode == RuntimeQualityMode.BALANCED
        val notSafe = mode != RuntimeQualityMode.SAFE
        val cadence = when (mode) {
            RuntimeQualityMode.FULL -> AiCadenceProfile(if (flags.supportsHighCadenceAi) 15 else 12, 500L, 100L, true, true, true)
            RuntimeQualityMode.BALANCED -> AiCadenceProfile(12, 750L, 140L, true, true, true)
            RuntimeQualityMode.CONSERVATIVE -> AiCadenceProfile(8, 1200L, 240L, true, true, true)
            RuntimeQualityMode.SAFE -> AiCadenceProfile(5, 2500L, 0L, true, false, false)
        }
        return ProcessingProfile(
            system = ProcessingSystem.ADVANCED,
            qualityMode = mode,
            lutDimension = if (allowHigh && flags.supports32CubeLut) 32 else 17,
            useRgba16f = allowHigh && flags.supportsRgba16fFbo,
            aiCadence = cadence,
            liveBloomEnabled = mode == RuntimeQualityMode.FULL && flags.supportsAdaptiveLiveBloom,
            captureBloomEnabled = flags.supportsCaptureBloom && notSafe,
            segmentationTier = when {
                !notSafe -> SegmentationProfileTier.DISABLED
                allowHigh && flags.supportsEnhancedSegmentation -> SegmentationProfileTier.ENHANCED
                else -> SegmentationProfileTier.BASIC
            },
            portraitRefinementEnabled = allowHigh && flags.supportsPortraitRefinement,
            hdrTier = when {
                !notSafe -> HdrBackendTier.OFF
                allowHigh && flags.supportsAdvancedHdr -> HdrBackendTier.ADVANCED_HDR
                else -> HdrBackendTier.STANDARD_BRACKET
            },
            enableLocalLightMap = notSafe,
            enableDithering = notSafe,
            featureFlags = flags,
        )
    }
}
