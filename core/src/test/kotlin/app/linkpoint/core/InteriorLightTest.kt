package app.linkpoint.core

import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_STRONG
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.ExposureLightSnapshot
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.MAX_EXPOSURE_LUMINANCE
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.clampBounceLightLevel
import app.linkpoint.core.scene.exposureLuminanceProxy
import app.linkpoint.core.scene.localLightExposureContribution
import app.linkpoint.core.scene.localSceneLuminanceProxy
import app.linkpoint.core.scene.luminance709
import app.linkpoint.core.scene.probeShBand0LuminanceOrNaN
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
    fun localSceneLuminanceProxyFallsBackToSkyWhenOutdoorsOrProbeShMissing() {
        val skyOnly = exposureLuminanceProxy(daylightAmbient, daylightSun)
        // Outdoors (ambiance = 1f) with no probe SH and no local lights matches exposureLuminanceProxy.
        assertEquals(
            skyOnly,
            localSceneLuminanceProxy(
                ambient = daylightAmbient,
                lightColor = daylightSun,
                probeShIrradiance = null,
                localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
                localLightsLuminance = 0f,
            ),
            1e-6f,
        )
        // Without probe SH inside an enclosing probe, scales sky irradiance by localProbeAmbiance.
        val scaledFallback = localSceneLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeShIrradiance = null,
            localProbeAmbiance = 0.25f,
            localLightsLuminance = 0f,
        )
        assertEquals(skyOnly * 0.25f, scaledFallback, 1e-6f)
    }

    @Test
    fun localSceneLuminanceProxyBlendsProbeShBand0ByLocalProbeAmbiance() {
        val skyOnly = exposureLuminanceProxy(daylightAmbient, daylightSun)
        val darkRoomSh = FloatArray(27).apply {
            this[0] = 0.06f
            this[1] = 0.06f
            this[2] = 0.06f
        }
        assertEquals(0.06f, probeShBand0LuminanceOrNaN(darkRoomSh), 1e-5f)

        // Fully enclosed room (ambiance = 0f) uses probe SH band-0 luminance.
        val enclosed = localSceneLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeShIrradiance = darkRoomSh,
            localProbeAmbiance = 0f,
        )
        assertEquals(0.06f, enclosed, 1e-5f)

        // Semi-open interior (ambiance = 0.4f) blends 40% sky + 60% probe SH.
        val semiOpen = localSceneLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeShIrradiance = darkRoomSh,
            localProbeAmbiance = 0.4f,
        )
        assertEquals(skyOnly * 0.4f + 0.06f * 0.6f, semiOpen, 1e-5f)
        assertTrue("Shaded interior should be darker than outdoor sky", enclosed < semiOpen && semiOpen < skyOnly)
    }

    @Test
    fun localLightExposureContributionRespectsDistanceRadiusFalloffAndForwardView() {
        val aheadNear = localLightExposureContribution(
            cameraX = 0f,
            cameraY = 0f,
            cameraZ = 0f,
            cameraForwardX = 1f,
            cameraForwardY = 0f,
            cameraForwardZ = 0f,
            lightX = 2f,
            lightY = 0f,
            lightZ = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
            radius = 10f,
            falloff = 0.75f,
        )
        val aheadFar = localLightExposureContribution(
            cameraX = 0f,
            cameraY = 0f,
            cameraZ = 0f,
            cameraForwardX = 1f,
            cameraForwardY = 0f,
            cameraForwardZ = 0f,
            lightX = 10f,
            lightY = 0f,
            lightZ = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
            radius = 10f,
            falloff = 0.75f,
        )
        val behindNear = localLightExposureContribution(
            cameraX = 0f,
            cameraY = 0f,
            cameraZ = 0f,
            cameraForwardX = 1f,
            cameraForwardY = 0f,
            cameraForwardZ = 0f,
            lightX = -2f,
            lightY = 0f,
            lightZ = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
            radius = 10f,
            falloff = 0.75f,
        )
        val outsideRange = localLightExposureContribution(
            cameraX = 0f,
            cameraY = 0f,
            cameraZ = 0f,
            cameraForwardX = 1f,
            cameraForwardY = 0f,
            cameraForwardZ = 0f,
            lightX = 20f,
            lightY = 0f,
            lightZ = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
            radius = 10f,
            falloff = 0.75f,
        )
        val zeroDistance = localLightExposureContribution(
            cameraX = 5f,
            cameraY = 5f,
            cameraZ = 5f,
            cameraForwardX = 1f,
            cameraForwardY = 0f,
            cameraForwardZ = 0f,
            lightX = 5f,
            lightY = 5f,
            lightZ = 5f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            intensity = 1f,
            radius = 10f,
            falloff = 0.75f,
        )

        assertTrue("Near forward light must contribute meaningful luminance", aheadNear > 0.5f)
        assertTrue("Closer light must contribute more than distant light", aheadNear > aheadFar)
        assertTrue("Distant in-range light must still contribute > 0", aheadFar > 0f)
        assertTrue("Light ahead of camera must weigh higher than light behind camera", aheadNear > behindNear)
        assertTrue("Light behind camera still contributes bounce/ambient illumination", behindNear > 0f)
        assertEquals("Light beyond effective range (1.5 * radius) must contribute 0", 0f, outsideRange, 1e-6f)
        assertTrue("Zero-distance light must be finite and >= near light", zeroDistance.isFinite() && zeroDistance >= aheadNear)
    }

    @Test
    fun localSceneLuminanceAndSnapshotGuardNanInfinityAndNegativeRadiance() {
        val allNanSh = FloatArray(27) { Float.NaN }
        assertTrue("All-NaN probe SH should return NaN sentinel", probeShBand0LuminanceOrNaN(allNanSh).isNaN())
        assertTrue("Short SH array should return NaN sentinel", probeShBand0LuminanceOrNaN(FloatArray(2)).isNaN())

        val skyOnly = exposureLuminanceProxy(daylightAmbient, daylightSun)
        val nanFallback = localSceneLuminanceProxy(
            ambient = daylightAmbient,
            lightColor = daylightSun,
            probeShIrradiance = allNanSh,
            localProbeAmbiance = Float.NaN,
            localLightsLuminance = Float.NaN,
        )
        assertEquals("NaN inputs must fall back cleanly to sky proxy", skyOnly, nanFallback, 1e-6f)

        val negativeAndInf = localSceneLuminanceProxy(
            ambient = floatArrayOf(Float.NaN, -1f, Float.POSITIVE_INFINITY),
            lightColor = floatArrayOf(Float.NEGATIVE_INFINITY, Float.NaN, -2f),
            probeShIrradiance = floatArrayOf(-5f, Float.POSITIVE_INFINITY, 0.2f),
            localProbeAmbiance = -3f,
            localLightsLuminance = Float.POSITIVE_INFINITY,
        )
        assertTrue("Sanitized proxy must be finite and non-negative", negativeAndInf.isFinite() && negativeAndInf in 0f..MAX_EXPOSURE_LUMINANCE)

        val snapshot = ExposureLightSnapshot(capacity = 4)
        snapshot.add(Float.NaN, 0f, 0f, 1f, 1f, 1f, 1f, 10f)
        snapshot.add(0f, 0f, 0f, 1f, 1f, 1f, Float.POSITIVE_INFINITY, 10f)
        snapshot.add(0f, 0f, 0f, 1f, 1f, 1f, -1f, 10f)
        snapshot.add(0f, 0f, 0f, 1f, 1f, 1f, 1f, 0f)
        assertEquals("Invalid lights must be ignored by ExposureLightSnapshot", 0, snapshot.size)

        snapshot.add(2f, 0f, 0f, 1f, 1f, 1f, 1f, 10f, 0.5f)
        assertEquals(1, snapshot.size)
        val lum = snapshot.estimateLuminance(0f, 0f, 0f, 1f, 0f, 0f)
        assertTrue("Valid light snapshot should produce finite positive luminance", lum.isFinite() && lum > 0f)
        val nanCamLum = snapshot.estimateLuminance(Float.NaN, 0f, 0f, Float.NaN, 0f, 0f)
        assertEquals("Non-finite camera coordinates must safely return 0", 0f, nanCamLum, 1e-6f)
        snapshot.clear()
        assertEquals(0, snapshot.size)
        assertEquals(0f, snapshot.estimateLuminance(0f, 0f, 0f, 1f, 0f, 0f), 1e-6f)
    }

    @Test
    fun frameCadenceSmoothingAdaptsSmoothlyAcrossShadedProbeAndExit() {
        val exposure = AdaptiveExposure()
        val darkRoomSh = FloatArray(27).apply {
            this[0] = 0.05f
            this[1] = 0.05f
            this[2] = 0.05f
        }
        val dt = 1f / 60f

        // Enter shaded interior under bright noon sky: EV rises smoothly without large single-frame pops.
        var previousEv = exposure.ev
        var maxStepUp = 0f
        repeat(120) {
            val proxy = localSceneLuminanceProxy(
                ambient = daylightAmbient,
                lightColor = daylightSun,
                probeShIrradiance = darkRoomSh,
                localProbeAmbiance = 0.05f,
            )
            val _ = exposure.update(proxy, dt)
            val step = exposure.ev - previousEv
            assertTrue("EV should rise monotonically into dark probe", step >= 0f)
            if (step > maxStepUp) maxStepUp = step
            previousEv = exposure.ev
        }
        assertTrue("After 2s in shaded interior, EV should be significantly lifted", exposure.ev > 0.4f)
        assertTrue("Per-frame EV delta at 60 Hz should stay smooth (< 0.05 EV/frame)", maxStepUp < 0.05f)

        // Exit back outdoors: EV drops faster (TAU_DOWN = 0.6s) and smoothly converges toward daylight baseline.
        val peakIndoorEv = exposure.ev
        repeat(60) {
            val proxy = localSceneLuminanceProxy(
                ambient = daylightAmbient,
                lightColor = daylightSun,
                probeShIrradiance = null,
                localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
            )
            val _ = exposure.update(proxy, dt)
        }
        assertTrue("Exiting to bright daylight should lower EV significantly within 1s", exposure.ev < peakIndoorEv - 0.5f)
    }
}
