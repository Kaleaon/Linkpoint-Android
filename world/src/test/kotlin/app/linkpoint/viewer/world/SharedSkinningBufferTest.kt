package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral unit tests for shared Filament [SkinningBuffer] allocation on [Drawn],
 * single-upload matrix-mode palette writes in [AvatarRenderer], and entity-before-buffer teardown
 * ordering in [WorldRenderOptimization.SplitRenderableLifecycle].
 */
class SharedSkinningBufferTest {

    @Test
    fun drawnDeclaresSharedSkinningBufferField() {
        val field = Drawn::class.java.getDeclaredField("skinningBuffer")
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

    @Test
    fun packedAtlasBatches25RiggedAttachmentsIntoSingleSlabUploadPerPoseTick() {
        val coordinator = SharedAvatarPoseCoordinator()
        val pose = AvatarRig.computePose(1.85f)
        val avatarId = 700L

        var nextBufferId = 1
        data class FakeSlabBuffer(val id: Int, val capacity: Int)
        data class UploadRecord(val bufferId: Int, val boneCount: Int, val offset: Int, val floats: FloatArray)
        val uploads = mutableListOf<UploadRecord>()
        val destroyedBuffers = mutableListOf<Int>()

        val atlas = AvatarSkinningAtlas<FakeSlabBuffer>(
            createBuffer = { cap -> FakeSlabBuffer(nextBufferId++, cap) },
            destroyBuffer = { buf -> destroyedBuffers += buf.id },
            uploadMatrices = { buf, data, count, offset ->
                uploads += UploadRecord(
                    bufferId = buf.id,
                    boneCount = count,
                    offset = offset,
                    floats = readFloats(data, count * SharedBoneStagingBuffer.FLOATS_PER_BONE),
                )
            },
        )

        // 25 distinct rigged attachments (30 bones each = 750 bones total < 2048 max slab).
        val handles = (0 until 25).map { idx ->
            val skin = syntheticFittedMeshSkin(
                scaleX = 1.05f + idx * 0.02f,
                scaleY = 0.85f,
                scaleZ = 1.12f,
                jointCount = 30,
            )
            atlas.acquire(avatarId, skin, activeJointIndices = null, boneCount = 30)
        }

        assertEquals("All 25 attachments must pack into a single per-avatar slab", 1, atlas.slabCountForAvatar(avatarId))
        assertEquals(25, atlas.uniqueSliceCountForAvatar(avatarId))

        // Verify all 25 slices share the same slab buffer and occupy non-overlapping contiguous ranges.
        val sharedBufferId = handles.first().buffer.id
        val occupied = BooleanArray(handles.first().slice.slab.capacity)
        for (h in handles) {
            assertEquals(sharedBufferId, h.buffer.id)
            for (b in h.offset until h.offset + h.boneCount) {
                assertFalse("Slice bone slot $b must not overlap another slice", occupied[b])
                occupied[b] = true
            }
        }

        // Ignore any growth seed uploads; measure steady-state pose tick uploads.
        uploads.clear()
        var flattenCalls = 0
        for (h in handles) {
            atlas.markSliceDirty(h, pose, poseRevision = 1L)
        }
        val flushUploads = atlas.flushDirtySlabs(
            flatten = { skin, p, active, scratch ->
                flattenCalls++
                coordinator.flattenBonePalette(skin, p, active, scratch)
            },
        )

        assertEquals("25 rigged attachments on one avatar must issue exactly 1 batched upload", 1, flushUploads)
        assertEquals(1, uploads.size)
        assertEquals(25, flattenCalls)
        val batch = uploads.single()
        assertEquals(sharedBufferId, batch.bufferId)
        assertEquals(0, batch.offset)
        assertEquals(25 * 30, batch.boneCount)

        // Verify non-uniform Fitted Mesh scaling is preserved verbatim for the last attachment's slice.
        val lastHandle = handles.last()
        val expectedLast = coordinator.flattenBonePalette(lastHandle.slice.key.skin, pose, activeJointIndices = null, out = null)
        val actualLast = batch.floats.copyOfRange(
            lastHandle.offset * SharedBoneStagingBuffer.FLOATS_PER_BONE,
            (lastHandle.offset + lastHandle.boneCount) * SharedBoneStagingBuffer.FLOATS_PER_BONE,
        )
        assertArrayEquals(expectedLast, actualLast, 1e-6f)

        // Release all handles and confirm the slab buffer is destroyed cleanly.
        for (h in handles) atlas.release(h)
        assertEquals(0, atlas.activeSlabCount)
        assertTrue(sharedBufferId in destroyedBuffers)
    }

    @Test
    fun identicalMeshSkinAndActiveJointIndicesShareRefCountedSliceAndFlattenOnce() {
        val coordinator = SharedAvatarPoseCoordinator()
        val pose = AvatarRig.computePose(1.8f)
        val avatarId = 701L

        var createdBuffers = 0
        var destroyedBuffers = 0
        var uploadCount = 0
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { ++createdBuffers },
            destroyBuffer = { destroyedBuffers++ },
            uploadMatrices = { _, _, _, _ -> uploadCount++ },
        )

        val skinA = syntheticFittedMeshSkin(scaleX = 1.25f, scaleY = 0.8f, scaleZ = 1.1f, jointCount = 6)
        // Distinct MeshSkin instance with identical structural contents.
        val skinACopy = syntheticFittedMeshSkin(scaleX = 1.25f, scaleY = 0.8f, scaleZ = 1.1f, jointCount = 6)
        val active = intArrayOf(0, 1, 2)

        val h1 = atlas.acquire(avatarId, skinA, activeJointIndices = active, boneCount = active.size)
        val h2 = atlas.acquire(avatarId, skinA, activeJointIndices = active.copyOf(), boneCount = active.size)
        val h3 = atlas.acquire(avatarId, skinACopy, activeJointIndices = active.copyOf(), boneCount = active.size)

        assertSame("Identical MeshSkin + activeJointIndices must share one Slice instance", h1.slice, h2.slice)
        assertSame("Structurally equal MeshSkin copy must also deduplicate to the same Slice", h1.slice, h3.slice)
        assertEquals(h1.offset, h2.offset)
        assertEquals(h1.offset, h3.offset)
        assertEquals(3, h1.slice.refCount)
        assertEquals(1, atlas.uniqueSliceCountForAvatar(avatarId))

        var flattenCalls = 0
        atlas.markSliceDirty(h1, pose, poseRevision = 5L)
        atlas.markSliceDirty(h2, pose, poseRevision = 5L)
        atlas.markSliceDirty(h3, pose, poseRevision = 5L)
        val flushed = atlas.flushDirtySlabs(
            flatten = { skin, p, activeJoints, scratch ->
                flattenCalls++
                coordinator.flattenBonePalette(skin, p, activeJoints, scratch)
            },
        )
        assertEquals(1, flushed)
        assertEquals("Deduplicated slice must flatten exactly once per pose revision", 1, flattenCalls)
        assertEquals(1, uploadCount)

        // Release 2 of 3 handles: slice and slab must stay alive.
        atlas.release(h1)
        atlas.release(h2)
        assertEquals(1, h3.slice.refCount)
        assertEquals(1, atlas.activeSlabCount)
        assertEquals(0, destroyedBuffers)

        // Release last handle: slice freed and slab destroyed.
        atlas.release(h3)
        assertEquals(0, atlas.activeSlabCount)
        assertEquals(1, destroyedBuffers)
    }

