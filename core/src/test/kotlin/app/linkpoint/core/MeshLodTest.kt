package app.linkpoint.core

import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MeshRequestPriority
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.tan

/** Pins the mesh LOD policy (design §6, session 235): viewer getDetailFromTan thresholds. */
class MeshLodTest {
    // Radius 1, lodFactor 1: tan = 1/distance.

    @Test fun closestIsHighestDetail() {
        assertEquals(3, MeshLod.selectDetail(1f, 1f))
        assertEquals(3, MeshLod.selectDetail(4f, 1f)) // tan 0.25 > 0.24
        assertEquals("high_lod", MeshLod.selectLodName(4f, 1f))
    }

    @Test fun thresholdsStepDownWithDistance() {
        assertEquals(2, MeshLod.selectDetail(4.2f, 1f)) // tan 0.238 -> 0.24
        assertEquals(2, MeshLod.selectDetail(15f, 1f)) // tan 0.0667 -> 0.07
        assertEquals(1, MeshLod.selectDetail(16f, 1f)) // tan 0.0625 -> 0.06
        assertEquals(1, MeshLod.selectDetail(16.7f, 1f)) // tan 0.0599 -> 0.06
        assertEquals(0, MeshLod.selectDetail(100f, 1f)) // tan 0.01
        assertEquals("lowest_lod", MeshLod.selectLodName(100f, 1f))
    }

    @Test fun roundingToHundredthsMovesTheBoundary() {
        // tan 0.0345 rounds to 0.03 (detail 0); tan 0.0357 rounds to 0.04 (detail 1).
        assertEquals(0, MeshLod.selectDetail(29f, 1f))
        assertEquals(1, MeshLod.selectDetail(28f, 1f))
        // tan 0.0625 rounds to 0.06 (detail 1), not 0.07 (detail 2).
        assertEquals(1, MeshLod.selectDetail(16f, 1f))
    }

    @Test fun lodFactorScalesTheApparentAngle() {
        // Same object at 8 m: factor 1 -> tan 0.125 (detail 2); factor 2 -> tan 0.25 (detail 3).
        assertEquals(2, MeshLod.selectDetail(8f, 1f, 1f))
        assertEquals(3, MeshLod.selectDetail(8f, 1f, 2f))
        assertEquals(0, MeshLod.selectDetail(8f, 1f, 0.1f)) // tan 0.0125 -> 0.01
    }

    @Test fun radiusScalesTheApparentAngle() {
        // A 10 m object at 40 m subtends tan 0.25 (detail 3); a 1 m object there is detail 0.
        assertEquals(3, MeshLod.selectDetail(40f, 10f))
        assertEquals(0, MeshLod.selectDetail(40f, 1f))
    }

    @Test fun degenerateInputsAreSafe() {
        assertEquals(3, MeshLod.selectDetail(0f, 1f)) // camera inside the object
        assertEquals(3, MeshLod.selectDetail(-5f, 1f))
        assertEquals(3, MeshLod.selectDetail(Float.NaN, 1f))
        assertEquals(0, MeshLod.selectDetail(10f, 0f)) // zero radius subtends nothing
        assertEquals(0, MeshLod.selectDetail(10f, -1f))
        assertEquals(0, MeshLod.selectDetail(1f, 1f, 0f)) // factor clamped to 0.01: tan 0.01
        assertEquals(0, MeshLod.selectDetail(1f, 1f, -3f))
    }

    @Test fun lodNamesMapDetailToHeaderKeys() {
        assertEquals("lowest_lod", MeshLod.lodName(0))
        assertEquals("low_lod", MeshLod.lodName(1))
        assertEquals("medium_lod", MeshLod.lodName(2))
        assertEquals("high_lod", MeshLod.lodName(3))
        assertEquals("lowest_lod", MeshLod.lodName(-1)) // clamped
        assertEquals("high_lod", MeshLod.lodName(99))
    }

    @Test fun defaultsMatchTheViewer() {
        assertEquals(1.0f, MeshLod.DEFAULT_LOD_FACTOR, 0f)
        assertArrayEquals(floatArrayOf(0.03f, 0.06f, 0.24f, 3.0f), MeshLod.DETAIL_THRESHOLDS, 0f)
    }

