package app.linkpoint.core

import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.PROBE_SH_LUMINANCE_SCALE
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.clampBounceLightLevel
import app.linkpoint.core.scene.exposureLuminanceProxy
import app.linkpoint.core.scene.localExposureLuminanceProxy
import app.linkpoint.core.scene.localLightExposureContribution
import app.linkpoint.core.scene.localLightsExposureLuminance
import app.linkpoint.core.scene.luminance709
import app.linkpoint.core.scene.probeLuminanceFromSh
import app.linkpoint.core.scene.resolveBounceLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Afterlight-study interior bounce tint + adaptive exposure
 * (core/scene/InteriorLight.kt): ladder gating, tint scaling by
 * available light and ambient headroom, slow-refresh smoothing, and
 * the asymmetric eye-adaptation state machine.
 */
class InteriorLightTest {
    private val daylightAmbient = floatArrayOf(0.35f, 0.38f, 0.45f)
    private val daylightSun = floatArrayOf(0.9f, 0.85f, 0.75f)
    private val blueSky = floatArrayOf(0.36f, 0.56f, 0.86f)

    @Test
    fun ladderClampsAndResolves() {
        assertEquals(BOUNCE_LIGHT_OFF, clampBounceLightLevel(-3))
        assertEquals(BOUNCE_LIGHT_STRONG, clampBounceLightLevel(99))
        assertFalse(resolveBounceLight(BOUNCE_LIGHT_OFF).enabled)
        assertTrue(resolveBounceLight(BOUNCE_LIGHT_TINT).enabled)
        assertTrue(
            resolveBounceLight(BOUNCE_LIGHT_STRONG).strength >
                resolveBounceLight(BOUNCE_LIGHT_TINT).strength,
        )
        assertTrue(
            resolveBounceLight(BOUNCE_LIGHT_STRONG).refreshTauSeconds <
                resolveBounceLight(BOUNCE_LIGHT_TINT).refreshTauSeconds,
        )
    }

    @Test
    fun offReturnsAmbientUnchanged() {
        val bounce = BounceLight()
        val out = bounce.update(BOUNCE_LIGHT_OFF, daylightAmbient, daylightSun, blueSky, 1f)
        assertEquals(daylightAmbient[0], out[0], 1e-6f)
        assertEquals(daylightAmbient[1], out[1], 1e-6f)
        assertEquals(daylightAmbient[2], out[2], 1e-6f)
    }

    @Test
    fun tintLiftsDarkAmbientTowardDominantColour() {
        val bounce = BounceLight()
        val darkAmbient = floatArrayOf(0.05f, 0.05f, 0.06f)
        val out = bounce.update(BOUNCE_LIGHT_TINT, darkAmbient, daylightSun, blueSky, 1f)
        // Lifted on every channel, blue most (sky-dominant tint).
        assertTrue(out[0] > darkAmbient[0])
        assertTrue(out[1] > darkAmbient[1])
        assertTrue(out[2] > darkAmbient[2])
        assertTrue(out[2] - darkAmbient[2] > out[0] - darkAmbient[0])
        // Bounded: never a daylight ambient out of a dark room.
        assertTrue(luminance709(out[0], out[1], out[2]) < 0.35f)
    }

    @Test
    fun nightBouncesAlmostNothing() {
        val bounce = BounceLight()
        val nightAmbient = floatArrayOf(0.01f, 0.01f, 0.015f)
        val moon = floatArrayOf(0.008f, 0.008f, 0.015f)
        val nightSky = floatArrayOf(0.01f, 0.015f, 0.04f)
        val out = bounce.update(BOUNCE_LIGHT_STRONG, nightAmbient, moon, nightSky, 1f)
        assertTrue(luminance709(out[0], out[1], out[2]) < 0.05f)
    }

