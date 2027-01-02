package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.POINT_SHADOW_BULB_RADIUS_METERS
import app.linkpoint.core.scene.POINT_SHADOW_MAP_SIZE_MAX
import app.linkpoint.core.scene.POINT_SHADOW_MAP_SIZE_MIN
import app.linkpoint.core.scene.SHADOW_FAR_HINT_DEFAULT
import app.linkpoint.core.scene.SPOT_SHADOW_BULB_RADIUS_METERS
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_DEFAULT
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_MAX
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_MIN
import app.linkpoint.core.scene.SUN_SHADOW_MAP_SIZE_MAX
import app.linkpoint.core.scene.SUN_SHADOW_MAP_SIZE_MEDIUM
import app.linkpoint.core.scene.SUN_SHADOW_MAP_SIZE_MIN
import app.linkpoint.core.scene.SunShadowOptions
import app.linkpoint.core.scene.blurHappySize
import app.linkpoint.core.scene.quantizeSunShadowMapSize
import app.linkpoint.core.scene.resolvePointShadowContactShadows
import app.linkpoint.core.scene.resolveSpotShadowContactShadows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin unit tests for in-place spotlight shadow toggling and
 * `buildSpotShadowOptions` configuration (`shadowFar` + tier-gated contact shadows).
 */
class SpotShadowInPlaceTest {
    @Test
    fun `shouldRebuildLightEntity returns false on same-type updates and true only on missing or type flips`() {
        // Shadow-only flips on an existing spotlight or point light stay in place.
        assertFalse(shouldRebuildLightEntity(previousIsSpot = true, currentIsSpot = true))
        assertFalse(shouldRebuildLightEntity(previousIsSpot = false, currentIsSpot = false))

        // Point <-> spot flips and missing previous spec require entity rebuild.
        assertTrue(shouldRebuildLightEntity(previousIsSpot = false, currentIsSpot = true))
        assertTrue(shouldRebuildLightEntity(previousIsSpot = true, currentIsSpot = false))
        assertTrue(shouldRebuildLightEntity(previousIsSpot = null, currentIsSpot = true))
        assertTrue(shouldRebuildLightEntity(previousIsSpot = null, currentIsSpot = false))
    }

    @Test
    fun `buildSpotShadowOptions configures shadowFar, contactShadows, mapSize, and biases`() {
        val enabled = buildSpotShadowOptions(
            mapSize = SPOT_SHADOW_MAP_SIZE_MAX,
            falloffMeters = 18.5f,
            contactShadows = true,
        )
        assertEquals(SPOT_SHADOW_MAP_SIZE_MAX, enabled.mapSize)
        assertEquals(0.001f, enabled.constantBias, 1e-6f)
        assertEquals(1.0f, enabled.normalBias, 1e-6f)
        assertEquals(SPOT_SHADOW_BULB_RADIUS_METERS, enabled.shadowBulbRadius, 1e-6f)
        assertEquals(18.5f, enabled.shadowFar, 1e-6f)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, enabled.shadowFarHint, 1e-6f)
        assertTrue(enabled.shadowFarHint > 0f)
        assertTrue(enabled.screenSpaceContactShadows)

