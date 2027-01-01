package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

class OfflineBuildStudioSubObjectMeshTest {

    @Test
    fun convertParametricPrimAndUnriggedMeshSucceedsAndEntersSubObjectMode() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()

        val result = state.convertToEditableMesh(prim.localId)
        assertTrue(result is ConvertEditableMeshResult.Converted)
        val mesh = state.editableMeshFor(prim.localId)
        assertNotNull(mesh)
        assertEquals(prim.localId, state.subObjectEditLocalId)
        assertTrue(state.isSubObjectEditActive)
        assertEquals(OfflineSceneEditKind.SUB_OBJECT_MESH, state.nextUndoEntry?.kind)

        // Second conversion returns AlreadyEditable without duplicating history
        val second = state.convertToEditableMesh(prim.localId)
        assertTrue(second is ConvertEditableMeshResult.AlreadyEditable)

        // Undo reverts conversion cleanly
        assertNotNull(state.undo())
        assertNull(state.editableMeshFor(prim.localId))
        assertFalse(state.isSubObjectEditActive)

        // Redo restores editable mesh
        assertNotNull(state.redo())
        assertNotNull(state.editableMeshFor(prim.localId))
    }

    @Test
    fun convertRejectsLockedPrimAndRiggedOrAnimeshMesh() {
        val state = OfflineBuildStudioState()
        val lockedPrim = state.createPrim()
        state.replaceSceneObjects(
            prims = listOf(lockedPrim),
            clearHistory = true,
            notifyMutation = false,
            inspectInfoByLocalId = mapOf(
                lockedPrim.localId to ObjectInspectInfo(
                    objectId = lockedPrim.fullId ?: UUID.randomUUID(),
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                ),
            ),
        )
        assertTrue(state.isPrimLocked(lockedPrim.localId))

        assertEquals(
            ConvertEditableMeshResult.Locked,
            state.convertToEditableMesh(lockedPrim.localId),
        )
        assertNull(state.editableMeshFor(lockedPrim.localId))

        val riggedPrim = state.createPrim()
        val riggedFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
        )
        assertEquals(
            ConvertEditableMeshResult.RiggedUnsupported,
            state.convertToEditableMesh(riggedPrim.localId, resolvedMesh = PrimMesh(listOf(riggedFace))),
        )
        assertEquals(
            ConvertEditableMeshResult.RiggedUnsupported,
            state.convertToEditableMesh(riggedPrim.localId, isRiggedMesh = true),
        )
    }

    @Test
    fun vertexEdgeAndTriangleTranslationsRecordUndoRedoAndSupportCancel() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        assertTrue(state.convertToEditableMesh(prim.localId) is ConvertEditableMeshResult.Converted)

        // Vertex translation: live preview + final commit
        state.setSubObjectEditMode(SubObjectEditMode.VERTEX)
        state.selectSubObjectElement(0)
        val initialPos = state.editableMeshFor(prim.localId)!!.vertexPosition(0)
        val initialGeomVer = state.sceneGeometryVersion
        val initialEditRev = state.editedMeshRevision

        assertTrue(state.applySubObjectTranslation(Vec3(0.1f, 0f, 0f), isFinal = false))
        assertEquals(initialGeomVer, state.sceneGeometryVersion)
        assertEquals(initialEditRev + 1L, state.editedMeshRevision)
        assertEquals(prim.localId, state.lastEditedMeshLocalId)
        assertEquals(initialPos + Vec3(0.1f, 0f, 0f), state.editableMeshFor(prim.localId)!!.vertexPosition(0))

        // Final commit applies cumulative delta from drag start and records history
        assertTrue(state.applySubObjectTranslation(Vec3(0.25f, 0f, 0f), isFinal = true))
        val afterVertexPos = state.editableMeshFor(prim.localId)!!.vertexPosition(0)
        assertEquals(initialPos + Vec3(0.25f, 0f, 0f), afterVertexPos)
        assertEquals(OfflineSceneEditKind.SUB_OBJECT_MESH, state.nextUndoEntry?.kind)

        // Edge translation
        state.setSubObjectEditMode(SubObjectEditMode.EDGE)
        assertTrue(state.selectedSubObjectIds.isEmpty())
        state.selectSubObjectElement(0)
        val edge = state.editableMeshFor(prim.localId)!!.edge(0)
        val edgeStartA = state.editableMeshFor(prim.localId)!!.vertexPosition(edge.first)
        assertTrue(state.applySubObjectTranslation(Vec3(0f, 0.2f, 0f), isFinal = true))
        assertEquals(
            edgeStartA + Vec3(0f, 0.2f, 0f),
            state.editableMeshFor(prim.localId)!!.vertexPosition(edge.first),
        )

        // Triangle translation with cancel rollback
        state.setSubObjectEditMode(SubObjectEditMode.TRIANGLE)
        state.selectSubObjectElement(0)
        val tri = state.editableMeshFor(prim.localId)!!.triangle(0)
        val beforeCancelA = state.editableMeshFor(prim.localId)!!.vertexPosition(tri.a)
        assertTrue(state.applySubObjectTranslation(Vec3(0f, 0f, 0.5f), isFinal = false))
        assertEquals(
            beforeCancelA + Vec3(0f, 0f, 0.5f),
            state.editableMeshFor(prim.localId)!!.vertexPosition(tri.a),
        )
        state.cancelSubObjectTranslation()
        assertEquals(beforeCancelA, state.editableMeshFor(prim.localId)!!.vertexPosition(tri.a))

        // Undo edge edit -> restores vertex-edited snapshot
        assertNotNull(state.undo())
        assertEquals(afterVertexPos, state.editableMeshFor(prim.localId)!!.vertexPosition(0))

        // Undo vertex edit -> restores original converted snapshot
        assertNotNull(state.undo())
        assertEquals(initialPos, state.editableMeshFor(prim.localId)!!.vertexPosition(0))

        // Redo vertex edit -> restores vertex-edited snapshot
        assertNotNull(state.redo())
        assertEquals(afterVertexPos, state.editableMeshFor(prim.localId)!!.vertexPosition(0))
    }

    @Test
    fun deletingPrimCleansUpEditableMeshAndExitsSubObjectMode() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        assertTrue(state.convertToEditableMesh(prim.localId) is ConvertEditableMeshResult.Converted)
        assertTrue(state.isSubObjectEditActive)

        assertEquals(1, state.deleteSelectedPrims())
        assertNull(state.editableMeshFor(prim.localId))
        assertFalse(state.isSubObjectEditActive)
        assertNull(state.subObjectEditLocalId)

        // Undo delete restores both the prim and its editable mesh
        assertNotNull(state.undo())
        assertNotNull(state.scene.get(prim.localId))
        assertNotNull(state.editableMeshFor(prim.localId))
    }

    @Test
    fun bakeEditableMeshesForProjectPersistsLlMeshIntoPfsWithoutChangingSchemaVersion() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        assertTrue(state.convertToEditableMesh(prim.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)
        assertTrue(state.applySubObjectTranslation(Vec3(0.4f, 0f, 0f), isFinal = true))
        val editedMesh = state.editableMeshFor(prim.localId)!!

        val (bakedPrims, bakedAssets) = bakeEditableMeshesForProject(
            prims = state.buildLocalScenePrims(),
            editableMeshes = state.editableMeshSnapshot(),
        )
        assertEquals(1, bakedPrims.size)
        val bakedPrim = bakedPrims.single()
        val sculpt = bakedPrim.sculpt
        assertNotNull(sculpt)
        assertEquals(5, sculpt!!.type)
        val meshAsset = bakedAssets[sculpt.assetId]
        assertNotNull(meshAsset)
        assertEquals(PfsAssetKind.MESH, meshAsset!!.kind)

        // Round-trip through PrimforgeProjectCodec without changing CURRENT_SCHEMA_VERSION
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "EditedMeshProject"),
            prims = bakedPrims,
            assets = bakedAssets,
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION, imported.project.manifest.schemaVersion)
        val decodedPrim = imported.project.prims.single()
        val decodedAsset = imported.project.assets[decodedPrim.sculpt!!.assetId]!!
        val decodedLlMesh = LlMesh.decode(decodedAsset.bytes, preferred = "high_lod")

        // Verify edited vertex coordinate survived .llmesh quantization + .pfs round-trip
        val expectedMaxX = editedMesh.toPrimMesh().bounds()!![3]
        var decodedMaxX = Float.NEGATIVE_INFINITY
        for (face in decodedLlMesh.faces) {
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > decodedMaxX) decodedMaxX = face.positions[i]
                i += 3
            }
        }
        assertEquals(expectedMaxX, decodedMaxX, 0.01f)
    }

    @Test
    fun unriggedMeshPrimWithResolvedMeshConvertsCleanly() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val meshAssetId = UUID.randomUUID()
        val meshPrim = prim.copy(sculpt = SculptInfo(assetId = meshAssetId, type = 5))
        state.replaceSceneObjects(listOf(meshPrim), clearHistory = true, notifyMutation = false)

        val unriggedFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0f, 0.5f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0.5f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val res = state.convertToEditableMesh(meshPrim.localId, resolvedMesh = PrimMesh(listOf(unriggedFace)))
        assertTrue(res is ConvertEditableMeshResult.Converted)
        assertEquals(3, state.editableMeshFor(meshPrim.localId)?.vertexCount)
    }

    @Test
    fun clearSelectionExitsSubObjectEditModeAndCancelsActiveDrag() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()
        state.selectPrim(primA.localId)
        assertTrue(state.convertToEditableMesh(primA.localId) is ConvertEditableMeshResult.Converted)
        state.setSubObjectEditMode(SubObjectEditMode.VERTEX)
        state.selectSubObjectElement(0)
        val initialPos = state.editableMeshFor(primA.localId)!!.vertexPosition(0)
        assertTrue(state.applySubObjectTranslation(Vec3(0.3f, 0f, 0f), isFinal = false))
        assertNotNull(state.activeSubObjectDragBaseline)

        state.clearSelection()

        assertTrue(state.selectedLocalIds.isEmpty())
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())
        assertNull(state.activeSubObjectDragBaseline)
        assertEquals(initialPos, state.editableMeshFor(primA.localId)!!.vertexPosition(0))

        // Normal viewport pick selects another prim immediately after exit.
        state.handleViewportPick(primB.localId)
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
    }

    @Test
    fun toggleEditLinkedTrueExitsSubObjectEditModeWhenEditedPrimIsNotPrimary() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()
        state.selectPrim(primA.localId)
        assertTrue(state.convertToEditableMesh(primA.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)

        // Additive toggle keeps primA selected and preserves sub-object edit mode.
        state.toggleSelectPrim(primB.localId)
        assertEquals(listOf(primA.localId, primB.localId), state.selectedLocalIds)
        assertEquals(primA.localId, state.subObjectEditLocalId)
        assertEquals(setOf(0), state.selectedSubObjectIds)

        // primarySelectedId is primB, so toggleEditLinked(true) drops primA and exits sub-object edit mode.
        state.toggleEditLinked(true)
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())

        // When the edited prim IS primarySelectedId, toggleEditLinked(true) preserves sub-object edit mode.
        state.toggleEditLinked(false)
        state.selectPrim(primB.localId)
        state.toggleSelectPrim(primA.localId)
        assertTrue(state.enterSubObjectEditMode(primA.localId))
        state.selectSubObjectElement(1)
        state.toggleEditLinked(true)
        assertEquals(listOf(primA.localId), state.selectedLocalIds)
        assertEquals(primA.localId, state.subObjectEditLocalId)
        assertEquals(setOf(1), state.selectedSubObjectIds)
    }

    @Test
    fun promotingSelectedChildPrimToRootExitsSubObjectEditModeForAllModeToggles() {
        val transitions: List<(OfflineBuildStudioState) -> Unit> = listOf(
            { it.toggleEditLinked(false) },
            { it.toggleMultiSelect(true) },
            { it.toggleBoxSelect(true) },
            { it.toggleCopySelection(true) },
        )

        for (triggerPromotion in transitions) {
            val state = OfflineBuildStudioState()
            val backend = OfflineSceneBuildBackend(state)
            val root = state.createPrim()
            val child = state.createPrim()
            val other = state.createPrim()
            state.updateSelectionInternal(nextSelectedLocalIds = listOf(child.localId, root.localId))
            assertTrue(backend.linkObjects(listOf(child.localId, root.localId)))

            state.toggleEditLinked(true)
            state.selectPrim(child.localId)
            assertTrue(state.convertToEditableMesh(child.localId) is ConvertEditableMeshResult.Converted)
            state.selectSubObjectElement(0)
            assertEquals(child.localId, state.subObjectEditLocalId)

            triggerPromotion(state)

            assertEquals(listOf(root.localId), state.selectedLocalIds)
            assertNull(state.subObjectEditLocalId)
            assertFalse(state.isSubObjectEditActive)
            assertTrue(state.selectedSubObjectIds.isEmpty())

            state.toggleMultiSelect(false)
            state.handleViewportPick(other.localId)
            assertEquals(listOf(other.localId), state.selectedLocalIds)
        }
    }

    @Test
    fun applyMarqueeSelectionExitsSubObjectEditModeOnlyWhenEditedPrimExcluded() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()
        state.selectPrim(primA.localId)
        assertTrue(state.convertToEditableMesh(primA.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)

        // Marquee including primA preserves sub-object edit mode.
        val included = state.applyMarqueeSelection(listOf(primA.localId, primB.localId))
        assertEquals(listOf(primA.localId, primB.localId), included)
        assertEquals(primA.localId, state.subObjectEditLocalId)
        assertEquals(setOf(0), state.selectedSubObjectIds)

        // Marquee excluding primA exits sub-object edit mode.
        val excluded = state.applyMarqueeSelection(listOf(primB.localId))
        assertEquals(listOf(primB.localId), excluded)
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())
    }

    @Test
    fun selectAllAndAdditiveTogglePreserveSubObjectEditWhileDeselectingExits() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()
        state.selectPrim(primA.localId)
        assertTrue(state.convertToEditableMesh(primA.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)

        state.selectAll()
        assertEquals(listOf(primA.localId, primB.localId), state.selectedLocalIds)
        assertEquals(primA.localId, state.subObjectEditLocalId)
        assertEquals(setOf(0), state.selectedSubObjectIds)

        // Removing primA via toggleSelectPrim exits sub-object edit mode.
        state.toggleSelectPrim(primA.localId)
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())
    }

    @Test
    fun historyUndoAndRedoEnforceSubObjectSelectionAndMeshInvariant() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        val primB = state.createPrim()

        // Convert primB to editable mesh while selected, then edit a vertex.
        state.selectPrim(primB.localId)
        assertTrue(state.convertToEditableMesh(primB.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)
        assertTrue(state.applySubObjectTranslation(Vec3(0.2f, 0f, 0f), isFinal = true))

        // Undo of a sub-object transform on the same prim preserves sub-object edit mode.
        assertNotNull(state.undo())
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
        assertEquals(primB.localId, state.subObjectEditLocalId)
        assertTrue(state.isSubObjectEditActive)

        // Record a mutation on primA while primA is selected.
        state.selectPrim(primA.localId)
        assertTrue(
            state.commitMutation(
                kind = OfflineSceneEditKind.POSITION,
                affectedLocalIds = listOf(primA.localId),
            ) {
                state.scene.updateObjectLocal(primA.localId) {
                    it.copy(position = it.position + Vec3(1f, 0f, 0f))
                }
            },
        )

        // Enter sub-object edit mode on primB (mesh still exists), then undo primA's transform.
        // Restored selectedLocalIds is [primA], excluding primB -> must exit sub-object edit mode.
        state.selectPrim(primB.localId)
        assertTrue(state.enterSubObjectEditMode(primB.localId))
        state.selectSubObjectElement(0)
        assertNotNull(state.undo())
        assertEquals(listOf(primA.localId), state.selectedLocalIds)
        assertNotNull(state.editableMeshFor(primB.localId))
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())

        // Re-enter sub-object edit mode on primB, then redo primA's transform.
        // Restored selectedLocalIds is [primA], excluding primB -> must exit sub-object edit mode.
        state.selectPrim(primB.localId)
        assertTrue(state.enterSubObjectEditMode(primB.localId))
        state.selectSubObjectElement(0)
        assertNotNull(state.redo())
        assertEquals(listOf(primA.localId), state.selectedLocalIds)
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())
    }

    @Test
    fun createPrimWhileInSubObjectEditModeExitsSubObjectEditMode() {
        val state = OfflineBuildStudioState()
        val primA = state.createPrim()
        assertTrue(state.convertToEditableMesh(primA.localId) is ConvertEditableMeshResult.Converted)
        state.selectSubObjectElement(0)

        val primB = state.createPrim()
        assertEquals(listOf(primB.localId), state.selectedLocalIds)
        assertNull(state.subObjectEditLocalId)
        assertFalse(state.isSubObjectEditActive)
        assertTrue(state.selectedSubObjectIds.isEmpty())
    }
}
