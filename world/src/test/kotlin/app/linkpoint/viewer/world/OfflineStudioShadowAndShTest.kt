package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OfflineStudioShadowAndShTest {

    /**
     * Evaluates Filament's pre-scaled 3-band SH diffuse irradiance for unit normal `(nx, ny, nz)`.
     * Matches Filament's `irradianceSH` shader convention (positive signs on all terms since
     * Condon-Shortley signs are already folded into the pre-scaled coefficients by [DynamicSH]).
     */
    private fun evaluateFilamentIrradianceSh(sh: FloatArray, nx: Float, ny: Float, nz: Float): FloatArray {
        val out = FloatArray(3)
        for (c in 0 until 3) {
            var v = sh[0 * 3 + c]
            v += sh[1 * 3 + c] * ny
            v += sh[2 * 3 + c] * nz
            v += sh[3 * 3 + c] * nx
            v += sh[4 * 3 + c] * (nx * ny)
            v += sh[5 * 3 + c] * (ny * nz)
            v += sh[6 * 3 + c] * (3f * nz * nz - 1f)
            v += sh[7 * 3 + c] * (nx * nz)
            v += sh[8 * 3 + c] * (nx * nx - ny * ny)
            out[c] = v
        }
        return out
    }

    @Test
    fun computeStudioIrradianceShProducesFiniteDirectional3BandShForAllPresets() {
        for (preset in DressingRoomLightingPreset.entries) {
            val sh = computeStudioIrradianceSh(preset)
            assertEquals("Expected 27 floats for ${preset.name}", DynamicSH.SH_COEFFS, sh.size)
            for (i in sh.indices) {
                assertTrue("SH[$i] must be finite for ${preset.name}", sh[i].isFinite())
            }
            // Positive L00 diffuse energy across all RGB channels.
            assertTrue("L00 R must be > 0 for ${preset.name}", sh[0] > 0.05f)
            assertTrue("L00 G must be > 0 for ${preset.name}", sh[1] > 0.05f)
            assertTrue("L00 B must be > 0 for ${preset.name}", sh[2] > 0.05f)

            // Non-zero directional energy in higher bands (L1/L2).
            var directionalEnergy = 0f
            for (i in 3 until DynamicSH.SH_COEFFS) {
                directionalEnergy += abs(sh[i])
            }
            assertTrue("Higher-band SH energy must be > 0 for ${preset.name}", directionalEnergy > 0.05f)

            // Surface facing toward the key light (-keyDirection) receives more irradiance than
            // surface facing away from the key light (+keyDirection).
            val towardKey = normalizeStudioLightVec(
                -preset.keyDirection[0],
                -preset.keyDirection[1],
                -preset.keyDirection[2],
            )
            val irrTowardKey = evaluateFilamentIrradianceSh(sh, towardKey[0], towardKey[1], towardKey[2])
            val irrAwayFromKey = evaluateFilamentIrradianceSh(sh, -towardKey[0], -towardKey[1], -towardKey[2])
            val lumaToward = irrTowardKey[0] + irrTowardKey[1] + irrTowardKey[2]
            val lumaAway = irrAwayFromKey[0] + irrAwayFromKey[1] + irrAwayFromKey[2]
            assertTrue(
                "Preset ${preset.name} should have higher irradiance facing key light ($lumaToward) than opposite ($lumaAway)",
                lumaToward > lumaAway,
            )
        }

        // Distinct color temperature between WARM_PORTRAIT and RIM_DRAMA.
        val warm = computeStudioIrradianceSh(DressingRoomLightingPreset.WARM_PORTRAIT)
        val cool = computeStudioIrradianceSh(DressingRoomLightingPreset.RIM_DRAMA)
        assertTrue(
            "WARM_PORTRAIT should have higher R/B L00 ratio than RIM_DRAMA",
            (warm[0] / warm[2]) > (cool[0] / cool[2]),
        )
    }

    @Test
    fun resolveDressingRoomRenderProfileGatesShadowsAndSsaoByTierPowerThermalAndPostFx() {
        val highEnd = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        assertTrue(highEnd.shadowsEnabled)
        assertEquals(HIGH_END_STUDIO_SHADOW_MAP_SIZE, highEnd.shadowMapSize)
        assertTrue(highEnd.ssaoEnabled)
        assertEquals(1.0f, highEnd.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.HIGH, highEnd.ssaoQuality)
        assertTrue(highEnd.screenSpaceRefractionEnabled)

        val standard = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertTrue(standard.shadowsEnabled)
        assertEquals(DEFAULT_STUDIO_SHADOW_MAP_SIZE, standard.shadowMapSize)
        assertTrue(standard.ssaoEnabled)
        assertEquals(0.5f, standard.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.MEDIUM, standard.ssaoQuality)
        assertTrue(standard.screenSpaceRefractionEnabled)

        val highEndPreThrottle = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertTrue(highEndPreThrottle.shadowsEnabled)
        assertEquals(DEFAULT_STUDIO_SHADOW_MAP_SIZE, highEndPreThrottle.shadowMapSize)
        assertTrue(highEndPreThrottle.ssaoEnabled)
        assertEquals(0.5f, highEndPreThrottle.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.MEDIUM, highEndPreThrottle.ssaoQuality)
        assertTrue(highEndPreThrottle.screenSpaceRefractionEnabled)

        val disabledProfiles = listOf(
            resolveDressingRoomRenderProfile(
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingSupported = true,
            ),
            resolveDressingRoomRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                batterySaverEnabled = true,
            ),
            resolveDressingRoomRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                gameMode = AndroidGameMode.BATTERY,
            ),
            resolveDressingRoomRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            ),
            resolveDressingRoomRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = false,
            ),
        )
        for (profile in disabledProfiles) {
            assertFalse(profile.shadowsEnabled)
            assertEquals(0, profile.shadowMapSize)
            assertFalse(profile.ssaoEnabled)
            assertEquals(FilamentQualityLevel.LOW, profile.ssaoQuality)
            assertFalse(profile.screenSpaceRefractionEnabled)
        }
    }

    @Test
    fun resolveBuildStudioRenderProfileGatesShadowsAndSsaoByTierPowerThermalAndPostFx() {
        val highEnd = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        assertTrue(highEnd.shadowsEnabled)
        assertEquals(HIGH_END_STUDIO_SHADOW_MAP_SIZE, highEnd.shadowMapSize)
        assertTrue(highEnd.ssaoEnabled)
        assertEquals(1.0f, highEnd.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.HIGH, highEnd.ssaoQuality)
        assertTrue(highEnd.screenSpaceRefractionEnabled)

        val standard = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertTrue(standard.shadowsEnabled)
        assertEquals(DEFAULT_STUDIO_SHADOW_MAP_SIZE, standard.shadowMapSize)
        assertTrue(standard.ssaoEnabled)
        assertEquals(0.5f, standard.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.MEDIUM, standard.ssaoQuality)
        assertTrue(standard.screenSpaceRefractionEnabled)

        val disabledProfiles = listOf(
            resolveBuildStudioRenderProfile(
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingSupported = true,
            ),
            resolveBuildStudioRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                batterySaverEnabled = true,
            ),
            resolveBuildStudioRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                gameMode = AndroidGameMode.BATTERY,
            ),
            resolveBuildStudioRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            ),
            resolveBuildStudioRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = false,
            ),
        )
        for (profile in disabledProfiles) {
            assertFalse(profile.shadowsEnabled)
            assertEquals(0, profile.shadowMapSize)
            assertFalse(profile.ssaoEnabled)
            assertEquals(FilamentQualityLevel.LOW, profile.ssaoQuality)
            assertFalse(profile.screenSpaceRefractionEnabled)
        }
    }

    @Test
    fun resolveStudioRenderProfilesEnforceSharedHdrBufferAndDitheringPolicy() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val dressingNormal = resolveDressingRoomRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
            )
            assertEquals(FilamentQualityLevel.HIGH, dressingNormal.hdrColorBufferQuality)
            assertEquals(FilamentDithering.TEMPORAL, dressingNormal.dithering)

            val buildNormal = resolveBuildStudioRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
            )
            assertEquals(FilamentQualityLevel.HIGH, buildNormal.hdrColorBufferQuality)
            assertEquals(FilamentDithering.TEMPORAL, buildNormal.dithering)

            val dressingPreThrottle = resolveDressingRoomRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            )
            assertEquals(FilamentQualityLevel.HIGH, dressingPreThrottle.hdrColorBufferQuality)
            assertEquals(FilamentDithering.TEMPORAL, dressingPreThrottle.dithering)

            val buildPreThrottle = resolveBuildStudioRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            )
            assertEquals(FilamentQualityLevel.HIGH, buildPreThrottle.hdrColorBufferQuality)
            assertEquals(FilamentDithering.TEMPORAL, buildPreThrottle.dithering)
        }

        val constrainedOrThrottledDressing = listOf(
            resolveDressingRoomRenderProfile(deviceTier = DeviceTier.CONSTRAINED, postProcessingSupported = true),
            resolveDressingRoomRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, batterySaverEnabled = true),
            resolveDressingRoomRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, gameMode = AndroidGameMode.BATTERY),
            resolveDressingRoomRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, thermalTier = ThermalHeadroomTier.THROTTLED),
        )
        for (profile in constrainedOrThrottledDressing) {
            assertEquals(FilamentQualityLevel.MEDIUM, profile.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, profile.dithering)
        }

        val constrainedOrThrottledBuild = listOf(
            resolveBuildStudioRenderProfile(deviceTier = DeviceTier.CONSTRAINED, postProcessingSupported = true),
            resolveBuildStudioRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, batterySaverEnabled = true),
            resolveBuildStudioRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, gameMode = AndroidGameMode.BATTERY),
            resolveBuildStudioRenderProfile(deviceTier = DeviceTier.HIGH_END, postProcessingSupported = true, thermalTier = ThermalHeadroomTier.THROTTLED),
        )
        for (profile in constrainedOrThrottledBuild) {
            assertEquals(FilamentQualityLevel.MEDIUM, profile.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, profile.dithering)
        }

        for (tier in DeviceTier.entries) {
            val dressingNoPostFx = resolveDressingRoomRenderProfile(deviceTier = tier, postProcessingSupported = false)
            assertEquals(FilamentQualityLevel.LOW, dressingNoPostFx.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, dressingNoPostFx.dithering)

            val buildNoPostFx = resolveBuildStudioRenderProfile(deviceTier = tier, postProcessingSupported = false)
            assertEquals(FilamentQualityLevel.LOW, buildNoPostFx.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, buildNoPostFx.dithering)
        }
    }

    @Test
    fun buildStudioKeyShadowOptionsConfiguresCompactSingleCascadePcfVolume() {
        val opts = buildStudioKeyShadowOptions(
            mapSize = HIGH_END_STUDIO_SHADOW_MAP_SIZE,
            shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
        )
        assertEquals(1, opts.shadowCascades)
        assertEquals(HIGH_END_STUDIO_SHADOW_MAP_SIZE, opts.mapSize)
        assertTrue(opts.stable)
        assertEquals(BUILD_STUDIO_SHADOW_FAR_METERS, opts.shadowFar, 0.001f)
        assertFalse(opts.screenSpaceContactShadows)

        val fallback = buildStudioKeyShadowOptions(
            mapSize = 0,
            shadowFarMeters = Float.NaN,
        )
        assertEquals(1, fallback.shadowCascades)
        assertEquals(DEFAULT_STUDIO_SHADOW_MAP_SIZE, fallback.mapSize)
        assertEquals(DEFAULT_STUDIO_SHADOW_FAR_METERS, fallback.shadowFar, 0.001f)
    }

    @Test
    fun resolveStudioFaceShadowFlagsCoversEveryShader() {
        assertEquals(
            StudioFaceShadowFlags(castShadows = true, receiveShadows = true),
            resolveStudioFaceShadowFlags(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT),
        )
        assertEquals(
            StudioFaceShadowFlags(castShadows = true, receiveShadows = true),
            resolveStudioFaceShadowFlags(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT),
        )
        assertEquals(
            StudioFaceShadowFlags(castShadows = false, receiveShadows = true),
            resolveStudioFaceShadowFlags(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT),
        )
        assertEquals(
            StudioFaceShadowFlags(castShadows = false, receiveShadows = true),
            resolveStudioFaceShadowFlags(WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT),
        )
        assertEquals(
            StudioFaceShadowFlags(castShadows = false, receiveShadows = true),
            resolveStudioFaceShadowFlags(WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT),
        )
        val unlitShaders = listOf(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        )
        for (unlit in unlitShaders) {
            assertEquals(
                StudioFaceShadowFlags(castShadows = false, receiveShadows = false),
                resolveStudioFaceShadowFlags(unlit),
            )
        }
    }

    @Test
    fun shadowCatcherFloorPlacementAndTransformComputeExpectedGroundPlane() {
        assertEquals(-0.902f, resolveDressingRoomShadowFloorZ(1.8f), 0.0001f)
        assertEquals(-0.902f, resolveDressingRoomShadowFloorZ(Float.NaN), 0.0001f)
        assertEquals(-0.302f, resolveDressingRoomShadowFloorZ(0.3f), 0.0001f)
        assertEquals(-2.002f, resolveDressingRoomShadowFloorZ(6.0f), 0.0001f)
        assertEquals(-0.001f, BUILD_STUDIO_SHADOW_FLOOR_Z, 0.0001f)

        val matrix = FloatArray(16)
        buildStudioShadowFloorTransform(sizeMeters = 24f, floorZ = BUILD_STUDIO_SHADOW_FLOOR_Z, out = matrix)
        assertEquals(24f, matrix[0], 0.0001f)
        assertEquals(24f, matrix[5], 0.0001f)
        assertEquals(1f, matrix[10], 0.0001f)
        assertEquals(0f, matrix[12], 0.0001f)
        assertEquals(0f, matrix[13], 0.0001f)
        assertEquals(BUILD_STUDIO_SHADOW_FLOOR_Z, matrix[14], 0.0001f)
        assertEquals(1f, matrix[15], 0.0001f)

        val anchoredMatrix = FloatArray(16)
        buildStudioShadowFloorTransform(
            sizeMeters = 24f,
            floorZ = 24.749f,
            out = anchoredMatrix,
            centerX = 130f,
            centerY = 125f,
        )
        assertEquals(24f, anchoredMatrix[0], 0.0001f)
        assertEquals(24f, anchoredMatrix[5], 0.0001f)
        assertEquals(1f, anchoredMatrix[10], 0.0001f)
        assertEquals(130f, anchoredMatrix[12], 0.0001f)
        assertEquals(125f, anchoredMatrix[13], 0.0001f)
        assertEquals(24.749f, anchoredMatrix[14], 0.0001f)
        assertEquals(1f, anchoredMatrix[15], 0.0001f)

        val nonFiniteMatrix = FloatArray(16)
        buildStudioShadowFloorTransform(
            sizeMeters = Float.NaN,
            floorZ = Float.POSITIVE_INFINITY,
            out = nonFiniteMatrix,
            centerX = Float.NaN,
            centerY = Float.NEGATIVE_INFINITY,
        )
        assertEquals(1f, nonFiniteMatrix[0], 0.0001f)
        assertEquals(1f, nonFiniteMatrix[5], 0.0001f)
        assertEquals(0f, nonFiniteMatrix[12], 0.0001f)
        assertEquals(0f, nonFiniteMatrix[13], 0.0001f)
        assertEquals(0f, nonFiniteMatrix[14], 0.0001f)
        assertEquals(1f, nonFiniteMatrix[15], 0.0001f)
    }
}