    @Test
    fun slabGrowthRebindsLiveEntitiesBeforeDestroyingOldBufferAndOverflowsToSecondarySlab() {
        val avatarId = 702L
        var nextBufferId = 1
        val events = mutableListOf<String>()

        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { cap ->
                val id = nextBufferId++
                events += "create_buf_${id}_cap_$cap"
                id
            },
            destroyBuffer = { id -> events += "destroy_buf_$id" },
            uploadMatrices = { id, _, count, offset -> events += "upload_buf_${id}_${offset}_$count" },
            initialSlabBones = 256,
            maxSlabBones = 512,
        )

        val h1 = atlas.acquire(avatarId, syntheticFittedMeshSkin(1.1f, 1.0f, 1.0f, 200), null, 200)
        atlas.bind(h1) { newBuf, newOffset ->
            events += "rebind_primary_e1_buf_${newBuf}_off_$newOffset"
            events += "rebind_blend_e2_buf_${newBuf}_off_$newOffset"
        }
        val firstBuf = h1.buffer

        // Acquiring a 200-bone slice triggers slab growth from 256 -> 512.
        events.clear()
        val h2 = atlas.acquire(avatarId, syntheticFittedMeshSkin(1.2f, 1.0f, 1.0f, 200), null, 200)
        val grownBuf = h2.buffer
        assertNotEquals(firstBuf, grownBuf)
        assertEquals(grownBuf, h1.buffer)
        assertEquals(1, atlas.slabCountForAvatar(avatarId))

