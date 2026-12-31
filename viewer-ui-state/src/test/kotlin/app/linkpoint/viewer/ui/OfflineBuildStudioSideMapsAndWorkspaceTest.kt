package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsWorkspaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioSideMapsAndWorkspaceTest {

    @Test
    fun sideMapsPreserveLinkOrderAndBarePrimNamesWithoutInventingInspectInfo() {
        val state = OfflineBuildStudioState()
        val root = SimObject(
            localId = 1001L,
            fullId = UUID(0L, 1001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 1f),
        )
        val childA = SimObject(
            localId = 1002L,
            fullId = UUID(0L, 1002L),
            parentId = 1001L,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(1f, 1f, 1f),
        )
        val childB = SimObject(
            localId = 1003L,
            fullId = UUID(0L, 1003L),
            parentId = 1001L,
            position = Vec3(0f, 0f, 2f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val sourcePrims = listOf(
            LocalScenePrimMapper.toLocalScenePrim(root, name = "Pedestal Root", linkOrder = 0, inspectInfo = null),
            LocalScenePrimMapper.toLocalScenePrim(childA, name = "Lower Column", linkOrder = 5, inspectInfo = null),
            LocalScenePrimMapper.toLocalScenePrim(childB, name = "Capital Top", linkOrder = 2, inspectInfo = null),
        )
        val restored = LocalScenePrimMapper.restoreSceneSnapshot(sourcePrims)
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

        // inspectInfoFor uses standalone prim name before falling back to "Object #<id>".
        assertEquals("Pedestal Root", state.inspectInfoFor(1001L)?.name)
        assertEquals("Lower Column", state.inspectInfoFor(1002L)?.name)
        assertEquals("Capital Top", state.inspectInfoFor(1003L)?.name)

        // Re-exporting preserves linkOrder and bare custom names while keeping inspectInfo null.
        val exported = state.buildLocalScenePrims().associateBy { it.localId }
        assertEquals("Pedestal Root", exported.getValue(1001L).name)
        assertEquals(0, exported.getValue(1001L).linkOrder)
        assertNull(exported.getValue(1001L).inspectInfo)
        assertEquals("Lower Column", exported.getValue(1002L).name)
        assertEquals(5, exported.getValue(1002L).linkOrder)
        assertNull(exported.getValue(1002L).inspectInfo)
        assertEquals("Capital Top", exported.getValue(1003L).name)
        assertEquals(2, exported.getValue(1003L).linkOrder)
        assertNull(exported.getValue(1003L).inspectInfo)

        // Delete and undo restores linkOrder and bare prim name cleanly.
        state.selectPrim(1002L)
        assertEquals(1, state.deleteSelectedPrims())
        assertEquals(0, state.linkOrderFor(1002L))
        assertNull(state.primNameFor(1002L))

        assertNotNull(state.undo())
        assertEquals(5, state.linkOrderFor(1002L))
        assertEquals("Lower Column", state.primNameFor(1002L))
        assertEquals("Lower Column", state.inspectInfoFor(1002L)?.name)
        assertNull(state.buildLocalScenePrims().first { it.localId == 1002L }.inspectInfo)
    }

    @Test
    fun linkAndUnlinkAssignAndResetLinkOrderWithUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val first = state.createPrim(position = Vec3(128f, 128f, 25f))
        val second = state.createPrim(position = Vec3(130f, 128f, 25f))
        val root = state.createPrim(position = Vec3(132f, 128f, 25f))

        assertTrue(backend.linkObjects(listOf(first.localId, second.localId, root.localId)))
        assertEquals(1, state.linkOrderFor(root.localId))
        assertEquals(2, state.linkOrderFor(first.localId))
        assertEquals(3, state.linkOrderFor(second.localId))

        // Unlinking resets linkOrder to 0 for unlinked prims and former root.
        assertTrue(backend.delinkObjects(listOf(root.localId)))
        assertEquals(0, state.linkOrderFor(root.localId))
        assertEquals(0, state.linkOrderFor(first.localId))
        assertEquals(0, state.linkOrderFor(second.localId))

        // Undo unlink restores sequential linkOrder values.
        assertNotNull(state.undo())
        assertEquals(1, state.linkOrderFor(root.localId))
        assertEquals(2, state.linkOrderFor(first.localId))
        assertEquals(3, state.linkOrderFor(second.localId))

        // Undo link resets all linkOrder values back to 0.
        assertNotNull(state.undo())
        assertEquals(0, state.linkOrderFor(root.localId))
        assertEquals(0, state.linkOrderFor(first.localId))
        assertEquals(0, state.linkOrderFor(second.localId))

        // Redo link restores sequential linkOrder values deterministically.
        assertNotNull(state.redo())
        assertEquals(1, state.linkOrderFor(root.localId))
        assertEquals(2, state.linkOrderFor(first.localId))
        assertEquals(3, state.linkOrderFor(second.localId))
    }

    @Test
    fun workspaceSettingsMutationsTriggerAutosaveListenerAndApplyDefaultsSafely() {
        val state = OfflineBuildStudioState()
        var mutations = 0
        state.setOnSceneMutatedListener { mutations++ }

        state.toggleSnap(true)
        assertEquals(1, mutations)
        // Redundant same-value call does not trigger extra mutation.
        state.toggleSnap(true)
        assertEquals(1, mutations)

        state.selectCoordinateFrame(BuildCoordinateFrame.LOCAL)
        assertEquals(2, mutations)

        state.updateGridSettings(state.gridSettings.copy(gridUnitMeters = 0.25f, decimalPrecision = 4))
        assertEquals(3, mutations)

        state.updateTargetParcelBudget(500)
        assertEquals(4, mutations)

        state.applyParcelBudgetPreset(ParcelBudgetPreset.entries.first())
        assertEquals(5, mutations)

        state.clearTargetParcelBudget()
        assertEquals(6, mutations)

        state.toggleCopySelectionKeepTool(true)
        assertEquals(7, mutations)

        state.toggleCopySelectionCenterCopy(false)
        assertEquals(8, mutations)

        state.toggleCopySelectionRotateCopy(false)
        assertEquals(9, mutations)

        val snapshot = state.snapshotWorkspaceSettings()
        assertTrue(snapshot.gridSettings.snapEnabled)
        assertEquals(BuildCoordinateFrame.LOCAL, snapshot.gridSettings.frame)
        assertEquals(0.25f, snapshot.gridSettings.gridUnitMeters, 1e-6f)
        assertEquals(4, snapshot.gridSettings.decimalPrecision)
        assertNull(snapshot.targetParcelBudget)
        assertTrue(snapshot.copySelectionKeepTool)
        assertFalse(snapshot.copySelectionCenterCopy)
        assertFalse(snapshot.copySelectionRotateCopy)

        // Restoring null resets to studio defaults without triggering mutation.
        state.restoreWorkspaceSettings(null)
        assertEquals(9, mutations)
        assertEquals(PfsWorkspaceSettings(), state.snapshotWorkspaceSettings())
    }

    @Test
    fun selectReferenceLocalIdTracksSceneObjectsAndClearsMissingIds() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()

        state.selectReferenceLocalId(primB.localId)
        assertEquals(primB.localId, state.referenceLocalId)

        state.selectReferenceLocalId(primA.localId)
        assertEquals(primA.localId, state.referenceLocalId)

        // Missing or deleted object ID clears reference selection cleanly.
        state.selectReferenceLocalId(999_999L)
        assertNull(state.referenceLocalId)

        state.selectReferenceLocalId(primB.localId)
        assertEquals(primB.localId, state.referenceLocalId)
        state.selectReferenceLocalId(null)
        assertNull(state.referenceLocalId)
    }
}