        val disabled = buildSpotShadowOptions(
            mapSize = SPOT_SHADOW_MAP_SIZE_MIN,
            falloffMeters = 6.0f,
            contactShadows = false,
        )
        assertEquals(SPOT_SHADOW_MAP_SIZE_MIN, disabled.mapSize)
        assertEquals(6.0f, disabled.shadowFar, 1e-6f)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, disabled.shadowFarHint, 1e-6f)
        assertFalse(disabled.screenSpaceContactShadows)
    }

    @Test
    fun `buildSpotShadowOptions clamps small and non-finite falloffMeters to at least 1m`() {
        for (falloff in listOf(-5f, 0f, 0.25f, 0.99f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val opts = buildSpotShadowOptions(
                mapSize = SPOT_SHADOW_MAP_SIZE_DEFAULT,
                falloffMeters = falloff,
                contactShadows = false,
            )
            assertEquals("Expected shadowFar clamped to 1f for falloff=$falloff", 1f, opts.shadowFar, 1e-6f)
        }
    }

    @Test
    fun `buildSpotShadowOptions contactShadows respects tier and power gating`() {
        val standardEnabled = resolveSpotShadowContactShadows(
            shadowDetail = 2,
            gpuOverloaded = false,
            batterySaverEnabled = false,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(
            buildSpotShadowOptions(
                mapSize = SPOT_SHADOW_MAP_SIZE_DEFAULT,
                falloffMeters = 12f,
                contactShadows = standardEnabled,
            ).screenSpaceContactShadows,
        )

        val constrainedDisabled = resolveSpotShadowContactShadows(
            shadowDetail = 3,
            gpuOverloaded = false,
            batterySaverEnabled = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse(
            buildSpotShadowOptions(
                mapSize = SPOT_SHADOW_MAP_SIZE_MIN,
                falloffMeters = 12f,
                contactShadows = constrainedDisabled,
            ).screenSpaceContactShadows,
        )

        val overloadedDisabled = resolveSpotShadowContactShadows(
            shadowDetail = 3,
            gpuOverloaded = true,
            batterySaverEnabled = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertFalse(
            buildSpotShadowOptions(
                mapSize = SPOT_SHADOW_MAP_SIZE_MIN,
                falloffMeters = 12f,
                contactShadows = overloadedDisabled,
            ).screenSpaceContactShadows,
        )

        val batterySaverDisabled = resolveSpotShadowContactShadows(
            shadowDetail = 3,
            gpuOverloaded = false,
            batterySaverEnabled = true,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertFalse(
            buildSpotShadowOptions(
                mapSize = SPOT_SHADOW_MAP_SIZE_MIN,
                falloffMeters = 12f,
                contactShadows = batterySaverDisabled,
            ).screenSpaceContactShadows,
        )
    }

    @Test
    fun `buildPointShadowOptions configures compact cube mapSize, shadowFar, biases, and contactShadows`() {
        val highEnd = buildPointShadowOptions(
            mapSize = POINT_SHADOW_MAP_SIZE_MAX,
            falloffMeters = 14.5f,
            contactShadows = true,
        )
        assertEquals(POINT_SHADOW_MAP_SIZE_MAX, highEnd.mapSize)
        assertEquals(0.001f, highEnd.constantBias, 1e-6f)
        assertEquals(1.0f, highEnd.normalBias, 1e-6f)
        assertEquals(POINT_SHADOW_BULB_RADIUS_METERS, highEnd.shadowBulbRadius, 1e-6f)
        assertEquals(14.5f, highEnd.shadowFar, 1e-6f)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, highEnd.shadowFarHint, 1e-6f)
        assertTrue(highEnd.shadowFarHint > 0f)
        assertTrue(highEnd.screenSpaceContactShadows)

        val standard = buildPointShadowOptions(
            mapSize = POINT_SHADOW_MAP_SIZE_MIN,
            falloffMeters = 8.0f,
            contactShadows = false,
        )
        assertEquals(POINT_SHADOW_MAP_SIZE_MIN, standard.mapSize)
        assertEquals(8.0f, standard.shadowFar, 1e-6f)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, standard.shadowFarHint, 1e-6f)
        assertFalse(standard.screenSpaceContactShadows)

        // Never allows 1024px or non-power-of-two point shadow map sizes.
        assertEquals(
            POINT_SHADOW_MAP_SIZE_MAX,
            buildPointShadowOptions(mapSize = 1024, falloffMeters = 10f, contactShadows = false).mapSize,
        )
        assertEquals(
            POINT_SHADOW_MAP_SIZE_MIN,
            buildPointShadowOptions(mapSize = 300, falloffMeters = 10f, contactShadows = false).mapSize,
        )
        assertEquals(
            POINT_SHADOW_MAP_SIZE_MIN,
            buildPointShadowOptions(mapSize = 0, falloffMeters = 10f, contactShadows = false).mapSize,
        )
    }

    @Test
    fun `buildPointShadowOptions clamps small and non-finite falloffMeters and respects thermal gating`() {
        for (falloff in listOf(-5f, 0f, 0.25f, 0.99f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val opts = buildPointShadowOptions(
                mapSize = POINT_SHADOW_MAP_SIZE_MIN,
                falloffMeters = falloff,
                contactShadows = false,
            )
            assertEquals("Expected point shadowFar clamped to 1f for falloff=$falloff", 1f, opts.shadowFar, 1e-6f)
        }

        val thermalDisabled = resolvePointShadowContactShadows(
            shadowDetail = 3,
            thermalThrottling = true,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertFalse(
            buildPointShadowOptions(
                mapSize = POINT_SHADOW_MAP_SIZE_MIN,
                falloffMeters = 12f,
                contactShadows = thermalDisabled,
            ).screenSpaceContactShadows,
        )
    }

    @Test
    fun `buildSunShadowOptions sets positive shadowFarHint and quantizes mapSize to POT tiers`() {
        val splits = floatArrayOf(0.06f, 0.22f, 0.54f)
        val highRes = buildSunShadowOptions(
            requestedMapSize = blurHappySize(1920, 1.0f),
            maxMapSize = 2048,
            cascades = 4,
            splitFractions = splits,
            shadowFar = 96f,
            contactShadows = true,
        )
        assertEquals(SUN_SHADOW_MAP_SIZE_MAX, highRes.mapSize)
        assertEquals(4, highRes.shadowCascades)
        assertTrue(highRes.stable)
        assertEquals(96f, highRes.shadowFar, 1e-6f)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, highRes.shadowFarHint, 1e-6f)
        assertTrue(highRes.shadowFarHint > 0f)
        assertEquals(0.001f, highRes.constantBias, 1e-6f)
        assertEquals(1.0f, highRes.normalBias, 1e-6f)
        assertEquals(FilamentRenderPolicy.resolveSunShadowBulbRadius(), highRes.shadowBulbRadius, 1e-6f)
        assertTrue(highRes.screenSpaceContactShadows)

        val mediumRes = buildSunShadowOptions(
            requestedMapSize = blurHappySize(1280, 1.0f),
            maxMapSize = 2048,
            cascades = 3,
            splitFractions = splits,
            shadowFar = 96f,
            contactShadows = false,
        )
        assertEquals(SUN_SHADOW_MAP_SIZE_MEDIUM, mediumRes.mapSize)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, mediumRes.shadowFarHint, 1e-6f)
        assertFalse(mediumRes.screenSpaceContactShadows)

        val smallRes = buildSunShadowOptions(
            requestedMapSize = blurHappySize(1280, 0.5f),
            maxMapSize = 1024,
            cascades = 2,
            splitFractions = splits,
            shadowFar = 64f,
            contactShadows = false,
        )
        assertEquals(SUN_SHADOW_MAP_SIZE_MIN, smallRes.mapSize)
        assertEquals(SHADOW_FAR_HINT_DEFAULT, smallRes.shadowFarHint, 1e-6f)

        val constrainedCapped = buildSunShadowOptions(
            requestedMapSize = blurHappySize(1920, 1.0f),
            maxMapSize = 1024,
            cascades = 2,
            splitFractions = splits,
            shadowFar = 96f,
            contactShadows = false,
        )
        assertEquals(SUN_SHADOW_MAP_SIZE_MEDIUM, constrainedCapped.mapSize)
    }

    @Test
    fun `shouldApplySunShadowOptions skips re-apply on minor viewport resize within same POT bucket`() {
        val splits = floatArrayOf(0.06f, 0.22f, 0.54f)
        val initialQuantized = quantizeSunShadowMapSize(blurHappySize(1920, 1.0f), 2048)
        assertEquals(SUN_SHADOW_MAP_SIZE_MAX, initialQuantized)
        val applied = SunShadowOptions(mapSize = initialQuantized, splitFractions = splits)

        // Small viewport resize (1920 -> 1840) stays in the 2048 bucket and does not re-apply.
        val resizedSameBucket = quantizeSunShadowMapSize(blurHappySize(1840, 1.0f), 2048)
        assertEquals(SUN_SHADOW_MAP_SIZE_MAX, resizedSameBucket)
        assertFalse(
            shouldApplySunShadowOptions(
                enabled = true,
                applied = applied,
                quantizedMapSize = resizedSameBucket,
                appliedCascades = 4,
                cascades = 4,
                appliedContactShadows = true,
                contactShadows = true,
                appliedShadowFar = 96f,
                shadowFar = 96f,
                splitFractions = splits,
            ),
        )

        // Crossing into the 1024 bucket (1920 -> 1280) triggers re-application.
        val resizedNextBucket = quantizeSunShadowMapSize(blurHappySize(1280, 1.0f), 2048)
        assertEquals(SUN_SHADOW_MAP_SIZE_MEDIUM, resizedNextBucket)
        assertTrue(
            shouldApplySunShadowOptions(
                enabled = true,
                applied = applied,
                quantizedMapSize = resizedNextBucket,
                appliedCascades = 4,
                cascades = 4,
                appliedContactShadows = true,
                contactShadows = true,
                appliedShadowFar = 96f,
                shadowFar = 96f,
                splitFractions = splits,
            ),
        )

        // Disabled shadows never trigger re-application.
        assertFalse(
            shouldApplySunShadowOptions(
                enabled = false,
                applied = null,
                quantizedMapSize = resizedNextBucket,
                appliedCascades = 0,
                cascades = 4,
                appliedContactShadows = null,
                contactShadows = true,
                appliedShadowFar = Float.NaN,
                shadowFar = 96f,
                splitFractions = splits,
            ),
        )
    }
}
