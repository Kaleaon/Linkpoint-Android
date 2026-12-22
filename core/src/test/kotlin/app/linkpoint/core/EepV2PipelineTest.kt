package app.linkpoint.core

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.EnvironmentSettingsParser
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ToneMapperCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/**
 * Behavioral unit tests for the SLVP EEP v2 IBL and HDR pipeline:
 * - v1/v2 LLSD parsing, backward-compatible defaults, blending, and XML round-trips
 * - Diffuse SH irradiance desaturation vs untouched cubemap radiance
 * - Directional sun intensity scaling and photometric clamping
 * - Continuous camera exposure bounds (`hdr_min`, `hdr_max`, `hdr_offset`) and Phototools precedence
 * - Discrete `hdr_tonemapper` mapping and Phototools precedence
 */
class EepV2PipelineTest {

    @Test
    fun `v1 sky defaults preserve upstream SLVP compatibility values`() {
        val defaultSky = Env.DEFAULT_SKY
        assertEquals(1, defaultSky.skyVersion)
        assertEquals(0.0, defaultSky.ambientSkySaturation, 0.0)
        assertEquals(130000.0, defaultSky.sunBrightness, 0.0)
        assertEquals(0, defaultSky.hdrTonemapper)
        assertEquals(1.0, defaultSky.hdrTonemapperAmount, 0.0)
        assertEquals(AdaptiveExposure.MIN_EV.toDouble(), defaultSky.hdrMin, 1e-6)
        assertEquals(AdaptiveExposure.MAX_EV.toDouble(), defaultSky.hdrMax, 1e-6)
        assertEquals(0.0, defaultSky.hdrOffset, 0.0)

        val v1Parsed = Env.normalizeSky(
            mapOf(
                "sunlight_color" to listOf(0.8, 0.75, 0.7),
                "ambient" to listOf(0.2, 0.2, 0.2),
            ),
        )
        assertEquals(1, v1Parsed.skyVersion)
        assertEquals(0.0, v1Parsed.ambientSkySaturation, 0.0)
        assertEquals(130000.0, v1Parsed.sunBrightness, 0.0)
        assertEquals(0, v1Parsed.hdrTonemapper)
        assertEquals(1.0, v1Parsed.hdrTonemapperAmount, 0.0)
        assertEquals(Env.DEFAULT_HDR_MIN, v1Parsed.hdrMin, 1e-6)
        assertEquals(Env.DEFAULT_HDR_MAX, v1Parsed.hdrMax, 1e-6)
        assertEquals(0.0, v1Parsed.hdrOffset, 0.0)
    }

