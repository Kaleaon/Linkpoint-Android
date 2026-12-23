package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import com.google.android.filament.SkinningBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral unit tests for shared Filament [SkinningBuffer] allocation on [WorldRenderer.Drawn],
 * single-upload matrix-mode palette writes in [AvatarRenderer], and entity-before-buffer teardown
 * ordering in [WorldRenderOptimization.SplitRenderableLifecycle].
 */
class SharedSkinningBufferTest {

    @Test
    fun drawnDeclaresSharedSkinningBufferField() {
        val field = WorldRenderer.Drawn::class.java.getDeclaredField("skinningBuffer")
        assertEquals(SkinningBuffer::class.java, field.type)
    }

    @Test
    fun uploadStagedBonePaletteUploadsOnceForMixedSplitMeshWithSharedSkinningBuffer() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val skin = AvatarBodyMesh.SKIN
        val pose = AvatarRig.computePose(1.85f)
        val boneCount = skin.jointNames.size

        var skinningBufferUploads = 0
        var primaryRenderableUploads = 0
        var blendRenderableUploads = 0
        val modes = mutableListOf<AvatarRenderer.BoneUploadMode>()
        var uploadedByteLimit = -1
        var uploadedFloats: FloatArray? = null

        val uploaded = AvatarRenderer.uploadStagedBonePalette(
            coordinator = coordinator,
            staging = staging,
            skin = skin,
            pose = pose,
            boneCount = boneCount,
            activeJointIndices = null,
            hasSkinningBuffer = true,
            hasPrimaryRenderable = true,
            hasBlendRenderable = true,
            uploadToSkinningBuffer = { buf, count, mode ->
                skinningBufferUploads++
                modes += mode
                assertEquals(boneCount, count)
                assertEquals(0, buf.position())
                uploadedByteLimit = buf.limit()
                uploadedFloats = readFloats(buf, count * SharedBoneStagingBuffer.FLOATS_PER_BONE)
            },
            uploadToPrimaryRenderable = { _, _, _ -> primaryRenderableUploads++ },
            uploadToBlendRenderable = { _, _, _ -> blendRenderableUploads++ },
        )

