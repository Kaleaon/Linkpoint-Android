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
}
