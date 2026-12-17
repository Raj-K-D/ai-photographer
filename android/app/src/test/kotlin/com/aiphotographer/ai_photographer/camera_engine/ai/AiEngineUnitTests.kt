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

    private fun prefs(
        mood: BridgeMood = BridgeMood.AUTO,
        hdr: BridgeHdrMode = BridgeHdrMode.AUTO,
        bypass: Boolean = false,
    ) = LookPreferencesDto(mood = mood, hdrMode = hdr, portraitBokehOptIn = false, rawPreviewBypass = bypass)

    @Test
    fun `shared DecisionEngine produces identical decisions and uniforms across STANDARD and ADVANCED`() {
        val fullFlags = FeatureCapabilityFlags(supportsAdvancedHdr = true, supportsRgba16fFbo = true)
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, fullFlags)
        val advProfile = ProcessingProfileFactory.create(ProcessingSystem.ADVANCED, RuntimeQualityMode.FULL, fullFlags)

        val stats = FrameColorStats(avgLuma = 0.42, p05 = 0.08, p50 = 0.44, p95 = 0.80, rMean = 0.42, gMean = 0.42, bMean = 0.42)
        val dStd = DecisionEngine.decide(stats, prefs(), stdProfile)
        val dAdv = DecisionEngine.decide(stats, prefs(), advProfile)

        assertEquals(dStd.sceneLabel, dAdv.sceneLabel)
        assertEquals(dStd.moodApplied, dAdv.moodApplied)
        assertEquals(dStd.shouldUseHdr, dAdv.shouldUseHdr)
        assertEquals(dStd.uniforms, dAdv.uniforms)
    }

    @Test
    fun `adaptive WB does not force warmth onto neutral scenes and cools warm casts gently`() {
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())

        val neutralDaylight = FrameColorStats(avgLuma = 0.52, p05 = 0.16, p50 = 0.52, p95 = 0.84, rMean = 0.52, gMean = 0.52, bMean = 0.52)
        val dNeutral = DecisionEngine.decide(neutralDaylight, prefs(), stdProfile)
        assertTrue(kotlin.math.abs(dNeutral.uniforms.warmth) <= 0.05f)
        assertEquals(BridgeMood.NATURAL, dNeutral.effectiveMood)

        val coolShade = FrameColorStats(avgLuma = 0.48, p05 = 0.10, p50 = 0.47, p95 = 0.82, rMean = 0.41, gMean = 0.47, bMean = 0.57)
        val dCool = DecisionEngine.decide(coolShade, prefs(), stdProfile)
        assertTrue(dCool.uniforms.warmth > 0.05f)

        val alreadyWarmIndoor = FrameColorStats(avgLuma = 0.50, p05 = 0.10, p50 = 0.50, p95 = 0.86, rMean = 0.59, gMean = 0.48, bMean = 0.37)
        val dWarm = DecisionEngine.decide(alreadyWarmIndoor, prefs(), stdProfile)
        assertTrue(dWarm.uniforms.warmth < 0.0f)
    }

    @Test
    fun `mood selector and skin-tone protection and bypass behave as specified`() {
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())
        val stats = FrameColorStats(avgLuma = 0.50, p05 = 0.10, p50 = 0.50, p95 = 0.88, rMean = 0.50, gMean = 0.50, bMean = 0.50)

        val dBw = DecisionEngine.decide(stats, prefs(mood = BridgeMood.BW), stdProfile)
        assertEquals(3, dBw.uniforms.lutIndex)
        assertEquals(-1.0f, dBw.uniforms.saturation, 1e-5f)

        val dStudio = DecisionEngine.decide(stats, prefs(mood = BridgeMood.STUDIO), stdProfile)
        assertEquals(1, dStudio.uniforms.lutIndex)
        assertTrue(dStudio.uniforms.skinProtect >= 0.85f)

        val dBypass = DecisionEngine.decide(stats, prefs(bypass = true), stdProfile)
        assertEquals(1.0f, dBypass.uniforms.bypass, 1e-5f)
    }

    @Test
    fun `HDR control honors OFF, ON, AUTO and SAFE profile gate`() {
        val stdFull = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())
        val stdSafe = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.SAFE, FeatureCapabilityFlags())
        val highContrast = FrameColorStats(avgLuma = 0.35, p05 = 0.04, p50 = 0.32, p95 = 0.92, rMean = 0.35, gMean = 0.35, bMean = 0.35)
        val flat = FrameColorStats(avgLuma = 0.55, p05 = 0.45, p50 = 0.55, p95 = 0.65, rMean = 0.55, gMean = 0.55, bMean = 0.55)

        assertFalse(DecisionEngine.decide(highContrast, prefs(hdr = BridgeHdrMode.OFF), stdFull).shouldUseHdr)
        assertTrue(DecisionEngine.decide(flat, prefs(hdr = BridgeHdrMode.ON), stdFull).shouldUseHdr)
        assertEquals(HdrBackendTier.OFF, stdSafe.hdrTier)
        assertFalse(DecisionEngine.decide(highContrast, prefs(hdr = BridgeHdrMode.ON), stdSafe).shouldUseHdr)
        assertFalse(DecisionEngine.decide(flat, prefs(hdr = BridgeHdrMode.AUTO), stdFull).shouldUseHdr)
    }
}