        val rebindPrimaryIdx = events.indexOf("rebind_primary_e1_buf_${grownBuf}_off_0")
        val rebindBlendIdx = events.indexOf("rebind_blend_e2_buf_${grownBuf}_off_0")
        val destroyOldIdx = events.indexOf("destroy_buf_$firstBuf")
        assertTrue("Primary entity must rebind on slab growth", rebindPrimaryIdx >= 0)
        assertTrue("Split blend entity must rebind on slab growth", rebindBlendIdx >= 0)
        assertTrue("Old slab buffer must be destroyed after growth", destroyOldIdx >= 0)
        assertTrue("Primary rebind must occur strictly before old buffer destroy", rebindPrimaryIdx < destroyOldIdx)
        assertTrue("Blend rebind must occur strictly before old buffer destroy", rebindBlendIdx < destroyOldIdx)

        // Acquiring another 200-bone slice exceeds maxSlabBones (512) and must overflow to a secondary slab.
        val h3 = atlas.acquire(avatarId, syntheticFittedMeshSkin(1.3f, 1.0f, 1.0f, 200), null, 200)
        assertEquals("Exceeding maxSlabBones must overflow to a secondary slab", 2, atlas.slabCountForAvatar(avatarId))
        assertNotEquals(grownBuf, h3.buffer)

        // Flushing dirty slices across both slabs issues 1 upload per slab (2 total).
        val coordinator = SharedAvatarPoseCoordinator()
        val pose = AvatarRig.computePose(1.8f)
        atlas.markSliceDirty(h1, pose, poseRevision = 2L)
        atlas.markSliceDirty(h2, pose, poseRevision = 2L)
        atlas.markSliceDirty(h3, pose, poseRevision = 2L)
        val slabUploads = atlas.flushDirtySlabs(
            flatten = { skin, p, active, scratch -> coordinator.flattenBonePalette(skin, p, active, scratch) },
        )
        assertEquals(2, slabUploads)

        atlas.release(h1)
        atlas.release(h2)
        atlas.release(h3)
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun detachingAttachmentAndAvatarEvictionPreserveEntityBeforeBufferTeardownOrder() {
        val avatarId = 703L
        val events = mutableListOf<String>()
        var nextBufId = 1
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = { id -> events += "destroy_slab_$id" },
            uploadMatrices = { _, _, _, _ -> },
        )

        val h1 = atlas.acquire(avatarId, syntheticFittedMeshSkin(1.1f, 1.0f, 1.0f, 24), null, 24)
        val h2 = atlas.acquire(avatarId, syntheticFittedMeshSkin(1.2f, 1.0f, 1.0f, 24), null, 24)