        assertTrue(uploaded)
        assertEquals("Shared SkinningBuffer must be uploaded exactly once per frame", 1, skinningBufferUploads)
        assertEquals("Per-renderable primary upload must not run when SkinningBuffer is bound", 0, primaryRenderableUploads)
        assertEquals("Per-renderable blend upload must not run when SkinningBuffer is bound", 0, blendRenderableUploads)
        assertEquals(listOf(AvatarRenderer.BoneUploadMode.MATRICES), modes)
        assertEquals(boneCount * SharedBoneStagingBuffer.BYTES_PER_BONE, uploadedByteLimit)
        assertEquals(
            "BoneUploadMode must only expose matrix-mode uploads for Fitted Mesh non-uniform scale fidelity",
            listOf(AvatarRenderer.BoneUploadMode.MATRICES),
            AvatarRenderer.BoneUploadMode.entries,
        )
        assertArrayEquals(
            coordinator.flattenBonePalette(skin, pose, activeJointIndices = null, out = null),
            uploadedFloats!!,
            1e-6f,
        )
    }

    @Test
    fun matrixModeUploadPreservesNonUniformFittedMeshScalingAndCompactionBounds() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val pose = AvatarRig.computePose(1.8f)

        // Synthetic Fitted Mesh skin with non-uniform collision-volume scaling on joint 1.
        val scaleX = 1.35f
        val scaleY = 0.72f
        val scaleZ = 1.18f
        val nonUniformInvBind = floatArrayOf(
            scaleX, 0f, 0f, 0f,
            0f, scaleY, 0f, 0f,
            0f, 0f, scaleZ, 0f,
            0f, 0f, 0f, 1f,
        )
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val skin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis", "PELVIS", "mTorso"),
            bindShape = identity.copyOf(),
            inverseBind = listOf(identity.copyOf(), nonUniformInvBind, identity.copyOf()),
            altInverseBind = null,
            pelvisOffset = null,
        )
        val activeJointIndices = intArrayOf(1) // Compacted to only the non-uniformly scaled joint.

        var stagedMatrix: FloatArray? = null
        var uploadMode: AvatarRenderer.BoneUploadMode? = null
        val uploaded = AvatarRenderer.uploadStagedBonePalette(
            coordinator = coordinator,
            staging = staging,
            skin = skin,
            pose = pose,
            boneCount = activeJointIndices.size,
            activeJointIndices = activeJointIndices,
            hasSkinningBuffer = true,
            hasPrimaryRenderable = true,
            hasBlendRenderable = true,
            uploadToSkinningBuffer = { buf, count, mode ->
                uploadMode = mode
                assertEquals(1, count)
                stagedMatrix = readFloats(buf, 16)
            },
            uploadToPrimaryRenderable = { _, _, _ -> },
            uploadToBlendRenderable = { _, _, _ -> },
        )

        assertTrue(uploaded)
        assertEquals(AvatarRenderer.BoneUploadMode.MATRICES, uploadMode)
        val m = stagedMatrix!!
        // Column vector lengths of the upper-left 3x3 encode axis scales; they must remain distinct (non-uniform).
        val col0Len = kotlin.math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        val col1Len = kotlin.math.sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        val col2Len = kotlin.math.sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
        assertTrue("Non-uniform X/Y scale ratio must be preserved", kotlin.math.abs(col0Len - col1Len) > 0.2f)
        assertTrue("Non-uniform Y/Z scale ratio must be preserved", kotlin.math.abs(col2Len - col1Len) > 0.2f)

        // Bounds checks for 0, negative, and > MAX_GPU_BONES must reject without uploading.
        for (invalidCount in listOf(0, -1, SharedBoneStagingBuffer.MAX_GPU_BONES + 1)) {
            var called = false
            val ok = AvatarRenderer.uploadStagedBonePalette(
                coordinator = coordinator,
                staging = staging,
                skin = skin,
                pose = pose,
                boneCount = invalidCount,
                activeJointIndices = null,
                hasSkinningBuffer = true,
                hasPrimaryRenderable = true,
                hasBlendRenderable = true,
                uploadToSkinningBuffer = { _, _, _ -> called = true },
                uploadToPrimaryRenderable = { _, _, _ -> called = true },
                uploadToBlendRenderable = { _, _, _ -> called = true },
            )
            assertFalse("Invalid boneCount=$invalidCount must be rejected", ok)
            assertFalse("Invalid boneCount=$invalidCount must not invoke upload", called)
        }
    }

    @Test
    fun teardownDestroysBlendAndPrimaryRenderablesBeforeSkinningBuffer() {
        val mixedEvents = mutableListOf<String>()
        WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
            primaryEntity = 10,
            blendEntity = 11,
            destroyEntity = { ent ->
                mixedEvents += "destroy_renderable_$ent"
                mixedEvents += "destroy_entity_$ent"
            },
            destroySkinningBuffer = {
                mixedEvents += "destroy_skinning_buffer"
            },
        )
        assertEquals(
            listOf(
                "destroy_renderable_11",
                "destroy_entity_11",
                "destroy_renderable_10",
                "destroy_entity_10",
                "destroy_skinning_buffer",
            ),
            mixedEvents,
        )

        val unsplitEvents = mutableListOf<String>()
        WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
            primaryEntity = 20,
            blendEntity = 0,
            destroyEntity = { ent ->
                unsplitEvents += "destroy_renderable_$ent"
                unsplitEvents += "destroy_entity_$ent"
            },
            destroySkinningBuffer = {
                unsplitEvents += "destroy_skinning_buffer"
            },
        )
        assertEquals(
            listOf(
                "destroy_renderable_20",
                "destroy_entity_20",
                "destroy_skinning_buffer",
            ),
            unsplitEvents,
        )
    }

    @Test
    fun batchedEvictionDestroysRenderablesBeforeSkinningBuffer() {
        val batch = EntityBatchBuffer()
        val events = mutableListOf<String>()
        batch.add(100)
        batch.add(101)
        batch.flushRemoveAndDestroy(
            removeBatch = { entities -> events += "remove_batch_${entities.joinToString("_")}" },
            destroyEntity = { ent ->
                events += "destroy_renderable_$ent"
                events += "destroy_entity_$ent"
            },
        )
        events += "destroy_skinning_buffer"

        assertEquals(
            listOf(
                "remove_batch_100_101",
                "destroy_renderable_100",
                "destroy_entity_100",
                "destroy_renderable_101",
                "destroy_entity_101",
                "destroy_skinning_buffer",
            ),
            events,
        )
    }

    @Test
    fun splitRenderableRebuildWithSharedSkinningBufferUploadsOnce() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val avatarId = 501L
        val avatarUuid = UUID.randomUUID()
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = avatarId,
                fullId = avatarUuid,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 10f, 22f),
                scale = Vec3(0.45f, 0.6f, 1.9f),
            ),
        )
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = avatarUuid)

        val mixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit_blend"))
        val rebuiltEntities = mutableListOf<Int>()
        var sharedBufferUploadCount = 0
        val primaryEntity = 40
        val hasSharedSkinningBuffer = true

        val result = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
            primaryEntity = primaryEntity,
            currentBlendEntity = 0,
            currentPrimaryFaceIndices = intArrayOf(0, 1),
            currentBlendFaceIndices = IntArray(0),
            plan = mixedPlan,
            hiddenInScene = false,
            createCompanionEntity = { 41 },
            destroyCompanionEntity = {},
            rebuildRenderable = { ent, _, _, _, _ -> rebuiltEntities += ent },
            updatePriorityAndLayer = { _, _, _ -> },
            applyCompanionTransform = {},
            syncSkinningBones = { ent ->
                if (!hasSharedSkinningBuffer || ent == primaryEntity) {
                    val ok = AvatarRenderer.uploadResolvedBonesToEntity(
                        coordinator = coordinator,
                        staging = staging,
                        isGpuSkinned = true,
                        boneCount = AvatarBodyMesh.SKIN.jointNames.size,
                        isSystemAvatar = true,
                        isAnimesh = false,
                        riggedSkin = null,
                        objectLocalId = avatarId,
                        animeshRootLocalId = null,
                        ownerAvatarLocalId = avatarId,
                        fallbackScaleZ = 1.9f,
                    ) { _, _ ->
                        sharedBufferUploadCount++
                    }
                    assertTrue(ok)
                }
            },
        )

        assertTrue(result.rebuilt)
        assertEquals(listOf(40, 41), rebuiltEntities)
        assertEquals("Split rebuild with shared SkinningBuffer must upload bone palette once", 1, sharedBufferUploadCount)
    }

    private fun readFloats(buf: ByteBuffer, count: Int): FloatArray {
        val dup = buf.duplicate().order(ByteOrder.nativeOrder())
        dup.position(0)
        val out = FloatArray(count)
        dup.asFloatBuffer().get(out)
        return out
    }
}
