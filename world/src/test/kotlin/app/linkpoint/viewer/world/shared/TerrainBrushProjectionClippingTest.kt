package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainBrushProjectionClippingTest {
    private val center = Vec3(32f, 32f, 20f)

    private fun project(cameraHeight: Float, radius: Float): ProjectedTerrainBrushRing {
        val state = ViewportGizmoProjector.projectTerrainBrushRing(
            centerWorld = center,
            radiusMeters = radius,
            actionLabel = "Raise",
            isActiveStroke = true,
            isSampleMode = false,
            isBlocked = false,
            pressure = 0.5f,
            lockedHeightMeters = null,
            pose = CameraPose(
                eye = Vec3(center.x, center.y, cameraHeight),
                center = center,
                up = Vec3(0f, 1f, 0f),
            ),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            heightSampler = { _, _ -> center.z },
        )
        assertNotNull(state.terrainBrush)
        return state.terrainBrush!!
    }

    @Test
    fun uncutRingPreservesClosedFillAndEverySample() {
        val ring = project(cameraHeight = 35f, radius = 4f)
        assertTrue(ring.outerRingClosed)
        assertTrue(ring.innerRingClosed)
        assertEquals(ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1, ring.outerRingPoints.size)
        assertEquals(ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1, ring.innerRingPoints.size)
        assertTrue(ring.outerRingSegmentStarts.isEmpty())
        assertTrue(ring.innerRingSegmentStarts.isEmpty())
    }

    @Test
    fun clippedOuterRingKeepsSeparateArcsWithoutAClosingChord() {
        // A tall portrait viewport viewed from 5m above the center clips the outer circle
        // at both X edges, but the inner falloff circle is completely visible.
        val ring = project(cameraHeight = 25f, radius = 2.5f)
        assertTrue(ring.outerRingPoints.size in 4 until ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1)
        assertFalse("Clipped outer ring must not be closed or filled", ring.outerRingClosed)
        assertEquals("Visible top/bottom arcs must remain two contours", 1, ring.outerRingSegmentStarts.size)
        val gap = ring.outerRingSegmentStarts.single()
        assertTrue(gap in 2 until ring.outerRingPoints.lastIndex)
        val previous = ring.outerRingPoints[gap - 1]
        val next = ring.outerRingPoints[gap]
        assertTrue("The clipped gap separates opposite screen halves", (previous.second - 960f) * (next.second - 960f) < 0f)
        assertTrue(ring.innerRingClosed)
        assertTrue(ring.innerRingSegmentStarts.isEmpty())
        assertEquals(ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1, ring.innerRingPoints.size)
    }
}
