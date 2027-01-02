package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AvatarLoadingSilhouetteMode
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GLES_SCENE_SYNC_INTERVAL_NANOS
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesDynamicDrawnIndex
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPendingTextureIndex
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.computeGlesObjectSignature
import app.linkpoint.viewer.world.gles.resolveLiveGlesSilhouetteUniforms
import app.linkpoint.viewer.world.gles.shouldInvalidateDrawCacheForTextures
import app.linkpoint.viewer.world.gles.shouldRunGlesSceneSync
import app.linkpoint.viewer.world.gles.updateGlesObjectTransform
import app.linkpoint.viewer.world.gles.updateGlesRiggedPoseInPlace
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GlesDynamicPoseCacheTest {
    private fun makeBuffer(
        faceIndex: Int = 0,
        isRigged: Boolean = false,
    ): GlesMeshBuffer = GlesMeshBuffer(
        vbo = faceIndex + 1,
        ibo = faceIndex + 101,
        indexCount = 36,
        indexType = 0x1403, // GL_UNSIGNED_SHORT
        vertexCount = 24,
        faceIndex = faceIndex,
        isRigged = isRigged,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    private fun makeAvatarObject(
        localId: Long,
        pos: Vec3 = Vec3(128f, 128f, 25f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x1000L, localId),
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.45f, 0.6f, 1.8f),
    )

    private fun makeStaticPrim(
        localId: Long,
        pos: Vec3 = Vec3(128f, 130f, 25f),
        flexible: FlexibleParams? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x2000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        flexible = flexible,
    )

    private fun makeGpuSkinnedAvatarDrawn(localId: Long): GlesDrawnObject {
        val skin = AvatarBodyMesh.SKIN
        val faces = AvatarBodyMesh.FACES
        val compacted = faces.map { MeshSkinner.compactFaceJoints(it, skin.jointNames.size, 56)!! }
        val bufs = compacted.map { makeBuffer(faceIndex = it.face.faceIndex, isRigged = true) }
        val activeJoints = compacted.map { it.activeJointIndices }
        val boneCounts = IntArray(bufs.size) { idx -> activeJoints[idx].size }
        return GlesDrawnObject(
            localId = localId,
            signature = 1,
            faces = bufs,
            apps = List(bufs.size) { null },
            ownsFaces = false,
            ownerAvatarLocalId = localId,
            isGpuSkinned = true,
            boneCount = boneCounts.maxOrNull() ?: 0,
            faceActiveJoints = activeJoints,
            faceBoneCounts = boneCounts,
            geometryKind = "AvatarBody",
        )
    }

    private fun makeCpuSkinnedAvatarDrawn(localId: Long): GlesDrawnObject {
        val bufs = AvatarBodyMesh.FACES.map { makeBuffer(faceIndex = it.faceIndex, isRigged = false) }
        return GlesDrawnObject(
            localId = localId,
            signature = 1,
            faces = bufs,
            apps = List(bufs.size) { null },
            ownsFaces = false,
            ownerAvatarLocalId = localId,
            isGpuSkinned = false,
            geometryKind = "AvatarBody",
        )
    }

    private fun buildDrawItemsFor(drawn: Map<Long, GlesDrawnObject>): List<GlesDrawItem<GlesMeshBuffer>> {
        val items = ArrayList<GlesDrawItem<GlesMeshBuffer>>(drawn.size)
        for ((localId, d) in drawn.entries) {
            for (i in d.faces.indices) {
                val buf = d.faces[i]
                val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
                val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
                val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
                items +=
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = 1,
                        colorR = 1f,
                        colorG = 1f,
                        colorB = 1f,
                        colorA = 1f,
                        isRigged = canDrawRigged,
                        boneMatrices = if (canDrawRigged) faceBones else null,
                        boneCount = if (canDrawRigged) faceBoneCount else 0,
                        distSq = (localId % 100L).toFloat(),
                        skeletonGroupKey = if (canDrawRigged) localId else 0L,
                    )
            }
        }
        return items
    }

    @Test
    fun `advancing poseRevision updates GPU and CPU skinned avatars in place without rebuilding draw cache`() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val index = GlesDynamicDrawnIndex()
        val drawn = HashMap<Long, GlesDrawnObject>()

        val gpuAv = makeAvatarObject(localId = 10L)
        val cpuAv = makeAvatarObject(localId = 20L, pos = Vec3(130f, 128f, 25f))
        scene.putForTest(gpuAv)
        scene.putForTest(cpuAv)

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val gpuDrawn = makeGpuSkinnedAvatarDrawn(gpuAv.localId)
        val cpuDrawn = makeCpuSkinnedAvatarDrawn(cpuAv.localId)

        // First allocation returns true so initial build gets valid boneScratch / faceBoneScratch references.
        val initialPose = tracker.poseFor(gpuAv.localId)!!
        assertTrue(
            "Initial GPU boneScratch allocation must report reference change",
            updateGlesRiggedPoseInPlace(
                d = gpuDrawn,
                skin = AvatarBodyMesh.SKIN,
                pose = initialPose,
                rawFaces = AvatarBodyMesh.FACES,
                flattenBonePalette = tracker::flattenBonePalette,
                updateStaticVertices = { _, _ -> },
            ),
        )
        gpuDrawn.appliedPoseRevision = tracker.stateFor(gpuAv.localId)!!.poseRevision
        cpuDrawn.appliedPoseRevision = tracker.stateFor(cpuAv.localId)!!.poseRevision

        drawn[gpuAv.localId] = gpuDrawn
        drawn[cpuAv.localId] = cpuDrawn
        index.register(gpuAv, gpuDrawn)
        index.register(cpuAv, cpuDrawn)

        val drawCache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
        val initialBuckets =
            drawCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        assertEquals(1L, drawCache.rebuildCount)
        assertEquals(0L, drawCache.reuseHits)

        val cachedGpuItem = initialBuckets.opaque.first { it.localId == gpuAv.localId && it.isRigged }
        val cachedBoneArrayRef = cachedGpuItem.boneMatrices!!
        val initialBoneSnapshot = cachedBoneArrayRef.copyOf()

        var cpuVertexUploads = 0
        for (frame in 1..10) {
            // Advance poseRevision with a visibly different walking phase on both avatars.
            val gpuState = tracker.stateFor(gpuAv.localId)!!
            gpuState.pose = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = frame * 0.15f)
            gpuState.poseRevision += 1L

            val cpuState = tracker.stateFor(cpuAv.localId)!!
            cpuState.pose = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = frame * 0.15f)
            cpuState.poseRevision += 1L

            val invalidated =
                GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                    drawn = drawn,
                    animatedDrawnIds = index.animatedDrawnIds,
                    flexDrawnIds = index.flexDrawnIds,
                    scene = scene,
                    avatarTracker = tracker,
                    dt = 0.016f,
                    nowNanos = 1_000_000_000L + frame * 16_000_000L,
                    elapsedSeconds = frame * 0.016f,
                    updateObjectTransform = { _, _, _, _, _, _ -> },
                    updateRiggedPose = { d, skin, pose, rawFaces ->
                        updateGlesRiggedPoseInPlace(
                            d = d,
                            skin = skin,
                            pose = pose,
                            rawFaces = rawFaces,
                            flattenBonePalette = tracker::flattenBonePalette,
                            updateStaticVertices = { _, _ -> cpuVertexUploads++ },
                        )
                    },
                    updateStaticVertices = { _, _ -> cpuVertexUploads++ },
                )

            assertFalse("Steady-state in-place pose update must not invalidate draw cache", invalidated)
            if (invalidated) drawCache.invalidate()

            val buckets =
                drawCache.getOrRebuild(
                    sceneVersion = scene.structuralVersion,
                    glowOn = true,
                    camX = 128f,
                    camY = 120f,
                    camZ = 25f,
                    hasPendingTextures = false,
                ) { error("RetainedGlesDrawCache should not rebuild on steady-state pose updates") }

            assertSame(initialBuckets, buckets)
            assertEquals(1L, drawCache.rebuildCount)
            assertEquals(frame.toLong(), drawCache.reuseHits)
        }

        // Verify the cached GlesDrawItem still holds the exact same FloatArray reference, mutated in place.
        assertSame(cachedBoneArrayRef, gpuDrawn.faceBoneScratch!![0])
        assertFalse(
            "Bone matrices must have been updated in place",
            initialBoneSnapshot.contentEquals(cachedBoneArrayRef),
        )
        assertTrue("CPU-skinned avatar faces must have received in-place vertex updates", cpuVertexUploads >= 10)
    }

    @Test
    fun `toggling jellyDolled or uploading a newly completed texture still invalidates and rebuilds draw cache`() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val index = GlesDynamicDrawnIndex()
        val drawn = HashMap<Long, GlesDrawnObject>()

        val av = makeAvatarObject(localId = 42L)
        scene.putForTest(av)
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val avDrawn = makeGpuSkinnedAvatarDrawn(av.localId)
        updateGlesRiggedPoseInPlace(
            d = avDrawn,
            skin = AvatarBodyMesh.SKIN,
            pose = tracker.poseFor(av.localId)!!,
            rawFaces = AvatarBodyMesh.FACES,
            flattenBonePalette = tracker::flattenBonePalette,
            updateStaticVertices = { _, _ -> },
        )
        avDrawn.appliedPoseRevision = tracker.stateFor(av.localId)!!.poseRevision
        drawn[av.localId] = avDrawn
        index.register(av, avDrawn)

        val drawCache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
        val b0 =
            drawCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        assertEquals(1L, drawCache.rebuildCount)

        // 1. Pending textures with no structural texture rebuild and unchanged material version -> NO rebuild.
        assertFalse(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = true,
                materialVersion = 3L,
                lastMaterialVersion = 3L,
            ),
        )
        val bIdle =
            drawCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { error("Pending textures without new uploads must not force rebuild") }
        assertSame(b0, bIdle)
        assertEquals(1L, drawCache.rebuildCount)
        assertEquals(1L, drawCache.reuseHits)

        // 2. Toggling jellyDolled keeps appliedJellyDoll bound to AvatarBody in stepDynamicGeometry;
        //    scene sync triggers immediately via jellyDollStateVersion and invalidates the draw cache on swap.
        tracker.stateFor(av.localId)!!.jellyDolled = true
        val jellyInvalidated =
            GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = index.animatedDrawnIds,
                flexDrawnIds = index.flexDrawnIds,
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = 1_016_000_000L,
                elapsedSeconds = 0.016f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { d, skin, pose, rawFaces ->
                    updateGlesRiggedPoseInPlace(d, skin, pose, rawFaces, tracker::flattenBonePalette) { _, _ -> }
                },
                updateStaticVertices = { _, _ -> },
            )
        assertFalse("Stepping stale AvatarBody must not flip appliedJellyDoll in place", jellyInvalidated)
        assertFalse("AvatarBody appliedJellyDoll must remain bound to uploaded geometry", avDrawn.appliedJellyDoll)
        assertTrue(
            "JellyDoll state version change must trigger immediate scene sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = scene.structuralVersion,
                lastStructuralVersion = scene.structuralVersion,
                jellyDollStateVersion = tracker.jellyDollStateVersion + 1L,
                lastJellyDollStateVersion = tracker.jellyDollStateVersion,
                nowNanos = 1_016_000_000L,
                lastSyncNanos = 1_000_000_000L,
            ),
        )
        drawCache.invalidate()
        val bAfterJelly =
            drawCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        assertNotSame(b0, bAfterJelly)
        assertEquals(2L, drawCache.rebuildCount)

        // 3. Structural texture transition (e.g. silhouette reveal / fully transparent hide) -> MUST invalidate and rebuild.
        assertTrue(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = true,
                hasPendingDrawTextures = true,
                materialVersion = 3L,
                lastMaterialVersion = 3L,
            ),
        )
        drawCache.invalidate()
        val bAfterTex =
            drawCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        assertNotSame(bAfterJelly, bAfterTex)
        assertEquals(3L, drawCache.rebuildCount)

        // 4. Newly completed PBR material while pending -> MUST invalidate.
        assertTrue(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = true,
                materialVersion = 4L,
                lastMaterialVersion = 3L,
            ),
        )

        // 5. Newly completed legacy material while pending -> MUST invalidate.
        assertTrue(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = true,
                materialVersion = 4L,
                lastMaterialVersion = 4L,
                legacyMaterialVersion = 2L,
                lastLegacyMaterialVersion = 1L,
            ),
        )

        // 6. Newly completed legacy material even when hasPendingDrawTextures is false (peek/isPending race) -> MUST invalidate.
        assertTrue(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = false,
                materialVersion = 4L,
                lastMaterialVersion = 4L,
                legacyMaterialVersion = 3L,
                lastLegacyMaterialVersion = 2L,
            ),
        )

        // 7. Unchanged legacy material version (including null fetcher 0L == 0L) -> NO invalidation.
        assertFalse(
            shouldInvalidateDrawCacheForTextures(
                textureUpdateRequiresRebuild = false,
                hasPendingDrawTextures = true,
                materialVersion = 4L,
                lastMaterialVersion = 4L,
                legacyMaterialVersion = 0L,
                lastLegacyMaterialVersion = 0L,
            ),
        )
    }

    @Test
    fun `dynamic drawn index tracks only animated and flexible objects and cleans up on remove and clear`() {
        val index = GlesDynamicDrawnIndex()
        val staticPrim = makeStaticPrim(localId = 1L)
        val staticDrawn = GlesDrawnObject(localId = 1L, signature = 1, faces = listOf(makeBuffer()), apps = listOf(null))

        val flexPrim = makeStaticPrim(localId = 2L, flexible = FlexibleParams())
        val flexFaces = PrimVolume.build(PrimParams()).faces
        val flexDrawn =
            GlesDrawnObject(
                localId = 2L,
                signature = 2,
                faces = flexFaces.map { makeBuffer(faceIndex = it.faceIndex) },
                apps = List(flexFaces.size) { null },
                baseFlexMesh = flexFaces,
            )

        val av = makeAvatarObject(localId = 3L)
        val avDrawn = makeGpuSkinnedAvatarDrawn(localId = 3L)

        index.register(staticPrim, staticDrawn)
        index.register(flexPrim, flexDrawn)
        index.register(av, avDrawn)

        assertFalse(1L in index.animatedDrawnIds)
        assertFalse(1L in index.flexDrawnIds)
        assertEquals(setOf(3L), index.animatedDrawnIds)
        assertEquals(setOf(2L), index.flexDrawnIds)

        index.remove(3L)
        assertTrue(index.animatedDrawnIds.isEmpty())
        assertEquals(setOf(2L), index.flexDrawnIds)

        index.clear()
        assertTrue(index.animatedDrawnIds.isEmpty())
        assertTrue(index.flexDrawnIds.isEmpty())
    }

    @Test
    fun `60 frames with 1500 static objects and 10 animated avatars confirms over 95 percent cache hit rate`() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val index = GlesDynamicDrawnIndex()
        val drawn = HashMap<Long, GlesDrawnObject>(1510)

        // Populate 1,500 static world prims.
        for (i in 1..1500) {
            val id = i.toLong()
            val prim = makeStaticPrim(localId = id, pos = Vec3(100f + (i % 50), 100f + (i / 50), 25f))
            val d = GlesDrawnObject(localId = id, signature = i, faces = listOf(makeBuffer()), apps = listOf(null))
            scene.putForTest(prim)
            drawn[id] = d
            index.register(prim, d)
        }

        // Populate 10 animated GPU-skinned avatars.
        val avatarIds = LongArray(10) { idx -> 10_000L + idx }
        for (avId in avatarIds) {
            val av = makeAvatarObject(localId = avId, pos = Vec3(128f, 128f, 25f))
            scene.putForTest(av)
            val d = makeGpuSkinnedAvatarDrawn(avId)
            drawn[avId] = d
            index.register(av, d)
        }

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )
        for (avId in avatarIds) {
            val d = drawn[avId]!!
            val st = tracker.stateFor(avId)!!
            updateGlesRiggedPoseInPlace(d, AvatarBodyMesh.SKIN, st.pose, AvatarBodyMesh.FACES, tracker::flattenBonePalette) { _, _ -> }
            d.appliedPoseRevision = st.poseRevision
        }

        assertEquals(10, index.animatedDrawnIds.size)
        assertEquals(0, index.flexDrawnIds.size)

        val totalFrames = 60
        // Precompute poses outside the loops so they exercise stepDynamicGeometry
        // and RetainedGlesDrawCache directly without AvatarRig.computePose noise.
        val framePoses =
            Array(totalFrames) { frame ->
                AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = frame * 0.016f)
            }

        // Brief JIT warmup before the counted loops.
        val warmupCache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
        repeat(5) { w ->
            for (avId in avatarIds) {
                val st = tracker.stateFor(avId)!!
                st.pose = framePoses[w]
                st.poseRevision += 1L
            }
            GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = index.animatedDrawnIds,
                flexDrawnIds = index.flexDrawnIds,
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = 1_500_000_000L + w * 16_000_000L,
                elapsedSeconds = w * 0.016f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { d, skin, pose, rawFaces ->
                    updateGlesRiggedPoseInPlace(d, skin, pose, rawFaces, tracker::flattenBonePalette) { _, _ -> }
                },
                updateStaticVertices = { _, _ -> },
            )
            warmupCache.invalidate()
            warmupCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        }

        // Baseline: full-scene scan + invalidate RetainedGlesDrawCache every frame on poseRevision change.
        val baselineCache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
        for (frame in 0 until totalFrames) {
            val pose = framePoses[frame]
            for (avId in avatarIds) {
                val st = tracker.stateFor(avId)!!
                st.pose = pose
                st.poseRevision += 1L
            }
            var invalidated = false
            for ((localId, d) in drawn.entries) {
                val o = scene.get(localId) ?: continue
                if (o.isAvatar) {
                    val st = tracker.stateFor(localId) ?: continue
                    if (d.appliedPoseRevision != st.poseRevision) {
                        updateGlesRiggedPoseInPlace(
                            d = d,
                            skin = AvatarBodyMesh.SKIN,
                            pose = st.pose,
                            rawFaces = AvatarBodyMesh.FACES,
                            flattenBonePalette = tracker::flattenBonePalette,
                            updateStaticVertices = { _, _ -> },
                        )
                        d.appliedPoseRevision = st.poseRevision
                        invalidated = true
                    }
                }
            }
            if (invalidated) baselineCache.invalidate()
            baselineCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        }

        // Optimized: iterate only animatedDrawnIds & skip in-place pose invalidation.
        val optimizedCache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
        for (frame in 0 until totalFrames) {
            val pose = framePoses[frame]
            for (avId in avatarIds) {
                val st = tracker.stateFor(avId)!!
                st.pose = pose
                st.poseRevision += 1L
            }
            val invalidated =
                GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                    drawn = drawn,
                    animatedDrawnIds = index.animatedDrawnIds,
                    flexDrawnIds = index.flexDrawnIds,
                    scene = scene,
                    avatarTracker = tracker,
                    dt = 0.016f,
                    nowNanos = 2_000_000_000L + frame * 16_000_000L,
                    elapsedSeconds = frame * 0.016f,
                    updateObjectTransform = { _, _, _, _, _, _ -> },
                    updateRiggedPose = { d, skin, pose, rawFaces ->
                        updateGlesRiggedPoseInPlace(d, skin, pose, rawFaces, tracker::flattenBonePalette) { _, _ -> }
                    },
                    updateStaticVertices = { _, _ -> },
                )
            if (invalidated) optimizedCache.invalidate()
            optimizedCache.getOrRebuild(
                sceneVersion = scene.structuralVersion,
                glowOn = true,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                hasPendingTextures = false,
            ) { buildDrawItemsFor(drawn) }
        }

        val baselineHitRate = baselineCache.reuseHits.toDouble() / totalFrames.toDouble()
        val optimizedHitRate = optimizedCache.reuseHits.toDouble() / totalFrames.toDouble()

        println(
            "GLES 60-frame cache work (1500 static + 10 avatars): " +
                "baseline hitRate=${"%.1f".format(baselineHitRate * 100.0)}% " +
                "(rebuilds=${baselineCache.rebuildCount}), " +
                "optimized hitRate=${"%.1f".format(optimizedHitRate * 100.0)}% " +
                "(rebuilds=${optimizedCache.rebuildCount})",
        )

        assertEquals("Baseline must suffer 0% hit rate when invalidating on every pose", 0L, baselineCache.reuseHits)
        assertEquals(totalFrames.toLong(), baselineCache.rebuildCount)
        assertEquals("Optimized path must rebuild only once on frame 0", 1L, optimizedCache.rebuildCount)
        assertEquals((totalFrames - 1).toLong(), optimizedCache.reuseHits)
        assertTrue(
            "Optimized RetainedGlesDrawCache hit rate ($optimizedHitRate) must exceed 95%",
            optimizedHitRate > 0.95,
        )
        // Deterministic work proof replacing the wall-clock speedup sample: the optimized
        // path performs exactly one draw-cache rebuild where the baseline performs one per
        // frame, so avoided rebuild work is totalFrames:1 on every runner, loaded or not.
        assertTrue(
            "Optimized rebuild work (${optimizedCache.rebuildCount}) must be at least 10x " +
                "less than baseline (${baselineCache.rebuildCount})",
            baselineCache.rebuildCount >= 10L * optimizedCache.rebuildCount,
        )
    }

    @Test
    fun updateGlesObjectTransformReturnsEarlyOnNullAttachmentAnchor() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator()
        val avatar = makeAvatarObject(localId = 10L, pos = Vec3(100f, 100f, 25f))
        val attachRoot = SimObject(
            localId = 20L,
            fullId = UUID(0x3000L, 20L),
            parentId = 10L,
            pcode = PCode.PRIM,
            attachmentPoint = 1,
            position = Vec3(0.1f, 0f, 0f),
        )
        // Orphan child whose parentId points to a missing intermediate prim so
        // scene.relativeTransform(child, attachRoot) returns null.
        val orphanChild = SimObject(
            localId = 21L,
            fullId = UUID(0x3000L, 21L),
            parentId = 9999L,
            pcode = PCode.PRIM,
            position = Vec3(0.2f, 0.3f, 0.4f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        scene.putForTest(avatar)
        scene.putForTest(attachRoot)
        scene.putForTest(orphanChild)

        val drawnObj = GlesDrawnObject(
            localId = orphanChild.localId,
            signature = 1,
            faces = listOf(makeBuffer()),
            apps = listOf(null),
            ownsFaces = false,
            ownerAvatarLocalId = avatar.localId,
            isBodyAttachment = true,
            isRiggedAttachment = false,
        )
        val priorPos = Vec3(42f, 43f, 44f)
        val priorRot = Quat.fromEulerDegrees(0f, 0f, 45f)
        val priorScale = Vec3(2f, 2f, 2f)
        drawnObj.worldCenterPos = priorPos
        drawnObj.worldCenterRot = priorRot
        drawnObj.appliedScale = priorScale

        updateGlesObjectTransform(
            d = drawnObj,
            o = orphanChild,
            pos = avatar.position,
            rot = avatar.rotation,
            ownerAv = avatar,
            attachRoot = attachRoot,
            avatarTracker = tracker,
            scene = scene,
        )

        assertEquals(priorPos, drawnObj.worldCenterPos)
        assertEquals(priorRot, drawnObj.worldCenterRot)
        assertEquals(priorScale, drawnObj.appliedScale)
    }

    @Test
    fun glesDynamicGeometryStepperDistanceGatesRiggedAttachmentReskinning() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator()
        val nearAvatar = makeAvatarObject(localId = 1L, pos = Vec3(10f, 0f, 25f))
        val midAvatar = makeAvatarObject(localId = 2L, pos = Vec3(70f, 0f, 25f))
        val farAvatar = makeAvatarObject(localId = 3L, pos = Vec3(120f, 0f, 25f))

        val cpuNearAttach = SimObject(
            localId = 101L,
            fullId = UUID(0x4000L, 101L),
            parentId = nearAvatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 1,
        )
        val cpuMidAttach = SimObject(
            localId = 102L,
            fullId = UUID(0x4000L, 102L),
            parentId = midAvatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 1,
        )
        val gpuMidAttach = SimObject(
            localId = 103L,
            fullId = UUID(0x4000L, 103L),
            parentId = midAvatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 5,
        )
        val gpuFarAttach = SimObject(
            localId = 104L,
            fullId = UUID(0x4000L, 104L),
            parentId = farAvatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 5,
        )

        listOf(nearAvatar, midAvatar, farAvatar, cpuNearAttach, cpuMidAttach, gpuMidAttach, gpuFarAttach).forEach {
            scene.putForTest(it)
        }
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(0f, 0f, 25f),
        )
        listOf(nearAvatar, midAvatar, farAvatar).forEach { av ->
            tracker.stateFor(av.localId)!!.poseRevision += 1L
        }

        fun makeRiggedAttachDrawn(
            localId: Long,
            ownerId: Long,
            isGpuSkinned: Boolean,
        ): GlesDrawnObject = GlesDrawnObject(
            localId = localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = isGpuSkinned)),
            apps = listOf(null),
            ownsFaces = false,
            ownerAvatarLocalId = ownerId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = isGpuSkinned,
            riggedSkin = AvatarBodyMesh.SKIN,
            cpuSkinningFaces = if (isGpuSkinned) null else AvatarBodyMesh.FACES,
        )

        val dCpuNear = makeRiggedAttachDrawn(101L, nearAvatar.localId, isGpuSkinned = false)
        val dCpuMid = makeRiggedAttachDrawn(102L, midAvatar.localId, isGpuSkinned = false)
        val dGpuMid = makeRiggedAttachDrawn(103L, midAvatar.localId, isGpuSkinned = true)
        val dGpuFar = makeRiggedAttachDrawn(104L, farAvatar.localId, isGpuSkinned = true)

        val drawn = mapOf(
            101L to dCpuNear,
            102L to dCpuMid,
            103L to dGpuMid,
            104L to dGpuFar,
        )
        val reskinnedIds = mutableSetOf<Long>()

        GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                reskinnedIds += d.localId
                false
            },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(0f, 0f, 25f),
            maxSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_SKIN_DISTANCE,
            maxGpuSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_GPU_SKIN_DISTANCE,
        )

        assertTrue("CPU-skinned attachment within 48m must reskin", 101L in reskinnedIds)
        assertFalse("CPU-skinned attachment beyond 48m (70m) must skip reskin", 102L in reskinnedIds)
        assertTrue("GPU-skinned attachment within 96m (70m) must reskin", 103L in reskinnedIds)
        assertFalse("GPU-skinned attachment beyond 96m (120m) must skip reskin", 104L in reskinnedIds)
    }

    @Test
    fun glesDynamicGeometryStepperSkipsJellyDolledAvatarBodyReskinningAndRefreshesOnRestore() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val gpuAv = makeAvatarObject(localId = 301L, pos = Vec3(10f, 0f, 25f))
        val cpuAv = makeAvatarObject(localId = 302L, pos = Vec3(12f, 0f, 25f))
        scene.putForTest(gpuAv)
        scene.putForTest(cpuAv)

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(0f, 0f, 25f),
        )
        tracker.stateFor(gpuAv.localId)!!.jellyDolled = true
        tracker.stateFor(cpuAv.localId)!!.jellyDolled = true

        val gpuDrawn = makeGpuSkinnedAvatarDrawn(gpuAv.localId)
        val cpuDrawn = makeCpuSkinnedAvatarDrawn(cpuAv.localId)
        // Freshly created drawn objects start with appliedPoseRevision == -1L and must still get an initial bind.
        assertEquals(-1L, gpuDrawn.appliedPoseRevision)
        assertEquals(-1L, cpuDrawn.appliedPoseRevision)

        val drawn = mapOf(gpuAv.localId to gpuDrawn, cpuAv.localId to cpuDrawn)
        val gpuReskinned = mutableListOf<Long>()
        var cpuFaceUploads = 0

        val initialInvalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                gpuReskinned += d.localId
                false
            },
            updateStaticVertices = { _, _ -> cpuFaceUploads++ },
            camPos = floatArrayOf(0f, 0f, 25f),
        )
        assertFalse("AvatarBody step must not mutate appliedJellyDoll or invalidate draw cache", initialInvalidated)
        assertFalse("GPU AvatarBody appliedJellyDoll must remain bound to uploaded geometry", gpuDrawn.appliedJellyDoll)
        assertFalse("CPU AvatarBody appliedJellyDoll must remain bound to uploaded geometry", cpuDrawn.appliedJellyDoll)
        assertEquals("Initial bind must run for GPU avatar even when JellyDolled", listOf(gpuAv.localId), gpuReskinned)
        assertTrue("Initial bind must run for CPU avatar even when JellyDolled", cpuFaceUploads > 0)
        val initialRev = tracker.stateFor(gpuAv.localId)!!.poseRevision
        assertEquals(initialRev, gpuDrawn.appliedPoseRevision)
        assertEquals(initialRev, cpuDrawn.appliedPoseRevision)

        // Advance poseRevision while still JellyDolled: both GPU and CPU body reskinning must be skipped,
        // leaving appliedPoseRevision unchanged so restore triggers an immediate reskin.
        gpuReskinned.clear()
        cpuFaceUploads = 0
        tracker.stateFor(gpuAv.localId)!!.poseRevision = initialRev + 1L
        tracker.stateFor(cpuAv.localId)!!.poseRevision = initialRev + 1L

        val steadyInvalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            elapsedSeconds = 0.032f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                gpuReskinned += d.localId
                false
            },
            updateStaticVertices = { _, _ -> cpuFaceUploads++ },
            camPos = floatArrayOf(0f, 0f, 25f),
        )
        assertFalse("Steady-state JellyDolled avatar must not invalidate draw cache", steadyInvalidated)
        assertFalse("GPU AvatarBody appliedJellyDoll must remain false while deferred", gpuDrawn.appliedJellyDoll)
        assertFalse("CPU AvatarBody appliedJellyDoll must remain false while deferred", cpuDrawn.appliedJellyDoll)
        assertTrue("JellyDolled GPU avatar body must skip reskinning", gpuReskinned.isEmpty())
        assertEquals("JellyDolled CPU avatar body must skip reskinning", 0, cpuFaceUploads)
        assertEquals("appliedPoseRevision must stay unchanged when skipping GPU body", initialRev, gpuDrawn.appliedPoseRevision)
        assertEquals("appliedPoseRevision must stay unchanged when skipping CPU body", initialRev, cpuDrawn.appliedPoseRevision)

        // Restore from JellyDoll: AvatarBody reskins immediately without flipping appliedJellyDoll in place.
        tracker.stateFor(gpuAv.localId)!!.jellyDolled = false
        tracker.stateFor(cpuAv.localId)!!.jellyDolled = false

        val restoreInvalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_048_000_000L,
            elapsedSeconds = 0.048f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                gpuReskinned += d.localId
                false
            },
            updateStaticVertices = { _, _ -> cpuFaceUploads++ },
            camPos = floatArrayOf(0f, 0f, 25f),
        )
        assertFalse("Restoring from jellyDolled on AvatarBody does not flip appliedJellyDoll in place", restoreInvalidated)
        assertFalse(gpuDrawn.appliedJellyDoll)
        assertFalse(cpuDrawn.appliedJellyDoll)
        assertEquals("Restored GPU avatar body must reskin immediately", listOf(gpuAv.localId), gpuReskinned)
        assertTrue("Restored CPU avatar body must reskin immediately", cpuFaceUploads > 0)
        assertEquals(initialRev + 1L, gpuDrawn.appliedPoseRevision)
        assertEquals(initialRev + 1L, cpuDrawn.appliedPoseRevision)
    }

    @Test
    fun glesDynamicGeometryStepperDistanceGatesAvatarBodyReskinningAndPreservesSelf() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val cpuNearAv = makeAvatarObject(localId = 401L, pos = Vec3(10f, 0f, 25f))
        val cpuMidAv = makeAvatarObject(localId = 402L, pos = Vec3(70f, 0f, 25f))
        val gpuMidAv = makeAvatarObject(localId = 403L, pos = Vec3(70f, 0f, 25f))
        val gpuFarAv = makeAvatarObject(localId = 404L, pos = Vec3(120f, 0f, 25f))
        val selfFarAv = makeAvatarObject(localId = 405L, pos = Vec3(120f, 0f, 25f))
        val firstBindFarAv = makeAvatarObject(localId = 406L, pos = Vec3(120f, 0f, 25f))

        listOf(cpuNearAv, cpuMidAv, gpuMidAv, gpuFarAv, selfFarAv, firstBindFarAv).forEach {
            scene.putForTest(it)
        }
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfFarAv.fullId,
            cameraPos = Vec3(0f, 0f, 25f),
        )

        val dCpuNear = makeCpuSkinnedAvatarDrawn(cpuNearAv.localId).apply { appliedPoseRevision = 1L }
        val dCpuMid = makeCpuSkinnedAvatarDrawn(cpuMidAv.localId).apply { appliedPoseRevision = 1L }
        val dGpuMid = makeGpuSkinnedAvatarDrawn(gpuMidAv.localId).apply { appliedPoseRevision = 1L }
        val dGpuFar = makeGpuSkinnedAvatarDrawn(gpuFarAv.localId).apply { appliedPoseRevision = 1L }
        val dSelfFar = GlesDrawnObject(
            localId = selfFarAv.localId,
            signature = 1,
            faces = AvatarBodyMesh.FACES.map { makeBuffer(faceIndex = it.faceIndex, isRigged = false) },
            apps = List(AvatarBodyMesh.FACES.size) { null },
            ownsFaces = false,
            ownerAvatarLocalId = selfFarAv.localId,
            isGpuSkinned = false,
            isSelfAvatar = true,
            geometryKind = "AvatarBody",
        ).apply { appliedPoseRevision = 1L }
        val dFirstBindFar = makeGpuSkinnedAvatarDrawn(firstBindFarAv.localId) // appliedPoseRevision == -1L

        val drawn = mapOf(
            cpuNearAv.localId to dCpuNear,
            cpuMidAv.localId to dCpuMid,
            gpuMidAv.localId to dGpuMid,
            gpuFarAv.localId to dGpuFar,
            selfFarAv.localId to dSelfFar,
            firstBindFarAv.localId to dFirstBindFar,
        )

        listOf(cpuNearAv, cpuMidAv, gpuMidAv, gpuFarAv, selfFarAv, firstBindFarAv).forEach { av ->
            tracker.stateFor(av.localId)!!.poseRevision = 2L
        }

        val gpuReskinned = mutableSetOf<Long>()
        val cpuReskinned = mutableSetOf<Long>()
        val cpuFaceToLocalId = mapOf(
            dCpuNear.faces[0] to cpuNearAv.localId,
            dCpuMid.faces[0] to cpuMidAv.localId,
            dSelfFar.faces[0] to selfFarAv.localId,
        )

        GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                gpuReskinned += d.localId
                false
            },
            updateStaticVertices = { buf, _ ->
                cpuFaceToLocalId[buf]?.let { cpuReskinned += it }
            },
            camPos = floatArrayOf(0f, 0f, 25f),
            maxSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_SKIN_DISTANCE,
            maxGpuSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_GPU_SKIN_DISTANCE,
        )

        assertTrue("CPU avatar body within 48m must reskin", cpuNearAv.localId in cpuReskinned)
        assertFalse("CPU avatar body beyond 48m (70m) must skip reskin", cpuMidAv.localId in cpuReskinned)
        assertEquals("Skipped CPU avatar must keep old appliedPoseRevision", 1L, dCpuMid.appliedPoseRevision)

        assertTrue("GPU avatar body within 96m (70m) must reskin", gpuMidAv.localId in gpuReskinned)
        assertFalse("GPU avatar body beyond 96m (120m) must skip reskin", gpuFarAv.localId in gpuReskinned)
        assertEquals("Skipped GPU avatar must keep old appliedPoseRevision", 1L, dGpuFar.appliedPoseRevision)

        assertTrue("Self avatar beyond 96m must still reskin", selfFarAv.localId in cpuReskinned)
        assertEquals(2L, dSelfFar.appliedPoseRevision)

        assertTrue("Initial bind (appliedPoseRevision == -1L) must run even beyond 96m", firstBindFarAv.localId in gpuReskinned)
        assertEquals(2L, dFirstBindFar.appliedPoseRevision)

        // Move distant avatars back into skinning range: both must reskin immediately without another poseRevision bump.
        gpuReskinned.clear()
        cpuReskinned.clear()
        scene.putForTest(makeAvatarObject(localId = cpuMidAv.localId, pos = Vec3(20f, 0f, 25f)))
        scene.putForTest(makeAvatarObject(localId = gpuFarAv.localId, pos = Vec3(80f, 0f, 25f)))

        GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            elapsedSeconds = 0.032f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                gpuReskinned += d.localId
                false
            },
            updateStaticVertices = { buf, _ ->
                cpuFaceToLocalId[buf]?.let { cpuReskinned += it }
            },
            camPos = floatArrayOf(0f, 0f, 25f),
            maxSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_SKIN_DISTANCE,
            maxGpuSkinDistance = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_GPU_SKIN_DISTANCE,
        )

        assertTrue("CPU avatar returning within 48m must reskin immediately", cpuMidAv.localId in cpuReskinned)
        assertEquals(2L, dCpuMid.appliedPoseRevision)
        assertTrue("GPU avatar returning within 96m must reskin immediately", gpuFarAv.localId in gpuReskinned)
        assertEquals(2L, dGpuFar.appliedPoseRevision)
    }

    @Test
    fun rendererObjectSignaturesInvalidateWhenAttachmentPointChanges() {
        val obj = makeStaticPrim(localId = 500L)

        val filamentChest = computeWorldObjectSignature(obj, meshLod = "high", ownerKey = 10L, attachmentPoint = 1)
        val filamentChestSame = computeWorldObjectSignature(obj, meshLod = "high", ownerKey = 10L, attachmentPoint = 1)
        val filamentLeftHand = computeWorldObjectSignature(obj, meshLod = "high", ownerKey = 10L, attachmentPoint = 5)
        val filamentDetached = computeWorldObjectSignature(obj, meshLod = "high", ownerKey = 10L, attachmentPoint = 0)

        assertEquals(filamentChest, filamentChestSame)
        assertNotEquals(filamentChest, filamentLeftHand)
        assertNotEquals(filamentChest, filamentDetached)

        val glesChest = computeGlesObjectSignature(obj, lod = "high", ownerKey = 10L, attachmentPoint = 1)
        val glesChestSame = computeGlesObjectSignature(obj, lod = "high", ownerKey = 10L, attachmentPoint = 1)
        val glesLeftHand = computeGlesObjectSignature(obj, lod = "high", ownerKey = 10L, attachmentPoint = 5)
        val glesDetached = computeGlesObjectSignature(obj, lod = "high", ownerKey = 10L, attachmentPoint = 0)

        assertEquals(glesChest, glesChestSame)
        assertNotEquals(glesChest, glesLeftHand)
        assertNotEquals(glesChest, glesDetached)
    }

    @Test
    fun attachmentWorldTransformIntoMatchesAllocationPathWithinTolerance() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatarObject(localId = 10L, pos = Vec3(128.5f, 132.25f, 26.75f)).copy(
            rotation = Quat.fromEulerDegrees(12f, -18f, 73f),
        )
        val attachRoot = SimObject(
            localId = 20L,
            fullId = UUID(0x5000L, 20L),
            parentId = avatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 5, // Left Hand
            position = Vec3(0.12f, -0.08f, 0.21f),
            rotation = Quat.fromEulerDegrees(15f, 30f, -45f),
            scale = Vec3(0.35f, 0.4f, 0.5f),
        )
        val midChild = SimObject(
            localId = 21L,
            fullId = UUID(0x5000L, 21L),
            parentId = attachRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(-0.07f, 0.14f, 0.05f),
            rotation = Quat.fromEulerDegrees(-22f, 11f, 64f),
            scale = Vec3(0.25f, 0.3f, 0.2f),
        )
        val leafChild = SimObject(
            localId = 22L,
            fullId = UUID(0x5000L, 22L),
            parentId = midChild.localId,
            pcode = PCode.PRIM,
            position = Vec3(0.09f, -0.06f, 0.18f),
            rotation = Quat.fromEulerDegrees(40f, -25f, 19f),
            scale = Vec3(0.15f, 0.22f, 0.33f),
        )
        val orphanChild = SimObject(
            localId = 23L,
            fullId = UUID(0x5000L, 23L),
            parentId = 99999L,
            pcode = PCode.PRIM,
            position = Vec3(0.1f, 0.2f, 0.3f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        listOf(avatar, attachRoot, midChild, leafChild, orphanChild).forEach { scene.putForTest(it) }
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 125f, 26f),
        )
        tracker.stateFor(avatar.localId)!!.pose = AvatarRig.computePose(
            avatar.scale.z,
            motion = AvatarMotionPose.WALK,
            phaseSeconds = 0.42f,
        )

        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        fun assertParity(member: SimObject, isRigged: Boolean, isAnimesh: Boolean) {
            val expected = tracker.attachmentWorldTransform(
                avatar = avatar,
                avatarWorldPos = avatar.position,
                avatarWorldRot = avatar.rotation,
                attachRoot = attachRoot,
                member = member,
                scene = scene,
                isRigged = isRigged,
                isAnimesh = isAnimesh,
            )!!
            val ok = tracker.attachmentWorldTransformInto(
                avatar = avatar,
                avatarWorldPos = avatar.position,
                avatarWorldRot = avatar.rotation,
                attachRoot = attachRoot,
                member = member,
                scene = scene,
                isRigged = isRigged,
                out = scratch,
                isAnimesh = isAnimesh,
            )
            assertTrue("Expected attachmentWorldTransformInto to succeed", ok)
            assertEquals(expected.first.x, scratch.px, 1e-5f)
            assertEquals(expected.first.y, scratch.py, 1e-5f)
            assertEquals(expected.first.z, scratch.pz, 1e-5f)
            assertEquals(expected.second.x, scratch.qx, 1e-5f)
            assertEquals(expected.second.y, scratch.qy, 1e-5f)
            assertEquals(expected.second.z, scratch.qz, 1e-5f)
            assertEquals(expected.second.w, scratch.qw, 1e-5f)
            assertEquals(expected.third.x, scratch.sx, 1e-5f)
            assertEquals(expected.third.y, scratch.sy, 1e-5f)
            assertEquals(expected.third.z, scratch.sz, 1e-5f)
        }

        // 1. Rigged attachment
        assertParity(attachRoot, isRigged = true, isAnimesh = false)
        // 2. Rigid root attachment
        assertParity(attachRoot, isRigged = false, isAnimesh = false)
        // 3. Rigid multi-hop linkset child attachment
        assertParity(leafChild, isRigged = false, isAnimesh = false)
        // 4. Attached Animesh prim
        assertParity(leafChild, isRigged = false, isAnimesh = true)

        // 5. Orphan child returns false without mutating scratch outputs
        val savedPx = scratch.px
        val savedPy = scratch.py
        val savedPz = scratch.pz
        val savedQw = scratch.qw
        assertFalse(
            tracker.attachmentWorldTransformInto(
                avatar = avatar,
                avatarWorldPos = avatar.position,
                avatarWorldRot = avatar.rotation,
                attachRoot = attachRoot,
                member = orphanChild,
                scene = scene,
                isRigged = false,
                out = scratch,
                isAnimesh = false,
            ),
        )
        assertEquals(savedPx, scratch.px, 0f)
        assertEquals(savedPy, scratch.py, 0f)
        assertEquals(savedPz, scratch.pz, 0f)
        assertEquals(savedQw, scratch.qw, 0f)
    }

    @Test
    fun glesDynamicGeometryStepperCachesOwnerAndGatesUnchangedAttachments() {
        var nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val attachmentScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
        val txScratch = FloatArray(16)

        val avatar = makeAvatarObject(localId = 10L, pos = Vec3(128f, 128f, 25f))
        val rigidRoot = SimObject(
            localId = 20L,
            fullId = UUID(0x6000L, 20L),
            parentId = avatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 1, // Chest
            position = Vec3(0.1f, 0.2f, 0.05f),
            rotation = Quat.fromEulerDegrees(5f, 10f, 15f),
            scale = Vec3(0.4f, 0.4f, 0.4f),
        )
        val rigidChild = SimObject(
            localId = 21L,
            fullId = UUID(0x6000L, 21L),
            parentId = rigidRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0.05f, -0.03f, 0.1f),
            rotation = Quat.fromEulerDegrees(0f, 20f, 0f),
            scale = Vec3(0.2f, 0.2f, 0.2f),
        )
        val riggedAttach = SimObject(
            localId = 22L,
            fullId = UUID(0x6000L, 22L),
            parentId = avatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 10, // Pelvis
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val animeshAttach = SimObject(
            localId = 23L,
            fullId = UUID(0x6000L, 23L),
            parentId = avatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 2, // Skull
            position = Vec3(0f, 0.15f, 0.25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.6f, 0.6f, 0.6f),
            isAnimesh = true,
        )
        listOf(avatar, rigidRoot, rigidChild, riggedAttach, animeshAttach).forEach { scene.putForTest(it) }
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val dAvatar = makeGpuSkinnedAvatarDrawn(avatar.localId)
        val dRigidRoot = GlesDrawnObject(
            localId = rigidRoot.localId,
            signature = 1,
            faces = listOf(makeBuffer()),
            apps = listOf(null),
            ownerAvatarLocalId = avatar.localId,
            isBodyAttachment = true,
            isRiggedAttachment = false,
        )
        val dRigidChild = GlesDrawnObject(
            localId = rigidChild.localId,
            signature = 1,
            faces = listOf(makeBuffer()),
            apps = listOf(null),
            ownerAvatarLocalId = avatar.localId,
            isBodyAttachment = true,
            isRiggedAttachment = false,
        )
        val dRigged = GlesDrawnObject(
            localId = riggedAttach.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = avatar.localId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val dAnimesh = GlesDrawnObject(
            localId = animeshAttach.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = avatar.localId,
            animeshRootLocalId = animeshAttach.localId,
            isBodyAttachment = true,
            isAnimesh = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val drawn = linkedMapOf(
            avatar.localId to dAvatar,
            rigidRoot.localId to dRigidRoot,
            rigidChild.localId to dRigidChild,
            riggedAttach.localId to dRigged,
            animeshAttach.localId to dAnimesh,
        )
        val transformCounts = HashMap<Long, Int>()
        val reskinCounts = HashMap<Long, Int>()

        fun runStep(frame: Long) {
            nowNanos = 1_000_000_000L + frame * 16_000_000L
            val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = drawn.keys,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = nowNanos,
                elapsedSeconds = frame * 0.016f,
                updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                    transformCounts[d.localId] = (transformCounts[d.localId] ?: 0) + 1
                    updateGlesObjectTransform(
                        d = d,
                        o = o,
                        pos = pos,
                        rot = rot,
                        ownerAv = ownerAv,
                        attachRoot = attachRoot,
                        avatarTracker = tracker,
                        scene = scene,
                        attachmentScratch = attachmentScratch,
                        txScratch = txScratch,
                    )
                },
                updateRiggedPose = { d, _, _, _ ->
                    reskinCounts[d.localId] = (reskinCounts[d.localId] ?: 0) + 1
                    false
                },
                updateStaticVertices = { _, _ -> },
                camPos = floatArrayOf(128f, 120f, 25f),
                ownerTransformCache = ownerCache,
            )
        }

        // Frame 1: initial transform application for all attachments.
        runStep(1L)
        assertEquals(1, transformCounts[rigidRoot.localId])
        assertEquals(1, transformCounts[rigidChild.localId])
        assertEquals(1, transformCounts[riggedAttach.localId])
        assertEquals(1, transformCounts[animeshAttach.localId])

        // Frames 2..5: stationary & pose-throttled avatar must skip all attachment transform updates.
        val posRefBefore = dRigidRoot.worldCenterPos
        for (f in 2L..5L) {
            runStep(f)
        }
        assertEquals(1, transformCounts[rigidRoot.localId])
        assertEquals(1, transformCounts[rigidChild.localId])
        assertEquals(1, transformCounts[riggedAttach.localId])
        assertEquals(1, transformCounts[animeshAttach.localId])
        assertSame(posRefBefore, dRigidRoot.worldCenterPos)

        // Advance poseRevision: rigid attachments + attached Animesh must recompute;
        // rigged attachment skips transform rebuild (uses avatar root) but still reskins!
        val riggedReskinsBefore = reskinCounts[riggedAttach.localId] ?: 0
        val avState = tracker.stateFor(avatar.localId)!!
        avState.pose = AvatarRig.computePose(avatar.scale.z, motion = AvatarMotionPose.WALK, phaseSeconds = 0.5f)
        avState.poseRevision += 1L
        runStep(6L)
        assertEquals(2, transformCounts[rigidRoot.localId])
        assertEquals(2, transformCounts[rigidChild.localId])
        assertEquals(1, transformCounts[riggedAttach.localId])
        assertEquals(2, transformCounts[animeshAttach.localId])
        assertEquals(riggedReskinsBefore + 1, reskinCounts[riggedAttach.localId])

        // Move owner avatar: ALL attachments (including rigged) must invalidate and recompute.
        scene.putForTest(avatar.copy(position = Vec3(138f, 128f, 25f)))
        runStep(7L)
        assertEquals(3, transformCounts[rigidRoot.localId])
        assertEquals(3, transformCounts[rigidChild.localId])
        assertEquals(2, transformCounts[riggedAttach.localId])
        assertEquals(3, transformCounts[animeshAttach.localId])

        // Change attachmentPoint on rigidRoot: rigidRoot and its child must invalidate; others skip.
        val movedSlotRoot = rigidRoot.copy(attachmentPoint = 5)
        scene.putForTest(movedSlotRoot)
        runStep(8L)
        assertEquals(4, transformCounts[rigidRoot.localId])
        assertEquals(4, transformCounts[rigidChild.localId])
        assertEquals(2, transformCounts[riggedAttach.localId])
        assertEquals(3, transformCounts[animeshAttach.localId])

        // Edit linkset parent local position: rigidRoot and its child must invalidate; others skip.
        scene.putForTest(movedSlotRoot.copy(position = Vec3(0.35f, 0.2f, 0.05f)))
        runStep(9L)
        assertEquals(5, transformCounts[rigidRoot.localId])
        assertEquals(5, transformCounts[rigidChild.localId])
        assertEquals(2, transformCounts[riggedAttach.localId])
        assertEquals(3, transformCounts[animeshAttach.localId])

        // Direct updateGlesObjectTransform call with unchanged matrix skips Vec3 reallocation.
        val unchangedPosRef = dAvatar.worldCenterPos
        updateGlesObjectTransform(
            d = dAvatar,
            o = scene.get(avatar.localId)!!,
            pos = Vec3(138f, 128f, 25f),
            rot = avatar.rotation,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = tracker,
            scene = scene,
            attachmentScratch = attachmentScratch,
            txScratch = txScratch,
        )
        assertSame(unchangedPosRef, dAvatar.worldCenterPos)

        // External transform overwrite (e.g., syncSceneObjects / patchMovedDrawnTransforms) must
        // invalidate appliedAttachmentTransformSignature so the next stepper frame restores it.
        val sigBeforeExternalWrite = dRigidRoot.appliedAttachmentTransformSignature
        assertTrue(sigBeforeExternalWrite != SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE)
        val savedTx = dRigidRoot.tx.copyOf()
        updateGlesObjectTransform(
            d = dRigidRoot,
            o = scene.get(rigidRoot.localId)!!,
            pos = Vec3(50f, 60f, 70f),
            rot = Quat.IDENTITY,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = tracker,
            scene = scene,
            attachmentScratch = attachmentScratch,
            txScratch = txScratch,
        )
        assertEquals(
            SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE,
            dRigidRoot.appliedAttachmentTransformSignature,
        )
        assertTrue(!savedTx.contentEquals(dRigidRoot.tx))

        // Next stepper frame with unchanged avatar/attachment inputs must recompute and restore d.tx.
        runStep(10L)
        assertEquals(6, transformCounts[rigidRoot.localId])
        assertEquals(sigBeforeExternalWrite, dRigidRoot.appliedAttachmentTransformSignature)
        assertTrue(savedTx.contentEquals(dRigidRoot.tx))

        // Unchanged transform write must not invalidate appliedAttachmentTransformSignature.
        updateGlesObjectTransform(
            d = dRigidRoot,
            o = scene.get(rigidRoot.localId)!!,
            pos = dRigidRoot.worldCenterPos,
            rot = dRigidRoot.worldCenterRot,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = tracker,
            scene = scene,
            attachmentScratch = attachmentScratch,
            txScratch = txScratch,
        )
        assertEquals(sigBeforeExternalWrite, dRigidRoot.appliedAttachmentTransformSignature)
    }

    @Test
    fun `60 streaming frames with 1000 drawn objects, 4 texture uploads per frame, and 2 revealing avatars avoids full rebuilds`() {
        val objectCount = 1_000
        val totalFrames = 60
        val uploadsPerFrame = 4
        val whiteTexId = 1

        // 1,000 world objects with pending diffuse textures (unique per object).
        val worldIds = LongArray(objectCount) { (it + 1).toLong() }
        val worldTexUuids = Array(objectCount) { idx -> UUID(0x7000L, idx.toLong() + 1L) }
        val worldBuffers = Array(objectCount) { makeBuffer() }
        val worldMatrices = Array(objectCount) { idx ->
            FloatArray(16).apply {
                this[0] = 1f
                this[5] = 1f
                this[10] = 1f
                this[12] = 100f + (idx % 40)
                this[13] = 100f + (idx / 40)
                this[14] = 25f
                this[15] = 1f
            }
        }

        // 2 revealing avatars + 1 rigged attachment each.
        val avatarIds = longArrayOf(20_001L, 20_002L)
        val attachmentIds = longArrayOf(21_001L, 21_002L)
        val avatarBodyBuf = makeBuffer(isRigged = true)
        val attachBuf = makeBuffer(isRigged = true)
        val avatarIdentity = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }

        // Unrelated HUD/particle textures uploaded every frame (must trigger zero patches/rebuilds).
        val hudUploads = Array(totalFrames) { frame ->
            setOf(UUID(0x9000L, frame.toLong() * 2L), UUID(0x9000L, frame.toLong() * 2L + 1L))
        }

        // Precompute deterministic 4 world texture uploads per frame.
        val frameWorldUploads = Array(totalFrames) { frame ->
            val base = frame * uploadsPerFrame
            buildSet {
                for (k in 0 until uploadsPerFrame) {
                    val _ = add(worldTexUuids[(base + k) % objectCount])
                }
            }
        }

        fun runSimulation(incremental: Boolean): Triple<Long, Long, Long> {
            val cache = RetainedGlesDrawCache<GlesMeshBuffer>(cameraCellMeters = 1.0f)
            val coord = SharedAvatarRevealCoordinator(revealDurationMs = 400L, loadTimeoutMs = 10_000L)
            val pendingIndex = GlesPendingTextureIndex()
            val residentGlIds = HashMap<UUID, Int>(objectCount)
            val affectedIds = HashSet<RegionObjectKey>(16)
            val revealIds = ArrayList<Long>(4)
            val objectScratch = ArrayList<GlesDrawItem<GlesMeshBuffer>>(4)
            val liveUniforms = FloatArray(3)
            var nextGlId = 100
            var totalItemAllocations = 0L
            val syncTimesNs = LongArray(totalFrames)

            fun emitWorldObject(idx: Int, out: MutableList<GlesDrawItem<GlesMeshBuffer>>) {
                val localId = worldIds[idx]
                val objectKey = RegionObjectKey(0L, localId)
                val texUuid = worldTexUuids[idx]
                if (incremental) pendingIndex.clearObject(objectKey)
                val glId = residentGlIds[texUuid]
                if (glId == null && incremental) {
                    pendingIndex.record(texUuid, objectKey)
                }
                val isAlpha = glId != null && (idx % 10 == 0)
                totalItemAllocations++
                val _ = out.add(
                    GlesDrawItem(
                        localId = localId,
                        mesh = worldBuffers[idx],
                        modelMatrix = worldMatrices[idx],
                        textureGlId = glId ?: whiteTexId,
                        colorR = 1f,
                        colorG = 1f,
                        colorB = 1f,
                        colorA = if (isAlpha) 0.5f else 1f,
                        isTransparent = isAlpha,
                        distSq = (idx + 1).toFloat(),
                        diffuseTextureId = texUuid,
                    ),
                )
            }

            fun emitAvatar(avIdx: Int, nowMs: Long, pending: Boolean, out: MutableList<GlesDrawItem<GlesMeshBuffer>>) {
                val avId = avatarIds[avIdx]
                val snap = coord.updateAvatar(
                    avatarLocalId = avId,
                    nowMs = nowMs,
                    worldPosZ = 25f,
                    avatarScaleZ = 1.8f,
                    hasPendingBodyTextures = pending,
                    hasPendingRiggedAttachments = false,
                    isJellyDolled = false,
                    mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                    batterySaverEnabled = false,
                    governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                )
                if (snap.phase == AvatarLoadPhase.LOADING) {
                    totalItemAllocations++
                    val _ = out.add(
                        GlesDrawItem(
                            localId = avId,
                            mesh = avatarBodyBuf,
                            modelMatrix = avatarIdentity,
                            textureGlId = whiteTexId,
                            colorR = 0.5f,
                            colorG = 0.7f,
                            colorB = 1f,
                            colorA = 0.5f,
                            isTransparent = true,
                            isSilhouette = true,
                            silhouetteRevealHeight = snap.revealWorldZ,
                            silhouettePulsePhase = snap.pulsePhase,
                        ),
                    )
                } else {
                    totalItemAllocations++
                    val _ = out.add(
                        GlesDrawItem(
                            localId = avId,
                            mesh = avatarBodyBuf,
                            modelMatrix = avatarIdentity,
                            textureGlId = 50 + avIdx,
                            colorR = 1f,
                            colorG = 1f,
                            colorB = 1f,
                            colorA = 1f,
                        ),
                    )
                    if (snap.phase == AvatarLoadPhase.REVEALING) {
                        totalItemAllocations++
                        val _ = out.add(
                            GlesDrawItem(
                                localId = avId,
                                mesh = avatarBodyBuf,
                                modelMatrix = avatarIdentity,
                                textureGlId = whiteTexId,
                                colorR = 0.5f,
                                colorG = 0.7f,
                                colorB = 1f,
                                colorA = 0.5f,
                                isTransparent = true,
                                isSilhouette = true,
                                silhouetteRevealHeight = snap.revealWorldZ,
                                silhouettePulsePhase = snap.pulsePhase,
                            ),
                        )
                    }
                }
            }

            fun emitAttachment(avIdx: Int, out: MutableList<GlesDrawItem<GlesMeshBuffer>>) {
                val avId = avatarIds[avIdx]
                if (coord.isAttachmentDisplayGated(avId)) return
                totalItemAllocations++
                val _ = out.add(
                    GlesDrawItem(
                        localId = attachmentIds[avIdx],
                        mesh = attachBuf,
                        modelMatrix = avatarIdentity,
                        textureGlId = 60 + avIdx,
                        colorR = 1f,
                        colorG = 1f,
                        colorB = 1f,
                        colorA = 1f,
                        isRigged = true,
                        skeletonGroupKey = avId,
                    ),
                )
            }

            for (frame in 0 until totalFrames) {
                val nowMs = 1_000L + frame * 16L
                // Avatar 0 finishes loading at frame 10, Avatar 1 at frame 20; both sweep for 400ms (~25 frames) into READY.
                val avPending = booleanArrayOf(frame < 10, frame < 20)
                val uploaded = if (frame == 0) emptySet() else frameWorldUploads[frame] + hudUploads[frame]
                for (texUuid in frameWorldUploads[frame]) {
                    if (frame > 0) residentGlIds[texUuid] = nextGlId++
                }

                val t0 = System.nanoTime()
                if (!incremental) {
                    // Baseline: invalidate on any upload and pass hasPendingTextures = true while streaming/revealing.
                    if (uploaded.isNotEmpty()) cache.invalidate()
                    val _ = cache.getOrRebuild(1L, true, 128f, 120f, 25f, hasPendingTextures = true) {
                        val all = ArrayList<GlesDrawItem<GlesMeshBuffer>>(objectCount + 6)
                        for (i in 0 until objectCount) emitWorldObject(i, all)
                        for (a in avatarIds.indices) {
                            emitAvatar(a, nowMs, avPending[a], all)
                            emitAttachment(a, all)
                        }
                        all
                    }
                } else {
                    affectedIds.clear()
                    coord.copyLoadingOrRevealingAvatarIds(revealIds)
                    for (avId in revealIds) {
                        val avIdx = if (avId == avatarIds[0]) 0 else 1
                        val prevPhase = coord.snapshotFor(avId).phase
                        val nextSnap = coord.updateAvatar(
                            avatarLocalId = avId,
                            nowMs = nowMs,
                            worldPosZ = 25f,
                            avatarScaleZ = 1.8f,
                            hasPendingBodyTextures = avPending[avIdx],
                            hasPendingRiggedAttachments = false,
                            isJellyDolled = false,
                            mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
                            batterySaverEnabled = false,
                            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                        )
                        if (nextSnap.phase != prevPhase) {
                            val _ = affectedIds.add(RegionObjectKey(0L, avId))
                            if (prevPhase == AvatarLoadPhase.LOADING) {
                                val _ = affectedIds.add(RegionObjectKey(0L, attachmentIds[avIdx]))
                            }
                        }
                    }
                    if (uploaded.isNotEmpty()) {
                        val _ = pendingIndex.collectAffectedObjects(uploaded, affectedIds)
                    }
                    if (affectedIds.isNotEmpty() && !cache.isDirty) {
                        for (key in affectedIds) {
                            val localId = key.localId
                            objectScratch.clear()
                            when (localId) {
                                avatarIds[0] -> emitAvatar(0, nowMs, avPending[0], objectScratch)
                                avatarIds[1] -> emitAvatar(1, nowMs, avPending[1], objectScratch)
                                attachmentIds[0] -> emitAttachment(0, objectScratch)
                                attachmentIds[1] -> emitAttachment(1, objectScratch)
                                else -> emitWorldObject((localId - 1L).toInt(), objectScratch)
                            }
                            val _ = cache.replaceObjectItems(key, objectScratch)
                        }
                    }
                    val buckets = cache.getOrRebuild(1L, true, 128f, 120f, 25f, hasPendingTextures = false) {
                        pendingIndex.clear()
                        val all = ArrayList<GlesDrawItem<GlesMeshBuffer>>(objectCount + 6)
                        for (i in 0 until objectCount) emitWorldObject(i, all)
                        for (a in avatarIds.indices) {
                            emitAvatar(a, nowMs, avPending[a], all)
                            emitAttachment(a, all)
                        }
                        all
                    }
                    // Verify live silhouette uniform reads during active frames.
                    for (item in buckets.transparent) {
                        if (item.isSilhouette) {
                            resolveLiveGlesSilhouetteUniforms(item, coord.snapshotFor(item.localId), liveUniforms)
                        }
                    }
                }
                syncTimesNs[frame] = System.nanoTime() - t0
            }

            // Both avatars must finish READY with rigged attachments ungated.
            for (avId in avatarIds) {
                assertEquals(AvatarLoadPhase.READY, coord.snapshotFor(avId).phase)
                assertFalse(coord.isAttachmentDisplayGated(avId))
            }
            if (incremental) {
                assertEquals((totalFrames - 1).toLong(), cache.reuseHits)
                assertTrue("Incremental path must patch affected objects", cache.objectPatchCount > 0L)
            }
            syncTimesNs.sort()
            val medianNs = syncTimesNs[totalFrames / 2]
            return Triple(cache.rebuildCount, totalItemAllocations, medianNs)
        }

        // Brief JIT warmup before counted runs.
        val _ = runSimulation(incremental = false)
        val _ = runSimulation(incremental = true)

        val (baselineRebuilds, baselineAllocs, baselineMedianNs) = runSimulation(incremental = false)
        val (patchedRebuilds, patchedAllocs, patchedMedianNs) = runSimulation(incremental = true)

        println(
            "GLES 60-frame streaming benchmark (1000 objects, 4 uploads/frame, 2 revealing avatars): " +
                "baseline rebuilds=$baselineRebuilds allocs=$baselineAllocs medianSync=${baselineMedianNs / 1_000}us | " +
                "patched rebuilds=$patchedRebuilds allocs=$patchedAllocs medianSync=${patchedMedianNs / 1_000}us",
        )

        assertEquals("Baseline must rebuild on every streaming frame", totalFrames.toLong(), baselineRebuilds)
        assertEquals("Patched path must rebuild only once on frame 0", 1L, patchedRebuilds)
        assertTrue(
            "Patched GlesDrawItem allocations ($patchedAllocs) must be >10x fewer than baseline ($baselineAllocs)",
            baselineAllocs >= 10L * patchedAllocs,
        )
    }

    @Test
    fun `updateGlesRiggedPoseInPlace invokes flattenBonePalette at most once on CPU-only and mixed rigged objects`() {
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val skin = AvatarBodyMesh.SKIN
        val rawFaces = AvatarBodyMesh.FACES
        val pose1 = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.2f)
        val pose2 = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.6f)
        val cpuScratch = MeshSkinner.CpuSkinScratch()
        val boundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)

        // 1. CPU-only rigged object with jointBounds and rawFaces: flattenBonePalette called once per pose update.
        val cpuBufs = rawFaces.map { makeBuffer(faceIndex = it.faceIndex, isRigged = false) }
        val cpuOnly = GlesDrawnObject(
            localId = 700L,
            signature = 1,
            faces = cpuBufs,
            apps = List(cpuBufs.size) { null },
            isGpuSkinned = false,
            riggedSkin = skin,
            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
            geometryKind = "Mesh",
        )

        var flattenCalls = 0
        var rawUploads = 0
        var legacyUploads = 0
        val countingFlatten: (app.linkpoint.core.scene.LlMesh.MeshSkin, app.linkpoint.core.scene.AvatarPose, FloatArray?) -> FloatArray =
            { s, p, prev ->
                flattenCalls++
                tracker.flattenBonePalette(s, p, prev)
            }
        val rawUploader = GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader { _, vertexCount, _, _, _, _, _, _, _ ->
            assertTrue(vertexCount > 0)
            rawUploads++
        }

        assertFalse(
            updateGlesRiggedPoseInPlace(
                d = cpuOnly,
                skin = skin,
                pose = pose1,
                rawFaces = rawFaces,
                flattenBonePalette = countingFlatten,
                boundsScratch = boundsScratch,
                updateStaticVertices = { _, _ -> legacyUploads++ },
                cpuSkinScratch = cpuScratch,
                updateStaticVerticesRaw = rawUploader,
            ),
        )
        assertEquals("CPU-only pose update must call flattenBonePalette exactly once", 1, flattenCalls)
        assertEquals(rawFaces.size, rawUploads)
        assertEquals(0, legacyUploads)

        val boneScratchRef = cpuOnly.boneScratch!!
        val posScratchRef = cpuScratch.positions
        val nrmScratchRef = cpuScratch.normals
        val nrmMatScratchRef = cpuScratch.normalMatrices

        flattenCalls = 0
        rawUploads = 0
        assertFalse(
            updateGlesRiggedPoseInPlace(
                d = cpuOnly,
                skin = skin,
                pose = pose2,
                rawFaces = rawFaces,
                flattenBonePalette = countingFlatten,
                boundsScratch = boundsScratch,
                updateStaticVertices = { _, _ -> legacyUploads++ },
                cpuSkinScratch = cpuScratch,
                updateStaticVerticesRaw = rawUploader,
            ),
        )
        assertEquals("Second CPU-only pose update must call flattenBonePalette once", 1, flattenCalls)
        assertEquals(rawFaces.size, rawUploads)
        assertSame("boneScratch must be reused across CPU-only frames", boneScratchRef, cpuOnly.boneScratch)
        assertSame("cpuSkinScratch.positions must be reused", posScratchRef, cpuScratch.positions)
        assertSame("cpuSkinScratch.normals must be reused", nrmScratchRef, cpuScratch.normals)
        assertSame("cpuSkinScratch.normalMatrices must be reused", nrmMatScratchRef, cpuScratch.normalMatrices)

        // 2. CPU-only object with neither jointBounds nor rawFaces: 0 flattenBonePalette calls.
        val cpuEmpty = GlesDrawnObject(
            localId = 701L,
            signature = 1,
            faces = cpuBufs,
            apps = List(cpuBufs.size) { null },
            isGpuSkinned = false,
            jointBounds = null,
        )
        flattenCalls = 0
        assertFalse(
            updateGlesRiggedPoseInPlace(
                d = cpuEmpty,
                skin = skin,
                pose = pose1,
                rawFaces = null,
                flattenBonePalette = countingFlatten,
                boundsScratch = boundsScratch,
                updateStaticVertices = { _, _ -> legacyUploads++ },
                cpuSkinScratch = cpuScratch,
                updateStaticVerticesRaw = rawUploader,
            ),
        )
        assertEquals(0, flattenCalls)

        // 3. Mixed GPU + CPU rigged object (face 0 GPU-compacted, face 1 CPU fallback):
        // flattenBonePalette called once per pose update, zero copyOfRange or legacy allocations.
        val compacted0 = MeshSkinner.compactFaceJoints(rawFaces[0], skin.jointNames.size, 56)!!
        val mixedBufs = listOf(
            makeBuffer(faceIndex = rawFaces[0].faceIndex, isRigged = true),
            makeBuffer(faceIndex = rawFaces[1].faceIndex, isRigged = false),
        )
        val mixedObj = GlesDrawnObject(
            localId = 702L,
            signature = 1,
            faces = mixedBufs,
            apps = listOf(null, null),
            isGpuSkinned = true,
            boneCount = compacted0.boneCount,
            faceActiveJoints = listOf(compacted0.activeJointIndices, null),
            faceBoneCounts = intArrayOf(compacted0.boneCount, 0),
            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
            geometryKind = "Mesh",
        )
        val mixedRawFaces: List<app.linkpoint.core.scene.MeshFace?> = listOf(null, rawFaces[1])

        flattenCalls = 0
        rawUploads = 0
        assertTrue(
            "Initial mixed pose update allocates boneScratch/faceBoneScratch",
            updateGlesRiggedPoseInPlace(
                d = mixedObj,
                skin = skin,
                pose = pose1,
                rawFaces = mixedRawFaces,
                flattenBonePalette = countingFlatten,
                boundsScratch = boundsScratch,
                updateStaticVertices = { _, _ -> legacyUploads++ },
                cpuSkinScratch = cpuScratch,
                updateStaticVerticesRaw = rawUploader,
            ),
        )
        assertEquals("Mixed pose update must call flattenBonePalette exactly once", 1, flattenCalls)
        assertEquals("Only the CPU fallback face should upload static vertices", 1, rawUploads)
        assertEquals(0, legacyUploads)

        val mixedBoneRef = mixedObj.boneScratch!!
        val mixedFaceBoneRef = mixedObj.faceBoneScratch!![0]!!
        flattenCalls = 0
        rawUploads = 0
        assertFalse(
            "Steady-state mixed pose update must not reallocate scratch arrays",
            updateGlesRiggedPoseInPlace(
                d = mixedObj,
                skin = skin,
                pose = pose2,
                rawFaces = mixedRawFaces,
                flattenBonePalette = countingFlatten,
                boundsScratch = boundsScratch,
                updateStaticVertices = { _, _ -> legacyUploads++ },
                cpuSkinScratch = cpuScratch,
                updateStaticVerticesRaw = rawUploader,
            ),
        )
        assertEquals("Steady-state mixed pose update must call flattenBonePalette once", 1, flattenCalls)
        assertEquals(1, rawUploads)
        assertSame(mixedBoneRef, mixedObj.boneScratch)
        assertSame(mixedFaceBoneRef, mixedObj.faceBoneScratch!![0])
    }

    @Test
    fun glesResolveAvatarSkinDistancesRespectsTierBudgetBatterySaverDrawDistanceAndFloors() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (budget in listOf(AdaptiveFrameGovernor.BudgetTier.FULL, AdaptiveFrameGovernor.BudgetTier.BALANCED)) {
                val normal = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
                    deviceTier = tier,
                    budgetTier = budget,
                    batterySaverEnabled = false,
                    drawDistanceMeters = 128f,
                )
                assertEquals(GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_SKIN_DISTANCE, normal.cpuDistanceMeters, 0.001f)
                assertEquals(GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_GPU_SKIN_DISTANCE, normal.gpuDistanceMeters, 0.001f)
                assertEquals(48f, normal.activeDistanceMeters(gpuSkinningEnabled = false), 0.001f)
                assertEquals(96f, normal.activeDistanceMeters(gpuSkinningEnabled = true), 0.001f)
            }
        }

        val constrained = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            drawDistanceMeters = 128f,
        )
        assertEquals(36f, constrained.cpuDistanceMeters, 0.001f)
        assertEquals(72f, constrained.gpuDistanceMeters, 0.001f)

        val conserve = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaverEnabled = false,
            drawDistanceMeters = 128f,
        )
        assertEquals(36f, conserve.cpuDistanceMeters, 0.001f)
        assertEquals(72f, conserve.gpuDistanceMeters, 0.001f)

        val conserveProtectAvatars = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaverEnabled = false,
            drawDistanceMeters = 128f,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals(48f * 0.85f, conserveProtectAvatars.cpuDistanceMeters, 0.001f)
        assertEquals(96f * 0.85f, conserveProtectAvatars.gpuDistanceMeters, 0.001f)
        assertEquals(
            WorldRenderOptimization.resolveAvatarSkinDistances(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                batterySaverEnabled = false,
                drawDistanceMeters = 128f,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            conserveProtectAvatars,
        )

        val conserveProtectWorld = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaverEnabled = false,
            drawDistanceMeters = 128f,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertEquals(36f, conserveProtectWorld.cpuDistanceMeters, 0.001f)
        assertEquals(72f, conserveProtectWorld.gpuDistanceMeters, 0.001f)

        val batterySaver = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = true,
            drawDistanceMeters = 128f,
        )
        assertEquals(31.2f, batterySaver.cpuDistanceMeters, 0.001f)
        assertEquals(62.4f, batterySaver.gpuDistanceMeters, 0.001f)

        // Stacked pressure respects 16m CPU / 24m GPU minimum floors when draw distance allows.
        val stacked = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaverEnabled = true,
            drawDistanceMeters = 128f,
        )
        assertEquals(48f * 0.75f * 0.75f * 0.65f, stacked.cpuDistanceMeters, 0.001f)
        assertEquals(96f * 0.75f * 0.75f * 0.65f, stacked.gpuDistanceMeters, 0.001f)
        assertTrue(stacked.cpuDistanceMeters >= WorldRenderOptimization.AVATAR_SKIN_MIN_CPU_DISTANCE_METERS)
        assertTrue(stacked.gpuDistanceMeters >= WorldRenderOptimization.AVATAR_SKIN_MIN_GPU_DISTANCE_METERS)

        // Short draw distance clamps GPU-only (64m), both (32m), and below-floor (12m).
        val draw64 = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            drawDistanceMeters = 64f,
        )
        assertEquals(48f, draw64.cpuDistanceMeters, 0.001f)
        assertEquals(64f, draw64.gpuDistanceMeters, 0.001f)

        val draw32 = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            drawDistanceMeters = 32f,
        )
        assertEquals(32f, draw32.cpuDistanceMeters, 0.001f)
        assertEquals(32f, draw32.gpuDistanceMeters, 0.001f)

        val draw12 = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaverEnabled = true,
            drawDistanceMeters = 12f,
        )
        assertEquals(12f, draw12.cpuDistanceMeters, 0.001f)
        assertEquals(12f, draw12.gpuDistanceMeters, 0.001f)
    }

    @Test
    fun glesDynamicGeometryStepperRespectsAdaptiveSkinDistancesForConstrainedConserveBatterySaverAndShortDraw() {
        data class Case(
            val label: String,
            val deviceTier: DeviceTier,
            val budgetTier: AdaptiveFrameGovernor.BudgetTier,
            val batterySaver: Boolean,
            val drawDistance: Float,
            val cpuInsideDist: Float,
            val cpuOutsideDist: Float,
            val gpuInsideDist: Float,
            val gpuOutsideDist: Float,
        )

        val cases = listOf(
            // CONSTRAINED: 36m CPU / 72m GPU
            Case("CONSTRAINED", DeviceTier.CONSTRAINED, AdaptiveFrameGovernor.BudgetTier.FULL, false, 128f, 34f, 40f, 70f, 80f),
            // CONSERVE: 36m CPU / 72m GPU
            Case("CONSERVE", DeviceTier.STANDARD, AdaptiveFrameGovernor.BudgetTier.CONSERVE, false, 128f, 34f, 40f, 70f, 80f),
            // Battery Saver: 31.2m CPU / 62.4m GPU
            Case("Battery Saver", DeviceTier.STANDARD, AdaptiveFrameGovernor.BudgetTier.FULL, true, 128f, 30f, 35f, 60f, 68f),
            // Short draw distance: 28m CPU / 28m GPU
            Case("Short draw 28m", DeviceTier.STANDARD, AdaptiveFrameGovernor.BudgetTier.FULL, false, 28f, 26f, 32f, 26f, 32f),
            // Stacked CONSTRAINED + CONSERVE + Battery Saver: 17.55m CPU / 35.1m GPU (above 16m / 24m floors)
            Case("Stacked floors", DeviceTier.CONSTRAINED, AdaptiveFrameGovernor.BudgetTier.CONSERVE, true, 128f, 16f, 20f, 24f, 40f),
        )

        for (c in cases) {
            val skinDistances = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
                deviceTier = c.deviceTier,
                budgetTier = c.budgetTier,
                batterySaverEnabled = c.batterySaver,
                drawDistanceMeters = c.drawDistance,
            )

            val scene = SceneStore()
            val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
            val cpuInsideAv = makeAvatarObject(localId = 1L, pos = Vec3(c.cpuInsideDist, 0f, 25f))
            val cpuOutsideAv = makeAvatarObject(localId = 2L, pos = Vec3(c.cpuOutsideDist, 0f, 25f))
            val gpuInsideAv = makeAvatarObject(localId = 3L, pos = Vec3(c.gpuInsideDist, 0f, 25f))
            val gpuOutsideAv = makeAvatarObject(localId = 4L, pos = Vec3(c.gpuOutsideDist, 0f, 25f))
            val selfFarAv = makeAvatarObject(localId = 5L, pos = Vec3(120f, 0f, 25f))
            val gpuOutsideAttach = SimObject(
                localId = 104L,
                fullId = UUID(0x7000L, 104L),
                parentId = gpuOutsideAv.localId,
                pcode = PCode.PRIM,
                attachmentPoint = 5,
            )
            listOf(cpuInsideAv, cpuOutsideAv, gpuInsideAv, gpuOutsideAv, selfFarAv, gpuOutsideAttach).forEach {
                scene.putForTest(it)
            }

            // Initial pose update so every avatar has an initial pose state.
            tracker.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = 1_000_000_000L,
                ownAvatarId = selfFarAv.fullId,
                cameraPos = Vec3(0f, 0f, 25f),
                batterySaverEnabled = c.batterySaver,
                governorTier = c.budgetTier,
                maxSkinDistanceMeters = skinDistances.activeDistanceMeters(gpuSkinningEnabled = true),
            )

            val dCpuInside = makeCpuSkinnedAvatarDrawn(cpuInsideAv.localId).apply { appliedPoseRevision = 1L }
            val dCpuOutside = makeCpuSkinnedAvatarDrawn(cpuOutsideAv.localId).apply { appliedPoseRevision = 1L }
            val dGpuInside = makeGpuSkinnedAvatarDrawn(gpuInsideAv.localId).apply { appliedPoseRevision = 1L }
            val dGpuOutside = makeGpuSkinnedAvatarDrawn(gpuOutsideAv.localId).apply { appliedPoseRevision = 1L }
            val dSelfFar = GlesDrawnObject(
                localId = selfFarAv.localId,
                signature = 1,
                faces = AvatarBodyMesh.FACES.map { makeBuffer(faceIndex = it.faceIndex, isRigged = false) },
                apps = List(AvatarBodyMesh.FACES.size) { null },
                ownsFaces = false,
                ownerAvatarLocalId = selfFarAv.localId,
                isGpuSkinned = false,
                isSelfAvatar = true,
                geometryKind = "AvatarBody",
            ).apply { appliedPoseRevision = 1L }
            val dGpuOutsideAttach = GlesDrawnObject(
                localId = gpuOutsideAttach.localId,
                signature = 1,
                faces = listOf(makeBuffer(isRigged = true)),
                apps = listOf(null),
                ownsFaces = false,
                ownerAvatarLocalId = gpuOutsideAv.localId,
                isBodyAttachment = true,
                isRiggedAttachment = true,
                isGpuSkinned = true,
                riggedSkin = AvatarBodyMesh.SKIN,
            ).apply { appliedPoseRevision = 1L }

            val drawn = mapOf(
                cpuInsideAv.localId to dCpuInside,
                cpuOutsideAv.localId to dCpuOutside,
                gpuInsideAv.localId to dGpuInside,
                gpuOutsideAv.localId to dGpuOutside,
                selfFarAv.localId to dSelfFar,
                gpuOutsideAttach.localId to dGpuOutsideAttach,
            )

            listOf(cpuInsideAv, cpuOutsideAv, gpuInsideAv, gpuOutsideAv, selfFarAv).forEach { av ->
                tracker.stateFor(av.localId)!!.poseRevision = 2L
            }

            val gpuReskinned = mutableSetOf<Long>()
            val cpuReskinned = mutableSetOf<Long>()
            val cpuFaceToLocalId = mapOf(
                dCpuInside.faces[0] to cpuInsideAv.localId,
                dCpuOutside.faces[0] to cpuOutsideAv.localId,
                dSelfFar.faces[0] to selfFarAv.localId,
            )

            val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = drawn.keys,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = 1_016_000_000L,
                elapsedSeconds = 0.016f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { d, _, _, _ ->
                    gpuReskinned += d.localId
                    false
                },
                updateStaticVertices = { buf, _ ->
                    cpuFaceToLocalId[buf]?.let { cpuReskinned += it }
                },
                camPos = floatArrayOf(0f, 0f, 25f),
                maxSkinDistance = skinDistances.cpuDistanceMeters,
                maxGpuSkinDistance = skinDistances.gpuDistanceMeters,
            )

            assertTrue("${c.label}: CPU avatar inside cutoff (${c.cpuInsideDist}m) must reskin", cpuInsideAv.localId in cpuReskinned)
            assertFalse("${c.label}: CPU avatar outside cutoff (${c.cpuOutsideDist}m) must skip reskin", cpuOutsideAv.localId in cpuReskinned)
            assertTrue("${c.label}: GPU avatar inside cutoff (${c.gpuInsideDist}m) must reskin", gpuInsideAv.localId in gpuReskinned)
            assertFalse("${c.label}: GPU avatar outside cutoff (${c.gpuOutsideDist}m) must skip reskin", gpuOutsideAv.localId in gpuReskinned)
            assertFalse("${c.label}: GPU rigged attachment outside cutoff (${c.gpuOutsideDist}m) must skip reskin", gpuOutsideAttach.localId in gpuReskinned)
            assertTrue("${c.label}: Self avatar beyond cutoff must remain exempt and reskin", selfFarAv.localId in cpuReskinned)
        }
    }

    @Test
    fun nonGpuSkinnedSystemAvatarUsesPooledCompactedRawUploadAndUpdatesPosedBounds() {
        val scene = SceneStore()
        val av = makeAvatarObject(localId = 801L, pos = Vec3(128f, 128f, 25f))
        scene.putForTest(av)

        val tracker = SharedAvatarPoseCoordinator()
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val compacted = AvatarBodyMesh.COMPACTED_MESH
        val bufs = compacted.faces.map { face ->
            GlesMeshBuffer(
                vbo = face.faceIndex + 1,
                ibo = face.faceIndex + 101,
                indexCount = face.indices.size,
                indexType = 0x1403,
                vertexCount = face.vertexCount,
                faceIndex = face.faceIndex,
                isRigged = false,
                boundsCenter = Vec3.ZERO,
                boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            )
        }
        val drawnAvatar = GlesDrawnObject(
            localId = av.localId,
            signature = 1,
            faces = bufs,
            apps = List(bufs.size) { null },
            ownsFaces = true,
            ownerAvatarLocalId = av.localId,
            jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
            isGpuSkinned = false,
            geometryKind = "AvatarBody",
            localHalfExtents = Vec3(0.1f, 0.1f, 0.1f),
        ).apply {
            appliedScale = Vec3(1f, 1f, 1f)
            appliedPoseRevision = -1L
        }
        val drawn = mapOf(av.localId to drawnAvatar)
        val animatedIds = setOf(av.localId)
        val cpuScratch = MeshSkinner.CpuSkinScratch()
        val boundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)

        val uploadedPositions = HashMap<Int, FloatArray>()
        val uploadedNormals = HashMap<Int, FloatArray>()
        var rawUploadCalls = 0
        var legacyUploadCalls = 0
        val rawUploader = GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader { buf, vertexCount, positions, normals, _, _, _, _, _ ->
            rawUploadCalls++
            uploadedPositions[buf.faceIndex] = positions.copyOf(vertexCount * 3)
            uploadedNormals[buf.faceIndex] = normals.copyOf(vertexCount * 3)
        }

        val poses = listOf(
            AvatarRig.computePose(avatarScaleZ = 1.80f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.25f),
            AvatarRig.computePose(avatarScaleZ = 2.15f, motion = AvatarMotionPose.RUN, phaseSeconds = 0.70f),
            AvatarRig.computePose(avatarScaleZ = 1.55f, motion = AvatarMotionPose.SIT, phaseSeconds = 0.40f),
        )

        var warmedBoneScratch: FloatArray? = null
        var warmedPosScratch: FloatArray? = null
        var warmedNrmScratch: FloatArray? = null
        var warmedNrmMatScratch: FloatArray? = null

        for ((idx, pose) in poses.withIndex()) {
            val st = tracker.stateFor(av.localId)!!
            st.pose = pose
            st.poseRevision += 1L
            rawUploadCalls = 0
            uploadedPositions.clear()
            uploadedNormals.clear()
            val passesBefore = cpuScratch.normalMatrixPasses
            val inversionsBefore = cpuScratch.normalMatrixInversions

            val invalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = animatedIds,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = 1_100_000_000L + idx * 16_000_000L,
                elapsedSeconds = idx * 0.016f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { _, _, _, _ -> error("Non-GPU system avatar must not call updateRiggedPose") },
                updateStaticVertices = { _, _ -> legacyUploadCalls++ },
                updateStaticVerticesRaw = rawUploader,
                cpuSkinScratch = cpuScratch,
                posedBoundsScratch = boundsScratch,
            )

            assertFalse("In-place CPU avatar skinning must not invalidate retained draw cache", invalidated)
            assertEquals("Every system avatar face must upload via raw vertex path", compacted.faces.size, rawUploadCalls)
            assertEquals("Legacy updateStaticVertices must not be called when scratch + raw uploader are provided", 0, legacyUploadCalls)
            assertEquals("Normal matrices must be computed once per pose", passesBefore + 1, cpuScratch.normalMatrixPasses)
            assertEquals(
                "Normal matrix inversions must cover only compacted active joints",
                inversionsBefore + compacted.boneCount,
                cpuScratch.normalMatrixInversions,
            )

            // Verify bit-for-bit vertex position & normal parity with AvatarBodyMesh.skinFor.
            val expectedFaces = AvatarBodyMesh.skinFor(pose)
            for (face in expectedFaces) {
                val gotPos = uploadedPositions.getValue(face.faceIndex)
                val gotNrm = uploadedNormals.getValue(face.faceIndex)
                assertEquals(face.positions.size, gotPos.size)
                assertEquals(face.normals.size, gotNrm.size)
                for (k in face.positions.indices) {
                    assertEquals("Pose $idx face ${face.faceIndex} pos[$k]", face.positions[k].toBits(), gotPos[k].toBits())
                    assertEquals("Pose $idx face ${face.faceIndex} nrm[$k]", face.normals[k].toBits(), gotNrm[k].toBits())
                }
            }

            // Verify posed bounds were updated from AvatarBodyMesh.COMPACTED_JOINT_BOUNDS.
            val expectedBounds = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
            assertTrue(MeshSkinner.evaluatePosedBounds(AvatarBodyMesh.COMPACTED_JOINT_BOUNDS, drawnAvatar.boneScratch!!, expectedBounds))
            val expHx = kotlin.math.abs(expectedBounds[0]) + kotlin.math.abs(expectedBounds[3])
            val expHy = kotlin.math.abs(expectedBounds[1]) + kotlin.math.abs(expectedBounds[4])
            val expHz = kotlin.math.abs(expectedBounds[2]) + kotlin.math.abs(expectedBounds[5])
            assertEquals(expHx, drawnAvatar.localHalfExtents.x, 1e-4f)
            assertEquals(expHy, drawnAvatar.localHalfExtents.y, 1e-4f)
            assertEquals(expHz, drawnAvatar.localHalfExtents.z, 1e-4f)
            assertEquals(expHz, drawnAvatar.worldHalfExtents.z, 1e-4f)

            if (idx == 0) {
                warmedBoneScratch = drawnAvatar.boneScratch
                warmedPosScratch = cpuScratch.positions
                warmedNrmScratch = cpuScratch.normals
                warmedNrmMatScratch = cpuScratch.normalMatrices
                assertEquals(compacted.boneCount * 16, warmedBoneScratch!!.size)
            } else {
                assertSame("Compacted palette array must be reused without reallocation", warmedBoneScratch, drawnAvatar.boneScratch)
                assertSame("positions scratch must be reused without reallocation", warmedPosScratch, cpuScratch.positions)
                assertSame("normals scratch must be reused without reallocation", warmedNrmScratch, cpuScratch.normals)
                assertSame("normalMatrices scratch must be reused without reallocation", warmedNrmMatScratch, cpuScratch.normalMatrices)
            }
        }

        // Backward compatibility: omitting cpuSkinScratch or updateStaticVerticesRaw falls back cleanly.
        val st = tracker.stateFor(av.localId)!!
        st.poseRevision += 1L
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = animatedIds,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_200_000_000L,
            elapsedSeconds = 0.1f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> legacyUploadCalls++ },
        )
        assertEquals("Fallback path must upload all faces via updateStaticVertices", compacted.faces.size, legacyUploadCalls)
    }

    @Test
    fun riggedTransparentAttachmentSignalsSortDirtyOnlyWhenPosedCenterMovesBeyondThreshold() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val av = makeAvatarObject(localId = 9001L, pos = Vec3(0f, 0f, 25f))
        val transAtt = SimObject(
            localId = 9002L,
            fullId = UUID(0x9000L, 9002L),
            parentId = av.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 1,
        )
        val opaqueAtt = SimObject(
            localId = 9003L,
            fullId = UUID(0x9000L, 9003L),
            parentId = av.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 2,
        )
        scene.putForTest(av)
        scene.putForTest(transAtt)
        scene.putForTest(opaqueAtt)
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(0f, 0f, 25f),
        )

        val dTrans = GlesDrawnObject(
            localId = transAtt.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = av.localId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        ).apply {
            hasTransparentFace = true
            hasLocalPosedCenter = true
            localPosedCenter[0] = 0f
            localPosedCenter[1] = 0f
            localPosedCenter[2] = 1.6f
        }
        val dOpaque = GlesDrawnObject(
            localId = opaqueAtt.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = av.localId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        ).apply {
            hasTransparentFace = false
            hasLocalPosedCenter = true
            localPosedCenter[0] = 0f
            localPosedCenter[1] = 0f
            localPosedCenter[2] = 1.0f
        }
        val drawn = mapOf(transAtt.localId to dTrans, opaqueAtt.localId to dOpaque)
        var transparentSortDirtyCalls = 0
        var nextCenterOffsetX = 0.03f // <= 0.05m threshold

        fun stepOnce(nowNanos: Long) {
            tracker.stateFor(av.localId)!!.poseRevision += 1L
            val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
                drawn = drawn,
                animatedDrawnIds = drawn.keys,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = nowNanos,
                elapsedSeconds = 0.016f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { d, _, _, _ ->
                    d.localPosedCenter[0] += nextCenterOffsetX
                    d.hasLocalPosedCenter = true
                    false
                },
                updateStaticVertices = { _, _ -> },
                camPos = floatArrayOf(0f, 0f, 25f),
                onTransparentSortDirty = { transparentSortDirtyCalls++ },
            )
        }

        // Sub-threshold movement (0.03m <= 0.05m) must not dirty transparent sort.
        stepOnce(1_016_000_000L)
        assertEquals(0, transparentSortDirtyCalls)

        // Above-threshold movement (0.08m > 0.05m) must dirty transparent sort once (only for transparent item).
        nextCenterOffsetX = 0.08f
        stepOnce(1_032_000_000L)
        assertEquals(1, transparentSortDirtyCalls)
    }

    @Test
    fun occludedDynamicObjectsSkipSkinningUploadsAndShadowMotion() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val index = GlesDynamicDrawnIndex()

        val gpuAv = makeAvatarObject(localId = 9101L, pos = Vec3(128f, 128f, 25f))
        val cpuAv = makeAvatarObject(localId = 9102L, pos = Vec3(130f, 128f, 25f))
        val riggedAttach = SimObject(
            localId = 9103L,
            fullId = UUID(0x9100L, 9103L),
            parentId = gpuAv.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 10,
        )
        val animesh = SimObject(
            localId = 9104L,
            fullId = UUID(0x9100L, 9104L),
            pcode = PCode.PRIM,
            position = Vec3(132f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID(0x9101L, 9104L), type = 5),
        )
        val flexPrim = makeStaticPrim(
            localId = 9105L,
            pos = Vec3(128f, 130f, 25f),
            flexible = FlexibleParams(),
        )
        listOf(gpuAv, cpuAv, riggedAttach, animesh, flexPrim).forEach { scene.putForTest(it) }

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val dGpuAv = makeGpuSkinnedAvatarDrawn(gpuAv.localId)
        val dCpuAv = makeCpuSkinnedAvatarDrawn(cpuAv.localId)
        val dRigged = GlesDrawnObject(
            localId = riggedAttach.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = gpuAv.localId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val dAnimesh = GlesDrawnObject(
            localId = animesh.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            animeshRootLocalId = animesh.localId,
            isAnimesh = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val flexFaces = PrimVolume.build(PrimParams()).faces
        val dFlex = GlesDrawnObject(
            localId = flexPrim.localId,
            signature = 2,
            faces = flexFaces.map { makeBuffer(faceIndex = it.faceIndex) },
            apps = List(flexFaces.size) { null },
            baseFlexMesh = flexFaces,
        ).apply {
            worldCenterPos = flexPrim.position
        }

        val drawn = linkedMapOf(
            gpuAv.localId to dGpuAv,
            cpuAv.localId to dCpuAv,
            riggedAttach.localId to dRigged,
            animesh.localId to dAnimesh,
            flexPrim.localId to dFlex,
        )
        index.register(gpuAv, dGpuAv)
        index.register(cpuAv, dCpuAv)
        index.register(riggedAttach, dRigged)
        index.register(animesh, dAnimesh)
        index.register(flexPrim, dFlex)

        // Mutate pose, morph, and JellyDoll state while every dynamic object is occluded.
        tracker.stateFor(gpuAv.localId)!!.apply {
            poseRevision += 1L
            vertexMorphRevision += 1L
        }
        tracker.stateFor(cpuAv.localId)!!.apply {
            poseRevision += 1L
            jellyDolled = true
        }
        tracker.animeshStateFor(animesh.localId)!!.poseRevision += 1L
        drawn.values.forEach { it.hiddenByOcclusion = true }

        var transformUpdates = 0
        var riggedPoseUpdates = 0
        var riggedVertexUploads = 0
        var staticVertexUploads = 0
        var shadowMotionCalls = 0
        var transparentSortDirtyCalls = 0

        val invalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = index.animatedDrawnIds,
            flexDrawnIds = index.flexDrawnIds,
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.5f,
            updateObjectTransform = { _, _, _, _, _, _ -> transformUpdates++ },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> staticVertexUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            onDynamicShadowMotion = { shadowMotionCalls++ },
            onTransparentSortDirty = { transparentSortDirtyCalls++ },
            updateRiggedVertices = { _, _, _ -> riggedVertexUploads++ },
        )

        assertFalse("Occluded JellyDoll change must not invalidate draw cache", invalidated)
        assertEquals(0, transformUpdates)
        assertEquals(0, riggedPoseUpdates)
        assertEquals(0, riggedVertexUploads)
        assertEquals(0, staticVertexUploads)
        assertEquals(0, shadowMotionCalls)
        assertEquals(0, transparentSortDirtyCalls)
        assertEquals(-1L, dGpuAv.appliedPoseRevision)
        assertEquals(0L, dGpuAv.appliedVertexMorphRevision)
        assertFalse(dCpuAv.appliedJellyDoll)
        assertEquals(-1L, dRigged.appliedPoseRevision)
        assertEquals(-1L, dAnimesh.appliedPoseRevision)
    }

    @Test
    fun unoccludingDynamicObjectsResyncsPoseMorphJellyDollAndStaggeredFlexiOnFirstVisibleFrame() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val index = GlesDynamicDrawnIndex()

        val gpuAv = makeAvatarObject(localId = 9201L, pos = Vec3(128f, 128f, 25f))
        val riggedAttach = SimObject(
            localId = 9202L,
            fullId = UUID(0x9200L, 9202L),
            parentId = gpuAv.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 10,
        )
        val animesh = SimObject(
            localId = 9203L,
            fullId = UUID(0x9200L, 9203L),
            pcode = PCode.PRIM,
            position = Vec3(132f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID(0x9201L, 9203L), type = 5),
        )
        // localId 9204 % 4 == 0, so frameIndex = 1 is a non-matching staggered slot for divisor 4.
        val flexPrim = makeStaticPrim(
            localId = 9204L,
            pos = Vec3(128f, 130f, 25f),
            flexible = FlexibleParams(),
        )
        listOf(gpuAv, riggedAttach, animesh, flexPrim).forEach { scene.putForTest(it) }

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )

        val skin = AvatarBodyMesh.SKIN
        val compacted = AvatarBodyMesh.FACES.map { MeshSkinner.compactFaceJoints(it, skin.jointNames.size, 56)!! }
        val avBufs = compacted.map { makeBuffer(faceIndex = it.face.faceIndex, isRigged = true) }
        val activeJoints = compacted.map { it.activeJointIndices }
        val boneCounts = IntArray(avBufs.size) { idx -> activeJoints[idx].size }
        val dGpuAv = GlesDrawnObject(
            localId = gpuAv.localId,
            signature = 1,
            faces = avBufs,
            apps = List(avBufs.size) { null },
            ownsFaces = true,
            ownerAvatarLocalId = gpuAv.localId,
            isGpuSkinned = true,
            boneCount = boneCounts.maxOrNull() ?: 0,
            faceActiveJoints = activeJoints,
            faceBoneCounts = boneCounts,
            geometryKind = "AvatarBody",
        )
        val dRigged = GlesDrawnObject(
            localId = riggedAttach.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            ownerAvatarLocalId = gpuAv.localId,
            isBodyAttachment = true,
            isRiggedAttachment = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val dAnimesh = GlesDrawnObject(
            localId = animesh.localId,
            signature = 1,
            faces = listOf(makeBuffer(isRigged = true)),
            apps = listOf(null),
            animeshRootLocalId = animesh.localId,
            isAnimesh = true,
            isGpuSkinned = true,
            riggedSkin = AvatarBodyMesh.SKIN,
        )
        val flexFaces = PrimVolume.build(PrimParams()).faces
        val dFlex = GlesDrawnObject(
            localId = flexPrim.localId,
            signature = 2,
            faces = flexFaces.map { makeBuffer(faceIndex = it.faceIndex) },
            apps = List(flexFaces.size) { null },
            baseFlexMesh = flexFaces,
        ).apply {
            worldCenterPos = flexPrim.position
        }

        val drawn = linkedMapOf(
            gpuAv.localId to dGpuAv,
            riggedAttach.localId to dRigged,
            animesh.localId to dAnimesh,
            flexPrim.localId to dFlex,
        )
        index.register(gpuAv, dGpuAv)
        index.register(riggedAttach, dRigged)
        index.register(animesh, dAnimesh)
        index.register(flexPrim, dFlex)

        val staggeredDivisor = SharedFlexiblePrimPolicy.BATTERY_SAVER_STEP_DIVISOR
        val nonMatchingFrameIndex = 1L
        assertFalse(
            SharedFlexiblePrimPolicy.shouldStepOnFrame(flexPrim.localId, nonMatchingFrameIndex, staggeredDivisor),
        )

        // Baseline visible step initializes applied revisions.
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = index.animatedDrawnIds,
            flexDrawnIds = index.flexDrawnIds,
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(128f, 120f, 25f),
            frameIndex = 0L,
            flexiStepDivisor = SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR,
            updateRiggedVertices = { _, _, _ -> },
        )

        // Occlude all dynamic objects and advance pose + morph while occluded.
        drawn.values.forEach { it.hiddenByOcclusion = true }
        val avState = tracker.stateFor(gpuAv.localId)!!
        val animeshState = tracker.animeshStateFor(animesh.localId)!!
        avState.poseRevision += 1L
        avState.vertexMorphRevision += 1L
        animeshState.poseRevision += 1L

        var riggedPoseUpdates = 0
        var riggedVertexUploads = 0
        var staticVertexUploads = 0
        var shadowMotionCalls = 0
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = index.animatedDrawnIds,
            flexDrawnIds = index.flexDrawnIds,
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            elapsedSeconds = 0.5f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> staticVertexUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            frameIndex = nonMatchingFrameIndex,
            flexiStepDivisor = staggeredDivisor,
            onDynamicShadowMotion = { shadowMotionCalls++ },
            updateRiggedVertices = { _, _, _ -> riggedVertexUploads++ },
        )
        assertEquals(0, riggedPoseUpdates)
        assertEquals(0, riggedVertexUploads)
        assertEquals(0, staticVertexUploads)
        assertEquals(0, shadowMotionCalls)

        // Unocclude: scene sync clears hiddenByOcclusion and flags needsFlexiResync on flexible prims.
        drawn.values.forEach { it.hiddenByOcclusion = false }
        dFlex.needsFlexiResync = true

        val reskinnedIds = HashSet<Long>()
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = index.animatedDrawnIds,
            flexDrawnIds = index.flexDrawnIds,
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_048_000_000L,
            elapsedSeconds = 1.0f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                reskinnedIds += d.localId
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> staticVertexUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            frameIndex = nonMatchingFrameIndex,
            flexiStepDivisor = staggeredDivisor,
            onDynamicShadowMotion = { shadowMotionCalls++ },
            updateRiggedVertices = { _, _, _ -> riggedVertexUploads++ },
        )

        assertEquals(setOf(gpuAv.localId, riggedAttach.localId, animesh.localId), reskinnedIds)
        assertEquals(avState.poseRevision, dGpuAv.appliedPoseRevision)
        assertEquals(avState.vertexMorphRevision, dGpuAv.appliedVertexMorphRevision)
        assertEquals(avState.poseRevision, dRigged.appliedPoseRevision)
        assertEquals(animeshState.poseRevision, dAnimesh.appliedPoseRevision)
        assertEquals("Owned GPU avatar faces must receive morphed bind vertices on unocclusion", avBufs.size, riggedVertexUploads)
        assertEquals("Staggered flexi prim must resync immediately on first visible frame", flexFaces.size, staticVertexUploads)
        assertFalse("needsFlexiResync must be cleared after the first visible frame check", dFlex.needsFlexiResync)
        assertEquals("All 4 resynced dynamic objects must notify shadow motion", 4, shadowMotionCalls)

        // Subsequent non-matching frame resumes normal cadence staggering for the flexible prim.
        staticVertexUploads = 0
        shadowMotionCalls = 0
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = index.animatedDrawnIds,
            flexDrawnIds = index.flexDrawnIds,
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_064_000_000L,
            elapsedSeconds = 1.016f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> staticVertexUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            frameIndex = nonMatchingFrameIndex,
            flexiStepDivisor = staggeredDivisor,
            onDynamicShadowMotion = { shadowMotionCalls++ },
            updateRiggedVertices = { _, _, _ -> },
        )
        assertEquals(0, staticVertexUploads)
        assertEquals(0, shadowMotionCalls)

        // Pending JellyDoll transition while occluded keeps appliedJellyDoll bound to AvatarBody
        // geometry even on the first visible frame; scene sync handles the geometry swap.
        dGpuAv.hiddenByOcclusion = true
        avState.jellyDolled = true
        val occludedJellyInvalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = setOf(gpuAv.localId),
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_080_000_000L,
            elapsedSeconds = 1.032f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(128f, 120f, 25f),
            onDynamicShadowMotion = { shadowMotionCalls++ },
        )
        assertFalse(occludedJellyInvalidated)
        assertFalse(dGpuAv.appliedJellyDoll)
        assertEquals(0, shadowMotionCalls)

        dGpuAv.hiddenByOcclusion = false
        val visibleJellyInvalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = setOf(gpuAv.localId),
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_096_000_000L,
            elapsedSeconds = 1.048f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(128f, 120f, 25f),
            onDynamicShadowMotion = { shadowMotionCalls++ },
        )
        assertFalse(visibleJellyInvalidated)
        assertFalse(dGpuAv.appliedJellyDoll)
        assertEquals(0, shadowMotionCalls)
    }

    @Test
    fun shouldRunGlesSceneSyncTriggersImmediatelyOnJellyDollStateVersionChange() {
        val lastSync = 1_000_000_000L
        val nextFrame = lastSync + 16_000_000L

        assertFalse(
            "Matching versions within 200ms interval must not trigger scene sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 4L,
                lastJellyDollStateVersion = 4L,
                nowNanos = nextFrame,
                lastSyncNanos = lastSync,
            ),
        )
        assertTrue(
            "Changed jellyDollStateVersion must trigger scene sync on the same frame",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 5L,
                lastJellyDollStateVersion = 4L,
                nowNanos = nextFrame,
                lastSyncNanos = lastSync,
            ),
        )
        assertTrue(
            "Reset lastJellyDollStateVersion (-1L) after context loss must trigger sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 0L,
                lastJellyDollStateVersion = -1L,
                nowNanos = nextFrame,
                lastSyncNanos = lastSync,
            ),
        )
        assertTrue(
            "Elapsed sync interval must still trigger scene sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 4L,
                lastJellyDollStateVersion = 4L,
                nowNanos = lastSync + GLES_SCENE_SYNC_INTERVAL_NANOS + 1L,
                lastSyncNanos = lastSync,
            ),
        )
    }

    @Test
    fun deferredAvatarJellyDollDuringUnJellyDollSkipsSkinningAndPreservesSilhouetteTransform() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val pitchYawRot = Quat(0.18f, -0.12f, 0.35f, 0.91f)
        val av = SimObject(
            localId = 9301L,
            fullId = UUID(0x9300L, 9301L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = pitchYawRot,
            scale = Vec3(0.45f, 0.6f, 2.1f),
        )
        scene.putForTest(av)

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )
        // Avatar was previously JellyDolled and is now un-JellyDolled while scene sync swap is deferred.
        tracker.stateFor(av.localId)!!.jellyDolled = false

        val silhouetteDrawn = GlesDrawnObject(
            localId = av.localId,
            signature = 1,
            faces = listOf(makeBuffer(faceIndex = 0, isRigged = false)),
            apps = listOf(null),
            ownsFaces = false,
            ownerAvatarLocalId = av.localId,
            isGpuSkinned = false,
            boneCount = 0,
            isSelfAvatar = false,
            geometryKind = "AvatarJellyDoll",
        ).also {
            it.appliedJellyDoll = true
        }

        val drawn = mapOf(av.localId to silhouetteDrawn)
        var rawUploads = 0
        var staticUploads = 0
        var riggedPoseUpdates = 0
        var shadowMotionCalls = 0
        val cpuSkinScratch = MeshSkinner.CpuSkinScratch()

        val invalidatedRaw = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                updateGlesObjectTransform(d, o, pos, rot, ownerAv, attachRoot, tracker, scene)
            },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> staticUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            updateStaticVerticesRaw = GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader { _, _, _, _, _, _, _, _, _ ->
                rawUploads++
            },
            onDynamicShadowMotion = { shadowMotionCalls++ },
            cpuSkinScratch = cpuSkinScratch,
        )

        assertFalse("Deferred AvatarJellyDoll must not invalidate draw cache", invalidatedRaw)
        assertTrue("Deferred AvatarJellyDoll must keep appliedJellyDoll == true", silhouetteDrawn.appliedJellyDoll)
        assertEquals("Deferred AvatarJellyDoll must perform zero raw CPU skinning uploads", 0, rawUploads)
        assertEquals("Deferred AvatarJellyDoll must perform zero static CPU skinning uploads", 0, staticUploads)
        assertEquals("Deferred AvatarJellyDoll must perform zero rigged pose updates", 0, riggedPoseUpdates)
        assertEquals("Deferred AvatarJellyDoll must not trigger shadow motion from skinning", 0, shadowMotionCalls)
        assertEquals("Deferred AvatarJellyDoll must not advance appliedPoseRevision", -1L, silhouetteDrawn.appliedPoseRevision)

        val expectedYaw = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(av.rotation)
        val expectedHeightScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(av.scale.z)
        assertEquals(expectedYaw.x, silhouetteDrawn.worldCenterRot.x, 1e-4f)
        assertEquals(expectedYaw.y, silhouetteDrawn.worldCenterRot.y, 1e-4f)
        assertEquals(expectedYaw.z, silhouetteDrawn.worldCenterRot.z, 1e-4f)
        assertEquals(expectedYaw.w, silhouetteDrawn.worldCenterRot.w, 1e-4f)
        assertEquals(expectedHeightScale, silhouetteDrawn.appliedScale.x, 1e-4f)
        assertEquals(expectedHeightScale, silhouetteDrawn.appliedScale.y, 1e-4f)
        assertEquals(expectedHeightScale, silhouetteDrawn.appliedScale.z, 1e-4f)

        // Also verify fallback CPU skinning path (without cpuSkinScratch) skips AvatarJellyDoll.
        val invalidatedFallback = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            elapsedSeconds = 0.032f,
            updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                updateGlesObjectTransform(d, o, pos, rot, ownerAv, attachRoot, tracker, scene)
            },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> staticUploads++ },
            camPos = floatArrayOf(128f, 120f, 25f),
            onDynamicShadowMotion = { shadowMotionCalls++ },
        )
        assertFalse(invalidatedFallback)
        assertTrue(silhouetteDrawn.appliedJellyDoll)
        assertEquals(0, staticUploads)
        assertEquals(0, riggedPoseUpdates)
        assertEquals(0, shadowMotionCalls)
    }

    @Test
    fun deferredAvatarBodyDuringReJellyDollPreservesAppliedJellyDollFalseAndTransform() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val pitchYawRot = Quat(0.18f, -0.12f, 0.35f, 0.91f)
        val av = SimObject(
            localId = 9302L,
            fullId = UUID(0x9300L, 9302L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = pitchYawRot,
            scale = Vec3(0.45f, 0.6f, 2.1f),
        )
        scene.putForTest(av)

        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = null,
            cameraPos = Vec3(128f, 120f, 25f),
        )
        val bodyDrawn = makeGpuSkinnedAvatarDrawn(av.localId)
        val drawn = mapOf(av.localId to bodyDrawn)

        // Initial bind while not JellyDolled.
        var riggedPoseUpdates = 0
        val _ = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            elapsedSeconds = 0.016f,
            updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                updateGlesObjectTransform(d, o, pos, rot, ownerAv, attachRoot, tracker, scene)
            },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(128f, 120f, 25f),
        )
        assertEquals(1, riggedPoseUpdates)
        assertFalse(bodyDrawn.appliedJellyDoll)

        // Re-JellyDoll while scene sync swap is deferred.
        val state = tracker.stateFor(av.localId)!!
        state.jellyDolled = true
        state.poseRevision += 1L
        riggedPoseUpdates = 0
        var shadowMotionCalls = 0

        val invalidated = GlesWorldRenderer.GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = drawn.keys,
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            elapsedSeconds = 0.032f,
            updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                updateGlesObjectTransform(d, o, pos, rot, ownerAv, attachRoot, tracker, scene)
            },
            updateRiggedPose = { _, _, _, _ ->
                riggedPoseUpdates++
                false
            },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(128f, 120f, 25f),
            onDynamicShadowMotion = { shadowMotionCalls++ },
        )

        assertFalse("Deferred AvatarBody re-JellyDoll must not invalidate draw cache", invalidated)
        assertFalse("Deferred AvatarBody must keep appliedJellyDoll == false", bodyDrawn.appliedJellyDoll)
        assertEquals("Deferred AvatarBody must skip reskinning while JellyDolled", 0, riggedPoseUpdates)
        assertEquals(0, shadowMotionCalls)
        assertEquals(1f, bodyDrawn.appliedScale.x, 1e-4f)
        assertEquals(1f, bodyDrawn.appliedScale.y, 1e-4f)
        assertEquals(1f, bodyDrawn.appliedScale.z, 1e-4f)
    }
}
