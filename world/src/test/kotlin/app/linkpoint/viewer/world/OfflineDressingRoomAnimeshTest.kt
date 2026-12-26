package app.linkpoint.viewer.world

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class OfflineDressingRoomAnimeshTest {

    @Test
    fun animeshSkinPartitioningIsolatesAnimeshOverridesFromAvatarAndGroupsMultiPrimLinksets() {
        val avatarMeshId = UUID.randomUUID()
        val singleAnimeshMeshId = UUID.randomUUID()
        val multiPrimChildMeshId = UUID.randomUUID()
        val staticMeshId = UUID.randomUUID()

        val identityMat = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val avatarSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = null,
            pelvisOffset = 0f,
        )
        val animeshAltBind = identityMat.copyOf().apply {
            this[12] = 0.25f
            this[13] = -0.15f
            this[14] = 0.40f
        }
        val singleAnimeshSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = listOf(animeshAltBind),
            pelvisOffset = 0.65f,
        )
        val multiPrimChildSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = null,
            pelvisOffset = -0.30f,
        )

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1, // Chest
                    sculptAssetId = avatarMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4, // Right Shoulder
                    scale = SnapshotVec3(0.5f, 0.5f, 0.8f),
                    sculptAssetId = singleAnimeshMeshId,
                    sculptType = 5,
                    isAnimesh = true,
                ),
                SnapshotAttachment(
                    localId = 300L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3, // Left Shoulder
                    scale = SnapshotVec3(0.4f, 0.4f, 0.6f),
                    isAnimesh = true,
                ),
                SnapshotAttachment(
                    localId = 301L,
                    parentId = 300L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    scale = SnapshotVec3(0.2f, 0.2f, 0.3f),
                    sculptAssetId = multiPrimChildMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 400L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2, // Skull
                    sculptAssetId = staticMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val singleAnimeshLocalId = hydrated.attachmentLocalIds[1]
        val multiPrimRootLocalId = hydrated.attachmentLocalIds[2]
        val multiPrimChildLocalId = hydrated.attachmentLocalIds[3]

        val meshes = mapOf(
            avatarMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = avatarSkin),
            singleAnimeshMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = singleAnimeshSkin),
            multiPrimChildMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = multiPrimChildSkin),
            staticMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = false, skin = null),
        )

        val partition = partitionOfflineRiggedSkins(
            scene = scene,
            avatarLocalId = hydrated.avatarLocalId,
            attachmentLocalIds = hydrated.attachmentLocalIds,
            meshes = meshes,
        )

        assertFalse(partition.isEmpty)
        assertEquals(mapOf(hydrated.avatarLocalId to listOf(avatarSkin)), partition.avatarSkins)
        assertEquals(
            mapOf(
                singleAnimeshLocalId to listOf(singleAnimeshSkin),
                multiPrimRootLocalId to listOf(multiPrimChildSkin),
            ),
            partition.animeshSkins,
        )
        assertFalse(multiPrimChildLocalId in partition.animeshSkins)

        // Verify SharedAvatarPoseCoordinator isolates Animesh joint overrides and pelvis offset
        // from the avatar skeleton while applying them to the Animesh root pose.
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updateJointOverrides(
            avatarSkins = partition.avatarSkins,
            animeshSkins = partition.animeshSkins,
        )
        coordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val baselineCoordinator = SharedAvatarPoseCoordinator()
        baselineCoordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val avatarPose = coordinator.poseFor(hydrated.avatarLocalId)
        val baselineAvatarPose = baselineCoordinator.poseFor(hydrated.avatarLocalId)
        assertNotNull(avatarPose)
        assertNotNull(baselineAvatarPose)
        assertEquals(
            baselineAvatarPose!!.attachmentTransform(4).first.z,
            avatarPose!!.attachmentTransform(4).first.z,
            1e-4f,
        )
        assertEquals(
            baselineAvatarPose.attachmentTransform(4).first.x,
            avatarPose.attachmentTransform(4).first.x,
            1e-4f,
        )

        val animeshPose = coordinator.animeshPoseFor(singleAnimeshLocalId)
        val baselineAnimeshPose = baselineCoordinator.animeshPoseFor(singleAnimeshLocalId)
        assertNotNull(animeshPose)
        assertNotNull(baselineAnimeshPose)
        assertEquals(
            baselineAnimeshPose!!.attachmentTransform(10).first.z + 0.65f,
            animeshPose!!.attachmentTransform(10).first.z,
            1e-3f,
        )
    }

    @Test
    fun offlineAttachmentPlacementRoutesRiggedAnimeshMultiPrimNonAnimeshRiggedAndRigidAttachments() {
        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            attachments = listOf(
                // 0: Non-Animesh rigged mesh attachment
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1, // Chest
                    position = SnapshotVec3(0.1f, 0.2f, 0.3f),
                    scale = SnapshotVec3(0.5f, 0.5f, 0.5f),
                    isAnimesh = false,
                ),
                // 1: Single-prim rigged Animesh attachment on Right Shoulder
                SnapshotAttachment(
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4, // Right Shoulder
                    position = SnapshotVec3(0.05f, -0.04f, 0.08f),
                    scale = SnapshotVec3(0.5f, 0.5f, 0.75f),
                    isAnimesh = true,
                ),
                // 2: Multi-prim Animesh root on Left Shoulder
                SnapshotAttachment(
                    localId = 300L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3, // Left Shoulder
                    position = SnapshotVec3(0.02f, 0.06f, 0.04f),
                    scale = SnapshotVec3(0.4f, 0.4f, 0.6f),
                    isAnimesh = true,
                ),
                // 3: Multi-prim Animesh child prim (isAnimesh = false, inherits from root)
                SnapshotAttachment(
                    localId = 301L,
                    parentId = 300L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    position = SnapshotVec3(0.12f, 0.0f, 0.0f),
                    scale = SnapshotVec3(0.2f, 0.2f, 0.3f),
                    isAnimesh = false,
                ),
                // 4: Multi-prim Animesh root with non-positive scale.z
                SnapshotAttachment(
                    localId = 350L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 6, // Right Hand
                    scale = SnapshotVec3(0.5f, 0.5f, 0f),
                    isAnimesh = true,
                ),
                // 5: Child prim of zero-scale Animesh root (should fall back to child scale.z)
                SnapshotAttachment(
                    localId = 351L,
                    parentId = 350L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    scale = SnapshotVec3(0.2f, 0.2f, 0.45f),
                    isAnimesh = false,
                ),
                // 6: Rigid attachment root on Skull
                SnapshotAttachment(
                    localId = 400L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2, // Skull
                    position = SnapshotVec3(0f, 0f, 0.1f),
                    scale = SnapshotVec3(0.25f, 0.35f, 0.45f),
                    isAnimesh = false,
                ),
                // 7: Rigid attachment child prim
                SnapshotAttachment(
                    localId = 401L,
                    parentId = 400L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    position = SnapshotVec3(0.15f, 0f, 0f),
                    scale = SnapshotVec3(0.1f, 0.2f, 0.3f),
                    isAnimesh = false,
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val avatarObj = scene.get(hydrated.avatarLocalId)!!
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val avatarFallbackScaleZ = 1.8f
        val riggedClothingObj = scene.get(hydrated.attachmentLocalIds[0])!!
        val singleAnimeshObj = scene.get(hydrated.attachmentLocalIds[1])!!
        val multiRootObj = scene.get(hydrated.attachmentLocalIds[2])!!
        val multiChildObj = scene.get(hydrated.attachmentLocalIds[3])!!
        val zeroScaleRootObj = scene.get(hydrated.attachmentLocalIds[4])!!
        val zeroScaleChildObj = scene.get(hydrated.attachmentLocalIds[5])!!
        val rigidRootObj = scene.get(hydrated.attachmentLocalIds[6])!!
        val rigidChildObj = scene.get(hydrated.attachmentLocalIds[7])!!

        // 1. Non-Animesh rigged mesh stays at avatar origin with unit scale and avatar skeleton owner.
        val riggedClothingPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = riggedClothingObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertFalse(riggedClothingPlacement.isRiggedAnimesh)
        assertEquals(hydrated.avatarLocalId, riggedClothingPlacement.rigOwnerLocalId)
        assertEquals(avatarFallbackScaleZ, riggedClothingPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(Vec3.ZERO, riggedClothingPlacement.position)
        assertEquals(Quat.IDENTITY, riggedClothingPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), riggedClothingPlacement.scale)

        // 2. Single-prim rigged Animesh skins against its own root and places on its attachment bone with unit scale.
        val singleAnimeshPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = singleAnimeshObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedSingleTransform = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = singleAnimeshObj,
            member = singleAnimeshObj,
            scene = scene,
            isRigged = true,
            isAnimesh = true,
        )!!
        assertTrue(singleAnimeshPlacement.isRiggedAnimesh)
        assertEquals(singleAnimeshObj.localId, singleAnimeshPlacement.rigOwnerLocalId)
        assertEquals(0.75f, singleAnimeshPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(expectedSingleTransform.first, singleAnimeshPlacement.position)
        assertEquals(expectedSingleTransform.second, singleAnimeshPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), singleAnimeshPlacement.scale)
        assertFalse(
            "Rigged Animesh attachment must not collapse to Vec3.ZERO",
            singleAnimeshPlacement.position == Vec3.ZERO,
        )

        // 3. Multi-prim rigged Animesh child inherits Animesh root owner, root scale.z, and root bone transform.
        val multiChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = multiChildObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedMultiTransform = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = multiRootObj,
            member = multiChildObj,
            scene = scene,
            isRigged = true,
            isAnimesh = true,
        )!!
        assertTrue(multiChildPlacement.isRiggedAnimesh)
        assertEquals(multiRootObj.localId, multiChildPlacement.rigOwnerLocalId)
        assertEquals(0.6f, multiChildPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(expectedMultiTransform.first, multiChildPlacement.position)
        assertEquals(expectedMultiTransform.second, multiChildPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), multiChildPlacement.scale)

        // 4. Non-positive animeshRoot.scale.z falls back to obj.scale.z.
        val zeroScaleChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = zeroScaleChildObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertTrue(zeroScaleChildPlacement.isRiggedAnimesh)
        assertEquals(zeroScaleRootObj.localId, zeroScaleChildPlacement.rigOwnerLocalId)
        assertEquals(0.45f, zeroScaleChildPlacement.fallbackScaleZ, 1e-5f)

        // 5. Rigid root and child attachments keep bone placement and member scale.
        val rigidRootPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = rigidRootObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedRigidRoot = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = rigidRootObj,
            member = rigidRootObj,
            scene = scene,
            isRigged = false,
            isAnimesh = false,
        )!!
        assertFalse(rigidRootPlacement.isRiggedAnimesh)
        assertEquals(expectedRigidRoot.first, rigidRootPlacement.position)
        assertEquals(expectedRigidRoot.second, rigidRootPlacement.rotation)
        assertEquals(Vec3(0.25f, 0.35f, 0.45f), rigidRootPlacement.scale)

        val rigidChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = rigidChildObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedRigidChild = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = rigidRootObj,
            member = rigidChildObj,
            scene = scene,
            isRigged = false,
            isAnimesh = false,
        )!!
        assertFalse(rigidChildPlacement.isRiggedAnimesh)
        assertEquals(expectedRigidChild.first, rigidChildPlacement.position)
        assertEquals(expectedRigidChild.second, rigidChildPlacement.rotation)
        assertEquals(Vec3(0.1f, 0.2f, 0.3f), rigidChildPlacement.scale)

        // 6. Unrigged prim inside an Animesh linkset keeps rigid attachment scale behavior.
        val unriggedAnimeshPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = singleAnimeshObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertFalse(unriggedAnimeshPlacement.isRiggedAnimesh)
        assertEquals(Vec3(0.5f, 0.5f, 0.75f), unriggedAnimeshPlacement.scale)
    }

    @Test
    fun hasCachedAnimationReportsAllBuiltInEmotesGesturesAndDancesAvailableOffline() {
        val tempDir = Files.createTempDirectory("offline-dressing-room-bundled-anims").toFile()
        try {
            val cache = AssetCacheManager(tempDir, initialGridKey = "agni")
            // Every packed built-in gesture, dance, and locomotion UUID must be available offline.
            for (animId in BundledAnims.MANIFEST.keys) {
                assertTrue(
                    "Expected OfflineDressingRoomAssetLoader.hasCachedAnimation=true for bundled $animId",
                    OfflineDressingRoomAssetLoader.hasCachedAnimation(animId, "agni", cache),
                )
            }
            // Every direct built-in ANIM_AGENT_EXPRESS_* emote UUID must also be available offline.
            for (emoteId in BundledAnims.EMOTE_MANIFEST.keys) {
                assertTrue(
                    "Expected OfflineDressingRoomAssetLoader.hasCachedAnimation=true for built-in emote $emoteId",
                    OfflineDressingRoomAssetLoader.hasCachedAnimation(emoteId, "agni", cache),
                )
            }
            // Uncached custom UUID must still report false.
            assertFalse(
                OfflineDressingRoomAssetLoader.hasCachedAnimation(UUID.randomUUID(), "agni", cache),
            )
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
