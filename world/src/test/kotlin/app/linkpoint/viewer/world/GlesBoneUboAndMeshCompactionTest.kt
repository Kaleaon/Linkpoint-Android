package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesRiggedSkinningPlan
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.planGlesAvatarBodySkinning
import app.linkpoint.viewer.world.gles.planGlesRiggedMeshSkinning
import app.linkpoint.viewer.world.gles.updateGlesRiggedPoseInPlace
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying the OpenGL ES 3.0 255-bone UBO budget, bone UBO sizing/clamping,
 * mesh-level joint compaction before per-face fallback, direct GPU skinning for Bento avatars and
 * [AvatarBodyMesh], and reference-identity bone UBO upload deduplication.
 */
class GlesBoneUboAndMeshCompactionTest {
    private fun makeBuffer(
        faceIndex: Int,
        isRigged: Boolean = true,
    ): GlesMeshBuffer = GlesMeshBuffer(
        vbo = faceIndex + 1,
        ibo = faceIndex + 101,
        indexCount = 3,
        indexType = 0x1403, // GL_UNSIGNED_SHORT
        vertexCount = 3,
        faceIndex = faceIndex,
        isRigged = isRigged,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    /** Creates a synthetic rigged face that weights every joint index in [jointRange]. */
    private fun makeRiggedFace(
        faceIndex: Int,
        jointRange: IntRange,
    ): MeshFace {
        val jointList = jointRange.toList()
        val vertexCount = maxOf(3, (jointList.size + 3) / 4)
        val positions = FloatArray(vertexCount * 3) { idx -> (idx % 3).toFloat() * 0.1f }
        val normals = FloatArray(vertexCount * 3) { idx -> if (idx % 3 == 2) 1f else 0f }
        val uvs = FloatArray(vertexCount * 2)
        val indices = IntArray(3) { it }
        val skinJoints = IntArray(vertexCount * 4)
        val skinWeights = FloatArray(vertexCount * 4)
        for (i in jointList.indices) {
            skinJoints[i] = jointList[i]
            skinWeights[i] = 0.25f
        }
        // Ensure every vertex has at least one non-zero weight.
        for (v in 0 until vertexCount) {
            val base = v * 4
            if (skinWeights[base] == 0f) {
                skinJoints[base] = jointList.first()
                skinWeights[base] = 1f
            }
        }
        return MeshFace(
            faceIndex = faceIndex,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = skinJoints,
            skinWeights = skinWeights,
        )
    }

    private fun makeSyntheticSkin(jointCount: Int): LlMesh.MeshSkin {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        return LlMesh.MeshSkin(
            jointNames = List(jointCount) { idx -> "mCustomJoint$idx" },
            bindShape = identity,
            inverseBind = List(jointCount) { identity },
            altInverseBind = null,
            pelvisOffset = null,
        )
    }

    @Test
    fun es3BoneBudgetMatchesFilamentAndAllFourRiggedShadersDeclare255Bones() {
        assertEquals(255, GlesShaderCatalog.MAX_GPU_BONES_ES3)
        assertEquals(SharedBoneStagingBuffer.MAX_GPU_BONES, GlesShaderCatalog.MAX_GPU_BONES_ES3)
        assertEquals(24, GlesShaderCatalog.MAX_GPU_BONES_ES2)
        assertEquals(16_320, GlesShaderCatalog.BONE_UBO_BYTES)
        assertTrue(
            "BoneUniforms UBO (${GlesShaderCatalog.BONE_UBO_BYTES} B) must stay <= 16,384 B ES 3.0 minimum",
            GlesShaderCatalog.BONE_UBO_BYTES <= 16_384,
        )

        val riggedPrograms =
            listOf(
                GlesShaderProgramId.RIGGED_MESH,
                GlesShaderProgramId.AVATAR_SILHOUETTE,
                GlesShaderProgramId.SHADOW_RIGGED,
                GlesShaderProgramId.SHADOW_RIGGED_MASKED,
            )
        for (id in riggedPrograms) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            assertTrue("${id.name} ES3 must declare BoneUniforms", "BoneUniforms" in es3.vertexSource)
            assertTrue("${id.name} ES3 must declare highp mat4 uBones[255]", "highp mat4 uBones[255]" in es3.vertexSource)
            assertTrue("${id.name} ES3 must clamp joint indices to 254.0", "254.0" in es3.vertexSource)

            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
            assertTrue("${id.name} ES2 must declare uniform mat4 uBones[24]", "uniform mat4 uBones[24]" in es2.vertexSource)
            assertTrue("${id.name} ES2 must clamp joint indices to 23.0", "23.0" in es2.vertexSource)
        }
    }

