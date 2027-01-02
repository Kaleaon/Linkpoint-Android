package app.linkpoint.core

import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class AuroraAtmosphereTest {

    private fun sampleWithLight(
        sunDir: DoubleArray,
        moonDir: DoubleArray = doubleArrayOf(-sunDir[0], -sunDir[1], -sunDir[2]),
        sunlightColor: DoubleArray = doubleArrayOf(1.0, 0.85, 0.65),
    ): EnvSample {
        val sky = Env.normalizeSky(mapOf("sunlight_color" to sunlightColor.toList()))
        val state = Env.skyState(sky, sunDir, moonDir)
        return EnvSample(
            sky = sky,
            water = Env.DEFAULT_WATER,
            state = state,
            estimated = false,
        )
    }

    @Test
    fun sunGodRaysPeakWhenFacingLowSunAndZeroOutBehindOrUnderwater() {
        val camera = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 26f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        // Low sun almost straight ahead along +X (+Z slight elevation).
        val facingSun = sampleWithLight(sunDir = doubleArrayOf(0.97, 0.04, 0.22))
        val facingFrame = AuroraAtmosphere.evaluate(
            sample = facingSun,
            cameraPose = camera,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 4f,
            settings = AuroraRenderSettings(godRaysEnabled = true, godRaysIntensity = 0.8f),
        )
        assertTrue("Facing low sun must produce visible god rays", facingFrame.godRaysStrength > 0.25f)
        assertTrue(facingFrame.sunScreenU in 0.45f..0.55f)
        assertFalse(facingFrame.underwater)

        // Looking away from sun yields 0 god rays.
        val awaySun = sampleWithLight(sunDir = doubleArrayOf(-0.97, 0.0, 0.22))
        val awayFrame = AuroraAtmosphere.evaluate(
            sample = awaySun,
            cameraPose = camera,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 4f,
        )
        assertEquals(0f, awayFrame.godRaysStrength, 1e-4f)

        // Underwater suppresses god rays and boosts water fog density.
        val underwaterPose = camera.copy(eye = Vec3(128f, 128f, 12f), center = Vec3(138f, 128f, 13f))
        val underFrame = AuroraAtmosphere.evaluate(
            sample = facingSun,
            cameraPose = underwaterPose,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 4f,
        )
        assertTrue(underFrame.underwater)
        assertEquals(0f, underFrame.godRaysStrength, 1e-4f)
        assertEquals(0f, underFrame.auroraStrength, 1e-4f)
        assertTrue("Underwater fog must exceed dry atmospheric fog", underFrame.fogDensity > facingFrame.fogDensity)
    }

    @Test
    fun moonGodRaysUseCoolTintAndSkyAuroraAppearsAtNightOrForcePreview() {
        val camera = CameraPose(
            eye = Vec3(128f, 128f, 30f),
            center = Vec3(138f, 128f, 32f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val nightMoon = sampleWithLight(
            sunDir = doubleArrayOf(-0.92, 0.0, -0.39),
            moonDir = doubleArrayOf(0.92, 0.0, 0.39),
            sunlightColor = doubleArrayOf(0.20, 0.25, 0.40),
        )
        val nightFrame = AuroraAtmosphere.evaluate(
            sample = nightMoon,
            cameraPose = camera,
            aspectRatio = 1.5f,
            waterHeight = 20f,
            timeSeconds = 10f,
            settings = AuroraRenderSettings(skyAuroraIntensity = 0.7f, godRaysIntensity = 0.9f),
        )
        assertFalse(nightFrame.lightIsSun)
        assertTrue("Moon god rays must be active when facing bright moon", nightFrame.godRaysStrength > 0.1f)
        assertTrue(
            "Moon ray tint should skew cooler blue than red",
            nightFrame.godRaysColor[2] > nightFrame.godRaysColor[0],
        )
        assertTrue("Night sky must reveal sky aurora curtains", nightFrame.auroraStrength > 0.4f)

        // High noon suppresses aurora unless PhotoTools force-preview is enabled.
        val highNoon = sampleWithLight(sunDir = doubleArrayOf(0.15, 0.0, 0.98))
        val noonNormal = AuroraAtmosphere.evaluate(
            sample = highNoon,
            cameraPose = camera,
            aspectRatio = 1.5f,
            waterHeight = 20f,
            timeSeconds = 10f,
            settings = AuroraRenderSettings(skyAuroraIntensity = 0.7f, skyAuroraForcePreview = false),
        )
        assertEquals(0f, noonNormal.auroraStrength, 1e-4f)

        val noonPreview = AuroraAtmosphere.evaluate(
            sample = highNoon,
            cameraPose = camera,
            aspectRatio = 1.5f,
            waterHeight = 20f,
            timeSeconds = 10f,
            settings = AuroraRenderSettings(skyAuroraIntensity = 0.7f, skyAuroraForcePreview = true),
        )
        assertEquals(0.7f, noonPreview.auroraStrength, 1e-4f)
    }

    @Test
    fun bloomAndFogRespectSettingsAndGlowToggle() {
        val camera = CameraPose(Vec3(128f, 128f, 30f), Vec3(138f, 128f, 30f), Vec3(0f, 0f, 1f))
        val day = sampleWithLight(sunDir = doubleArrayOf(0.8, 0.0, 0.6))

        val noGlow = AuroraAtmosphere.evaluate(
            sample = day,
            cameraPose = camera,
            aspectRatio = 1.6f,
            waterHeight = 20f,
            timeSeconds = 0f,
            settings = AuroraRenderSettings(bloomStrength = 1.2f, fogDensityMultiplier = 2.0f),
            glowEnabled = false,
        )
        assertFalse(noGlow.bloomEnabled)
        assertEquals(0f, noGlow.bloomStrength, 1e-4f)

        val zeroFog = AuroraAtmosphere.evaluate(
            sample = day,
            cameraPose = camera,
            aspectRatio = 1.6f,
            waterHeight = 20f,
            timeSeconds = 0f,
            settings = AuroraRenderSettings(bloomStrength = 1.2f, fogDensityMultiplier = 0.0f),
            glowEnabled = true,
        )
        assertTrue(zeroFog.bloomEnabled)
        assertEquals(1.2f, zeroFog.bloomStrength, 1e-4f)
        assertEquals(0f, zeroFog.fogDensity, 1e-5f)
        assertTrue(noGlow.fogDensity > zeroFog.fogDensity)
    }

    @Test
    fun skyFogParametersRemainAboveWaterHazeWhenCameraDives() {
        val abovePose = CameraPose(Vec3(128f, 128f, 30f), Vec3(138f, 128f, 30f), Vec3(0f, 0f, 1f))
        val belowPose = abovePose.copy(eye = Vec3(128f, 128f, 12f), center = Vec3(138f, 128f, 12f))
        val day = sampleWithLight(sunDir = doubleArrayOf(0.8, 0.0, 0.6))

        val above = AuroraAtmosphere.evaluate(
            sample = day,
            cameraPose = abovePose,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 2f,
        )
        val below = AuroraAtmosphere.evaluate(
            sample = day,
            cameraPose = belowPose,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 2f,
        )

        assertFalse(above.underwater)
        assertTrue(below.underwater)
        assertEquals(above.skyFogDensity, below.skyFogDensity, 1e-6f)
        assertEquals(above.skyFogHeightFalloff, below.skyFogHeightFalloff, 1e-6f)
        assertEquals(above.skyFogHorizonColor[0], below.skyFogHorizonColor[0], 1e-6f)
        assertEquals(above.skyFogHorizonColor[1], below.skyFogHorizonColor[1], 1e-6f)
        assertEquals(above.skyFogHorizonColor[2], below.skyFogHorizonColor[2], 1e-6f)
        assertTrue("Underwater fogDensity must still reflect EEP water density", below.fogDensity > below.skyFogDensity)
    }

    @Test
    fun snapshotAspectUpdatesSunScreenUWhilePreservingSunScreenV() {
        val camera = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 26f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        // Off-axis sun shifted to the camera's right (-Y in Z-up when looking along +X).
        val offAxisSun = sampleWithLight(sunDir = doubleArrayOf(0.88, -0.42, 0.22))
        val portraitAspect = 9f / 16f
        val squareAspect = 1f
        val landscapeAspect = 16f / 9f

        val portraitFrame = AuroraAtmosphere.evaluate(
            sample = offAxisSun,
            cameraPose = camera,
            aspectRatio = portraitAspect,
            waterHeight = 20f,
            timeSeconds = 4f,
            settings = AuroraRenderSettings(godRaysEnabled = true, godRaysIntensity = 0.8f),
        )
        val squareFrame = AuroraAtmosphere.evaluate(
            sample = offAxisSun,
            cameraPose = camera,
            aspectRatio = squareAspect,
            waterHeight = 20f,
            timeSeconds = 4f,
            settings = AuroraRenderSettings(godRaysEnabled = true, godRaysIntensity = 0.8f),
        )
        val landscapeFrame = AuroraAtmosphere.evaluate(
            sample = offAxisSun,
            cameraPose = camera,
            aspectRatio = landscapeAspect,
            waterHeight = 20f,
            timeSeconds = 4f,
            settings = AuroraRenderSettings(godRaysEnabled = true, godRaysIntensity = 0.8f),
        )

        // Vertical screen coordinate depends only on vertical FOV, so it remains invariant across aspects.
        assertEquals(portraitFrame.sunScreenV, squareFrame.sunScreenV, 1e-5f)
        assertEquals(portraitFrame.sunScreenV, landscapeFrame.sunScreenV, 1e-5f)

        // Wider horizontal frustum pulls the off-axis sun closer to screen center (0.5):
        // portraitOffset > squareOffset > landscapeOffset > 0.
        val portraitOffset = portraitFrame.sunScreenU - 0.5f
        val squareOffset = squareFrame.sunScreenU - 0.5f
        val landscapeOffset = landscapeFrame.sunScreenU - 0.5f
        assertTrue("Expected positive horizontal offset for right-of-center sun", landscapeOffset > 0.1f)
        assertTrue("Square aspect should have larger sunScreenU offset than 16:9", squareOffset > landscapeOffset)
        assertTrue("Portrait aspect should have larger sunScreenU offset than 1:1", portraitOffset > squareOffset)
        // Within unclamped NDC bounds, (sunScreenU - 0.5) scales inversely with aspectRatio.
        assertEquals(squareOffset / landscapeAspect, landscapeOffset, 1e-4f)
        assertTrue(
            "Wider 16:9 snapshot frustum should bring off-screen portrait sun into strong god-ray visibility",
            landscapeFrame.godRaysStrength > portraitFrame.godRaysStrength,
        )
    }

    @Test
    fun horizonSweepProducesContinuousAtmosphereAcrossZero() {
        val camera = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(138f, 128f, 26f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val settings = AuroraRenderSettings(
            godRaysEnabled = true,
            godRaysIntensity = 0.8f,
            skyAuroraEnabled = true,
            skyAuroraIntensity = 0.7f,
        )
        val steps = (10 downTo -10).map { it * 0.01 }
        var prevFrame = AuroraAtmosphere.evaluate(
            sample = sampleWithLight(sunDir = doubleArrayOf(sqrt(1.0 - 0.10 * 0.10), 0.0, 0.10)),
            cameraPose = camera,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 5f,
            settings = settings,
        )

        for (z in steps.drop(1)) {
            val horiz = sqrt(1.0 - z * z)
            val sample = sampleWithLight(sunDir = doubleArrayOf(horiz, 0.0, z))
            val frame = AuroraAtmosphere.evaluate(
                sample = sample,
                cameraPose = camera,
                aspectRatio = 16f / 9f,
                waterHeight = 20f,
                timeSeconds = 5f,
                settings = settings,
            )

            if (abs(z) < 1e-9) {
                assertEquals("godRaysStrength must fade to 0 at horizon direction swap", 0f, frame.godRaysStrength, 1e-5f)
                assertEquals("exposure at midpoint", 1.04f, frame.exposure, 1e-4f)
                assertEquals("fogInscatterPower at midpoint", 5.75f, frame.fogInscatterPower, 1e-4f)
            }

            assertTrue(
                "godRaysStrength jumped by ${abs(frame.godRaysStrength - prevFrame.godRaysStrength)} at z=$z",
                abs(frame.godRaysStrength - prevFrame.godRaysStrength) < 0.18f,
            )
            if (abs(z) <= 0.005) {
                assertTrue(
                    "godRaysStrength at horizon swap jumped by ${abs(frame.godRaysStrength - prevFrame.godRaysStrength)} at z=$z",
                    abs(frame.godRaysStrength - prevFrame.godRaysStrength) < 0.03f,
                )
            } else if (abs(z) <= 0.015) {
                assertTrue(
                    "godRaysStrength near horizon swap jumped by ${abs(frame.godRaysStrength - prevFrame.godRaysStrength)} at z=$z",
                    abs(frame.godRaysStrength - prevFrame.godRaysStrength) < 0.06f,
                )
            }
            assertTrue(
                "auroraStrength jumped by ${abs(frame.auroraStrength - prevFrame.auroraStrength)} at z=$z",
                abs(frame.auroraStrength - prevFrame.auroraStrength) < 0.08f,
            )
            assertTrue(
                "fogInscatterPower jumped by ${abs(frame.fogInscatterPower - prevFrame.fogInscatterPower)} at z=$z",
                abs(frame.fogInscatterPower - prevFrame.fogInscatterPower) < 0.20f,
            )
            assertTrue(
                "exposure jumped by ${abs(frame.exposure - prevFrame.exposure)} at z=$z",
                abs(frame.exposure - prevFrame.exposure) < 0.015f,
            )
            for (c in 0..2) {
                val rayDelta = abs(frame.godRaysColor[c] - prevFrame.godRaysColor[c])
                val fogDelta = abs(frame.fogHorizonColor[c] - prevFrame.fogHorizonColor[c])
                assertTrue("godRaysColor[$c] jumped by $rayDelta at z=$z", rayDelta < 0.08f)
                assertTrue("fogHorizonColor[$c] jumped by $fogDelta at z=$z", fogDelta < 0.05f)
            }

            prevFrame = frame
        }

        // Underwater overrides must remain intact inside the twilight band.
        val twilightSample = sampleWithLight(sunDir = doubleArrayOf(sqrt(1.0 - 0.02 * 0.02), 0.0, 0.02))
        val underwaterCamera = camera.copy(eye = Vec3(128f, 128f, 12f), center = Vec3(138f, 128f, 13f))
        val underTwilight = AuroraAtmosphere.evaluate(
            sample = twilightSample,
            cameraPose = underwaterCamera,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 5f,
            settings = settings,
        )
        assertTrue(underTwilight.underwater)
        assertEquals(0f, underTwilight.godRaysStrength, 1e-5f)
        assertEquals(0f, underTwilight.auroraStrength, 1e-5f)
        assertEquals(0f, underTwilight.fogHeightFalloff, 1e-5f)
        assertTrue(underTwilight.fogDensity > underTwilight.skyFogDensity)
    }
}