    @Test
    fun `v2 sky LLSD XML parse and serialize round-trip preserves all eight v2 keys`() {
        val v2Map = linkedMapOf<String, Any?>(
            "type" to "sky",
            "name" to "SLVP v2 Studio Noon",
            "sunlight_color" to listOf(0.95, 0.90, 0.85),
            "ambient" to listOf(0.22, 0.24, 0.26),
            "blue_horizon" to listOf(0.45, 0.55, 0.78),
            "blue_density" to listOf(0.20, 0.42, 0.80),
            "sky_version" to 2,
            "ambient_sky_saturation" to 0.35,
            "sun_brightness" to 260000.0,
            "hdr_tonemapper" to 3,
            "hdr_tonemapper_amount" to 0.85,
            "hdr_min" to -2.5,
            "hdr_max" to 1.75,
            "hdr_offset" to 0.4,
        )
        val initialXml = EnvironmentSerializer.toSettingsAssetXml(v2Map)
        val parsed = EnvironmentSettingsParser.parseXml(initialXml) as ParsedEnvironmentSettings.SkySettings
        assertEquals("SLVP v2 Studio Noon", parsed.name)

        val sky = parsed.sky
        assertEquals(2, sky.skyVersion)
        assertEquals(0.35, sky.ambientSkySaturation, 1e-6)
        assertEquals(260000.0, sky.sunBrightness, 1e-6)
        assertEquals(3, sky.hdrTonemapper)
        assertEquals(0.85, sky.hdrTonemapperAmount, 1e-6)
        assertEquals(-2.5, sky.hdrMin, 1e-6)
        assertEquals(1.75, sky.hdrMax, 1e-6)
        assertEquals(0.4, sky.hdrOffset, 1e-6)

        val reserializedLlsd = EnvironmentSerializer.skyToLlsd(sky, parsed.name)
        assertEquals(2, reserializedLlsd["sky_version"])
        assertEquals(0.35, reserializedLlsd["ambient_sky_saturation"] as Double, 1e-6)
        assertEquals(260000.0, reserializedLlsd["sun_brightness"] as Double, 1e-6)
        assertEquals(3, reserializedLlsd["hdr_tonemapper"])
        assertEquals(0.85, reserializedLlsd["hdr_tonemapper_amount"] as Double, 1e-6)
        assertEquals(-2.5, reserializedLlsd["hdr_min"] as Double, 1e-6)
        assertEquals(1.75, reserializedLlsd["hdr_max"] as Double, 1e-6)
        assertEquals(0.4, reserializedLlsd["hdr_offset"] as Double, 1e-6)

        val roundTripped = EnvironmentSettingsParser.parseXml(
            EnvironmentSerializer.toSettingsAssetXml(reserializedLlsd),
        ) as ParsedEnvironmentSettings.SkySettings
        assertEquals(sky.skyVersion, roundTripped.sky.skyVersion)
        assertEquals(sky.ambientSkySaturation, roundTripped.sky.ambientSkySaturation, 1e-6)
        assertEquals(sky.sunBrightness, roundTripped.sky.sunBrightness, 1e-6)
        assertEquals(sky.hdrTonemapper, roundTripped.sky.hdrTonemapper)
        assertEquals(sky.hdrTonemapperAmount, roundTripped.sky.hdrTonemapperAmount, 1e-6)
        assertEquals(sky.hdrMin, roundTripped.sky.hdrMin, 1e-6)
        assertEquals(sky.hdrMax, roundTripped.sky.hdrMax, 1e-6)
        assertEquals(sky.hdrOffset, roundTripped.sky.hdrOffset, 1e-6)
    }

    @Test
    fun `normalizeSky supports camelCase keys and rejects non-finite garbage safely`() {
        val camel = Env.normalizeSky(
            mapOf(
                "skyVersion" to 2,
                "ambientSkySaturation" to 0.6,
                "sunBrightness" to 195000.0,
                "hdrTonemapper" to 2,
                "hdrTonemapperAmount" to 0.75,
                "hdrMin" to -1.8,
                "hdrMax" to 1.4,
                "hdrOffset" to -0.25,
            ),
        )
        assertEquals(2, camel.skyVersion)
        assertEquals(0.6, camel.ambientSkySaturation, 1e-6)
        assertEquals(195000.0, camel.sunBrightness, 1e-6)
        assertEquals(2, camel.hdrTonemapper)
        assertEquals(0.75, camel.hdrTonemapperAmount, 1e-6)
        assertEquals(-1.8, camel.hdrMin, 1e-6)
        assertEquals(1.4, camel.hdrMax, 1e-6)
        assertEquals(-0.25, camel.hdrOffset, 1e-6)

        val garbage = Env.normalizeSky(
            mapOf(
                "sky_version" to "invalid",
                "ambient_sky_saturation" to Double.NaN,
                "sun_brightness" to Double.POSITIVE_INFINITY,
                "hdr_tonemapper" to "bad",
                "hdr_tonemapper_amount" to Double.NEGATIVE_INFINITY,
                "hdr_min" to "nope",
                "hdr_max" to Double.NaN,
                "hdr_offset" to "err",
            ),
        )
        assertEquals(Env.DEFAULT_SKY_VERSION, garbage.skyVersion)
        assertEquals(Env.DEFAULT_AMBIENT_SKY_SATURATION, garbage.ambientSkySaturation, 0.0)
        assertEquals(Env.DEFAULT_SUN_BRIGHTNESS, garbage.sunBrightness, 0.0)
        assertEquals(Env.DEFAULT_HDR_TONEMAPPER, garbage.hdrTonemapper)
        assertEquals(Env.DEFAULT_HDR_TONEMAPPER_AMOUNT, garbage.hdrTonemapperAmount, 0.0)
        assertEquals(Env.DEFAULT_HDR_MIN, garbage.hdrMin, 0.0)
        assertEquals(Env.DEFAULT_HDR_MAX, garbage.hdrMax, 0.0)
        assertEquals(Env.DEFAULT_HDR_OFFSET, garbage.hdrOffset, 0.0)
    }