    @Test fun detailFromNameResolvesHeaderKeys() {
        assertEquals(0, MeshLod.detailFromName("lowest_lod"))
        assertEquals(1, MeshLod.detailFromName("low_lod"))
        assertEquals(2, MeshLod.detailFromName("medium_lod"))
        assertEquals(3, MeshLod.detailFromName("high_lod"))
        assertNull(MeshLod.detailFromName(null))
        assertNull(MeshLod.detailFromName("unknown_lod"))
    }

    @Test fun hysteresisPreventsThresholdOscillation() {
        // Around 0.24 threshold (detail 2 <-> 3, radius 1, lodFactor 1):
        // 10% band is [0.216, 0.264].
        // Stepping down from 3: at dist 4.2m (tan 0.238), raw detail is 2, but hysteresis holds 3.
        assertEquals(2, MeshLod.selectDetail(4.2f, 1f))
        assertEquals(3, MeshLod.selectDetail(4.2f, 1f, currentDetail = 3))
        assertEquals("high_lod", MeshLod.selectLodName(4.2f, 1f, currentLod = "high_lod"))
        // Past 10% below (dist 4.8m -> tan 0.208 < 0.216): steps down to 2.
        assertEquals(2, MeshLod.selectDetail(4.8f, 1f, currentDetail = 3))
        assertEquals("medium_lod", MeshLod.selectLodName(4.8f, 1f, currentLod = "high_lod"))

        // Stepping up from 2: at dist 4.0m (tan 0.25), raw detail is 3, but hysteresis holds 2.
        assertEquals(3, MeshLod.selectDetail(4.0f, 1f))
        assertEquals(2, MeshLod.selectDetail(4.0f, 1f, currentDetail = 2))
        assertEquals("medium_lod", MeshLod.selectLodName(4.0f, 1f, currentLod = "medium_lod"))
        // Past 10% above (dist 3.5m -> tan 0.286 > 0.264): steps up to 3.
        assertEquals(3, MeshLod.selectDetail(3.5f, 1f, currentDetail = 2))
        assertEquals("high_lod", MeshLod.selectLodName(3.5f, 1f, currentLod = "medium_lod"))

        // Around 0.06 threshold (detail 1 <-> 2): 10% band is [0.054, 0.066].
        // Oscillating between dist 15.5m (tan 0.0645) and 17.5m (tan 0.0571) stays stable.
        var lod = MeshLod.selectLodName(15.5f, 1f, currentLod = "low_lod")
        assertEquals("low_lod", lod)
        lod = MeshLod.selectLodName(17.5f, 1f, currentLod = lod)
        assertEquals("low_lod", lod)
        lod = MeshLod.selectLodName(14.5f, 1f, currentLod = lod) // tan 0.069 > 0.066 -> step up
        assertEquals("medium_lod", lod)
        lod = MeshLod.selectLodName(17.5f, 1f, currentLod = lod) // tan 0.0571 >= 0.054 -> holds medium_lod
        assertEquals("medium_lod", lod)
        lod = MeshLod.selectLodName(20.0f, 1f, currentLod = lod) // tan 0.050 < 0.054 -> steps down
        assertEquals("low_lod", lod)
    }

