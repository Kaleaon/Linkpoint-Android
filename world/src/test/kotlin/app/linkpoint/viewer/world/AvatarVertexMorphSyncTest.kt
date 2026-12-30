package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.gles.GlesAvatarSyncCoordinator
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.PackedFilamentMeshFace
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.VertexCacheOptimizer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.sqrt

class AvatarVertexMorphSyncTest {
    private fun makeAvatar(localId: Long): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x3000L, localId),
        pcode = PCode.AVATAR,
        position = Vec3(128f, 128f, 25f),
        rotation = Quat.IDENTITY,
        scale = Vec3(0.45f, 0.6f, 1.75f),
    )

    private fun setVisualParams(scene: SceneStore, avatarId: UUID, vp: ByteArray, version: Int) {
        val _ = scene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = ByteArray(0),
            visualParams = vp,
            appearanceVersion = version,
            cofVersion = version,
        )
    }

    private fun makeRiggedBuffer(face: MeshFace): GlesMeshBuffer = GlesMeshBuffer(
        vbo = face.faceIndex + 10,
        ibo = face.faceIndex + 110,
        indexCount = face.indices.size,
        indexType = 0x1403,
        vertexCount = face.vertexCount,
        faceIndex = face.faceIndex,
        isRigged = true,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    @Test
    fun filamentSyncUpdatesGpuMorphWeightsOnlyOnVertexMorphRevisionChangeWithoutCpuMeshRebuilds() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatar(localId = 42L)
        val avatarId = requireNotNull(avatar.fullId)
        val all = listOf(avatar)
        scene.putForTest(avatar)

        val defaultVp = VisualParams.defaultParams()
        setVisualParams(scene, avatarId, defaultVp, version = 1)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = true,
        )
        val state = coordinator.stateFor(avatar.localId)!!
        assertEquals(0L, state.vertexMorphRevision)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, state.cachedBodyCompactedMesh)
        assertEquals(0L, coordinator.bodyMorphRebuildCount)

        var appliedPoseRev = state.poseRevision
        var appliedMorphRev = state.vertexMorphRevision
        var morphWeightUpdateCount = 0
        var boneUploadCount = 0
        var lastUploadedWeights: ClassicVertexMorphWeights? = null

        fun runFilamentSync() {
            syncFilamentAvatarBodyState(
                state = state,
                isGpuSkinned = true,
                faceCount = AvatarBodyMesh.FACES.size,
                appliedPoseRevision = appliedPoseRev,
                appliedVertexMorphRevision = appliedMorphRev,
                updateGpuMorphWeights = { weights ->
                    morphWeightUpdateCount++
                    lastUploadedWeights = weights
                },
                uploadGpuBonePalette = { _: AvatarPose ->
                    boneUploadCount++
                },
                skinCpuBody = { _, _ ->
                    throw AssertionError("GPU-skinned avatar must not run CPU skinning")
                },
                onApplied = { poseRev, morphRev, _ ->
                    appliedPoseRev = poseRev
                    appliedMorphRev = morphRev
                },
            )
        }

        // 1. Steady animated frame with unchanged shape: bone palette uploads, zero morph weight updates.
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = true,
        )
        runFilamentSync()
        assertEquals(0, morphWeightUpdateCount)
        assertEquals(1, boneUploadCount)

        // 2. Sweep Chin Cleft to max: morph revision advances and GPU morph weights update once with zero CPU mesh rebuilds.
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val morphedVp = VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f)
        setVisualParams(scene, avatarId, morphedVp, version = 2)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_100_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = true,
        )
        assertEquals(1L, state.vertexMorphRevision)
        assertSame(
            "GPU-morphed avatar must keep sharing neutral COMPACTED_MESH without CPU rebuilds",
            AvatarBodyMesh.COMPACTED_MESH,
            state.cachedBodyCompactedMesh,
        )
        assertEquals(0L, coordinator.bodyMorphRebuildCount)

        runFilamentSync()
        assertEquals(1, morphWeightUpdateCount)
        assertEquals(2, boneUploadCount)
        assertTrue(
            "Updated GPU morph weights must carry Chin Cleft deformation",
            requireNotNull(lastUploadedWeights).chinCleft > 0.5f,
        )

        // 3. Subsequent animated frames with unchanged vertex morphs reuse GPU skinning without morph weight re-uploads.
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 3_500_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = true,
        )
        assertEquals(1L, state.vertexMorphRevision)
        runFilamentSync()
        assertEquals("Steady animation frames must not re-push morph weights", 1, morphWeightUpdateCount)
        assertEquals(3, boneUploadCount)

        // 4. Resetting back to default pushes neutral weights once with zero CPU mesh rebuilds.
        setVisualParams(scene, avatarId, defaultVp.copyOf(), version = 3)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 3_600_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = true,
        )
        assertEquals(2L, state.vertexMorphRevision)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, state.cachedBodyCompactedMesh)
        assertEquals(0L, coordinator.bodyMorphRebuildCount)
        runFilamentSync()
        assertEquals(2, morphWeightUpdateCount)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, lastUploadedWeights)
    }

    @Test
    fun filamentCpuSkinningFallbackPreservesCpuBakedMorphedCompactedMesh() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatar(localId = 43L)
        val avatarId = requireNotNull(avatar.fullId)
        val all = listOf(avatar)
        scene.putForTest(avatar)

        val defaultVp = VisualParams.defaultParams()
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val morphedVp = VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f)
        setVisualParams(scene, avatarId, morphedVp, version = 1)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarId,
            gpuMorphTargetsSupported = false,
        )
        val state = coordinator.stateFor(avatar.localId)!!
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, state.cachedBodyCompactedMesh)
        assertEquals(1L, coordinator.bodyMorphRebuildCount)

        var cpuSkinCalls = 0
        var lastSkinnedMesh: MeshSkinner.CompactedRiggedMesh? = null
        syncFilamentAvatarBodyState(
            state = state,
            isGpuSkinned = false,
            faceCount = AvatarBodyMesh.FACES.size,
            appliedPoseRevision = -1L,
            appliedVertexMorphRevision = 0L,
            updateGpuMorphWeights = {
                throw AssertionError("CPU-skinned fallback must not push GPU morph weights")
            },
            uploadGpuBonePalette = {
                throw AssertionError("CPU-skinned fallback must not upload GPU bone palette")
            },
            skinCpuBody = { compacted, _ ->
                cpuSkinCalls++
                lastSkinnedMesh = compacted
            },
            onApplied = { _, _, _ -> },
        )
        assertEquals(1, cpuSkinCalls)
        assertSame(state.cachedBodyCompactedMesh, lastSkinnedMesh)
        assertTrue(
            "CPU-skinned fallback mesh must carry Chin Cleft deformation",
            maxDelta(
                AvatarBodyMesh.COMPACTED_MESH.faces[AvatarBodyMesh.FACE_HEAD_LOWER].positions,
                requireNotNull(lastSkinnedMesh).faces[AvatarBodyMesh.FACE_HEAD_LOWER].positions,
            ) > 0.002f,
        )
    }

    @Test
    fun glesAvatarSyncUploadsMorphedRiggedVerticesOnlyOnShapeRevisionAndReusesGpuSkinning() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatar(localId = 77L)
        val avatarId = requireNotNull(avatar.fullId)
        val all = listOf(avatar)
        scene.putForTest(avatar)

        val defaultVp = VisualParams.defaultParams()
        setVisualParams(scene, avatarId, defaultVp, version = 1)
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarId,
        )
        val st = tracker.stateFor(avatar.localId)!!

        // Build an ES2-style PerFaceCompacted GPU-skinned avatar with ownsFaces = true (self avatar).
        val skinJointCount = AvatarBodyMesh.SKIN.jointNames.size
        val compactedFaces = AvatarBodyMesh.FACES.map { MeshSkinner.compactFaceJoints(it, skinJointCount, 24)!! }
        val bufs = compactedFaces.map { makeRiggedBuffer(it.face) }
        val activeJoints = compactedFaces.map { it.activeJointIndices }
        val boneCounts = IntArray(bufs.size) { activeJoints[it].size }
        val drawnObj = GlesDrawnObject(
            localId = avatar.localId,
            signature = 1,
            faces = bufs,
            apps = List(bufs.size) { null },
            ownsFaces = true,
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
            appliedVertexMorphs = st.shapeMorph.vertexMorphs
        }

        val drawnMap = mapOf(avatar.localId to drawnObj)
        val animatedIds = setOf(avatar.localId)
        var riggedPoseUploads = 0
        var riggedVertexUploadCalls = 0
        val lastUploadedByFace = HashMap<Int, MeshFace>()

        fun stepGles(nowNanos: Long) {
            val _ = GlesAvatarSyncCoordinator.stepDynamicGeometry(
                drawn = drawnMap,
                animatedDrawnIds = animatedIds,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = nowNanos,
                elapsedSeconds = nowNanos / 1e9f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { _, _, _, _ ->
                    riggedPoseUploads++
                    false
                },
                updateStaticVertices = { _, _ ->
                    throw AssertionError("GPU-skinned GLES avatar must not use CPU static vertex upload")
                },
                updateRiggedVertices = { buf, face, maxBoneIdx ->
                    riggedVertexUploadCalls++
                    assertTrue("ES2 per-face maxBoneIdx must stay <= 23", maxBoneIdx <= 23)
                    lastUploadedByFace[buf.faceIndex] = face
                },
            )
        }

        // 1. Steady animated frame with unchanged shape: only rigged pose updates, zero rigged vertex uploads.
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = avatarId,
        )
        stepGles(2_000_000_000L)
        assertEquals(1, riggedPoseUploads)
        assertEquals(0, riggedVertexUploadCalls)

        // 2. Sweep Eye Pop to max: rigged vertices upload once (all 5 faces) with deformed FACE_EYES.
        val eyePopSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_EYE_POP }
        setVisualParams(scene, avatarId, VisualParams.writeSlider(defaultVp, eyePopSpec, 1f), version = 2)
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_100_000_000L,
            ownAvatarId = avatarId,
        )
        stepGles(2_100_000_000L)
        assertEquals(2, riggedPoseUploads)
        assertEquals(AvatarBodyMesh.FACES.size, riggedVertexUploadCalls)
        val uploadedEyes = lastUploadedByFace[AvatarBodyMesh.FACE_EYES]!!
        assertTrue(
            "Uploaded GLES FACE_EYES must reflect Eye Pop morph",
            maxDelta(AvatarBodyMesh.FACES[AvatarBodyMesh.FACE_EYES].positions, uploadedEyes.positions) > 0.005f,
        )
        assertEquals(st.vertexMorphRevision, drawnObj.appliedVertexMorphRevision)
        assertEquals(st.shapeMorph.vertexMorphs, drawnObj.appliedVertexMorphs)

        // 3. Subsequent animated frames with unchanged vertex morphs reuse GPU skinning without vertex re-uploads.
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 3_500_000_000L,
            ownAvatarId = avatarId,
        )
        stepGles(3_500_000_000L)
        assertEquals(3, riggedPoseUploads)
        assertEquals(
            "Steady animation frames must not re-upload morphed GLES vertices",
            AvatarBodyMesh.FACES.size,
            riggedVertexUploadCalls,
        )
        assertEquals(ClassicVertexMorphWeights.NEUTRAL == drawnObj.appliedVertexMorphs, false)
    }

    @Test
    fun glesSharedNeutralRemoteAvatarReconcilesMorphRevisionWithoutSpuriousShadowMotion() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val selfAvatar = makeAvatar(localId = 80L)
        val remoteAvatar = makeAvatar(localId = 81L)
        val selfId = requireNotNull(selfAvatar.fullId)
        val remoteId = requireNotNull(remoteAvatar.fullId)
        val all = listOf(selfAvatar, remoteAvatar)
        scene.putForTest(selfAvatar)
        scene.putForTest(remoteAvatar)

        val defaultVp = VisualParams.defaultParams()
        val eyePopSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_EYE_POP }
        val morphedVp = VisualParams.writeSlider(defaultVp, eyePopSpec, 1f)
        setVisualParams(scene, selfId, defaultVp, version = 1)
        setVisualParams(scene, remoteId, morphedVp, version = 1)

        val camPos = Vec3(128f, 124f, 25f)
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
        )
        val remoteState = tracker.stateFor(remoteAvatar.localId)!!
        assertTrue("Remote avatar should start morph-eligible", remoteState.vertexMorphEligible)
        assertTrue("Remote avatar should have non-neutral morphs", !remoteState.effectiveVertexMorphs.isNeutral)

        // Shared-VBO GPU-skinned remote avatar (ownsFaces = false, ownedFaces = null).
        val sharedBufs = AvatarBodyMesh.FACES.map { makeRiggedBuffer(it) }
        val sharedRemoteDrawn = GlesDrawnObject(
            localId = remoteAvatar.localId,
            signature = 1,
            faces = sharedBufs,
            apps = List(sharedBufs.size) { null },
            ownsFaces = false,
            ownedFaces = null,
            ownerAvatarLocalId = remoteAvatar.localId,
            isGpuSkinned = true,
            boneCount = AvatarBodyMesh.SKIN.jointNames.size,
            isSelfAvatar = false,
            geometryKind = "AvatarBody",
        ).apply {
            appliedPoseRevision = remoteState.poseRevision
            appliedVertexMorphRevision = 0L
            appliedVertexMorphs = ClassicVertexMorphWeights.NEUTRAL
        }

        val drawnMap = mapOf(remoteAvatar.localId to sharedRemoteDrawn)
        val animatedIds = setOf(remoteAvatar.localId)
        var shadowMotionCalls = 0
        var riggedPoseUploads = 0
        var riggedVertexUploads = 0

        fun stepGles(nowNanos: Long) {
            val _ = GlesAvatarSyncCoordinator.stepDynamicGeometry(
                drawn = drawnMap,
                animatedDrawnIds = animatedIds,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = nowNanos,
                elapsedSeconds = nowNanos / 1e9f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { _, _, _, _ ->
                    riggedPoseUploads++
                    false
                },
                updateStaticVertices = { _, _ ->
                    throw AssertionError("GPU-skinned GLES avatar must not use CPU static vertex upload")
                },
                onDynamicShadowMotion = { shadowMotionCalls++ },
                updateRiggedVertices = { _, _, _ -> riggedVertexUploads++ },
            )
        }

        // 1. Before scene sync upgrades a morph-eligible shared-VBO avatar, leave revision unsynced and skip shadow motion.
        val preResetRev = remoteState.vertexMorphRevision
        assertTrue(preResetRev > 0L)
        stepGles(1_016_000_000L)
        assertEquals(0L, sharedRemoteDrawn.appliedVertexMorphRevision)
        assertEquals(0, riggedVertexUploads)
        assertEquals(0, riggedPoseUploads)
        assertEquals(0, shadowMotionCalls)

        // 2. After resetRemoteVertexMorphToNeutral, stationary frames reconcile appliedVertexMorphRevision with zero shadow motion.
        assertTrue(tracker.resetRemoteVertexMorphToNeutral(remoteAvatar.localId))
        assertTrue(remoteState.effectiveVertexMorphs.isNeutral)
        assertTrue(remoteState.vertexMorphRevision > preResetRev)

        stepGles(1_032_000_000L)
        assertEquals(remoteState.vertexMorphRevision, sharedRemoteDrawn.appliedVertexMorphRevision)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, sharedRemoteDrawn.appliedVertexMorphs)
        assertEquals(0, riggedVertexUploads)
        assertEquals(0, riggedPoseUploads)
        assertEquals("Neutral revision sync must not dirty dynamic shadows", 0, shadowMotionCalls)

        // Repeat stationary frame: still zero shadow motion.
        stepGles(1_048_000_000L)
        assertEquals(0, shadowMotionCalls)

        // 3. Morph-cap demotion advances vertexMorphRevision back to neutral; stationary sync reconciles without shadow motion.
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_064_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 4,
        )
        assertTrue(!remoteState.effectiveVertexMorphs.isNeutral)
        val revBeforeDemotion = remoteState.vertexMorphRevision

        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_080_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 0,
        )
        assertTrue("Morph-cap demotion must return remote avatar to neutral", remoteState.effectiveVertexMorphs.isNeutral)
        assertTrue(remoteState.vertexMorphRevision > revBeforeDemotion)
        // Align pose revision to test stationary morph-cap demotion reconciliation in isolation.
        sharedRemoteDrawn.appliedPoseRevision = remoteState.poseRevision

        stepGles(1_080_000_000L)
        assertEquals(remoteState.vertexMorphRevision, sharedRemoteDrawn.appliedVertexMorphRevision)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, sharedRemoteDrawn.appliedVertexMorphs)
        assertEquals(0, riggedVertexUploads)
        assertEquals(0, shadowMotionCalls)

        // 4. Actual pose update on the shared-VBO remote avatar still fires onDynamicShadowMotion.
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.2f,
            nowNanos = 2_500_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxMorphedRemoteAvatars = 0,
        )
        assertTrue(remoteState.poseRevision != sharedRemoteDrawn.appliedPoseRevision)
        stepGles(2_500_000_000L)
        assertEquals(1, riggedPoseUploads)
        assertEquals(1, shadowMotionCalls)
    }

    @Test
    fun glesOwnedFaceMorphUploadAndPoseUpdateTriggerDynamicShadowMotion() {
        val scene = SceneStore()
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val avatar = makeAvatar(localId = 82L)
        val avatarId = requireNotNull(avatar.fullId)
        val all = listOf(avatar)
        scene.putForTest(avatar)

        val defaultVp = VisualParams.defaultParams()
        setVisualParams(scene, avatarId, defaultVp, version = 1)
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = avatarId,
        )
        val st = tracker.stateFor(avatar.localId)!!

        val bufs = AvatarBodyMesh.FACES.map { makeRiggedBuffer(it) }
        val drawnObj = GlesDrawnObject(
            localId = avatar.localId,
            signature = 1,
            faces = bufs,
            apps = List(bufs.size) { null },
            ownsFaces = true,
            ownerAvatarLocalId = avatar.localId,
            isGpuSkinned = true,
            boneCount = AvatarBodyMesh.SKIN.jointNames.size,
            isSelfAvatar = true,
            geometryKind = "AvatarBody",
        ).apply {
            appliedPoseRevision = st.poseRevision
            appliedVertexMorphRevision = st.vertexMorphRevision
            appliedVertexMorphs = st.shapeMorph.vertexMorphs
        }

        val drawnMap = mapOf(avatar.localId to drawnObj)
        val animatedIds = setOf(avatar.localId)
        var shadowMotionCalls = 0
        var riggedVertexUploads = 0
        var riggedPoseUploads = 0

        fun stepGles(nowNanos: Long) {
            val _ = GlesAvatarSyncCoordinator.stepDynamicGeometry(
                drawn = drawnMap,
                animatedDrawnIds = animatedIds,
                flexDrawnIds = emptySet(),
                scene = scene,
                avatarTracker = tracker,
                dt = 0.016f,
                nowNanos = nowNanos,
                elapsedSeconds = nowNanos / 1e9f,
                updateObjectTransform = { _, _, _, _, _, _ -> },
                updateRiggedPose = { _, _, _, _ ->
                    riggedPoseUploads++
                    false
                },
                updateStaticVertices = { _, _ ->
                    throw AssertionError("GPU-skinned GLES avatar must not use CPU static vertex upload")
                },
                onDynamicShadowMotion = { shadowMotionCalls++ },
                updateRiggedVertices = { _, _, _ -> riggedVertexUploads++ },
            )
        }

        // 1. Stationary frame: no uploads, no shadow motion.
        stepGles(1_016_000_000L)
        assertEquals(0, shadowMotionCalls)

        // 2. Morph change without pose change on owned-face avatar: uploads vertices and triggers shadow motion.
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        setVisualParams(scene, avatarId, VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f), version = 2)
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = avatarId,
        )
        // Hold pose revision constant so only morphChanged is true.
        drawnObj.appliedPoseRevision = st.poseRevision
        stepGles(1_032_000_000L)
        assertEquals(AvatarBodyMesh.FACES.size, riggedVertexUploads)
        assertEquals(0, riggedPoseUploads)
        assertEquals(1, shadowMotionCalls)
        assertEquals(st.vertexMorphRevision, drawnObj.appliedVertexMorphRevision)

        // 3. Stationary frame after upload: no shadow motion.
        stepGles(1_048_000_000L)
        assertEquals(1, shadowMotionCalls)

        // 4. Pose update: triggers shadow motion.
        tracker.updatePoses(
            all = all,
            scene = scene,
            dt = 0.2f,
            nowNanos = 2_500_000_000L,
            ownAvatarId = avatarId,
        )
        assertTrue(st.poseRevision != drawnObj.appliedPoseRevision)
        stepGles(2_500_000_000L)
        assertEquals(1, riggedPoseUploads)
        assertEquals(2, shadowMotionCalls)
    }

    @Test
    fun gpuSkinnedAvatarBodyPackingWithoutVertexFetchRemapPreservesMorphTargetAlignment() {
        val compacted = AvatarBodyMesh.COMPACTED_MESH
        val morphTable = AvatarBodyMesh.MORPH_TARGETS
        val maxIdx = (compacted.boneCount - 1).coerceIn(0, SharedBoneStagingBuffer.MAX_GPU_BONES)
        val layout = Geometry.selectConsolidatedVertexLayout(compacted.faces)

        val packedPreservedFaces = compacted.faces.map { face ->
            Geometry.packRiggedFace(
                f = face,
                maxBoneIndex = maxIdx,
                vertexLayout = layout,
                optimizeCache = true,
                remapVertexFetch = false,
            )
        }

        fun readPackedPositions(packed: PackedFilamentMeshFace): FloatArray {
            val out = FloatArray(packed.vertexCount * 3)
            val buf = packed.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
            val stride = packed.vertexLayout.strideBytes
            for (v in 0 until packed.vertexCount) {
                val base = v * stride
                if (packed.vertexLayout == FilamentVertexLayout.COMPACT_HALF) {
                    out[v * 3] = decodeHalfBitsToFloat(buf.getShort(base))
                    out[v * 3 + 1] = decodeHalfBitsToFloat(buf.getShort(base + 2))
                    out[v * 3 + 2] = decodeHalfBitsToFloat(buf.getShort(base + 4))
                } else {
                    out[v * 3] = buf.getFloat(base)
                    out[v * 3 + 1] = buf.getFloat(base + 4)
                    out[v * 3 + 2] = buf.getFloat(base + 8)
                }
            }
            return out
        }

        fun readPackedIndices(packed: PackedFilamentMeshFace): IntArray {
            val ib = packed.indexBuffer.duplicate().order(ByteOrder.nativeOrder())
            return if (packed.useUintIndices) {
                IntArray(packed.indexCount) { ib.int }
            } else {
                IntArray(packed.indexCount) { ib.short.toInt() and 0xFFFF }
            }
        }

        // 1. Every avatar face keeps original vertex order and valid cache-optimized triangle indices.
        for (faceIdx in compacted.faces.indices) {
            val originalFace = compacted.faces[faceIdx]
            val packed = packedPreservedFaces[faceIdx]
            assertEquals(originalFace.vertexCount, packed.vertexCount)
            assertEquals(originalFace.indices.size, packed.indexCount)
            val packedPositions = readPackedPositions(packed)
            val maxPosErr = maxDelta(originalFace.positions, packedPositions)
            assertTrue(
                "Avatar face $faceIdx packed with remapVertexFetch=false must keep original vertex order (err=$maxPosErr)",
                maxPosErr < 2e-3f,
            )
            val packedIndices = readPackedIndices(packed)
            val expectedForsythIndices = VertexCacheOptimizer.optimizeTriangleOrder(
                originalFace.indices,
                originalFace.vertexCount,
            )
            assertArrayEquals(
                "Avatar face $faceIdx must retain Forsyth triangle cache reordering when remapVertexFetch=false",
                expectedForsythIndices,
                packedIndices,
            )
        }

        // 2. Adding AvatarBodyMesh.MORPH_TARGETS deltas to packed vertices matches CPU-morphed positions 1:1.
        val morphChecks = listOf(
            Triple(AvatarBodyMesh.FACE_HEAD_LOWER, ClassicVertexMorphWeights.TARGET_CHIN_CLEFT, ClassicVertexMorphWeights(chinCleft = 1f)),
            Triple(AvatarBodyMesh.FACE_HEAD_UPPER, ClassicVertexMorphWeights.TARGET_EAR_ANGLE, ClassicVertexMorphWeights(earAngle = 1f)),
            Triple(AvatarBodyMesh.FACE_EYES, ClassicVertexMorphWeights.TARGET_EYE_POP, ClassicVertexMorphWeights(eyePop = 1f)),
        )
        for ((faceIdx, targetIdx, unitWeights) in morphChecks) {
            val expectedMorphed = AvatarBodyMesh.bindFacesFor(unitWeights)[faceIdx]
            val targetData = morphTable.targets.first { it.targetIndex == targetIdx }
            val faceVertOffset = morphTable.faceVertexOffsets[faceIdx]
            val basePositions = readPackedPositions(packedPreservedFaces[faceIdx])
            val appliedMorphed = FloatArray(basePositions.size) { k ->
                basePositions[k] + targetData.positionDeltas[faceVertOffset * 3 + k]
            }
            val err = maxDelta(expectedMorphed.positions, appliedMorphed)
            assertTrue(
                "Morph target $targetIdx on face $faceIdx must align 1:1 with packed vertices (err=$err)",
                err < 2e-3f,
            )
        }

        // 3. Contrast: enabling vertex-fetch remapping permutes morphable avatar face vertices and breaks alignment.
        val remappedHeadLower = Geometry.packRiggedFace(
            f = compacted.faces[AvatarBodyMesh.FACE_HEAD_LOWER],
            maxBoneIndex = maxIdx,
            vertexLayout = layout,
            optimizeCache = true,
            remapVertexFetch = true,
        )
        val remappedMismatch = maxDelta(
            compacted.faces[AvatarBodyMesh.FACE_HEAD_LOWER].positions,
            readPackedPositions(remappedHeadLower),
        )
        assertTrue(
            "Vertex-fetch remapping permutes FACE_HEAD_LOWER vertices, justifying remapVertexFetch=false (err=$remappedMismatch)",
            remappedMismatch > 0.01f,
        )
    }

    private fun maxDelta(a: FloatArray, b: FloatArray): Float {
        assertEquals(a.size, b.size)
        var maxDist = 0f
        var i = 0
        while (i + 2 < a.size) {
            val dx = a[i] - b[i]
            val dy = a[i + 1] - b[i + 1]
            val dz = a[i + 2] - b[i + 2]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d > maxDist) maxDist = d
            i += 3
        }
        return maxDist
    }
}
