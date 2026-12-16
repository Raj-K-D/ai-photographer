package com.aiphotographer.ai_photographer.camera_engine.ai

import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeHdrMode
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.FeatureCapabilityFlags
import com.aiphotographer.ai_photographer.camera_engine.capability.HdrBackendTier
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingSystem
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEngineUnitTests {

    private fun autoPrefs(hdr: BridgeHdrMode = BridgeHdrMode.AUTO, mood: BridgeMood = BridgeMood.AUTO) =
        LookPreferencesDto(mood = mood, hdrMode = hdr, portraitBokehOptIn = false, rawPreviewBypass = false)

    @Test
    fun `shared DecisionEngine produces identical photography decisions across STANDARD and ADVANCED`() {
        val fullFlags = FeatureCapabilityFlags(supportsAdvancedHdr = true, supportsRgba16fFbo = true)
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, fullFlags)
        val advProfile = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.FULL, fullFlags)

        val dStd = DecisionEngine.decide(avgLuma = 0.42, dynamicRangeSpread = 0.72, prefs = autoPrefs(), profile = stdProfile)
        val dAdv = DecisionEngine.decide(avgLuma = 0.42, dynamicRangeSpread = 0.72, prefs = autoPrefs(), profile = advProfile)

        assertEquals(dStd.sceneLabel, dAdv.sceneLabel)
        assertEquals(dStd.moodApplied, dAdv.moodApplied)
        assertEquals(dStd.hdrRecommended, dAdv.hdrRecommended)
        assertEquals(dStd.shouldUseHdr, dAdv.shouldUseHdr)
        assertEquals(dStd.evBiasStops, dAdv.evBiasStops, 1e-6)
    }

    @Test
    fun `HDR control honors OFF, ON, AUTO and SAFE profile gate`() {
        val stdFull = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())
        val stdSafe = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.SAFE, FeatureCapabilityFlags())

        val dOff = DecisionEngine.decide(0.20, 0.85, autoPrefs(BridgeHdrMode.OFF), stdFull)
        assertFalse(dOff.shouldUseHdr)

        val dOn = DecisionEngine.decide(0.55, 0.25, autoPrefs(BridgeHdrMode.ON), stdFull)
        assertTrue(dOn.shouldUseHdr)

        val dSafeOn = DecisionEngine.decide(0.55, 0.85, autoPrefs(BridgeHdrMode.ON), stdSafe)
        assertEquals(HdrBackendTier.OFF, stdSafe.hdrTier)
        assertFalse(dSafeOn.shouldUseHdr)

        val dAutoBalanced = DecisionEngine.decide(0.55, 0.20, autoPrefs(BridgeHdrMode.AUTO), stdFull)
        assertFalse(dAutoBalanced.hdrRecommended)
        assertFalse(dAutoBalanced.shouldUseHdr)
    }
}
