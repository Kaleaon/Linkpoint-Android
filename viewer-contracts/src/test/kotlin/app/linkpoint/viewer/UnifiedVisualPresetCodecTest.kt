package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.ThermalHeadroomTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UnifiedVisualPresetCodecTest {

    @Test
    fun roundTripsFullFourDomainPresetWithoutComparisonState() {
        val assetId = UUID.fromString("12345678-1234-5678-9abc-def012345678")
        val preset = UnifiedVisualPreset(
            id = "scene-1",
            name = "Golden Portrait",
            sky = UnifiedSkySnapshot(
                activePreset = "Golden Hour",
                sunAzimuthDeg = 245f,
                sunElevationDeg = 18f,
                activeAssetId = assetId,
                weatherPreset = WeatherPreset.LIGHT_RAIN,
            ),
            look = CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.AGX_GOLDEN,
                exposureEv = 0.35f,
                contrast = 1.15f,
                saturation = 1.12f,
                temperature = 0.25f,
                tint = -0.05f,
                shadowsBalance = -0.1f,
                midtonesBalance = 0.05f,
                highlightsBalance = 0.2f,
                dofEnabled = true,
                dofFocusMode = DofFocusMode.MANUAL,
                dofFocusDistanceMeters = 4.2f,
                dofApertureFStop = 2.0f,
                vignetteEnabled = true,
                vignetteMidPoint = 0.45f,
                vignetteRoundness = 0.6f,
                vignetteFeather = 0.55f,
                isolateSelfOnly = false,
                studioBackdrop = StudioBackdropMode.WORLD,
                bloomAnamorphism = 0.3f,
                bloomLensFlare = true,
            ),
            quality = UnifiedQualitySnapshot(
                shadowDetail = 2,
                shadowResolutionScale = 1.25f,
                lodFactor = 1.5f,
                antiAliasingMode = AntiAliasingMode.MSAA_4X,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                glowOn = true,
                dynamicSkyIbl = true,
            ),
            camera = CameraBookmark(
                id = "cam-1",
                name = "Golden Portrait",
                yaw = 0.75f,
                pitch = 0.12f,
                distance = 3.2f,
                fovDegrees = 42f,
                mode = CameraMode.FOCUS,
                focusTarget = Vec3(128f, 129.5f, 24.5f),
                freeOffset = Vec3.ZERO,
                rollDegrees = 6f,
            ),
        )

        val encoded = UnifiedVisualPresetCodec.encode(listOf(preset))
        assertFalse("Ephemeral comparison state must never be serialized", encoded.contains("splitWipeEnabled"))
        assertFalse("Ephemeral bypass state must never be serialized", encoded.contains("bypassActive"))
        assertFalse("Ephemeral referenceLook must never be serialized", encoded.contains("referenceLook"))

        val decoded = UnifiedVisualPresetCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(preset, decoded.single())
        assertEquals(
            setOf(
                UnifiedPresetDomain.SKY,
                UnifiedPresetDomain.LOOK,
                UnifiedPresetDomain.QUALITY,
                UnifiedPresetDomain.CAMERA,
            ),
            decoded.single().includedDomains,
        )
    }

    @Test
    fun roundTripsPartialDomainPresetWithNullOptionalDomains() {
        val partial = UnifiedVisualPreset(
            id = "p-partial",
            name = "Sky & Look Only",
            sky = UnifiedSkySnapshot(activePreset = "Midnight", sunAzimuthDeg = 180f, sunElevationDeg = -28f),
            look = CinematicLookSettings(lookFilter = PhotoLookFilter.NOIR),
            quality = null,
            camera = null,
        )

        val decoded = UnifiedVisualPresetCodec.decode(UnifiedVisualPresetCodec.encode(listOf(partial)))
        assertEquals(1, decoded.size)
        val restored = decoded.single()
        assertEquals(partial.sky, restored.sky)
        assertEquals(partial.look, restored.look)
        assertNull(restored.quality)
        assertNull(restored.camera)
        assertEquals(setOf(UnifiedPresetDomain.SKY, UnifiedPresetDomain.LOOK), restored.includedDomains)
    }

    @Test
    fun clampsOutOfRangeAndNonFiniteNumericValuesOnDecode() {
        val raw = """
            {
              "v": 1,
              "items": [
                {
                  "id": "clamped",
                  "name": "   Extreme   Preset   Name That Exceeds Forty Eight Characters By Quite A Lot  ",
                  "sky": {
                    "activePreset": "Custom",
                    "sunAzimuthDeg": 999.0,
                    "sunElevationDeg": -120.0,
                    "activeAssetId": "not-a-uuid",
                    "weatherPreset": "UNKNOWN_WEATHER"
                  },
                  "look": {
                    "exposureEv": 99.0,
                    "contrast": -5.0,
                    "saturation": 10.0,
                    "dofApertureFStop": 0.1
                  },
                  "quality": {
                    "shadowDetail": 99,
                    "shadowResolutionScale": 5.0,
                    "lodFactor": 9.0,
                    "antiAliasingMode": "invalid",
                    "ssaoQuality": "invalid"
                  },
                  "camera": {
                    "id": "c1",
                    "name": "Cam",
                    "yaw": 0.5,
                    "pitch": 9.0,
                    "distance": -10.0,
                    "fovDegrees": 300.0,
                    "rollDegrees": -200.0
                  }
                }
              ]
            }
        """.trimIndent()

        val decoded = UnifiedVisualPresetCodec.decode(raw)
        assertEquals(1, decoded.size)
        val p = decoded.single()
        assertTrue(p.name.length <= UnifiedVisualPreset.MAX_NAME_LENGTH)
        assertFalse(p.name.contains("  "))
        val sky = requireNotNull(p.sky)
        assertEquals(UnifiedSkySnapshot.MAX_SUN_AZIMUTH_DEG, sky.sunAzimuthDeg, 0.001f)
        assertEquals(UnifiedSkySnapshot.MIN_SUN_ELEVATION_DEG, sky.sunElevationDeg, 0.001f)
        assertNull(sky.activeAssetId)
        assertEquals(WeatherPreset.CLEAR, sky.weatherPreset)

        val look = requireNotNull(p.look)
        assertEquals(2.0f, look.exposureEv, 0.001f)
        assertEquals(0.4f, look.contrast, 0.001f)
        assertEquals(2.0f, look.saturation, 0.001f)
        assertEquals(1.4f, look.dofApertureFStop, 0.001f)

        val quality = requireNotNull(p.quality)
        assertEquals(2, quality.shadowDetail)
        assertEquals(1.5f, quality.shadowResolutionScale, 0.001f)
        assertEquals(RenderSettingBounds.MAX_LOD_FACTOR, quality.lodFactor, 0.001f)

        val camera = requireNotNull(p.camera)
        assertEquals(1.42f, camera.pitch, 0.001f)
        assertEquals(CameraRig.MIN_DISTANCE, camera.distance, 0.001f)
        assertEquals(CameraRig.MAX_FOV_DEGREES, camera.fovDegrees, 0.001f)
        assertEquals(CameraRig.MIN_ROLL_DEGREES, camera.rollDegrees, 0.001f)
    }

    @Test
    fun enforcesMax24EntriesAndCaseInsensitiveDeduplication() {
        val presets = (1..30).map { i ->
            UnifiedVisualPreset(
                id = "id-$i",
                name = "Preset $i",
                look = CinematicLookSettings(exposureEv = (i % 3) * 0.1f),
            )
        } + UnifiedVisualPreset(
            id = "dup",
            name = "preset 1",
            look = CinematicLookSettings(exposureEv = 1.0f),
        )

        val encoded = UnifiedVisualPresetCodec.encode(presets)
        val decoded = UnifiedVisualPresetCodec.decode(encoded)
        assertEquals(UnifiedVisualPreset.MAX_SAVED_PRESETS, decoded.size)
        assertEquals("Preset 1", decoded.first().name)
        assertEquals("Preset 24", decoded.last().name)
    }

    @Test
    fun malformedJsonAndUnsupportedVersionFallBackToEmptyList() {
        assertTrue(UnifiedVisualPresetCodec.decode(null).isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("").isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("{not-valid-json").isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("12345").isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("""{"v":99,"items":[{"name":"Future","look":{}}]}""").isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("""{"v":1,"items":[{"name":"EmptyDomains"}]}""").isEmpty())
        assertTrue(UnifiedVisualPresetCodec.decode("""{"v":1,"items":[{"name":"   ","look":{}}]}""").isEmpty())
    }

    @Test
    fun phototoolsSkyStateCodecRoundTripsAndFallsBackSafely() {
        val assetId = UUID.randomUUID()
        val state = PhototoolsSkyState(
            activePreset = "Sunset",
            sunAzimuthDeg = 265f,
            sunElevationDeg = 6f,
            activeAssetId = assetId,
            activeWaterPreset = "Clear Tropical",
        )
        val decoded = PhototoolsSkyStateCodec.decode(PhototoolsSkyStateCodec.encode(state))
        assertEquals(state, decoded)

        val legacyDecoded = PhototoolsSkyStateCodec.decode(
            """{"v":1,"activePreset":"Golden Hour","sunAzimuthDeg":245.0,"sunElevationDeg":18.0}""",
        )
        assertEquals("Golden Hour", legacyDecoded.activePreset)
        assertEquals("Region", legacyDecoded.activeWaterPreset)

        assertEquals(PhototoolsSkyState(), PhototoolsSkyStateCodec.decode(null))
        assertEquals(PhototoolsSkyState(), PhototoolsSkyStateCodec.decode("{corrupt"))
        assertEquals(PhototoolsSkyState(), PhototoolsSkyStateCodec.decode("""{"v":2,"activePreset":"Midday"}"""))
    }

    @Test
    fun unifiedSkySnapshotRoundTripsActiveAssetGridKeyAndDecodesLegacyPayloads() {
        val assetId = UUID.fromString("12345678-1234-5678-9abc-def012345678")
        val taggedPreset = UnifiedVisualPreset(
            id = "tagged-sky",
            name = "Tagged Sky",
            sky = UnifiedSkySnapshot(
                activePreset = "Grid A Custom Sky",
                sunAzimuthDeg = 190f,
                sunElevationDeg = 24f,
                activeAssetId = assetId,
                weatherPreset = WeatherPreset.CLEAR,
                activeAssetGridKey = "osgrid",
            ),
        )
        val encoded = UnifiedVisualPresetCodec.encode(listOf(taggedPreset))
        assertTrue(encoded.contains("\"activeAssetGridKey\":\"osgrid\""))
        val decoded = UnifiedVisualPresetCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(assetId, decoded.single().sky?.activeAssetId)
        assertEquals("osgrid", decoded.single().sky?.activeAssetGridKey)

        // Legacy payload with activeAssetId and no activeAssetGridKey must decode cleanly with null grid key.
        val legacyRaw = """
            {
              "v": 1,
              "items": [
                {
                  "id": "legacy-sky",
                  "name": "Legacy Sky",
                  "sky": {
                    "activePreset": "Old Grid Sky",
                    "sunAzimuthDeg": 120.0,
                    "sunElevationDeg": 30.0,
                    "activeAssetId": "$assetId",
                    "weatherPreset": "CLEAR"
                  }
                }
              ]
            }
        """.trimIndent()
        val legacyDecoded = UnifiedVisualPresetCodec.decode(legacyRaw)
        assertEquals(1, legacyDecoded.size)
        assertEquals(assetId, legacyDecoded.single().sky?.activeAssetId)
        assertNull(legacyDecoded.single().sky?.activeAssetGridKey)

        // Blank grid key or null activeAssetId normalizes activeAssetGridKey to null.
        val builtInSnapshot = UnifiedSkySnapshot.from(
            skyState = PhototoolsSkyState(activePreset = "Golden Hour", activeAssetId = null),
            weatherPreset = WeatherPreset.CLEAR,
            activeAssetGridKey = "osgrid",
        )
        assertNull(builtInSnapshot.activeAssetGridKey)
        assertNull(
            UnifiedSkySnapshot(
                activePreset = "Blank Key",
                activeAssetId = assetId,
                activeAssetGridKey = "   ",
            ).sanitized().activeAssetGridKey,
        )
    }

    @Test
    fun resolveEffectiveUnifiedQualityPreservesAllFieldsWhenUnconstrainedOnFilament() {
        val highQuality = UnifiedQualitySnapshot(
            shadowDetail = 2,
            shadowResolutionScale = 1.5f,
            lodFactor = 2.0f,
            antiAliasingMode = AntiAliasingMode.MSAA_4X,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            glowOn = true,
            dynamicSkyIbl = true,
        )
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val resolved = resolveEffectiveUnifiedQuality(
                requested = highQuality,
                deviceTier = tier,
                effectiveBatterySaver = false,
                thermalTier = ThermalHeadroomTier.NORMAL,
                renderBackendStatus = filamentStatus,
            )
            assertEquals(highQuality, resolved.quality)
            assertNull(resolved.clampReason)
        }
    }

    @Test
    fun resolveEffectiveUnifiedQualityClampsConstrainedBatteryThermalAndGlesStates() {
        val highQuality = UnifiedQualitySnapshot(
            shadowDetail = 2,
            shadowResolutionScale = 1.5f,
            lodFactor = 2.0f,
            antiAliasingMode = AntiAliasingMode.MSAA_4X,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            glowOn = true,
            dynamicSkyIbl = true,
        )
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        val constrained = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = filamentStatus,
        )
        assertEquals(UnifiedPresetClampReason.CONSTRAINED_TIER, constrained.clampReason)
        assertEquals(1, constrained.quality.shadowDetail)
        assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, constrained.quality.shadowResolutionScale, 0.001f)
        assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, constrained.quality.lodFactor, 0.001f)
        assertEquals(AntiAliasingMode.NONE, constrained.quality.antiAliasingMode)
        assertEquals(SsaoQuality.OFF, constrained.quality.ssaoQuality)
        assertFalse(constrained.quality.ssrEnabled)
        assertFalse(constrained.quality.glowOn)
        assertFalse(constrained.quality.dynamicSkyIbl)

        val battery = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.STANDARD,
            effectiveBatterySaver = true,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = filamentStatus,
        )
        assertEquals(UnifiedPresetClampReason.BATTERY_SAVER, battery.clampReason)
        assertEquals(0, battery.quality.shadowDetail)
        assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, battery.quality.shadowResolutionScale, 0.001f)
        assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, battery.quality.lodFactor, 0.001f)
        assertEquals(AntiAliasingMode.NONE, battery.quality.antiAliasingMode)
        assertEquals(SsaoQuality.OFF, battery.quality.ssaoQuality)
        assertFalse(battery.quality.ssrEnabled)
        assertFalse(battery.quality.glowOn)
        assertFalse(battery.quality.dynamicSkyIbl)

        val preThrottle = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.STANDARD,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            renderBackendStatus = filamentStatus,
        )
        assertEquals(UnifiedPresetClampReason.THERMAL_PRE_THROTTLE, preThrottle.clampReason)
        assertEquals(0, preThrottle.quality.shadowDetail)
        assertEquals(DeviceTierDefaults.CONSTRAINED.shadowResolutionScale, preThrottle.quality.shadowResolutionScale, 0.001f)
        assertEquals(DeviceTierDefaults.CONSTRAINED.lodFactor, preThrottle.quality.lodFactor, 0.001f)
        assertEquals(AntiAliasingMode.NONE, preThrottle.quality.antiAliasingMode)
        assertEquals(SsaoQuality.OFF, preThrottle.quality.ssaoQuality)
        assertFalse(preThrottle.quality.ssrEnabled)
        assertFalse(preThrottle.quality.glowOn)
        assertFalse(preThrottle.quality.dynamicSkyIbl)

        val throttled = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.STANDARD,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.THROTTLED,
            renderBackendStatus = filamentStatus,
        )
        assertEquals(UnifiedPresetClampReason.THERMAL_THROTTLING, throttled.clampReason)
        assertEquals(0, throttled.quality.shadowDetail)
        assertEquals(AntiAliasingMode.NONE, throttled.quality.antiAliasingMode)
        assertEquals(SsaoQuality.OFF, throttled.quality.ssaoQuality)
        assertFalse(throttled.quality.ssrEnabled)
        assertFalse(throttled.quality.glowOn)
        assertFalse(throttled.quality.dynamicSkyIbl)

        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3ConstrainedFromDetail2 = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = gles3Status,
        )
        assertEquals(UnifiedPresetClampReason.CONSTRAINED_TIER, gles3ConstrainedFromDetail2.clampReason)
        assertEquals(1, gles3ConstrainedFromDetail2.quality.shadowDetail)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED.shadowResolutionScale,
            gles3ConstrainedFromDetail2.quality.shadowResolutionScale,
            0.001f,
        )

        val gles3ConstrainedFromDetail1 = resolveEffectiveUnifiedQuality(
            requested = highQuality.copy(
                shadowDetail = 1,
                shadowResolutionScale = DeviceTierDefaults.CONSTRAINED.shadowResolutionScale,
                lodFactor = DeviceTierDefaults.CONSTRAINED.lodFactor,
                antiAliasingMode = AntiAliasingMode.NONE,
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = false,
                glowOn = false,
                dynamicSkyIbl = false,
            ),
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = gles3Status,
        )
        assertEquals(1, gles3ConstrainedFromDetail1.quality.shadowDetail)
        assertNull(gles3ConstrainedFromDetail1.clampReason)

        val gles3ConstrainedBattery = resolveEffectiveUnifiedQuality(
            requested = highQuality.copy(shadowDetail = 1),
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = true,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = gles3Status,
        )
        assertEquals(UnifiedPresetClampReason.BATTERY_SAVER, gles3ConstrainedBattery.clampReason)
        assertEquals(0, gles3ConstrainedBattery.quality.shadowDetail)

        val gles2 = resolveEffectiveUnifiedQuality(
            requested = highQuality,
            deviceTier = DeviceTier.STANDARD,
            effectiveBatterySaver = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            renderBackendStatus = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 2,
                detectedGlesMinor = 0,
            ),
        )
        assertEquals(UnifiedPresetClampReason.GLES_UNSUPPORTED, gles2.clampReason)
        assertEquals(0, gles2.quality.shadowDetail)
        assertEquals(AntiAliasingMode.NONE, gles2.quality.antiAliasingMode)
        assertEquals(SsaoQuality.OFF, gles2.quality.ssaoQuality)
        assertFalse(gles2.quality.ssrEnabled)
        assertFalse(gles2.quality.dynamicSkyIbl)

        // Already-safe preset under constrained tier reports no clamp reason.
        val alreadySafe = UnifiedQualitySnapshot(
            shadowDetail = 0,
            shadowResolutionScale = 0.5f,
            lodFactor = 0.75f,
            antiAliasingMode = AntiAliasingMode.NONE,
            ssaoQuality = SsaoQuality.OFF,
            ssrEnabled = false,
            glowOn = false,
            dynamicSkyIbl = false,
        )
        val safeResult = resolveEffectiveUnifiedQuality(
            requested = alreadySafe,
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
            renderBackendStatus = filamentStatus,
        )
        assertEquals(alreadySafe, safeResult.quality)
        assertNull(safeResult.clampReason)
    }
}