    @Test
    fun brightAmbientNeedsNoLift() {
        val bounce = BounceLight()
        val bright = floatArrayOf(0.85f, 0.88f, 0.92f)
        val out = bounce.update(BOUNCE_LIGHT_STRONG, bright, daylightSun, blueSky, 1f)
        assertEquals(bright[0], out[0], 0.02f)
        assertEquals(bright[1], out[1], 0.02f)
        assertEquals(bright[2], out[2], 0.02f)
    }

    @Test
    fun tintSmoothsAcrossSkyChanges() {
        val bounce = BounceLight()
        val darkAmbient = floatArrayOf(0.05f, 0.05f, 0.06f)
        val first = bounce.update(BOUNCE_LIGHT_TINT, darkAmbient, daylightSun, blueSky, 1f)
        // Sky swings warm; one 1s step at tau=4s moves only partway.
        val warmSky = floatArrayOf(0.9f, 0.5f, 0.25f)
        val second = bounce.update(BOUNCE_LIGHT_TINT, darkAmbient, daylightSun, warmSky, 1f)
        assertTrue(second[0] > first[0])
        assertTrue(second[2] < first[2])
        // Repeated steps converge near the warm target.
        var out = second
        repeat(30) { out = bounce.update(BOUNCE_LIGHT_TINT, darkAmbient, daylightSun, warmSky, 1f) }
        assertTrue(out[0] - darkAmbient[0] > out[2] - darkAmbient[2])
    }

    @Test
    fun currentTintExposesIsolatedDeltaAndResetsWhenOff() {
        val bounce = BounceLight()
        val initial = bounce.currentTint()
        assertEquals(0f, initial[0], 1e-6f)
        assertEquals(0f, initial[1], 1e-6f)
        assertEquals(0f, initial[2], 1e-6f)

        val darkAmbient = floatArrayOf(0.05f, 0.05f, 0.06f)
        val tinted = bounce.update(BOUNCE_LIGHT_TINT, darkAmbient, daylightSun, blueSky, 1f)
        val tint1 = bounce.currentTint()
        for (i in 0..2) {
            assertEquals(tinted[i] - darkAmbient[i], tint1[i], 1e-6f)
            assertTrue("tint1[$i] should be positive", tint1[i] > 0f)
        }
        // Defensive copy: mutating returned array must not corrupt internal state.
        tint1[0] = 99f
        assertTrue(bounce.currentTint()[0] < 1f)

        // Stronger preset produces a larger isolated tint delta.
        val strongBounce = BounceLight()
        val _ = strongBounce.update(BOUNCE_LIGHT_STRONG, darkAmbient, daylightSun, blueSky, 1f)
        val tint2 = strongBounce.currentTint()
        for (i in 0..2) {
            assertTrue("strong tint[$i] > mild tint[$i]", tint2[i] > bounce.currentTint()[i])
        }

        // Switching to BOUNCE_LIGHT_OFF resets both ambient output and isolated tint delta.
        val offOut = bounce.update(BOUNCE_LIGHT_OFF, darkAmbient, daylightSun, blueSky, 1f)
        val offTint = bounce.currentTint()
        for (i in 0..2) {
            assertEquals(darkAmbient[i], offOut[i], 1e-6f)
            assertEquals(0f, offTint[i], 1e-6f)
        }
    }

    @Test
    fun exposureProxyTracksAmbientAndSun() {
        val day = exposureLuminanceProxy(daylightAmbient, daylightSun)
        val night = exposureLuminanceProxy(
            floatArrayOf(0.01f, 0.01f, 0.015f),
            floatArrayOf(0.008f, 0.008f, 0.015f),
        )
        assertTrue(day > AdaptiveExposure.REFERENCE_LUMINANCE)
        assertTrue(night < 0.05f)
    }

    @Test
    fun daylightSitsInDeadband() {
        val exposure = AdaptiveExposure()
        val ev = exposure.update(AdaptiveExposure.REFERENCE_LUMINANCE, 5f)
        assertEquals(0f, ev, 1e-6f)
    }

