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
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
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
    fun filamentSyncUploadsMorphedBindVerticesOnlyOnVertexMorphRevisionChange() {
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
        )
        val state = coordinator.stateFor(avatar.localId)!!
        assertEquals(0L, state.vertexMorphRevision)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, state.cachedBodyCompactedMesh)

        var appliedPoseRev = state.poseRevision
        var appliedMorphRev = state.vertexMorphRevision
        var morphUploadCount = 0
        var boneUploadCount = 0
        var lastUploadedFaces: List<MeshFace>? = null

        fun runFilamentSync() {
            syncFilamentAvatarBodyState(
                state = state,
                isGpuSkinned = true,
                ownsFaces = true,
                faceCount = AvatarBodyMesh.FACES.size,
                appliedPoseRevision = appliedPoseRev,
                appliedVertexMorphRevision = appliedMorphRev,
                uploadMorphedBindVertices = { faces ->
                    morphUploadCount++
                    lastUploadedFaces = faces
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

        // 1. Steady animated frame with unchanged shape: bone palette uploads, zero morph rebuilds.
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = avatarId,
        )
        runFilamentSync()
        assertEquals(0, morphUploadCount)
        assertEquals(1, boneUploadCount)

        // 2. Sweep Chin Cleft to max: morph revision advances and morphed bind-pose vertices upload once.
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val morphedVp = VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f)
        setVisualParams(scene, avatarId, morphedVp, version = 2)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_100_000_000L,
            ownAvatarId = avatarId,
        )
        assertEquals(1L, state.vertexMorphRevision)
        val cachedMorphedMesh = state.cachedBodyCompactedMesh
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, cachedMorphedMesh)

        runFilamentSync()
        assertEquals(1, morphUploadCount)
        assertEquals(2, boneUploadCount)
        val uploadedLowerHead = lastUploadedFaces!![AvatarBodyMesh.FACE_HEAD_LOWER]
        assertTrue(
            "Uploaded lower head must carry Chin Cleft vertex deformation",
            maxDelta(AvatarBodyMesh.COMPACTED_MESH.faces[AvatarBodyMesh.FACE_HEAD_LOWER].positions, uploadedLowerHead.positions) > 0.002f,
        )

        // 3. Subsequent animated frames with unchanged vertex morphs reuse cached mesh & GPU skinning only.
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.1f,
            nowNanos = 3_500_000_000L,
            ownAvatarId = avatarId,
        )
        assertSame(cachedMorphedMesh, state.cachedBodyCompactedMesh)
        assertEquals(1L, state.vertexMorphRevision)
        runFilamentSync()
        assertEquals("Steady animation frames must not re-upload morphed vertices", 1, morphUploadCount)
        assertEquals(3, boneUploadCount)

        // 4. Resetting back to default restores neutral compacted mesh and uploads once.
        setVisualParams(scene, avatarId, defaultVp.copyOf(), version = 3)
        coordinator.updatePoses(
            all = all,
            scene = scene,
            dt = 0.016f,
            nowNanos = 3_600_000_000L,
            ownAvatarId = avatarId,
        )
        assertEquals(2L, state.vertexMorphRevision)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, state.cachedBodyCompactedMesh)
        runFilamentSync()
        assertEquals(2, morphUploadCount)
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
