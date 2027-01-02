package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.sim.PrimforgeProjectCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class FloorplanCompilerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun emptyFloorplanCompilesToEmptyProjectAndPreflightBlocksEmptyPlan() {
        val result = FloorplanCompiler.compile(FloorplanDocument(name = "Empty"))
        assertEquals(0, result.totalPrimCount)
        assertEquals(0, result.linksetCount)
        assertFalse(result.requiresMultipleLinksets)

        val preflight = result.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 200, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertFalse(preflight.canRez)
        assertTrue(preflight.blockers.any { it is StudioPlanPreflightBlocker.EmptyPlan })
    }

    @Test
    fun lCornerOverlapTrimProducesFlushNonOverlappingBoxes() {
        val thickness = 0.4f
        val doc = FloorplanDocument(
            name = "L-Corner",
            defaultWallHeightMeters = 3.0f,
            defaultWallThicknessMeters = thickness,
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            walls = listOf(
                FloorplanWallSegment(
                    id = "w1",
                    start = FloorplanPoint(0f, 0f),
                    end = FloorplanPoint(6f, 0f),
                ),
                FloorplanWallSegment(
                    id = "w2",
                    start = FloorplanPoint(6f, 0f),
                    end = FloorplanPoint(6f, 4f),
                ),
            ),
        )

        val result = FloorplanCompiler.compile(doc)
        assertEquals(2, result.totalPrimCount)
        assertEquals(2, result.wallPrimCount)
        assertEquals(0, result.slabPrimCount)

        val worldTransforms = resolveLocalScenePrimWorldTransforms(result.prims)
        val wall1 = result.prims[0]
        val wall2 = result.prims[1]
        val t1 = worldTransforms.getValue(wall1.localId)
        val t2 = worldTransforms.getValue(wall2.localId)

        // Primary wall (index 0) extends at the corner by +thickness/2 => length = 6.0 + 0.2 = 6.2m.
        assertEquals(6.2f, wall1.sx, 0.001f)
        // Secondary wall (index 1) trims at the corner by -thickness/2 => length = 4.0 - 0.2 = 3.8m.
        assertEquals(3.8f, wall2.sx, 0.001f)

        // Verify their axis-aligned 2D footprints do not overlap (zero z-fighting).
        val w1MinY = t1.position.y - wall1.sy * 0.5f
        val w1MaxY = t1.position.y + wall1.sy * 0.5f
        val w2MinY = t2.position.y - wall2.sx * 0.5f
        assertEquals(w1MaxY, w2MinY, 0.002f)
        assertTrue(w2MinY >= w1MinY)
    }

    @Test
    fun doorwaySplitsWallIntoJambsAndLintelWithNoSillAndZeroOverlap() {
        val doc = FloorplanDocument(
            name = "Door Wall",
            defaultWallHeightMeters = 3.2f,
            defaultWallThicknessMeters = 0.25f,
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            walls = listOf(
                FloorplanWallSegment(
                    id = "w1",
                    start = FloorplanPoint(0f, 0f),
                    end = FloorplanPoint(8f, 0f),
                    openings = listOf(
                        FloorplanOpening(
                            id = "door1",
                            kind = FloorplanOpeningKind.DOORWAY,
                            offsetMeters = 4f,
                            widthMeters = 1.2f,
                            sillHeightMeters = 0f,
                            heightMeters = 2.2f,
                        ),
                    ),
                ),
            ),
        )

        val result = FloorplanCompiler.compile(doc)
        // Expect left jamb + lintel + right jamb = 3 prims.
        assertEquals(3, result.totalPrimCount)
        assertEquals(2, result.wallPrimCount)
        assertEquals(1, result.openingTrimPrimCount)

        val transforms = resolveLocalScenePrimWorldTransforms(result.prims)
        val leftJamb = result.prims[0]
        val lintel = result.prims[1]
        val rightJamb = result.prims[2]

        assertEquals(3.4f, leftJamb.sx, 0.001f)
        assertEquals(3.2f, leftJamb.sz, 0.001f)
        assertEquals(1.2f, lintel.sx, 0.001f)
        assertEquals(1.0f, lintel.sz, 0.001f) // 3.2 - 2.2 = 1.0m
        assertEquals(3.4f, rightJamb.sx, 0.001f)
        assertEquals(3.2f, rightJamb.sz, 0.001f)

        // Lintel sits from z=2.2 to z=3.2 (center 2.7).
        assertEquals(2.7f, transforms.getValue(lintel.localId).position.z, 0.001f)
        assertNoAxisAlignedBoxOverlap(result.prims)
    }

    @Test
    fun windowSplitsWallIntoJambsLintelAndSillWithZeroOverlap() {
        val doc = FloorplanDocument(
            name = "Window Wall",
            defaultWallHeightMeters = 3.0f,
            defaultWallThicknessMeters = 0.25f,
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            walls = listOf(
                FloorplanWallSegment(
                    id = "w1",
                    start = FloorplanPoint(0f, 0f),
                    end = FloorplanPoint(6f, 0f),
                    openings = listOf(
                        FloorplanOpening(
                            id = "win1",
                            kind = FloorplanOpeningKind.WINDOW,
                            offsetMeters = 3f,
                            widthMeters = 1.4f,
                            sillHeightMeters = 0.9f,
                            heightMeters = 1.2f,
                        ),
                    ),
                ),
            ),
        )

        val result = FloorplanCompiler.compile(doc)
        // Left jamb + lintel + sill + right jamb = 4 prims.
        assertEquals(4, result.totalPrimCount)
        assertEquals(2, result.wallPrimCount)
        assertEquals(2, result.openingTrimPrimCount)

        val transforms = resolveLocalScenePrimWorldTransforms(result.prims)
        val lintel = result.prims.first { it.name.contains("Lintel") }
        val sill = result.prims.first { it.name.contains("Sill") }

        assertEquals(1.4f, lintel.sx, 0.001f)
        assertEquals(0.9f, lintel.sz, 0.001f) // 3.0 - (0.9 + 1.2) = 0.9m
        assertEquals(2.55f, transforms.getValue(lintel.localId).position.z, 0.001f)

        assertEquals(1.4f, sill.sx, 0.001f)
        assertEquals(0.9f, sill.sz, 0.001f)
        assertEquals(0.45f, transforms.getValue(sill.localId).position.z, 0.001f)

        assertNoAxisAlignedBoxOverlap(result.prims)
    }

    @Test
    fun closedMultiRoomFloorplanRoundTripsThroughPrimforgeProjectCodecAndPassesPreflight() {
        val walls = FloorplanGeometryUtils.createRectangularRoomWalls(20f, 16f, idPrefix = "ext").toMutableList()
        // Add a doorway on the south wall and a window on the north wall.
        walls[0] = walls[0].copy(
            openings = listOf(
                FloorplanOpening(id = "front_door", kind = FloorplanOpeningKind.DOORWAY, offsetMeters = 10f),
            ),
        )
        walls[2] = walls[2].copy(
            openings = listOf(
                FloorplanOpening(id = "north_win", kind = FloorplanOpeningKind.WINDOW, offsetMeters = 10f),
            ),
        )
        // Add an interior partition wall with a doorway forming a T-junction.
        walls += FloorplanWallSegment(
            id = "int_1",
            start = FloorplanPoint(0f, -8f),
            end = FloorplanPoint(0f, 8f),
            openings = listOf(
                FloorplanOpening(id = "int_door", kind = FloorplanOpeningKind.DOORWAY, offsetMeters = 8f),
            ),
        )

        val doc = FloorplanDocument(
            name = "Club Venue",
            walls = walls,
            slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = true, slabThicknessMeters = 0.2f),
        )
        val result = FloorplanCompiler.compile(doc)

        assertEquals(1, result.linksetCount)
        assertEquals(2, result.slabPrimCount)
        assertFalse(result.requiresMultipleLinksets)
        assertTrue(result.advisoryLandImpact.landImpact > 0)

        // Round-trip through PrimforgeProjectCodec (.pfs ZIP format).
        val bytesOut = ByteArrayOutputStream()
        val exportSummary = PrimforgeProjectCodec.write(result.project, bytesOut)
        assertEquals(result.totalPrimCount, exportSummary.primCount)

        val importResult = PrimforgeProjectCodec.read(ByteArrayInputStream(bytesOut.toByteArray()))
        assertEquals("Club Venue", importResult.project.manifest.projectName)
        assertEquals(result.totalPrimCount, importResult.project.prims.size)

        // Verify green preflight on a parcel with enough capacity.
        val preflight = result.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 500, totalPrims = 50),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertTrue("Expected green preflight but got blockers: ${preflight.blockers}", preflight.canRez)
        assertEquals(result.totalPrimCount, preflight.requiredPrims)
    }

    @Test
    fun preflightFlagsLinksetDistanceAndPrimLimitsAndAutoPartitionResolvesThem() {
        // 1. Span > 54m triggers LinksetDistanceExceeded in SINGLE_LINKSET mode.
        val wideDoc = FloorplanDocument(
            name = "Wide Hall",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(60f, 10f),
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            linkMode = FloorplanLinkMode.SINGLE_LINKSET,
        )
        val wideResult = FloorplanCompiler.compile(wideDoc)
        assertTrue(wideResult.exceedsSingleLinksetSpan)
        assertTrue(wideResult.requiresMultipleLinksets)

        val widePreflight = wideResult.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 500, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertFalse(widePreflight.canRez)
        assertTrue(widePreflight.blockers.any { it is StudioPlanPreflightBlocker.LinksetDistanceExceeded })

        // Switching to AUTO_PARTITION_LINKSETS splits into compliant linksets that pass preflight.
        val partitionedResult = FloorplanCompiler.compile(
            wideDoc.copy(linkMode = FloorplanLinkMode.AUTO_PARTITION_LINKSETS),
        )
        assertTrue(partitionedResult.linksetCount >= 2)
        val partitionedPreflight = partitionedResult.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 500, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertTrue(
            "Expected partitioned preflight to pass, got: ${partitionedPreflight.blockers}",
            partitionedPreflight.canRez,
        )

        // 2. > 255 prims triggers LinksetLimitExceeded in SINGLE_LINKSET mode.
        val manyWalls = List(260) { i ->
            val y = (i % 26) * 0.6f
            val x = (i / 26) * 1.2f
            FloorplanWallSegment(
                id = "m_$i",
                start = FloorplanPoint(x, y),
                end = FloorplanPoint(x + 0.8f, y),
            )
        }
        val hugeDoc = FloorplanDocument(
            name = "Huge Maze",
            walls = manyWalls,
            slabs = FloorplanSlabOptions(includeFloor = false, includeCeiling = false),
            linkMode = FloorplanLinkMode.SINGLE_LINKSET,
        )
        val hugeResult = FloorplanCompiler.compile(hugeDoc)
        assertTrue(hugeResult.exceedsSingleLinksetPrims)
        val hugePreflight = hugeResult.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertTrue(hugePreflight.blockers.any { it is StudioPlanPreflightBlocker.LinksetLimitExceeded })
    }

    @Test
    fun preflightRespectsRlvaRezRestrictionsAndParcelCapacity() {
        val doc = FloorplanDocument(
            name = "Gallery",
            walls = FloorplanGeometryUtils.createRectangularRoomWalls(8f, 6f),
            slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
        )
        val result = FloorplanCompiler.compile(doc)

        val rlvaBlocked = result.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 100, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertFalse(rlvaBlocked.canRez)
        assertTrue(rlvaBlocked.blockers.any { it is StudioPlanPreflightBlocker.RlvaRezRestricted })

        val capacityBlocked = result.evaluatePreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = testParcel(maxPrims = 10, totalPrims = 8),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
        )
        assertFalse(capacityBlocked.canRez)
        assertTrue(capacityBlocked.blockers.any { it is StudioPlanPreflightBlocker.InsufficientPrimCapacity })
    }

    @Test
    fun editorHistoryAndGridSnapperWorkDeterministically() {
        val grid = BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.5f, snapToSubUnits = false)
        val snapped = FloorplanGeometryUtils.snapPoint(FloorplanPoint(1.24f, -2.76f), grid)
        assertEquals(1.0f, snapped.x, 0.001f)
        assertEquals(-3.0f, snapped.y, 0.001f)

        val subGrid = grid.copy(snapToSubUnits = true)
        val snappedSub = FloorplanGeometryUtils.snapPoint(FloorplanPoint(1.24f, -2.76f), subGrid)
        assertEquals(1.25f, snappedSub.x, 0.001f)
        assertEquals(-2.75f, snappedSub.y, 0.001f)

        val history = FloorplanEditorHistory(FloorplanDocument(name = "Init"))
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        val step1 = history.current.copy(walls = FloorplanGeometryUtils.createRectangularRoomWalls(6f, 4f))
        assertTrue(history.commit(step1))
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        val undone = history.undo()
        assertNotNull(undone)
        assertEquals(0, undone!!.walls.size)
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)

        val redone = history.redo()
        assertNotNull(redone)
        assertEquals(4, redone!!.walls.size)
        assertNull(history.redo())
    }

    @Test
    fun floorplanEditorHistorySnapshotAndRestorePreserveStacksAndRespectBounds() {
        val initDoc = FloorplanDocument(name = "Init")
        val step1 = initDoc.copy(name = "Step 1", defaultWallHeightMeters = 3.4f)
        val step2 = step1.copy(name = "Step 2", defaultWallHeightMeters = 3.6f)
        val step3 = step2.copy(name = "Step 3", defaultWallHeightMeters = 3.8f)

        val history = FloorplanEditorHistory(initDoc)
        assertTrue(history.commit(step1))
        assertTrue(history.commit(step2))
        assertTrue(history.commit(step3))
        assertEquals(step2, history.undo())

        val snapshot = history.snapshot()
        assertEquals(step2, snapshot.current)
        assertEquals(listOf(initDoc, step1), snapshot.undoStack)
        assertEquals(listOf(step3), snapshot.redoStack)

        // Mutating original history afterwards must not affect the exported snapshot.
        assertEquals(step1, history.undo())
        assertEquals(step2, snapshot.current)
        assertEquals(listOf(initDoc, step1), snapshot.undoStack)

        // Rebuilding via fromSnapshot restores exact undo/redo behavior.
        val restored = FloorplanEditorHistory.fromSnapshot(snapshot)
        assertEquals(step2, restored.current)
        assertTrue(restored.canUndo)
        assertTrue(restored.canRedo)
        assertEquals(step3, restored.redo())
        assertNull(restored.redo())
        assertEquals(step2, restored.undo())
        assertEquals(step1, restored.undo())
        assertEquals(initDoc, restored.undo())
        assertNull(restored.undo())

        // Snapshot capping keeps only the most recent entries per stack.
        val cappedSnapshot = FloorplanEditorHistory.fromSnapshot(snapshot).snapshot(maxEntriesPerStack = 1)
        assertEquals(listOf(step1), cappedSnapshot.undoStack)
        assertEquals(listOf(step3), cappedSnapshot.redoStack)

        // Restore respects target history maxEntries.
        val boundedHistory = FloorplanEditorHistory(maxEntries = 1)
        boundedHistory.restore(snapshot)
        assertEquals(step2, boundedHistory.current)
        assertEquals(step1, boundedHistory.undo())
        assertNull(boundedHistory.undo())
    }

    private fun assertNoAxisAlignedBoxOverlap(prims: List<app.linkpoint.core.sim.LocalScenePrim>) {
        val transforms = resolveLocalScenePrimWorldTransforms(prims)
        val eps = 0.002f
        for (i in prims.indices) {
            for (j in i + 1 until prims.size) {
                val a = prims[i]
                val b = prims[j]
                val ta = transforms.getValue(a.localId).position
                val tb = transforms.getValue(b.localId).position
                val overlapX = min(ta.x + a.sx * 0.5f, tb.x + b.sx * 0.5f) - max(ta.x - a.sx * 0.5f, tb.x - b.sx * 0.5f)
                val overlapY = min(ta.y + a.sy * 0.5f, tb.y + b.sy * 0.5f) - max(ta.y - a.sy * 0.5f, tb.y - b.sy * 0.5f)
                val overlapZ = min(ta.z + a.sz * 0.5f, tb.z + b.sz * 0.5f) - max(ta.z - a.sz * 0.5f, tb.z - b.sz * 0.5f)
                val hasVolumeOverlap = overlapX > eps && overlapY > eps && overlapZ > eps
                assertFalse(
                    "Prims '${a.name}' and '${b.name}' overlap by ($overlapX, $overlapY, $overlapZ)",
                    hasVolumeOverlap,
                )
                assertTrue(abs(overlapX) >= 0f)
            }
        }
    }

    private fun testParcel(maxPrims: Int, totalPrims: Int): ParcelInfo = ParcelInfo(
        localId = 1,
        name = "Test Parcel",
        description = "",
        areaSqm = 1024,
        ownerId = SELF_ID,
        maxPrims = maxPrims,
        totalPrims = totalPrims,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.CREATE_OBJECTS,
    )

    companion object {
        private val SELF_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000042")
    }
}