    @Test
    fun `blendSky linearly interpolates continuous v2 scalars and preserves discrete version and tonemapper`() {
        val a = Env.normalizeSky(
            mapOf(
                "sky_version" to 1,
                "ambient_sky_saturation" to 0.0,
                "sun_brightness" to 100000.0,
                "hdr_tonemapper" to 1,
                "hdr_tonemapper_amount" to 0.2,
                "hdr_min" to -1.0,
                "hdr_max" to 1.0,
                "hdr_offset" to -0.5,
            ),
        )
        val b = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "ambient_sky_saturation" to 1.0,
                "sun_brightness" to 200000.0,
                "hdr_tonemapper" to 3,
                "hdr_tonemapper_amount" to 1.0,
                "hdr_min" to -3.0,
                "hdr_max" to 2.0,
                "hdr_offset" to 0.5,
            ),
        )

        val atZero = Env.blendSky(a, b, 0.0)
        assertEquals(1, atZero.skyVersion)
        assertEquals(1, atZero.hdrTonemapper)
        assertEquals(100000.0, atZero.sunBrightness, 1e-6)

        val atQuarter = Env.blendSky(a, b, 0.25)
        assertEquals(2, atQuarter.skyVersion)
        assertEquals(1, atQuarter.hdrTonemapper)
        assertEquals(0.25, atQuarter.ambientSkySaturation, 1e-6)
        assertEquals(125000.0, atQuarter.sunBrightness, 1e-6)
        assertEquals(0.4, atQuarter.hdrTonemapperAmount, 1e-6)
        assertEquals(-1.5, atQuarter.hdrMin, 1e-6)
        assertEquals(1.25, atQuarter.hdrMax, 1e-6)
        assertEquals(-0.25, atQuarter.hdrOffset, 1e-6)

        val atThreeQuarters = Env.blendSky(a, b, 0.75)
        assertEquals(2, atThreeQuarters.skyVersion)
        assertEquals(3, atThreeQuarters.hdrTonemapper)
        assertEquals(0.75, atThreeQuarters.ambientSkySaturation, 1e-6)
        assertEquals(175000.0, atThreeQuarters.sunBrightness, 1e-6)
        assertEquals(0.8, atThreeQuarters.hdrTonemapperAmount, 1e-6)
        assertEquals(-2.5, atThreeQuarters.hdrMin, 1e-6)
        assertEquals(1.75, atThreeQuarters.hdrMax, 1e-6)
        assertEquals(0.25, atThreeQuarters.hdrOffset, 1e-6)

        val atOne = Env.blendSky(a, b, 1.0)
        assertEquals(2, atOne.skyVersion)
        assertEquals(3, atOne.hdrTonemapper)
        assertEquals(200000.0, atOne.sunBrightness, 1e-6)
    }

    @Test
    fun `DynamicSH desaturation responds monotonically to ambient_sky_saturation without altering DynamicCubemap`() {
        val baseFrame = mapOf<String, Any?>(
            "sunlight_color" to listOf(0.0, 0.0, 0.0),
            "blue_horizon" to listOf(0.2, 0.4, 0.9),
            "blue_density" to listOf(0.1, 0.3, 0.95),
            "sun_rotation" to listOf(0.0, 0.7071, 0.0, 0.7071),
            "moon_rotation" to listOf(0.0, 0.7071, 0.0, 0.7071),
        )
        val v1Sky = Env.normalizeSky(baseFrame + ("sky_version" to 1) + ("ambient_sky_saturation" to 1.0))
        val v2Zero = Env.normalizeSky(baseFrame + ("sky_version" to 2) + ("ambient_sky_saturation" to 0.0))
        val v2Half = Env.normalizeSky(baseFrame + ("sky_version" to 2) + ("ambient_sky_saturation" to 0.5))
        val v2Full = Env.normalizeSky(baseFrame + ("sky_version" to 2) + ("ambient_sky_saturation" to 1.0))
        val v2ClampedHigh = Env.normalizeSky(baseFrame + ("sky_version" to 2) + ("ambient_sky_saturation" to 2.5))
        val v2ClampedLow = Env.normalizeSky(baseFrame + ("sky_version" to 2) + ("ambient_sky_saturation" to -1.0))

        val state = Env.skyState(v2Zero)
        val shV1 = DynamicSH.computeSH(v1Sky, state)
        val shZero = DynamicSH.computeSH(v2Zero, state)
        val shHalf = DynamicSH.computeSH(v2Half, state)
        val shFull = DynamicSH.computeSH(v2Full, state)
        val shHigh = DynamicSH.computeSH(v2ClampedHigh, state)
        val shLow = DynamicSH.computeSH(v2ClampedLow, state)

        // v1 always desaturates to 0.0 even if ambient_sky_saturation is set to 1.0.
        assertTrue(shV1.contentEquals(shZero))
        assertTrue(shLow.contentEquals(shZero))
        assertTrue(shHigh.contentEquals(shFull))

        // At saturation 0.0 (with sun/moon down), L0 R == G == B (neutral grey diffuse irradiance).
        assertEquals(shZero[0], shZero[1], 1e-4f)
        assertEquals(shZero[1], shZero[2], 1e-4f)

        // Blue channel chroma grows monotonically from 0.0 -> 0.5 -> 1.0.
        val chromaZero = shZero[2] - shZero[0]
        val chromaHalf = shHalf[2] - shHalf[0]
        val chromaFull = shFull[2] - shFull[0]
        assertTrue("chromaZero=$chromaZero", abs(chromaZero) < 1e-4f)
        assertTrue("Expected 0 < chromaHalf ($chromaHalf) < chromaFull ($chromaFull)", chromaHalf > 0.05f && chromaFull > chromaHalf * 1.5f)

        // DynamicCubemap renders identical full-color radiance regardless of ambient_sky_saturation.
        val cubeZero = DynamicCubemap.generate(v2Zero, state, size = 4)
        val cubeFull = DynamicCubemap.generate(v2Full, state, size = 4)
        assertEquals(cubeZero.totalBytes(), cubeFull.totalBytes())
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            val bufZero = cubeZero.faceBuffer(0, face)
            val bufFull = cubeFull.faceBuffer(0, face)
            assertEquals("Cubemap face $face must be unaffected by ambient_sky_saturation", bufZero, bufFull)
        }
    }

    @Test
    fun `resolveSunLightIntensity preserves v1, scales v2 proportionally, clamps extremes, and applies lightning boost`() {
        val baseSun = 3.0f
        val v1Sky = Env.normalizeSky(mapOf("sky_version" to 1, "sun_brightness" to 260000.0))
        // v1 sky ignores sun_brightness and keeps base intensity.
        assertEquals(baseSun, FilamentRenderPolicy.resolveSunLightIntensity(v1Sky, baseSun), 1e-5f)

        val v2Default = Env.normalizeSky(mapOf("sky_version" to 2))
        assertEquals(baseSun, FilamentRenderPolicy.resolveSunLightIntensity(v2Default, baseSun), 1e-5f)

        val v2Double = Env.normalizeSky(mapOf("sky_version" to 2, "sun_brightness" to 260000.0))
        assertEquals(baseSun * 2.0f, FilamentRenderPolicy.resolveSunLightIntensity(v2Double, baseSun), 1e-4f)

        val v2Half = Env.normalizeSky(mapOf("sky_version" to 2, "sun_brightness" to 65000.0))
        assertEquals(baseSun * 0.5f, FilamentRenderPolicy.resolveSunLightIntensity(v2Half, baseSun), 1e-4f)

        // Lightning boost multiplies on top of the scaled v2 sun intensity.
        assertEquals(
            baseSun * 2.0f * (1f + 1.5f),
            FilamentRenderPolicy.resolveSunLightIntensity(v2Double, baseSun, lightningBoost = 1.5f),
            1e-4f,
        )

        // Extreme values clamp to safe photometric bounds.
        val v2Negative = Env.normalizeSky(mapOf("sky_version" to 2, "sun_brightness" to -50000.0))
        assertEquals(0f, FilamentRenderPolicy.resolveSunLightIntensity(v2Negative, baseSun), 1e-5f)

        val v2Extreme = Env.normalizeSky(mapOf("sky_version" to 2, "sun_brightness" to 100_000_000.0))
        assertEquals(
            baseSun * FilamentRenderPolicy.MAX_SUN_BRIGHTNESS_SCALE,
            FilamentRenderPolicy.resolveSunLightIntensity(v2Extreme, baseSun),
            1e-4f,
        )
    }

    @Test
    fun `AdaptiveExposure and resolveCameraExposure honor EEP v2 hdr_min, hdr_max, hdr_offset and Phototools precedence`() {
        val v2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to -2.0,
                "hdr_max" to 1.5,
                "hdr_offset" to 0.5,
            ),
        )
        val bounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(v2Sky, phototoolsExposureOverrideActive = false)
        assertTrue(bounds.active)
        assertEquals(-2.0f, bounds.minEv, 1e-5f)
        assertEquals(1.5f, bounds.maxEv, 1e-5f)
        assertEquals(0.5f, bounds.offsetEv, 1e-5f)

        // AdaptiveExposure converges to offset in reference daylight and clamps at v2 bounds.
        val adaptive = AdaptiveExposure()
        var ev = 0f
        repeat(20) {
            ev = adaptive.update(
                luminanceProxy = AdaptiveExposure.REFERENCE_LUMINANCE,
                dtSeconds = 1f,
                minEv = bounds.minEv,
                maxEv = bounds.maxEv,
                evOffset = bounds.offsetEv,
            )
        }
        assertEquals(0.5f, ev, AdaptiveExposure.QUANTUM_EV)

        repeat(20) {
            ev = adaptive.update(
                luminanceProxy = AdaptiveExposure.REFERENCE_LUMINANCE * 16f,
                dtSeconds = 1f,
                minEv = bounds.minEv,
                maxEv = bounds.maxEv,
                evOffset = bounds.offsetEv,
            )
        }
        assertEquals(-2.0f, ev, AdaptiveExposure.QUANTUM_EV)

        // Camera exposure applies v2 offset even when adaptive exposure is disabled.
        val staticV2Plan = FilamentRenderPolicy.resolveCameraExposure(
            adaptiveExposureEnabled = false,
            adaptiveExposureEv = 0f,
            eepExposureBounds = bounds,
        )
        assertEquals(0.5f, staticV2Plan.adaptiveExposureEv, 1e-4f)
        assertEquals(2.0.pow(0.5).toFloat(), staticV2Plan.exposureMultiplier, 1e-4f)

        // Camera exposure clamps adaptive EV to v2 [hdr_min, hdr_max] without altering ColorGrading.
        val adaptiveV2Plan = FilamentRenderPolicy.resolveCameraExposure(
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = -3.5f,
            eepExposureBounds = bounds,
        )
        assertEquals(-2.0f, adaptiveV2Plan.adaptiveExposureEv, 1e-4f)

        // Inverted or extreme v2 bounds sanitize safely.
        val invertedSky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to 9.0,
                "hdr_max" to -9.0,
                "hdr_offset" to 12.0,
            ),
        )
        val sanitizedBounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(invertedSky)
        assertEquals(AdaptiveExposure.ABSOLUTE_MAX_EV, sanitizedBounds.minEv, 1e-5f)
        assertEquals(AdaptiveExposure.ABSOLUTE_MAX_EV, sanitizedBounds.maxEv, 1e-5f)
        assertEquals(AdaptiveExposure.ABSOLUTE_MAX_EV, sanitizedBounds.offsetEv, 1e-5f)

        // Phototools manual exposure or non-neutral look filter disables EEP v2 camera exposure override.
        val manualExposureLook = CinematicLookSettings(exposureEv = 0.4f)
        assertTrue(CinematicLook.hasPhototoolsExposureOverride(manualExposureLook))
        val overriddenBounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(
            v2Sky,
            phototoolsExposureOverrideActive = CinematicLook.hasPhototoolsExposureOverride(manualExposureLook),
        )
        assertFalse(overriddenBounds.active)
        val neutralLook = CinematicLookSettings.DEFAULT
        assertFalse(CinematicLook.hasPhototoolsExposureOverride(neutralLook))
    }

    @Test
    fun `CinematicLook maps discrete EEP v2 hdr_tonemapper when Phototools is neutral and yields when Phototools overrides`() {
        // v1 sky always preserves ToneMapperCurve.NEUTRAL regardless of hdr_tonemapper.
        assertEquals(ToneMapperCurve.NEUTRAL, CinematicLook.resolveEepToneMapper(1, 1, 1.0))
        assertEquals(ToneMapperCurve.NEUTRAL, CinematicLook.resolveEepToneMapper(1, 3, 1.0))

        // v2 sky below blend threshold preserves ToneMapperCurve.NEUTRAL.
        assertEquals(ToneMapperCurve.NEUTRAL, CinematicLook.resolveEepToneMapper(2, 1, 0.25))
        assertEquals(ToneMapperCurve.NEUTRAL, CinematicLook.resolveEepToneMapper(2, 3, Double.NaN))

        // v2 sky at/above threshold maps discrete tonemapper IDs.
        assertEquals(ToneMapperCurve.NEUTRAL, CinematicLook.resolveEepToneMapper(2, 0, 1.0))
        assertEquals(ToneMapperCurve.ACES, CinematicLook.resolveEepToneMapper(2, 1, 0.5))
        assertEquals(ToneMapperCurve.PBR_NEUTRAL, CinematicLook.resolveEepToneMapper(2, 2, 1.0))
        assertEquals(ToneMapperCurve.AGX, CinematicLook.resolveEepToneMapper(2, 3, 1.0))
        assertEquals(ToneMapperCurve.FILMIC, CinematicLook.resolveEepToneMapper(2, 4, 1.0))

        // Neutral Phototools honors EEP v2 tone mapper.
        val eepResolved = CinematicLook.resolve(
            CinematicLookSettings.DEFAULT,
            eepToneMapper = ToneMapperCurve.AGX,
        )
        assertEquals(ToneMapperCurve.AGX, eepResolved.toneMapper)

        // Explicit Phototools tone mapper remains authoritative over EEP v2 tone mapper.
        val phototoolsOverride = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.AGX_GOLDEN,
            ),
            eepToneMapper = ToneMapperCurve.ACES,
        )
        assertEquals(ToneMapperCurve.AGX_GOLDEN, phototoolsOverride.toneMapper)
    }
}
