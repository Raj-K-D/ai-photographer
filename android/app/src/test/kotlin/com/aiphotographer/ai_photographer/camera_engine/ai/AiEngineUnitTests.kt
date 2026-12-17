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
        val ctx = SceneAiContext(faceCount = 1, faceSizeNorm = 0.08f, faceLuma = 0.40, bgLuma = 0.50, sceneTags = setOf("Person"))
        val dStd = DecisionEngine.decide(stats, ctx, prefs(), stdProfile)
        val dAdv = DecisionEngine.decide(stats, ctx, prefs(), advProfile)

        assertEquals(dStd.sceneLabel, dAdv.sceneLabel)
        assertEquals(dStd.moodApplied, dAdv.moodApplied)
        assertEquals(dStd.shouldUseHdr, dAdv.shouldUseHdr)
        assertEquals(dStd.uniforms, dAdv.uniforms)
    }

    @Test
    fun `smart AI adapts to distant portrait, backlit portrait, nature sky, and low light`() {
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())

        // Distant person (>2m): small face -> crisp subject sharpen + clarity + skin protect
        val distantPortrait = DecisionEngine.decide(
            FrameColorStats(avgLuma = 0.50, p05 = 0.12, p50 = 0.50, p95 = 0.86, rMean = 0.50, gMean = 0.50, bMean = 0.50),
            SceneAiContext(faceCount = 1, faceSizeNorm = 0.06f, faceLuma = 0.48, bgLuma = 0.54, sceneTags = setOf("Person")),
            prefs(),
            stdProfile,
        )
        assertEquals("Portrait", distantPortrait.sceneLabel)
        assertTrue(distantPortrait.uniforms.sharpenAmount >= 0.45f)
        assertTrue(distantPortrait.uniforms.clarity >= 0.18f)
        assertTrue(distantPortrait.uniforms.skinProtect >= 0.85f)

        // Backlit portrait -> recovers face shadows + rolls off bright background
        val backlit = DecisionEngine.decide(
            FrameColorStats(avgLuma = 0.55, p05 = 0.06, p50 = 0.52, p95 = 0.94, rMean = 0.55, gMean = 0.55, bMean = 0.55),
            SceneAiContext(faceCount = 1, faceSizeNorm = 0.14f, faceLuma = 0.24, bgLuma = 0.80),
            prefs(),
            stdProfile,
        )
        assertEquals("Backlit Portrait", backlit.sceneLabel)
        assertTrue(backlit.uniforms.shadowLift >= 0.20f)
        assertTrue(backlit.uniforms.exposureGain > 0.05f)
        assertTrue(backlit.uniforms.highlightRolloff >= 0.55f)

        // Nature / Sky -> crisp vibrance, neutral warmth, NATURAL mood
        val nature = DecisionEngine.decide(
            FrameColorStats(avgLuma = 0.54, p05 = 0.14, p50 = 0.54, p95 = 0.88, rMean = 0.49, gMean = 0.55, bMean = 0.58),
            SceneAiContext(sceneTags = setOf("Sky", "Plant")),
            prefs(),
            stdProfile,
        )
        assertEquals("Nature / Sky", nature.sceneLabel)
        assertEquals(BridgeMood.NATURAL, nature.effectiveMood)
        assertTrue(nature.uniforms.vibrance >= 0.22f)
        assertTrue(nature.uniforms.warmth <= 0.10f)

        // Low light -> suppresses excessive sharpen so sensor grain isn't amplified
        val night = DecisionEngine.decide(
            FrameColorStats(avgLuma = 0.16, p05 = 0.02, p50 = 0.15, p95 = 0.48, rMean = 0.18, gMean = 0.16, bMean = 0.13),
            SceneAiContext(),
            prefs(),
            stdProfile,
        )
        assertEquals("Low Light", night.sceneLabel)
        assertTrue(night.uniforms.sharpenAmount <= 0.24f)
    }

    @Test
    fun `adaptive WB does not force warmth onto neutral scenes and cools warm casts gently`() {
        val stdProfile = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())

        val neutralDaylight = FrameColorStats(avgLuma = 0.52, p05 = 0.16, p50 = 0.52, p95 = 0.84, rMean = 0.52, gMean = 0.52, bMean = 0.52)
        val dNeutral = DecisionEngine.decide(neutralDaylight, SceneAiContext(), prefs(), stdProfile)
        assertTrue(kotlin.math.abs(dNeutral.uniforms.warmth) <= 0.05f)
        assertEquals(BridgeMood.NATURAL, dNeutral.effectiveMood)

        val coolShade = FrameColorStats(avgLuma = 0.48, p05 = 0.10, p50 = 0.47, p95 = 0.82, rMean = 0.41, gMean = 0.47, bMean = 0.57)
        val dCool = DecisionEngine.decide(coolShade, SceneAiContext(), prefs(), stdProfile)
        assertTrue(dCool.uniforms.warmth > 0.05f)

        val alreadyWarmIndoor = FrameColorStats(avgLuma = 0.50, p05 = 0.10, p50 = 0.50, p95 = 0.86, rMean = 0.59, gMean = 0.48, bMean = 0.37)
        val dWarm = DecisionEngine.decide(alreadyWarmIndoor, SceneAiContext(), prefs(), stdProfile)
        assertTrue(dWarm.uniforms.warmth < 0.0f)
    }

    @Test
    fun `HDR control honors OFF, ON, AUTO and SAFE profile gate`() {
        val stdFull = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())
        val stdSafe = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.SAFE, FeatureCapabilityFlags())
        val highContrast = FrameColorStats(avgLuma = 0.35, p05 = 0.04, p50 = 0.32, p95 = 0.92, rMean = 0.35, gMean = 0.35, bMean = 0.35)
        val flat = FrameColorStats(avgLuma = 0.55, p05 = 0.45, p50 = 0.55, p95 = 0.65, rMean = 0.55, gMean = 0.55, bMean = 0.55)

        assertFalse(DecisionEngine.decide(highContrast, SceneAiContext(), prefs(hdr = BridgeHdrMode.OFF), stdFull).shouldUseHdr)
        assertTrue(DecisionEngine.decide(flat, SceneAiContext(), prefs(hdr = BridgeHdrMode.ON), stdFull).shouldUseHdr)
        assertEquals(HdrBackendTier.OFF, stdSafe.hdrTier)
        assertFalse(DecisionEngine.decide(highContrast, SceneAiContext(), prefs(hdr = BridgeHdrMode.ON), stdSafe).shouldUseHdr)
        assertFalse(DecisionEngine.decide(flat, SceneAiContext(), prefs(hdr = BridgeHdrMode.AUTO), stdFull).shouldUseHdr)
    }

    @Test
    fun `detects over 2m tiny distant faces and smart scene moods for food and outdoor`() {
        val stdFull = ProcessingProfileFactory.create(ProcessingSystem.STANDARD, RuntimeQualityMode.FULL, FeatureCapabilityFlags())
        val baseStats = FrameColorStats(avgLuma = 0.48, p05 = 0.18, p50 = 0.48, p95 = 0.72, rMean = 0.48, gMean = 0.48, bMean = 0.48)

        // ~4% x 4.5% face at >2.5m (area = 0.0018) triggers isDistantPortrait + Studio + extra sharpen
        val farPerson = DecisionEngine.decide(
            baseStats,
            SceneAiContext(faceCount = 1, faceSizeNorm = 0.0018f, faceLuma = 0.45, bgLuma = 0.50),
            prefs(),
            stdFull,
        )
        assertEquals("Portrait", farPerson.sceneLabel)
        assertEquals(BridgeMood.STUDIO, farPerson.effectiveMood)
        assertTrue(farPerson.uniforms.sharpenAmount >= 0.52f)
        assertTrue(farPerson.uniforms.clarity >= 0.28f)

        val food = DecisionEngine.decide(
            baseStats,
            SceneAiContext(sceneTags = setOf("Dish", "Coffee")),
            prefs(),
            stdFull,
        )
        assertEquals("Food", food.sceneLabel)
        assertEquals(BridgeMood.COZY, food.effectiveMood)

        val outdoor = DecisionEngine.decide(
            baseStats,
            SceneAiContext(sceneTags = setOf("Outdoor", "Mountain")),
            prefs(),
            stdFull,
        )
        assertEquals("Nature / Sky", outdoor.sceneLabel)
        assertEquals(BridgeMood.NATURAL, outdoor.effectiveMood)
    }
}
