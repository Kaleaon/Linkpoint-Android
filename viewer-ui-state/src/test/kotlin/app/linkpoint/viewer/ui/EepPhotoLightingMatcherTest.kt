package app.linkpoint.viewer.ui

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.RegionEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Deterministic unit tests for [EepPhotoLightingMatcher] verifying synthetic bright noon, warm
 * sunset, overcast, and dark night scenes, exact slider clamping, rotation handling, Water and
 * Day Cycle preservation, and LLSD serialization round-tripping.
 */
class EepPhotoLightingMatcherTest {

    private fun baseDraft(): EepDraftState = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0).copy(
        fogR = 0.21f,
        fogG = 0.42f,
        fogB = 0.63f,
        waterFogDensity = 4.2f,
        underwaterFogMod = 0.77f,
        fresnelScale = 0.55f,
        fresnelOffset = 0.33f,
        blurMultiplier = 0.12f,
        wave1DirectionX = 1.25f,
        wave1DirectionY = -0.35f,
        wave2DirectionX = 0.75f,
        wave2DirectionY = -0.9f,
        useFourPhaseCycle = true,
        dayLengthHours = 8f,
        timeOfDayFraction = 0.37f,
    )

    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun syntheticScene(
        width: Int = 64,
        height: Int = 64,
        upper: Triple<Int, Int, Int>,
        horizon: Triple<Int, Int, Int>,
        lower: Triple<Int, Int, Int>,
        sunCenter: Pair<Float, Float>? = null,
        sunColor: Triple<Int, Int, Int>? = null,
        sunRadius: Float = 0.12f,
    ): IntArray {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val ny = (y + 0.5f) / height
            val band = when {
                ny < 0.35f -> upper
                ny < 0.65f -> horizon
                else -> lower
            }
            for (x in 0 until width) {
                val nx = (x + 0.5f) / width
                val color = if (sunCenter != null && sunColor != null && hypot(nx - sunCenter.first, ny - sunCenter.second) <= sunRadius) {
                    sunColor
                } else {
                    band
                }
                pixels[y * width + x] = rgb(color.first, color.second, color.third)
            }
        }
        return pixels
    }

    private fun assertAllSkyFieldsClampedAndFinite(draft: EepDraftState) {
        val fields = listOf(
            "sunAzimuth" to draft.sunAzimuth,
            "sunElevation" to draft.sunElevation,
            "sunlightR" to draft.sunlightR,
            "sunlightG" to draft.sunlightG,
            "sunlightB" to draft.sunlightB,
            "ambientLevel" to draft.ambientLevel,
            "blueHorizonR" to draft.blueHorizonR,
            "blueHorizonG" to draft.blueHorizonG,
            "blueHorizonB" to draft.blueHorizonB,
            "hazeHorizon" to draft.hazeHorizon,
            "hazeDensity" to draft.hazeDensity,
            "cloudShadow" to draft.cloudShadow,
            "cloudScale" to draft.cloudScale,
            "starBrightness" to draft.starBrightness,
            "moonBrightness" to draft.moonBrightness,
            "gamma" to draft.gamma,
            "probeAmbiance" to draft.probeAmbiance,
        )
        for ((name, value) in fields) {
            assertTrue("$name must be finite, was $value", value.isFinite())
        }
        assertTrue(draft.sunAzimuth in 0f..360f)
        assertTrue(draft.sunElevation in -45f..88f)
        assertTrue(draft.sunlightR in 0f..1.5f)
        assertTrue(draft.sunlightG in 0f..1.5f)
        assertTrue(draft.sunlightB in 0f..1.5f)
        assertTrue(draft.ambientLevel in 0f..1f)
        assertTrue(draft.blueHorizonR in 0f..1.2f)
        assertTrue(draft.blueHorizonG in 0f..1.2f)
        assertTrue(draft.blueHorizonB in 0f..1.2f)
        assertTrue(draft.hazeHorizon in 0f..2f)
        assertTrue(draft.hazeDensity in 0f..3f)
        assertTrue(draft.cloudShadow in 0f..1f)
        assertTrue(draft.cloudScale in 0.1f..3f)
        assertTrue(draft.starBrightness in 0f..500f)
        assertTrue(draft.moonBrightness in 0f..2f)
        assertTrue(draft.gamma in 0.4f..3f)
        assertTrue(draft.probeAmbiance in 0f..2f)
    }

    private fun assertWaterAndDayCyclePreserved(expected: EepDraftState, actual: EepDraftState) {
        assertEquals(expected.fogR, actual.fogR, 0f)
        assertEquals(expected.fogG, actual.fogG, 0f)
        assertEquals(expected.fogB, actual.fogB, 0f)
        assertEquals(expected.waterFogDensity, actual.waterFogDensity, 0f)
        assertEquals(expected.underwaterFogMod, actual.underwaterFogMod, 0f)
        assertEquals(expected.fresnelScale, actual.fresnelScale, 0f)
        assertEquals(expected.fresnelOffset, actual.fresnelOffset, 0f)
        assertEquals(expected.blurMultiplier, actual.blurMultiplier, 0f)
        assertEquals(expected.wave1DirectionX, actual.wave1DirectionX, 0f)
        assertEquals(expected.wave1DirectionY, actual.wave1DirectionY, 0f)
        assertEquals(expected.wave2DirectionX, actual.wave2DirectionX, 0f)
        assertEquals(expected.wave2DirectionY, actual.wave2DirectionY, 0f)
        assertEquals(expected.useFourPhaseCycle, actual.useFourPhaseCycle)
        assertEquals(expected.dayLengthHours, actual.dayLengthHours, 0f)
        assertEquals(expected.timeOfDayFraction, actual.timeOfDayFraction, 0f)
    }

    @Test
    fun syntheticScenesProduceDeterministicClampedAndDistinctLighting() {
        val base = baseDraft()

        val noonPixels = syntheticScene(
            upper = Triple(55, 135, 240),
            horizon = Triple(150, 200, 245),
            lower = Triple(110, 128, 95),
            sunCenter = 0.52f to 0.12f,
            sunColor = Triple(255, 250, 238),
        )
        val sunsetPixels = syntheticScene(
            upper = Triple(52, 42, 92),
            horizon = Triple(242, 118, 42),
            lower = Triple(44, 30, 24),
            sunCenter = 0.78f to 0.52f,
            sunColor = Triple(255, 152, 54),
        )
        val overcastPixels = syntheticScene(
            upper = Triple(178, 182, 186),
            horizon = Triple(192, 194, 198),
            lower = Triple(108, 110, 114),
        )
        val nightPixels = syntheticScene(
            upper = Triple(6, 10, 24),
            horizon = Triple(12, 18, 34),
            lower = Triple(5, 7, 14),
        )

        val noon = EepPhotoLightingMatcher.extractSkyFromPixels(noonPixels, 64, 64, base)
        val noonRepeat = EepPhotoLightingMatcher.extractSkyFromPixels(noonPixels, 64, 64, base)
        val sunset = EepPhotoLightingMatcher.extractSkyFromPixels(sunsetPixels, 64, 64, base)
        val overcast = EepPhotoLightingMatcher.extractSkyFromPixels(overcastPixels, 64, 64, base)
        val night = EepPhotoLightingMatcher.extractSkyFromPixels(nightPixels, 64, 64, base)

        assertEquals("Extractor must be strictly deterministic", noon, noonRepeat)

        for (draft in listOf(noon, sunset, overcast, night)) {
            assertAllSkyFieldsClampedAndFinite(draft)
            assertWaterAndDayCyclePreserved(base, draft)

            val sky = draft.buildSky()
            val llsd = EnvironmentSerializer.skyToLlsd(sky, "Matched Sky")
            val xml = EnvironmentSerializer.toSettingsAssetXml(llsd)
            assertTrue("Serialized LLSD XML must not be empty", xml.isNotBlank())
            assertFalse("Serialized LLSD XML must not contain NaN", xml.contains("NaN"))
            assertFalse("Serialized LLSD XML must not contain Infinity", xml.contains("Infinity"))
        }

        // Noon: high sun, bright light, no stars.
        assertTrue("Noon sun elevation (${noon.sunElevation}) should exceed sunset (${sunset.sunElevation})", noon.sunElevation > sunset.sunElevation + 15f)
        assertTrue("Noon star brightness (${noon.starBrightness}) should be near zero", noon.starBrightness < 5f)
        assertTrue("Noon horizon should be blue-dominant", noon.blueHorizonB > noon.blueHorizonR)

        // Sunset: warm sunlight and warm horizon.
        assertTrue("Sunset sunlight should be warm (R > B)", sunset.sunlightR > sunset.sunlightB + 0.25f)
        assertTrue("Sunset horizon should be warm (R > B)", sunset.blueHorizonR > sunset.blueHorizonB + 0.35f)
        assertTrue("Sunset sun elevation (${sunset.sunElevation}) should be above horizon", sunset.sunElevation > 0f)

        // Overcast: high cloud coverage and haze density compared to clear noon.
        assertTrue("Overcast cloudShadow (${overcast.cloudShadow}) should exceed noon (${noon.cloudShadow})", overcast.cloudShadow > noon.cloudShadow + 0.35f)
        assertTrue("Overcast hazeDensity (${overcast.hazeDensity}) should exceed noon (${noon.hazeDensity})", overcast.hazeDensity > noon.hazeDensity + 0.3f)

        // Dark night: negative sun elevation, bright stars, bright moon, low ambient.
        assertTrue("Night sun elevation (${night.sunElevation}) should be negative", night.sunElevation < 0f)
        assertTrue("Night star brightness (${night.starBrightness}) should be high", night.starBrightness > 300f)
        assertTrue("Night moon brightness (${night.moonBrightness}) should exceed noon (${noon.moonBrightness})", night.moonBrightness > noon.moonBrightness + 0.8f)
        assertTrue("Night ambient (${night.ambientLevel}) should be dimmer than noon (${noon.ambientLevel})", night.ambientLevel < noon.ambientLevel)
    }

    @Test
    fun rotationDegreesReorientsImageBandsCorrectly() {
        val base = baseDraft()
        // Upright sunset: bright warm band at middle, dark indigo at top, dark ground at bottom.
        val upright = syntheticScene(
            width = 32,
            height = 32,
            upper = Triple(30, 40, 120),
            horizon = Triple(230, 110, 40),
            lower = Triple(20, 20, 20),
            sunCenter = 0.25f to 0.20f,
            sunColor = Triple(255, 220, 140),
        )
        // Rotate pixels 180 degrees manually so applying rotationDegrees = 180 recovers upright.
        val upsideDown = IntArray(upright.size) { i -> upright[upright.size - 1 - i] }

        val fromUpright = EepPhotoLightingMatcher.extractSkyFromPixels(upright, 32, 32, base, rotationDegrees = 0)
        val fromRotated = EepPhotoLightingMatcher.extractSkyFromPixels(upsideDown, 32, 32, base, rotationDegrees = 180)

        assertEquals(fromUpright.sunAzimuth, fromRotated.sunAzimuth, 0.5f)
        assertEquals(fromUpright.sunElevation, fromRotated.sunElevation, 0.5f)
        assertEquals(fromUpright.sunlightR, fromRotated.sunlightR, 1e-3f)
        assertEquals(fromUpright.blueHorizonR, fromRotated.blueHorizonR, 1e-3f)
    }

    @Test
    fun invalidInputsReturnFallbackSafely() {
        val base = baseDraft()
        assertEquals(base, EepPhotoLightingMatcher.extractSkyFromPixels(IntArray(0), 0, 0, base))
        assertEquals(base, EepPhotoLightingMatcher.extractSkyFromPixels(IntArray(4), 10, 10, base))
        assertNull(EepPhotoLightingMatcher.matchFromJpegBytes(ByteArray(0), 0, base))
        assertNull(EepPhotoLightingMatcher.matchFromJpegBytes(byteArrayOf(1, 2, 3, 4), 0, base))
        assertEquals(Env.DEFAULT_SKY.cloudId, base.buildSky().cloudId)
    }
}
