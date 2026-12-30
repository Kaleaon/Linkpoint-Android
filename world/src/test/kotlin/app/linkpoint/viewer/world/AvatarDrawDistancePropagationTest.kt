package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.gles.GlesAvatarSyncCoordinator
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarNameplateRenderConfig
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AvatarDrawDistancePropagationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private val camPos = Vec3(0f, 0f, 2.5f)

    private fun morphedAndPhysicsParams(): ByteArray {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val _ = VisualParams.writeSlider(params, spec, 0.85f).copyInto(params)
        }
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val eyePopSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_EYE_POP }
        return VisualParams.writeSlider(VisualParams.writeSlider(params, chinCleftSpec, 1f), eyePopSpec, 1f)
    }

    private fun makeBuffer(faceIndex: Int = 0, isRigged: Boolean = true): GlesMeshBuffer = GlesMeshBuffer(
        vbo = faceIndex + 1,
        ibo = faceIndex + 101,
        indexCount = 36,
        indexType = 0x1403,
        vertexCount = 24,
        faceIndex = faceIndex,
        isRigged = isRigged,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
    )

    @Test
    fun clampedToMaxDistanceClampsAvatarSkinningWithoutMutatingWorldBudget() {
        val worldDistances = WorldRenderOptimization.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            drawDistanceMeters = 128f,
        )
        assertEquals(48f, worldDistances.cpuDistanceMeters, 1e-4f)
        assertEquals(96f, worldDistances.gpuDistanceMeters, 1e-4f)

        val clamped = worldDistances.clampedToMaxDistance(20f)
        assertEquals(20f, clamped.cpuDistanceMeters, 1e-4f)
        assertEquals(20f, clamped.gpuDistanceMeters, 1e-4f)

        // Null, negative, or NaN limit preserves world distances unchanged.
        assertEquals(worldDistances, worldDistances.clampedToMaxDistance(null))
        assertEquals(worldDistances, worldDistances.clampedToMaxDistance(-5f))
        assertEquals(worldDistances, worldDistances.clampedToMaxDistance(Float.NaN))
    }

    @Test
    fun poseCoordinatorSkipsAnimPhysicsAndMorphsBeyondMaxAvatarDistanceAndResumesCleanlyOnReentry() {
        val scene = SceneStore()
        val selfId = UUID(101L, 1L)
        val remoteId = UUID(101L, 2L)
        val animId = UUID(101L, 99L)

        val selfAv = SimObject(
            localId = 1L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(3f, 0f, 2f),
        )
        val remoteNear = SimObject(
            localId = 2L,
            fullId = remoteId,
            pcode = PCode.AVATAR,
            position = Vec3(10f, 0f, 2f),
            velocity = Vec3(0f, 0f, 2.5f),
            motionTimestampNanos = 1L,
        )
        scene.putForTest(selfAv)
        scene.putForTest(remoteNear)
        val _ = scene.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = morphedAndPhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )
        scene.applyAvatarAnimation(remoteId, listOf(animId), animationSequences = listOf(animId to 1))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f

        var nowNs = 1_000_000_000L
        // Frame 1: remote avatar is at 10m (within 20m avatar draw distance) -> morphed + physics active.
        coordinator.updatePoses(
            scene = scene,
            dt = 1f / 60f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        val stateInRange = coordinator.stateFor(2L)!!
        assertTrue("Remote avatar within maxAvatarDistanceMeters should have active physics", stateInRange.wasPhysicsActive)
        assertTrue("Remote avatar within maxAvatarDistanceMeters should be morph-eligible", stateInRange.vertexMorphEligible)
        assertFalse("Remote avatar within maxAvatarDistanceMeters should have non-neutral morphs", stateInRange.cachedBodyMorphWeights.isNeutral)
        val revInRange = stateInRange.poseRevision
        val rebuildsInRange = coordinator.bodyMorphRebuildCount

        // Move remote avatar to 35m (beyond 20m avatar draw distance, still within 96m world skinning).
        val remoteFar = remoteNear.copy(position = Vec3(35f, 0f, 2f))
        scene.putForTest(remoteFar)
        for (frame in 1..4) {
            nowNs += 200_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.2f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = camPos,
                maxSkinDistanceMeters = 96f,
                maxAvatarDistanceMeters = 20f,
            )
        }
        val stateBeyond = coordinator.stateFor(2L)!!
        assertEquals("Remote avatar beyond maxAvatarDistanceMeters must skip pose recomputation", revInRange, stateBeyond.poseRevision)
        assertEquals("Remote avatar beyond maxAvatarDistanceMeters must skip morph rebuilds", rebuildsInRange, coordinator.bodyMorphRebuildCount)
        assertFalse("Active physics must reset when remote avatar exits maxAvatarDistanceMeters", stateBeyond.wasPhysicsActive)
        assertFalse("vertexMorphEligible must clear when remote avatar exits maxAvatarDistanceMeters", stateBeyond.vertexMorphEligible)
        assertTrue("wasBeyondSkinDistance must be set for clean re-entry", stateBeyond.wasBeyondSkinDistance)

        // Move remote avatar back inside 20m -> must immediately recompute pose and resume physics & morphs.
        nowNs += 20_000_000L
        val remoteReturned = remoteNear.copy(position = Vec3(8f, 0f, 2.2f), velocity = Vec3(0f, 0f, 2.5f))
        scene.putForTest(remoteReturned)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.02f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        val stateReentered = coordinator.stateFor(2L)!!
        assertTrue("Re-entering maxAvatarDistanceMeters must immediately recompute pose", stateReentered.poseRevision > revInRange)
        assertFalse("wasBeyondSkinDistance must clear on re-entry", stateReentered.wasBeyondSkinDistance)
        assertTrue("Physics must resume cleanly on re-entry", stateReentered.wasPhysicsActive)
        assertTrue("Morph eligibility must resume on re-entry", stateReentered.vertexMorphEligible)

        // Fresh avatar first encountered beyond maxAvatarDistanceMeters must skip initial morph rebuild & physics.
        val freshFarId = UUID(101L, 3L)
        val freshFar = SimObject(localId = 3L, fullId = freshFarId, pcode = PCode.AVATAR, position = Vec3(40f, 0f, 2f))
        scene.putForTest(freshFar)
        val _ = scene.applyAvatarAppearance(
            avatarId = freshFarId,
            textureEntryBytes = ByteArray(0),
            visualParams = morphedAndPhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )
        val rebuildsBeforeFreshFar = coordinator.bodyMorphRebuildCount
        nowNs += 20_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.02f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        val freshState = coordinator.stateFor(3L)!!
        assertEquals("Initial encounter beyond maxAvatarDistanceMeters must not rebuild body morph mesh", rebuildsBeforeFreshFar, coordinator.bodyMorphRebuildCount)
        assertEquals(ClassicVertexMorphWeights.NEUTRAL, freshState.cachedBodyMorphWeights)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, freshState.cachedBodyCompactedMesh)
        assertFalse("Initial encounter beyond maxAvatarDistanceMeters must not step physics", freshState.wasPhysicsActive)
        assertTrue("Initial encounter beyond maxAvatarDistanceMeters must mark wasBeyondSkinDistance", freshState.wasBeyondSkinDistance)
    }

    @Test
    fun poseCoordinatorExemptsSelfAndIsolatedRemoteAvatarFromMaxAvatarDistance() {
        val scene = SceneStore()
        val selfId = UUID(102L, 1L)
        val isolatedId = UUID(102L, 2L)
        val culledId = UUID(102L, 3L)

        // Place all three avatars at 40m while avatar draw distance is 12m.
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(40f, 0f, 2f)))
        scene.putForTest(SimObject(localId = 2L, fullId = isolatedId, pcode = PCode.AVATAR, position = Vec3(40f, 2f, 2f)))
        scene.putForTest(SimObject(localId = 3L, fullId = culledId, pcode = PCode.AVATAR, position = Vec3(40f, -2f, 2f)))

        val coordinator = SharedAvatarPoseCoordinator()
        var nowNs = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 12f,
            isolatedLocalId = 2L,
        )
        val selfRev1 = coordinator.stateFor(1L)!!.poseRevision
        val isoRev1 = coordinator.stateFor(2L)!!.poseRevision
        val culledRev1 = coordinator.stateFor(3L)!!.poseRevision

        // Advance well past idle cadence.
        nowNs += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 1.0f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 12f,
            isolatedLocalId = 2L,
        )
        assertTrue("Self avatar must remain exempt from maxAvatarDistanceMeters", coordinator.stateFor(1L)!!.poseRevision > selfRev1)
        assertTrue("Isolated remote avatar must remain exempt from maxAvatarDistanceMeters", coordinator.stateFor(2L)!!.poseRevision > isoRev1)
        assertEquals("Non-isolated remote avatar beyond maxAvatarDistanceMeters must skip pose updates", culledRev1, coordinator.stateFor(3L)!!.poseRevision)
    }

    @Test
    fun crowdPolicyExcludesCulledRemoteAvatarsFromNonImpostorAndMorphSlots() {
        val scene = SceneStore()
        val selfId = UUID(103L, 1L)
        val farFriendId = UUID(103L, 2L)
        val nearAId = UUID(103L, 3L)
        val nearBId = UUID(103L, 4L)

        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f)))
        // Far ALWAYS_RENDER friend at 40m (beyond 20m avatar draw distance).
        scene.putForTest(SimObject(localId = 2L, fullId = farFriendId, pcode = PCode.AVATAR, position = Vec3(40f, 0f, 2f)))
        // Two visible remote avatars within 20m.
        scene.putForTest(SimObject(localId = 3L, fullId = nearAId, pcode = PCode.AVATAR, position = Vec3(10f, 0f, 2f)))
        scene.putForTest(SimObject(localId = 4L, fullId = nearBId, pcode = PCode.AVATAR, position = Vec3(15f, 0f, 2f)))

        val vp = morphedAndPhysicsParams()
        for (id in listOf(farFriendId, nearAId, nearBId)) {
            val _ = scene.applyAvatarAppearance(
                avatarId = id,
                textureEntryBytes = ByteArray(0),
                visualParams = vp,
                appearanceVersion = 1,
                cofVersion = 1,
            )
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarOverrides = mapOf(farFriendId to AvatarRenderOverride.ALWAYS_RENDER)

        // Cap non-impostor avatars to 2 and morphed remote avatars to 2.
        // Because farFriendId is beyond maxAvatarDistanceMeters=20m, it must NOT consume a slot from nearAId or nearBId.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxNonImpostorAvatars = 2,
            maxMorphedRemoteAvatars = 2,
            avatarMorphMaxDistanceMeters = 64f,
            maxAvatarDistanceMeters = 20f,
        )

        assertFalse("Visible nearA must keep non-impostor slot", coordinator.isJellyDolled(3L))
        assertFalse("Visible nearB must keep non-impostor slot (culled farFriend must not take it)", coordinator.isJellyDolled(4L))
        assertTrue("Visible nearA must keep morph slot", coordinator.stateFor(3L)!!.vertexMorphEligible)
        assertTrue("Visible nearB must keep morph slot (culled farFriend must not take it)", coordinator.stateFor(4L)!!.vertexMorphEligible)
        assertFalse("Culled farFriend must not hold active morph eligibility", coordinator.stateFor(2L)!!.vertexMorphEligible)
    }

    @Test
    fun worldAnimeshUpdatesPosesAndGlesSkinningBeyondAvatarDrawDistanceWhileRemoteAvatarsAndWornAnimeshStop() {
        val scene = SceneStore()
        val selfId = UUID(104L, 1L)
        val remoteId = UUID(104L, 2L)
        val worldAnimeshId = UUID(104L, 10L)
        val wornAnimeshId = UUID(104L, 11L)
        val remoteRiggedAttId = UUID(104L, 12L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f))
        val remoteAv = SimObject(localId = 2L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(35f, 0f, 2f))
        val worldAnimesh = SimObject(
            localId = 10L,
            fullId = worldAnimeshId,
            pcode = PCode.PRIM,
            position = Vec3(35f, 2f, 2f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID(104L, 100L), type = 5),
        )
        val wornAnimesh = SimObject(
            localId = 11L,
            fullId = wornAnimeshId,
            parentId = remoteAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID(104L, 101L), type = 5),
        )
        val remoteRiggedAtt = SimObject(
            localId = 12L,
            fullId = remoteRiggedAttId,
            parentId = remoteAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
        )
        scene.putForTest(selfAv)
        scene.putForTest(remoteAv)
        scene.putForTest(worldAnimesh)
        scene.putForTest(wornAnimesh)
        scene.putForTest(remoteRiggedAtt)

        val coordinator = SharedAvatarPoseCoordinator()
        var nowNs = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        val worldAnimeshRev1 = coordinator.animeshStateFor(10L)!!.poseRevision
        val wornAnimeshRev1 = coordinator.animeshStateFor(11L)!!.poseRevision
        val remoteAvRev1 = coordinator.stateFor(2L)!!.poseRevision

        // Advance time well beyond idle cadence: world Animesh at 35m (<= 96m world) MUST update,
        // while remote avatar and its worn Animesh at 35m (> 20m avatar draw distance) MUST skip.
        nowNs += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 1.0f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        assertTrue(
            "World Animesh beyond avatar draw distance but within world skinning distance must still update poses",
            coordinator.animeshStateFor(10L)!!.poseRevision > worldAnimeshRev1,
        )
        assertEquals(
            "Worn Animesh on remote avatar beyond maxAvatarDistanceMeters must skip pose updates",
            wornAnimeshRev1,
            coordinator.animeshStateFor(11L)!!.poseRevision,
        )
        assertEquals(
            "Remote avatar beyond maxAvatarDistanceMeters must skip pose updates",
            remoteAvRev1,
            coordinator.stateFor(2L)!!.poseRevision,
        )

        // Verify GLES skinning dispatch: world Animesh reskins at 35m, remote rigged attachment does not.
        val skin = AvatarBodyMesh.SKIN
        val worldAnimeshDrawn = GlesDrawnObject(
            localId = 10L,
            signature = 1,
            faces = listOf(makeBuffer()),
            apps = listOf(null),
            isAnimesh = true,
            animeshRootLocalId = 10L,
            riggedSkin = skin,
            isGpuSkinned = true,
        )
        val remoteRiggedDrawn = GlesDrawnObject(
            localId = 12L,
            signature = 1,
            faces = listOf(makeBuffer()),
            apps = listOf(null),
            isBodyAttachment = true,
            ownerAvatarLocalId = 2L,
            isRiggedAttachment = true,
            riggedSkin = skin,
            isGpuSkinned = true,
        )
        val skinnedIds = mutableListOf<Long>()
        val _ = GlesAvatarSyncCoordinator.stepDynamicGeometry(
            drawn = mapOf(10L to worldAnimeshDrawn, 12L to remoteRiggedDrawn),
            animatedDrawnIds = setOf(10L, 12L),
            flexDrawnIds = emptySet(),
            scene = scene,
            avatarTracker = coordinator,
            dt = 0.016f,
            nowNanos = nowNs,
            elapsedSeconds = 1.0f,
            updateObjectTransform = { _, _, _, _, _, _ -> },
            updateRiggedPose = { d, _, _, _ ->
                skinnedIds += d.localId
                false
            },
            updateStaticVertices = { _, _ -> },
            camPos = floatArrayOf(camPos.x, camPos.y, camPos.z),
            maxSkinDistance = 48f,
            maxGpuSkinDistance = 96f,
            maxAvatarDistanceMeters = 20f,
        )
        assertTrue("World Animesh at 35m must still skin when avatar draw distance is 20m", 10L in skinnedIds)
        assertFalse("Remote avatar rigged attachment at 35m must not skin when avatar draw distance is 20m", 12L in skinnedIds)
    }

    @Test
    fun projectedWorldLabelsRespectEffectiveAvatarDrawDistanceAndExemptSelfAndIsolatedAvatar() {
        val scene = SceneStore()
        val selfId = UUID(105L, 1L)
        val nearId = UUID(105L, 2L)
        val farId = UUID(105L, 3L)
        val isolatedId = UUID(105L, 4L)
        val farAttId = UUID(105L, 13L)
        val isoAttId = UUID(105L, 14L)

        // Resolve effectiveAvatarDrawDistanceMeters through SharedAvatarQualityPolicy (user lowers avatar draw distance to 16m).
        val quality = SharedAvatarQualityPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = 128f,
            userAvatarDrawDistanceMeters = 16f,
            rlvaMaxAvatarDistanceMeters = null,
        )
        assertEquals(16f, quality.effectiveAvatarDrawDistanceMeters!!, 1e-4f)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(18f, -1f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val nearAv = SimObject(localId = 2L, fullId = nearId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val farAv = SimObject(localId = 3L, fullId = farId, pcode = PCode.AVATAR, position = Vec3(18f, 1f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val isoAv = SimObject(localId = 4L, fullId = isolatedId, pcode = PCode.AVATAR, position = Vec3(18f, -1f, 2f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val farAtt = SimObject(
            localId = 13L,
            fullId = farAttId,
            parentId = farAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Far Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        val isoAtt = SimObject(
            localId = 14L,
            fullId = isoAttId,
            parentId = isoAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            text = "Isolated Titler",
            textColor = SimObject.DEFAULT_TEXT_COLOR,
        )
        for (obj in listOf(selfAv, nearAv, farAv, isoAv, farAtt, isoAtt)) {
            scene.putForTest(obj)
        }

        val nowMs = 1_700_000_050_000L
        val utterances = mapOf(
            nearId to listOf(OverheadChatUtterance(1L, nearId, "Near", null, false, "Hello", ChatType.NORMAL, nowMs - 200L)),
            farId to listOf(OverheadChatUtterance(2L, farId, "Far", null, false, "Hidden", ChatType.NORMAL, nowMs - 200L)),
            isolatedId to listOf(OverheadChatUtterance(3L, isolatedId, "Isolated", null, false, "Visible", ChatType.NORMAL, nowMs - 200L)),
        )
        val voiceInputs = mapOf(
            nearId to ProjectedVoiceCaptionInput(nearId, "Near voice", nowMs - 100L, isFinal = false, intensity = 0.8f),
            farId to ProjectedVoiceCaptionInput(farId, "Far voice", nowMs - 100L, isFinal = false, intensity = 0.8f),
            isolatedId to ProjectedVoiceCaptionInput(isolatedId, "Isolated voice", nowMs - 100L, isFinal = false, intensity = 0.8f),
        )
        fun errorGroup(id: UUID, name: String) = ScriptDebugObjectGroup(
            objectId = id,
            objectName = name,
            ownerId = selfId,
            position = Vec3(16f, 0f, 2f),
            entries = listOf(ScriptDebugEntry(1L, id, name, selfId, Vec3(16f, 0f, 2f), "Err", nowMs)),
            unreadCount = 1,
            lastTimestampMs = nowMs,
        )

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            avatarNameplateConfig = AvatarNameplateRenderConfig(showOwnNameplate = true)
            showChatBubbleLabels = true
            allowChatBubbleLabels = true
            showVoiceCaptionBubbles = true
            allowVoiceCaptionBubbles = true
            voiceCaptionInputs = voiceInputs
        }
        val pose = CameraPose(eye = camPos, center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        coordinator.update(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { id ->
                when (id) {
                    selfId -> "Self"
                    nearId -> "Near"
                    farId -> "Far"
                    isolatedId -> "Isolated"
                    else -> null
                }
            },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = selfAv.localId,
            viewportWidth = 1080,
            viewportHeight = 2400,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
            scriptDebugGroups = listOf(errorGroup(farAttId, "Far Att"), errorGroup(isoAttId, "Iso Att")),
            maxDistanceMeters = 40f,
            overheadChatUtterances = utterances,
            nowMs = nowMs,
            maxAvatarDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
            isolatedLocalId = isoAv.localId,
        )

        val labels = coordinator.projectedWorldLabels.value
        val nameplates = labels.filter { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE }.map { it.localId }.toSet()
        val bubbles = labels.filter { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }.map { it.localId }.toSet()
        val voices = labels.filter { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE }.map { it.localId }.toSet()
        val hovers = labels.filter { it.kind == ProjectedWorldLabelKind.HOVER_TEXT }.map { it.localId }.toSet()
        val badges = coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet()

        assertEquals(setOf(selfAv.localId, nearAv.localId, isoAv.localId), nameplates)
        assertEquals(setOf(nearAv.localId, isoAv.localId), bubbles)
        assertEquals(setOf(nearAv.localId, isoAv.localId), voices)
        assertEquals(setOf(isoAtt.localId), hovers)
        assertEquals(setOf(isoAttId), badges)
        assertNotEquals(
            "Verify farAv was actually beyond the policy limit",
            true,
            farAv.localId in nameplates,
        )
        assertTrue(
            "Direct WorldLabelProjector call with null cap restores farAv",
            WorldLabelProjector.projectLabels(
                scene = scene,
                selfAvatarId = selfId,
                knownNameProvider = { "Resident" },
                pose = pose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                width = 1080,
                height = 2400,
                showHoverText = false,
                showAvatarNameplates = true,
                allowAvatarNames = true,
                nowNanos = 1_000_000_000L,
                maxAvatarDistanceMeters = null,
            ).any { it.localId == farAv.localId },
        )
    }

    @Test
    fun `PROTECT_AVATARS expands frustum far plane, avatar skinning distances, and projected labels beyond shrunk world draw distance`() {
        val tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val userWorldDraw = 128f
        val budget = AdaptiveFrameGovernor.previewBudgetSnapshot(
            tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.STANDARD,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val effectiveWorldDraw = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
            userDrawDistanceMeters = userWorldDraw,
            drawDistanceScale = budget.drawDistanceScale,
        )
        val quality = SharedAvatarQualityPolicy.resolve(
            tierPolicy = tierPolicy,
            budget = budget,
            worldLodFactor = 1.5f,
            worldDrawDistanceMeters = userWorldDraw,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        )
        assertEquals(83.2f, effectiveWorldDraw, 1e-4f)
        assertEquals(128.0f, quality.effectiveAvatarDrawDistanceMeters!!, 1e-4f)

        // 1. Frustum far plane expansion (GLES: 0m margin; Filament: +32m margin) keeps a 92m avatar inside the frustum.
        val pose = CameraPose(
            eye = Vec3(0f, 0f, 2.5f),
            center = Vec3(10f, 0f, 2.5f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val shrunkFrustum = FrustumCuller.fromCamera(pose = pose, aspect = 16f / 9f, near = 0.1f, far = effectiveWorldDraw)
        val glesExpandedFar = SharedAvatarQualityPolicy.resolveCullFarPlaneMeters(
            worldDrawDistanceMeters = effectiveWorldDraw,
            effectiveAvatarDrawDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
        )
        val filamentExpandedFar = SharedAvatarQualityPolicy.resolveCullFarPlaneMeters(
            worldDrawDistanceMeters = effectiveWorldDraw,
            effectiveAvatarDrawDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
            marginMeters = 32f,
        )
        assertEquals(128.0f, glesExpandedFar, 1e-4f)
        assertEquals(160.0f, filamentExpandedFar, 1e-4f)

        val glesExpandedFrustum = FrustumCuller.fromCamera(pose = pose, aspect = 16f / 9f, near = 0.1f, far = glesExpandedFar)
        val filamentExpandedFrustum = FrustumCuller.fromCamera(pose = pose, aspect = 16f / 9f, near = 0.1f, far = filamentExpandedFar)
        assertFalse("Shrunk world frustum clips 92m avatar", shrunkFrustum.intersectsSphere(92f, 0f, 2.5f, 2.2f))
        assertTrue("GLES expanded frustum keeps 92m avatar", glesExpandedFrustum.intersectsSphere(92f, 0f, 2.5f, 2.2f))
        assertTrue("Filament expanded frustum keeps 92m avatar", filamentExpandedFrustum.intersectsSphere(92f, 0f, 2.5f, 2.2f))

        // 2. Avatar skinning distances resolved against avatar draw ceiling keep full 96m GPU skinning instead of clamping to 83.2m.
        val filamentAvatarSkin = WorldRenderOptimization.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = budget.tier,
            batterySaverEnabled = false,
            drawDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
        )
        val glesAvatarSkin = GlesWorldRenderer.GlesDynamicGeometryStepper.resolveAvatarSkinDistances(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = budget.tier,
            batterySaverEnabled = false,
            drawDistanceMeters = glesExpandedFar,
        )
        assertEquals(96f, filamentAvatarSkin.gpuDistanceMeters, 1e-4f)
        assertEquals(96f, glesAvatarSkin.gpuDistanceMeters, 1e-4f)

        // 3. ProjectedWorldLabels displays nameplate for a 92m remote avatar when farPlane is expanded to 128m.
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(0f, 0f, 2.5f), scale = Vec3(0.5f, 0.5f, 1.8f))
        val remoteAv = SimObject(localId = 2L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(92f, 0f, 2.5f), scale = Vec3(0.5f, 0.5f, 1.8f))
        scene.putForTest(selfAv)
        scene.putForTest(remoteAv)

        val labelsWithShrunkFar = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Protected Resident" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = effectiveWorldDraw,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowNanos = 1_000_000_000L,
            maxDistanceMeters = 128f,
            maxAvatarDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
        )
        val labelsWithExpandedFar = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Protected Resident" },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = glesExpandedFar,
            selfLocalId = selfAv.localId,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            nowNanos = 1_000_000_000L,
            maxDistanceMeters = 128f,
            maxAvatarDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
        )
        assertFalse(
            "Shrunk world farPlane clips 92m remote avatar nameplate",
            labelsWithShrunkFar.any { it.localId == remoteAv.localId && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE },
        )
        assertTrue(
            "Expanded farPlane keeps 92m remote avatar nameplate visible",
            labelsWithExpandedFar.any { it.localId == remoteAv.localId && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE },
        )
    }
}
