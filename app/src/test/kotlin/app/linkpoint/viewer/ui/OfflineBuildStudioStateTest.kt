package app.linkpoint.viewer.ui

import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.OXP_MAX_LINK_DISTANCE_METERS
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID
import kotlin.math.abs

class OfflineBuildStudioStateTest {

    @Test
    fun createSelectAndDeletePrimsUpdatesLocalScene() {
        val state = OfflineBuildStudioState()
        assertTrue(state.primsSnapshot().isEmpty())

        val box = state.createPrim(OfflinePrimShapePreset.BOX)
        val sphere = state.createPrim(OfflinePrimShapePreset.SPHERE)

        assertEquals(2, state.primsSnapshot().size)
        assertEquals(listOf(sphere.localId), state.selectedLocalIds)
        assertEquals(OfflinePrimShapePreset.SPHERE, OfflinePrimShapePreset.fromParams(sphere.params))

        state.toggleSelectPrim(box.localId)
        assertEquals(listOf(sphere.localId, box.localId), state.selectedLocalIds)

        state.selectPrim(box.localId)
        val removed = state.deleteSelectedPrims()
        assertEquals(1, removed)
        assertNull(state.scene.get(box.localId))
        assertNotNull(state.scene.get(sphere.localId))
        assertEquals(listOf(sphere.localId), state.selectedLocalIds)
    }

    @Test
    fun alignMultiplePrimsWithPrimAlignSolverAndUndoRedoHistory() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val p1 = state.createPrim(position = Vec3(10f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p2 = state.createPrim(position = Vec3(18f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p3 = state.createPrim(position = Vec3(30f, 20f, 25f), scale = Vec3(2f, 2f, 2f))

        state.selectAll()
        assertTrue(state.canUndo)
        assertEquals(OfflineSceneEditKind.CREATE, state.nextUndoEntry?.kind)
        assertFalse(state.canRedo)

        // Flush align MAX along X: p1 and p2 should move to x = 30f
        val flushResult = backend.applyAlign(
            selectedLocalIds = state.selectedLocalIds,
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToLastRoot = false,
            label = "+X Max",
            onError = {},
        )
        assertEquals(2, flushResult.moves.size)
        assertEquals(30f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p3.localId)!!.position.x, 1e-4f)
        assertTrue(state.canUndo)
        assertEquals(OfflineSceneEditKind.ALIGN, state.nextUndoEntry?.kind)
        assertFalse(state.canRedo)

        // Undo restores original positions
        val undone = state.undo()
        assertNotNull(undone)
        assertEquals(OfflineSceneEditKind.ALIGN, undone!!.kind)
        assertEquals(10f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(18f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p3.localId)!!.position.x, 1e-4f)
        assertTrue(state.canUndo)
        assertTrue(state.canRedo)
        assertEquals(OfflineSceneEditKind.ALIGN, state.nextRedoEntry?.kind)

        // Redo reapplies aligned positions
        val redone = state.redo()
        assertNotNull(redone)
        assertEquals(OfflineSceneEditKind.ALIGN, redone!!.kind)
        assertEquals(30f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertFalse(state.canRedo)

        // Undo back to original, then test Distribute along X (outer bounds 10 and 30 -> middle at 20)
        val _ = state.undo()
        val distResult = backend.applyAlign(
            selectedLocalIds = state.selectedLocalIds,
            mode = AlignMode.DISTRIBUTE,
            axis = AlignAxis.X,
            edge = AlignEdge.CENTER,
            anchorToLastRoot = false,
            label = "Distribute X",
            onError = {},
        )
        assertEquals(1, distResult.moves.size)
        assertEquals(20f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertFalse(state.canRedo)
    }

    @Test
    fun deleteSelectedPrimsUndoAndRedoRestoresExactSnapshotsAndSelection() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val p1 = state.createPrim(OfflinePrimShapePreset.CYLINDER, position = Vec3(12f, 14f, 26f), scale = Vec3(1f, 2f, 3f))
        val p2 = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(20f, 22f, 28f), scale = Vec3(2f, 2f, 2f))
        assertTrue(
            backend.editObjectTransform(
                localId = p1.localId,
                position = null,
                rotation = Quat.fromEulerDegrees(Vec3(15f, 30f, 45f)),
                scale = null,
            ) {},
        )
        assertTrue(
            backend.updateObjectShape(
                localId = p1.localId,
                params = state.scene.get(p1.localId)!!.params.copy(profileHollow = 0.4f, twist = 0.25f),
            ) {},
        )
        val _ = state.updateFaceAppearance(p1.localId, OfflineBuildStudioState.ALL_FACES_INDEX) {
            it.copy(color = floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f), glow = 0.3f, fullbright = true)
        }
        val expectedP1 = state.scene.get(p1.localId)!!
        val expectedP2 = state.scene.get(p2.localId)!!

        state.selectAll()
        state.updateSelectionInternal(
            nextSelectedLocalIds = state.selectedLocalIds,
            nextReferenceLocalId = p2.localId,
            nextSelectedFaceIndex = 2,
        )
        val expectedSelection = state.selectedLocalIds

        val removed = state.deleteSelectedPrims()
        assertEquals(2, removed)
        assertTrue(state.primsSnapshot().isEmpty())
        assertTrue(state.selectedLocalIds.isEmpty())
        assertNull(state.referenceLocalId)
        assertEquals(OfflineSceneEditKind.DELETE, state.nextUndoEntry?.kind)

        val undone = state.undo()
        assertNotNull(undone)
        assertEquals(OfflineSceneEditKind.DELETE, undone!!.kind)
        assertEquals(2, undone.affectedPrimCount)

        val restoredP1 = state.scene.get(p1.localId)!!
        val restoredP2 = state.scene.get(p2.localId)!!
        assertEquals(expectedP1.localId, restoredP1.localId)
        assertEquals(expectedP1.fullId, restoredP1.fullId)
        assertEquals(expectedP1.position, restoredP1.position)
        assertEquals(expectedP1.rotation, restoredP1.rotation)
        assertEquals(expectedP1.scale, restoredP1.scale)
        assertEquals(expectedP1.params, restoredP1.params)
        assertEquals(expectedP1.textures, restoredP1.textures)
        assertEquals(expectedP2.localId, restoredP2.localId)
        assertEquals(expectedP2.fullId, restoredP2.fullId)
        assertEquals(expectedSelection, state.selectedLocalIds)
        assertEquals(p2.localId, state.referenceLocalId)
        assertEquals(2, state.selectedFaceIndex)

        val redone = state.redo()
        assertNotNull(redone)
        assertEquals(OfflineSceneEditKind.DELETE, redone!!.kind)
        assertTrue(state.primsSnapshot().isEmpty())
        assertTrue(state.selectedLocalIds.isEmpty())
    }

    @Test
    fun interleavedAlignAndDeleteUndoRestoresDeletedPrimThenRevertsAlignForAllThree() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val p1 = state.createPrim(position = Vec3(10f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p2 = state.createPrim(position = Vec3(18f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p3 = state.createPrim(position = Vec3(30f, 20f, 25f), scale = Vec3(2f, 2f, 2f))

        state.selectAll()
        val alignResult = backend.applyAlign(
            selectedLocalIds = state.selectedLocalIds,
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToLastRoot = false,
            label = "+X Max",
            onError = {},
        )
        assertEquals(2, alignResult.moves.size)
        assertEquals(30f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)

        state.selectPrim(p2.localId)
        assertEquals(1, state.deleteSelectedPrims())
        assertNull(state.scene.get(p2.localId))

        // First undo restores deleted prim p2 at its aligned position
        val firstUndo = state.undo()
        assertEquals(OfflineSceneEditKind.DELETE, firstUndo?.kind)
        assertNotNull(state.scene.get(p2.localId))
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)

        // Second undo reverts the alignment for all three prims without dropping p2
        val secondUndo = state.undo()
        assertEquals(OfflineSceneEditKind.ALIGN, secondUndo?.kind)
        assertEquals(10f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(18f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p3.localId)!!.position.x, 1e-4f)
    }

    @Test
    fun multiStepEditsReplayAccuratelyAndNewEditInvalidatesRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val prim = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 25f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.editObjectTransform(prim.localId, position = Vec3(15f, 10f, 25f), rotation = null, scale = null) {})
        assertTrue(backend.editObjectTransform(prim.localId, position = null, rotation = Quat.fromEulerDegrees(Vec3(0f, 0f, 45f)), scale = null) {})
        assertTrue(backend.editObjectTransform(prim.localId, position = null, rotation = null, scale = Vec3(2f, 2f, 2f)) {})
        assertTrue(
            backend.updateObjectShape(
                prim.localId,
                state.scene.get(prim.localId)!!.params.copy(
                    pathCurve = OfflinePrimShapePreset.TORUS.pathCurve,
                    profileCurve = OfflinePrimShapePreset.TORUS.profileCurve,
                    profileHollow = 0.5f,
                ),
            ) {},
        )
        val _ = state.updateFaceAppearance(prim.localId) { it.copy(fullbright = true) }

        val undoneKinds = mutableListOf<OfflineSceneEditKind>()
        while (state.canUndo) {
            undoneKinds += state.undo()!!.kind
        }
        assertEquals(
            listOf(
                OfflineSceneEditKind.TEXTURE,
                OfflineSceneEditKind.PRIM_PARAMS,
                OfflineSceneEditKind.SCALE,
                OfflineSceneEditKind.ROTATION,
                OfflineSceneEditKind.POSITION,
                OfflineSceneEditKind.CREATE,
            ),
            undoneKinds,
        )
        assertTrue(state.primsSnapshot().isEmpty())

        // Redo first 3 steps (CREATE, POSITION, ROTATION)
        assertEquals(OfflineSceneEditKind.CREATE, state.redo()?.kind)
        assertEquals(OfflineSceneEditKind.POSITION, state.redo()?.kind)
        assertEquals(OfflineSceneEditKind.ROTATION, state.redo()?.kind)
        assertTrue(state.canRedo)

        // New edit invalidates remaining redo entries
        assertTrue(
            backend.updateObjectShape(
                prim.localId,
                state.scene.get(prim.localId)!!.params.copy(
                    pathCurve = OfflinePrimShapePreset.SPHERE.pathCurve,
                    profileCurve = OfflinePrimShapePreset.SPHERE.profileCurve,
                ),
            ) {},
        )
        assertFalse(state.canRedo)
        assertEquals(OfflineSceneEditKind.PRIM_PARAMS, state.nextUndoEntry?.kind)
        assertEquals(OfflinePrimShapePreset.SPHERE, OfflinePrimShapePreset.fromParams(state.scene.get(prim.localId)!!.params))
    }

    @Test
    fun undoIfTopEntryPreventsDoubleUndoAndOutOfOrderRestore() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(OfflinePrimShapePreset.BOX)
        val _ = state.deleteSelectedPrims()
        val deleteEntryId = state.nextUndoEntry!!.id

        // Header undo restores the deleted prim
        assertEquals(OfflineSceneEditKind.DELETE, state.undo()?.kind)
        assertNotNull(state.scene.get(p1.localId))

        // Tapping stale snackbar Undo must NOT undo the earlier CREATE entry
        assertNull(state.undoIfTopEntry(deleteEntryId))
        assertNotNull(state.scene.get(p1.localId))

        // Delete again, then create another prim -> stale delete entry must not undo CREATE
        val _ = state.deleteSelectedPrims()
        val secondDeleteId = state.nextUndoEntry!!.id
        val p2 = state.createPrim(OfflinePrimShapePreset.SPHERE)
        assertNull(state.undoIfTopEntry(secondDeleteId))
        assertNotNull(state.scene.get(p2.localId))
        assertNull(state.scene.get(p1.localId))
    }