    @Test
    fun uniformBuffersAllocates16320ByteBoneBufferAndUploadsOnlyActiveBoneBytes() {
        val ubos = GlesUniformBuffers()
        assertEquals(16_320, ubos.boneBufferCapacityBytes)

        // 159-joint Bento skeleton uploads exactly 159 * 64 = 10,176 bytes.
        assertEquals(159 * 64, GlesUniformBuffers.computeBoneUploadByteCount(159, 159 * 16))
        // Full 255-bone palette uploads 16,320 bytes.
        assertEquals(255 * 64, GlesUniformBuffers.computeBoneUploadByteCount(255, 255 * 16))
        // Requests exceeding 255 bones clamp to 255 * 64 = 16,320 bytes.
        assertEquals(255 * 64, GlesUniformBuffers.computeBoneUploadByteCount(300, 300 * 16))
        // Truncated backing array never over-reads past boneMatrices.size.
        assertEquals(32 * 64, GlesUniformBuffers.computeBoneUploadByteCount(159, 32 * 16))
        // Non-positive bone counts or empty arrays upload 0 bytes.
        assertEquals(0, GlesUniformBuffers.computeBoneUploadByteCount(0, 16))
        assertEquals(0, GlesUniformBuffers.computeBoneUploadByteCount(-4, 16))
        assertEquals(0, GlesUniformBuffers.computeBoneUploadByteCount(10, 0))
    }