    @Test
    fun brightScenePullsExposureDownFast() {
        val exposure = AdaptiveExposure()
        // 4x reference luminance -> target -2 EV, clamped to MIN_EV.
        var ev = 0f
        repeat(3) { ev = exposure.update(AdaptiveExposure.REFERENCE_LUMINANCE * 4f, 1f) }
        assertTrue(ev <= -1.0f)
        assertTrue(ev >= AdaptiveExposure.MIN_EV)
    }

    @Test
    fun darkSceneRecoversSlowly() {
        val exposure = AdaptiveExposure()
        // Same 3 seconds into darkness moves far less than into brightness.
        var ev = 0f
        repeat(3) { ev = exposure.update(AdaptiveExposure.REFERENCE_LUMINANCE / 4f, 1f) }
        assertTrue(ev > 0.3f)
        assertTrue(ev < 0.85f)
        // Long enough in the dark reaches the clamp.
        repeat(60) { ev = exposure.update(0.01f, 1f) }
        assertEquals(AdaptiveExposure.MAX_EV, ev, AdaptiveExposure.QUANTUM_EV)
    }

    @Test
    fun quantizedEvStepsAreStable() {
        val exposure = AdaptiveExposure()
        val ev = exposure.update(AdaptiveExposure.REFERENCE_LUMINANCE * 1.5f, 0.1f)
        val steps = ev / AdaptiveExposure.QUANTUM_EV
        assertEquals(kotlin.math.round(steps), steps, 1e-4f)
    }