    @Test fun primAndSculptDetailTierMappingsCoverAllFourLevels() {
        assertArrayEquals(intArrayOf(6, 10, 16, 24), MeshLod.PRIM_DETAIL_STEPS)
        assertArrayEquals(intArrayOf(6, 8, 16, 32), MeshLod.SCULPT_GRID_STEPS)

        assertEquals(6, MeshLod.primDetailForTier(0))
        assertEquals(10, MeshLod.primDetailForTier(1))
        assertEquals(16, MeshLod.primDetailForTier(2))
        assertEquals(24, MeshLod.primDetailForTier(3))
        assertEquals(6, MeshLod.primDetailForTier(-5))
        assertEquals(24, MeshLod.primDetailForTier(99))

        assertEquals(6, MeshLod.primDetailForLodName("lowest_lod"))
        assertEquals(10, MeshLod.primDetailForLodName("low_lod"))
        assertEquals(16, MeshLod.primDetailForLodName("medium_lod"))
        assertEquals(24, MeshLod.primDetailForLodName("high_lod"))
        assertEquals(24, MeshLod.primDetailForLodName(null))

        assertEquals(6, MeshLod.sculptGridForTier(0))
        assertEquals(8, MeshLod.sculptGridForTier(1))
        assertEquals(16, MeshLod.sculptGridForTier(2))
        assertEquals(32, MeshLod.sculptGridForTier(3))
        assertEquals(6, MeshLod.sculptGridForTier(-5))
        assertEquals(32, MeshLod.sculptGridForTier(99))

        assertEquals(6, MeshLod.sculptGridForLodName("lowest_lod"))
        assertEquals(8, MeshLod.sculptGridForLodName("low_lod"))
        assertEquals(16, MeshLod.sculptGridForLodName("medium_lod"))
        assertEquals(32, MeshLod.sculptGridForLodName("high_lod"))
        assertEquals(32, MeshLod.sculptGridForLodName(null))
    }

    @Test fun fovZoomMultiplierFollowsTanRatioAndClampsSafely() {
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(60f), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(CameraRig.DEFAULT_FOV_DEGREES), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(Float.NaN), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(Float.POSITIVE_INFINITY), 0f)

        val expected30 = (tan(30.0 * PI / 180.0) / tan(15.0 * PI / 180.0)).toFloat()
        assertEquals(expected30, MeshLod.fovZoomMultiplier(30f), 1e-5f)

        val expected18 = (tan(30.0 * PI / 180.0) / tan(9.0 * PI / 180.0)).toFloat()
        assertEquals(expected18, MeshLod.fovZoomMultiplier(18f), 1e-5f)

        val expected90 = (tan(30.0 * PI / 180.0) / tan(45.0 * PI / 180.0)).toFloat()
        assertEquals(expected90, MeshLod.fovZoomMultiplier(90f), 1e-5f)

