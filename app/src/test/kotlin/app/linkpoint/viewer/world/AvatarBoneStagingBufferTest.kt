package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral unit tests for [SharedBoneStagingBuffer] and [AvatarRenderer]'s single-entity
 * split-renderable bone upload helpers.
 */
class AvatarBoneStagingBufferTest {

    @Test
    fun drawnEntityDoesNotDeclarePerEntityBoneBuffers() {
        val fieldNames = WorldRenderer.Drawn::class.java.declaredFields.map { it.name }.toSet()
        assertFalse("WorldRenderer.Drawn must not retain boneBuffer", "boneBuffer" in fieldNames)
        assertFalse("WorldRenderer.Drawn must not retain boneScratch", "boneScratch" in fieldNames)
    }

    @Test
    fun stagingBufferReusesSharedArraysAcrossEqualAndSmallerBoneCounts() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val pose = AvatarRig.computePose(1.8f)

        val skin26 = AvatarBodyMesh.SKIN
        val count26 = skin26.jointNames.size
        val buf26 = staging.stage(count26) { scratch ->
            coordinator.flattenBonePalette(skin26, pose, scratch)
        }
        assertNotNull(buf26)
        buf26!!
        assertTrue("Shared staging ByteBuffer must be direct", buf26.isDirect)
        assertEquals(ByteOrder.nativeOrder(), buf26.order())
        assertEquals(0, buf26.position())
        assertEquals(count26 * 64, buf26.limit())
        assertEquals(count26 * 64, buf26.capacity())

        val initialScratch = staging.scratch
        val initialBuffer = staging.directBuffer
        val initialFloatView = staging.floatView
        assertNotNull(initialScratch)
        assertNotNull(initialFloatView)
        assertSame(buf26, initialBuffer)

        val expected26 = MeshSkinner.paletteInto(skin26, pose)
        assertArrayEquals(expected26, readFloats(buf26, count26 * 16), 1e-6f)

        // Smaller bone count must reuse FloatArray, direct ByteBuffer, and FloatBuffer view with updated limit.
        val skin12 = syntheticSkin(12)
        val buf12 = staging.stage(12) { scratch ->
            coordinator.flattenBonePalette(skin12, pose, scratch)
        }
        assertNotNull(buf12)
        buf12!!
        assertSame("FloatArray scratch must be reused for smaller bone count", initialScratch, staging.scratch)
        assertSame("Direct ByteBuffer must be reused for smaller bone count", initialBuffer, staging.directBuffer)
        assertSame("FloatBuffer view must be reused for smaller bone count", initialFloatView, staging.floatView)
        assertSame(initialBuffer, buf12)
        assertEquals(0, buf12.position())
        assertEquals(12 * 64, buf12.limit())
        assertEquals(count26 * 64, buf12.capacity())

        val expected12 = MeshSkinner.paletteInto(skin12, pose)
        assertArrayEquals(expected12, readFloats(buf12, 12 * 16), 1e-6f)