    @Test
    fun resolveAdaptiveExposureEnabledHonorsPreferenceEs3PowerThermalTierAndGovernorCaps() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                "Adaptive exposure should be enabled on $tier when all guards are clear",
                FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
                    requestedEnabled = true,
                    es3Supported = true,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    capOptionalPostFx = RenderTierPolicy.forTier(tier).capOptionalPostFx,
                    allowOptionalPostFx = true,
                ),
            )
        }

        assertFalse(
            "User preference off disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(requestedEnabled = false),
        )
        assertFalse(
            "ES 2.0-only backend disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(es3Supported = false),
        )
        assertFalse(
            "Battery Saver disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(batterySaverEnabled = true),
        )
        assertFalse(
            "Thermal throttling disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(thermalThrottling = true),
        )
        assertFalse(
            "DeviceTier.CONSTRAINED capOptionalPostFx disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
                capOptionalPostFx = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).capOptionalPostFx,
            ),
        )
        assertFalse(
            "Disallowed governor optional post-FX budget disables adaptive exposure",
            FilamentRenderPolicy.resolveAdaptiveExposureEnabled(allowOptionalPostFx = false),
        )
    }

    @Test
    fun probeLuminanceFromShExtractsBand0AndRejectsInvalidArrays() {
        val sh = FloatArray(27).apply {
            this[0] = 0.12f
            this[1] = 0.15f
            this[2] = 0.18f
            this[3] = 99f // Higher-order directional band must not skew DC luminance.
        }
        val expected = luminance709(0.12f, 0.15f, 0.18f) * PROBE_SH_LUMINANCE_SCALE
        assertEquals(expected, probeLuminanceFromSh(sh)!!, 1e-6f)
        assertEquals(null, probeLuminanceFromSh(null))
        assertEquals(null, probeLuminanceFromSh(FloatArray(2)))
        assertEquals(null, probeLuminanceFromSh(floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)))
    }

    @Test
    fun localExposureLuminanceProxyBlendsProbeShAndFallsBackToSky() {
        val skyOnly = exposureLuminanceProxy(daylightAmbient, daylightSun)
        // Outdoors (ambiance = 1, no probe SH, no local lights) matches sky baseline identically.
        assertEquals(
            skyOnly,
            localExposureLuminanceProxy(daylightAmbient, daylightSun),
            1e-6f,
        )

        // Fully enclosed shaded probe (ambiance = 0) replaces outdoor sky with probe band-0 luminance.
        val darkRoomSh = FloatArray(27).apply {
            this[0] = 0.03f
            this[1] = 0.03f
            this[2] = 0.04f
        }
        val enclosed = localExposureLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeSh = darkRoomSh,
            localProbeAmbiance = 0f,
        )
        val probeLum = probeLuminanceFromSh(darkRoomSh)!!
        assertEquals(probeLum, enclosed, 1e-6f)
        assertTrue("Enclosed dark probe must be much darker than daylight sky", enclosed < skyOnly * 0.25f)

        // Partial ambiance blends smoothly between probe SH and outdoor sky.
        val halfBlend = localExposureLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeSh = darkRoomSh,
            localProbeAmbiance = 0.5f,
        )
        assertEquals(0.5f * skyOnly + 0.5f * probeLum, halfBlend, 1e-6f)

        // Missing probe SH falls back cleanly to localProbeAmbiance-scaled sky luminance.
        val noShFallback = localExposureLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeSh = null,
            localProbeAmbiance = 0.25f,
        )
        assertEquals(skyOnly * 0.25f, noShFallback, 1e-6f)
    }

    @Test
    fun localLightExposureContributionRespectsDistanceRadiusForwardWeightAndNanSafety() {
        // Light directly in front at 2m contributes more than the same light at 8m or behind camera.
        val nearFront = localLightExposureContribution(
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
            lightX = 2f,
            lightY = 0f,
            lightZ = 0f,
            radius = 10f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
        )
        val farFront = localLightExposureContribution(
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
            lightX = 8f,
            lightY = 0f,
            lightZ = 0f,
            radius = 10f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
        )
        val nearBehind = localLightExposureContribution(
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
            lightX = -2f,
            lightY = 0f,
            lightZ = 0f,
            radius = 10f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
        )
        val outOfRange = localLightExposureContribution(
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
            lightX = 20f,
            lightY = 0f,
            lightZ = 0f,
            radius = 10f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
        )
        val zeroDist = localLightExposureContribution(
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
            lightX = 0f,
            lightY = 0f,
            lightZ = 0f,
            radius = 10f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
        )
        assertTrue(nearFront > farFront)
        assertTrue(farFront > 0f)
        assertTrue(nearFront > nearBehind)
        assertTrue(nearBehind > 0f)
        assertEquals(0f, outOfRange, 1e-6f)
        assertTrue("Zero-distance light must stay finite and positive", zeroDist.isFinite() && zeroDist > nearFront)

        // NaN, infinity, and negative radiance/radius inputs never produce NaN or negative values.
        assertEquals(
            0f,
            localLightExposureContribution(
                camX = Float.NaN,
                camY = 0f,
                camZ = 0f,
                fwdX = 1f,
                fwdY = 0f,
                fwdZ = 0f,
                lightX = 1f,
                lightY = 0f,
                lightZ = 0f,
                radius = 5f,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensity = 1f,
            ),
            1e-6f,
        )
        assertEquals(
            0f,
            localLightExposureContribution(
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                fwdX = 1f,
                fwdY = 0f,
                fwdZ = 0f,
                lightX = 1f,
                lightY = 0f,
                lightZ = 0f,
                radius = Float.POSITIVE_INFINITY,
                colorR = -1f,
                colorG = Float.NaN,
                colorB = 1f,
                intensity = Float.NaN,
            ),
            1e-6f,
        )

        val proxyNanSafe = localExposureLuminanceProxy(
            ambient = floatArrayOf(Float.NaN, -1f, Float.POSITIVE_INFINITY),
            lightColor = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NaN, 0f),
            probeSh = floatArrayOf(Float.NaN, Float.NaN, Float.NaN),
            localProbeAmbiance = Float.NaN,
            localLightLuminance = Float.POSITIVE_INFINITY,
        )
        assertTrue("Combined proxy must stay finite and non-negative", proxyNanSafe.isFinite() && proxyNanSafe >= 0f)
    }

    @Test
    fun frameCadenceSmoothingAdaptsSmoothlyIntoDarkProbeAndNearBrightLocalLights() {
        val exposure = AdaptiveExposure()
        val dt = 1f / 60f
        val darkRoomSh = FloatArray(27).apply {
            this[0] = 0.03f
            this[1] = 0.03f
            this[2] = 0.03f
        }
        // Entering a shaded probe under bright noon sky raises exposure smoothly frame by frame.
        var prevEv = exposure.ev
        repeat(60) {
            val proxy = localExposureLuminanceProxy(
                ambient = daylightAmbient,
                lightColor = daylightSun,
                probeSh = darkRoomSh,
                localProbeAmbiance = 0f,
            )
            val _ = exposure.update(proxy, dt)
            assertTrue("EV should rise monotonically into shaded probe", exposure.ev >= prevEv)
            assertTrue("Single 60Hz step should not pop", exposure.ev - prevEv < 0.05f)
            prevEv = exposure.ev
        }
        assertTrue("After 1s in shaded probe, EV should be clearly positive", exposure.ev > 0.25f)

        // Exiting back outdoors converges smoothly back toward sky baseline without sudden pops.
        val beforeExit = exposure.ev
        repeat(120) {
            val proxy = localExposureLuminanceProxy(
                ambient = daylightAmbient,
                lightColor = daylightSun,
                probeSh = null,
                localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
            )
            val _ = exposure.update(proxy, dt)
        }
        assertTrue("Exiting to daylight sky should pull EV back down", exposure.ev < beforeExit)
        assertTrue("Exiting to daylight sky should converge near or below 0 EV", exposure.ev <= 0f)

        // Approaching bright local lights in a dark night scene lowers exposure smoothly.
        val nightExposure = AdaptiveExposure()
        val nightAmbient = floatArrayOf(0.01f, 0.01f, 0.015f)
        val nightMoon = floatArrayOf(0.008f, 0.008f, 0.015f)
        repeat(180) {
            val _ = nightExposure.update(localExposureLuminanceProxy(nightAmbient, nightMoon), dt)
        }
        val darkBaselineEv = nightExposure.ev
        assertTrue("Dark night room should adapt to positive EV", darkBaselineEv > 0.5f)

        val brightLights = listOf(
            FilamentLightSpec(
                localId = 1L,
                isSpot = false,
                position = Vec3(2f, 0f, 0f),
                direction = null,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                intensityCandela = 100f,
                falloff = 15f,
                lightFalloff = 0f,
                radius = 10f,
                spotInner = 0f,
                spotOuter = 0f,
                projectionTexture = null,
            ),
            FilamentLightSpec(
                localId = 2L,
                isSpot = false,
                position = Vec3(2.5f, 0.5f, 0f),
                direction = null,
                colorR = 1f,
                colorG = 0.95f,
                colorB = 0.9f,
                colorA = 1f,
                intensityCandela = 100f,
                falloff = 15f,
                lightFalloff = 0f,
                radius = 10f,
                spotInner = 0f,
                spotOuter = 0f,
                projectionTexture = null,
            ),
        )
        val localLightLum = localLightsExposureLuminance(
            lights = brightLights,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
        )
        assertTrue("Nearby bright local lights must produce substantial luminance", localLightLum > 1f)
        var prevNightEv = nightExposure.ev
        repeat(60) {
            val proxy = localExposureLuminanceProxy(
                ambient = nightAmbient,
                lightColor = nightMoon,
                localLightLuminance = localLightLum,
            )
            val _ = nightExposure.update(proxy, dt)
            assertTrue("EV should drop monotonically near bright lights", nightExposure.ev <= prevNightEv)
            prevNightEv = nightExposure.ev
        }
        assertTrue("Bright local lights should pull EV well below dark baseline", nightExposure.ev < 0f)
    }
}