        // Upper clamp at 4.0x for extreme telephoto (15°, 10°, and below MIN_FOV_DEGREES).
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(15f), 0f)
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(10f), 0f)
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(1f), 0f)

        // Lower clamp at 0.5x for wide-angle lenses (120°, 150°, and above MAX_FOV_DEGREES).
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(120f), 0f)
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(150f), 0f)
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(200f), 0f)
    }

    @Test fun defaultSixtyDegreeFovMatchesBaselineExactly() {
        val distances = floatArrayOf(1f, 4f, 4.2f, 8f, 15f, 16f, 20f, 28f, 29f, 40f, 100f)
        val factors = floatArrayOf(0.5f, 1.0f, 1.5f, 2.0f)
        for (d in distances) {
            for (f in factors) {
                assertEquals(
                    MeshLod.selectDetail(d, 1f, f),
                    MeshLod.selectDetail(d, 1f, f, fovDegrees = CameraRig.DEFAULT_FOV_DEGREES),
                )
                assertEquals(
                    MeshLod.selectLodName(d, 1f, f),
                    MeshLod.selectLodName(d, 1f, f, fovDegrees = 60f),
                )
            }
        }
    }

    @Test fun narrowFovPromotesDistantMeshesAndWideFovDemotesThem() {
        // Object of radius 1m at 16m: at 60° tan = 0.0625 -> detail 1 (low_lod).
        assertEquals("low_lod", MeshLod.selectLodName(16f, 1f, fovDegrees = 60f))
        // At 15° telephoto (clamped 4.0x): tan = 0.25 -> detail 3 (high_lod, +2 tiers).
        assertEquals("high_lod", MeshLod.selectLodName(16f, 1f, fovDegrees = 15f))
        // At 30° (~2.15x): tan ~ 0.135 -> detail 2 (medium_lod, +1 tier).
        assertEquals("medium_lod", MeshLod.selectLodName(16f, 1f, fovDegrees = 30f))
        // At 120° wide-angle (clamped 0.5x): tan = 0.03125 -> rounds to 0.03 -> detail 0 (lowest_lod).
        assertEquals("lowest_lod", MeshLod.selectLodName(16f, 1f, fovDegrees = 120f))

        // Telephoto portrait scenario: 1.5m avatar attachment at 20m:
        // 60° -> tan = 0.075 (medium_lod); 18° (~3.65x) -> tan ~ 0.273 -> high_lod.
        assertEquals("medium_lod", MeshLod.selectLodName(20f, 1.5f, fovDegrees = 60f))
        assertEquals("high_lod", MeshLod.selectLodName(20f, 1.5f, fovDegrees = 18f))

        // Returning to 60° from high_lod steps back down cleanly with hysteresis.
        assertEquals("medium_lod", MeshLod.selectLodName(20f, 1.5f, currentLod = "high_lod", fovDegrees = 60f))
    }

    @Test fun ignoreFovZoomForLodsRestoresSixtyDegreeBaseline() {
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(15f, ignoreFovZoom = true), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(120f, ignoreFovZoom = true), 0f)
        assertEquals(60f, MeshLod.effectiveLodFovDegrees(15f, ignoreFovZoom = true), 0f)
        assertEquals(15f, MeshLod.effectiveLodFovDegrees(15f, ignoreFovZoom = false), 0f)
        assertEquals(60f, MeshLod.effectiveLodFovDegrees(Float.NaN, ignoreFovZoom = false), 0f)

        val effectiveOptOutFov = MeshLod.effectiveLodFovDegrees(15f, ignoreFovZoom = true)
        assertEquals(
            MeshLod.selectLodName(16f, 1f),
            MeshLod.selectLodName(16f, 1f, fovDegrees = effectiveOptOutFov),
        )
    }

    @Test fun fovReevaluationGateEnforcesThresholdDebounceAndImmediateToggleBypass() {
        val t0 = 1_000_000_000L
        // Small delta (< 2°) does not trigger re-evaluation even after debounce window.
        assertFalse(
            MeshLod.shouldReevaluateForFovChange(
                lastEvaluatedFovDegrees = 60f,
                currentFovDegrees = 58.5f,
                nowNanos = t0 + 500_000_000L,
                lastReevalNanos = t0,
            ),
        )
        // Large delta (>= 2°) inside debounce window is suppressed during continuous slider scrubbing.
        assertFalse(
            MeshLod.shouldReevaluateForFovChange(
                lastEvaluatedFovDegrees = 60f,
                currentFovDegrees = 45f,
                nowNanos = t0 + 50_000_000L,
                lastReevalNanos = t0,
            ),
        )
        // Large delta (>= 2°) once debounce window elapses triggers re-evaluation.
        assertTrue(
            MeshLod.shouldReevaluateForFovChange(
                lastEvaluatedFovDegrees = 60f,
                currentFovDegrees = 58f,
                nowNanos = t0 + MeshLod.FOV_LOD_REEVAL_DEBOUNCE_NS,
                lastReevalNanos = t0,
            ),
        )
        // Non-finite lastEvaluatedFovDegrees (set on IgnoreFOVZoomForLODs toggle) bypasses debounce immediately.
        assertTrue(
            MeshLod.shouldReevaluateForFovChange(
                lastEvaluatedFovDegrees = Float.NaN,
                currentFovDegrees = 60f,
                nowNanos = t0 + 1_000L,
                lastReevalNanos = t0,
            ),
        )
    }

    @Test fun meshRequestPriorityScalesWithCameraFovZoom() {
        val baseline = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 80f,
            meshRadiusMeters = 2f,
            fovDegrees = 60f,
        )
        val zoomed = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = 80f,
            meshRadiusMeters = 2f,
            fovDegrees = 15f,
        )
        assertEquals(MeshRequestPriority.Tier.WORLD_DISTANT, baseline.tier)
        assertEquals(MeshRequestPriority.Tier.WORLD_FOREGROUND, zoomed.tier)
        assertEquals(baseline.screenRadiusScore * 4f, zoomed.screenRadiusScore, 1e-5f)
        assertTrue(zoomed < baseline)
    }
}