        // Uploading original bone count again continues to reuse the same tuple.
        val buf26Again = staging.stage(count26) { scratch ->
            coordinator.flattenBonePalette(skin26, pose, scratch)
        }
        assertSame(initialScratch, staging.scratch)
        assertSame(initialBuffer, buf26Again)
        assertSame(initialFloatView, staging.floatView)
        assertEquals(count26 * 64, buf26Again!!.limit())
    }

    @Test
    fun stagingBufferGrowsLazilyUpTo255BonesAndRejectsOutOfRangeCounts() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val pose = AvatarRig.computePose(1.75f)

        // Invalid counts before any allocation must not allocate.
        assertNull(staging.stage(0) { scratch -> coordinator.flattenBonePalette(syntheticSkin(1), pose, scratch) })
        assertNull(staging.stage(-4) { scratch -> coordinator.flattenBonePalette(syntheticSkin(1), pose, scratch) })
        assertNull(staging.stage(256) { scratch -> coordinator.flattenBonePalette(syntheticSkin(256), pose, scratch) })
        assertNull(staging.scratch)
        assertNull(staging.directBuffer)

        val buf60 = staging.stage(60) { scratch ->
            coordinator.flattenBonePalette(syntheticSkin(60), pose, scratch)
        }!!
        assertEquals(60 * 64, buf60.capacity())
        val scratch60 = staging.scratch!!

        val buf159 = staging.stage(159) { scratch ->
            coordinator.flattenBonePalette(syntheticSkin(159), pose, scratch)
        }!!
        assertNotSame(buf60, buf159)
        assertNotSame(scratch60, staging.scratch)
        assertEquals(159 * 64, buf159.capacity())

        val skin255 = syntheticSkin(SharedBoneStagingBuffer.MAX_GPU_BONES)
        val buf255 = staging.stage(SharedBoneStagingBuffer.MAX_GPU_BONES) { scratch ->
            coordinator.flattenBonePalette(skin255, pose, scratch)
        }!!
        assertEquals(255 * 16, staging.scratch!!.size)
        assertEquals(255 * 64, buf255.capacity())
        assertEquals(255 * 64, buf255.limit())
        assertEquals(0, buf255.position())

        val totalStagingBytes = staging.scratch!!.size * Float.SIZE_BYTES + buf255.capacity()
        assertEquals(32_640, totalStagingBytes)
        assertTrue("Total staging memory must stay <= 31.9 KiB (32,665 B)", totalStagingBytes <= 32_665)

        // Out-of-range request after reaching 255 bones must not grow beyond 255.
        assertNull(staging.stage(256) { scratch -> coordinator.flattenBonePalette(syntheticSkin(256), pose, scratch) })
        assertEquals(255 * 16, staging.scratch!!.size)
        assertEquals(255 * 64, staging.directBuffer!!.capacity())
    }

    @Test
    fun stagingBufferClearReleasesReferencesAndReallocatesLazily() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val pose = AvatarRig.computePose(1.9f)
        val skin = AvatarBodyMesh.SKIN
        val boneCount = skin.jointNames.size

        val firstBuf = staging.stage(boneCount) { scratch ->
            coordinator.flattenBonePalette(skin, pose, scratch)
        }!!
        val firstScratch = staging.scratch!!
        val firstFloatView = staging.floatView!!
        val firstFloats = readFloats(firstBuf, boneCount * 16)

        staging.clear()
        assertNull("Trim/clear must null shared FloatArray", staging.scratch)
        assertNull("Trim/clear must null shared direct ByteBuffer", staging.directBuffer)
        assertNull("Trim/clear must null cached FloatBuffer view", staging.floatView)

        val secondBuf = staging.stage(boneCount) { scratch ->
            coordinator.flattenBonePalette(skin, pose, scratch)
        }!!
        assertNotNull(staging.scratch)
        assertNotNull(staging.directBuffer)
        assertNotNull(staging.floatView)
        assertNotSame(firstScratch, staging.scratch)
        assertNotSame(firstBuf, secondBuf)
        assertNotSame(firstFloatView, staging.floatView)
        assertArrayEquals(firstFloats, readFloats(secondBuf, boneCount * 16), 1e-6f)
    }

    @Test
    fun splitRenderableSyncUploadsActivePoseForSystemAvatarRiggedAttachmentAndAnimesh() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()

        val avatarId = 101L
        val avatarUuid = UUID.randomUUID()
        val animeshRootId = 202L
        val animeshUuid = UUID.randomUUID()
        val attachmentId = 303L
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = avatarId,
                fullId = avatarUuid,
                pcode = PCode.AVATAR,
                position = Vec3(10f, 10f, 22f),
                scale = Vec3(0.45f, 0.6f, 2.05f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = animeshRootId,
                fullId = animeshUuid,
                pcode = PCode.PRIM,
                position = Vec3(12f, 10f, 22f),
                scale = Vec3(1f, 1f, 1f),
                isAnimesh = true,
            ),
        )
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = avatarUuid)

        val mixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit_blend_2pass"))

        // 1. System avatar body split sync
        val avatarUploads = mutableListOf<Pair<Int, FloatArray>>()
        val avatarSplit = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
            primaryEntity = 10,
            currentBlendEntity = 0,
            currentPrimaryFaceIndices = intArrayOf(0, 1),
            currentBlendFaceIndices = IntArray(0),
            plan = mixedPlan,
            hiddenInScene = false,
            createCompanionEntity = { 11 },
            destroyCompanionEntity = {},
            rebuildRenderable = { _, _, _, _, _ -> },
            updatePriorityAndLayer = { _, _, _ -> },
            applyCompanionTransform = {},
            syncSkinningBones = { ent ->
                val uploaded = AvatarRenderer.uploadResolvedBonesToEntity(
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
                    fallbackScaleZ = 2.05f,
                ) { buf, count ->
                    avatarUploads += ent to readFloats(buf, count * 16)
                }
                assertTrue(uploaded)
            },
        )
        assertTrue(avatarSplit.rebuilt)
        assertEquals(listOf(10, 11), avatarUploads.map { it.first })
        val expectedAvatarPalette = MeshSkinner.paletteInto(AvatarBodyMesh.SKIN, coordinator.poseFor(avatarId)!!)
        assertArrayEquals(expectedAvatarPalette, avatarUploads[0].second, 1e-6f)
        assertArrayEquals(expectedAvatarPalette, avatarUploads[1].second, 1e-6f)

        val sharedScratchAfterAvatar = staging.scratch
        val sharedBufferAfterAvatar = staging.directBuffer

        // 2. Rigged attachment split sync (reuses the same shared buffer when boneCount <= system avatar's)
        val attachmentSkin = syntheticSkin(16)
        val attachmentUploads = mutableListOf<Pair<Int, FloatArray>>()
        val _ = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
            primaryEntity = 20,
            currentBlendEntity = 0,
            currentPrimaryFaceIndices = intArrayOf(0, 1),
            currentBlendFaceIndices = IntArray(0),
            plan = mixedPlan,
            hiddenInScene = false,
            createCompanionEntity = { 21 },
            destroyCompanionEntity = {},
            rebuildRenderable = { _, _, _, _, _ -> },
            updatePriorityAndLayer = { _, _, _ -> },
            applyCompanionTransform = {},
            syncSkinningBones = { ent ->
                val uploaded = AvatarRenderer.uploadResolvedBonesToEntity(
                    coordinator = coordinator,
                    staging = staging,
                    isGpuSkinned = true,
                    boneCount = attachmentSkin.jointNames.size,
                    isSystemAvatar = false,
                    isAnimesh = false,
                    riggedSkin = attachmentSkin,
                    objectLocalId = attachmentId,
                    animeshRootLocalId = null,
                    ownerAvatarLocalId = avatarId,
                    fallbackScaleZ = 2.05f,
                ) { buf, count ->
                    attachmentUploads += ent to readFloats(buf, count * 16)
                }
                assertTrue(uploaded)
            },
        )
        assertEquals(listOf(20, 21), attachmentUploads.map { it.first })
        assertSame(sharedScratchAfterAvatar, staging.scratch)
        assertSame(sharedBufferAfterAvatar, staging.directBuffer)
        val expectedAttachmentPalette = MeshSkinner.paletteInto(attachmentSkin, coordinator.poseFor(avatarId)!!)
        assertArrayEquals(expectedAttachmentPalette, attachmentUploads[0].second, 1e-6f)
        assertArrayEquals(expectedAttachmentPalette, attachmentUploads[1].second, 1e-6f)

        // 3. Animesh split sync (uses animesh pose and Animesh bind-pose fallback when uncached)
        val animeshSkin = syntheticSkin(20)
        val animeshUploads = mutableListOf<Pair<Int, FloatArray>>()
        val _ = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
            primaryEntity = 30,
            currentBlendEntity = 0,
            currentPrimaryFaceIndices = intArrayOf(0, 1),
            currentBlendFaceIndices = IntArray(0),
            plan = mixedPlan,
            hiddenInScene = false,
            createCompanionEntity = { 31 },
            destroyCompanionEntity = {},
            rebuildRenderable = { _, _, _, _, _ -> },
            updatePriorityAndLayer = { _, _, _ -> },
            applyCompanionTransform = {},
            syncSkinningBones = { ent ->
                val uploaded = AvatarRenderer.uploadResolvedBonesToEntity(
                    coordinator = coordinator,
                    staging = staging,
                    isGpuSkinned = true,
                    boneCount = animeshSkin.jointNames.size,
                    isSystemAvatar = false,
                    isAnimesh = true,
                    riggedSkin = animeshSkin,
                    objectLocalId = 999L,
                    animeshRootLocalId = animeshRootId,
                    ownerAvatarLocalId = null,
                    fallbackScaleZ = 1.0f,
                ) { buf, count ->
                    animeshUploads += ent to readFloats(buf, count * 16)
                }
                assertTrue(uploaded)
            },
        )
        assertEquals(listOf(30, 31), animeshUploads.map { it.first })
        val expectedAnimeshPose = coordinator.animeshPoseFor(animeshRootId) ?: AvatarRig.computeAnimeshPose()
        val expectedAnimeshPalette = MeshSkinner.paletteInto(animeshSkin, expectedAnimeshPose)
        assertArrayEquals(expectedAnimeshPalette, animeshUploads[0].second, 1e-6f)
        assertArrayEquals(expectedAnimeshPalette, animeshUploads[1].second, 1e-6f)
    }

    @Test
    fun splitUploadPreservesFallbackPosesWhenCoordinatorHasNoCachedState() {
        val emptyCoordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val skin = syntheticSkin(8)

        var animeshFloats: FloatArray? = null
        assertTrue(
            AvatarRenderer.uploadResolvedBonesToEntity(
                coordinator = emptyCoordinator,
                staging = staging,
                isGpuSkinned = true,
                boneCount = 8,
                isSystemAvatar = false,
                isAnimesh = true,
                riggedSkin = skin,
                objectLocalId = 777L,
                animeshRootLocalId = 777L,
                ownerAvatarLocalId = null,
                fallbackScaleZ = 2.4f,
            ) { buf, count ->
                animeshFloats = readFloats(buf, count * 16)
            },
        )
        val expectedAnimeshFallback = MeshSkinner.paletteInto(skin, AvatarRig.computeAnimeshPose())
        assertArrayEquals(expectedAnimeshFallback, animeshFloats, 1e-6f)

        var attachmentFloats: FloatArray? = null
        assertTrue(
            AvatarRenderer.uploadResolvedBonesToEntity(
                coordinator = emptyCoordinator,
                staging = staging,
                isGpuSkinned = true,
                boneCount = 8,
                isSystemAvatar = false,
                isAnimesh = false,
                riggedSkin = skin,
                objectLocalId = 888L,
                animeshRootLocalId = null,
                ownerAvatarLocalId = 555L,
                fallbackScaleZ = 1.95f,
            ) { buf, count ->
                attachmentFloats = readFloats(buf, count * 16)
            },
        )
        val expectedAttachmentFallback = MeshSkinner.paletteInto(skin, AvatarRig.computePose(1.95f))
        assertArrayEquals(expectedAttachmentFallback, attachmentFloats, 1e-6f)

        // Non-GPU-skinned entity is a clean no-op.
        var nonGpuCalled = false
        assertFalse(
            AvatarRenderer.uploadResolvedBonesToEntity(
                coordinator = emptyCoordinator,
                staging = staging,
                isGpuSkinned = false,
                boneCount = 8,
                isSystemAvatar = true,
                isAnimesh = false,
                riggedSkin = null,
                objectLocalId = 1L,
                animeshRootLocalId = null,
                ownerAvatarLocalId = 1L,
                fallbackScaleZ = 1.7f,
            ) { _, _ ->
                nonGpuCalled = true
            },
        )
        assertFalse(nonGpuCalled)
    }

    @Test
    fun stagingBufferCachesAndReusesFloatViewAcrossUploadsAndResetsOnClear() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val pose = AvatarRig.computePose(1.85f)

        val skin24 = syntheticSkin(24)
        assertNotNull(staging.stage(24) { scratch -> coordinator.flattenBonePalette(skin24, pose, scratch) })
        val initialFloatView = staging.floatView
        assertNotNull("floatView must be cached after first stage()", initialFloatView)

        // Equal bone count reuses exact FloatBuffer view instance.
        assertNotNull(staging.stage(24) { scratch -> coordinator.flattenBonePalette(skin24, pose, scratch) })
        assertSame("floatView must be reused for equal bone count", initialFloatView, staging.floatView)

        // Smaller bone count reuses exact FloatBuffer view instance.
        val skin10 = syntheticSkin(10)
        val buf10 = staging.stage(10) { scratch -> coordinator.flattenBonePalette(skin10, pose, scratch) }!!
        assertSame("floatView must be reused for smaller bone count", initialFloatView, staging.floatView)
        assertArrayEquals(MeshSkinner.paletteInto(skin10, pose), readFloats(buf10, 10 * 16), 1e-6f)

        // Growing directBuffer recreates floatView cleanly.
        val skin48 = syntheticSkin(48)
        val buf48 = staging.stage(48) { scratch -> coordinator.flattenBonePalette(skin48, pose, scratch) }!!
        assertNotNull(staging.floatView)
        assertNotSame("floatView must be recreated when directBuffer grows", initialFloatView, staging.floatView)
        assertArrayEquals(MeshSkinner.paletteInto(skin48, pose), readFloats(buf48, 48 * 16), 1e-6f)

        // clear() nulls floatView along with scratch and directBuffer.
        staging.clear()
        assertNull("clear() must null cached floatView", staging.floatView)
        assertNull(staging.directBuffer)
        assertNull(staging.scratch)
    }

    @Test
    fun uploadResolvedBonesToEntityWithCompactedActiveJointIndicesStagesOnlyCompactedMatrices() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val compactedBody = AvatarBodyMesh.COMPACTED
        val fallbackScaleZ = 1.92f
        val expectedPose = AvatarRig.computePose(fallbackScaleZ)
        val expectedCompacted = MeshSkinner.paletteInto(
            AvatarBodyMesh.SKIN,
            expectedPose,
            compactedBody.activeJointIndices,
        )

        var uploadedCount = -1
        var uploadedFloats: FloatArray? = null
        val ok = AvatarRenderer.uploadResolvedBonesToEntity(
            coordinator = coordinator,
            staging = staging,
            isGpuSkinned = true,
            boneCount = compactedBody.boneCount,
            isSystemAvatar = true,
            isAnimesh = false,
            riggedSkin = null,
            objectLocalId = 42L,
            animeshRootLocalId = null,
            ownerAvatarLocalId = 42L,
            fallbackScaleZ = fallbackScaleZ,
            activeJointIndices = compactedBody.activeJointIndices,
        ) { buf, count ->
            uploadedCount = count
            uploadedFloats = readFloats(buf, count * 16)
        }
        assertTrue(ok)
        assertEquals(compactedBody.boneCount, uploadedCount)
        assertTrue(uploadedCount < AvatarBodyMesh.SKIN.jointNames.size)
        assertArrayEquals(expectedCompacted, uploadedFloats, 1e-6f)
    }

    @Test
    fun reskinCpuFacesIntoReusesScratchBuffersAndMatchesUncompactedSkinningForAvatarBodyAndRiggedAttachments() {
        val coordinator = SharedAvatarPoseCoordinator()
        val skinScratch = MeshSkinner.CpuSkinScratch()
        var paletteScratch: FloatArray? = null

        val pose1 = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.WALK, phaseSeconds = 0.2f)
        val pose2 = AvatarRig.computePose(avatarScaleZ = 1.85f, motion = AvatarMotionPose.RUN, phaseSeconds = 0.8f)

        // 1. System avatar body CPU fallback (compacted faces + activeJointIndices)
        val compactedBody = AvatarBodyMesh.COMPACTED
        val bodyUpdatedPos = ArrayList<FloatArray>()
        val bodyUpdatedNrm = ArrayList<FloatArray>()
        var bodyBounds: FloatArray? = null

        val ok1 = AvatarRenderer.reskinCpuFacesInto(
            coordinator = coordinator,
            skin = AvatarBodyMesh.SKIN,
            pose = pose1,
            cpuFaces = compactedBody.faces,
            activeJointIndices = compactedBody.activeJointIndices,
            paletteScratch = paletteScratch,
            skinScratch = skinScratch,
            onPaletteScratch = { paletteScratch = it },
            updateFace = { _, vertexCount, positions, normals, _, _, outBoundsMinMax ->
                bodyUpdatedPos += positions.copyOf(vertexCount * 3)
                bodyUpdatedNrm += normals.copyOf(vertexCount * 3)
                computeMinMax(vertexCount, positions, outBoundsMinMax)
                true
            },
            onBoundsComputed = { minX, minY, minZ, maxX, maxY, maxZ ->
                bodyBounds = floatArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
            },
        )
        assertTrue(ok1)
        assertNotNull(bodyBounds)
        val expectedBody1 = AvatarBodyMesh.skinFor(pose1)
        assertEquals(expectedBody1.size, bodyUpdatedPos.size)
        for (i in expectedBody1.indices) {
            assertArrayEquals(expectedBody1[i].positions, bodyUpdatedPos[i], 1e-5f)
            assertArrayEquals(expectedBody1[i].normals, bodyUpdatedNrm[i], 1e-5f)
        }

        // Capture steady-state scratch references after warmup.
        val posRef = skinScratch.positions
        val nrmRef = skinScratch.normals
        val nrmMatRef = skinScratch.normalMatrices
        val palRef = paletteScratch
        assertNotNull(palRef)

        // Second pose update on AvatarBodyMesh must reuse every scratch array without reallocating.
        bodyUpdatedPos.clear()
        bodyUpdatedNrm.clear()
        val ok2 = AvatarRenderer.reskinCpuFacesInto(
            coordinator = coordinator,
            skin = AvatarBodyMesh.SKIN,
            pose = pose2,
            cpuFaces = compactedBody.faces,
            activeJointIndices = compactedBody.activeJointIndices,
            paletteScratch = paletteScratch,
            skinScratch = skinScratch,
            onPaletteScratch = { paletteScratch = it },
            updateFace = { _, vertexCount, positions, normals, _, _, outBoundsMinMax ->
                assertSame("positions scratch must be reused", posRef, positions)
                assertSame("normals scratch must be reused", nrmRef, normals)
                bodyUpdatedPos += positions.copyOf(vertexCount * 3)
                bodyUpdatedNrm += normals.copyOf(vertexCount * 3)
                computeMinMax(vertexCount, positions, outBoundsMinMax)
                true
            },
            onBoundsComputed = { _, _, _, _, _, _ -> },
        )
        assertTrue(ok2)
        assertSame("paletteScratch must be reused", palRef, paletteScratch)
        assertSame("normalMatrices scratch must be reused", nrmMatRef, skinScratch.normalMatrices)
        val expectedBody2 = AvatarBodyMesh.skinFor(pose2)
        for (i in expectedBody2.indices) {
            assertArrayEquals(expectedBody2[i].positions, bodyUpdatedPos[i], 1e-5f)
            assertArrayEquals(expectedBody2[i].normals, bodyUpdatedNrm[i], 1e-5f)
        }

        // 2. Rigged attachment CPU fallback (uncompacted faces, activeJointIndices = null)
        val attachmentSkin = syntheticSkin(12)
        val attachmentFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 0.2f, 0.1f, 0.4f, -0.1f, 0.3f, 0.2f),
            normals = floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 2, 0, 0, 4, 2, 0, 0, 6, 4, 0, 0),
            skinWeights = floatArrayOf(0.5f, 0.5f, 0f, 0f, 0.7f, 0.3f, 0f, 0f, 0.8f, 0.2f, 0f, 0f),
        )
        var attPos: FloatArray? = null
        var attNrm: FloatArray? = null
        val okAtt = AvatarRenderer.reskinCpuFacesInto(
            coordinator = coordinator,
            skin = attachmentSkin,
            pose = pose2,
            cpuFaces = listOf(attachmentFace),
            activeJointIndices = null,
            paletteScratch = paletteScratch,
            skinScratch = skinScratch,
            onPaletteScratch = { paletteScratch = it },
            updateFace = { _, vertexCount, positions, normals, _, _, outBoundsMinMax ->
                assertSame("positions scratch must be reused for smaller attachment", posRef, positions)
                assertSame("normals scratch must be reused for smaller attachment", nrmRef, normals)
                attPos = positions.copyOf(vertexCount * 3)
                attNrm = normals.copyOf(vertexCount * 3)
                computeMinMax(vertexCount, positions, outBoundsMinMax)
                true
            },
            onBoundsComputed = { _, _, _, _, _, _ -> },
        )
        assertTrue(okAtt)
        assertSame("paletteScratch must be reused for smaller attachment skin", palRef, paletteScratch)
        assertSame("normalMatrices scratch must be reused for smaller attachment skin", nrmMatRef, skinScratch.normalMatrices)
        val expectedAtt = MeshSkinner.skinFace(attachmentFace, attachmentSkin, pose2)
        assertArrayEquals(expectedAtt.positions, attPos, 1e-5f)
        assertArrayEquals(expectedAtt.normals, attNrm, 1e-5f)
    }

    private fun computeMinMax(vertexCount: Int, positions: FloatArray, out: FloatArray) {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (v in 0 until vertexCount) {
            val x = positions[v * 3]
            val y = positions[v * 3 + 1]
            val z = positions[v * 3 + 2]
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
        out[0] = minX
        out[1] = minY
        out[2] = minZ
        out[3] = maxX
        out[4] = maxY
        out[5] = maxZ
    }

    @Test
    fun uploadResolvedBonesToEntityWithCompactedJointsUploadsOnlyActiveMatrices() {
        val coordinator = SharedAvatarPoseCoordinator()
        val staging = SharedBoneStagingBuffer()
        val compacted = AvatarBodyMesh.COMPACTED_MESH

        var uploadedCount = 0
        var uploadedFloats: FloatArray? = null
        assertTrue(
            AvatarRenderer.uploadResolvedBonesToEntity(
                coordinator = coordinator,
                staging = staging,
                isGpuSkinned = true,
                boneCount = compacted.boneCount,
                isSystemAvatar = true,
                isAnimesh = false,
                riggedSkin = null,
                objectLocalId = 42L,
                animeshRootLocalId = null,
                ownerAvatarLocalId = 42L,
                fallbackScaleZ = 1.85f,
                activeJointIndices = compacted.activeJointIndices,
            ) { buf, count ->
                uploadedCount = count
                uploadedFloats = readFloats(buf, count * 16)
            },
        )
        assertEquals(compacted.boneCount, uploadedCount)
        assertTrue(uploadedCount < AvatarBodyMesh.SKIN.jointNames.size)
        val expected = MeshSkinner.paletteCompactedInto(
            AvatarBodyMesh.SKIN,
            AvatarRig.computePose(1.85f),
            compacted.activeJointIndices,
        )
        assertArrayEquals(expected, uploadedFloats, 1e-6f)
    }

    @Test
    fun cpuFallbackSkinningReusesScratchAndMatchesReferenceForAvatarBodyAndRiggedAttachment() {
        val skinScratch = MeshSkinner.CpuSkinScratch()
        var paletteScratch: FloatArray? = null

        // 1. System AvatarBodyMesh over two distinct poses
        val compactedBody = AvatarBodyMesh.COMPACTED_MESH
        val poseA = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.STAND, 0f)
        val poseB = AvatarRig.computePose(1.8f, 0f, AvatarMotionPose.WALK, 0.35f)

        fun runBodyPass(pose: AvatarPose): List<Pair<FloatArray, FloatArray>> {
            val captured = ArrayList<Pair<FloatArray, FloatArray>>(compactedBody.faces.size)
            var unionCalled = false
            val ok = AvatarRenderer.skinFacesCpuInto(
                skin = AvatarBodyMesh.SKIN,
                pose = pose,
                cpuFaces = compactedBody.faces,
                paletteScratch = paletteScratch,
                skinScratch = skinScratch,
                activeJointIndices = compactedBody.activeJointIndices,
                onPaletteScratch = { paletteScratch = it },
                updateFace = { _, vertexCount, positions, normals, _, _, outBounds ->
                    var minX = Float.MAX_VALUE
                    var minY = Float.MAX_VALUE
                    var minZ = Float.MAX_VALUE
                    var maxX = -Float.MAX_VALUE
                    var maxY = -Float.MAX_VALUE
                    var maxZ = -Float.MAX_VALUE
                    for (v in 0 until vertexCount) {
                        val p3 = v * 3
                        minX = minOf(minX, positions[p3])
                        minY = minOf(minY, positions[p3 + 1])
                        minZ = minOf(minZ, positions[p3 + 2])
                        maxX = maxOf(maxX, positions[p3])
                        maxY = maxOf(maxY, positions[p3 + 1])
                        maxZ = maxOf(maxZ, positions[p3 + 2])
                    }
                    outBounds[0] = minX
                    outBounds[1] = minY
                    outBounds[2] = minZ
                    outBounds[3] = maxX
                    outBounds[4] = maxY
                    outBounds[5] = maxZ
                    captured += positions.copyOf(vertexCount * 3) to normals.copyOf(vertexCount * 3)
                    true
                },
                onUnionBounds = { _, _, _, _, _, _ -> unionCalled = true },
            )
            assertTrue(ok)
            assertTrue(unionCalled)
            return captured
        }

        val bodyA = runBodyPass(poseA)
        val posRefAfterA = skinScratch.positions
        val nrmRefAfterA = skinScratch.normals
        val nrmMatRefAfterA = skinScratch.normalMatrices
        val palRefAfterA = paletteScratch!!

        val bodyB = runBodyPass(poseB)
        assertSame("CpuSkinScratch.positions must be reused across poses", posRefAfterA, skinScratch.positions)
        assertSame("CpuSkinScratch.normals must be reused across poses", nrmRefAfterA, skinScratch.normals)
        assertSame("CpuSkinScratch.normalMatrices must be reused across poses", nrmMatRefAfterA, skinScratch.normalMatrices)
        assertSame("CPU palette scratch must be reused across poses", palRefAfterA, paletteScratch)

        val expectedBodyA = AvatarBodyMesh.skinFor(poseA)
        val expectedBodyB = AvatarBodyMesh.skinFor(poseB)
        for (i in expectedBodyA.indices) {
            assertArrayEquals(expectedBodyA[i].positions, bodyA[i].first, 1e-4f)
            assertArrayEquals(expectedBodyA[i].normals, bodyA[i].second, 1e-4f)
            assertArrayEquals(expectedBodyB[i].positions, bodyB[i].first, 1e-4f)
            assertArrayEquals(expectedBodyB[i].normals, bodyB[i].second, 1e-4f)
        }

        // 2. Rigged attachment face over two poses reuses the same CpuSkinScratch and paletteScratch
        val attachmentSkin = syntheticSkin(16)
        val attachmentFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 1f, 0.1f, 0f, 1.1f, 0f, 0.1f, 1.2f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 1, 0, 0, 1, 2, 0, 0, 2, 3, 0, 0),
            skinWeights = floatArrayOf(0.5f, 0.5f, 0f, 0f, 0.7f, 0.3f, 0f, 0f, 0.4f, 0.6f, 0f, 0f),
        )
        var capturedAttPos: FloatArray? = null
        var capturedAttNrm: FloatArray? = null
        assertTrue(
            AvatarRenderer.skinFacesCpuInto(
                skin = attachmentSkin,
                pose = poseB,
                cpuFaces = listOf(attachmentFace),
                paletteScratch = paletteScratch,
                skinScratch = skinScratch,
                activeJointIndices = null,
                onPaletteScratch = { paletteScratch = it },
                updateFace = { _, vertexCount, positions, normals, _, _, outBounds ->
                    outBounds[0] = -1f
                    outBounds[1] = -1f
                    outBounds[2] = -1f
                    outBounds[3] = 1f
                    outBounds[4] = 1f
                    outBounds[5] = 1f
                    capturedAttPos = positions.copyOf(vertexCount * 3)
                    capturedAttNrm = normals.copyOf(vertexCount * 3)
                    true
                },
                onUnionBounds = { _, _, _, _, _, _ -> },
            ),
        )
        assertSame("Smaller attachment must reuse CpuSkinScratch.positions", posRefAfterA, skinScratch.positions)
        assertSame("Smaller attachment must reuse CpuSkinScratch.normals", nrmRefAfterA, skinScratch.normals)
        assertSame("Smaller attachment must reuse paletteScratch", palRefAfterA, paletteScratch)
        val expectedAtt = MeshSkinner.skinFace(attachmentFace, attachmentSkin, poseB)
        assertArrayEquals(expectedAtt.positions, capturedAttPos, 1e-4f)
        assertArrayEquals(expectedAtt.normals, capturedAttNrm, 1e-4f)
    }

    @Test
    fun riggedMeshCacheKeysSeparateMeshLevelCompactedFromPerFaceOrUncompacted() {
        val assetId = UUID.randomUUID()
        val sharedCompacted = SharedGeometryKey.RiggedMesh(assetId, "high_lod", maxBoneIndex = 23, maxBonesLimit = 255, meshLevelCompacted = true)
        val sharedPerFace = SharedGeometryKey.RiggedMesh(assetId, "high_lod", maxBoneIndex = 23, maxBonesLimit = 255, meshLevelCompacted = false)
        assertFalse("SharedGeometryKey.RiggedMesh must not collide across compaction modes", sharedCompacted == sharedPerFace)

        val cacheCompacted = RiggedMeshCacheKey(assetId, "high_lod", maxBoneIndex = 23, maxBonesLimit = 255, meshLevelCompacted = true)
        val cacheUncompacted = RiggedMeshCacheKey(assetId, "high_lod", maxBoneIndex = 23, maxBonesLimit = 255, meshLevelCompacted = false)
        assertFalse("RiggedMeshCacheKey must not collide across compaction modes", cacheCompacted == cacheUncompacted)
    }

    private fun readFloats(buf: ByteBuffer, count: Int): FloatArray {
        val out = FloatArray(count)
        buf.duplicate().order(buf.order()).asFloatBuffer().get(out)
        return out
    }

    private fun syntheticSkin(jointCount: Int): LlMesh.MeshSkin {
        val baseJoints = listOf(
            "mPelvis",
            "mTorso",
            "mChest",
            "mNeck",
            "mHead",
            "mCollarLeft",
            "mShoulderLeft",
            "mElbowLeft",
            "mWristLeft",
            "mCollarRight",
            "mShoulderRight",
            "mElbowRight",
            "mWristRight",
            "mHipLeft",
            "mKneeLeft",
            "mAnkleLeft",
            "mHipRight",
            "mKneeRight",
            "mAnkleRight",
        )
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val names = List(jointCount) { i ->
            if (i < baseJoints.size) baseJoints[i] else "mCustomJoint$i"
        }
        val invBinds = List(jointCount) { identity.copyOf() }
        return LlMesh.MeshSkin(
            jointNames = names,
            bindShape = identity.copyOf(),
            inverseBind = invBinds,
            altInverseBind = null,
            pelvisOffset = null,
        )
    }
}
