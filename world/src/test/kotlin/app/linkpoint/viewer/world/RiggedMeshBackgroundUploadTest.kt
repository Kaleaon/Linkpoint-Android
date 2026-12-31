package app.linkpoint.viewer.world

import app.linkpoint.core.env.AvatarLoadingSilhouetteMode
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class RiggedMeshBackgroundUploadTest {

    private class FakeGpuFace(
        val faceIndex: Int,
        val bytes: Long = 2048L,
    ) {
        var destroyCount: Int = 0
            private set

        fun destroy() {
            destroyCount++
        }
    }

    private fun riggedTriangleFace(
        faceIndex: Int = 0,
        j0: Int = 3,
        j1: Int = 11,
        j2: Int = 27,
        zeroWeights: Boolean = false,
    ): MeshFace = MeshFace(
        faceIndex = faceIndex,
        positions = floatArrayOf(
            0f, 0f, 0f,
            1f, 0f, 0f,
            0f, 1f, 0f,
        ),
        normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        ),
        uvs = floatArrayOf(
            0f,
            0f,
            1f,
            0f,
            0f,
            1f,
        ),
        indices = intArrayOf(0, 1, 2),
        skinJoints = intArrayOf(
            j0, j1, 0, 0,
            j1, j2, 0, 0,
            j2, j0, 0, 0,
        ),
        skinWeights = if (zeroWeights) {
            FloatArray(12) { 0f }
        } else {
            floatArrayOf(
                0.7f, 0.3f, 0f, 0f,
                0.6f, 0.4f, 0f, 0f,
                0.5f, 0.5f, 0f, 0f,
            )
        },
    )

    private fun fakeSkin(jointCount: Int): LlMesh.MeshSkin {
        val names = List(jointCount) { idx -> "joint_$idx" }
        val bindShape = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }
        val invBind = List(jointCount) { bindShape.copyOf() }
        return LlMesh.MeshSkin(
            jointNames = names,
            bindShape = bindShape,
            inverseBind = invBind,
            altInverseBind = null,
            pelvisOffset = null,
        )
    }

    @Test
    fun `BackgroundGeometryWorker compacts optimizes and packs RiggedMesh off-thread with metadata`() {
        val callerThread = Thread.currentThread().name
        val workerThreadRef = AtomicReference<String?>(null)
        val worker = BackgroundGeometryWorker(
            threadName = "test-rigged-pack-worker",
            riggedFacePacker = { face, maxBoneIndex, tScratch, bScratch, layout ->
                workerThreadRef.set(Thread.currentThread().name)
                Geometry.packRiggedFace(
                    f = face,
                    maxBoneIndex = maxBoneIndex,
                    tangentScratch = tScratch,
                    bitangentScratch = bScratch,
                    vertexLayout = layout,
                    optimizeCache = false,
                )
            },
        )
        try {
            val faces = listOf(riggedTriangleFace(faceIndex = 0, j0 = 3, j1 = 11, j2 = 27))
            val skinJointCount = 40
            val rawBounds = MeshSkinner.computeJointBounds(faces, skinJointCount)
            assertNotNull(rawBounds)

            val key = SharedGeometryKey.RiggedMesh(
                assetId = UUID.randomUUID(),
                lod = "high_lod",
                maxBoneIndex = skinJointCount - 1,
                maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                meshLevelCompacted = true,
            )
            assertTrue(
                worker.enqueue(
                    key = key,
                    spec = GeometryBuildSpec.RiggedMesh(
                        rawFaces = faces,
                        skinJointCount = skinJointCount,
                        maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES,
                        compactJoints = true,
                        jointBounds = rawBounds,
                    ),
                    distanceSq = 16f,
                    localId = 101L,
                    includeCpuFaces = false,
                ),
            )
            assertTrue("Worker should finish rigged build", worker.awaitIdleForTest(5_000L))
            assertEquals("test-rigged-pack-worker", workerThreadRef.get())
            assertTrue("Rigged packing must not run on caller thread", workerThreadRef.get() != callerThread)

            val ready = worker.pollReady()
            assertNotNull(ready)
            assertEquals(key, ready!!.key)
            assertTrue("Compacted rigged mesh must set meshLevelCompacted=true", ready.meshLevelCompacted)
            assertEquals(3, ready.boneCount)
            assertArrayEquals(intArrayOf(3, 11, 27), ready.activeJointIndices)
            assertNotNull("Remapped jointBounds must be populated", ready.jointBounds)
            assertArrayEquals(intArrayOf(0, 1, 2), ready.jointBounds!!.activeJointIndices)
            assertNull("cpuFaces should not be retained when includeCpuFaces=false", ready.cpuFaces)
            assertEquals(1, ready.packedFaces.size)
            assertTrue(ready.packedFaces[0].isGpuSkinned)
            assertNotNull(ready.packedFaces[0].skinBuffer)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `BackgroundGeometryWorker falls back to uncompacted rigged metadata and preserves metadata on priority upgrade`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-fallback")
        try {
            // 1. Uncompacted fallback when compactMeshJoints returns null (zero weights) and skinJointCount <= maxBones.
            val zeroWeightFaces = listOf(riggedTriangleFace(zeroWeights = true))
            val rawBounds = MeshSkinner.computeJointBounds(zeroWeightFaces, 12)
            val fallbackKey = SharedGeometryKey.RiggedMesh(
                assetId = UUID.randomUUID(),
                lod = "medium_lod",
                maxBoneIndex = 11,
                maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                meshLevelCompacted = true,
            )
            assertTrue(
                worker.enqueue(
                    key = fallbackKey,
                    spec = GeometryBuildSpec.RiggedMesh(
                        rawFaces = zeroWeightFaces,
                        skinJointCount = 12,
                        maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES,
                        compactJoints = true,
                        jointBounds = rawBounds,
                    ),
                    distanceSq = 25f,
                    localId = 10L,
                ),
            )
            assertTrue(worker.awaitIdleForTest(5_000L))
            val fallbackReady = worker.pollReady()!!
            assertFalse("Fallback rigged mesh must report meshLevelCompacted=false", fallbackReady.meshLevelCompacted)
            assertNull(fallbackReady.activeJointIndices)
            assertEquals(12, fallbackReady.boneCount)
            assertSame(rawBounds, fallbackReady.jointBounds)

            // 2. Priority upgrade on an already-ready compacted RiggedMesh preserves rigged metadata.
            val faces = listOf(riggedTriangleFace(j0 = 2, j1 = 9, j2 = 15))
            val bounds = MeshSkinner.computeJointBounds(faces, 24)
            val compactedKey = SharedGeometryKey.RiggedMesh(
                assetId = UUID.randomUUID(),
                lod = "high_lod",
                maxBoneIndex = 23,
                maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                meshLevelCompacted = true,
            )
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = faces,
                skinJointCount = 24,
                maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES,
                compactJoints = true,
                jointBounds = bounds,
            )
            assertTrue(worker.enqueue(compactedKey, spec, distanceSq = 100f, localId = 20L))
            assertTrue(worker.awaitIdleForTest(5_000L))

            // Closer avatar requests the same ready key; distanceSq upgrades without losing rigged metadata.
            assertFalse(worker.enqueue(compactedKey, spec, distanceSq = 4f, localId = 21L))
            val upgraded = worker.pollReady()!!
            assertEquals(4f, upgraded.distanceSq, 0f)
            assertTrue(upgraded.meshLevelCompacted)
            assertEquals(3, upgraded.boneCount)
            assertArrayEquals(intArrayOf(2, 9, 15), upgraded.activeJointIndices)
            assertNotNull(upgraded.jointBounds)
            assertArrayEquals(intArrayOf(0, 1, 2), upgraded.jointBounds!!.activeJointIndices)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `drainReadyWithinBudget enforces uploadTimeBudgetNs and maxCreatePerSync across static and rigged entries`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-budget")
        try {
            val riggedA = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 15, 255, meshLevelCompacted = true)
            val staticB = SharedGeometryKey.Prim(PrimParams(), mirrorMask = 0, detail = 8)
            val riggedC = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 15, 255, meshLevelCompacted = true)

            val riggedSpec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedTriangleFace()),
                skinJointCount = 16,
                maxBones = 255,
                compactJoints = true,
            )
            val primSpec = GeometryBuildSpec.Prim(PrimParams(), mirrorMask = 0, detail = 8, scale = Vec3(1f, 1f, 1f), textures = null)

            assertTrue(worker.enqueue(riggedC, riggedSpec, distanceSq = 100f, localId = 3L))
            assertTrue(worker.enqueue(staticB, primSpec, distanceSq = 25f, localId = 2L))
            assertTrue(worker.enqueue(riggedA, riggedSpec, distanceSq = 4f, localId = 1L))
            assertTrue(worker.awaitIdleForTest(5_000L))

            var clockNs = 10_000L
            val drainedOrder = mutableListOf<SharedGeometryKey>()
            val firstDrain = worker.drainReadyWithinBudget(
                uploadTimeBudgetNs = 1_000L,
                maxEntries = 2,
                nanoTimeProvider = { clockNs },
            ) { ready ->
                drainedOrder += ready.key
                clockNs += 600L
            }

            assertEquals(2, firstDrain.uploadedCount)
            assertTrue(firstDrain.hasMoreReady)
            assertEquals(listOf<SharedGeometryKey>(riggedA, staticB), drainedOrder)

            val secondDrain = worker.drainReadyWithinBudget(
                uploadTimeBudgetNs = 1_000L,
                maxEntries = 2,
                nanoTimeProvider = { clockNs },
            ) { ready ->
                drainedOrder += ready.key
                clockNs += 600L
            }
            assertEquals(1, secondDrain.uploadedCount)
            assertFalse(secondDrain.hasMoreReady)
            assertEquals(listOf<SharedGeometryKey>(riggedA, staticB, riggedC), drainedOrder)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `installReadyRiggedMeshEntry pins to sharedPool populates caches and clears metadata on eviction`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-install")
        val pool = SharedRenderResourcePool()
        try {
            val activeJointsMap = HashMap<RiggedMeshCacheKey, IntArray>()
            val jointBoundsMap = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
            val cache = BoundedGpuGeometryCache<RiggedMeshCacheKey, FakeGpuFace>(
                maxEntries = 1,
                maxEstimatedBytes = 64L * 1024L,
                onEvictKey = { k ->
                    val _ = activeJointsMap.remove(k)
                    val _ = jointBoundsMap.remove(k)
                },
                estimateFaceBytes = FakeGpuFace::bytes,
            )

            val faces = listOf(riggedTriangleFace(j0 = 4, j1 = 8, j2 = 12))
            val rawBounds = MeshSkinner.computeJointBounds(faces, 30)!!
            val key1 = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 29, 255, meshLevelCompacted = true)
            val key2 = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 29, 255, meshLevelCompacted = true)
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = faces,
                skinJointCount = 30,
                maxBones = 255,
                compactJoints = true,
                jointBounds = rawBounds,
            )

            pool.beginBackendSwapPin()
            assertTrue(worker.enqueue(key1, spec, distanceSq = 4f, localId = 1L, includeCpuFaces = pool.isBackendSwapPinned))
            assertTrue(worker.enqueue(key2, spec, distanceSq = 9f, localId = 2L, includeCpuFaces = false))
            assertTrue(worker.awaitIdleForTest(5_000L))

            val ready1 = worker.pollReady()!!
            pinReadyGeometryToSharedPoolIfNeeded(pool, ready1)
            installReadyRiggedMeshEntry(
                key = key1,
                ready = ready1,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
            ) { packed -> packed.map { FakeGpuFace(it.faceIndex) } }

            val pinnedEntry = pool.getGeometry(key1)
            assertNotNull("Packed rigged mesh must be pinned in sharedPool during backend swap", pinnedEntry)
            assertNotNull(pinnedEntry!!.currentFilamentPacked())

            val cacheKey1 = RiggedMeshCacheKey(key1.assetId, key1.lod, key1.maxBoneIndex, key1.maxBonesLimit, meshLevelCompacted = true)
            val uploaded1 = cache[cacheKey1]
            assertNotNull(uploaded1)
            assertArrayEquals(intArrayOf(4, 8, 12), activeJointsMap[cacheKey1])
            assertNotNull(jointBoundsMap[cacheKey1])

            // Installing key2 evicts key1 (maxEntries = 1) and clears key1's compacted metadata while deferring GPU destroy.
            val ready2 = worker.pollReady()!!
            installReadyRiggedMeshEntry(
                key = key2,
                ready = ready2,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
            ) { packed -> packed.map { FakeGpuFace(it.faceIndex) } }

            assertNull(cache[cacheKey1])
            assertNull("Eviction must clear riggedCompactedActiveJoints", activeJointsMap[cacheKey1])
            assertNull("Eviction must clear riggedCompactedJointBounds", jointBoundsMap[cacheKey1])
            assertEquals(1, cache.pendingRetirementCount)
            assertEquals(0, uploaded1!![0].destroyCount)

            // Deferred retirement destroys evicted face once no longer active.
            val activeSet: Set<FakeGpuFace> = Collections.newSetFromMap(IdentityHashMap())
            assertEquals(1, cache.sweepPending(activeSet) { it.destroy() })
            assertEquals(1, uploaded1[0].destroyCount)
            pool.endBackendSwapPin()
        } finally {
            worker.shutdown()
            pool.shutdown()
        }
    }

    @Test
    fun `resolveOrEnqueueGpuRiggedMesh tracks pendingRiggedAttachmentOwners for reveal coordinator and hits cache without compaction`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-reveal")
        try {
            val activeJointsMap = HashMap<RiggedMeshCacheKey, IntArray>()
            val jointBoundsMap = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
            val cache = BoundedGpuGeometryCache<RiggedMeshCacheKey, FakeGpuFace>(
                maxEntries = 8,
                maxEstimatedBytes = 64L * 1024L,
                onEvictKey = { k ->
                    val _ = activeJointsMap.remove(k)
                    val _ = jointBoundsMap.remove(k)
                },
                estimateFaceBytes = FakeGpuFace::bytes,
            )
            val pendingOwners = HashSet<Long>()
            val revealCoordinator = SharedAvatarRevealCoordinator()
            val followUpSyncCount = AtomicInteger(0)

            val assetId = UUID.randomUUID()
            val lod = "high_lod"
            val avatarLocalId = 500L
            val attachmentLocalId = 501L
            val faces = listOf(riggedTriangleFace(j0 = 1, j1 = 5, j2 = 10))
            val skin = fakeSkin(jointCount = 32)
            val decoded = LlMesh.Decoded(
                lod = lod,
                faces = faces,
                hasSkin = true,
                skin = skin,
            )

            // Frame 1: Cache miss enqueues onto worker, marks owner pending, and requests follow-up sync.
            val missResult = resolveOrEnqueueGpuRiggedMesh(
                assetId = assetId,
                lod = lod,
                decoded = decoded,
                skinJointCount = skin.jointNames.size,
                maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES,
                distanceSq = 9f,
                localId = attachmentLocalId,
                ownerAvatarLocalId = avatarLocalId,
                includeCpuFaces = false,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
                geometryWorker = worker,
                pendingRiggedAttachmentOwners = pendingOwners,
                onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
            )
            assertNull("Cache miss must return null instead of blocking render thread", missResult)
            assertTrue("Owner avatar must be marked pending", avatarLocalId in pendingOwners)
            assertEquals(1, followUpSyncCount.get())

            val loadingSnap = revealCoordinator.updateAvatar(
                avatarLocalId = avatarLocalId,
                nowMs = 1_000L,
                worldPosZ = 25f,
                avatarScaleZ = 1.8f,
                hasPendingBodyTextures = false,
                hasPendingRiggedAttachments = avatarLocalId in pendingOwners,
                isJellyDolled = false,
                mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
            assertEquals(AvatarLoadPhase.LOADING, loadingSnap.phase)
            assertTrue(revealCoordinator.isAttachmentDisplayGated(avatarLocalId))

            // Background worker finishes packing; next frame drains ready geometry into cache.
            assertTrue(worker.awaitIdleForTest(5_000L))
            val drain = worker.drainReadyWithinBudget(uploadTimeBudgetNs = 10_000_000L, maxEntries = 4) { ready ->
                installReadyRiggedMeshEntry(
                    key = ready.key as SharedGeometryKey.RiggedMesh,
                    ready = ready,
                    riggedMeshCache = cache,
                    riggedCompactedActiveJoints = activeJointsMap,
                    riggedCompactedJointBounds = jointBoundsMap,
                ) { packed -> packed.map { FakeGpuFace(it.faceIndex) } }
            }
            assertEquals(1, drain.uploadedCount)

            // Frame 2: Cache hit resolves immediately without running compactMeshJoints or marking owner pending.
            pendingOwners.clear()
            val decodedWithNullSkinArrays = LlMesh.Decoded(
                lod = lod,
                faces = listOf(
                    MeshFace(
                        faceIndex = 0,
                        positions = faces[0].positions,
                        normals = faces[0].normals,
                        uvs = faces[0].uvs,
                        indices = faces[0].indices,
                        skinJoints = null,
                        skinWeights = null,
                    ),
                ),
                hasSkin = true,
                skin = skin,
            )
            val hitResult = resolveOrEnqueueGpuRiggedMesh(
                assetId = assetId,
                lod = lod,
                decoded = decodedWithNullSkinArrays,
                skinJointCount = skin.jointNames.size,
                maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES,
                distanceSq = 9f,
                localId = attachmentLocalId,
                ownerAvatarLocalId = avatarLocalId,
                includeCpuFaces = false,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
                geometryWorker = worker,
                pendingRiggedAttachmentOwners = pendingOwners,
                onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
            )
            assertNotNull("Cache hit must resolve immediately without scanning skin arrays", hitResult)
            assertFalse("Cache hit must not mark owner pending", avatarLocalId in pendingOwners)
            assertEquals(3, hitResult!!.boneCount)
            assertArrayEquals(intArrayOf(1, 5, 10), hitResult.activeJointIndices)
            assertNotNull(hitResult.jointBounds)
            assertEquals(1, followUpSyncCount.get())

            val revealingSnap = revealCoordinator.updateAvatar(
                avatarLocalId = avatarLocalId,
                nowMs = 1_100L,
                worldPosZ = 25f,
                avatarScaleZ = 1.8f,
                hasPendingBodyTextures = false,
                hasPendingRiggedAttachments = avatarLocalId in pendingOwners,
                isJellyDolled = false,
                mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
            assertEquals(AvatarLoadPhase.REVEALING, revealingSnap.phase)
            assertFalse(revealCoordinator.isAttachmentDisplayGated(avatarLocalId))
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `cancelStaleForRemovedObjects cancels queued rigged requests when all requesting attachments leave`() {
        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val worker = BackgroundGeometryWorker(
            threadName = "test-rigged-cancel",
            riggedFacePacker = { face, maxBoneIndex, tScratch, bScratch, layout ->
                if (startedLatch.count > 0) {
                    startedLatch.countDown()
                    val _ = releaseLatch.await(5, TimeUnit.SECONDS)
                }
                Geometry.packRiggedFace(
                    f = face,
                    maxBoneIndex = maxBoneIndex,
                    tangentScratch = tScratch,
                    bitangentScratch = bScratch,
                    vertexLayout = layout,
                    optimizeCache = false,
                )
            },
        )
        try {
            val spec = GeometryBuildSpec.RiggedMesh(
                rawFaces = listOf(riggedTriangleFace()),
                skinJointCount = 20,
                maxBones = 255,
                compactJoints = true,
            )
            val blockerKey = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 19, 255, meshLevelCompacted = true)
            val staleKey = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 19, 255, meshLevelCompacted = true)
            val sharedKey = SharedGeometryKey.RiggedMesh(UUID.randomUUID(), "high_lod", 19, 255, meshLevelCompacted = true)

            assertTrue(worker.enqueue(blockerKey, spec, distanceSq = 1f, localId = 1L))
            assertTrue(startedLatch.await(5, TimeUnit.SECONDS))

            assertTrue(worker.enqueue(staleKey, spec, distanceSq = 4f, localId = 100L))
            assertTrue(worker.enqueue(sharedKey, spec, distanceSq = 9f, localId = 100L))
            assertFalse(worker.enqueue(sharedKey, spec, distanceSq = 9f, localId = 200L))

            // Attachment 100L leaves; staleKey is cancelled while sharedKey stays queued for attachment 200L.
            val cancelled = worker.cancelStaleForRemovedObjects { id -> id != 100L }
            assertEquals(1, cancelled)
            assertEquals(1, worker.stats().queuedCount)

            releaseLatch.countDown()
            assertTrue(worker.awaitIdleForTest(5_000L))

            val drainedKeys = mutableSetOf<SharedGeometryKey>()
            while (true) {
                val ready = worker.pollReady() ?: break
                drainedKeys += ready.key
            }
            assertTrue(blockerKey in drainedKeys)
            assertTrue(sharedKey in drainedKeys)
            assertFalse("Cancelled rigged mesh must not be built", staleKey in drainedKeys)
        } finally {
            releaseLatch.countDown()
            worker.shutdown()
        }
    }

    private fun riggedMultiJointFace(jointCount: Int): MeshFace {
        val vertexCount = jointCount.coerceAtLeast(3)
        val positions = FloatArray(vertexCount * 3) { i -> (i % 3).toFloat() * 0.25f }
        val normals = FloatArray(vertexCount * 3) { i -> if (i % 3 == 2) 1f else 0f }
        val uvs = FloatArray(vertexCount * 2) { 0f }
        val triCount = vertexCount - 2
        val indices = IntArray(triCount * 3)
        for (t in 0 until triCount) {
            indices[t * 3] = 0
            indices[t * 3 + 1] = t + 1
            indices[t * 3 + 2] = t + 2
        }
        val skinJoints = IntArray(vertexCount * 4)
        val skinWeights = FloatArray(vertexCount * 4)
        for (v in 0 until vertexCount) {
            skinJoints[v * 4] = v % jointCount
            skinWeights[v * 4] = 1f
        }
        return MeshFace(
            faceIndex = 0,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = skinJoints,
            skinWeights = skinWeights,
        )
    }

    @Test
    fun `oversized uncompactable rigged mesh reports failure once releases pendingRiggedAttachmentOwners and routes to CPU fallback`() {
        val worker = BackgroundGeometryWorker(threadName = "test-rigged-oversized-fallback")
        try {
            val activeJointsMap = HashMap<RiggedMeshCacheKey, IntArray>()
            val jointBoundsMap = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
            val cache = BoundedGpuGeometryCache<RiggedMeshCacheKey, FakeGpuFace>(
                maxEntries = 8,
                maxEstimatedBytes = 64L * 1024L,
                onEvictKey = { k ->
                    val _ = activeJointsMap.remove(k)
                    val _ = jointBoundsMap.remove(k)
                },
                estimateFaceBytes = FakeGpuFace::bytes,
            )
            val pendingOwners = HashSet<Long>()
            val revealCoordinator = SharedAvatarRevealCoordinator()
            val followUpSyncCount = AtomicInteger(0)
            val cpuFallbackCount = AtomicInteger(0)

            val assetId = UUID.randomUUID()
            val lod = "high_lod"
            val avatarLocalId = 700L
            val attachmentLocalId = 701L
            val maxBones = 4
            val skinJointCount = 6
            val faces = listOf(riggedMultiJointFace(jointCount = skinJointCount))
            val skin = fakeSkin(jointCount = skinJointCount)
            val decoded = LlMesh.Decoded(
                lod = lod,
                faces = faces,
                hasSkin = true,
                skin = skin,
            )

            assertFalse(hasFailedGpuRiggedMesh(assetId, lod, skinJointCount, maxBones, worker))

            // Frame 1: Cache miss enqueues onto worker and holds pendingRiggedAttachmentOwners.
            val firstAttempt = resolveOrEnqueueGpuRiggedMesh(
                assetId = assetId,
                lod = lod,
                decoded = decoded,
                skinJointCount = skinJointCount,
                maxBones = maxBones,
                distanceSq = 9f,
                localId = attachmentLocalId,
                ownerAvatarLocalId = avatarLocalId,
                includeCpuFaces = false,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
                geometryWorker = worker,
                pendingRiggedAttachmentOwners = pendingOwners,
                onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
                onGpuSkinningFailed = { cpuFallbackCount.incrementAndGet() },
            )
            assertNull(firstAttempt)
            assertTrue(avatarLocalId in pendingOwners)
            assertEquals(1, followUpSyncCount.get())
            assertEquals(0, cpuFallbackCount.get())

            val loadingSnap = revealCoordinator.updateAvatar(
                avatarLocalId = avatarLocalId,
                nowMs = 1_000L,
                worldPosZ = 25f,
                avatarScaleZ = 1.8f,
                hasPendingBodyTextures = false,
                hasPendingRiggedAttachments = avatarLocalId in pendingOwners,
                isJellyDolled = false,
                mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
            assertEquals(AvatarLoadPhase.LOADING, loadingSnap.phase)
            assertTrue(revealCoordinator.isAttachmentDisplayGated(avatarLocalId))

            // Worker fails to compact 6 active joints into maxBones=4 and publishes failure once.
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertNull(worker.pollReady())
            assertTrue(worker.hasPendingRiggedMeshFailures())
            val expectedKey = gpuRiggedMeshSharedKey(assetId, lod, skinJointCount, maxBones)
            assertEquals(listOf(expectedKey), worker.drainFailedRiggedMeshes())
            assertFalse(worker.hasPendingRiggedMeshFailures())
            assertTrue(hasFailedGpuRiggedMesh(assetId, lod, skinJointCount, maxBones, worker))

            // Frame 2: Failed key stops re-enqueueing, releases pendingRiggedAttachmentOwners, and signals CPU fallback.
            pendingOwners.clear()
            val secondAttempt = resolveOrEnqueueGpuRiggedMesh(
                assetId = assetId,
                lod = lod,
                decoded = decoded,
                skinJointCount = skinJointCount,
                maxBones = maxBones,
                distanceSq = 9f,
                localId = attachmentLocalId,
                ownerAvatarLocalId = avatarLocalId,
                includeCpuFaces = false,
                riggedMeshCache = cache,
                riggedCompactedActiveJoints = activeJointsMap,
                riggedCompactedJointBounds = jointBoundsMap,
                geometryWorker = worker,
                pendingRiggedAttachmentOwners = pendingOwners,
                onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
                onGpuSkinningFailed = { cpuFallbackCount.incrementAndGet() },
            )
            assertNull(secondAttempt)
            assertFalse("Failed rigged mesh must not hold pendingRiggedAttachmentOwners", avatarLocalId in pendingOwners)
            assertEquals("Failed rigged mesh must not spin follow-up syncs", 1, followUpSyncCount.get())
            assertEquals("Failed rigged mesh must signal CPU fallback", 1, cpuFallbackCount.get())
            assertFalse("Failed rigged mesh must not re-enqueue onto worker", worker.hasPendingWork())

            val revealingSnap = revealCoordinator.updateAvatar(
                avatarLocalId = avatarLocalId,
                nowMs = 1_100L,
                worldPosZ = 25f,
                avatarScaleZ = 1.8f,
                hasPendingBodyTextures = false,
                hasPendingRiggedAttachments = avatarLocalId in pendingOwners,
                isJellyDolled = false,
                mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            )
            assertEquals(AvatarLoadPhase.REVEALING, revealingSnap.phase)
            assertFalse(revealCoordinator.isAttachmentDisplayGated(avatarLocalId))
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `rigged mesh packing failure reports failure once and falls back to CPU skinning without re-enqueueing`() {
        val packAttempts = AtomicInteger(0)
        val worker = BackgroundGeometryWorker(
            threadName = "test-rigged-pack-fallback",
            riggedFacePacker = { _, _, _, _, _ ->
                packAttempts.incrementAndGet()
                throw IllegalStateException("simulated GPU rigged pack error")
            },
        )
        try {
            val activeJointsMap = HashMap<RiggedMeshCacheKey, IntArray>()
            val jointBoundsMap = HashMap<RiggedMeshCacheKey, MeshSkinner.JointBounds>()
            val cache = BoundedGpuGeometryCache<RiggedMeshCacheKey, FakeGpuFace>(
                maxEntries = 8,
                maxEstimatedBytes = 64L * 1024L,
                onEvictKey = { k ->
                    val _ = activeJointsMap.remove(k)
                    val _ = jointBoundsMap.remove(k)
                },
                estimateFaceBytes = FakeGpuFace::bytes,
            )
            val pendingOwners = HashSet<Long>()
            val followUpSyncCount = AtomicInteger(0)
            val cpuFallbackCount = AtomicInteger(0)

            val assetId = UUID.randomUUID()
            val lod = "high_lod"
            val avatarLocalId = 800L
            val attachmentLocalId = 801L
            val maxBones = SharedBoneStagingBuffer.MAX_GPU_BONES
            val faces = listOf(riggedTriangleFace(j0 = 1, j1 = 2, j2 = 3))
            val skin = fakeSkin(jointCount = 16)
            val decoded = LlMesh.Decoded(
                lod = lod,
                faces = faces,
                hasSkin = true,
                skin = skin,
            )

            assertNull(
                resolveOrEnqueueGpuRiggedMesh(
                    assetId = assetId,
                    lod = lod,
                    decoded = decoded,
                    skinJointCount = skin.jointNames.size,
                    maxBones = maxBones,
                    distanceSq = 4f,
                    localId = attachmentLocalId,
                    ownerAvatarLocalId = avatarLocalId,
                    includeCpuFaces = false,
                    riggedMeshCache = cache,
                    riggedCompactedActiveJoints = activeJointsMap,
                    riggedCompactedJointBounds = jointBoundsMap,
                    geometryWorker = worker,
                    pendingRiggedAttachmentOwners = pendingOwners,
                    onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
                    onGpuSkinningFailed = { cpuFallbackCount.incrementAndGet() },
                ),
            )
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertEquals(1, packAttempts.get())
            assertEquals(1, worker.drainFailedRiggedMeshes().size)
            assertTrue(hasFailedGpuRiggedMesh(assetId, lod, skin.jointNames.size, maxBones, worker))

            pendingOwners.clear()
            assertNull(
                resolveOrEnqueueGpuRiggedMesh(
                    assetId = assetId,
                    lod = lod,
                    decoded = decoded,
                    skinJointCount = skin.jointNames.size,
                    maxBones = maxBones,
                    distanceSq = 4f,
                    localId = attachmentLocalId,
                    ownerAvatarLocalId = avatarLocalId,
                    includeCpuFaces = false,
                    riggedMeshCache = cache,
                    riggedCompactedActiveJoints = activeJointsMap,
                    riggedCompactedJointBounds = jointBoundsMap,
                    geometryWorker = worker,
                    pendingRiggedAttachmentOwners = pendingOwners,
                    onRequestFollowUpSync = { followUpSyncCount.incrementAndGet() },
                    onGpuSkinningFailed = { cpuFallbackCount.incrementAndGet() },
                ),
            )
            assertTrue(worker.awaitIdleForTest(5_000L))
            assertEquals("Packer must not be invoked again for failed key", 1, packAttempts.get())
            assertFalse(avatarLocalId in pendingOwners)
            assertEquals(1, followUpSyncCount.get())
            assertEquals(1, cpuFallbackCount.get())
        } finally {
            worker.shutdown()
        }
    }
}