    @Test
    fun bento159JointRiggedMeshAndAvatarBodyMeshTakeDirectGpuPathOnEs3() {
        val bentoJointCount = AvatarRig.JOINTS.size
        assertEquals(159, bentoJointCount)
        assertEquals(159, AvatarBodyMesh.SKIN.jointNames.size)

        // AvatarBodyMesh uses direct GPU skinning on ES 3.0 (255 bones) and per-face compaction on ES 2.0 (24 bones).
        val es3BodyPlan =
            planGlesAvatarBodySkinning(
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertTrue("AvatarBodyMesh must take DirectGpu on ES 3.0", es3BodyPlan is GlesRiggedSkinningPlan.DirectGpu)
        val directBody = es3BodyPlan as GlesRiggedSkinningPlan.DirectGpu
        assertEquals(159, directBody.boneCount)
        assertSame(AvatarBodyMesh.FACES, directBody.faces)

        val es2BodyPlan =
            planGlesAvatarBodySkinning(
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES2,
            )
        assertTrue("AvatarBodyMesh must fall back to PerFaceCompacted on ES 2.0", es2BodyPlan is GlesRiggedSkinningPlan.PerFaceCompacted)
        assertTrue((es2BodyPlan as GlesRiggedSkinningPlan.PerFaceCompacted).allFacesCompacted)

        // 159-joint multi-face Bento rigged mesh takes direct GPU skinning on ES 3.0.
        val bentoFaces =
            listOf(
                makeRiggedFace(faceIndex = 0, jointRange = 0..79),
                makeRiggedFace(faceIndex = 1, jointRange = 80..158),
            )
        val bentoPlan =
            planGlesRiggedMeshSkinning(
                faces = bentoFaces,
                skinJointCount = bentoJointCount,
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertTrue("159-joint Bento mesh must take DirectGpu on ES 3.0", bentoPlan is GlesRiggedSkinningPlan.DirectGpu)
        assertEquals(159, (bentoPlan as GlesRiggedSkinningPlan.DirectGpu).boneCount)

        // Direct GPU AvatarBodyMesh shares one boneScratch across all 5 faces with 1 UBO upload per pass.
        val tracker = SharedAvatarPoseCoordinator(animFetcher = null)
        val bodyBufs = AvatarBodyMesh.FACES.map { makeBuffer(faceIndex = it.faceIndex, isRigged = true) }
        val drawnAvatar =
            GlesDrawnObject(
                localId = 42L,
                signature = 1,
                faces = bodyBufs,
                apps = List(bodyBufs.size) { null },
                ownsFaces = false,
                ownerAvatarLocalId = 42L,
                jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                isGpuSkinned = true,
                boneCount = directBody.boneCount,
                geometryKind = "AvatarBody",
            )
        assertNull(drawnAvatar.meshActiveJoints)
        assertNull(drawnAvatar.faceActiveJoints)
        assertNull(drawnAvatar.cpuSkinningFaces)

        val pose1 = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.STAND, phaseSeconds = 0f)
        assertTrue(
            updateGlesRiggedPoseInPlace(
                d = drawnAvatar,
                skin = AvatarBodyMesh.SKIN,
                pose = pose1,
                rawFaces = AvatarBodyMesh.FACES,
                flattenBonePalette = tracker::flattenBonePalette,
                updateStaticVertices = { _, _ -> },
            ),
        )
        val sharedBones = drawnAvatar.boneScratch
        assertNotNull(sharedBones)
        assertEquals(159 * 16, sharedBones!!.size)
        assertNull(drawnAvatar.faceBoneScratch)

        // Subsequent pose updates mutate boneScratch in place without changing array identity.
        val pose2 = AvatarRig.computePose(1.8f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.25f)
        assertFalse(
            updateGlesRiggedPoseInPlace(
                d = drawnAvatar,
                skin = AvatarBodyMesh.SKIN,
                pose = pose2,
                rawFaces = AvatarBodyMesh.FACES,
                flattenBonePalette = tracker::flattenBonePalette,
                updateStaticVertices = { _, _ -> },
            ),
        )
        assertSame(sharedBones, drawnAvatar.boneScratch)

        // All 5 faces share the same boneScratch reference, triggering 1 UBO upload per pass.
        val shadowState = GlesDrawShadowState()
        shadowState.beginPass()
        var uploads = 0
        for (i in drawnAvatar.faces.indices) {
            val faceBones = drawnAvatar.faceBoneScratch?.getOrNull(i) ?: drawnAvatar.boneScratch!!
            val faceCount = drawnAvatar.faceBoneCounts?.getOrNull(i) ?: drawnAvatar.boneCount
            if (shadowState.shouldUploadBoneUbo(faceBones, faceCount)) {
                uploads++
            }
        }
        assertEquals(1, uploads)
    }

    @Test
    fun oversized300JointMeshWith180ActiveJointsCompactsAtMeshLevelAndDeduplicatesUboUploads() {
        val faces =
            listOf(
                makeRiggedFace(faceIndex = 0, jointRange = 0..79),
                makeRiggedFace(faceIndex = 1, jointRange = 50..129),
                makeRiggedFace(faceIndex = 2, jointRange = 100..179),
            )
        val plan =
            planGlesRiggedMeshSkinning(
                faces = faces,
                skinJointCount = 300,
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertTrue("300-joint mesh with 180 active joints must use MeshCompacted", plan is GlesRiggedSkinningPlan.MeshCompacted)
        val meshCompacted = (plan as GlesRiggedSkinningPlan.MeshCompacted).compacted
        assertEquals(180, meshCompacted.boneCount)
        assertEquals(3, meshCompacted.faces.size)

        val bufs = meshCompacted.faces.map { makeBuffer(faceIndex = it.faceIndex, isRigged = true) }
        val drawn =
            GlesDrawnObject(
                localId = 99L,
                signature = 7,
                faces = bufs,
                apps = List(bufs.size) { null },
                ownsFaces = false,
                isRiggedAttachment = true,
                ownerAvatarLocalId = 42L,
                isGpuSkinned = true,
                boneCount = meshCompacted.boneCount,
                meshActiveJoints = meshCompacted.activeJointIndices,
                geometryKind = "LLMesh",
            )
        assertNull(drawn.faceActiveJoints)
        assertNull(drawn.faceBoneCounts)
        assertNull(drawn.cpuSkinningFaces)

        val skin = makeSyntheticSkin(300)
        val pose = AvatarRig.computePose(1.8f)
        var poseTag = 1f
        val fakeFlatten: (LlMesh.MeshSkin, app.linkpoint.core.scene.AvatarPose, FloatArray?) -> FloatArray = { s, _, reuse ->
            val needed = s.jointNames.size * 16
            val out = if (reuse != null && reuse.size >= needed) reuse else FloatArray(needed)
            for (j in 0 until s.jointNames.size) {
                val base = j * 16
                out[base + 12] = j.toFloat() + poseTag
            }
            out
        }

        // First pose allocates boneScratch (180 * 16 floats) and reports reference change.
        assertTrue(
            updateGlesRiggedPoseInPlace(
                d = drawn,
                skin = skin,
                pose = pose,
                rawFaces = null,
                flattenBonePalette = fakeFlatten,
                updateStaticVertices = { _, _ -> },
            ),
        )
        val firstBoneArray = drawn.boneScratch
        val firstFullArray = drawn.fullBoneScratch
        assertNotNull(firstBoneArray)
        assertNotNull(firstFullArray)
        assertEquals(180 * 16, firstBoneArray!!.size)
        assertEquals(300 * 16, firstFullArray!!.size)
        assertNull(drawn.faceBoneScratch)
        for (slot in meshCompacted.activeJointIndices.indices) {
            val origJoint = meshCompacted.activeJointIndices[slot]
            assertEquals(origJoint.toFloat() + 1f, firstBoneArray[slot * 16 + 12], 1e-5f)
        }

        // Steady-state pose update mutates boneScratch in place without changing reference identity.
        poseTag = 1000f
        assertFalse(
            updateGlesRiggedPoseInPlace(
                d = drawn,
                skin = skin,
                pose = pose,
                rawFaces = null,
                flattenBonePalette = fakeFlatten,
                updateStaticVertices = { _, _ -> },
            ),
        )
        assertSame(firstBoneArray, drawn.boneScratch)
        assertSame(firstFullArray, drawn.fullBoneScratch)
        for (slot in meshCompacted.activeJointIndices.indices) {
            val origJoint = meshCompacted.activeJointIndices[slot]
            assertEquals(origJoint.toFloat() + 1000f, firstBoneArray[slot * 16 + 12], 1e-5f)
        }

        // All 3 faces share one boneScratch array -> 1 bone UBO upload per render pass.
        val shadowState = GlesDrawShadowState()
        shadowState.beginPass()
        var uploadCount = 0
        for (i in drawn.faces.indices) {
            val faceBones = drawn.faceBoneScratch?.getOrNull(i) ?: drawn.boneScratch!!
            val faceCount = drawn.faceBoneCounts?.getOrNull(i) ?: drawn.boneCount
            assertSame(firstBoneArray, faceBones)
            assertEquals(180, faceCount)
            if (shadowState.shouldUploadBoneUbo(faceBones, faceCount)) {
                uploadCount++
            }
        }
        assertEquals(1, uploadCount)
    }

    @Test
    fun oversizedMeshExceeding255ActiveJointsFallsBackToPerFaceAndCpuSkinning() {
        // Union of active joints = 300 > 255, but each face individually fits in <= 255 -> PerFaceCompacted.
        val perFaceRecoverable =
            listOf(
                makeRiggedFace(faceIndex = 0, jointRange = 0..199),
                makeRiggedFace(faceIndex = 1, jointRange = 200..299),
            )
        val perFacePlan =
            planGlesRiggedMeshSkinning(
                faces = perFaceRecoverable,
                skinJointCount = 300,
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertTrue(perFacePlan is GlesRiggedSkinningPlan.PerFaceCompacted)
        assertTrue((perFacePlan as GlesRiggedSkinningPlan.PerFaceCompacted).allFacesCompacted)

        // Face 0 uses 260 active joints (> 255) while face 1 uses 40 -> mixed PerFaceCompacted + CPU fallback.
        val mixedFaces =
            listOf(
                makeRiggedFace(faceIndex = 0, jointRange = 0..259),
                makeRiggedFace(faceIndex = 1, jointRange = 260..299),
            )
        val mixedPlan =
            planGlesRiggedMeshSkinning(
                faces = mixedFaces,
                skinJointCount = 300,
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertTrue(mixedPlan is GlesRiggedSkinningPlan.PerFaceCompacted)
        val mixed = mixedPlan as GlesRiggedSkinningPlan.PerFaceCompacted
        assertFalse(mixed.allFacesCompacted)
        assertNull(mixed.compactedFaces[0])
        assertNotNull(mixed.compactedFaces[1])

        // All faces exceed 255 active joints -> CpuOnly.
        val cpuOnlyFaces =
            listOf(
                makeRiggedFace(faceIndex = 0, jointRange = 0..260),
            )
        val cpuPlan =
            planGlesRiggedMeshSkinning(
                faces = cpuOnlyFaces,
                skinJointCount = 300,
                canGpuSkin = true,
                maxBonesSupported = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        assertEquals(GlesRiggedSkinningPlan.CpuOnly, cpuPlan)
    }

    @Test
    fun mixedRiggedAndUnriggedFacesNeverUseSharedGpuMeshPath() {
        val rigged = makeRiggedFace(faceIndex = 3, jointRange = 4..7)
        val unrigged = MeshFace(
            faceIndex = 7,
            positions = rigged.positions,
            normals = rigged.normals,
            uvs = rigged.uvs,
            indices = rigged.indices,
        )
        assertTrue(rigged.isRigged)
        assertFalse(unrigged.isRigged)

        for (faces in listOf(listOf(rigged, unrigged), listOf(unrigged, rigged))) {
            val plan = planGlesRiggedMeshSkinning(
                faces = faces,
                skinJointCount = 16,
                canGpuSkin = true,
                maxBonesSupported = 24,
            )
            assertTrue(plan is GlesRiggedSkinningPlan.PerFaceCompacted)
            val perFace = plan as GlesRiggedSkinningPlan.PerFaceCompacted
            assertFalse(perFace.allFacesCompacted)
            assertEquals(2, perFace.compactedFaces.size)
            val riggedIndex = faces.indexOf(rigged)
            val staticIndex = faces.indexOf(unrigged)
            val compacted = perFace.compactedFaces[riggedIndex]!!
            assertEquals(3, compacted.face.faceIndex)
            assertTrue(compacted.activeJointIndices.contentEquals(intArrayOf(4, 5, 6, 7)))
            assertNull(perFace.compactedFaces[staticIndex])
        }

        assertEquals(
            GlesRiggedSkinningPlan.CpuOnly,
            planGlesRiggedMeshSkinning(listOf(unrigged), 16, true, 24),
        )
        assertEquals(
            GlesRiggedSkinningPlan.CpuOnly,
            planGlesRiggedMeshSkinning(listOf(rigged, unrigged), 16, false, 24),
        )
    }

    @Test
    fun boneUboRingAlignmentWraparoundAndContextLossReset() {
        // Alignment sanitization clamps invalid/zero values to 256 and small values to 16.
        assertEquals(256, GlesUniformBuffers.sanitizeUboOffsetAlignment(0))
        assertEquals(256, GlesUniformBuffers.sanitizeUboOffsetAlignment(-64))
        assertEquals(16, GlesUniformBuffers.sanitizeUboOffsetAlignment(1))
        assertEquals(16, GlesUniformBuffers.sanitizeUboOffsetAlignment(8))
        assertEquals(16, GlesUniformBuffers.sanitizeUboOffsetAlignment(16))
        assertEquals(64, GlesUniformBuffers.sanitizeUboOffsetAlignment(64))
        assertEquals(256, GlesUniformBuffers.sanitizeUboOffsetAlignment(256))
        assertEquals(512, GlesUniformBuffers.sanitizeUboOffsetAlignment(512))

        // Alignment rounding for BoneUniforms (16,320 bytes).
        assertEquals(16_320, GlesUniformBuffers.alignUp(GlesShaderCatalog.BONE_UBO_BYTES, 16))
        assertEquals(16_320, GlesUniformBuffers.alignUp(GlesShaderCatalog.BONE_UBO_BYTES, 64))
        assertEquals(16_384, GlesUniformBuffers.alignUp(GlesShaderCatalog.BONE_UBO_BYTES, 256))
        assertEquals(16_384, GlesUniformBuffers.alignUp(GlesShaderCatalog.BONE_UBO_BYTES, 512))

        val ubos = GlesUniformBuffers()
        ubos.configureRings(64)
        assertEquals(64, ubos.uboOffsetAlignment)
        assertEquals(16_320, ubos.boneRing.slotStrideBytes)
        assertEquals(16_320 * GlesUniformBuffers.BONE_RING_SLOTS, ubos.boneRing.capacityBytes)
        assertEquals(GlesShaderCatalog.BONE_UBO_BYTES, ubos.boneRing.blockSizeBytes)

        // First slot after init/configure does not redundantly orphan; subsequent slots advance by stride.
        for (slot in 0 until GlesUniformBuffers.BONE_RING_SLOTS) {
            val shouldOrphan = ubos.boneRing.advance()
            assertFalse("Slot $slot on first pass should not orphan", shouldOrphan)
            assertEquals(slot * 16_320, ubos.boneRing.lastOffsetBytes)
            assertEquals(0, ubos.boneRing.lastOffsetBytes % 64)
        }

        // Wrapping past the last slot returns to offset 0 and requests orphaning.
        assertTrue("Wraparound to offset 0 must orphan ring buffer", ubos.boneRing.advance())
        assertEquals(0, ubos.boneRing.lastOffsetBytes)
        assertFalse("Slot 1 after wraparound must not orphan", ubos.boneRing.advance())
        assertEquals(16_320, ubos.boneRing.lastOffsetBytes)

        // beginFrame() resets cursor to offset 0 and orphans on the next frame's first write.
        ubos.beginFrame()
        assertEquals(0, ubos.boneRing.nextOffsetBytes)
        assertTrue("First write after beginFrame on a previously written ring must orphan", ubos.boneRing.advance())
        assertEquals(0, ubos.boneRing.lastOffsetBytes)

        // resetAfterContextLoss() restores default alignment, offsets, and clean orphan state.
        ubos.resetAfterContextLoss()
        assertEquals(GlesUniformBuffers.DEFAULT_UBO_OFFSET_ALIGNMENT, ubos.uboOffsetAlignment)
        assertEquals(16_384, ubos.boneRing.slotStrideBytes)
        assertEquals(0, ubos.boneRing.nextOffsetBytes)
        assertFalse(ubos.boneRing.writtenSinceOrphan)
        assertFalse(ubos.boneRing.advance())
        assertEquals(0, ubos.boneRing.lastOffsetBytes)
    }
}
