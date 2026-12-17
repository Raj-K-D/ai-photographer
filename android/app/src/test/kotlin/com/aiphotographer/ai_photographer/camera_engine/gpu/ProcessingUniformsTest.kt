package com.aiphotographer.ai_photographer.camera_engine.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

class ProcessingUniformsTest {

    @Test
    fun `clamped bounds enforce safe shader uniform limits`() {
        val extreme = ProcessingUniforms(
            lutIndex = 9,
            lutStrength = 2.0f,
            exposureGain = 5.0f,
            contrast = 2.0f,
            saturation = -3.0f,
            warmth = 4.0f,
            tint = -4.0f,
            skinProtect = 2.0f,
            highlightRolloff = -1.0f,
            shadowLift = 2.0f,
            sharpenAmount = 3.0f,
            clarity = 3.0f,
            vibrance = 3.0f,
            bypass = 1.0f,
        ).clamped()

        assertEquals(3, extreme.lutIndex)
        assertEquals(1.0f, extreme.lutStrength, 1e-6f)
        assertTrue(extreme.exposureGain <= 1.2f)
        assertTrue(extreme.contrast <= 0.8f)
        assertTrue(extreme.saturation >= -1.0f)
        assertTrue(extreme.warmth <= 1.0f)
        assertTrue(extreme.tint >= -1.0f)
        assertEquals(1.0f, extreme.skinProtect, 1e-6f)
        assertEquals(0.0f, extreme.highlightRolloff, 1e-6f)
        assertEquals(1.0f, extreme.sharpenAmount, 1e-6f)
        assertEquals(0.6f, extreme.clarity, 1e-6f)
        assertEquals(0.8f, extreme.vibrance, 1e-6f)
        assertEquals(1.0f, extreme.bypass, 1e-6f)
    }

    @Test
    fun `UniformSmoother interpolates smoothly while snapping bypass immediately`() {
        val smoother = UniformSmoother(alpha = 0.25f)
        val initial = ProcessingUniforms.DEFAULT_BALANCED
        smoother.stepToward(initial, snapImmediate = true)

        val target = initial.copy(warmth = 0.4f, exposureGain = 0.4f, bypass = 1.0f)
        val stepped = smoother.stepToward(target)

        assertEquals(0.10f, stepped.warmth, 1e-4f)
        assertEquals(0.10f, stepped.exposureGain, 1e-4f)
        assertEquals(1.0f, stepped.bypass, 1e-6f)
    }

    @Test
    fun `applyUserEditOffsets and Properties round-trip preserve sharpening and skin protection`() {
        val base = ProcessingUniforms.DEFAULT_BALANCED.copy(lutIndex = 0, skinProtect = 0.85f, sharpenAmount = 0.48f, clarity = 0.24f)
        val props = Properties().also { base.writeToProperties(it) }
        val reloaded = ProcessingUniforms.fromProperties(props)
        assertEquals(0.48f, reloaded.sharpenAmount, 1e-5f)
        assertEquals(0.24f, reloaded.clarity, 1e-5f)

        val bw = base.withUserOffsets(overrideLutIndex = 3, warmthOffset = 0.3f)
        assertEquals(-1.0f, bw.saturation, 1e-5f)
        assertEquals(0.0f, bw.skinProtect, 1e-5f)
        assertEquals(0.0f, bw.warmth, 1e-5f)
    }
}
