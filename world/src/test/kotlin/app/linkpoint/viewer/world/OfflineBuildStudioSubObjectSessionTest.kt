package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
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

    @Test
    fun pickAtNormalizedHitsExtrudedVerticesBeyondUnitBoundsAndReflectsEditedNormalAndFace() {
        val scene = SceneStore()
        val prim = SimObject(
            localId = 120L,
            fullId = UUID(0L, 120L),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        scene.putObject(prim)

        // Translate all +X vertices from x = 0.5f out to x = 2.5f (past both 0.5f unit bound
        // and the 0.866m spatial index radius), and raise the top +X edge by +0.5f on Z so the
        // extruded +X face tilts and has a new non-axis-aligned normal.
        val baseMesh = EditableStudioMesh.fromPrim(prim.params)
        val plusXVerts = (0 until baseMesh.vertexCount).filter { baseMesh.vertexPosition(it).x >= 0.49f }
        val extruded = baseMesh.translateVertices(plusXVerts, Vec3(2.0f, 0f, 0f))

        val session = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == prim.localId) extruded else null },
        )

        val pickFaces = session.pickingSupport.cpuFacesForPick(prim, distance = 4f)
        assertNotNull(pickFaces)
        val maxX = pickFaces!!.maxOf { face ->
            var m = Float.NEGATIVE_INFINITY
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > m) m = face.positions[i]
                i += 3
            }
            m
        }
        assertEquals(2.5f, maxX, 1e-4f)

        // Camera aimed straight at (1.5, 0, 0) from (1.5, -4, 0) along +Y hits the extruded -Y side
        // well outside the original [-0.5, 0.5] cube and outside the spatial index sphere.
        val sideCamera = BuildStudioCameraState(
            target = Vec3(1.5f, 0f, 0f),
            distanceMeters = 4f,
            yawDeg = -90f,
            pitchDeg = 0f,
        )
        val sideHit = session.pickAtNormalized(
            normX = 0.5f,
            normY = 0.5f,
            cameraState = sideCamera,
        )
        assertNotNull("Expected pick hit on extruded side face at x = 1.5", sideHit)
        assertEquals(prim.localId, sideHit!!.obj.localId)
        assertEquals(1.5f, sideHit.worldPoint.x, 1e-3f)
        assertEquals(-0.5f, sideHit.worldPoint.y, 1e-3f)
        assertEquals(0f, sideHit.worldPoint.z, 1e-3f)
        assertTrue("Expected -Y surface normal on side face, got ${sideHit.normal}", sideHit.normal.y < -0.95f)

        // Also test tilting the +X face so its normal changes from (1, 0, 0) to a slanted normal.
        val topPlusXVerts = (0 until extruded.vertexCount).filter {
            val p = extruded.vertexPosition(it)
            p.x >= 2.49f && p.z >= 0.49f
        }
        val slanted = extruded.translateVertices(topPlusXVerts, Vec3(1.0f, 0f, 0f))
        val slantedSession = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == prim.localId) slanted else null },
        )
        val endCamera = BuildStudioCameraState(
            target = Vec3(3.0f, 0f, 0f),
            distanceMeters = 4f,
            yawDeg = 0f,
            pitchDeg = 0f,
        )
        val slantedHit = slantedSession.pickAtNormalized(
            normX = 0.5f,
            normY = 0.5f,
            cameraState = endCamera,
        )
        assertNotNull("Expected pick hit on slanted extruded +X face", slantedHit)
        assertEquals(prim.localId, slantedHit!!.obj.localId)
        assertEquals(3.0f, slantedHit.worldPoint.x, 1e-3f)
        assertTrue(
            "Expected slanted normal with non-zero Z component (normal=${slantedHit.normal})",
            abs(slantedHit.normal.z) > 0.4f && slantedHit.normal.x > 0.4f,
        )
        val expectedPlusXFaceIndex = PrimVolume.build(prim.params).faces.first { face ->
            face.normals.size >= 3 && face.normals[0] > 0.9f
        }.faceIndex
        assertEquals(expectedPlusXFaceIndex, slantedHit.faceIndex)
    }

    @Test
    fun pickAtNormalizedPassesThroughDeletedFaceOpeningAndZeroTriangleMeshToObjectBehind() {
        val scene = SceneStore()
        val frontPrim = SimObject(
            localId = 130L,
            fullId = UUID(0L, 130L),
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val rearPrim = SimObject(
            localId = 131L,
            fullId = UUID(0L, 131L),
            position = Vec3(0f, 3f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        scene.putObject(frontPrim)
        scene.putObject(rearPrim)

        // Delete both the -Y and +Y faces from the front prim so a ray along +Y passes through.
        val fullPrimMesh = PrimVolume.build(frontPrim.params)
        val remainingFaces = fullPrimMesh.faces.filter { face ->
            face.normals.size >= 3 && abs(face.normals[1]) < 0.9f
        }
        val openMesh = EditableStudioMesh.fromMesh(PrimMesh(remainingFaces), weldCoincidentVertices = true)
        var activeFrontMesh: EditableStudioMesh? = openMesh

        val session = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == frontPrim.localId) activeFrontMesh else null },
        )
        val lookThroughCamera = BuildStudioCameraState(
            target = Vec3(0f, 0f, 0f),
            distanceMeters = 4f,
            yawDeg = -90f,
            pitchDeg = 0f,
        )

        val throughOpeningHit = session.pickAtNormalized(
            normX = 0.5f,
            normY = 0.5f,
            cameraState = lookThroughCamera,
        )
        assertNotNull("Ray through deleted face opening must hit rear prim", throughOpeningHit)
        assertEquals(rearPrim.localId, throughOpeningHit!!.obj.localId)

        // Replace with a zero-triangle EditableStudioMesh: cpuFacesForPick must return emptyList()
        // so WorldPicker does not fall back to OBB box hits.
        activeFrontMesh = EditableStudioMesh.fromMesh(PrimMesh(emptyList()))
        val emptyFaces = session.pickingSupport.cpuFacesForPick(frontPrim, distance = 4f)
        assertNotNull("Zero-triangle editable mesh must return non-null empty list", emptyFaces)
        assertTrue(emptyFaces!!.isEmpty())

        val throughEmptyHit = session.pickAtNormalized(
            normX = 0.5f,
            normY = 0.5f,
            cameraState = lookThroughCamera,
        )
        assertNotNull("Ray through zero-triangle editable mesh must hit rear prim without OBB fallback", throughEmptyHit)
        assertEquals(rearPrim.localId, throughEmptyHit!!.obj.localId)
    }

    @Test
    fun cpuFacesForPickReusesCachedFacesForSameEditableMeshInstanceAndRefreshesOnNewSnapshot() {
        val scene = SceneStore()
        val prim = SimObject(
            localId = 140L,
            fullId = UUID(0L, 140L),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        scene.putObject(prim)

        val snapshot1 = EditableStudioMesh.fromPrim(prim.params)
        var currentMesh: EditableStudioMesh = snapshot1
        val session = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == prim.localId) currentMesh else null },
        )

        val first = session.pickingSupport.cpuFacesForPick(prim, distance = 3f)
        val second = session.pickingSupport.cpuFacesForPick(prim, distance = 3f)
        assertNotNull(first)
        assertSame("Repeated calls for unchanged EditableStudioMesh must reuse cached faces", first, second)

        val plusXVertex = (0 until snapshot1.vertexCount).first { snapshot1.vertexPosition(it).x >= 0.49f }
        val snapshot2 = snapshot1.translateVertices(listOf(plusXVertex), Vec3(0.4f, 0f, 0f))
        currentMesh = snapshot2

        val third = session.pickingSupport.cpuFacesForPick(prim, distance = 3f)
        assertNotNull(third)
        assertNotSame("New EditableStudioMesh snapshot must invalidate cached faces immediately", first, third)
        val thirdMaxX = third!!.maxOf { face ->
            var m = Float.NEGATIVE_INFINITY
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > m) m = face.positions[i]
                i += 3
            }
            m
        }
        assertEquals(0.9f, thirdMaxX, 1e-4f)
    }

    @Test
    fun editableMeshPickingAppliesPrimGeometryNormalizerForNegativeScaleAndFlexibleWithoutDoubleMirroring() {
        val scene = SceneStore()
        val flex = FlexibleParams(
            softness = 3,
            gravity = 0f,
            drag = 1f,
            wind = 0f,
            tension = 0.5f,
            force = Vec3(2.0f, 0f, 0f),
        )
        val mirroredPrim = SimObject(
            localId = 150L,
            fullId = UUID(0L, 150L),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(-1f, 1f, 1f),
            params = PrimParams(),
        )
        scene.putObject(mirroredPrim)

        val baseMesh = EditableStudioMesh.fromPrim(mirroredPrim.params)
        val plusXVerts = (0 until baseMesh.vertexCount).filter { baseMesh.vertexPosition(it).x >= 0.49f }
        val extruded = baseMesh.translateVertices(plusXVerts, Vec3(1.5f, 0f, 0f))

        val session = OfflineBuildStudioSession(
            scene = scene,
            editableMeshProvider = { id -> if (id == mirroredPrim.localId) extruded else null },
        )

        // Verify cpuFacesForPick matches OfflineBuildStudioPrimSync for both negative-scale and flexible prims.
        val pickFaces = session.pickingSupport.cpuFacesForPick(mirroredPrim, distance = 4f)!!
        val renderedFaces = buildOfflineStudioUnprojectedPrimFaces(
            obj = mirroredPrim,
            worldRot = Quat.IDENTITY,
            peekEditableMesh = { id -> if (id == mirroredPrim.localId) extruded else null },
        )
        assertEquals(renderedFaces.size, pickFaces.size)
        for (i in renderedFaces.indices) {
            for (k in renderedFaces[i].positions.indices) {
                assertEquals(renderedFaces[i].positions[k], pickFaces[i].positions[k], 1e-5f)
            }
        }

        // Because scale.x = -1, unit +X extrusion to +2.0 renders at world x = -2.0.
        val mirroredCamera = BuildStudioCameraState(
            target = Vec3(-1.5f, 0f, 0f),
            distanceMeters = 4f,
            yawDeg = -90f,
            pitchDeg = 0f,
        )
        val hitMirrored = session.pickAtNormalized(0.5f, 0.5f, mirroredCamera)
        assertNotNull("Expected pick hit on negative-scale mirrored extruded side at x = -1.5", hitMirrored)
        assertEquals(mirroredPrim.localId, hitMirrored!!.obj.localId)
        assertEquals(-1.5f, hitMirrored.worldPoint.x, 1e-3f)

        val oppositeCamera = BuildStudioCameraState(
            target = Vec3(1.5f, 0f, 0f),
            distanceMeters = 4f,
            yawDeg = -90f,
            pitchDeg = 0f,
        )
        val missOpposite = session.pickAtNormalized(0.5f, 0.5f, oppositeCamera)
        assertNull("Negative-scale edited prim must not double-mirror onto +X", missOpposite)

        // Also verify flexible parity against buildOfflineStudioUnprojectedPrimFaces.
        val flexPrim = mirroredPrim.copy(flexible = flex)
        val flexPickFaces = session.pickingSupport.cpuFacesForPick(flexPrim, distance = 4f)!!
        val flexRenderedFaces = buildOfflineStudioUnprojectedPrimFaces(
            obj = flexPrim,
            worldRot = Quat.IDENTITY,
            peekEditableMesh = { id -> if (id == flexPrim.localId) extruded else null },
        )
        assertEquals(flexRenderedFaces.size, flexPickFaces.size)
        for (i in flexRenderedFaces.indices) {
            for (k in flexRenderedFaces[i].positions.indices) {
                assertEquals(flexRenderedFaces[i].positions[k], flexPickFaces[i].positions[k], 1e-5f)
            }
        }
    }
}
