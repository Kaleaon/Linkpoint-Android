package app.linkpoint.core.scene

import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.Env
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VisualComfortPolicyTest {

    private fun eval(
        anim: TextureAnimParams,
        timeSeconds: Float,
        out: FloatArray,
        comfort: VisualComfortSettings,
    ) {
        anim.evaluateUv(
            baseRepeatU = 1f,
            baseRepeatV = 1f,
            baseOffsetU = 0f,
            baseOffsetV = 0f,
            baseRotation = 0f,
            faceIndex = 0,
            timeSeconds = timeSeconds,
            out = out,
            comfortSettings = comfort,
        )
    }

    @Test
    fun discreteStrobeFlipRateIsCappedToTwoHzInComfortAndFrozenInStrict() {
        val strobeAnim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 4,
            sizeY = 2,
            start = 0f,
            length = 8f,
            rate = 12f, // 12 Hz discrete frame flip
        )
        assertEquals(12f, strobeAnim.effectiveDiscreteFlipRateHz(), 1e-4f)

        val offOutA = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val offOutB = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val comfortOutA = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val comfortOutB = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val strictOutA = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val strictOutB = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)

        // Over 0.25s: at 12 Hz OFF advances 3 frames; at 2 Hz COMFORT stays on frame 0 (0.25 * 2 = 0.5 -> floor 0)
        // Over 0.6s: at 2 Hz COMFORT advances to frame 1 (0.6 * 2 = 1.2 -> floor 1)
        eval(strobeAnim, 0.0f, offOutA, VisualComfortSettings.OFF)
        eval(strobeAnim, 0.25f, offOutB, VisualComfortSettings.OFF)
        assertTrue(
            "OFF mode should allow rapid frame flips",
            offOutA[2] != offOutB[2] || offOutA[3] != offOutB[3],
        )

        eval(strobeAnim, 0.0f, comfortOutA, VisualComfortSettings.COMFORT)
        eval(strobeAnim, 0.25f, comfortOutB, VisualComfortSettings.COMFORT)
        assertEquals("COMFORT should hold frame 0 at 0.25s under 2 Hz cap", comfortOutA[2], comfortOutB[2], 1e-5f)
        assertEquals("COMFORT should hold frame 0 at 0.25s under 2 Hz cap", comfortOutA[3], comfortOutB[3], 1e-5f)

        val comfortOutLater = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        eval(strobeAnim, 0.6f, comfortOutLater, VisualComfortSettings.COMFORT)
        assertTrue(
            "COMFORT should advance to frame 1 after 0.5s at 2 Hz",
            comfortOutA[2] != comfortOutLater[2] || comfortOutA[3] != comfortOutLater[3],
        )

        // STRICT freezes discrete frame flips across all timestamps.
        eval(strobeAnim, 0.0f, strictOutA, VisualComfortSettings.STRICT)
        eval(strobeAnim, 2.75f, strictOutB, VisualComfortSettings.STRICT)
        assertEquals(strictOutA[2], strictOutB[2], 1e-5f)
        assertEquals(strictOutA[3], strictOutB[3], 1e-5f)
    }

    @Test
    fun smoothScrollingTexturesArePreservedInComfortAndStrict() {
        val smoothWater = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 1,
            sizeY = 1,
            start = 0f,
            length = 1f,
            rate = 0.4f,
        )
        assertEquals(0f, smoothWater.effectiveDiscreteFlipRateHz(), 1e-5f)

        val offOut = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val comfortOut = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val strictOut = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)

        eval(smoothWater, 1.25f, offOut, VisualComfortSettings.OFF)
        eval(smoothWater, 1.25f, comfortOut, VisualComfortSettings.COMFORT)
        eval(smoothWater, 1.25f, strictOut, VisualComfortSettings.STRICT)

        assertEquals(offOut[2], comfortOut[2], 1e-5f)
        assertEquals(offOut[2], strictOut[2], 1e-5f)
        assertTrue("Smooth scroll must actually advance U offset", abs(comfortOut[2]) > 0.1f)
    }

    @Test
    fun resolvePostProcessSwitchesToInterpolateInComfortAndDisablesBloomInStrict() {
        val aurora = AuroraRenderSettings(bloomStrength = 0.6f)
        val offPlan = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = aurora,
            auroraFrame = null,
            visualComfort = VisualComfortSettings.OFF,
        )
        assertTrue(offPlan.bloomEnabled)
        assertTrue(offPlan.bloomAdditive)
        assertTrue(offPlan.bloomStrength > VisualComfortSettings.COMFORT.maxBloomStrength)

        val comfortPlan = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = aurora,
            auroraFrame = null,
            visualComfort = VisualComfortSettings.COMFORT,
        )
        assertTrue(comfortPlan.bloomEnabled)
        assertFalse("COMFORT glare ceiling must use INTERPOLATE bloom", comfortPlan.bloomAdditive)
        assertTrue(
            "COMFORT bloom strength must not exceed cap",
            comfortPlan.bloomStrength <= VisualComfortSettings.COMFORT.maxBloomStrength + 1e-5f,
        )

        val strictPlan = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = aurora,
            auroraFrame = null,
            visualComfort = VisualComfortSettings.STRICT,
        )
        assertFalse("STRICT must disable bloom completely", strictPlan.bloomEnabled)
        assertEquals(0f, strictPlan.bloomStrength, 1e-5f)
    }

    @Test
    fun resolveSunLightIntensityDampensOrSuppressesLightningAndSlewLimiterRampsSmoothly() {
        val sky = Env.DEFAULT_SKY
        val baseSun = FilamentRenderPolicy.resolveSunLightIntensity(
            sky = sky,
            baseSunIntensity = 100_000f,
            lightningBoost = 0f,
            visualComfort = VisualComfortSettings.OFF,
        )
        val offLightning = FilamentRenderPolicy.resolveSunLightIntensity(
            sky = sky,
            baseSunIntensity = 100_000f,
            lightningBoost = 1f,
            visualComfort = VisualComfortSettings.OFF,
        )
        val comfortLightning = FilamentRenderPolicy.resolveSunLightIntensity(
            sky = sky,
            baseSunIntensity = 100_000f,
            lightningBoost = 1f,
            visualComfort = VisualComfortSettings.COMFORT,
        )
        val strictLightning = FilamentRenderPolicy.resolveSunLightIntensity(
            sky = sky,
            baseSunIntensity = 100_000f,
            lightningBoost = 1f,
            visualComfort = VisualComfortSettings.STRICT,
        )

        assertTrue(offLightning > comfortLightning)
        assertTrue(comfortLightning > strictLightning)
        assertEquals(baseSun, strictLightning, 1e-3f)

        // Slew limiter ramps smoothly across frames instead of jumping 60,000 lux in one frame.
        val current = 20_000f
        val target = 80_000f
        val stepped = VisualComfortSettings.slewLimitSunIntensity(
            current = current,
            target = target,
            dtSeconds = 0.1f,
            maxDeltaPerSecond = VisualComfortSettings.COMFORT.maxSunIntensitySlewPerSecond,
        )
        val expectedMax = current + VisualComfortSettings.COMFORT.maxSunIntensitySlewPerSecond * 0.1f
        assertEquals(expectedMax, stepped, 1e-2f)
        assertTrue(stepped < target)
    }
}
