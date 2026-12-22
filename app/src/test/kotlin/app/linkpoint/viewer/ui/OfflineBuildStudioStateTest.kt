package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
    fun gridSnappingQuantizesPositionRotationAndScaleAndSupportsFrameNudge() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(position = Vec3(100f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        state.updateGridSettings(
            BuildGridSettings(
                frame = BuildCoordinateFrame.WORLD,
                snapEnabled = true,
                gridUnitMeters = 0.5f,
                snapToSubUnits = false,
                rotationStepDegrees = 15f,
                stretchBothSides = false,
                stretchTextures = true,
            ),
        )

        val snappedPos = state.updatePosition(prim.localId, Vec3(100.32f, 100.78f, 25.12f))!!
        assertEquals(100.5f, snappedPos.position.x, 1e-4f)
        assertEquals(101.0f, snappedPos.position.y, 1e-4f)
        assertEquals(25.0f, snappedPos.position.z, 1e-4f)

        val nudged = state.nudgePosition(prim.localId, TransformAxis.X, +1)!!
        assertEquals(101.0f, nudged.position.x, 1e-4f)

        val rotated = state.updateRotationEuler(prim.localId, Vec3(7f, 23f, 44f))!!
        val euler = rotated.rotation.toEulerDegrees()
        assertEquals(0f, euler.x, 0.2f)
        assertEquals(30f, euler.y, 0.2f)
        assertEquals(45f, euler.z, 0.2f)

        // Reset rotation to identity before testing single-side stretch + stretch textures
        val _ = state.updateRotationEuler(prim.localId, Vec3.ZERO)
        val scaled = state.updateScale(prim.localId, Vec3(2.12f, 1.0f, 1.0f))!!
        assertEquals(2.0f, scaled.scale.x, 1e-4f)
        // Single-side stretch shifts center by +0.5 * deltaX = +0.5m
        assertEquals(101.5f, scaled.position.x, 1e-4f)
        // Stretch textures scales default-mapped face repeatU proportionally (1 -> 2)
        assertEquals(2.0f, scaled.textures!!.face(0).repeatU, 1e-3f)
    }

    @Test
    fun alignMultiplePrimsWithPrimAlignSolverAndUndoRedoHistory() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(position = Vec3(10f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p2 = state.createPrim(position = Vec3(18f, 20f, 25f), scale = Vec3(2f, 2f, 2f))
        val p3 = state.createPrim(position = Vec3(30f, 20f, 25f), scale = Vec3(2f, 2f, 2f))

        state.selectAll()
        assertFalse(state.canUndoBatch)
        assertFalse(state.canRedoBatch)

        // Flush align MAX along X: p1 and p2 should move to x = 30f
        val flushResult = state.executeAlign(
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToRoot = false,
            label = "+X Max",
        )
        assertEquals(2, flushResult.moves.size)
        assertEquals(30f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p3.localId)!!.position.x, 1e-4f)
        assertTrue(state.canUndoBatch)
        assertFalse(state.canRedoBatch)

        // Undo restores original positions
        val undone = state.undoBatchAlign()
        assertNotNull(undone)
        assertEquals(10f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(18f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p3.localId)!!.position.x, 1e-4f)
        assertFalse(state.canUndoBatch)
        assertTrue(state.canRedoBatch)

        // Redo reapplies aligned positions
        val redone = state.redoBatchAlign()
        assertNotNull(redone)
        assertEquals(30f, state.scene.get(p1.localId)!!.position.x, 1e-4f)
        assertEquals(30f, state.scene.get(p2.localId)!!.position.x, 1e-4f)

        // Undo back to original, then test Distribute along X (outer bounds 10 and 30 -> middle at 20)
        val _ = state.undoBatchAlign()
        val distResult = state.executeAlign(
            mode = AlignMode.DISTRIBUTE,
            axis = AlignAxis.X,
            edge = AlignEdge.CENTER,
            anchorToRoot = false,
            label = "Distribute X",
        )
        assertEquals(1, distResult.moves.size)
        assertEquals(20f, state.scene.get(p2.localId)!!.position.x, 1e-4f)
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
        state.selectFace(2)
        val updatedFace2 = state.updateFaceAppearance(prim.localId) { face ->
            face.copy(shininess = LegacyShininessOption.LOW.wireValue, fullbright = false)
        }!!
        assertEquals(LegacyShininessOption.LOW.wireValue, updatedFace2.textures!!.face(2).shininess)
        assertFalse(updatedFace2.textures!!.face(2).fullbright)
        assertEquals(LegacyShininessOption.HIGH.wireValue, updatedFace2.textures!!.face(0).shininess)
        assertTrue(updatedFace2.textures!!.face(0).fullbright)
    }

    @Test
    fun updateShapeParametersClampsToValidRanges() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX)

        val shaped = state.updatePrimParams(prim.localId) {
            it.copy(profileHollow = 1.5f, twist = -2.0f, taperX = 0.5f, taperY = -0.25f)
        }!!
        assertEquals(0.95f, shaped.params.profileHollow, 1e-4f)
        assertEquals(-1.0f, shaped.params.twist, 1e-4f)
        assertEquals(0.5f, shaped.params.taperX, 1e-4f)
        assertEquals(-0.25f, shaped.params.taperY, 1e-4f)

        val torus = state.updateShapePreset(prim.localId, OfflinePrimShapePreset.TORUS)!!
        assertEquals(OfflinePrimShapePreset.TORUS, OfflinePrimShapePreset.fromParams(torus.params))
    }
}
