package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.SubObjectMeshProjector
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OfflineBuildStudioSubObjectSessionTest {

    private fun testCameraState(): BuildStudioCameraState = BuildStudioCameraState(
        target = Vec3.ZERO,
        distanceMeters = 4f,
        yawDeg = 35f,
        pitchDeg = 20f,
    )

    private fun testCameraPose(): CameraPose = testCameraState().toCameraPose()

    @Test
    fun subObjectMeshProjectorProjectsAndPicksVertexEdgeAndTriangle() {
        val mesh = EditableStudioMesh.fromPrim(PrimParams())
        val pose = testCameraPose()
        val overlayV = SubObjectMeshProjector.project(
            localId = 1L,
            mesh = mesh,
            worldPos = Vec3.ZERO,
            worldRot = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            mode = SubObjectEditMode.VERTEX,
            selectedIds = setOf(0),
            pose = pose,
            fovDegrees = 50f,
            nearPlane = 0.05f,
            farPlane = 200f,
            width = 1080,
            height = 1920,
        )
        assertTrue(overlayV.isActive)
        assertEquals(mesh.vertexCount, overlayV.vertices.size)
        assertTrue(overlayV.edges.isNotEmpty())
        assertTrue(overlayV.triangles.isNotEmpty())

        // Pick closest visible vertex with a slight 6px offset (within 24dp hit radius)
        val frontVertex = overlayV.vertices.minBy { it.depth }
        val pickedVertex = SubObjectMeshProjector.pickElement(
            overlay = overlayV,
            xPx = frontVertex.screenX + 6f,
            yPx = frontVertex.screenY - 4f,
            density = 2f,
        )
        assertEquals(frontVertex.id, pickedVertex)

        // Edge mode picking near edge midpoint
        val overlayE = overlayV.copy(mode = SubObjectEditMode.EDGE)
        val frontEdge = overlayE.edges.minBy { it.depth }
        val midX = (frontEdge.x1 + frontEdge.x2) * 0.5f
        val midY = (frontEdge.y1 + frontEdge.y2) * 0.5f
        val pickedEdge = SubObjectMeshProjector.pickElement(
            overlay = overlayE,
            xPx = midX,
            yPx = midY,
            density = 2f,
        )
        assertNotNull(pickedEdge)

        // Triangle mode picking at front triangle centroid
        val overlayT = overlayV.copy(mode = SubObjectEditMode.TRIANGLE)
        val frontTri = overlayT.triangles.minBy { it.depth }
        val triCx = (frontTri.ax + frontTri.bx + frontTri.cx) / 3f
        val triCy = (frontTri.ay + frontTri.by + frontTri.cy) / 3f
        val pickedTri = SubObjectMeshProjector.pickElement(
            overlay = overlayT,
            xPx = triCx,
            yPx = triCy,
            density = 2f,
        )
        assertNotNull(pickedTri)
    }

    @Test
    fun worldDeltaToLocalAppliesInverseRotationAndScale() {
        // 90-degree Z rotation: local +X maps to world +Y, so world +Y maps back to local +X
        val halfAngle = (PI / 4.0).toFloat()
        val rotZ90 = Quat(0f, 0f, sin(halfAngle), cos(halfAngle))
        val scale = Vec3(2f, 4f, 0.5f)
        val localDelta = SubObjectMeshProjector.worldDeltaToLocal(
            worldDelta = Vec3(0f, 2f, 1f),
            worldRot = rotZ90,
            scale = scale,
        )
        assertEquals(1f, localDelta.x, 1e-4f)
        assertEquals(0f, localDelta.y, 1e-4f)
        assertEquals(2f, localDelta.z, 1e-4f)
    }

    @Test
    fun viewportGizmoControllerAnchorsAtSubObjectCentroidAndEmitsLocalDeltas() {
        val scene = SceneStore()
        val prim = SimObject(
            localId = 10L,
            fullId = UUID(0L, 10L),
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(),
        )
        scene.putObject(prim)

        val emittedDeltas = mutableListOf<Pair<Vec3, Boolean>>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { null },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onSubObjectTranslate = { _, localDelta, isFinal ->
                    emittedDeltas += localDelta to isFinal
                },
            ),
        )
        val pivotWorld = Vec3(0.5f, 0f, 0.5f)
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                selectedLocalIds = listOf(prim.localId),
                subObjectMode = true,
                subObjectLocalId = prim.localId,
                subObjectPivotWorld = pivotWorld,
            ),
        )
        val pose = testCameraPose()
        controller.updateFrame(
            pose = pose,
            fovDegrees = 50f,
            nearPlane = 0.05f,
            farPlane = 200f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        val gizmo = controller.gizmoState.value
        assertTrue("Expected gizmo to be active in sub-object mode", gizmo.active)
        assertEquals(pivotWorld, gizmo.pivotWorld)
        val xHandle = gizmo.handles.first { it.axis == GizmoAxis.X }

        assertTrue(controller.onGizmoGrabDown(xHandle.tipX, xHandle.tipY))
        val dirX = xHandle.tipX - gizmo.pivotScreenX
        val dirY = xHandle.tipY - gizmo.pivotScreenY
        controller.onGizmoGrabMove(xHandle.tipX + dirX, xHandle.tipY + dirY)
        controller.onGizmoGrabUp(xHandle.tipX + dirX, xHandle.tipY + dirY)

        assertTrue("Expected live and final sub-object translation callbacks", emittedDeltas.size >= 2)
        assertTrue(emittedDeltas.last().second)
        assertTrue("Expected non-zero X local delta", emittedDeltas.last().first.x != 0f)
    }

    @Test
    fun buildOfflineStudioUnprojectedPrimFacesReadsActiveEditableMeshOverride() {
        val prim = SimObject(
            localId = 55L,
            fullId = UUID(0L, 55L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val baseEditable = EditableStudioMesh.fromPrim(prim.params)
        val plusXVertex = (0 until baseEditable.vertexCount).first { baseEditable.vertexPosition(it).x >= 0.49f }
        val edited = baseEditable.translateVertices(listOf(plusXVertex), Vec3(0.3f, 0f, 0f))

        val baselineFaces = buildOfflineStudioUnprojectedPrimFaces(
            obj = prim,
            worldRot = Quat.IDENTITY,
            peekMesh = { _, _ -> null },
            peekSculpt = { null },
        )
        val editedFaces = buildOfflineStudioUnprojectedPrimFaces(
            obj = prim,
            worldRot = Quat.IDENTITY,
            peekMesh = { _, _ -> null },
            peekSculpt = { null },
            peekEditableMesh = { id -> if (id == prim.localId) edited else null },
        )
        assertEquals(edited.toPrimMesh().faces.size, editedFaces.size)
        val expectedBoundsMaxX = edited.toPrimMesh().bounds()!![3]
        val baselineMaxX = baselineFaces.maxOf { face ->
            var m = Float.NEGATIVE_INFINITY
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > m) m = face.positions[i]
                i += 3
            }
            m
        }
        val editedMaxX = editedFaces.maxOf { face ->
            var m = Float.NEGATIVE_INFINITY
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > m) m = face.positions[i]
                i += 3
            }
            m
        }
        assertTrue(editedMaxX > baselineMaxX + 0.2f)
        assertEquals(expectedBoundsMaxX, editedMaxX, 1e-5f)
    }

    @Test
    fun offlineBuildStudioSessionProjectsSubObjectOverlayAndPicksElements() {
        val scene = SceneStore()
        val prim = SimObject(
            localId = 99L,
            fullId = UUID(0L, 99L),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        scene.putObject(prim)
        val editable = EditableStudioMesh.fromPrim(prim.params)

        val session = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == prim.localId) editable else null },
        )
        session.updateGizmoFrame(
            cameraState = testCameraState(),
            fovDegrees = 50f,
            nearPlane = 0.05f,
            farPlane = 200f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000L,
        )
        session.configureSubObjectOverlay(
            localId = prim.localId,
            mode = SubObjectEditMode.VERTEX,
            selectedIds = setOf(0),
        )
        session.reprojectSubObjectOverlay()

        val overlay = session.subObjectOverlayState.value
        assertTrue(overlay.isActive)
        assertEquals(prim.localId, overlay.localId)
        assertEquals(editable.vertexCount, overlay.vertices.size)

        val frontVertex = overlay.vertices.minBy { it.depth }
        val picked = session.pickSubObjectAtPixels(frontVertex.screenX, frontVertex.screenY, density = 2f)
        assertEquals(frontVertex.id, picked)
    }
}
