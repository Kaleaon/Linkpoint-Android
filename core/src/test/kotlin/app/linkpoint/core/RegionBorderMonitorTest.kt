package app.linkpoint.core

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RegionBorderMonitorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun regionHandle(gridX: Long, gridY: Long): Long = ((gridX * 256L) shl 32) or ((gridY * 256L) and 0xFFFFFFFFL)

    private fun testRegion(
        gridX: Long = 1000L,
        gridY: Long = 1000L,
        sizeX: Float = 256f,
        sizeY: Float = 256f,
    ): RegionInfo = RegionInfo(
        name = "TestSim",
        access = 21,
        handle = regionHandle(gridX, gridY),
        regionSizeX = sizeX,
        regionSizeY = sizeY,
    )

    @Test
    fun interiorPositionRemainsSafe() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val region = testRegion()

        val state = monitor.update(
            position = Vec3(128f, 128f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH, NeighborSlot.EAST),
        )

        assertEquals(RegionBorderRiskLevel.SAFE, state.riskLevel)
        assertFalse(state.isWarningActive)
        assertNull(state.approachingDirection)
        assertFalse(state.isDoubleEdgeCorner)
        assertFalse(state.isVoidBoundary)
        assertEquals(128f, state.nearestEdgeDistanceMeters, 0.01f)
    }

    @Test
    fun approachingSingleEdgeWithNeighborTriggersWarningBeforeCrossing() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val region = testRegion()

        val _ = monitor.update(
            position = Vec3(128f, 226f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH),
        )
        nowMs += 1_000L
        val state = monitor.update(
            position = Vec3(128f, 240f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH),
        )

        assertEquals(RegionBorderRiskLevel.WARNING, state.riskLevel)
        assertTrue(state.isWarningActive)
        assertEquals(RegionBorderDirection.NORTH, state.approachingDirection)
        assertEquals(16f, state.nearestEdgeDistanceMeters, 0.01f)
        assertFalse(state.isDoubleEdgeCorner)
        assertFalse(state.isVoidBoundary)
        assertTrue("Expected positive horizontal speed", state.horizontalSpeedMps > 8f)
        assertTrue("Expected auto-slow to trigger above 8 m/s", state.shouldTriggerAutoSlow(8f))
        assertNotNull(state.estimatedSecondsToBorder)
    }

    @Test
    fun approachingVoidEdgeEscalatesToCriticalAndFlagsVoidBoundary() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val region = testRegion()

        val _ = monitor.update(
            position = Vec3(230f, 128f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH),
        )
        nowMs += 1_000L
        val state = monitor.update(
            position = Vec3(242f, 128f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH),
        )

        assertEquals(RegionBorderRiskLevel.CRITICAL, state.riskLevel)
        assertEquals(RegionBorderDirection.EAST, state.approachingDirection)
        assertTrue(state.isVoidBoundary)
        assertFalse(state.isDoubleEdgeCorner)
        assertTrue(state.shouldTriggerAutoSlow(15f))
    }

    @Test
    fun approachingDoubleEdgeCornerFlagsCornerAndDiagonalDirection() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val region = testRegion()

        val _ = monitor.update(
            position = Vec3(236f, 236f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH, NeighborSlot.EAST, NeighborSlot.NORTH_EAST),
        )
        nowMs += 500L
        val state = monitor.update(
            position = Vec3(242f, 243f, 25f),
            region = region,
            knownNeighborSlots = setOf(NeighborSlot.NORTH, NeighborSlot.EAST, NeighborSlot.NORTH_EAST),
        )

        assertEquals(RegionBorderRiskLevel.CRITICAL, state.riskLevel)
        assertTrue(state.isDoubleEdgeCorner)
        assertEquals(RegionBorderDirection.NORTH_EAST, state.approachingDirection)
        assertFalse(state.isVoidBoundary)
        assertEquals(13f, state.nearestEdgeDistanceMeters, 0.01f)
    }

    @Test
    fun varRegionDimensionsAreRespected() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val varRegion = testRegion(sizeX = 512f, sizeY = 512f)

        // Position (250, 250) is near the edge of a 256m region, but safely in the middle of a 512m VarRegion.
        val midState = monitor.update(
            position = Vec3(250f, 250f, 30f),
            region = varRegion,
            knownNeighborSlots = emptySet(),
        )
        assertEquals(RegionBorderRiskLevel.SAFE, midState.riskLevel)

        // Near the actual 512m East boundary triggers warning.
        nowMs += 1_000L
        val edgeState = monitor.update(
            position = Vec3(500f, 250f, 30f),
            region = varRegion,
            knownNeighborSlots = setOf(NeighborSlot.EAST),
        )
        assertEquals(RegionBorderRiskLevel.WARNING, edgeState.riskLevel)
        assertEquals(RegionBorderDirection.EAST, edgeState.approachingDirection)
        assertEquals(12f, edgeState.nearestEdgeDistanceMeters, 0.01f)
    }

    @Test
    fun resolveKnownNeighborSlotsUsesRegionWorldStoreGeometry() {
        val rootRegion = testRegion(gridX = 1000L, gridY = 1000L)
        val store = RegionWorldStore().apply {
            activeRootHandle = rootRegion.handle
            val _ = getOrCreate(handle = regionHandle(1000L, 1001L))
            val _ = getOrCreate(handle = regionHandle(1001L, 1001L))
        }

        val slots = RegionBorderMonitor.resolveKnownNeighborSlots(rootRegion, store)
        assertEquals(setOf(NeighborSlot.NORTH, NeighborSlot.NORTH_EAST), slots)
    }

    @Test
    fun resetClearsTrackedStateAndVelocity() {
        var nowMs = 1_000L
        val monitor = RegionBorderMonitor(monotonicClock = { nowMs })
        val region = testRegion()

        val _ = monitor.update(Vec3(128f, 246f, 25f), region, knownNeighborSlots = emptySet())
        assertTrue(monitor.state.value.isWarningActive)

        val cleared = monitor.reset()
        assertEquals(RegionBorderGuardState.SAFE, cleared)
        assertEquals(RegionBorderGuardState.SAFE, monitor.state.value)
    }
}
