package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Unit tests for offline dressing room rigged mesh and face-count lookup helpers
 * ([resolveOfflineAttachmentIsRigged], [resolveOfflineAttachmentFaceCount]) and BoM classic-slot
 * hiding + cache invalidation across async offline asset loads.
 */
class OfflineDressingRoomRiggedBomTest {

    @Test
    fun resolveOfflineAttachmentIsRiggedRequiresMeshSkinAndRiggedFace() {
        val riggedMeshId = UUID.randomUUID()
        val skinWithoutRiggedFacesMeshId = UUID.randomUUID()
        val riggedFaceWithoutSkinMeshId = UUID.randomUUID()
        val staticMeshId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()

        val loadedMeshes = mapOf(
            riggedMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = false), testFace(1, rigged = true)),
                hasSkin = true,
                skin = testSkin(),
            ),
            skinWithoutRiggedFacesMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = false)),
                hasSkin = true,
                skin = testSkin(),
            ),
            riggedFaceWithoutSkinMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true)),
                hasSkin = false,
                skin = null,
            ),
            staticMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = false)),
                hasSkin = false,
                skin = null,
            ),
        )

        assertTrue(resolveOfflineAttachmentIsRigged(meshAttachment(1L, ATTACH_RIGHT_HAND, riggedMeshId), loadedMeshes))
        assertFalse(resolveOfflineAttachmentIsRigged(meshAttachment(2L, ATTACH_RIGHT_HAND, skinWithoutRiggedFacesMeshId), loadedMeshes))
        assertFalse(resolveOfflineAttachmentIsRigged(meshAttachment(3L, ATTACH_RIGHT_HAND, riggedFaceWithoutSkinMeshId), loadedMeshes))
        assertFalse(resolveOfflineAttachmentIsRigged(meshAttachment(4L, ATTACH_RIGHT_HAND, staticMeshId), loadedMeshes))
        assertFalse(resolveOfflineAttachmentIsRigged(meshAttachment(5L, ATTACH_RIGHT_HAND, missingMeshId), loadedMeshes))
        assertFalse(resolveOfflineAttachmentIsRigged(primAttachment(6L, ATTACH_RIGHT_HAND), loadedMeshes))
    }

    @Test
    fun resolveOfflineAttachmentFaceCountReturnsDecodedFaceCountForMeshesAndNullOtherwise() {
        val threeFaceMeshId = UUID.randomUUID()
        val emptyFaceMeshId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()

        val loadedMeshes = mapOf(
            threeFaceMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true), testFace(1, rigged = true), testFace(2, rigged = false)),
                hasSkin = true,
                skin = testSkin(),
            ),
            emptyFaceMeshId to LlMesh.Decoded(
                lod = "high",
                faces = emptyList(),
                hasSkin = false,
                skin = null,
            ),
        )

        assertEquals(3, resolveOfflineAttachmentFaceCount(meshAttachment(1L, ATTACH_RIGHT_HAND, threeFaceMeshId), loadedMeshes))
        assertNull(resolveOfflineAttachmentFaceCount(meshAttachment(2L, ATTACH_RIGHT_HAND, emptyFaceMeshId), loadedMeshes))
        assertNull(resolveOfflineAttachmentFaceCount(meshAttachment(3L, ATTACH_RIGHT_HAND, missingMeshId), loadedMeshes))
        assertNull(resolveOfflineAttachmentFaceCount(primAttachment(4L, ATTACH_CHEST), loadedMeshes))
    }

    @Test
    fun riggedBomBodyOnPeripheralPointHidesClassicSlotsWhileUnriggedPeripheralAccessoryDoesNot() {
        val riggedBodyMeshId = UUID.randomUUID()
        val unriggedHandheldMeshId = UUID.randomUUID()

        val riggedBody = meshAttachment(
            localId = 100L,
            attachmentPoint = ATTACH_RIGHT_HAND,
            meshAssetId = riggedBodyMeshId,
            textures = TextureEntry(
                default = opaqueFace(AvatarTextureSlots.BOM_UPPER),
                faces = mapOf(1 to opaqueFace(AvatarTextureSlots.BOM_LOWER)),
            ),
        )
        val unriggedHandheldMesh = meshAttachment(
            localId = 101L,
            attachmentPoint = ATTACH_LEFT_HAND,
            meshAssetId = unriggedHandheldMeshId,
            textures = TextureEntry(
                default = opaqueFace(AvatarTextureSlots.BOM_HEAD),
                faces = emptyMap(),
            ),
        )
        val unriggedFootPrim = primAttachment(
            localId = 102L,
            attachmentPoint = ATTACH_LEFT_FOOT,
            textures = TextureEntry(
                default = opaqueFace(AvatarTextureSlots.BOM_EYES),
                faces = emptyMap(),
            ),
        )

        val loadedMeshes = mapOf(
            riggedBodyMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true), testFace(1, rigged = true)),
                hasSkin = true,
                skin = testSkin(),
            ),
            unriggedHandheldMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = false)),
                hasSkin = false,
                skin = null,
            ),
        )

        val attachments = listOf(riggedBody, unriggedHandheldMesh, unriggedFootPrim)
        val hidden = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = attachments,
            readyAttachmentIds = setOf(100L, 101L, 102L),
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, loadedMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, loadedMeshes) },
        )

        assertEquals(
            setOf(AvatarTextureSlots.UPPER_BAKED, AvatarTextureSlots.LOWER_BAKED),
            hidden,
        )
        assertFalse(AvatarTextureSlots.HEAD_BAKED in hidden)
        assertFalse(AvatarTextureSlots.EYES_BAKED in hidden)
    }

    @Test
    fun faceCountLookupLimitsInspectionToDecodedMeshFacesInsteadOfDefaultMaxFaces() {
        val singleFaceMeshId = UUID.randomUUID()
        val neutralTexId = UUID.randomUUID()

        val singleFaceRiggedBody = meshAttachment(
            localId = 200L,
            attachmentPoint = ATTACH_RIGHT_HAND,
            meshAssetId = singleFaceMeshId,
            textures = TextureEntry(
                default = opaqueFace(neutralTexId),
                faces = mapOf(
                    0 to opaqueFace(AvatarTextureSlots.BOM_UPPER),
                    2 to opaqueFace(AvatarTextureSlots.BOM_LOWER),
                ),
            ),
        )

        val loadedMeshes = mapOf(
            singleFaceMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true)),
                hasSkin = true,
                skin = testSkin(),
            ),
        )

        val hidden = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = listOf(singleFaceRiggedBody),
            readyAttachmentIds = setOf(200L),
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, loadedMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, loadedMeshes) },
        )

        assertEquals(setOf(AvatarTextureSlots.UPPER_BAKED), hidden)
        assertFalse(AvatarTextureSlots.LOWER_BAKED in hidden)
    }

    @Test
    fun sparseRiggedMeshUsesSlotSpanSoTrailingBomSlotHidesClassicBody() {
        val sparseMeshId = UUID.randomUUID()
        val neutralTexId = UUID.randomUUID()

        val sparseRiggedBody = meshAttachment(
            localId = 201L,
            attachmentPoint = ATTACH_RIGHT_HAND,
            meshAssetId = sparseMeshId,
            textures = TextureEntry(
                default = opaqueFace(neutralTexId),
                faces = mapOf(
                    0 to opaqueFace(AvatarTextureSlots.BOM_UPPER),
                    3 to opaqueFace(AvatarTextureSlots.BOM_LOWER),
                    4 to opaqueFace(AvatarTextureSlots.BOM_HEAD),
                ),
            ),
        )

        // Sparse mesh: slots 1 and 2 were NoGeometry and skipped, leaving faces at [0, 3] (size 2, slot span 4).
        val loadedMeshes = mapOf(
            sparseMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true), testFace(3, rigged = true)),
                hasSkin = true,
                skin = testSkin(),
            ),
        )

        assertEquals(4, resolveOfflineAttachmentFaceCount(sparseRiggedBody, loadedMeshes))

        val hidden = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = listOf(sparseRiggedBody),
            readyAttachmentIds = setOf(201L),
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, loadedMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, loadedMeshes) },
        )

        assertEquals(
            setOf(AvatarTextureSlots.UPPER_BAKED, AvatarTextureSlots.LOWER_BAKED),
            hidden,
        )
        assertFalse("Out-of-span face index 4 must not hide HEAD_BAKED", AvatarTextureSlots.HEAD_BAKED in hidden)
    }

    @Test
    fun poseCoordinatorInvalidatesBomCacheWhenDecodedAssetsVersionAdvances() {
        val avatarId = UUID.randomUUID()
        val avatarLocalId = 10L
        val riggedBodyLocalId = 20L
        val riggedBodyMeshId = UUID.randomUUID()

        val scene = SceneStore()
        scene.putObject(
            SimObject(
                localId = avatarLocalId,
                fullId = avatarId,
                parentId = 0L,
                pcode = PCode.AVATAR,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, 1.8f),
            ),
        )
        scene.putObject(
            meshAttachment(
                localId = riggedBodyLocalId,
                parentId = avatarLocalId,
                attachmentPoint = ATTACH_RIGHT_HAND,
                meshAssetId = riggedBodyMeshId,
                textures = TextureEntry(
                    default = opaqueFace(AvatarTextureSlots.BOM_UPPER),
                    faces = mapOf(1 to opaqueFace(AvatarTextureSlots.BOM_LOWER)),
                ),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()

        // Before async offline asset load completes (version 0): mesh is not decoded yet.
        val emptyMeshes = emptyMap<UUID, LlMesh.Decoded>()
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = avatarId,
            readyAttachmentIds = null,
            readyAttachmentsVersion = 0L,
            meshDecodeVersion = 0L,
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, emptyMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, emptyMeshes) },
            gpuMorphTargetsSupported = false,
        )
        assertFalse(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.UPPER_BAKED))
        assertFalse(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.LOWER_BAKED))

        // After async offline asset load completes (version 1): mesh is decoded and rigged.
        val loadedMeshes = mapOf(
            riggedBodyMeshId to LlMesh.Decoded(
                lod = "high",
                faces = listOf(testFace(0, rigged = true), testFace(1, rigged = true)),
                hasSkin = true,
                skin = testSkin(),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_000_000L,
            ownAvatarId = avatarId,
            readyAttachmentIds = null,
            readyAttachmentsVersion = 0L,
            meshDecodeVersion = 1L,
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, loadedMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, loadedMeshes) },
            gpuMorphTargetsSupported = false,
        )
        assertTrue(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.UPPER_BAKED))
        assertTrue(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.LOWER_BAKED))

        // After decodedAssets are cleared (version 2): BoM hiding invalidates back to unhidden.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 3_000_000L,
            ownAvatarId = avatarId,
            readyAttachmentIds = null,
            readyAttachmentsVersion = 0L,
            meshDecodeVersion = 2L,
            faceCountLookup = { obj -> resolveOfflineAttachmentFaceCount(obj, emptyMeshes) },
            isRiggedLookup = { obj -> resolveOfflineAttachmentIsRigged(obj, emptyMeshes) },
            gpuMorphTargetsSupported = false,
        )
        assertFalse(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.UPPER_BAKED))
        assertFalse(coordinator.isClassicSlotHidden(avatarLocalId, AvatarTextureSlots.LOWER_BAKED))
    }

    private fun testSkin(): LlMesh.MeshSkin {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        return LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identity.copyOf(),
            inverseBind = listOf(identity.copyOf()),
            altInverseBind = null,
            pelvisOffset = 0f,
        )
    }

    private fun testFace(faceIndex: Int, rigged: Boolean): MeshFace = MeshFace(
        faceIndex = faceIndex,
        positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
        skinJoints = if (rigged) intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) else null,
        skinWeights = if (rigged) floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f) else null,
    )

    private fun opaqueFace(textureId: UUID): FaceAppearance = FaceAppearance(
        textureId = textureId,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    private fun meshAttachment(
        localId: Long,
        attachmentPoint: Int,
        meshAssetId: UUID,
        parentId: Long = 10L,
        textures: TextureEntry? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID.randomUUID(),
        parentId = parentId,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 0.5f),
        attachmentPoint = attachmentPoint,
        sculpt = SculptInfo(meshAssetId, 5),
        textures = textures,
    )

    private fun primAttachment(
        localId: Long,
        attachmentPoint: Int,
        parentId: Long = 10L,
        textures: TextureEntry? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID.randomUUID(),
        parentId = parentId,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.2f, 0.2f, 0.2f),
        attachmentPoint = attachmentPoint,
        textures = textures,
    )

    private companion object {
        const val ATTACH_CHEST = 1
        const val ATTACH_LEFT_HAND = 5
        const val ATTACH_RIGHT_HAND = 6
        const val ATTACH_LEFT_FOOT = 7
    }
}
