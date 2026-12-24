package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ArSpatialInspectorModelsTest {

    @Test
    fun fromOfflineBuildNormalizesAndGroundsLinksetAtOrigin() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            position = Vec3(10f, 20f, 5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 4f, 1f),
        )
        val child = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            position = Vec3(0f, 0f, 1.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
        )
        scene.putObject(root)
        scene.putObject(child)

        val subject = ArSpatialSubjectAdapter.fromOfflineBuild(
            scene = scene,
            advisoryLandImpact = 7,
            title = "Gazebo Build",
        )

        assertEquals("Gazebo Build", subject.title)
        assertEquals(7, subject.landImpact)
        assertEquals(2, subject.prims.size)
        // Root spans Z [4.5, 5.5], child at world Z=6.5 spans Z [5.5, 7.5] -> total height 3.0m
        assertEquals(2.0f, subject.boundsSizeMeters.x, 1e-3f)
        assertEquals(4.0f, subject.boundsSizeMeters.y, 1e-3f)
        assertEquals(3.0f, subject.boundsSizeMeters.z, 1e-3f)
        // Grounded so minimum Z sits flush at z = 0
        val minZ = subject.prims.minOf { prim -> prim.localPosition.z - prim.scale.z * 0.5f }
        assertEquals(0f, minZ, 1e-3f)
    }

    @Test
    fun fromWorldObjectClonesOnlyTargetLinkset() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1.5f, 1.5f, 1.0f),
        )
        val child = SimObject(
            localId = 2L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            position = Vec3(0f, 0f, 1.0f),
            scale = Vec3(0.5f, 0.5f, 1.0f),
        )
        val unrelated = SimObject(
            localId = 3L,
            fullId = UUID.randomUUID(),
            position = Vec3(140f, 140f, 25f),
            scale = Vec3(5f, 5f, 5f),
        )
        scene.putObject(root)
        scene.putObject(child)
        scene.putObject(unrelated)

        // Picking child should resolve entire root + child linkset, excluding unrelated object.
        val subject = ArSpatialSubjectAdapter.fromWorldObject(
            scene = scene,
            targetObject = child,
            title = "Lantern Post",
            landImpact = 3,
        )

        assertEquals("Lantern Post", subject.title)
        assertEquals(3, subject.landImpact)
        assertEquals(2, subject.prims.size)
        assertTrue(subject.prims.none { it.localId == 3L })
        assertEquals(1.5f, subject.boundsSizeMeters.x, 1e-3f)
        assertEquals(1.5f, subject.boundsSizeMeters.y, 1e-3f)
        assertEquals(2.0f, subject.boundsSizeMeters.z, 1e-3f)
    }

    @Test
    fun fromMeshUploadAndDecodeAllFourLods() {
        val positions = floatArrayOf(
            0f, 0f, 0f,
            2f, 0f, 0f,
            2f, 1f, 0f,
            0f, 1f, 0f,
            0f, 0f, 3f,
            2f, 0f, 3f,
            2f, 1f, 3f,
            0f, 1f, 3f,
        )
        val normals = FloatArray(positions.size) { i -> if (i % 3 == 2) 1f else 0f }
        val uvs = FloatArray(16) { 0.5f }
        val indices = intArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
            0, 1, 5, 0, 5, 4,
            2, 3, 7, 2, 7, 6,
            1, 2, 6, 1, 6, 5,
            3, 0, 4, 3, 4, 7,
        )
        val model = MeshUploadEncoder.ParsedModel(
            name = "TestCrate",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "CrateFace",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                ),
            ),
        )
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)

        val subject = ArSpatialSubjectAdapter.fromMeshUpload(
            title = "Test Crate",
            llMeshBytes = pkg.llMeshBytes,
            boundsSizeMeters = pkg.boundsSize,
            highTriangles = pkg.highTriangles,
            mediumTriangles = pkg.mediumTriangles,
            lowTriangles = pkg.lowTriangles,
            lowestTriangles = pkg.lowestTriangles,
        )

        assertEquals("Test Crate", subject.title)
        assertEquals(2.0f, subject.boundsSizeMeters.x, 1e-2f)
        assertEquals(1.0f, subject.boundsSizeMeters.y, 1e-2f)
        assertEquals(3.0f, subject.boundsSizeMeters.z, 1e-2f)
        assertEquals(pkg.highTriangles, subject.lodTriangleCounts[ArSpatialMeshLod.HIGH])
        assertEquals(pkg.lowestTriangles, subject.lodTriangleCounts[ArSpatialMeshLod.LOWEST])

        // Every LOD tier must decode and normalize cleanly.
        for (lod in ArSpatialMeshLod.entries) {
            val normalized = ArSpatialSubjectAdapter.decodeAndNormalizeMeshLod(subject.llMeshBytes, lod)
            assertNotNull("Expected LOD $lod to decode", normalized)
            assertTrue("Expected faces in LOD $lod", normalized!!.faces.isNotEmpty())
        }
    }

    @Test
    fun reducerHandlesPresetsPinchScaleLodsAndFallbackTransitions() {
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Chair",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.0f),
            landImpact = 4,
        )
        var state = ArSpatialInspectorReducer.initial(subject)
        assertEquals(ArSpatialScalePreset.TABLETOP, state.scalePreset)
        assertEquals(0.125f, state.currentScale, 1e-4f)
        assertEquals("1:8", state.tabletopRatioBadge)
        assertTrue(state.liveLightMatchEnabled)
        assertTrue(state.showBoundsOverlay)
        assertFalse(state.isArMode)
        assertNull(state.fallbackReason)

        // Switch to 1:1 true scale
        state = ArSpatialInspectorReducer.selectScalePreset(state, ArSpatialScalePreset.TRUE_SCALE)
        assertEquals(ArSpatialScalePreset.TRUE_SCALE, state.scalePreset)
        assertEquals(1.0f, state.currentScale, 1e-4f)
        assertEquals("1:1", state.activeScaleRatioBadge)

        // Pinch scale clamps to [0.02x, 2.50x]
        state = ArSpatialInspectorReducer.applyPinchScale(state, 5.0f)
        assertEquals(ArCoreCoordinateBridge.MAX_SUBJECT_SCALE, state.currentScale, 1e-5f)
        state = ArSpatialInspectorReducer.applyPinchScale(state, 0.001f)
        assertEquals(ArCoreCoordinateBridge.MIN_SUBJECT_SCALE, state.currentScale, 1e-5f)

        // Toggle bounds & live light match
        state = ArSpatialInspectorReducer.toggleBoundsOverlay(state)
        assertFalse(state.showBoundsOverlay)
        state = ArSpatialInspectorReducer.toggleLiveLightMatch(state)
        assertFalse(state.liveLightMatchEnabled)

        // Select LOD
        state = ArSpatialInspectorReducer.selectLod(state, ArSpatialMeshLod.LOW)
        assertEquals(ArSpatialMeshLod.LOW, state.selectedLod)

        // Enter AR mode
        state = ArSpatialInspectorReducer.onArModeReady(state)
        assertTrue(state.isArMode)
        assertEquals(ArCoreTrackingStatus.SCANNING_SURFACES, state.arTrackingStatus)
        assertNull(state.fallbackReason)

        // Tracking anchored
        state = ArSpatialInspectorReducer.onTrackingStatusChanged(state, ArCoreTrackingStatus.ANCHORED)
        assertTrue(state.isAnchored)

        // Unsupported ARCore falls back to 3D orbit studio mode
        state = ArSpatialInspectorReducer.onFallbackTo3DStudio(state, ArSpatialFallbackReason.ARCORE_UNSUPPORTED)
        assertFalse(state.isArMode)
        assertEquals(ArSpatialFallbackReason.ARCORE_UNSUPPORTED, state.fallbackReason)
        assertEquals(ArCoreTrackingStatus.INACTIVE, state.arTrackingStatus)
    }
}
