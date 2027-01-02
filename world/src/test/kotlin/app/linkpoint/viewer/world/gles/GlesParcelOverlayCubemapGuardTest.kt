package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.parcel.ParcelOverlayGrid
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM regression tests for gating OpenGL ES pass 5b (`parcelOverlayRenderer.syncAndDraw`)
 * during 360-degree cubemap face captures without clearing cached GPU overlay buffers.
 */
class GlesParcelOverlayCubemapGuardTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shouldRenderGlesWorldOverlaysAllowsNormalFramesAndSkipsCubemapFaces() {
        assertTrue(
            "Normal viewport frames (cubemapPoseOverride == null) must run world overlay passes",
            shouldRenderGlesWorldOverlays(cubemapPoseOverride = null),
        )

        val cubemapFacePose = CameraPose(
            eye = Vec3(128f, 128f, 30f),
            center = Vec3(129f, 128f, 30f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 90f,
        )
        assertFalse(
            "Cubemap face captures (cubemapPoseOverride != null) must skip world overlay passes",
            shouldRenderGlesWorldOverlays(cubemapPoseOverride = cubemapFacePose),
        )
    }

    @Test
    fun cubemapFaceSkipPreservesCachedParcelOverlayGpuLayersWithoutDeletingBuffers() {
        val deletedBatches = mutableListOf<IntArray>()
        val renderer = GlesParcelOverlayRenderer(
            deleteGlBuffers = { handles -> deletedBatches += handles.copyOf() },
        )
        val cachedKey = GlesParcelOverlayRenderer.CacheKey(
            overlayVersion = 7,
            terrainVersion = 11,
            showPropertyLines = true,
            showLandOwners = true,
            banLineMode = BanLineMode.ON_PROXIMITY,
            avatarCellX = 32,
            avatarCellY = 32,
        )
        renderer.seedUploadedLayerForTest(vbo = 101, ibo = 201, indexCount = 36, gpuBytes = 4_096L, key = cachedKey)
        renderer.seedUploadedLayerForTest(vbo = 102, ibo = 202, indexCount = 24, gpuBytes = 2_048L, key = cachedKey)

        val cubemapPose = CameraPose(
            eye = Vec3(128f, 128f, 30f),
            center = Vec3(128f, 129f, 30f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 90f,
        )
        var syncInvocations = 0

        if (shouldRenderGlesWorldOverlays(cubemapPose)) {
            syncInvocations++
            renderer.syncAndDraw(
                program = null,
                viewProj = FloatArray(16),
                whiteTextureId = 1,
                overlay = ParcelOverlayGrid(),
                heightmap = Heightmap(),
                showPropertyLines = true,
                showLandOwners = true,
                banLineMode = BanLineMode.ON_PROXIMITY,
                avatarPos = Vec3(128f, 128f, 30f),
                linearOutput = false,
            )
        }

        assertEquals(0, syncInvocations)
        assertTrue("Skipping pass 5b during cubemap capture must not delete GL buffers", deletedBatches.isEmpty())
        assertEquals(2, renderer.uploadedLayerCount)
        assertEquals(6_144L, renderer.estimatedGeometryBytes)
        assertEquals(cachedKey, renderer.cachedKey)

        // When cubemapPoseOverride returns to null, normal rendering resumes pass 5b.
        if (shouldRenderGlesWorldOverlays(cubemapPoseOverride = null)) {
            syncInvocations++
        }
        assertEquals(1, syncInvocations)
    }

    @Test
    fun disablingTogglesInSyncAndDrawWouldClearGpuLayersConfirmingSkipIsRequired() {
        val deletedBatches = mutableListOf<IntArray>()
        val renderer = GlesParcelOverlayRenderer(
            deleteGlBuffers = { handles -> deletedBatches += handles.copyOf() },
        )
        val cachedKey = GlesParcelOverlayRenderer.CacheKey(
            overlayVersion = 2,
            terrainVersion = 3,
            showPropertyLines = true,
            showLandOwners = false,
            banLineMode = BanLineMode.HIDE,
            avatarCellX = -1,
            avatarCellY = -1,
        )
        renderer.seedUploadedLayerForTest(vbo = 51, ibo = 61, indexCount = 18, gpuBytes = 1_024L, key = cachedKey)

        val stubProgram = GlesProgram(
            id = GlesShaderProgramId.PARTICLE,
            handle = 1,
            glslVersionLabel = "100",
            maxBones = 0,
        )
        renderer.syncAndDraw(
            program = stubProgram,
            viewProj = FloatArray(16),
            whiteTextureId = 1,
            overlay = ParcelOverlayGrid(),
            heightmap = Heightmap(),
            showPropertyLines = false,
            showLandOwners = false,
            banLineMode = BanLineMode.HIDE,
            avatarPos = null,
            linearOutput = false,
        )

        assertEquals(1, deletedBatches.size)
        assertArrayEquals(intArrayOf(51, 61), deletedBatches.single())
        assertEquals(0, renderer.uploadedLayerCount)
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertNull(renderer.cachedKey)
    }
}
