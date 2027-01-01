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
import org.junit.Assert.assertNull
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

    @Test
    fun resolvePoolKeyRoutesSystemAvatarAttachmentsAndAnimeshIntoIsolatedPools() {
        val avatarId = 900L
        val animeshRootId = 950L
        val animeshChildId = 951L

        val avatarBodyKey = AvatarSkinningAtlas.resolvePoolKey(
            isAvatar = true,
            isRiggedAttachment = false,
            isAnimesh = false,
            objectLocalId = avatarId,
            ownerAvatarLocalId = avatarId,
            animeshRootLocalId = null,
            hasSkin = true,
        )
        val attachmentKey = AvatarSkinningAtlas.resolvePoolKey(
            isAvatar = false,
            isRiggedAttachment = true,
            isAnimesh = false,
            objectLocalId = 905L,
            ownerAvatarLocalId = avatarId,
            animeshRootLocalId = null,
            hasSkin = true,
        )
        assertEquals(AvatarSkinningAtlas.PoolKey(AvatarSkinningAtlas.PoolOwnerKind.AVATAR, avatarId), avatarBodyKey)
        assertEquals("System avatar body and its rigged attachments must share one AVATAR pool key", avatarBodyKey, attachmentKey)

        val worldAnimeshRootKey = AvatarSkinningAtlas.resolvePoolKey(
            isAvatar = false,
            isRiggedAttachment = false,
            isAnimesh = true,
            objectLocalId = animeshRootId,
            ownerAvatarLocalId = null,
            animeshRootLocalId = animeshRootId,
            hasSkin = true,
        )
        val worldAnimeshChildKey = AvatarSkinningAtlas.resolvePoolKey(
            isAvatar = false,
            isRiggedAttachment = false,
            isAnimesh = true,
            objectLocalId = animeshChildId,
            ownerAvatarLocalId = null,
            animeshRootLocalId = animeshRootId,
            hasSkin = true,
        )
        val attachedAnimeshKey = AvatarSkinningAtlas.resolvePoolKey(
            isAvatar = false,
            isRiggedAttachment = false,
            isAnimesh = true,
            objectLocalId = animeshChildId,
            ownerAvatarLocalId = avatarId,
            animeshRootLocalId = animeshRootId,
            hasSkin = true,
        )
        assertEquals(AvatarSkinningAtlas.PoolKey(AvatarSkinningAtlas.PoolOwnerKind.ANIMESH, animeshRootId), worldAnimeshRootKey)
        assertEquals("All parts of an Animesh linkset must share one ANIMESH pool key", worldAnimeshRootKey, worldAnimeshChildKey)
        assertEquals(
            "Attached Animesh must stay in its ANIMESH pool keyed by animeshRootLocalId, never the owner AVATAR pool",
            worldAnimeshRootKey,
            attachedAnimeshKey,
        )
        assertNotEquals(avatarBodyKey, attachedAnimeshKey)

        assertEquals(
            null,
            AvatarSkinningAtlas.resolvePoolKey(
                isAvatar = true,
                isRiggedAttachment = false,
                isAnimesh = false,
                objectLocalId = avatarId,
                ownerAvatarLocalId = avatarId,
                animeshRootLocalId = null,
                hasSkin = false,
            ),
        )
    }

    @Test
    fun typedPoolOwnershipIsolatesAvatarAndAnimeshPoolsEvenOnCollidingIds() {
        val coordinator = SharedAvatarPoseCoordinator()
        val avatarPose = AvatarRig.computePose(1.85f)
        val animeshPose = AvatarRig.computePose(1.55f)
        val sharedNumericId = 710L
        val skin = syntheticFittedMeshSkin(scaleX = 1.2f, scaleY = 0.9f, scaleZ = 1.1f, jointCount = 12)

        var nextBufId = 1
        val uploadedBuffers = mutableListOf<Int>()
        val destroyedBuffers = mutableListOf<Int>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = { id -> destroyedBuffers += id },
            uploadMatrices = { id, _, _, _ -> uploadedBuffers += id },
        )

        val avatarHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = sharedNumericId,
            skin = skin,
            activeJointIndices = null,
            boneCount = 12,
        )
        val animeshHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.ANIMESH,
            ownerLocalId = sharedNumericId,
            skin = skin,
            activeJointIndices = null,
            boneCount = 12,
        )

        assertNotEquals("AVATAR and ANIMESH pools must not share slab buffers", avatarHandle.buffer, animeshHandle.buffer)
        assertTrue("AVATAR and ANIMESH pools must not share deduplicated slices", avatarHandle.slice !== animeshHandle.slice)
        assertEquals(2, atlas.activePoolCount)
        assertEquals(1, atlas.activeAvatarCount)
        assertEquals(1, atlas.activeAnimeshCount)
        assertEquals(2, atlas.activeSlabCount)
        assertEquals(1, atlas.slabCountForAvatar(sharedNumericId))
        assertEquals(1, atlas.slabCountForAnimesh(sharedNumericId))

        // Pose revision 1 on AVATAR must not satisfy or suppress pose revision 1 on ANIMESH.
        atlas.markSliceDirty(avatarHandle, avatarPose, poseRevision = 1L)
        assertEquals(
            1,
            atlas.flushDirtySlabs(flatten = { s, p, active, scratch -> coordinator.flattenBonePalette(s, p, active, scratch) }),
        )
        assertEquals(listOf(avatarHandle.buffer), uploadedBuffers)

        uploadedBuffers.clear()
        atlas.markSliceDirty(animeshHandle, animeshPose, poseRevision = 1L)
        assertEquals(
            1,
            atlas.flushDirtySlabs(flatten = { s, p, active, scratch -> coordinator.flattenBonePalette(s, p, active, scratch) }),
        )
        assertEquals(listOf(animeshHandle.buffer), uploadedBuffers)

        // Releasing AVATAR destroys only its slab; ANIMESH pool stays live.
        atlas.release(avatarHandle)
        assertEquals(listOf(avatarHandle.buffer), destroyedBuffers)
        assertEquals(0, atlas.activeAvatarCount)
        assertEquals(1, atlas.activeAnimeshCount)
        assertEquals(1, atlas.activeSlabCount)

        atlas.release(animeshHandle)
        assertEquals(listOf(avatarHandle.buffer, animeshHandle.buffer), destroyedBuffers)
        assertEquals(0, atlas.activePoolCount)
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun multiPartAnimeshLinksetDeduplicatesSlicesAndStaysIsolatedFromOwnerAvatarPool() {
        val coordinator = SharedAvatarPoseCoordinator()
        val avatarPose = AvatarRig.computePose(1.9f)
        val animeshPose = AvatarRig.computePose(1.6f)
        val ownerAvatarId = 720L
        val animeshRootId = 721L

        var nextBufId = 1
        val uploadedBufferIds = mutableListOf<Int>()
        val destroyedBufferIds = mutableListOf<Int>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = { id -> destroyedBufferIds += id },
            uploadMatrices = { id, _, _, _ -> uploadedBufferIds += id },
        )

        val bodyActiveJoints = AvatarBodyMesh.COMPACTED_MESH.activeJointIndices
        val bodyHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = ownerAvatarId,
            skin = AvatarBodyMesh.SKIN,
            activeJointIndices = bodyActiveJoints,
            boneCount = bodyActiveJoints.size,
        )
        val attachmentHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = ownerAvatarId,
            skin = syntheticFittedMeshSkin(1.1f, 0.9f, 1.05f, 18),
            activeJointIndices = null,
            boneCount = 18,
        )

        val animeshSkinShared = syntheticFittedMeshSkin(1.25f, 0.85f, 1.15f, 15)
        val animeshSkinSharedCopy = syntheticFittedMeshSkin(1.25f, 0.85f, 1.15f, 15)
        val animeshSkinDistinctA = syntheticFittedMeshSkin(1.35f, 0.85f, 1.15f, 15)
        val animeshSkinDistinctB = syntheticFittedMeshSkin(1.45f, 0.85f, 1.15f, 15)

        val animeshPart1 = atlas.acquire(AvatarSkinningAtlas.PoolOwnerKind.ANIMESH, animeshRootId, animeshSkinShared, null, 15)
        val animeshPart2 = atlas.acquire(AvatarSkinningAtlas.PoolOwnerKind.ANIMESH, animeshRootId, animeshSkinSharedCopy, null, 15)
        val animeshPart3 = atlas.acquire(AvatarSkinningAtlas.PoolOwnerKind.ANIMESH, animeshRootId, animeshSkinDistinctA, null, 15)
        val animeshPart4 = atlas.acquire(AvatarSkinningAtlas.PoolOwnerKind.ANIMESH, animeshRootId, animeshSkinDistinctB, null, 15)

        assertEquals(bodyHandle.buffer, attachmentHandle.buffer)
        assertNotEquals(bodyHandle.buffer, animeshPart1.buffer)
        assertSame("Identical Animesh parts in the same linkset must deduplicate to one Slice", animeshPart1.slice, animeshPart2.slice)
        assertEquals(animeshPart1.buffer, animeshPart3.buffer)
        assertEquals(animeshPart1.buffer, animeshPart4.buffer)
        assertEquals(1, atlas.slabCountForAvatar(ownerAvatarId))
        assertEquals(2, atlas.uniqueSliceCountForAvatar(ownerAvatarId))
        assertEquals(1, atlas.slabCountForAnimesh(animeshRootId))
        assertEquals(3, atlas.uniqueSliceCountForAnimesh(animeshRootId))

        var flattenCalls = 0
        atlas.markSliceDirty(bodyHandle, avatarPose, poseRevision = 3L)
        atlas.markSliceDirty(attachmentHandle, avatarPose, poseRevision = 3L)
        atlas.markSliceDirty(animeshPart1, animeshPose, poseRevision = 7L)
        atlas.markSliceDirty(animeshPart2, animeshPose, poseRevision = 7L)
        atlas.markSliceDirty(animeshPart3, animeshPose, poseRevision = 7L)
        atlas.markSliceDirty(animeshPart4, animeshPose, poseRevision = 7L)

        val flushUploads = atlas.flushDirtySlabs(
            flatten = { s, p, active, scratch ->
                flattenCalls++
                coordinator.flattenBonePalette(s, p, active, scratch)
            },
        )
        assertEquals("One AVATAR slab + one ANIMESH slab must flush in 2 total JNI uploads", 2, flushUploads)
        assertEquals("4 Animesh parts (3 unique) + 2 AVATAR slices must flatten 5 times total", 5, flattenCalls)
        assertEquals(setOf(bodyHandle.buffer, animeshPart1.buffer), uploadedBufferIds.toSet())

        // Teardown Animesh parts before avatar body/attachments: entity-before-slice order destroys only the Animesh slab first.
        val teardownEvents = mutableListOf<String>()
        for ((idx, handle) in listOf(animeshPart1, animeshPart2, animeshPart3, animeshPart4).withIndex()) {
            WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
                primaryEntity = 300 + idx * 2,
                blendEntity = 301 + idx * 2,
                destroyEntity = { ent -> teardownEvents += "destroy_entity_$ent" },
                destroySkinningBuffer = { atlas.release(handle) },
            )
        }
        assertEquals(0, atlas.slabCountForAnimesh(animeshRootId))
        assertEquals(1, atlas.slabCountForAvatar(ownerAvatarId))
        assertEquals(listOf(animeshPart1.buffer), destroyedBufferIds)

        atlas.release(bodyHandle)
        atlas.release(attachmentHandle)
        assertEquals(0, atlas.activeSlabCount)
        assertEquals(listOf(animeshPart1.buffer, bodyHandle.buffer), destroyedBufferIds)
    }

    @Test
    fun batchedAvatarBodyAndRiggedAttachmentsCoalesceIntoSingleAvatarSlabFlush() {
        val coordinator = SharedAvatarPoseCoordinator()
        val avatarId = 730L
        val avatarUuid = UUID.randomUUID()
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = avatarId,
                fullId = avatarUuid,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                scale = Vec3(0.45f, 0.6f, 1.85f),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarUuid,
            gpuMorphTargetsSupported = true,
        )
        val state = coordinator.stateFor(avatarId)!!

        var nextBufId = 1
        data class UploadRecord(val bufferId: Int, val boneCount: Int, val offset: Int, val floats: FloatArray)
        val uploads = mutableListOf<UploadRecord>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = {},
            uploadMatrices = { id, data, count, offset ->
                uploads += UploadRecord(
                    bufferId = id,
                    boneCount = count,
                    offset = offset,
                    floats = readFloats(data, count * SharedBoneStagingBuffer.FLOATS_PER_BONE),
                )
            },
        )

        val bodyActiveJoints = AvatarBodyMesh.COMPACTED_MESH.activeJointIndices
        val bodyHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = avatarId,
            skin = AvatarBodyMesh.SKIN,
            activeJointIndices = bodyActiveJoints,
            boneCount = bodyActiveJoints.size,
        )
        val attachmentHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = avatarId,
            skin = syntheticFittedMeshSkin(1.2f, 0.85f, 1.1f, 20),
            activeJointIndices = null,
            boneCount = 20,
        )
        assertEquals(bodyHandle.buffer, attachmentHandle.buffer)
        assertEquals(1, atlas.slabCountForAvatar(avatarId))

        // Immediate upload on initial spawn writes the avatar body slice immediately.
        val initialFlat = atlas.uploadSliceImmediate(
            handle = bodyHandle,
            pose = state.pose,
            poseRevision = state.poseRevision,
        ) { s, p, active, scratch -> coordinator.flattenBonePalette(s, p, active, scratch) }
        assertTrue("Initial spawn immediate upload must flatten avatar body palette", initialFlat != null)
        assertEquals(1, uploads.size)
        assertEquals(bodyHandle.offset, uploads.single().offset)
        assertEquals(bodyHandle.boneCount, uploads.single().boneCount)

        // Advance pose and run a batched frame via syncFilamentAvatarBodyState + rigged attachment.
        uploads.clear()
        val prevPoseRev = state.poseRevision
        val prevMorphRev = state.vertexMorphRevision
        coordinator.updatePoses(
            scene = scene,
            dt = 0.1f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = avatarUuid,
            gpuMorphTargetsSupported = true,
        )
        assertTrue("Pose revision must advance after updatePoses", state.poseRevision > prevPoseRev)

        var appliedPoseRev = prevPoseRev
        val pendingBoundsSlices = HashSet<AvatarSkinningAtlas.Slice<Int>>()
        syncFilamentAvatarBodyState(
            state = state,
            isGpuSkinned = true,
            faceCount = AvatarBodyMesh.FACES.size,
            appliedPoseRevision = appliedPoseRev,
            appliedVertexMorphRevision = prevMorphRev,
            updateGpuMorphWeights = {},
            uploadGpuBonePalette = { pose ->
                atlas.markSliceDirty(bodyHandle, pose, state.poseRevision)
                val _ = pendingBoundsSlices.add(bodyHandle.slice)
            },
            skinCpuBody = { _, _ -> throw AssertionError("GPU-skinned avatar body must not run CPU skinning") },
            onApplied = { poseRev, _, _ -> appliedPoseRev = poseRev },
        )
        atlas.markSliceDirty(attachmentHandle, state.pose, state.poseRevision)
        assertEquals(state.poseRevision, appliedPoseRev)
        assertEquals("Batched frame must defer uploads until flushDirtySlabs", 0, uploads.size)

        var boundsEvaluatedForBody = false
        val flushUploads = atlas.flushDirtySlabs(
            flatten = { s, p, active, scratch -> coordinator.flattenBonePalette(s, p, active, scratch) },
            onSliceFlattened = { slice, _, poseRev ->
                if (pendingBoundsSlices.remove(slice)) {
                    assertEquals(state.poseRevision, poseRev)
                    boundsEvaluatedForBody = true
                }
            },
        )
        assertEquals("Classic avatar body + rigged attachment must coalesce into 1 JNI slab upload", 1, flushUploads)
        assertEquals(1, uploads.size)
        assertTrue("Batched flush must trigger posed bounds evaluation for avatar body slice", boundsEvaluatedForBody)

        val expectedBodyFlat = coordinator.flattenBonePalette(AvatarBodyMesh.SKIN, state.pose, bodyActiveJoints, null)
        val batch = uploads.single()
        val actualBodyFlat = batch.floats.copyOfRange(
            (bodyHandle.offset - batch.offset) * SharedBoneStagingBuffer.FLOATS_PER_BONE,
            (bodyHandle.offset - batch.offset + bodyHandle.boneCount) * SharedBoneStagingBuffer.FLOATS_PER_BONE,
        )
        assertArrayEquals(expectedBodyFlat, actualBodyFlat, 1e-6f)

        atlas.release(bodyHandle)
        atlas.release(attachmentHandle)
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun slabGrowthForSystemAvatarAndAnimeshRebindsPrimaryAndBlendBeforeDestroy() {
        var nextBufId = 1
        val events = mutableListOf<String>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { cap ->
                val id = nextBufId++
                events += "create_${id}_cap_$cap"
                id
            },
            destroyBuffer = { id -> events += "destroy_$id" },
            uploadMatrices = { id, _, count, offset -> events += "upload_${id}_${offset}_$count" },
            initialSlabBones = 256,
            maxSlabBones = 512,
        )

        val animeshRootId = 740L
        val h1 = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.ANIMESH,
            ownerLocalId = animeshRootId,
            skin = syntheticFittedMeshSkin(1.1f, 1.0f, 1.0f, 200),
            activeJointIndices = null,
            boneCount = 200,
        )
        atlas.bind(h1) { newBuf, newOffset ->
            events += "rebind_animesh_primary_${newBuf}_$newOffset"
            events += "rebind_animesh_blend_${newBuf}_$newOffset"
        }
        val oldBuf = h1.buffer
        events.clear()

        val h2 = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.ANIMESH,
            ownerLocalId = animeshRootId,
            skin = syntheticFittedMeshSkin(1.2f, 1.0f, 1.0f, 200),
            activeJointIndices = null,
            boneCount = 200,
        )
        val newBuf = h2.buffer
        assertNotEquals(oldBuf, newBuf)
        assertEquals(newBuf, h1.buffer)
        val seedIdx = events.indexOf("upload_${newBuf}_0_200")
        val primaryIdx = events.indexOf("rebind_animesh_primary_${newBuf}_0")
        val blendIdx = events.indexOf("rebind_animesh_blend_${newBuf}_0")
        val destroyIdx = events.indexOf("destroy_$oldBuf")
        assertTrue("New slab must be seeded before rebind to prevent T-pose flashes", seedIdx in 0 until primaryIdx)
        assertTrue("Primary Animesh entity must rebind before old slab destroy", primaryIdx in 0 until destroyIdx)
        assertTrue("Blend Animesh entity must rebind before old slab destroy", blendIdx in 0 until destroyIdx)

        atlas.release(h1)
        atlas.release(h2)
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun clearCpuOnlyReleasesPoolsAndHandlesWithoutDestroyingBuffers() {
        var nextBufId = 1
        val destroyed = mutableListOf<Int>()
        var uploadCalls = 0
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = { id -> destroyed += id },
            uploadMatrices = { _, _, _, _ -> uploadCalls++ },
        )

        val avatarSkin = syntheticFittedMeshSkin(1.1f, 1.0f, 1.0f, 64)
        val animeshSkin = syntheticFittedMeshSkin(1.2f, 1.0f, 1.0f, 64)
        val avatarHandleA = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = 101L,
            skin = avatarSkin,
            activeJointIndices = null,
            boneCount = 64,
        )
        val avatarHandleB = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = 101L,
            skin = avatarSkin,
            activeJointIndices = null,
            boneCount = 64,
        )
        val animeshHandle = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.ANIMESH,
            ownerLocalId = 202L,
            skin = animeshSkin,
            activeJointIndices = null,
            boneCount = 64,
        )
        atlas.bind(avatarHandleA) { _, _ -> }
        atlas.bind(avatarHandleB) { _, _ -> }
        atlas.bind(animeshHandle) { _, _ -> }
        val pose = AvatarRig.computePose(1.8f)
        atlas.markSliceDirty(avatarHandleA, pose, poseRevision = 1L)
        atlas.markSliceDirty(animeshHandle, pose, poseRevision = 1L)

        assertEquals(2, atlas.activePoolCount)
        assertEquals(1, atlas.activeAvatarCount)
        assertEquals(1, atlas.activeAnimeshCount)
        assertEquals(2, atlas.activeSlabCount)

        atlas.clearCpuOnly()

        assertTrue("clearCpuOnly() must not invoke destroyBuffer on pooled slabs", destroyed.isEmpty())
        assertEquals(0, atlas.activePoolCount)
        assertEquals(0, atlas.activeAvatarCount)
        assertEquals(0, atlas.activeAnimeshCount)
        assertEquals(0, atlas.activeSlabCount)
        assertTrue(avatarHandleA.released)
        assertTrue(avatarHandleB.released)
        assertTrue(animeshHandle.released)
        assertNull(avatarHandleA.onRebind)
        assertNull(avatarHandleB.onRebind)
        assertNull(animeshHandle.onRebind)

        // Subsequent release() calls on stale handles must be safe no-ops without destroying buffers.
        atlas.release(avatarHandleA)
        atlas.release(avatarHandleB)
        atlas.release(animeshHandle)
        assertTrue(destroyed.isEmpty())

        // Subsequent flushDirtySlabs() and repeated clearCpuOnly() calls must be no-ops.
        val flushed = atlas.flushDirtySlabs(
            flatten = { _, _, _, _ -> FloatArray(64 * SharedBoneStagingBuffer.FLOATS_PER_BONE) },
        )
        assertEquals(0, flushed)
        assertEquals(0, uploadCalls)
        atlas.clearCpuOnly()
        assertTrue(destroyed.isEmpty())
    }

    @Test
    fun clearCpuOnlyOnEmptyAtlasIsIdempotentNoOp() {
        val destroyed = mutableListOf<Int>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { 1 },
            destroyBuffer = { id -> destroyed += id },
            uploadMatrices = { _, _, _, _ -> },
        )

        atlas.clearCpuOnly()
        atlas.clearCpuOnly()

        assertTrue(destroyed.isEmpty())
        assertEquals(0, atlas.activePoolCount)
        assertEquals(0, atlas.activeSlabCount)
    }

    @Test
    fun clearDestroysAllActiveSlabBuffers() {
        var nextBufId = 1
        val destroyed = mutableListOf<Int>()
        val atlas = AvatarSkinningAtlas<Int>(
            createBuffer = { nextBufId++ },
            destroyBuffer = { id -> destroyed += id },
            uploadMatrices = { _, _, _, _ -> },
        )

        val h1 = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
            ownerLocalId = 301L,
            skin = syntheticFittedMeshSkin(1.1f, 1.0f, 1.0f, 64),
            activeJointIndices = null,
            boneCount = 64,
        )
        val h2 = atlas.acquire(
            ownerKind = AvatarSkinningAtlas.PoolOwnerKind.ANIMESH,
            ownerLocalId = 302L,
            skin = syntheticFittedMeshSkin(1.2f, 1.0f, 1.0f, 64),
            activeJointIndices = null,
            boneCount = 64,
        )
        val expectedBuffers = setOf(h1.buffer, h2.buffer)

        atlas.clear()

        assertEquals(expectedBuffers, destroyed.toSet())
        assertEquals(2, destroyed.size)
        assertEquals(0, atlas.activePoolCount)
        assertEquals(0, atlas.activeSlabCount)
        assertTrue(h1.released)
        assertTrue(h2.released)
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
