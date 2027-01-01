package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.FloorplanCompiler
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanGeometryUtils
import app.linkpoint.core.scene.FloorplanOpening
import app.linkpoint.core.scene.FloorplanOpeningKind
import app.linkpoint.core.scene.FloorplanSlabOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OfflineFloorplanInsertTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun insertCompiledFloorplanRemapsIdsPreservesLinksetAndSupportsSingleStepUndoRedo() {
        val state = OfflineBuildStudioState()
        val existingPrim = state.createPrimFromPreset(PrimPreset.BOX)
        assertEquals(1, state.primsSnapshot().size)

        val walls = FloorplanGeometryUtils.createRectangularRoomWalls(10f, 8f).toMutableList()
        walls[0] = walls[0].copy(
            openings = listOf(
                FloorplanOpening(id = "door_1", kind = FloorplanOpeningKind.DOORWAY, offsetMeters = 5f),
            ),
        )
        val compiled = FloorplanCompiler.compile(
            FloorplanDocument(
                name = "Studio Shell",
                walls = walls,
                slabs = FloorplanSlabOptions(includeFloor = true, includeCeiling = false),
            ),
        )

        val result = state.insertPrimforgeProject(compiled.project, label = "Insert Studio Shell")
        assertTrue(result.isSuccess)
        assertEquals(compiled.totalPrimCount, result.insertedLocalIds.size)
        assertEquals(1, result.rootLocalIds.size)
        assertFalse(existingPrim.localId in result.insertedLocalIds)
        assertEquals(1 + compiled.totalPrimCount, state.primsSnapshot().size)

        // All non-root inserted prims should point to the newly allocated root local ID.
        val rootId = result.rootLocalIds.single()
        for (localId in result.insertedLocalIds) {
            val obj = state.scene.get(localId)!!
            if (localId == rootId) {
                assertEquals(0L, obj.parentId)
            } else {
                assertEquals(rootId, obj.parentId)
            }
        }

        // Single Undo removes the entire floorplan while keeping the pre-existing prim.
        assertTrue(state.canUndo)
        val _ = state.undo()
        assertEquals(1, state.primsSnapshot().size)
        assertEquals(existingPrim.localId, state.primsSnapshot().single().localId)

        // Single Redo restores the entire floorplan.
        assertTrue(state.canRedo)
        val _ = state.redo()
        assertEquals(1 + compiled.totalPrimCount, state.primsSnapshot().size)
    }
}
