package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.computeGlesInitialPosedHalfExtents
import app.linkpoint.viewer.world.gles.updateGlesObjectTransform
import app.linkpoint.viewer.world.gles.updateGlesPosedBoundsFromPalette
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AnimeshControllerAndPickingTest {

    private fun identityMat4(tx: Float = 0f, ty: Float = 0f, tz: Float = 0f): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        tx, ty, tz, 1f,
    )

    private fun sampleRiggedFace(): MeshFace = MeshFace(
        faceIndex = 0,
        positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
        skinJoints = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
    )

    private fun sampleSkin(
        jointName: String = "mPelvis",
        altOffset: Vec3? = null,
    ): LlMesh.MeshSkin = LlMesh.MeshSkin(
        jointNames = listOf(jointName),
        bindShape = identityMat4(),
        inverseBind = listOf(identityMat4()),
        altInverseBind = altOffset?.let { listOf(identityMat4(it.x, it.y, it.z)) },
        pelvisOffset = null,
    )

    @Test
    fun objectAnimationPlaysOnRezzedAndAttachedAnimeshAndPromotesActiveCadence() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val stubHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(501, ByteArray(0))
            }
            val animFetcher = AnimFetcher(stubHttp, scope, capability = { null })
            val bundledAnimId = BundledAnims.MANIFEST.keys.first()
            val coordinator = SharedAvatarPoseCoordinator(animFetcher)
            val scene = SceneStore()
            val meshId = UUID.randomUUID()

            val avatar = SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            )
            val rezzedId = UUID.randomUUID()
            val rezzedAnimesh = SimObject(
                localId = 10L,
                fullId = rezzedId,
                pcode = PCode.PRIM,
                isAnimesh = true,
                sculpt = SculptInfo(meshId, type = 5),
                position = Vec3(130f, 128f, 25f),
            )
            val attachedId = UUID.randomUUID()
            val attachedAnimesh = SimObject(
                localId = 20L,
                fullId = attachedId,
                parentId = 1L,
                attachmentPoint = 4, // Right Shoulder
                pcode = PCode.PRIM,
                isAnimesh = true,
                sculpt = SculptInfo(meshId, type = 5),
                position = Vec3(0.2f, 0f, 0.1f),
            )
            val hudAnimesh = SimObject(
                localId = 30L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                pcode = PCode.PRIM,
                isAnimesh = true,
                sculpt = SculptInfo(meshId, type = 5),
            )
            scene.putForTest(avatar)
            scene.putForTest(rezzedAnimesh)
            scene.putForTest(attachedAnimesh)
            scene.putForTest(hudAnimesh)

            // Frame 0: idle (no ObjectAnimation yet).
            coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)
            val rezzedSt = coordinator.animeshStateFor(10L)
            val attachedSt = coordinator.animeshStateFor(20L)
            assertNotNull("Rezzed Animesh must have AnimeshState", rezzedSt)
            assertNotNull("Attached Animesh must have independent AnimeshState", attachedSt)
            assertNull("HUD Animesh must not get an AnimeshState", coordinator.animeshStateFor(30L))
            val idleRezzedRev = rezzedSt!!.poseRevision
            val idleAttachedRev = attachedSt!!.poseRevision

            // 50ms later while idle (< 100ms IDLE_SKIN_INTERVAL_NS): no recompute yet.
            coordinator.updatePoses(scene = scene, dt = 0.050f, nowNanos = 1_050_000_000L)
            assertEquals(idleRezzedRev, rezzedSt.poseRevision)
            assertEquals(idleAttachedRev, attachedSt.poseRevision)

            // Apply ObjectAnimation to both rezzed and attached Animesh.
            scene.applyObjectAnimation(rezzedId, listOf(bundledAnimId), listOf(bundledAnimId to 1))
            scene.applyObjectAnimation(attachedId, listOf(bundledAnimId), listOf(bundledAnimId to 1))

            // Next frame triggers immediate recompute and activates AnimationPlayer tracks.
            coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_066_000_000L)
            assertTrue("Rezzed Animesh animPlayer must have active track", rezzedSt.animPlayer.hasTracks())
            assertTrue("Attached Animesh animPlayer must have active track", attachedSt.animPlayer.hasTracks())
            val revAfterStart = rezzedSt.poseRevision
            assertTrue(revAfterStart > idleRezzedRev)
            assertTrue(attachedSt.poseRevision > idleAttachedRev)

            // 40ms later (> 33ms ACTIVE_SKIN_INTERVAL_NS, < 100ms IDLE): active cadence recomputes!
            coordinator.updatePoses(scene = scene, dt = 0.040f, nowNanos = 1_106_000_000L)
            assertTrue("Active Animesh must step at active cadence", rezzedSt.poseRevision > revAfterStart)

            // Flat-list overload also preserves attached Animesh state and excludes HUD Animesh.
            val flatCoordinator = SharedAvatarPoseCoordinator(animFetcher)
            flatCoordinator.updatePoses(
                all = listOf(avatar, rezzedAnimesh, attachedAnimesh, hudAnimesh),
                scene = scene,
                dt = 0.016f,
                nowNanos = 1_000_000_000L,
            )
            assertNotNull(flatCoordinator.animeshStateFor(10L))
            assertNotNull(flatCoordinator.animeshStateFor(20L))
            assertNull(flatCoordinator.animeshStateFor(30L))
            assertTrue(flatCoordinator.animeshStateFor(20L)!!.animPlayer.hasTracks())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun multiPrimAttachedAnimeshAggregatesJointOverridesWithoutTouchingAvatarSkeleton() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()

        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(128f, 128f, 25f))
        val petRoot = SimObject(
            localId = 50L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 4, // Right Shoulder
            pcode = PCode.PRIM,
            isAnimesh = true,
            sculpt = SculptInfo(meshId, type = 5),
        )
        val petChild = SimObject(
            localId = 51L,
            fullId = UUID.randomUUID(),
            parentId = 50L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            sculpt = SculptInfo(meshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(petRoot)
        scene.putForTest(petChild)

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)

        val rootSkin = sampleSkin("mHead", altOffset = Vec3(0.05f, 0.02f, 0.30f))
        val childSkin = sampleSkin("mTail1", altOffset = Vec3(0f, -0.25f, 0.10f))

        // Renderer routes both rigged prims of the Animesh linkset to animeshSkins[petRoot.localId],
        // leaving avatarSkins[avatar.localId] empty.
        coordinator.updateJointOverrides(
            avatarSkins = emptyMap(),
            animeshSkins = mapOf(petRoot.localId to listOf(rootSkin, childSkin)),
        )

        val petState = coordinator.animeshStateFor(petRoot.localId)!!
        val avatarState = coordinator.stateFor(avatar.localId)!!
        assertTrue("Animesh root must receive root prim joint override", petState.jointPosOverrides.containsKey("mHead"))
        assertTrue("Animesh root must receive child prim joint override", petState.jointPosOverrides.containsKey("mTail1"))
        assertTrue("Wearing avatar must have zero joint overrides from attached Animesh", avatarState.jointPosOverrides.isEmpty())
    }

    @Test
    fun attachedAnimeshTransformAnchorsToAttachmentBoneAtUnitScaleInCoordinatorAndGles() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val avPos = Vec3(128f, 130f, 25f)
        val avRot = Quat.IDENTITY
        val avatar = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = avPos,
            rotation = avRot,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val petOffset = Vec3(0.15f, -0.05f, 0.20f)
        val petRoot = SimObject(
            localId = 60L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 4, // Right Shoulder
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = petOffset,
            rotation = Quat.IDENTITY,
            scale = Vec3(2.5f, 2.5f, 2.5f),
        )
        val petChild = SimObject(
            localId = 61L,
            fullId = UUID.randomUUID(),
            parentId = 60L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0.5f, 0.5f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
        )
        scene.putForTest(avatar)
        scene.putForTest(petRoot)
        scene.putForTest(petChild)

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)

        // Regular rigged avatar attachment still snaps to avatar root.
        val regularRiggedTr = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avPos,
            avatarWorldRot = avRot,
            attachRoot = petRoot,
            member = petRoot,
            scene = scene,
            isRigged = true,
            isAnimesh = false,
        )!!
        assertEquals(avPos, regularRiggedTr.first)
        assertEquals(Vec3(1f, 1f, 1f), regularRiggedTr.third)

        // Attached Animesh root and rigged child both anchor to the Right Shoulder bone + petOffset at unit scale.
        val avatarPose = coordinator.poseFor(avatar.localId)!!
        val (bonePos, boneRot) = avatarPose.attachmentTransform(petRoot.attachmentPoint)
        val expectedPos = avPos + avRot.rotate(bonePos + boneRot.rotate(petOffset))

        val animeshRootTr = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avPos,
            avatarWorldRot = avRot,
            attachRoot = petRoot,
            member = petRoot,
            scene = scene,
            isRigged = false,
            isAnimesh = true,
        )!!
        val animeshChildTr = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avPos,
            avatarWorldRot = avRot,
            attachRoot = petRoot,
            member = petChild,
            scene = scene,
            isRigged = false,
            isAnimesh = true,
        )!!
        assertNotEquals("Attached Animesh must not snap to avatar root", avPos, animeshRootTr.first)
        assertEquals(expectedPos.x, animeshRootTr.first.x, 1e-4f)
        assertEquals(expectedPos.y, animeshRootTr.first.y, 1e-4f)
        assertEquals(expectedPos.z, animeshRootTr.first.z, 1e-4f)
        assertEquals(Vec3(1f, 1f, 1f), animeshRootTr.third)
        assertEquals(expectedPos.x, animeshChildTr.first.x, 1e-4f)
        assertEquals(expectedPos.y, animeshChildTr.first.y, 1e-4f)
        assertEquals(expectedPos.z, animeshChildTr.first.z, 1e-4f)
        assertEquals(Vec3(1f, 1f, 1f), animeshChildTr.third)

        // GlesWorldRenderer's pure-Kotlin transform updater matches identically.
        val glesDrawn = GlesDrawnObject(
            localId = petChild.localId,
            signature = 1,
            faces = emptyList(),
            apps = emptyList(),
            isRiggedAttachment = false,
            isAnimesh = true,
            animeshRootLocalId = petRoot.localId,
            ownerAvatarLocalId = avatar.localId,
            riggedSkin = sampleSkin(),
            isBodyAttachment = true,
        )
        updateGlesObjectTransform(
            d = glesDrawn,
            o = petChild,
            pos = avPos,
            rot = avRot,
            ownerAv = avatar,
            attachRoot = petRoot,
            avatarTracker = coordinator,
            scene = scene,
        )
        assertEquals(expectedPos.x, glesDrawn.worldCenterPos.x, 1e-4f)
        assertEquals(expectedPos.y, glesDrawn.worldCenterPos.y, 1e-4f)
        assertEquals(expectedPos.z, glesDrawn.worldCenterPos.z, 1e-4f)
        assertEquals(Vec3(1f, 1f, 1f), glesDrawn.appliedScale)
    }

    @Test
    fun pickingSupportAnchorsAttachedAnimeshToAttachmentBoneAndUsesAnimeshPose() {
        val scene = SceneStore()
        val pool = SharedRenderResourcePool()
        val riggedMeshId = UUID.randomUUID()
        val decodedRigged = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(sampleRiggedFace()),
            hasSkin = true,
            skin = sampleSkin(),
        )

        val avPos = Vec3(100f, 120f, 25f)
        val avRot = Quat.IDENTITY
        val avatar = SimObject(localId = 1L, pcode = PCode.AVATAR, position = avPos, rotation = avRot, scale = Vec3(0.5f, 0.5f, 1.8f))
        val petRoot = SimObject(
            localId = 70L,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = 4, // Right Shoulder
            isAnimesh = true,
            position = Vec3(0.1f, 0.0f, 0.2f),
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        val petChild = SimObject(
            localId = 71L,
            parentId = 70L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0.5f, 0.5f, 0.5f),
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(petRoot)
        scene.putForTest(petChild)

        val queriedAnimeshIds = ArrayList<Long>()
        val customAnimeshPose = AvatarRig.computePose(0.8f)
        val support = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = pool,
            lodFactorProvider = { 1.0f },
            peekMesh = { id, _ -> if (id == riggedMeshId) decodedRigged else null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
            animeshPoseProvider = { rootId ->
                queriedAnimeshIds += rootId
                customAnimeshPose
            },
        )

        try {
            assertTrue(support.isRiggedMeshObject(petRoot))
            assertTrue(support.isRiggedMeshObject(petChild))

            val (bonePos, boneRot) = AvatarRig.computePose(avatar.scale.z).attachmentTransform(petRoot.attachmentPoint)
            val expectedPos = avPos + avRot.rotate(bonePos + boneRot.rotate(petRoot.position))

            val rootPickTr = support.pickTransformForObject(petRoot)!!
            val childPickTr = support.pickTransformForObject(petChild)!!
            assertNotEquals("Attached Animesh pick transform must not snap to avatar root", avPos, rootPickTr.first)
            assertEquals(expectedPos.x, rootPickTr.first.x, 1e-4f)
            assertEquals(expectedPos.y, rootPickTr.first.y, 1e-4f)
            assertEquals(expectedPos.z, rootPickTr.first.z, 1e-4f)
            assertEquals(expectedPos.x, childPickTr.first.x, 1e-4f)
            assertEquals(expectedPos.y, childPickTr.first.y, 1e-4f)
            assertEquals(expectedPos.z, childPickTr.first.z, 1e-4f)

            val rootFaces = support.cpuFacesForPick(petRoot, distance = 5f)
            val childFaces = support.cpuFacesForPick(petChild, distance = 5f)
            assertNotNull(rootFaces)
            assertNotNull(childFaces)
            assertEquals(
                "Both root and child prims must resolve Animesh pose from animeshRoot.localId",
                listOf(petRoot.localId, petRoot.localId),
                queriedAnimeshIds,
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun idleAnimeshCoordinatorProducesBindPoseWithoutHumanoidStandOrGrounding() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()
        val rezzedAnimesh = SimObject(
            localId = 80L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            isAnimesh = true,
            sculpt = SculptInfo(meshId, type = 5),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(0.5f, 0.5f, 2.75f), // non-default scale.z must not trigger humanoid scaling/grounding
        )
        scene.putForTest(rezzedAnimesh)

        // Creation frame.
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)
        val initialPose = coordinator.animeshPoseFor(80L)!!
        assertEquals(1f, initialPose.heightScale, 1e-6f)
        assertEquals(0f, initialPose.pelvisZ, 1e-6f)
        for (joint in AvatarRig.JOINTS) {
            val rot = initialPose.jointRotation(joint.name)
            val sign = if (rot.w < 0f) -1f else 1f
            assertEquals("${joint.name}.rot.x", 0f, rot.x * sign, 1e-5f)
            assertEquals("${joint.name}.rot.y", 0f, rot.y * sign, 1e-5f)
            assertEquals("${joint.name}.rot.z", 0f, rot.z * sign, 1e-5f)
            assertEquals("${joint.name}.rot.w", 1f, rot.w * sign, 1e-5f)
        }

        // Subsequent idle tick past IDLE_SKIN_INTERVAL_NS must still stay in bind pose (no breathing sway).
        coordinator.updatePoses(scene = scene, dt = 0.5f, nowNanos = 1_500_000_000L)
        val tickedPose = coordinator.animeshPoseFor(80L)!!
        assertEquals(1f, tickedPose.heightScale, 1e-6f)
        assertEquals(0f, tickedPose.pelvisZ, 1e-6f)
        for (name in listOf("mTorso", "mChest", "mHead", "mShoulderLeft", "mShoulderRight", "mElbowLeft", "mElbowRight")) {
            val rot = tickedPose.jointRotation(name)
            val sign = if (rot.w < 0f) -1f else 1f
            assertEquals("$name.rot.x after tick", 0f, rot.x * sign, 1e-5f)
            assertEquals("$name.rot.y after tick", 0f, rot.y * sign, 1e-5f)
            assertEquals("$name.rot.z after tick", 0f, rot.z * sign, 1e-5f)
            assertEquals("$name.rot.w after tick", 1f, rot.w * sign, 1e-5f)
        }
    }

    @Test
    fun avatarRendererResolveRiggedPoseReturnsAnimeshBindPoseWhenUncached() {
        val coordinator = SharedAvatarPoseCoordinator()

        val uncachedAnimesh = AvatarRenderer.resolveRiggedPose(
            coordinator = coordinator,
            ownerLocalId = 999L,
            isAnimesh = true,
            fallbackScaleZ = 2.5f,
        )
        assertEquals(1f, uncachedAnimesh.heightScale, 1e-6f)
        assertEquals(0f, uncachedAnimesh.pelvisZ, 1e-6f)
        val shoulder = uncachedAnimesh.jointRotation("mShoulderLeft")
        val sign = if (shoulder.w < 0f) -1f else 1f
        assertEquals(0f, shoulder.x * sign, 1e-5f)
        assertEquals(0f, shoulder.y * sign, 1e-5f)
        assertEquals(0f, shoulder.z * sign, 1e-5f)
        assertEquals(1f, shoulder.w * sign, 1e-5f)

        val uncachedNullOwnerAnimesh = AvatarRenderer.resolveRiggedPose(
            coordinator = coordinator,
            ownerLocalId = null,
            isAnimesh = true,
            fallbackScaleZ = 2.5f,
        )
        assertEquals(1f, uncachedNullOwnerAnimesh.heightScale, 1e-6f)
        assertEquals(0f, uncachedNullOwnerAnimesh.pelvisZ, 1e-6f)

        // Non-Animesh fallback continues to use humanoid AvatarRig.computePose.
        val uncachedAvatar = AvatarRenderer.resolveRiggedPose(
            coordinator = coordinator,
            ownerLocalId = 999L,
            isAnimesh = false,
            fallbackScaleZ = 1.9f,
        )
        assertNotEquals(
            "Humanoid fallback must keep STAND shoulder drop",
            Quat.IDENTITY,
            uncachedAvatar.jointRotation("mShoulderLeft"),
        )
    }

    @Test
    fun uncachedAnimeshPickingFallsBackToAnimeshBindPoseWithoutHumanoidScalingOrStand() {
        val scene = SceneStore()
        val pool = SharedRenderResourcePool()
        val riggedMeshId = UUID.randomUUID()
        val face = sampleRiggedFace()
        val skin = sampleSkin(jointName = "mShoulderLeft")
        val decodedRigged = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(face),
            hasSkin = true,
            skin = skin,
        )

        val avPos = Vec3(100f, 120f, 25f)
        val avRot = Quat.IDENTITY
        val avatar = SimObject(
            localId = 1L,
            pcode = PCode.AVATAR,
            position = avPos,
            rotation = avRot,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val rezzedAnimesh = SimObject(
            localId = 90L,
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(110f, 120f, 25f),
            scale = Vec3(0.5f, 0.5f, 2.5f),
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        val attachedAnimeshRoot = SimObject(
            localId = 91L,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = 4, // Right Shoulder
            isAnimesh = true,
            position = Vec3(0.1f, 0.0f, 0.2f),
            scale = Vec3(0.5f, 0.5f, 2.5f),
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        val attachedAnimeshChild = SimObject(
            localId = 92L,
            parentId = 91L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0.3f, 0.2f, 0.1f),
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        val nonAnimeshBodyAttach = SimObject(
            localId = 93L,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = 1, // Chest
            isAnimesh = false,
            sculpt = SculptInfo(assetId = riggedMeshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(rezzedAnimesh)
        scene.putForTest(attachedAnimeshRoot)
        scene.putForTest(attachedAnimeshChild)
        scene.putForTest(nonAnimeshBodyAttach)

        val queriedAnimeshIds = ArrayList<Long>()
        val support = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = pool,
            lodFactorProvider = { 1.0f },
            peekMesh = { id, _ -> if (id == riggedMeshId) decodedRigged else null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
            animeshPoseProvider = { rootId ->
                queriedAnimeshIds += rootId
                null
            },
            avatarPoseProvider = { null },
        )

        try {
            val expectedAnimeshPose = AvatarRig.computeAnimeshPose()
            val expectedAnimeshFace = MeshSkinner.skinFace(
                face,
                skin,
                expectedAnimeshPose,
                MeshSkinner.palette(skin, expectedAnimeshPose),
            )
            val humanoidAnimeshPose = AvatarRig.computePose(rezzedAnimesh.scale.z.coerceIn(0.5f, 3f))
            val humanoidAnimeshFace = MeshSkinner.skinFace(
                face,
                skin,
                humanoidAnimeshPose,
                MeshSkinner.palette(skin, humanoidAnimeshPose),
            )
            assertFalse(
                "Test fixture must distinguish Animesh bind pose from humanoid computePose",
                expectedAnimeshFace.positions.contentEquals(humanoidAnimeshFace.positions),
            )

            // 1. Rezzed uncached Animesh skins with AvatarRig.computeAnimeshPose().
            val rezzedFaces = support.cpuFacesForPick(rezzedAnimesh, distance = 5f)!!
            assertEquals(1, rezzedFaces.size)
            assertTrue(
                "Rezzed uncached Animesh positions must match computeAnimeshPose()",
                expectedAnimeshFace.positions.contentEquals(rezzedFaces[0].positions),
            )
            assertTrue(
                "Rezzed uncached Animesh normals must match computeAnimeshPose()",
                expectedAnimeshFace.normals.contentEquals(rezzedFaces[0].normals),
            )
            assertFalse(
                "Rezzed uncached Animesh must not use humanoid computePose(scale.z)",
                humanoidAnimeshFace.positions.contentEquals(rezzedFaces[0].positions),
            )

            // 2. Attached uncached Animesh (root & child) still anchors to wearer's attachment bone
            //    while skinning its own mesh with AvatarRig.computeAnimeshPose().
            val (bonePos, boneRot) = AvatarRig.computePose(avatar.scale.z)
                .attachmentTransform(attachedAnimeshRoot.attachmentPoint)
            val expectedAttachPos = avPos + avRot.rotate(bonePos + boneRot.rotate(attachedAnimeshRoot.position))
            val attachPickTr = support.pickTransformForObject(attachedAnimeshRoot)!!
            assertEquals(expectedAttachPos.x, attachPickTr.first.x, 1e-4f)
            assertEquals(expectedAttachPos.y, attachPickTr.first.y, 1e-4f)
            assertEquals(expectedAttachPos.z, attachPickTr.first.z, 1e-4f)

            val attachedRootFaces = support.cpuFacesForPick(attachedAnimeshRoot, distance = 5f)!!
            val attachedChildFaces = support.cpuFacesForPick(attachedAnimeshChild, distance = 5f)!!
            assertTrue(expectedAnimeshFace.positions.contentEquals(attachedRootFaces[0].positions))
            assertTrue(expectedAnimeshFace.normals.contentEquals(attachedRootFaces[0].normals))
            assertTrue(expectedAnimeshFace.positions.contentEquals(attachedChildFaces[0].positions))
            assertTrue(expectedAnimeshFace.normals.contentEquals(attachedChildFaces[0].normals))
            assertEquals(
                listOf(rezzedAnimesh.localId, attachedAnimeshRoot.localId, attachedAnimeshRoot.localId),
                queriedAnimeshIds,
            )

            // 3. Non-Animesh rigged body attachment still falls back to humanoid AvatarRig.computePose(ownerAv.scale.z).
            val expectedAvatarPose = AvatarRig.computePose(avatar.scale.z)
            val expectedAvatarFace = MeshSkinner.skinFace(
                face,
                skin,
                expectedAvatarPose,
                MeshSkinner.palette(skin, expectedAvatarPose),
            )
            val bodyAttachFaces = support.cpuFacesForPick(nonAnimeshBodyAttach, distance = 5f)!!
            assertTrue(expectedAvatarFace.positions.contentEquals(bodyAttachFaces[0].positions))
            assertTrue(expectedAvatarFace.normals.contentEquals(bodyAttachFaces[0].normals))
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun sharedSceneCullerAnchorsOffsetAnimeshChildMeshAtRootInLinearAndIndexedPasses() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val root = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(128f, 145f, 25f),
            scale = Vec3(1f, 1f, 1f),
            sculpt = SculptInfo(meshId, type = 5),
        )
        // Child prim offset sits far behind the camera (-40m Y), well outside the forward frustum,
        // while the Animesh root is directly in front of the camera.
        val riggedChildMesh = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0f, -40f, 0f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            sculpt = SculptInfo(meshId, type = 5),
        )
        // Non-mesh child prim at the same off-frustum offset must still be culled at its own position.
        val rigidChildPrim = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0f, -40f, 0f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        scene.putForTest(root)
        scene.putForTest(riggedChildMesh)
        scene.putForTest(rigidChildPrim)

        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 145f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val culler = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)
        val filter = RenderDebugFilter()

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = filter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val indexedIds = indexed.candidates.map { it.obj.localId }.toSet()
        assertTrue("Indexed pass must keep Animesh root visible", 100L in indexedIds)
        assertTrue("Indexed pass must keep offset Animesh child mesh visible via animeshRoot", 101L in indexedIds)
        assertFalse("Indexed pass must still cull non-mesh child prim behind camera", 102L in indexedIds)

        val linear = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = camPose.eye.x,
            camY = camPose.eye.y,
            camZ = camPose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = filter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val linearIds = linear.candidates.map { it.obj.localId }.toSet()
        assertTrue("Linear pass must keep Animesh root visible", 100L in linearIds)
        assertTrue("Linear pass must keep offset Animesh child mesh visible via animeshRoot", 101L in linearIds)
        assertFalse("Linear pass must still cull non-mesh child prim behind camera", 102L in linearIds)
    }

    @Test
    fun worldPickerHitsLargePosedAnimeshBeyondThreePointSixMetersWithPickingSupportBounds() {
        val scene = SceneStore()
        val pool = SharedRenderResourcePool()
        val meshId = UUID.randomUUID()
        // Wingtip triangle positioned in local space around joint mWing1Left (0, 0, 0) in bind space;
        // posed joint offset shifts mWing1Left to +4.2m along +X (total span > 3.6m).
        val wingFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                -0.4f, 0f, -0.4f,
                0.4f, 0f, -0.4f,
                0f, 0f, 0.5f,
            ),
            normals = floatArrayOf(
                0f, -1f, 0f,
                0f, -1f, 0f,
                0f, -1f, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0.5f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
        )
        val wingSkin = sampleSkin(jointName = "mTail1")
        val decodedWing = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(wingFace),
            hasSkin = true,
            skin = wingSkin,
        )

        val dragonRoot = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(128f, 140f, 25f),
            scale = Vec3(1f, 1f, 1f),
            sculpt = SculptInfo(meshId, type = 5),
        )
        scene.putForTest(dragonRoot)

        val largePose = AvatarRig.computeAnimeshPose(
            jointPosOverrides = mapOf("mTail1" to Vec3(4.2f, 0f, 0f)),
        )
        val tailJointPos = largePose.jointPosition("mTail1")
        assertTrue("Posed tail joint must extend beyond 3.6m", tailJointPos.x > 3.6f)

        val support = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = pool,
            lodFactorProvider = { 1.0f },
            peekMesh = { id, _ -> if (id == meshId) decodedWing else null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
            animeshPoseProvider = { rootId -> if (rootId == 200L) largePose else null },
        )

        try {
            val extents = support.riggedHalfExtentsForObject(dragonRoot)
            assertNotNull(extents)
            assertTrue("Posed half-extents must exceed 3.6m along X (got ${extents!!.x})", extents.x > 3.6f)

            val ray = Ray3(
                origin = Vec3(128f + tailJointPos.x, 132f, 25f + tailJointPos.z),
                dir = Vec3(0f, 1f, 0f),
            )
            val hit = WorldPicker.pick(
                ray = ray,
                scene = scene,
                geometryProvider = support::cpuFacesForPick,
                transformProvider = support::pickTransformForObject,
                isRiggedProvider = support::isRiggedMeshObject,
                riggedHalfExtentsProvider = support::riggedHalfExtentsForObject,
            )
            assertNotNull("WorldPicker.pick must hit posed Animesh limb beyond 3.6m", hit)
            assertEquals(200L, hit!!.obj.localId)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun poseCoordinatorClearRemovesAvatarAndAnimeshPelvisOffsets() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()
        val avatar = SimObject(
            localId = 301L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val animesh = SimObject(
            localId = 302L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(130f, 128f, 25f),
            sculpt = SculptInfo(meshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(animesh)

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)
        val skinWithPelvis = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat4(),
            inverseBind = listOf(identityMat4()),
            altInverseBind = null,
            pelvisOffset = 0.35f,
        )
        coordinator.updateJointOverrides(
            avatarSkins = mapOf(301L to listOf(skinWithPelvis)),
            animeshSkins = mapOf(302L to listOf(skinWithPelvis)),
        )
        assertEquals(0.35f, coordinator.stateFor(301L)!!.pelvisOffsetZ, 1e-5f)
        assertEquals(0.35f, coordinator.animeshStateFor(302L)!!.pelvisOffsetZ, 1e-5f)

        // After clear(), recreating states for the same localIds must start with zero pelvisOffsetZ.
        coordinator.clear()
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 2_000_000_000L)
        assertEquals(0f, coordinator.stateFor(301L)!!.pelvisOffsetZ, 1e-5f)
        assertEquals(0f, coordinator.animeshStateFor(302L)!!.pelvisOffsetZ, 1e-5f)
    }

    @Test
    fun updateGlesObjectTransformUsesInterpolatedRootTransformForMovingWorldAnimeshChild() {
        val t0 = 1_000_000_000L
        val t1 = t0 + 250_000_000L // +0.25s
        val scene = SceneStore(clockNanos = { t0 })
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()

        val root = SimObject(
            localId = 400L,
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(100f, 120f, 25f),
            rotation = Quat.IDENTITY,
            velocity = Vec3(4f, 0f, 0f),
            angularVelocity = Vec3(0f, 0f, (Math.PI / 2.0).toFloat()),
            motionTimestampNanos = t0,
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val child = SimObject(
            localId = 401L,
            parentId = 400L,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0.5f, 0.25f, 0.1f),
            rotation = Quat.IDENTITY,
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        scene.putForTest(root)
        scene.putForTest(child)

        val expectedInterp = scene.interpolatedWorldTransform(root, t1)!!
        val staticRoot = scene.worldTransform(root)!!
        assertNotEquals(
            "Moving Animesh root interpolated position must differ from static position",
            staticRoot.first.x,
            expectedInterp.first.x,
            1e-3f,
        )

        val glesChild = GlesDrawnObject(
            localId = child.localId,
            signature = 1,
            faces = emptyList(),
            apps = emptyList(),
            isRiggedAttachment = false,
            isAnimesh = true,
            animeshRootLocalId = root.localId,
            riggedSkin = sampleSkin(),
        )

        // When nowNanos is provided, the child prim must track the root's interpolated transform.
        updateGlesObjectTransform(
            d = glesChild,
            o = child,
            pos = Vec3(999f, 999f, 999f),
            rot = Quat.IDENTITY,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = coordinator,
            scene = scene,
            nowNanos = t1,
        )
        assertEquals(expectedInterp.first.x, glesChild.worldCenterPos.x, 1e-4f)
        assertEquals(expectedInterp.first.y, glesChild.worldCenterPos.y, 1e-4f)
        assertEquals(expectedInterp.first.z, glesChild.worldCenterPos.z, 1e-4f)
        assertEquals(
            1f,
            kotlin.math.abs(glesChild.worldCenterRot.dot(expectedInterp.second)),
            1e-4f,
        )
        assertEquals(Vec3(1f, 1f, 1f), glesChild.appliedScale)

        // When nowNanos is omitted, static scene.worldTransform(root) fallback is preserved.
        updateGlesObjectTransform(
            d = glesChild,
            o = child,
            pos = Vec3(999f, 999f, 999f),
            rot = Quat.IDENTITY,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = coordinator,
            scene = scene,
        )
        assertEquals(staticRoot.first.x, glesChild.worldCenterPos.x, 1e-4f)
        assertEquals(staticRoot.first.y, glesChild.worldCenterPos.y, 1e-4f)
        assertEquals(staticRoot.first.z, glesChild.worldCenterPos.z, 1e-4f)
        assertEquals(
            1f,
            kotlin.math.abs(glesChild.worldCenterRot.dot(staticRoot.second)),
            1e-4f,
        )
        assertEquals(Vec3(1f, 1f, 1f), glesChild.appliedScale)

        // When the animesh root is missing from scene, fall back to caller-supplied pos/rot.
        val orphanChild = GlesDrawnObject(
            localId = child.localId,
            signature = 1,
            faces = emptyList(),
            apps = emptyList(),
            isRiggedAttachment = false,
            isAnimesh = true,
            animeshRootLocalId = 9999L,
            riggedSkin = sampleSkin(),
        )
        val callerPos = Vec3(50f, 60f, 22f)
        val callerRot = Quat.aroundZ(0.5f)
        updateGlesObjectTransform(
            d = orphanChild,
            o = child,
            pos = callerPos,
            rot = callerRot,
            ownerAv = null,
            attachRoot = null,
            avatarTracker = coordinator,
            scene = scene,
            nowNanos = t1,
        )
        assertEquals(callerPos.x, orphanChild.worldCenterPos.x, 1e-4f)
        assertEquals(callerPos.y, orphanChild.worldCenterPos.y, 1e-4f)
        assertEquals(callerPos.z, orphanChild.worldCenterPos.z, 1e-4f)
        assertEquals(1f, kotlin.math.abs(orphanChild.worldCenterRot.dot(callerRot)), 1e-4f)
        assertEquals(Vec3(1f, 1f, 1f), orphanChild.appliedScale)
    }

    @Test
    fun updateGlesObjectTransformKeepsAttachedAnimeshUnchangedWhenNowNanosProvided() {
        val t0 = 1_000_000_000L
        val t1 = t0 + 250_000_000L
        val scene = SceneStore(clockNanos = { t0 })
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()

        val avPos = Vec3(128f, 128f, 25f)
        val avRot = Quat.IDENTITY
        val avatar = SimObject(
            localId = 500L,
            pcode = PCode.AVATAR,
            position = avPos,
            rotation = avRot,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val attachRoot = SimObject(
            localId = 501L,
            parentId = avatar.localId,
            pcode = PCode.PRIM,
            attachmentPoint = 4, // Right Shoulder
            isAnimesh = true,
            position = Vec3(0.15f, -0.05f, 0.2f),
            velocity = Vec3(10f, 0f, 0f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val attachChild = SimObject(
            localId = 502L,
            parentId = attachRoot.localId,
            pcode = PCode.PRIM,
            isAnimesh = false,
            position = Vec3(0.4f, 0.3f, 0.2f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(attachRoot)
        scene.putForTest(attachChild)

        val expectedAttach = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avPos,
            avatarWorldRot = avRot,
            attachRoot = attachRoot,
            member = attachChild,
            scene = scene,
            isRigged = false,
            isAnimesh = true,
        )!!

        val glesAttached = GlesDrawnObject(
            localId = attachChild.localId,
            signature = 1,
            faces = emptyList(),
            apps = emptyList(),
            isRiggedAttachment = false,
            isAnimesh = true,
            animeshRootLocalId = attachRoot.localId,
            ownerAvatarLocalId = avatar.localId,
            riggedSkin = sampleSkin(),
            isBodyAttachment = true,
        )
        updateGlesObjectTransform(
            d = glesAttached,
            o = attachChild,
            pos = avPos,
            rot = avRot,
            ownerAv = avatar,
            attachRoot = attachRoot,
            avatarTracker = coordinator,
            scene = scene,
            nowNanos = t1,
        )
        assertEquals(expectedAttach.first.x, glesAttached.worldCenterPos.x, 1e-4f)
        assertEquals(expectedAttach.first.y, glesAttached.worldCenterPos.y, 1e-4f)
        assertEquals(expectedAttach.first.z, glesAttached.worldCenterPos.z, 1e-4f)
        assertEquals(Vec3(1f, 1f, 1f), glesAttached.appliedScale)
    }

    @Test
    fun largeAnimeshWithSmallRootPrimAdvancesPoseInsideExpandedFrustumAndCullsOutside() {
        val scene = SceneStore(clockNanos = { 1_000_000_000L })
        val coordinator = SharedAvatarPoseCoordinator()
        val meshId = UUID.randomUUID()
        val rootId = 700L
        val animeshRoot = SimObject(
            localId = rootId,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            isAnimesh = true,
            sculpt = SculptInfo(meshId, type = 5),
            position = Vec3(128f, 125f, 25f), // 3 m behind camera eye at y = 128
            scale = Vec3(0.2f, 0.2f, 0.2f), // small root prim -> 1.5 m fallback floor
        )
        scene.putForTest(animeshRoot)

        val camPose = CameraPose(
            eye = Vec3(128f, 128f, 25f),
            center = Vec3(128f, 148f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val culler = FrustumCuller.fromCamera(camPose, aspect = 16f / 9f, near = 0.1f, far = 128f)

        // Frame 0 initializes AnimeshState without lookup: 1.5 m sphere at y=125 is behind near plane (y=128.1).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
        )
        val st = coordinator.animeshStateFor(rootId)!!
        assertFalse("Small root prim 3 m behind camera should be culled without posed radius", st.wasInFrustum)
        val initialRev = st.poseRevision

        // Without posed radius (or with invalid lookup values), stepping stays frozen after idle cadence elapses.
        for (invalidRadius in listOf(null, 0f, -4f, Float.NaN, Float.POSITIVE_INFINITY)) {
            coordinator.updatePoses(
                scene = scene,
                dt = 0.15f,
                nowNanos = 1_200_000_000L,
                cameraPos = camPose.eye,
                frustumCuller = culler,
                animeshCullRadiusLookup = { invalidRadius },
            )
            assertFalse("Invalid posed radius $invalidRadius must fall back to root-prim culling", st.wasInFrustum)
            assertEquals(initialRev, st.poseRevision)
        }

        // Supplying a 5 m posed rigged radius reaches y = 130 (inside frustum): re-enters and advances poseRevision.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.15f,
            nowNanos = 1_400_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
            animeshCullRadiusLookup = { id -> if (id == rootId) 5f else null },
        )
        assertTrue("Expanded posed sphere must keep large Animesh inside frustum", st.wasInFrustum)
        val revAfterExpand = st.poseRevision
        assertTrue("poseRevision must advance when expanded posed sphere is in frustum", revAfterExpand > initialRev)

        // Subsequent idle step continues advancing poseRevision while inside expanded frustum.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.15f,
            nowNanos = 1_600_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
            animeshCullRadiusLookup = { id -> if (id == rootId) 5f else null },
        )
        assertTrue(st.wasInFrustum)
        val revWhileVisible = st.poseRevision
        assertTrue(revWhileVisible > revAfterExpand)

        // Move the Animesh 8 m behind the camera (y = 120): even the 5 m posed sphere ends at y = 125 < 128.1 -> culls.
        scene.putForTest(animeshRoot.copy(position = Vec3(128f, 120f, 25f)))
        coordinator.updatePoses(
            scene = scene,
            dt = 0.15f,
            nowNanos = 1_800_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
            animeshCullRadiusLookup = { id -> if (id == rootId) 5f else null },
        )
        assertFalse("Animesh must cull once expanded posed sphere leaves frustum", st.wasInFrustum)
        assertEquals(revWhileVisible, st.poseRevision)

        // Verify the flat-list updatePoses overload also respects animeshCullRadiusLookup.
        scene.putForTest(animeshRoot.copy(position = Vec3(128f, 125f, 25f)))
        val flatCoordinator = SharedAvatarPoseCoordinator()
        val snapshot = scene.snapshot()
        flatCoordinator.updatePoses(
            all = snapshot,
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
            animeshCullRadiusLookup = { id -> if (id == rootId) 5f else null },
        )
        val flatState = flatCoordinator.animeshStateFor(rootId)!!
        assertTrue("Flat-list updatePoses must use posed Animesh radius", flatState.wasInFrustum)
        val flatRev0 = flatState.poseRevision
        flatCoordinator.updatePoses(
            all = snapshot,
            scene = scene,
            dt = 0.15f,
            nowNanos = 1_200_000_000L,
            cameraPos = camPose.eye,
            frustumCuller = culler,
            animeshCullRadiusLookup = { id -> if (id == rootId) 5f else null },
        )
        assertTrue("Flat-list updatePoses must advance poseRevision inside expanded frustum", flatState.poseRevision > flatRev0)
    }

    @Test
    fun posedAnimeshCullRadiusMathMultiPrimAggregationAndGlesBoundsPropagation() {
        // Conservative sphere radius around origin: ||c|| + ||h||.
        val expected = kotlin.math.sqrt(3f * 3f + 4f * 4f + 0f) + kotlin.math.sqrt(1f * 1f + 2f * 2f + 2f * 2f)
        assertEquals(
            expected,
            SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(3f, 4f, 0f, 1f, 2f, 2f),
            1e-5f,
        )
        assertEquals(0f, SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(Float.NaN, 0f, 0f, 1f, 1f, 1f), 0f)
        assertEquals(0f, SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(0f, 0f, 0f, Float.POSITIVE_INFINITY, 1f, 1f), 0f)
        assertEquals(0f, SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(0f, 0f, 0f, 0f, 0f, 0f), 0f)

        // Multi-prim Animesh linkset takes max posed radius across active parts and clears stale entries on removal.
        val largeFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(-4f, -3f, 0f, 4f, -3f, 0f, 0f, 5f, 2f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0.5f, 1f),
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            skinWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
        )
        val skin = sampleSkin()
        val jointBounds = MeshSkinner.computeJointBounds(listOf(largeFace), skin.jointNames.size)!!
        val pose = AvatarRig.computeAnimeshPose()
        val coordinator = SharedAvatarPoseCoordinator()

        var initialRadius = 0f
        val _ = computeGlesInitialPosedHalfExtents(
            jointBounds = jointBounds,
            skin = skin,
            pose = pose,
            flattenBonePalette = { sk, p -> coordinator.flattenBonePalette(sk, p) },
            onPosedBoundsEvaluated = { cx, cy, cz, hx, hy, hz ->
                initialRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(cx, cy, cz, hx, hy, hz)
            },
        )
        assertTrue("Initial GLES posed radius for 8 m rigged mesh must exceed 5 m (was $initialRadius)", initialRadius > 5f)

        // Null jointBounds must not invoke callback and keeps radius at 0f.
        var nullBoundsInvoked = false
        val _ = computeGlesInitialPosedHalfExtents(
            jointBounds = null,
            skin = skin,
            pose = pose,
            flattenBonePalette = { sk, p -> coordinator.flattenBonePalette(sk, p) },
            onPosedBoundsEvaluated = { _, _, _, _, _, _ -> nullBoundsInvoked = true },
        )
        assertFalse("Null jointBounds must fall back without setting posed radius", nullBoundsInvoked)

        val rootPart = GlesDrawnObject(
            localId = 800L,
            signature = 1,
            faces = emptyList(),
            apps = emptyList(),
            isAnimesh = true,
            animeshRootLocalId = 800L,
            riggedSkin = skin,
            jointBounds = null,
        ).apply { posedCullRadius = 2.5f }
        val childPart = GlesDrawnObject(
            localId = 801L,
            signature = 2,
            faces = emptyList(),
            apps = emptyList(),
            isAnimesh = true,
            animeshRootLocalId = 800L,
            riggedSkin = skin,
            jointBounds = jointBounds,
        )
        val flatPal = coordinator.flattenBonePalette(skin, pose)
        val _ = updateGlesPosedBoundsFromPalette(
            d = childPart,
            flatPalette = flatPal,
            boundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE),
        )
        assertEquals(initialRadius, childPart.posedCullRadius, 1e-4f)

        val drawnMap = linkedMapOf(800L to rootPart, 801L to childPart)
        val radii = HashMap<Long, Float>()
        SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
            animatedIds = drawnMap.keys,
            outRadii = radii,
            lookupDrawn = { drawnMap[it] },
            isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
            animeshRootIdOf = { d, id -> d.animeshRootLocalId ?: id },
            posedCullRadiusOf = { it.posedCullRadius },
        )
        assertEquals(childPart.posedCullRadius, radii[800L]!!, 1e-4f)

        // Removing the larger child part shrinks the aggregated root radius; removing both clears the entry.
        drawnMap.remove(801L)
        SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
            animatedIds = drawnMap.keys,
            outRadii = radii,
            lookupDrawn = { drawnMap[it] },
            isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
            animeshRootIdOf = { d, id -> d.animeshRootLocalId ?: id },
            posedCullRadiusOf = { it.posedCullRadius },
        )
        assertEquals(2.5f, radii[800L]!!, 1e-4f)

        drawnMap.remove(800L)
        SharedAvatarPoseCoordinator.populateAnimeshCullRadii(
            animatedIds = drawnMap.keys,
            outRadii = radii,
            lookupDrawn = { drawnMap[it] },
            isRiggedAnimesh = { it.isAnimesh && it.riggedSkin != null },
            animeshRootIdOf = { d, id -> d.animeshRootLocalId ?: id },
            posedCullRadiusOf = { it.posedCullRadius },
        )
        assertNull("Removed Animesh linkset must have no stale cull radius entry", radii[800L])
    }

    @Test
    fun animationEpochAdvanceTriggersImmediateRecomputeAndRebasesAvatarAndAnimeshPlayers() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val stubHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(501, ByteArray(0))
            }
            val animFetcher = AnimFetcher(stubHttp, scope, capability = { null })
            val bundledIds = BundledAnims.MANIFEST.keys.take(2)
            assertEquals("Expected at least two bundled animations", 2, bundledIds.size)
            val animA = bundledIds[0]
            val animB = bundledIds[1]

            val coordinator = SharedAvatarPoseCoordinator(animFetcher)
            val scene = SceneStore()
            val avatarId = UUID.randomUUID()
            val animeshId = UUID.randomUUID()
            val avatar = SimObject(
                localId = 1L,
                fullId = avatarId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            )
            val animesh = SimObject(
                localId = 10L,
                fullId = animeshId,
                pcode = PCode.PRIM,
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                position = Vec3(130f, 128f, 25f),
            )
            scene.putForTest(avatar)
            scene.putForTest(animesh)
            scene.applyAvatarAnimation(avatarId, listOf(animA), animationSequences = listOf(animA to 50))
            scene.applyObjectAnimation(animeshId, listOf(animA), listOf(animA to 50))

            coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L)
            val avatarSt = coordinator.stateFor(1L)!!
            val animeshSt = coordinator.animeshStateFor(10L)!!
            assertEquals(0L, avatarSt.cachedAnimationEpoch)
            assertEquals(0L, animeshSt.cachedAnimationEpoch)
            val avatarRevBefore = avatarSt.poseRevision
            val animeshRevBefore = animeshSt.poseRevision

            // Simulate simulator handoff advancing scene.animationEpoch with lower AnimSequenceIDs.
            scene.advanceAnimationEpoch()
            scene.applyAvatarAnimation(
                avatarId,
                listOf(animA, animB),
                animationSequences = listOf(animA to 1, animB to 2),
            )
            scene.applyObjectAnimation(
                animeshId,
                listOf(animA, animB),
                listOf(animA to 1, animB to 2),
            )

            // Step only 5ms later (< active skin cadence) to confirm epoch change forces immediate recompute.
            coordinator.updatePoses(scene = scene, dt = 0.005f, nowNanos = 1_005_000_000L)
            assertEquals(1L, avatarSt.cachedAnimationEpoch)
            assertEquals(1L, animeshSt.cachedAnimationEpoch)
            assertTrue("Avatar must recompute immediately on animation epoch advance", avatarSt.poseRevision > avatarRevBefore)
            assertTrue("Animesh must recompute immediately on animation epoch advance", animeshSt.poseRevision > animeshRevBefore)

            // Verify both retained AnimationPlayers rebased animA from 50 -> 1 so animB (seqId = 2) wins.
            val rotA = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
            val rotB = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())
            val clipA = KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 4,
                duration = 1f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1f,
                loop = true,
                easeInDuration = 0f,
                easeOutDuration = 0f,
                handPose = 0,
                joints = listOf(
                    KeyframeAnim.JointTrack("mHead", 4, listOf(KeyframeAnim.RotKey(0f, rotA)), emptyList()),
                ),
            )
            val clipB = KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 4,
                duration = 1f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1f,
                loop = true,
                easeInDuration = 0f,
                easeOutDuration = 0f,
                handPose = 0,
                joints = listOf(
                    KeyframeAnim.JointTrack("mHead", 4, listOf(KeyframeAnim.RotKey(0f, rotB)), emptyList()),
                ),
            )
            val resolve: (UUID) -> KeyframeAnim? = { id ->
                when (id) {
                    animA -> clipA
                    animB -> clipB
                    else -> null
                }
            }
            val avatarHead = avatarSt.animPlayer.evaluate(avatarSt.phaseSeconds, resolve = resolve).rotations["mHead"]!!
            val animeshHead = animeshSt.animPlayer.evaluate(animeshSt.phaseSeconds, resolve = resolve).rotations["mHead"]!!
            assertEquals("Avatar animPlayer must rebase animA so animB (seq 2) wins", rotB.x, avatarHead.x, 1e-4f)
            assertEquals("Animesh animPlayer must rebase animA so animB (seq 2) wins", rotB.x, animeshHead.x, 1e-4f)
        } finally {
            scope.cancel()
        }
    }
}