    @Test
    fun sceneHistoryRespectsBoundedDefaultCapacity() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val prim = state.createPrim(position = Vec3(10f, 10f, 25f))
        repeat(OfflineSceneHistory.DEFAULT_CAPACITY + 10) { step ->
            assertTrue(
                backend.editObjectTransform(
                    localId = prim.localId,
                    position = Vec3(11f + step, 10f, 25f),
                    rotation = null,
                    scale = null,
                ) {},
            )
        }
        var undoCount = 0
        while (state.canUndo) {
            val _ = state.undo()
            undoCount++
        }
        assertEquals(OfflineSceneHistory.DEFAULT_CAPACITY, undoCount)
    }

    @Test
    fun updateFaceAppearanceSupportsAllFacesAndPerFaceOverrides() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX)

        // Edit All Faces (-1)
        val rotRad = BuildStudioTextureLogic.degreesToRadians(45f)
        val updatedAll = state.updateFaceAppearance(prim.localId, OfflineBuildStudioState.ALL_FACES_INDEX) { face ->
            face.copy(
                color = floatArrayOf(0.25f, 0.5f, 0.75f, 0.9f),
                repeatU = 2.5f,
                repeatV = 3.0f,
                offsetU = 0.2f,
                offsetV = -0.1f,
                rotation = rotRad,
                glow = 0.4f,
                fullbright = true,
                texGen = LegacyMappingOption.PLANAR.wireValue,
                shininess = LegacyShininessOption.HIGH.wireValue,
                bumpiness = LegacyBumpinessOption.BRICKS.wireValue,
            )
        }!!

        val face0 = updatedAll.textures!!.face(0)
        assertEquals(0.25f, face0.color[0], 1e-4f)
        assertEquals(2.5f, face0.repeatU, 1e-4f)
        assertEquals(3.0f, face0.repeatV, 1e-4f)
        assertEquals(0.2f, face0.offsetU, 1e-4f)
        assertEquals(-0.1f, face0.offsetV, 1e-4f)
        assertTrue(abs(BuildStudioTextureLogic.radiansToNormalizedDegrees(face0.rotation) - 45f) < 0.01f)
        assertEquals(0.4f, face0.glow, 1e-4f)
        assertTrue(face0.fullbright)
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, face0.texGen)
        assertEquals(LegacyShininessOption.HIGH.wireValue, face0.shininess)
        assertEquals(LegacyBumpinessOption.BRICKS.wireValue, face0.bumpiness)

        // Override only face 2 without affecting face 0
        state.updateSelectionInternal(
            nextSelectedLocalIds = state.selectedLocalIds,
            nextSelectedFaceIndex = 2,
        )
        val updatedFace2 = state.updateFaceAppearance(prim.localId) { face ->
            face.copy(shininess = LegacyShininessOption.LOW.wireValue, fullbright = false)
        }!!
        assertEquals(LegacyShininessOption.LOW.wireValue, updatedFace2.textures!!.face(2).shininess)
        assertFalse(updatedFace2.textures!!.face(2).fullbright)
        assertEquals(LegacyShininessOption.HIGH.wireValue, updatedFace2.textures!!.face(0).shininess)
        assertTrue(updatedFace2.textures!!.face(0).fullbright)
    }

    @Test
    fun advisoryLandImpactAndTargetParcelBudgetUpdateAcrossSceneMutations() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertEquals(0, state.advisoryLandImpactEstimate().landImpact)
        assertEquals(null, state.parcelBudgetEvaluation())

        // Preset and custom target budget handling
        state.applyParcelBudgetPreset(ParcelBudgetPreset.PARCEL_512)
        assertEquals(117, state.targetParcelBudget)
        assertFalse(state.parcelBudgetEvaluation()!!.isOverBudget)

        state.updateTargetParcelBudget(0)
        assertEquals(null, state.targetParcelBudget)
        state.updateTargetParcelBudget(-5)
        assertEquals(null, state.targetParcelBudget)
        state.updateTargetParcelBudget(3)
        assertEquals(3, state.targetParcelBudget)

        val prim = state.createPrim(OfflinePrimShapePreset.BOX)
        val boxEstimate = state.advisoryLandImpactEstimate()
        assertEquals(1, boxEstimate.landImpact)
        assertFalse(state.parcelBudgetEvaluation()!!.isOverBudget)

        // Switching to twisted hollowed torus raises physics weight while staying 1 LI under legacy prim accounting
        assertTrue(
            backend.updateObjectShape(
                prim.localId,
                prim.params.copy(
                    pathCurve = OfflinePrimShapePreset.TORUS.pathCurve,
                    profileCurve = OfflinePrimShapePreset.TORUS.profileCurve,
                    profileHollow = 0.6f,
                    twist = 0.9f,
                ),
            ) {},
        )
        val complexEstimate = state.advisoryLandImpactEstimate()
        assertTrue(complexEstimate.physicsWeight > boxEstimate.physicsWeight)
        assertFalse(complexEstimate.usesMeshAccounting)
        assertEquals(1, complexEstimate.landImpact)
        assertFalse(state.parcelBudgetEvaluation()!!.isOverBudget)

        // Opting into mesh accounting via a non-null PBR material exposes the full parametric weight and exceeds budget of 3
        val _ = state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(prim.localId),
            label = "Apply PBR Material",
        ) {
            state.scene.updateObjectLocal(prim.localId) {
                it.copy(materialIds = listOf(java.util.UUID(1L, 1L)))
            }
        }
        val meshAccountedEstimate = state.advisoryLandImpactEstimate()
        assertTrue(meshAccountedEstimate.usesMeshAccounting)
        assertTrue(meshAccountedEstimate.landImpact > 3)
        assertTrue(state.parcelBudgetEvaluation()!!.isOverBudget)

        // Undo reverts PBR material and parameter edit, dropping physics weight
        val _ = state.undo()
        val _ = state.undo()
        val simplifiedEstimate = state.advisoryLandImpactEstimate()
        assertTrue(simplifiedEstimate.physicsWeight < complexEstimate.physicsWeight)

        // Clear budget removes evaluation
        state.clearTargetParcelBudget()
        assertEquals(null, state.targetParcelBudget)
        assertEquals(null, state.parcelBudgetEvaluation())
    }

    @Test
    fun offlinePhysicsShapeEditsAndStagedScriptsUpdateAdvisoryLandImpact() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val prim = state.createPrim(OfflinePrimShapePreset.TORUS)
        assertTrue(
            backend.updateObjectShape(
                prim.localId,
                prim.params.copy(profileHollow = 0.6f, twist = 0.9f),
            ) {},
        )

        val initialEstimate = state.advisoryLandImpactEstimate()
        assertFalse(initialEstimate.usesMeshAccounting)
        assertEquals(0.5, initialEstimate.serverWeight, 1e-6)
        assertTrue(initialEstimate.physicsWeight > 2.0)

        // Switching to Convex Hull drops physics weight and opts into mesh accounting
        assertTrue(
            backend.updateObjectPhysics(
                localId = prim.localId,
                data = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
                onError = {},
            ),
        )
        val convexEstimate = state.advisoryLandImpactEstimate()
        assertTrue(convexEstimate.usesMeshAccounting)
        assertTrue(convexEstimate.physicsWeight < initialEstimate.physicsWeight)

        // Switching to None zeroes physics weight
        assertTrue(
            backend.updateObjectPhysics(
                localId = prim.localId,
                data = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
                onError = {},
            ),
        )
        val noneEstimate = state.advisoryLandImpactEstimate()
        assertEquals(0.0, noneEstimate.physicsWeight, 1e-6)

        // Staging a notecard (non-script) does not change server weight, while staging scripts adds 0.25 each (min 1.0)
        assertTrue(backend.createTaskNotecard(prim.localId, "Notes", onError = {}))
        assertEquals(0.5, state.advisoryLandImpactEstimate().serverWeight, 1e-6)

        assertTrue(backend.createTaskScript(prim.localId, "Main.lsl", onError = {}))
        assertEquals(1.0, state.advisoryLandImpactEstimate().serverWeight, 1e-6)

        assertTrue(backend.createTaskScript(prim.localId, "Helper.lsl", onError = {}))
        assertTrue(backend.createTaskScript(prim.localId, "Timer.lsl", onError = {}))
        assertEquals(1.25, state.advisoryLandImpactEstimate().serverWeight, 1e-6)

        assertTrue(backend.createTaskScript(prim.localId, "Worker.lsl", onError = {}))
        val scriptedEstimate = state.advisoryLandImpactEstimate()
        assertEquals(1.5, scriptedEstimate.serverWeight, 1e-6)
        assertTrue(scriptedEstimate.landImpact >= 2)

        // Undoing the last staged script lowers server weight immediately
        assertNotNull(state.undo())
        assertEquals(1.25, state.advisoryLandImpactEstimate().serverWeight, 1e-6)
    }

    @Test
    fun localLegacyMaterialOptsLinksetIntoMeshAccountingInAdvisoryLandImpact() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val torus = state.createPrim(OfflinePrimShapePreset.TORUS, scale = Vec3(2f, 2f, 2f))
        assertTrue(
            backend.updateObjectShape(
                localId = torus.localId,
                params = state.scene.get(torus.localId)!!.params.copy(
                    profileHollow = 0.6f,
                    twist = 0.9f,
                ),
                onError = {},
            ),
        )

        val beforeLegacyMat = state.advisoryLandImpactEstimate()
        assertFalse(beforeLegacyMat.usesMeshAccounting)
        assertEquals(1, beforeLegacyMat.landImpact)

        state.scene.setLocalLegacyMaterial(
            torus.localId,
            0,
            LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                specExp = 128,
                envIntensity = 40,
            ),
        )
        val afterLegacyMat = state.advisoryLandImpactEstimate()
        assertTrue(afterLegacyMat.usesMeshAccounting)
        assertTrue(afterLegacyMat.landImpact > 1)

        state.scene.setLocalLegacyMaterial(torus.localId, 0, null)
        val afterClearingLegacyMat = state.advisoryLandImpactEstimate()
        assertFalse(afterClearingLegacyMat.usesMeshAccounting)
        assertEquals(1, afterClearingLegacyMat.landImpact)
    }

    @Test
    fun sceneGeometryAndTransformDirtyVersionsTrackMutationsAndUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertEquals(0, state.sceneGeometryVersion)
        assertEquals(0, state.sceneTransformVersion)

        val prim = state.createPrim(OfflinePrimShapePreset.BOX)
        assertEquals(1, state.sceneGeometryVersion)
        assertEquals(0, state.sceneTransformVersion)

        assertTrue(backend.editObjectTransform(prim.localId, position = Vec3(130f, 128f, 25f), rotation = null, scale = null) {})
        assertEquals(1, state.sceneGeometryVersion)
        assertEquals(1, state.sceneTransformVersion)

        assertTrue(backend.editObjectTransform(prim.localId, position = null, rotation = Quat.fromEulerDegrees(Vec3(0f, 0f, 45f)), scale = null) {})
        assertEquals(1, state.sceneGeometryVersion)
        assertEquals(2, state.sceneTransformVersion)

        assertTrue(backend.editObjectTransform(prim.localId, position = null, rotation = null, scale = Vec3(1f, 1f, 1f)) {})
        assertEquals(1, state.sceneGeometryVersion)
        assertEquals(3, state.sceneTransformVersion)

        assertTrue(
            backend.updateObjectShape(
                prim.localId,
                state.scene.get(prim.localId)!!.params.copy(
                    pathCurve = OfflinePrimShapePreset.SPHERE.pathCurve,
                    profileCurve = OfflinePrimShapePreset.SPHERE.profileCurve,
                    profileHollow = 0.25f,
                ),
            ) {},
        )
        assertEquals(2, state.sceneGeometryVersion)
        assertEquals(3, state.sceneTransformVersion)

        val _ = state.updateFaceAppearance(prim.localId) { it.copy(fullbright = true) }
        assertEquals(3, state.sceneGeometryVersion)

        val sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1 or 0x40)
        assertTrue(
            state.commitMutation(
                kind = OfflineSceneEditKind.PRIM_PARAMS,
                affectedLocalIds = listOf(prim.localId),
            ) {
                state.scene.updateObjectLocal(prim.localId) { it.copy(sculpt = sculpt) }
            },
        )
        assertEquals(4, state.sceneGeometryVersion)
        assertEquals(3, state.sceneTransformVersion)

        // Undo & Redo bump geometry version so any reverted shape/texture/membership change rebuilds cleanly.
        val _ = state.undo()
        assertEquals(5, state.sceneGeometryVersion)
        val _ = state.redo()
        assertEquals(6, state.sceneGeometryVersion)

        val _ = state.deleteSelectedPrims()
        assertEquals(7, state.sceneGeometryVersion)
    }

    @Test
    fun gizmoTransformUpdatesApplyLiveAndRecordSingleUndoStepOnFinalRelease() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(position = Vec3(128f, 128f, 25f), scale = Vec3(1f, 1f, 1f))
        val initialHistoryEntryId = state.nextUndoEntry!!.id

        // Live drag updates mutate scene and bump transformVersion without pushing history entries.
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = prim.localId, position = Vec3(129f, 128f, 25f))),
            isFinal = false,
            beforePositions = mapOf(prim.localId to Vec3(128f, 128f, 25f)),
        )
        assertEquals(129f, state.scene.get(prim.localId)!!.position.x, 1e-4f)
        assertEquals(initialHistoryEntryId, state.nextUndoEntry!!.id)

        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = prim.localId, position = Vec3(131f, 128f, 25f))),
            isFinal = false,
            beforePositions = mapOf(prim.localId to Vec3(128f, 128f, 25f)),
        )
        assertEquals(131f, state.scene.get(prim.localId)!!.position.x, 1e-4f)
        assertEquals(initialHistoryEntryId, state.nextUndoEntry!!.id)

        // Final release records a single reversible POSITION entry from 128 -> 132.
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = prim.localId, position = Vec3(132f, 128f, 25f))),
            isFinal = true,
            beforePositions = mapOf(prim.localId to Vec3(128f, 128f, 25f)),
        )
        assertEquals(OfflineSceneEditKind.POSITION, state.nextUndoEntry!!.kind)
        assertEquals(132f, state.scene.get(prim.localId)!!.position.x, 1e-4f)

        // Single Undo restores original pre-drag position (128).
        val undone = state.undo()
        assertEquals(OfflineSceneEditKind.POSITION, undone?.kind)
        assertEquals(128f, state.scene.get(prim.localId)!!.position.x, 1e-4f)

        // Rotate gizmo drag restores original rotation in one undo step even if scene was optimistically mutated first.
        val targetRot = Quat.fromEulerDegrees(Vec3(0f, 0f, 90f))
        state.scene.updateObjectLocal(prim.localId) { it.copy(rotation = targetRot) }
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = prim.localId, rotation = targetRot)),
            isFinal = true,
            beforePositions = mapOf(prim.localId to Vec3(128f, 128f, 25f)),
        )
        assertEquals(OfflineSceneEditKind.ROTATION, state.nextUndoEntry!!.kind)
        val undoneRot = state.undo()
        assertEquals(OfflineSceneEditKind.ROTATION, undoneRot?.kind)
        assertEquals(Quat.IDENTITY, state.scene.get(prim.localId)!!.rotation)
    }

    @Test
    fun deleteSelectedPrimsOnLinksetRootCascadesToChildrenAndUndoRestoresLinkset() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child1 = state.createPrim(position = Vec3(10f, 20f, 25f), scale = Vec3(1f, 1f, 1f))
        val child2 = state.createPrim(position = Vec3(12f, 20f, 25f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(14f, 20f, 25f), scale = Vec3(1f, 1f, 1f))

        // Link child1 and child2 to root (last selected becomes root)
        assertTrue(backend.linkObjects(listOf(child1.localId, child2.localId, root.localId)) {})
        assertEquals(0L, state.scene.get(root.localId)!!.parentId)
        assertEquals(root.localId, state.scene.get(child1.localId)!!.parentId)
        assertEquals(root.localId, state.scene.get(child2.localId)!!.parentId)

        // Select only the root prim and delete it
        state.selectPrim(root.localId)
        val removed = state.deleteSelectedPrims()
        assertEquals(3, removed)
        assertTrue(state.primsSnapshot().isEmpty())
        assertNull(state.scene.get(root.localId))
        assertNull(state.scene.get(child1.localId))
        assertNull(state.scene.get(child2.localId))
        assertEquals(OfflineSceneEditKind.DELETE, state.nextUndoEntry?.kind)

        // Single Undo restores root and both children with intact parentId links
        val undone = state.undo()
        assertNotNull(undone)
        assertEquals(OfflineSceneEditKind.DELETE, undone!!.kind)
        assertEquals(3, undone.affectedPrimCount)
        assertEquals(3, state.primsSnapshot().size)
        assertEquals(0L, state.scene.get(root.localId)!!.parentId)
        assertEquals(root.localId, state.scene.get(child1.localId)!!.parentId)
        assertEquals(root.localId, state.scene.get(child2.localId)!!.parentId)

        // Single Redo removes the entire linkset again
        val redone = state.redo()
        assertNotNull(redone)
        assertEquals(OfflineSceneEditKind.DELETE, redone!!.kind)
        assertTrue(state.primsSnapshot().isEmpty())
    }

    @Test
    fun computeFocusTargetAndRadiusUsesWorldTransformForLinkedChildPrim() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(103f, 200f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 200f, 30f), scale = Vec3(1f, 1f, 1f))

        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})
        // Rotate root 90 degrees around Z so child's local (+3, 0, 0) moves to world (100, 203, 30)
        val rot90Z = Quat.fromEulerDegrees(0f, 0f, 90f)
        assertTrue(backend.editObjectTransform(root.localId, position = Vec3(100f, 200f, 30f), rotation = rot90Z, scale = null) {})

        val linkedChild = state.scene.get(child.localId)!!
        assertEquals(root.localId, linkedChild.parentId)
        val expectedWorldPos = state.scene.worldTransform(linkedChild)!!.first

        state.selectPrim(child.localId)
        val (center, _) = state.computeFocusTargetAndRadius(useSelectionOnly = true)
        assertEquals(expectedWorldPos.x, center.x, 1e-3f)
        assertEquals(expectedWorldPos.y, center.y, 1e-3f)
        assertEquals(expectedWorldPos.z, center.z, 1e-3f)
        // Verify it is NOT the local offset near (3, 0, 0)
        assertTrue(center.x > 50f)
        assertTrue(center.y > 150f)
    }

    @Test
    fun deleteSelectedPrimsUndoAndRedoPreservesOverridesInspectInfoAndTaskInventory() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(12f, 14f, 26f))
        val objId = prim.fullId!!
        val faceOverride = MaterialOverride(
            metallicFactor = 0.8f,
            roughnessFactor = 0.2f,
        )
        val inspectInfo = ObjectInspectInfo(
            objectId = objId,
            name = "Custom Crate",
            description = "With PBR override and script",
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "DoorController.lsl",
            description = "Controls door",
            assetType = 10,
            invType = 10,
        )
        state.scene.setLocalFaceOverride(prim.localId, 0, faceOverride)
        state.setInspectInfoInternal(prim.localId, inspectInfo)
        state.setTaskInventoryInternal(prim.localId, listOf(scriptItem))

        assertEquals(1, state.deleteSelectedPrims())
        assertNull(state.scene.get(prim.localId))
        assertNull(state.scene.overridesFor(prim.localId)?.get(0))
        assertNull(state.inspectInfoFor(prim.localId))
        assertTrue(state.taskInventoryFor(prim.localId).isEmpty())

        // First undo restores prim, PBR override, inspect metadata, and task inventory.
        assertEquals(OfflineSceneEditKind.DELETE, state.undo()?.kind)
        assertNotNull(state.scene.get(prim.localId))
        val restoredOverride = state.scene.overridesFor(prim.localId)?.get(0)
        assertNotNull(restoredOverride)
        assertEquals(0.8f, restoredOverride!!.metallicFactor!!, 1e-4f)
        assertEquals(0.2f, restoredOverride.roughnessFactor!!, 1e-4f)
        assertEquals("Custom Crate", state.inspectInfoFor(prim.localId)?.name)
        assertEquals("With PBR override and script", state.inspectInfoFor(prim.localId)?.description)
        assertEquals(listOf(scriptItem), state.taskInventoryFor(prim.localId))

        // Redo deletes everything again.
        assertEquals(OfflineSceneEditKind.DELETE, state.redo()?.kind)
        assertNull(state.scene.get(prim.localId))
        assertNull(state.scene.overridesFor(prim.localId)?.get(0))
        assertNull(state.inspectInfoFor(prim.localId))
        assertTrue(state.taskInventoryFor(prim.localId).isEmpty())

        // Second undo after redo still restores overrides, inspect metadata, and task inventory.
        assertEquals(OfflineSceneEditKind.DELETE, state.undo()?.kind)
        assertEquals(0.8f, state.scene.overridesFor(prim.localId)?.get(0)?.metallicFactor!!, 1e-4f)
        assertEquals("Custom Crate", state.inspectInfoFor(prim.localId)?.name)
        assertEquals(listOf(scriptItem), state.taskInventoryFor(prim.localId))
    }

    @Test
    fun replaceSceneObjectsClearsStaleInspectInfoAndTaskInventoryOnMatchingLocalIds() {
        val state = OfflineBuildStudioState()
        val projectAPrim = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 25f))
        val objAId = projectAPrim.fullId!!
        state.setInspectInfoInternal(
            projectAPrim.localId,
            ObjectInspectInfo(
                objectId = objAId,
                name = "Project A Secret",
                description = "Must not leak into Project B",
                saleType = 2,
                salePrice = 500,
            ),
        )
        state.setTaskInventoryInternal(
            projectAPrim.localId,
            listOf(
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = objAId,
                    assetId = UUID.randomUUID(),
                    name = "ProjectA.lsl",
                    description = "Stale script",
                    assetType = 10,
                    invType = 10,
                ),
            ),
        )
        state.scene.setLocalFaceOverride(
            projectAPrim.localId,
            0,
            MaterialOverride(metallicFactor = 0.9f, roughnessFactor = 0.1f),
        )

        // Load Project B with the exact same localId and default metadata.
        val projectBPrim = SimObject(
            localId = projectAPrim.localId,
            fullId = UUID(0L, projectAPrim.localId),
            position = Vec3(20f, 20f, 25f),
            scale = Vec3(1f, 1f, 1f),
        )
        state.replaceSceneObjects(prims = listOf(projectBPrim), clearHistory = true, notifyMutation = false)

        val restoredInspect = state.inspectInfoFor(projectBPrim.localId)
        assertNotNull(restoredInspect)
        assertEquals("Object #${projectBPrim.localId}", restoredInspect!!.name)
        assertEquals("", restoredInspect.description)
        assertEquals(0, restoredInspect.saleType)
        assertTrue(state.taskInventoryFor(projectBPrim.localId).isEmpty())
        assertNull(state.scene.overridesFor(projectBPrim.localId))

        // Load Project C with explicit restored metadata, task inventory, and face overrides.
        val objCId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-000000000101")
        val projectCPrim = SimObject(
            localId = projectAPrim.localId,
            fullId = objCId,
            position = Vec3(30f, 30f, 25f),
            scale = Vec3(2f, 2f, 2f),
        )
        val projectCInspect = ObjectInspectInfo(
            objectId = objCId,
            name = "Project C Lantern",
            description = "Restored metadata",
        )
        val projectCScript = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objCId,
            assetId = UUID.randomUUID(),
            name = "Lantern.lsl",
            description = "Glow script",
            assetType = 10,
            invType = 10,
        )
        val projectCOverride = MaterialOverride(metallicFactor = 0.35f, roughnessFactor = 0.65f)
        state.replaceSceneObjects(
            prims = listOf(projectCPrim),
            clearHistory = true,
            notifyMutation = false,
            inspectInfoByLocalId = mapOf(projectCPrim.localId to projectCInspect),
            taskInventoryByLocalId = mapOf(projectCPrim.localId to listOf(projectCScript)),
            faceMaterialOverridesByLocalId = mapOf(projectCPrim.localId to mapOf(1 to projectCOverride)),
        )

        assertEquals(projectCInspect, state.inspectInfoFor(projectCPrim.localId))
        assertEquals(listOf(projectCScript), state.taskInventoryFor(projectCPrim.localId))
        assertEquals(projectCOverride, state.scene.overridesFor(projectCPrim.localId)?.get(1))
    }

    @Test
    fun buildLocalScenePrimsAndReplaceSceneObjectsPreserveAndClearLegacyMaterials() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(12f, 14f, 25f))
        val normId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val specId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val face0Mat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 160,
            normMap = normId,
            specMap = specId,
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specColorA = 1f,
            specExp = 110,
            envIntensity = 72,
        )
        state.scene.setLocalLegacyMaterial(prim.localId, 0, face0Mat)

        val snapshot = state.buildLocalScenePrims()
        assertEquals(1, snapshot.size)
        assertEquals(mapOf(0 to face0Mat), snapshot.single().faceLegacyMaterials)

        // Replacing with no legacy materials clears stale entries on the same localId.
        val replacementPrim = SimObject(
            localId = prim.localId,
            fullId = UUID(0L, prim.localId),
            position = Vec3(20f, 20f, 25f),
            scale = Vec3(1f, 1f, 1f),
        )
        state.replaceSceneObjects(prims = listOf(replacementPrim), clearHistory = true, notifyMutation = false)
        assertNull(state.scene.localLegacyMaterialsFor(prim.localId))

        // Replacing with explicit legacy materials restores them into the scene store.
        val restoredMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            specExp = 200,
            envIntensity = 30,
        )
        state.replaceSceneObjects(
            prims = listOf(replacementPrim),
            clearHistory = true,
            notifyMutation = false,
            faceLegacyMaterialsByLocalId = mapOf(prim.localId to mapOf(2 to restoredMat)),
        )
        assertEquals(mapOf(2 to restoredMat), state.scene.localLegacyMaterialsFor(prim.localId))
    }

    @Test
    fun commitFacesMaterialEditPbrOverrideUpdatesAdvisoryLandImpactAndRevertsOnUndo() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        state.updateTargetParcelBudget(2)

        val torus = state.createPrim(OfflinePrimShapePreset.TORUS, scale = Vec3(2f, 2f, 2f))
        assertTrue(
            backend.updateObjectShape(
                torus.localId,
                torus.params.copy(profileHollow = 0.6f, twist = 0.9f),
            ) {},
        )

        val beforeOverride = state.advisoryLandImpactEstimate()
        assertFalse(beforeOverride.usesMeshAccounting)
        assertEquals(1, beforeOverride.landImpact)
        assertFalse(state.parcelBudgetEvaluation()!!.isOverBudget)

        // Applying a per-face PBR override via commitFacesMaterialEdit opts the prim into mesh accounting.
        val overrideMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.9f, 0.3f, 0.2f, 1f),
            metallicFactor = 0.8f,
            roughnessFactor = 0.2f,
        )
        assertTrue(
            backend.commitFacesMaterialEdit(
                localId = torus.localId,
                objectId = torus.fullId!!,
                faceIndices = listOf(0),
                material = overrideMaterial,
                onError = {},
            ),
        )
        assertTrue(state.scene.get(torus.localId)!!.materialIds.isEmpty())
        assertFalse(state.scene.overridesFor(torus.localId).isNullOrEmpty())

        val afterOverride = state.advisoryLandImpactEstimate()
        assertTrue(afterOverride.usesMeshAccounting)
        assertTrue(afterOverride.landImpact > 2)
        assertTrue(state.parcelBudgetEvaluation()!!.isOverBudget)

        // Undo removes the PBR override and returns the prim to legacy accounting.
        assertEquals(OfflineSceneEditKind.PBR, state.undo()?.kind)
        assertTrue(state.scene.overridesFor(torus.localId).isNullOrEmpty())
        val afterUndo = state.advisoryLandImpactEstimate()
        assertFalse(afterUndo.usesMeshAccounting)
        assertEquals(1, afterUndo.landImpact)
        assertFalse(state.parcelBudgetEvaluation()!!.isOverBudget)
    }

    @Test
    fun multiLinksetSceneIsolatesPbrOverrideAccountingUntilLinked() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        val torus = state.createPrim(OfflinePrimShapePreset.TORUS, position = Vec3(10f, 10f, 25f), scale = Vec3(2f, 2f, 2f))
        assertTrue(
            backend.updateObjectShape(
                torus.localId,
                torus.params.copy(profileHollow = 0.6f, twist = 0.9f),
            ) {},
        )
        val box = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(14f, 10f, 25f), scale = Vec3(0.5f, 0.5f, 0.5f))

        // Apply PBR override only to the unlinked box.
        assertTrue(
            backend.commitFacesMaterialEdit(
                localId = box.localId,
                objectId = box.fullId!!,
                faceIndices = listOf(0),
                material = GltfMaterial(metallicFactor = 0.7f, roughnessFactor = 0.3f),
                onError = {},
            ),
        )

        // Unlinked torus remains 1 LI (legacy) + unlinked PBR box is 1 LI -> total 2 LI.
        val unlinkedEstimate = state.advisoryLandImpactEstimate()
        assertEquals(2, unlinkedEstimate.primCount)
        assertTrue(unlinkedEstimate.usesMeshAccounting)
        assertEquals(2, unlinkedEstimate.landImpact)

        // Linking the PBR box and torus together opts the shared linkset into mesh accounting.
        assertTrue(backend.linkObjects(listOf(box.localId, torus.localId)) {})
        val linkedEstimate = state.advisoryLandImpactEstimate()
        assertEquals(2, linkedEstimate.primCount)
        assertTrue(linkedEstimate.usesMeshAccounting)
        assertTrue(linkedEstimate.landImpact > 2)
    }

    @Test
    fun linkedChildPrimPreservesSignedOffsetsAcrossGizmoUpdateNudgeAndUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        state.updateGridSettings(
            BuildGridSettings(
                frame = BuildCoordinateFrame.WORLD,
                snapEnabled = false,
                gridUnitMeters = 0.5f,
                snapToSubUnits = false,
            ),
        )
        val child = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(102f, 103f, 34f), scale = Vec3(1f, 1f, 1f))

        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})
        val initialLinkedChild = state.scene.get(child.localId)!!
        assertEquals(root.localId, initialLinkedChild.parentId)
        assertEquals(-2f, initialLinkedChild.position.x, 1e-4f)
        assertEquals(-3f, initialLinkedChild.position.y, 1e-4f)
        assertEquals(-4f, initialLinkedChild.position.z, 1e-4f)

        // Live and final gizmo updates keep negative X, Y, Z parent-local offsets.
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = child.localId, position = Vec3(-3.5f, -4.25f, -5.75f))),
            isFinal = false,
            beforePositions = mapOf(child.localId to initialLinkedChild.position),
        )
        val afterLiveGizmo = state.scene.get(child.localId)!!
        assertEquals(-3.5f, afterLiveGizmo.position.x, 1e-4f)
        assertEquals(-4.25f, afterLiveGizmo.position.y, 1e-4f)
        assertEquals(-5.75f, afterLiveGizmo.position.z, 1e-4f)

        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = child.localId, position = Vec3(-6f, -7f, -8f))),
            isFinal = true,
            beforePositions = mapOf(child.localId to initialLinkedChild.position),
        )
        val afterFinalGizmo = state.scene.get(child.localId)!!
        assertEquals(-6f, afterFinalGizmo.position.x, 1e-4f)
        assertEquals(-7f, afterFinalGizmo.position.y, 1e-4f)
        assertEquals(-8f, afterFinalGizmo.position.z, 1e-4f)

        // Backend transform update preserves signed negative offsets.
        assertTrue(
            backend.editObjectTransform(
                localId = child.localId,
                position = Vec3(-10.5f, -11.25f, -12.75f),
                rotation = null,
                scale = null,
            ) {},
        )
        val afterNumeric = state.scene.get(child.localId)!!
        assertEquals(-10.5f, afterNumeric.position.x, 1e-4f)
        assertEquals(-11.25f, afterNumeric.position.y, 1e-4f)
        assertEquals(-12.75f, afterNumeric.position.z, 1e-4f)

        // Undo/redo across backend update and gizmo drag restores signed coordinates accurately.
        assertEquals(OfflineSceneEditKind.POSITION, state.undo()?.kind)
        assertEquals(-6f, state.scene.get(child.localId)!!.position.x, 1e-4f)
        assertEquals(-7f, state.scene.get(child.localId)!!.position.y, 1e-4f)
        assertEquals(-8f, state.scene.get(child.localId)!!.position.z, 1e-4f)
        assertEquals(OfflineSceneEditKind.POSITION, state.undo()?.kind)
        assertEquals(-2f, state.scene.get(child.localId)!!.position.x, 1e-4f)
        assertEquals(-3f, state.scene.get(child.localId)!!.position.y, 1e-4f)
        assertEquals(-4f, state.scene.get(child.localId)!!.position.z, 1e-4f)

        // Redo reapplies the signed gizmo offset, and delinking converts it back to world space.
        assertEquals(OfflineSceneEditKind.POSITION, state.redo()?.kind)
        assertEquals(-6f, state.scene.get(child.localId)!!.position.x, 1e-4f)
        assertEquals(-7f, state.scene.get(child.localId)!!.position.y, 1e-4f)
        assertEquals(-8f, state.scene.get(child.localId)!!.position.z, 1e-4f)

        assertTrue(backend.delinkObjects(listOf(child.localId)) {})
        val delinked = state.scene.get(child.localId)!!
        assertEquals(0L, delinked.parentId)
        assertEquals(96f, delinked.position.x, 1e-4f)
        assertEquals(96f, delinked.position.y, 1e-4f)
        assertEquals(26f, delinked.position.z, 1e-4f)
    }

    @Test
    fun positionClampingEnforcesLinkDistanceBoundsForChildrenAndRegionBoundsForRoots() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        state.updateGridSettings(BuildGridSettings(snapEnabled = false, gridUnitMeters = 5f))
        val child = state.createPrim(position = Vec3(105f, 105f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        // Extreme negative and positive child offsets clamp to [-54, 54] per axis.
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = child.localId, position = Vec3(-120f, -60f, -54.5f))),
            isFinal = true,
            beforePositions = mapOf(child.localId to state.scene.get(child.localId)!!.position),
        )
        val childNeg = state.scene.get(child.localId)!!
        assertEquals(-OXP_MAX_LINK_DISTANCE_METERS, childNeg.position.x, 1e-4f)
        assertEquals(-OXP_MAX_LINK_DISTANCE_METERS, childNeg.position.y, 1e-4f)
        assertEquals(-OXP_MAX_LINK_DISTANCE_METERS, childNeg.position.z, 1e-4f)

        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = child.localId, position = Vec3(80f, 55f, 200f))),
            isFinal = true,
            beforePositions = mapOf(child.localId to childNeg.position),
        )
        val childPos = state.scene.get(child.localId)!!
        assertEquals(OXP_MAX_LINK_DISTANCE_METERS, childPos.position.x, 1e-4f)
        assertEquals(OXP_MAX_LINK_DISTANCE_METERS, childPos.position.y, 1e-4f)
        assertEquals(OXP_MAX_LINK_DISTANCE_METERS, childPos.position.z, 1e-4f)

        // Root prims still clamp to non-negative region bounds [0, 256] x [0, 256] x [0, 4096].
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = root.localId, position = Vec3(-10f, -20f, -5f))),
            isFinal = true,
            beforePositions = mapOf(root.localId to root.position),
        )
        val rootNeg = state.scene.get(root.localId)!!
        assertEquals(0f, rootNeg.position.x, 1e-4f)
        assertEquals(0f, rootNeg.position.y, 1e-4f)
        assertEquals(0f, rootNeg.position.z, 1e-4f)

        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = root.localId, position = Vec3(300f, 500f, 5000f))),
            isFinal = true,
            beforePositions = mapOf(root.localId to rootNeg.position),
        )
        val rootHigh = state.scene.get(root.localId)!!
        assertEquals(PrimAlignSolver.DEFAULT_REGION_SIZE_X, rootHigh.position.x, 1e-4f)
        assertEquals(PrimAlignSolver.DEFAULT_REGION_SIZE_Y, rootHigh.position.y, 1e-4f)
        assertEquals(PrimAlignSolver.DEFAULT_MAX_REGION_Z, rootHigh.position.z, 1e-4f)
    }

    @Test
    fun nonFinitePositionInputsFallBackWithoutCorruptingSceneState() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        state.updateGridSettings(BuildGridSettings(snapEnabled = false))
        val child = state.createPrim(position = Vec3(98f, 97f, 26f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        // Non-finite child gizmo update falls back to existing finite coordinates.
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = child.localId,
                    position = Vec3(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(child.localId to Vec3(-2f, -3f, -4f)),
        )
        val safeChild = state.scene.get(child.localId)!!
        assertEquals(-2f, safeChild.position.x, 1e-4f)
        assertEquals(-3f, safeChild.position.y, 1e-4f)
        assertEquals(-4f, safeChild.position.z, 1e-4f)

        // Non-finite root gizmo update falls back to existing finite coordinates.
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = root.localId,
                    position = Vec3(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY),
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(root.localId to Vec3(100f, 100f, 30f)),
        )
        val safeRoot = state.scene.get(root.localId)!!
        assertEquals(100f, safeRoot.position.x, 1e-4f)
        assertEquals(100f, safeRoot.position.y, 1e-4f)
        assertEquals(30f, safeRoot.position.z, 1e-4f)
    }

    @Test
    fun applyGizmoTransformUpdatesSkipsLockedPrimsAndLockedLinksetRootsWithoutMutatingHistory() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        state.updateGridSettings(BuildGridSettings(snapEnabled = false))
        val child = state.createPrim(position = Vec3(102f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val unlocked = state.createPrim(position = Vec3(110f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        // Lock the linkset root via ownerMask (clearing PERM_MOVE).
        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )
        assertTrue(state.isPrimLocked(root.localId))
        assertTrue("Child of a locked linkset root must also report locked", state.isPrimLocked(child.localId))
        assertFalse(state.isPrimLocked(unlocked.localId))

        val rootBefore = state.scene.get(root.localId)!!
        val childBefore = state.scene.get(child.localId)!!
        val historyIdBefore = state.nextUndoEntry!!.id
        val transformVersionBefore = state.sceneTransformVersion

        // Attempting to transform the locked root or its child leaves transforms, version, and history unchanged.
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(
                    localId = root.localId,
                    position = Vec3(120f, 120f, 35f),
                    rotation = Quat.fromEulerDegrees(0f, 0f, 45f),
                    scale = Vec3(2f, 2f, 2f),
                ),
                GizmoBuildTransformUpdate(
                    localId = child.localId,
                    position = Vec3(5f, 5f, 5f),
                    rotation = Quat.fromEulerDegrees(0f, 45f, 0f),
                    scale = Vec3(2f, 2f, 2f),
                ),
            ),
            isFinal = true,
            beforePositions = mapOf(
                root.localId to rootBefore.position,
                child.localId to childBefore.position,
            ),
        )
        assertEquals(rootBefore.position, state.scene.get(root.localId)!!.position)
        assertEquals(rootBefore.rotation, state.scene.get(root.localId)!!.rotation)
        assertEquals(rootBefore.scale, state.scene.get(root.localId)!!.scale)
        assertEquals(childBefore.position, state.scene.get(child.localId)!!.position)
        assertEquals(childBefore.rotation, state.scene.get(child.localId)!!.rotation)
        assertEquals(childBefore.scale, state.scene.get(child.localId)!!.scale)
        assertEquals(historyIdBefore, state.nextUndoEntry!!.id)
        assertEquals(transformVersionBefore, state.sceneTransformVersion)

        // Mixed batch: locked prim is skipped while unlocked prim still updates.
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(localId = root.localId, position = Vec3(125f, 100f, 30f)),
                GizmoBuildTransformUpdate(localId = unlocked.localId, position = Vec3(115f, 100f, 30f)),
            ),
            isFinal = true,
            beforePositions = mapOf(
                root.localId to rootBefore.position,
                unlocked.localId to unlocked.position,
            ),
        )
        assertEquals(rootBefore.position, state.scene.get(root.localId)!!.position)
        assertEquals(115f, state.scene.get(unlocked.localId)!!.position.x, 1e-4f)
        assertEquals(OfflineSceneEditKind.POSITION, state.nextUndoEntry!!.kind)
    }

    @Test
    fun editLinkedAndMultiSelectModesAreMutuallyExclusiveAndAlignViewportPickingAndLockResolution() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(102f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val solo = state.createPrim(position = Vec3(106f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        // Default mode (Edit Linked off, Multi-Select off): picking child promotes to linkset root.
        assertFalse(state.editLinkedEnabled)
        assertFalse(state.multiSelectEnabled)
        state.handleViewportPick(child.localId)
        assertEquals(listOf(root.localId), state.selectedLocalIds)

        // Enabling Edit Linked lets viewport picking select the individual child prim.
        state.toggleEditLinked(true)
        assertTrue(state.editLinkedEnabled)
        assertFalse(state.multiSelectEnabled)
        state.handleViewportPick(child.localId)
        assertEquals(listOf(child.localId), state.selectedLocalIds)
        assertEquals(listOf(child.localId), state.resolveGizmoTargetLocalIds())

        // Locking only the child makes gizmo locked in Edit Linked mode.
        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = child.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )
        assertTrue(state.isSelectionLockedForGizmo())

        // Disabling Edit Linked promotes selection back to root (which is unlocked).
        state.toggleEditLinked(false)
        assertFalse(state.editLinkedEnabled)
        assertEquals(listOf(root.localId), state.selectedLocalIds)
        assertFalse(state.isSelectionLockedForGizmo())

        // Re-entering Edit Linked then enabling Multi-Select turns Edit Linked off and promotes child to root.
        state.toggleEditLinked(true)
        state.handleViewportPick(child.localId)
        assertEquals(listOf(child.localId), state.selectedLocalIds)
        state.toggleMultiSelect(true)
        assertTrue(state.multiSelectEnabled)
        assertFalse(state.editLinkedEnabled)
        assertEquals(listOf(root.localId), state.selectedLocalIds)

        // Multi-Select viewport picking toggles roots in selectedLocalIds.
        state.handleViewportPick(solo.localId)
        assertEquals(listOf(root.localId, solo.localId), state.selectedLocalIds)
        state.handleViewportPick(child.localId) // child resolves to root, toggling root off
        assertEquals(listOf(solo.localId), state.selectedLocalIds)
        state.handleViewportPick(child.localId) // toggling root back on
        assertEquals(listOf(solo.localId, root.localId), state.selectedLocalIds)

        // Locking one selected root in Multi-Select marks the gizmo locked across resolved targets.
        assertTrue(
            backend.setObjectPermissionMask(
                localId = solo.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )
        assertTrue(state.isSelectionLockedForGizmo())

        // Enabling Edit Linked from Multi-Select clears Multi-Select and narrows to primary selection.
        state.toggleEditLinked(true)
        assertTrue(state.editLinkedEnabled)
        assertFalse(state.multiSelectEnabled)
        assertEquals(listOf(root.localId), state.selectedLocalIds)
    }

    @Test
    fun lockedRootAndChildBlockDirectMutatorsAndCommitMutationUntilUnlocked() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(102f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )
        assertTrue(state.isPrimLocked(root.localId))
        assertTrue(state.isPrimLocked(child.localId))

        val rootBefore = state.scene.get(root.localId)!!
        val childBefore = state.scene.get(child.localId)!!
        val historyBefore = state.nextUndoEntry?.id

        // Direct state mutators and backend mutators reject both locked root and child inheriting root lock.
        for (targetId in listOf(root.localId, child.localId)) {
            assertFalse(
                backend.editObjectTransform(
                    localId = targetId,
                    position = Vec3(110f, 110f, 35f),
                    rotation = null,
                    scale = null,
                ) {},
            )
            assertFalse(
                backend.editObjectTransform(
                    localId = targetId,
                    position = null,
                    rotation = Quat.fromEulerDegrees(Vec3(0f, 0f, 45f)),
                    scale = null,
                ) {},
            )
            assertFalse(
                backend.editObjectTransform(
                    localId = targetId,
                    position = null,
                    rotation = null,
                    scale = Vec3(2f, 2f, 2f),
                ) {},
            )
            assertFalse(
                backend.updateObjectShape(
                    localId = targetId,
                    params = state.scene.get(targetId)!!.params.copy(profileHollow = 0.5f),
                ) {},
            )
            assertNull(
                state.updateFaceAppearance(targetId, OfflineBuildStudioState.ALL_FACES_INDEX) {
                    it.copy(glow = 0.5f, fullbright = true)
                },
            )
            // commitMutation blocks non-PERMISSIONS/non-CREATE edits.
            assertFalse(
                state.commitMutation(
                    kind = OfflineSceneEditKind.POSITION,
                    affectedLocalIds = listOf(targetId),
                ) {
                    state.scene.updateObjectLocal(targetId) { it.copy(position = Vec3(120f, 120f, 40f)) }
                },
            )
        }
        assertEquals(rootBefore, state.scene.get(root.localId))
        assertEquals(childBefore, state.scene.get(child.localId))
        assertEquals(historyBefore, state.nextUndoEntry?.id)

        // Undo and redo still replay prior history without lock interference.
        val undoneLock = state.undo()
        assertNotNull(undoneLock)
        assertEquals(OfflineSceneEditKind.PERMISSIONS, undoneLock!!.kind)
        assertFalse(state.isPrimLocked(root.localId))
        assertFalse(state.isPrimLocked(child.localId))

        val redoneLock = state.redo()
        assertNotNull(redoneLock)
        assertTrue(state.isPrimLocked(root.localId))
        assertTrue(state.isPrimLocked(child.localId))

        // Unlocking via PERMISSIONS succeeds and restores mutability for both root and child.
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = InventoryPermissions.PERM_ALL,
                previousMask = lockedOwnerMask,
            ),
        )
        assertFalse(state.isPrimLocked(root.localId))
        assertFalse(state.isPrimLocked(child.localId))
        assertTrue(
            backend.editObjectTransform(
                localId = root.localId,
                position = Vec3(105f, 100f, 30f),
                rotation = null,
                scale = null,
            ) {},
        )
        assertNotNull(state.updateFaceAppearance(child.localId, 0) { it.copy(glow = 0.4f) })
        assertEquals(105f, state.scene.get(root.localId)!!.position.x, 1e-4f)
        assertEquals(0.4f, state.scene.get(child.localId)!!.textures!!.face(0).glow, 1e-4f)
    }

    @Test
    fun deleteSelectedPrimsAndExecuteAlignProtectLockedPrimsInAllLockedAndMixedSelections() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val lockedRoot = state.createPrim(position = Vec3(10f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val unlockedA = state.createPrim(position = Vec3(18f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val unlockedB = state.createPrim(position = Vec3(30f, 20f, 25f), scale = Vec3(2f, 2f, 2f))

        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = lockedRoot.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )

        // All-locked delete removes zero prims and leaves selection and history unchanged.
        state.selectPrim(lockedRoot.localId)
        val historyBeforeLockedDelete = state.nextUndoEntry?.id
        val allLockedDelete = state.deleteSelectedPrimsWithResult()
        assertEquals(0, allLockedDelete.deletedCount)
        assertEquals(1, allLockedDelete.skippedLockedCount)
        assertNotNull(state.scene.get(lockedRoot.localId))
        assertEquals(listOf(lockedRoot.localId), state.selectedLocalIds)
        assertEquals(historyBeforeLockedDelete, state.nextUndoEntry?.id)

        // Mixed-selection align skips the locked root and aligns only unlocked prims.
        state.selectAll()
        val alignResult = backend.applyAlign(
            selectedLocalIds = state.selectedLocalIds,
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToLastRoot = false,
            label = "+X Max",
            onError = {},
        )
        assertEquals(1, alignResult.skippedLockedCount)
        assertEquals(1, alignResult.moves.size)
        assertEquals(10f, state.scene.get(lockedRoot.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(unlockedA.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(unlockedB.localId)!!.position.x, 1e-4f)

        // Mixed-selection delete removes only unlocked prims and protects the locked prim.
        val mixedDelete = state.deleteSelectedPrimsWithResult()
        assertEquals(2, mixedDelete.deletedCount)
        assertEquals(1, mixedDelete.skippedLockedCount)
        assertNotNull(state.scene.get(lockedRoot.localId))
        assertNull(state.scene.get(unlockedA.localId))
        assertNull(state.scene.get(unlockedB.localId))
        assertEquals(listOf(lockedRoot.localId), state.selectedLocalIds)
    }

    @Test
    fun nonFinalGizmoUpdatesAdvanceLiveTransformWithoutBumpingRevisionOrTransformVersionAndRecoverOnCancel() {
        var mutatedCallbacks = 0
        val state = OfflineBuildStudioState()
        state.setOnSceneMutatedListener { mutatedCallbacks++ }
        val prim = state.createPrim(position = Vec3(128f, 128f, 25f), scale = Vec3(1f, 1f, 1f))
        val lockedPrim = state.createPrim(position = Vec3(130f, 128f, 25f), scale = Vec3(1f, 1f, 1f))
        val backend = OfflineSceneBuildBackend(state)
        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = lockedPrim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )

        val revisionBefore = state.revision
        val transformVersionBefore = state.sceneTransformVersion
        val liveVersionBefore = state.liveTransformVersion
        val mutatedBefore = mutatedCallbacks
        val historyIdBefore = state.nextUndoEntry!!.id

        // Non-final drag updates scene, clamps out-of-bounds coordinates, skips locked prims, and bumps only liveTransformVersion.
        state.applyGizmoTransformUpdates(
            updates = listOf(
                GizmoBuildTransformUpdate(localId = prim.localId, position = Vec3(300f, 128f, 25f)),
                GizmoBuildTransformUpdate(localId = lockedPrim.localId, position = Vec3(140f, 128f, 25f)),
            ),
            isFinal = false,
            beforePositions = mapOf(
                prim.localId to prim.position,
                lockedPrim.localId to lockedPrim.position,
            ),
        )
        assertEquals(PrimAlignSolver.DEFAULT_REGION_SIZE_X, state.scene.get(prim.localId)!!.position.x, 1e-4f)
        assertEquals(130f, state.scene.get(lockedPrim.localId)!!.position.x, 1e-4f)
        assertEquals(revisionBefore, state.revision)
        assertEquals(transformVersionBefore, state.sceneTransformVersion)
        assertEquals(liveVersionBefore + 1L, state.liveTransformVersion)
        assertEquals(mutatedBefore, mutatedCallbacks)
        assertEquals(historyIdBefore, state.nextUndoEntry!!.id)

        // Cancelling the gesture restores baseline scene transform and bumps liveTransformVersion without revision or history.
        state.onGizmoTransformCancelled()
        assertEquals(128f, state.scene.get(prim.localId)!!.position.x, 1e-4f)
        assertEquals(revisionBefore, state.revision)
        assertEquals(transformVersionBefore, state.sceneTransformVersion)
        assertEquals(liveVersionBefore + 2L, state.liveTransformVersion)
        assertEquals(mutatedBefore, mutatedCallbacks)
        assertEquals(historyIdBefore, state.nextUndoEntry!!.id)

        // Final commit records one undo entry, increments sceneTransformVersion once, and invokes markSceneMutated().
        state.applyGizmoTransformUpdates(
            updates = listOf(GizmoBuildTransformUpdate(localId = prim.localId, position = Vec3(134f, 128f, 25f))),
            isFinal = true,
            beforePositions = mapOf(prim.localId to prim.position),
        )
        assertEquals(134f, state.scene.get(prim.localId)!!.position.x, 1e-4f)
        assertEquals(revisionBefore + 1L, state.revision)
        assertEquals(transformVersionBefore + 1, state.sceneTransformVersion)
        assertEquals(liveVersionBefore + 3L, state.liveTransformVersion)
        assertEquals(mutatedBefore + 1, mutatedCallbacks)
        assertEquals(OfflineSceneEditKind.POSITION, state.nextUndoEntry!!.kind)

        val undone = state.undo()
        assertEquals(OfflineSceneEditKind.POSITION, undone?.kind)
        assertEquals(128f, state.scene.get(prim.localId)!!.position.x, 1e-4f)
    }

    @Test
    fun selectFaceUpdatesSelectedFaceIndexAndNormalizesNegativeToAllFaces() {
        val state = OfflineBuildStudioState()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)

        state.selectFace(2)
        assertEquals(2, state.selectedFaceIndex)

        state.selectFace(0)
        assertEquals(0, state.selectedFaceIndex)

        state.selectFace(-3)
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)
    }

    @Test
    fun buildFallbackPrimforgeProjectPreservesPbrMaterialsResolvedLookupPbrTexturesAndNonTextureAssets() = runTest {
        val tempDir = Files.createTempDirectory("fallback-primforge-project").toFile()
        try {
            val state = OfflineBuildStudioState()
            val store = StudioLocalAssetStore(
                projectDir = tempDir,
                pngCodec = MinimalRgbaPngCodec,
            )
            val rgba = ByteArray(2 * 2 * 4) { (-1).toByte() }
            val (primDiffuseEntry, _) = store.register(
                displayName = "prim-diffuse.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba,
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            val (pbrBaseColorEntry, _) = store.register(
                displayName = "pbr-base.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba,
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            val retainedMatId = UUID.randomUUID()
            val lookupMatId = UUID.randomUUID()
            val orphanMatId = UUID.randomUUID()
            val orphanPbrTexId = UUID.randomUUID()
            val meshAssetId = UUID.randomUUID()
            val stdJ2kTexId = UUID.randomUUID()
            val orphanAssetId = UUID.randomUUID()

            val prim = state.createPrim(OfflinePrimShapePreset.BOX)
            val _ = state.updateFaceAppearance(prim.localId, 0) {
                it.copy(textureId = primDiffuseEntry.id)
            }
            val _ = state.updateFaceAppearance(prim.localId, 1) {
                it.copy(textureId = stdJ2kTexId)
            }
            state.scene.updateObjectLocal(prim.localId) {
                it.copy(
                    materialIds = listOf(retainedMatId, lookupMatId),
                    sculpt = SculptInfo(assetId = meshAssetId, type = 5),
                )
            }

            val retainedMaterial = GltfMaterial(
                textures = mapOf(TextureSlot.BASE_COLOR to pbrBaseColorEntry.id),
                metallicFactor = 0.8f,
            )
            val lookupMaterial = GltfMaterial(
                roughnessFactor = 0.25f,
            )
            val orphanMaterial = GltfMaterial(
                textures = mapOf(TextureSlot.BASE_COLOR to orphanPbrTexId),
            )
            val meshAsset = PfsBundledAsset(
                id = meshAssetId,
                extension = "llmesh",
                bytes = byteArrayOf(1, 2, 3, 4),
                kind = PfsAssetKind.MESH,
            )
            val stdJ2kAsset = PfsBundledAsset(
                id = stdJ2kTexId,
                extension = "j2k",
                bytes = byteArrayOf(5, 6, 7, 8),
                kind = PfsAssetKind.TEXTURE,
            )
            val orphanPbrTexAsset = PfsBundledAsset(
                id = orphanPbrTexId,
                extension = "j2k",
                bytes = byteArrayOf(9, 10),
                kind = PfsAssetKind.TEXTURE,
            )
            val orphanAsset = PfsBundledAsset(
                id = orphanAssetId,
                extension = "sculpt",
                bytes = byteArrayOf(11, 12),
                kind = PfsAssetKind.SCULPT,
            )

            val project = buildFallbackPrimforgeProject(
                projectName = "FallbackParityTest",
                state = state,
                textureStore = store,
                retainedPbrMaterials = mapOf(
                    retainedMatId to retainedMaterial,
                    orphanMatId to orphanMaterial,
                ),
                retainedBundledAssets = mapOf(
                    meshAssetId to meshAsset,
                    stdJ2kTexId to stdJ2kAsset,
                    orphanPbrTexId to orphanPbrTexAsset,
                    orphanAssetId to orphanAsset,
                ),
                baseMaterialLookup = { id -> if (id == lookupMatId) lookupMaterial else null },
            )

            assertEquals("FallbackParityTest", project.manifest.projectName)
            assertEquals(1, project.prims.size)
            assertEquals(setOf(retainedMatId, lookupMatId), project.pbrMaterials.keys)
            assertEquals(retainedMaterial, project.pbrMaterials[retainedMatId])
            assertEquals(lookupMaterial, project.pbrMaterials[lookupMatId])
            assertTrue(project.assets.containsKey(meshAssetId))
            assertTrue(project.assets.containsKey(stdJ2kTexId))
            assertTrue(project.assets.containsKey(primDiffuseEntry.id))
            assertTrue(project.assets.containsKey(pbrBaseColorEntry.id))
            assertFalse(project.assets.containsKey(orphanPbrTexId))
            assertFalse(project.assets.containsKey(orphanAssetId))
            assertEquals(PfsAssetKind.MESH, project.assets[meshAssetId]?.kind)
            assertEquals(PfsAssetKind.TEXTURE, project.assets[stdJ2kTexId]?.kind)
            assertEquals(PfsAssetKind.TEXTURE, project.assets[primDiffuseEntry.id]?.kind)
            assertEquals(PfsAssetKind.TEXTURE, project.assets[pbrBaseColorEntry.id]?.kind)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun buildFallbackPrimforgeProjectExportsWorkspaceSettingsLinkOrderAndBarePrimNames() = runTest {
        val state = OfflineBuildStudioState()
        val rootObj = SimObject(
            localId = 1001L,
            fullId = UUID(0L, 1001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 0.5f),
        )
        val childObj = SimObject(
            localId = 1002L,
            fullId = UUID(0L, 1002L),
            parentId = 1001L,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(1f, 1f, 1f),
        )
        state.replaceSceneObjects(
            prims = listOf(rootObj, childObj),
            linkOrderByLocalId = mapOf(1001L to 1, 1002L to 4),
            primNameByLocalId = mapOf(1001L to "Fallback Base", 1002L to "Fallback Spire"),
        )
        val expectedGrid = BuildGridSettings(
            frame = BuildCoordinateFrame.LOCAL,
            snapEnabled = true,
            gridUnitMeters = 0.25f,
            rotationStepDegrees = 45f,
            decimalPrecision = 2,
        )
        state.updateGridSettings(expectedGrid)
        state.updateTargetParcelBudget(320)
        state.toggleCopySelectionKeepTool(true)
        state.toggleCopySelectionCenterCopy(false)
        state.toggleCopySelectionRotateCopy(false)

        val project = buildFallbackPrimforgeProject(
            projectName = "FallbackV4Test",
            state = state,
            textureStore = null,
            retainedPbrMaterials = emptyMap(),
            retainedBundledAssets = emptyMap(),
            baseMaterialLookup = null,
        )

        assertEquals(expectedGrid, project.workspaceSettings?.gridSettings)
        assertEquals(320, project.workspaceSettings?.targetParcelBudget)
        assertEquals(true, project.workspaceSettings?.copySelectionKeepTool)
        assertEquals(false, project.workspaceSettings?.copySelectionCenterCopy)
        assertEquals(false, project.workspaceSettings?.copySelectionRotateCopy)

        val primsById = project.prims.associateBy { it.localId }
        assertEquals("Fallback Base", primsById.getValue(1001L).name)
        assertEquals(1, primsById.getValue(1001L).linkOrder)
        assertNull(primsById.getValue(1001L).inspectInfo)
        assertEquals("Fallback Spire", primsById.getValue(1002L).name)
        assertEquals(4, primsById.getValue(1002L).linkOrder)
        assertNull(primsById.getValue(1002L).inspectInfo)
    }

    @Test
    fun createFoliageAndBackendRezFoliageSupportUndoRedoAndBlockShapeMutations() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        // 1. Direct state.createFoliage for Oak tree
        val oak = state.createFoliage(pcode = PCode.TREE, speciesId = 1)
        assertEquals(PCode.TREE, oak.pcode)
        assertEquals(1, oak.treeSpecies)
        assertEquals(listOf(oak.localId), state.selectedLocalIds)
        assertTrue(state.canUndo)

        // Undo removes the tree; redo restores it with matching pcode and treeSpecies
        assertNotNull(state.undo())
        assertNull(state.scene.get(oak.localId))
        assertTrue(state.canRedo)
        assertNotNull(state.redo())
        val restoredOak = state.scene.get(oak.localId)
        assertNotNull(restoredOak)
        assertEquals(PCode.TREE, restoredOak!!.pcode)
        assertEquals(1, restoredOak.treeSpecies)

        // 2. Backend rezFoliage with Random grass species (speciesId = null)
        assertTrue(backend.rezFoliage(pcode = PCode.GRASS, speciesId = null))
        val grass = state.primarySelectedPrim()
        assertNotNull(grass)
        assertEquals(PCode.GRASS, grass!!.pcode)
        assertTrue("Expected grass species in 0..5, got ${grass.treeSpecies}", grass.treeSpecies in 0..5)
        assertEquals(10.0f, grass.scale.x, 1e-4f)
        assertEquals(10.0f, grass.scale.y, 1e-4f)
        assertEquals(1.5f, grass.scale.z, 1e-4f)

        // 3. Shape updates on foliage are rejected
        assertFalse(backend.updateObjectShape(oak.localId, PrimParams()))
        assertFalse(backend.updateObjectShape(grass.localId, PrimParams()))
    }

    @Test
    fun buildFallbackPrimforgeProjectPreservesLinkOrderBareNamesAndWorkspaceSettings() = runTest {
        val state = OfflineBuildStudioState()
        val sourcePrims = listOf(
            LocalScenePrimMapper.toLocalScenePrim(
                obj = SimObject(
                    localId = 6001L,
                    fullId = UUID(0L, 6001L),
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(2f, 2f, 1f),
                ),
                name = "Fallback Root",
                linkOrder = 0,
                inspectInfo = null,
            ),
            LocalScenePrimMapper.toLocalScenePrim(
                obj = SimObject(
                    localId = 6002L,
                    fullId = UUID(0L, 6002L),
                    parentId = 6001L,
                    position = Vec3(0f, 0f, 1f),
                    scale = Vec3(1f, 1f, 1f),
                ),
                name = "Fallback Child",
                linkOrder = 3,
                inspectInfo = null,
            ),
        )
        val restored = LocalScenePrimMapper.restoreSceneSnapshot(sourcePrims)
        val customWorkspace = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(
                frame = BuildCoordinateFrame.LOCAL,
                snapEnabled = true,
                gridUnitMeters = 0.1f,
            ),
            targetParcelBudget = 900,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = true,
        )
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
        state.restoreWorkspaceSettings(customWorkspace)

        val fallbackProject = buildFallbackPrimforgeProject(
            projectName = "FallbackWorkspaceParity",
            state = state,
            textureStore = null,
            retainedPbrMaterials = emptyMap(),
            retainedBundledAssets = emptyMap(),
            baseMaterialLookup = null,
        )
        val encoded = java.io.ByteArrayOutputStream().also {
            val _ = PrimforgeProjectCodec.write(fallbackProject, it)
        }.toByteArray()
        val decoded = PrimforgeProjectCodec.read(java.io.ByteArrayInputStream(encoded)).project
        val decodedById = decoded.prims.associateBy { it.localId }

        assertEquals("Fallback Root", decodedById.getValue(6001L).name)
        assertEquals(0, decodedById.getValue(6001L).linkOrder)
        assertNull(decodedById.getValue(6001L).inspectInfo)
        assertEquals("Fallback Child", decodedById.getValue(6002L).name)
        assertEquals(3, decodedById.getValue(6002L).linkOrder)
        assertNull(decodedById.getValue(6002L).inspectInfo)
        assertEquals(customWorkspace, decoded.workspaceSettings)
    }

    @Test
    fun buildFallbackPrimforgeProjectResolvesDefaultAndPerFaceMaterialsAndPbrExtensionTextures() = runTest {
        val tempDir = Files.createTempDirectory("fallback-per-face-materials").toFile()
        try {
            val state = OfflineBuildStudioState()
            val store = StudioLocalAssetStore(
                projectDir = tempDir,
                pngCodec = MinimalRgbaPngCodec,
            )
            val rgba = ByteArray(2 * 2 * 4) { (-1).toByte() }
            val (specTexEntry, _) = store.register(
                displayName = "spec-ext.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba,
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            val (transTexEntry, _) = store.register(
                displayName = "trans-ext.png",
                width = 2,
                height = 2,
                rgbaBottomUp = rgba,
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            val defaultFaceMatId = UUID.randomUUID()
            val explicitFaceMatId = UUID.randomUUID()
            val defaultFaceMat = GltfMaterial(
                specularFactor = 0.7f,
                specularTextureId = specTexEntry.id,
            )
            val explicitFaceMat = GltfMaterial(
                transmissionFactor = 0.6f,
                transmissionTextureId = transTexEntry.id,
            )

            val prim = state.createPrim(OfflinePrimShapePreset.BOX)
            val _ = state.updateFaceAppearance(prim.localId, -1) {
                it.copy(materialId = defaultFaceMatId)
            }
            val _ = state.updateFaceAppearance(prim.localId, 2) {
                it.copy(materialId = explicitFaceMatId)
            }
            // Intentionally keep prim.materialIds empty to ensure per-face and default lookup works.
            state.scene.updateObjectLocal(prim.localId) {
                it.copy(materialIds = emptyList())
            }

            val project = buildFallbackPrimforgeProject(
                projectName = "PerFaceFallbackTest",
                state = state,
                textureStore = store,
                retainedPbrMaterials = emptyMap(),
                retainedBundledAssets = emptyMap(),
                baseMaterialLookup = { id ->
                    when (id) {
                        defaultFaceMatId -> defaultFaceMat
                        explicitFaceMatId -> explicitFaceMat
                        else -> null
                    }
                },
            )

            assertEquals(setOf(defaultFaceMatId, explicitFaceMatId), project.pbrMaterials.keys)
            assertEquals(defaultFaceMat, project.pbrMaterials[defaultFaceMatId])
            assertEquals(explicitFaceMat, project.pbrMaterials[explicitFaceMatId])
            assertTrue(specTexEntry.id in project.assets)
            assertTrue(transTexEntry.id in project.assets)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
