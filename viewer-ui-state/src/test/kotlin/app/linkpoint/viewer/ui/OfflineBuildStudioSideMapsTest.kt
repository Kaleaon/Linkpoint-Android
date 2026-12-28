package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsWorkspaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioSideMapsTest {

    @Test
    fun replaceSceneObjectsAndBuildLocalScenePrimsPreserveLinkOrderAndStandaloneNamesWithoutSyntheticInspectInfo() {
        val prims = listOf(
            LocalScenePrim(
                localId = 1001L,
                name = "Gazebo Root",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 4f,
                sy = 4f,
                sz = 0.5f,
                fullId = UUID(0L, 1001L),
                parentId = 0L,
                linkOrder = 1,
                inspectInfo = null,
            ),
            LocalScenePrim(
                localId = 1002L,
                name = "South Pillar",
                x = 0f,
                y = -1.5f,
                z = 1.5f,
                sx = 0.3f,
                sy = 0.3f,
                sz = 3f,
                fullId = UUID(0L, 1002L),
                parentId = 1001L,
                linkOrder = 3,
                inspectInfo = null,
            ),
            LocalScenePrim(
                localId = 1003L,
                name = "North Pillar",
                x = 0f,
                y = 1.5f,
                z = 1.5f,
                sx = 0.3f,
                sy = 0.3f,
                sz = 3f,
                fullId = UUID(0L, 1003L),
                parentId = 1001L,
                linkOrder = 2,
                inspectInfo = null,
            ),
        )
        val restored = LocalScenePrimMapper.restoreSceneSnapshot(prims)
        val state = OfflineBuildStudioState()
        state.replaceSceneObjects(
            prims = restored.objects,
            clearHistory = true,
            notifyMutation = false,
            inspectInfoByLocalId = restored.inspectInfoByLocalId,
            taskInventoryByLocalId = restored.taskInventoryByLocalId,
            faceMaterialOverridesByLocalId = restored.faceMaterialOverridesByLocalId,
            faceLegacyMaterialsByLocalId = restored.faceLegacyMaterialsByLocalId,
            linkOrderByLocalId = restored.linkOrderByLocalId,
            primNameByLocalId = restored.primNameByLocalId,
        )

        // inspectInfoFor falls back to the stored standalone name without fabricating persisted inspectInfo.
        assertEquals("Gazebo Root", state.inspectInfoFor(1001L)?.name)
        assertEquals("South Pillar", state.inspectInfoFor(1002L)?.name)
        assertEquals("North Pillar", state.inspectInfoFor(1003L)?.name)

        val exported = state.buildLocalScenePrims().associateBy { it.localId }
        assertEquals("Gazebo Root", exported.getValue(1001L).name)
        assertEquals(1, exported.getValue(1001L).linkOrder)
        assertNull(exported.getValue(1001L).inspectInfo)

        assertEquals("South Pillar", exported.getValue(1002L).name)
        assertEquals(3, exported.getValue(1002L).linkOrder)
        assertNull(exported.getValue(1002L).inspectInfo)

        assertEquals("North Pillar", exported.getValue(1003L).name)
        assertEquals(2, exported.getValue(1003L).linkOrder)
        assertNull(exported.getValue(1003L).inspectInfo)
    }

    @Test
    fun linkUnlinkAndUndoRedoMaintainDeterministicLinkOrder() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val p1 = state.createPrim(position = Vec3(128f, 128f, 25f))
        val p2 = state.createPrim(position = Vec3(129f, 128f, 25f))
        val p3 = state.createPrim(position = Vec3(130f, 128f, 25f))

        assertEquals(0, state.linkOrderFor(p1.localId))
        assertEquals(0, state.linkOrderFor(p2.localId))
        assertEquals(0, state.linkOrderFor(p3.localId))

        // Link p1, p2, p3 with p3 as root (last selected).
        assertTrue(backend.linkObjects(listOf(p1.localId, p2.localId, p3.localId)))
        assertEquals(1, state.linkOrderFor(p3.localId))
        assertEquals(2, state.linkOrderFor(p1.localId))
        assertEquals(3, state.linkOrderFor(p2.localId))

        // Unlink only p1: p1 resets to 0, while root p3 and remaining child p2 keep their linkOrder.
        assertTrue(backend.delinkObjects(listOf(p1.localId)))
        assertEquals(0, state.linkOrderFor(p1.localId))
        assertEquals(1, state.linkOrderFor(p3.localId))
        assertEquals(3, state.linkOrderFor(p2.localId))

        // Undo partial unlink restores p1's linkOrder = 2.
        assertNotNull(state.undo())
        assertEquals(2, state.linkOrderFor(p1.localId))
        assertEquals(1, state.linkOrderFor(p3.localId))
        assertEquals(3, state.linkOrderFor(p2.localId))

        // Redo partial unlink resets p1 back to 0.
        assertNotNull(state.redo())
        assertEquals(0, state.linkOrderFor(p1.localId))
        assertEquals(1, state.linkOrderFor(p3.localId))
        assertEquals(3, state.linkOrderFor(p2.localId))

        // Unlink entire remaining linkset from root p3: both p2 and p3 reset to 0.
        assertTrue(backend.delinkObjects(listOf(p3.localId)))
        assertEquals(0, state.linkOrderFor(p3.localId))
        assertEquals(0, state.linkOrderFor(p2.localId))

        // Undo full unlink restores both p3 = 1 and p2 = 3.
        assertNotNull(state.undo())
        assertEquals(1, state.linkOrderFor(p3.localId))
        assertEquals(3, state.linkOrderFor(p2.localId))

        // Undo partial unlink and initial link restores all to 0.
        assertNotNull(state.undo())
        assertNotNull(state.undo())
        assertEquals(0, state.linkOrderFor(p1.localId))
        assertEquals(0, state.linkOrderFor(p2.localId))
        assertEquals(0, state.linkOrderFor(p3.localId))
    }

    @Test
    fun deleteAndUndoRedoPreserveLinkOrderAndStandalonePrimName() {
        val state = OfflineBuildStudioState()
        val obj = SimObject(
            localId = 1001L,
            fullId = UUID(0L, 1001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
        )
        state.replaceSceneObjects(
            prims = listOf(obj),
            linkOrderByLocalId = mapOf(1001L to 4),
            primNameByLocalId = mapOf(1001L to "Carved Post"),
        )
        state.selectPrim(1001L)
        assertEquals(1, state.deleteSelectedPrims())
        assertEquals(0, state.linkOrderFor(1001L))
        assertNull(state.primNameFor(1001L))

        assertNotNull(state.undo())
        assertEquals(4, state.linkOrderFor(1001L))
        assertEquals("Carved Post", state.primNameFor(1001L))
        assertEquals("Carved Post", state.inspectInfoFor(1001L)?.name)
        assertNull(state.buildLocalScenePrims().single().inspectInfo)

        assertNotNull(state.redo())
        assertEquals(0, state.linkOrderFor(1001L))
        assertNull(state.primNameFor(1001L))
    }

    @Test
    fun workspaceSettingMutationsTriggerAutosaveListenerAndRestoreAppliesDefaultsSilently() {
        val state = OfflineBuildStudioState()
        var mutationCount = 0
        state.setOnSceneMutatedListener { mutationCount++ }

        state.updateGridSettings(BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.25f))
        assertEquals(1, mutationCount)
        // Re-applying identical settings is a no-op.
        state.updateGridSettings(BuildGridSettings(snapEnabled = true, gridUnitMeters = 0.25f))
        assertEquals(1, mutationCount)

        state.selectCoordinateFrame(BuildCoordinateFrame.LOCAL)
        assertEquals(2, mutationCount)

        state.toggleSnap(false)
        assertEquals(3, mutationCount)

        state.updateTargetParcelBudget(750)
        assertEquals(4, mutationCount)

        state.applyParcelBudgetPreset(ParcelBudgetPreset.PARCEL_1024)
        assertEquals(5, mutationCount)

        state.clearTargetParcelBudget()
        assertEquals(6, mutationCount)

        state.toggleCopySelectionKeepTool(true)
        assertEquals(7, mutationCount)

        state.toggleCopySelectionCenterCopy(false)
        assertEquals(8, mutationCount)

        state.toggleCopySelectionRotateCopy(false)
        assertEquals(9, mutationCount)

        val snapshot = state.snapshotWorkspaceSettings()
        assertEquals(BuildCoordinateFrame.LOCAL, snapshot.gridSettings.frame)
        assertFalse(snapshot.gridSettings.snapEnabled)
        assertEquals(0.25f, snapshot.gridSettings.gridUnitMeters, 1e-6f)
        assertNull(snapshot.targetParcelBudget)
        assertTrue(snapshot.copySelectionKeepTool)
        assertFalse(snapshot.copySelectionCenterCopy)
        assertFalse(snapshot.copySelectionRotateCopy)

        // Restoring null workspace settings resets to studio defaults without firing mutation listener.
        state.restoreWorkspaceSettings(null)
        assertEquals(9, mutationCount)
        assertEquals(PfsWorkspaceSettings(), state.snapshotWorkspaceSettings())
    }
}
