package app.linkpoint.core

import app.linkpoint.core.scene.MeshLod
import org.junit.Assert.*
import org.junit.Test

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

    @Test fun fovZoomMultiplierScalesProportionallyAndClampsSafely() {
        // Default 60° FOV is exact 1.0x.
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(60f), 0f)
        // Non-finite inputs fall back to 1.0x.
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(Float.NaN), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(Float.POSITIVE_INFINITY), 0f)
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(Float.NEGATIVE_INFINITY), 0f)

        // 30° FOV: tan(30°) / tan(15°) ≈ 2.1547x.
        val expected30 = (kotlin.math.tan(Math.toRadians(30.0)) / kotlin.math.tan(Math.toRadians(15.0))).toFloat()
        assertEquals(expected30, MeshLod.fovZoomMultiplier(30f), 1e-4f)

        // 18° telephoto portrait FOV: tan(30°) / tan(9°) ≈ 3.645x (within 4.0x cap).
        val expected18 = (kotlin.math.tan(Math.toRadians(30.0)) / kotlin.math.tan(Math.toRadians(9.0))).toFloat()
        assertEquals(expected18, MeshLod.fovZoomMultiplier(18f), 1e-4f)

        // Extreme telephoto (15° and 10°) clamps to MAX_FOV_ZOOM_MULTIPLIER (4.0x).
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(15f), 0f)
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(10f), 0f)
        assertEquals(MeshLod.MAX_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(2f), 0f)

        // 90° wide-angle FOV: tan(30°) / tan(45°) ≈ 0.5774x (above 0.5x floor).
        val expected90 = (kotlin.math.tan(Math.toRadians(30.0)) / kotlin.math.tan(Math.toRadians(45.0))).toFloat()
        assertEquals(expected90, MeshLod.fovZoomMultiplier(90f), 1e-4f)

        // Ultra-wide (120° and 150°) clamps to MIN_FOV_ZOOM_MULTIPLIER (0.5x).
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(120f), 0f)
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(150f), 0f)
    }

    @Test fun defaultSixtyDegreeFovMatchesBaselineOutputsExactly() {
        val distances = floatArrayOf(0f, 1f, 4f, 4.2f, 8f, 15f, 16f, 16.7f, 28f, 29f, 40f, 100f)
        for (d in distances) {
            assertEquals(
                "selectDetail mismatch at distance=$d",
                MeshLod.selectDetail(d, 1f, 1f),
                MeshLod.selectDetail(d, 1f, 1f, fovDegrees = 60f),
            )
            assertEquals(
                "selectLodName mismatch at distance=$d",
                MeshLod.selectLodName(d, 1f, 1f),
                MeshLod.selectLodName(d, 1f, 1f, fovDegrees = 60f),
            )
        }
    }

    @Test fun telephotoFovUpgradesDistantMeshesAndWideFovStepsDownWithHysteresis() {
        // 1m radius object at 20m: at 60° FOV, tan = 0.05 -> detail 1 ("low_lod").
        assertEquals("low_lod", MeshLod.selectLodName(20f, 1f, fovDegrees = 60f))
        // Zooming to 18° FOV (~3.645x): tan ≈ 0.182 -> upgrades to detail 2 ("medium_lod").
        assertEquals("medium_lod", MeshLod.selectLodName(20f, 1f, currentLod = "low_lod", fovDegrees = 18f))
        // Zooming to 15° FOV (clamped 4.0x) on a 1.5m radius object at 20m:
        // At 60° FOV: tan = 0.075 -> detail 2 ("medium_lod"); at 15°: tan = 0.30 -> detail 3 ("high_lod").
        assertEquals("medium_lod", MeshLod.selectLodName(20f, 1.5f, fovDegrees = 60f))
        assertEquals("high_lod", MeshLod.selectLodName(20f, 1.5f, currentLod = "medium_lod", fovDegrees = 15f))

        // 1m radius object at 35m: at 60° FOV, tan = 0.0286 -> detail 0 ("lowest_lod").
        // Zooming to 15° FOV (4.0x): tan = 0.114 -> jumps 2 tiers to detail 2 ("medium_lod").
        assertEquals("lowest_lod", MeshLod.selectLodName(35f, 1f, fovDegrees = 60f))
        assertEquals("medium_lod", MeshLod.selectLodName(35f, 1f, currentLod = "lowest_lod", fovDegrees = 15f))

        // Returning to 60° FOV at 35m (tan 0.0286 >= 0.027 hysteresis floor) steps down to low_lod;
        // at 40m (tan 0.025 < 0.027) it steps all the way back down to lowest_lod.
        assertEquals("low_lod", MeshLod.selectLodName(35f, 1f, currentLod = "medium_lod", fovDegrees = 60f))
        assertEquals("lowest_lod", MeshLod.selectLodName(40f, 1f, currentLod = "medium_lod", fovDegrees = 60f))

        // Widening to 120° FOV (clamped 0.5x) on a 1m object at 10m:
        // At 60° FOV: tan = 0.10 -> detail 2 ("medium_lod"); at 120°: tan = 0.05 -> steps down to detail 1 ("low_lod").
        assertEquals("medium_lod", MeshLod.selectLodName(10f, 1f, fovDegrees = 60f))
        assertEquals("low_lod", MeshLod.selectLodName(10f, 1f, currentLod = "medium_lod", fovDegrees = 120f))
    }

    @Test fun maxZoomMultiplierCapsTelephotoWithoutBlockingWideAngleStepDown() {
        // Telephoto 15° respects explicit maxZoomMultiplier ceilings.
        assertEquals(1.0f, MeshLod.fovZoomMultiplier(15f, maxZoomMultiplier = 1.0f), 0f)
        assertEquals(1.5f, MeshLod.fovZoomMultiplier(15f, maxZoomMultiplier = 1.5f), 0f)
        assertEquals(2.0f, MeshLod.fovZoomMultiplier(15f, maxZoomMultiplier = 2.0f), 0f)
        assertEquals(4.0f, MeshLod.fovZoomMultiplier(15f, maxZoomMultiplier = 4.0f), 0f)

        // Wide-angle 90° and 120° continue stepping down toward 0.5x even when maxZoomMultiplier = 1.0f.
        val expected90 = (kotlin.math.tan(Math.toRadians(30.0)) / kotlin.math.tan(Math.toRadians(45.0))).toFloat()
        assertEquals(expected90, MeshLod.fovZoomMultiplier(90f, maxZoomMultiplier = 1.0f), 1e-4f)
        assertEquals(MeshLod.MIN_FOV_ZOOM_MULTIPLIER, MeshLod.fovZoomMultiplier(120f, maxZoomMultiplier = 1.0f), 0f)

        // 1m radius object at 35m: at 60° FOV -> lowest_lod; at 15° with 1.0x cap stays lowest_lod,
        // with 1.5x cap -> low_lod (tan ≈ 0.0429), and with 4.0x cap -> medium_lod (tan ≈ 0.114).
        assertEquals("lowest_lod", MeshLod.selectLodName(35f, 1f, fovDegrees = 15f, maxFovZoomMultiplier = 1.0f))
        assertEquals("low_lod", MeshLod.selectLodName(35f, 1f, fovDegrees = 15f, maxFovZoomMultiplier = 1.5f))
        assertEquals("medium_lod", MeshLod.selectLodName(35f, 1f, fovDegrees = 15f, maxFovZoomMultiplier = 4.0f))

        // Wide-angle 120° with 1.0x cap still steps down from medium_lod to low_lod at 10m.
        assertEquals(
            "low_lod",
            MeshLod.selectLodName(10f, 1f, currentLod = "medium_lod", fovDegrees = 120f, maxFovZoomMultiplier = 1.0f),
        )
    }
}
