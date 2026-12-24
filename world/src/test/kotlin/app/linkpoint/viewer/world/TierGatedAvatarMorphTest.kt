package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.gles.GlesAvatarSyncCoordinator
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedCrowdBudgetPolicy
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TierGatedAvatarMorphTest {
    private val camPos = Vec3(128f, 128f, 25f)

    private fun makeAvatar(
        localId: Long,
        distanceMeters: Float,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x4100L, localId),
        pcode = PCode.AVATAR,
        position = Vec3(128f, 128f + distanceMeters, 25f),
        rotation = Quat.IDENTITY,
        scale = Vec3(0.45f, 0.6f, 1.75f),
    )

    private fun morphedVisualParams(): ByteArray {
        val defaultVp = VisualParams.defaultParams()
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val eyePopSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_EYE_POP }
        return VisualParams.writeSlider(VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f), eyePopSpec, 1f)
    }

    private fun setVisualParams(
        scene: SceneStore,
        avatarId: UUID,
        vp: ByteArray,
        version: Int,
    ) {
        val _ = scene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = ByteArray(0),
            visualParams = vp,
            appearanceVersion = version,
            cofVersion = version,
        )
    }

    private fun makeRiggedBuffer(
        face: MeshFace,
        idBase: Int,
    ): GlesMeshBuffer = GlesMeshBuffer(
        vbo = idBase + face.faceIndex,
        ibo = idBase + 100 + face.faceIndex,
        indexCount = face.indices.size,
        indexType = 0x1403,
        vertexCount = face.vertexCount,
        faceIndex = face.faceIndex,
        isRigged = true,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    @Test
    fun `SharedCrowdBudgetPolicy resolves morph caps and distance limits across tiers and governor states`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = tier)
            val policy = RenderTierPolicy.forTier(tier)
            val fullResolved = SharedCrowdBudgetPolicy.resolve(policy, governor.currentSnapshot)
            assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS, fullResolved.maxMorphedRemoteAvatars)
            assertEquals(
                RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
                fullResolved.avatarMorphMaxDistanceMeters,
                0f,
            )

            val conserveSnap = governor.recordFrameTimeNanos(
                frameDurationNanos = 16_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.THROTTLING,
            )
            val conserveResolved = SharedCrowdBudgetPolicy.resolve(policy, conserveSnap)
            assertEquals(RenderTierPolicy.CONSERVE_MAX_MORPHED_REMOTE_AVATARS, conserveResolved.maxMorphedRemoteAvatars)
            assertEquals(
                RenderTierPolicy.CONSERVE_AVATAR_MORPH_MAX_DISTANCE_METERS,
                conserveResolved.avatarMorphMaxDistanceMeters,
                1e-6f,
            )
        }

        val constrainedGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED)
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val balancedResolved = SharedCrowdBudgetPolicy.resolve(constrainedPolicy, constrainedGov.currentSnapshot)
        assertEquals(3, balancedResolved.maxMorphedRemoteAvatars)
        assertEquals(
            RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            balancedResolved.avatarMorphMaxDistanceMeters,
            1e-6f,
        )

        val conserveSnap = constrainedGov.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        val conserveResolved = SharedCrowdBudgetPolicy.resolve(constrainedPolicy, conserveSnap)
        assertEquals(2, conserveResolved.maxMorphedRemoteAvatars)
        assertTrue(conserveResolved.maxMorphedRemoteAvatars < balancedResolved.maxMorphedRemoteAvatars)
    }

    @Test
    fun `30-avatar crowd on CONSTRAINED defers morph rebuilds for over-cap and distant avatars while preserving self`() {
        val scene = SceneStore()
        val self = makeAvatar(localId = 1L, distanceMeters = 2f)
        val selfId = requireNotNull(self.fullId)
        scene.putForTest(self)
        val morphedVp = morphedVisualParams()
        setVisualParams(scene, selfId, morphedVp, version = 1)

        val remoteIds = (1..30).map { idx ->
            val avatar = makeAvatar(localId = 100L + idx, distanceMeters = 3f + idx * 1.2f)
            scene.putForTest(avatar)
            setVisualParams(scene, requireNotNull(avatar.fullId), morphedVp, version = 1)
            avatar.localId
        }

        val coordinator = SharedAvatarPoseCoordinator(animFetcher = null)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS,
            maxMorphedRemoteAvatars = RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            avatarMorphMaxDistanceMeters = RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
        )

        // Self avatar must always be morph-eligible and build its morphed mesh.
        val selfState = coordinator.stateFor(self.localId)!!
        assertTrue(selfState.vertexMorphEligible)
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, selfState.cachedBodyCompactedMesh)
        assertEquals(selfState.shapeMorph.vertexMorphs, selfState.effectiveVertexMorphs)

        // Only the 4 closest remote avatars should build morphed meshes; the other 26 stay neutral/shared.
        val morphedRemotes = remoteIds.filter { coordinator.stateFor(it)!!.vertexMorphEligible }
        val neutralRemotes = remoteIds.filter { !coordinator.stateFor(it)!!.vertexMorphEligible }
        assertEquals(4, morphedRemotes.size)
        assertEquals(26, neutralRemotes.size)
        assertEquals(remoteIds.take(4), morphedRemotes)
        for (id in neutralRemotes) {
            val st = coordinator.stateFor(id)!!
            assertSame(AvatarBodyMesh.COMPACTED_MESH, st.cachedBodyCompactedMesh)
            assertEquals(ClassicVertexMorphWeights.NEUTRAL, st.effectiveVertexMorphs)
        }
        assertEquals(
            "Only self + 4 eligible remote avatars should invoke compactedMeshFor",
            5,
            coordinator.bodyMorphRebuildCount,
        )
    }

    @Test
    fun `culled and distant remote avatars defer compactedMeshFor until entering frustum and morph distance`() {
        var nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val self = makeAvatar(localId = 1L, distanceMeters = 2f)
        val selfId = requireNotNull(self.fullId)
        val remote = makeAvatar(localId = 200L, distanceMeters = 30f) // Beyond 20m cutoff
        val remoteId = requireNotNull(remote.fullId)
        scene.putForTest(self)
        scene.putForTest(remote)

        val morphedVp = morphedVisualParams()
        setVisualParams(scene, selfId, VisualParams.defaultParams(), version = 1)
        setVisualParams(scene, remoteId, morphedVp, version = 1)

        val coordinator = SharedAvatarPoseCoordinator(animFetcher = null)

        // Frame 1: remote is beyond 20m -> zero compactedMeshFor builds.
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 4,
            avatarMorphMaxDistanceMeters = 20f,
        )
        val remoteState = coordinator.stateFor(remote.localId)!!
        assertFalse(remoteState.vertexMorphEligible)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(0, coordinator.bodyMorphRebuildCount)

        val lookingNorth = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = camPos,
                center = Vec3(camPos.x, camPos.y + 10f, camPos.z),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )

        // Frame 2: remote moves to 10m behind the camera (-Y, culled out of frustum) -> still zero builds.
        nowNanos += 1_000_000_000L
        scene.putForTest(remote.copy(position = Vec3(128f, 118f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            frustumCuller = lookingNorth,
            maxMorphedRemoteAvatars = 4,
            avatarMorphMaxDistanceMeters = 20f,
        )
        assertFalse(remoteState.vertexMorphEligible)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(0, coordinator.bodyMorphRebuildCount)

        // Frame 3: remote enters frustum at 10m in front (+Y) -> lazily builds morphed mesh once.
        nowNanos += 1_000_000_000L
        scene.putForTest(remote.copy(position = Vec3(128f, 138f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            frustumCuller = lookingNorth,
            maxMorphedRemoteAvatars = 4,
            avatarMorphMaxDistanceMeters = 20f,
        )
        assertTrue(remoteState.vertexMorphEligible)
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(1, coordinator.bodyMorphRebuildCount)

        // Frame 4: remote steps out to 22m (within 20m + 4m hysteresis) -> stays morphed, no rebuild.
        nowNanos += 1_000_000_000L
        scene.putForTest(remote.copy(position = Vec3(128f, 150f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 4,
            avatarMorphMaxDistanceMeters = 20f,
        )
        assertTrue("Hysteresis must keep remote morphed at 22m", remoteState.vertexMorphEligible)
        assertEquals(1, coordinator.bodyMorphRebuildCount)

        // Frame 5: remote moves past 24m hysteresis -> demotes back to shared neutral mesh.
        nowNanos += 1_000_000_000L
        scene.putForTest(remote.copy(position = Vec3(128f, 154f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 4,
            avatarMorphMaxDistanceMeters = 20f,
        )
        assertFalse(remoteState.vertexMorphEligible)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, remoteState.effectiveVertexMorphs)
    }

    @Test
    fun `split body shares upper and lower faces, updates only owned morphable faces, and tracks owned geometry bytes`() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatar(localId = 88L, distanceMeters = 3f)
        val avatarId = requireNotNull(avatar.fullId)
        scene.putForTest(avatar)
        setVisualParams(scene, avatarId, VisualParams.defaultParams(), version = 1)
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarId,
            cameraPos = camPos,
        )
        val st = tracker.stateFor(avatar.localId)!!

        val skinJointCount = AvatarBodyMesh.SKIN.jointNames.size
        val compactedFaces = AvatarBodyMesh.FACES.map { MeshSkinner.compactFaceJoints(it, skinJointCount, 24)!! }
        val sharedNeutralBufs = compactedFaces.map { makeRiggedBuffer(it.face, idBase = 1000) }
        val dedicatedMorphableBufs = compactedFaces
            .filter { AvatarBodyMesh.isMorphableFaceIndex(it.face.faceIndex) }
            .map { makeRiggedBuffer(it.face, idBase = 2000) }

        val assembly = SplitAvatarBodyOwnership.assembleSplitBody(
            sharedNeutralFaces = sharedNeutralBufs,
            dedicatedMorphableFaces = dedicatedMorphableBufs,
            faceIndexOf = { it.faceIndex },
        )!!
        assertEquals(AvatarBodyMesh.FACES.size, assembly.faces.size)
        assertTrue(assembly.ownedFaces[AvatarBodyMesh.FACE_HEAD_LOWER])
        assertTrue(assembly.ownedFaces[AvatarBodyMesh.FACE_HEAD_UPPER])
        assertFalse(assembly.ownedFaces[AvatarBodyMesh.FACE_UPPER])
        assertFalse(assembly.ownedFaces[AvatarBodyMesh.FACE_LOWER])
        assertTrue(assembly.ownedFaces[AvatarBodyMesh.FACE_EYES])
        assertSame(sharedNeutralBufs[AvatarBodyMesh.FACE_UPPER], assembly.faces[AvatarBodyMesh.FACE_UPPER])
        assertSame(sharedNeutralBufs[AvatarBodyMesh.FACE_LOWER], assembly.faces[AvatarBodyMesh.FACE_LOWER])
        assertNotSame(sharedNeutralBufs[AvatarBodyMesh.FACE_HEAD_LOWER], assembly.faces[AvatarBodyMesh.FACE_HEAD_LOWER])

        val activeJoints = compactedFaces.map { it.activeJointIndices }
        val boneCounts = IntArray(assembly.faces.size) { activeJoints[it].size }
        val splitDrawn = GlesDrawnObject(
            localId = avatar.localId,
            signature = 1,
            faces = assembly.faces,
            apps = List(assembly.faces.size) { null },
            ownsFaces = false,
            ownedFaces = assembly.ownedFaces,
            ownerAvatarLocalId = avatar.localId,
            isGpuSkinned = true,
            boneCount = boneCounts.maxOrNull() ?: 0,
            faceActiveJoints = activeJoints,
            faceBoneCounts = boneCounts,
            isSelfAvatar = true,
            geometryKind = "AvatarBody",
        ).apply {
            appliedPoseRevision = st.poseRevision
            appliedVertexMorphRevision = st.vertexMorphRevision
            appliedVertexMorphs = st.effectiveVertexMorphs
        }

        val fullOwnedBytes = sharedNeutralBufs.sumOf { it.estimatedGpuBytes() }
        assertTrue(splitDrawn.hasOwnedFaces)
        assertTrue(
            "Split body must report > 55% lower owned GPU bytes than full body",
            splitDrawn.ownedGeometryBytes < (fullOwnedBytes * 0.45f).toLong(),
        )
        val glesTracker = GlesOwnedGeometryTracker()
        glesTracker.onReplace(null, splitDrawn)
        assertEquals(splitDrawn.ownedGeometryBytes, glesTracker.totalBytes)

        // Sweep morphs and verify GlesAvatarSyncCoordinator uploads ONLY the 3 owned morphable faces.
        setVisualParams(scene, avatarId, morphedVisualParams(), version = 2)
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = avatarId,
            cameraPos = camPos,
        )
        val uploadedFaceIndices = ArrayList<Int>()
        val _ = GlesAvatarSyncCoordinator.stepDynamicGeometry(
            drawn = mapOf(avatar.localId to splitDrawn),
            animatedDrawnIds = setOf(avatar.localId),
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = tracker,
            dt = 0.016f,
            nowNanos = 2_000_000_000L,
            elapsedSeconds = 2f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { _, _, _, _ -> false },
            updateStaticVertices = { _, _ -> throw AssertionError("Unexpected CPU static upload") },
            updateRiggedVertices = { buf, _, _ -> uploadedFaceIndices += buf.faceIndex },
        )
        assertEquals(
            listOf(
                AvatarBodyMesh.FACE_HEAD_LOWER,
                AvatarBodyMesh.FACE_HEAD_UPPER,
                AvatarBodyMesh.FACE_EYES,
            ),
            uploadedFaceIndices,
        )
    }

    @Test
    fun `drainPendingTrim remote morph downgrade releases non-self dedicated geometry while preserving self and restoring cleanly`() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val self = makeAvatar(localId = 1L, distanceMeters = 2f)
        val remote = makeAvatar(localId = 2L, distanceMeters = 4f)
        val selfId = requireNotNull(self.fullId)
        val remoteId = requireNotNull(remote.fullId)
        scene.putForTest(self)
        scene.putForTest(remote)
        val morphedVp = morphedVisualParams()
        setVisualParams(scene, selfId, morphedVp, version = 1)
        setVisualParams(scene, remoteId, morphedVp, version = 1)
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
        )

        val sharedNeutralBufs = AvatarBodyMesh.FACES.map { makeRiggedBuffer(it, idBase = 1000) }
        val selfAssembly = SplitAvatarBodyOwnership.assembleSplitBody(
            sharedNeutralFaces = sharedNeutralBufs,
            dedicatedMorphableFaces = AvatarBodyMesh.FACES
                .filter { AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
                .map { makeRiggedBuffer(it, idBase = 2000) },
            faceIndexOf = { it.faceIndex },
        )!!
        val remoteAssembly = SplitAvatarBodyOwnership.assembleSplitBody(
            sharedNeutralFaces = sharedNeutralBufs,
            dedicatedMorphableFaces = AvatarBodyMesh.FACES
                .filter { AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
                .map { makeRiggedBuffer(it, idBase = 3000) },
            faceIndexOf = { it.faceIndex },
        )!!

        val selfDrawn = GlesDrawnObject(
            localId = self.localId,
            signature = 1,
            faces = selfAssembly.faces,
            apps = List(selfAssembly.faces.size) { null },
            ownsFaces = false,
            ownedFaces = selfAssembly.ownedFaces,
            ownerAvatarLocalId = self.localId,
            isGpuSkinned = true,
            isSelfAvatar = true,
            geometryKind = "AvatarBody",
        )
        val remoteDrawn = GlesDrawnObject(
            localId = remote.localId,
            signature = 1,
            faces = remoteAssembly.faces,
            apps = List(remoteAssembly.faces.size) { null },
            ownsFaces = false,
            ownedFaces = remoteAssembly.ownedFaces,
            ownerAvatarLocalId = remote.localId,
            isGpuSkinned = true,
            isSelfAvatar = false,
            geometryKind = "AvatarBody",
        )

        val drawn = LinkedHashMap<Long, GlesDrawnObject>().apply {
            put(self.localId, selfDrawn)
            put(remote.localId, remoteDrawn)
        }
        val filamentLikeTracker = OwnedDrawnGeometryTracker()
        filamentLikeTracker.onReplace(0L, selfDrawn.ownedGeometryBytes)
        filamentLikeTracker.onReplace(0L, remoteDrawn.ownedGeometryBytes)
        assertEquals(selfDrawn.ownedGeometryBytes + remoteDrawn.ownedGeometryBytes, filamentLikeTracker.totalBytes)

        val destroyedDedicatedVbos = ArrayList<Int>()
        val downgraded = SplitAvatarBodyOwnership.downgradeRemoteMorphedAvatars(
            drawn = drawn,
            isEligibleForDowngrade = { d ->
                !d.isSelfAvatar &&
                    d.isGpuSkinned &&
                    d.geometryKind == "AvatarBody" &&
                    d.hasOwnedFaces
            },
            downgradeEntry = { localId, current ->
                // Simulate freeing only owned faces on current (never shared FACE_UPPER/FACE_LOWER).
                for (i in current.faces.indices) {
                    if (current.ownsFace(i)) {
                        destroyedDedicatedVbos += current.faces[i].vbo
                    }
                }
                val replacement = GlesDrawnObject(
                    localId = current.localId,
                    signature = current.signature,
                    faces = sharedNeutralBufs,
                    apps = current.apps,
                    ownsFaces = false,
                    ownedFaces = null,
                    ownerAvatarLocalId = current.ownerAvatarLocalId,
                    isGpuSkinned = true,
                    isSelfAvatar = false,
                    geometryKind = "AvatarBody",
                )
                drawn[localId] = replacement
                filamentLikeTracker.onReplace(current.ownedGeometryBytes, replacement.ownedGeometryBytes)
                val _ = tracker.resetRemoteVertexMorphToNeutral(localId)
                true
            },
        )

        assertEquals(1, downgraded)
        assertEquals("Only the 3 owned morphable VBOs must be freed", 3, destroyedDedicatedVbos.size)
        assertTrue(destroyedDedicatedVbos.all { it >= 3000 })
        assertSame("Self avatar must remain untouched", selfDrawn, drawn[self.localId])
        assertFalse("Downgraded remote must no longer own faces", drawn[remote.localId]!!.hasOwnedFaces)
        assertEquals(0L, drawn[remote.localId]!!.ownedGeometryBytes)
        assertEquals(
            "Owned geometry tracker must reclaim remote bytes and keep self bytes",
            selfDrawn.ownedGeometryBytes,
            filamentLikeTracker.totalBytes,
        )
        val remoteState = tracker.stateFor(remote.localId)!!
        assertSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, remoteState.effectiveVertexMorphs)

        // Next frame: eligible nearby remote smoothly restores its morph.
        tracker.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
        )
        assertTrue(remoteState.vertexMorphEligible)
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, remoteState.cachedBodyCompactedMesh)
        assertEquals(remoteState.shapeMorph.vertexMorphs, remoteState.effectiveVertexMorphs)
    }
}