        // Detach attachment 1: destroys its blend+primary entities; shared slab stays alive for attachment 2.
        WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
            primaryEntity = 10,
            blendEntity = 11,
            destroyEntity = { ent -> events += "destroy_entity_$ent" },
            destroySkinningBuffer = { atlas.release(h1) },
        )
        assertEquals(listOf("destroy_entity_11", "destroy_entity_10"), events)
        assertEquals(1, atlas.activeSlabCount)

        // Detach attachment 2: destroys its entities strictly BEFORE slab buffer destruction.
        WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
            primaryEntity = 20,
            blendEntity = 21,
            destroyEntity = { ent -> events += "destroy_entity_$ent" },
            destroySkinningBuffer = {
                atlas.release(h2)
                // Second release must be an idempotent no-op.
                atlas.release(h2)
            },
        )
        assertEquals(
            listOf(
                "destroy_entity_11",
                "destroy_entity_10",
                "destroy_entity_21",
                "destroy_entity_20",
                "destroy_slab_1",
            ),
            events,
        )
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun frustumCullerSkipsOffScreenSelfAttachmentsWhileSelfPoseStaysLive() {
        val coordinator = SharedAvatarPoseCoordinator()
        val selfId = 801L
        val selfUuid = UUID.randomUUID()
        val selfPos = Vec3(10f, 10f, 22f)
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = selfId,
                fullId = selfUuid,
                pcode = PCode.AVATAR,
                position = selfPos,
                scale = Vec3(0.45f, 0.6f, 1.9f),
            ),
        )

        // Camera positioned at (20, 10, 22) looking along +X (away from self avatar at x=10).
        val awayFrustum = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(20f, 10f, 22f),
                center = Vec3(30f, 10f, 22f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
        )

        // SharedAvatarPoseCoordinator must keep self pose live even when self is outside the frustum.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfUuid,
            frustumCuller = awayFrustum,
        )
        val rev1 = coordinator.stateFor(selfId)!!.poseRevision
        val movedSelfPos = Vec3(selfPos.x, selfPos.y + 0.5f, selfPos.z)
        scene.putForTest(
            SimObject(
                localId = selfId,
                fullId = selfUuid,
                pcode = PCode.AVATAR,
                position = movedSelfPos,
                scale = Vec3(0.45f, 0.6f, 1.9f),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.1f,
            nowNanos = 1_100_000_000L,
            ownAvatarId = selfUuid,
            frustumCuller = awayFrustum,
        )
        val rev2 = coordinator.stateFor(selfId)!!.poseRevision
        assertTrue("Self pose must remain live for camera/IK while off-screen", rev2 > rev1)

        // Off-screen self attachment reskin gate must skip upload when outside frustum.
        val radius = conservativeAvatarCullRadius(1.9f)
        assertFalse(
            "Off-screen self attachments must skip GPU bone upload outside camera frustum",
            shouldReskinRiggedInFrustum(awayFrustum, movedSelfPos.x, movedSelfPos.y, movedSelfPos.z, radius),
        )

        // Turning the camera back to frame self must immediately pass the frustum gate.
        val towardsFrustum = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(20f, 10f, 22f),
                center = movedSelfPos,
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
        )
        assertTrue(
            "Self attachments must reskin immediately upon re-entering camera frustum",
            shouldReskinRiggedInFrustum(towardsFrustum, movedSelfPos.x, movedSelfPos.y, movedSelfPos.z, radius),
        )
        assertTrue(
            "Null frustum culler must safely allow reskinning",
            shouldReskinRiggedInFrustum(null, selfPos.x, selfPos.y, selfPos.z, radius),
        )
    }

    @Test
    fun throttledGpuSkinnedBoundsEvaluatesFirstPoseStaggersSteadyTicksAndResetsOnPoseJump() {
        // First pose always evaluates.
        assertTrue(
            AvatarRenderer.shouldEvaluateGpuSkinnedBounds(
                isRiggedAttachment = true,
                lastBoundsPoseRevision = -1L,
                currentPoseRevision = 1L,
                entityId = 101,
                frameIndex = 1L,
            ),
        )

        // Non-attachment entities (avatar body, Animesh) always evaluate.
        assertTrue(
            AvatarRenderer.shouldEvaluateGpuSkinnedBounds(
                isRiggedAttachment = false,
                lastBoundsPoseRevision = 10L,
                currentPoseRevision = 11L,
                entityId = 101,
                frameIndex = 2L,
            ),
        )

        // Across one full stagger window of steady-state ticks, an attachment evaluates exactly once.
        var evaluatedFrames = 0
        for (frame in 1L..AvatarRenderer.RIGGED_ATTACHMENT_BOUNDS_STAGGER_FRAMES.toLong()) {
            if (AvatarRenderer.shouldEvaluateGpuSkinnedBounds(
                    isRiggedAttachment = true,
                    lastBoundsPoseRevision = frame,
                    currentPoseRevision = frame + 1L,
                    entityId = 101,
                    frameIndex = frame,
                )
            ) {
                evaluatedFrames++
            }
        }
        assertEquals(
            "Steady-state attachment bounds should evaluate once per stagger window",
            1,
            evaluatedFrames,
        )

        // Large pose jump (e.g. frustum re-entry) immediately forces bounds re-evaluation.
        assertTrue(
            AvatarRenderer.shouldEvaluateGpuSkinnedBounds(
                isRiggedAttachment = true,
                lastBoundsPoseRevision = 10L,
                currentPoseRevision = 10L + AvatarRenderer.RIGGED_ATTACHMENT_BOUNDS_MIN_POSE_DELTA,
                entityId = 101,
                frameIndex = 2L,
            ),
        )
    }

    private fun syntheticFittedMeshSkin(
        scaleX: Float,
        scaleY: Float,
        scaleZ: Float,
        jointCount: Int,
    ): LlMesh.MeshSkin {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val scaled = floatArrayOf(
            scaleX, 0f, 0f, 0f,
            0f, scaleY, 0f, 0f,
            0f, 0f, scaleZ, 0f,
            0f, 0f, 0f, 1f,
        )
        val names = List(jointCount) { i ->
            when (i % 3) {
                0 -> "mPelvis"
                1 -> "PELVIS"
                else -> "mTorso"
            }
        }
        val invBind = List(jointCount) { i -> if (i == 1) scaled.copyOf() else identity.copyOf() }
        return LlMesh.MeshSkin(
            jointNames = names,
            bindShape = identity.copyOf(),
            inverseBind = invBind,
            altInverseBind = null,
            pelvisOffset = null,
        )
    }

    private fun readFloats(buf: ByteBuffer, count: Int): FloatArray {
        val dup = buf.duplicate().order(ByteOrder.nativeOrder())
        dup.position(0)
        val out = FloatArray(count)
        dup.asFloatBuffer().get(out)
        return out
    }
}
