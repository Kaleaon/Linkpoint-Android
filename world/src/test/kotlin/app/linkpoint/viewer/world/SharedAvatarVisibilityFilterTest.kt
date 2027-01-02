package app.linkpoint.viewer.world

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.shared.AvatarVisibilityFilter
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SharedAvatarVisibilityFilterTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val camPos = Vec3(0f, 0f, 2.5f)
    private val camPose = CameraPose(
        eye = Vec3(0f, 0f, 2.0f),
        center = Vec3(20f, 0f, 2.0f),
        up = Vec3(0f, 0f, 1f),
    )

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

    @Test
    fun filterEnforcesStrictPrecedenceAcrossAvatarsAttachmentsAndOverlays() {
        val selfId = UUID(200L, 1L)
        val friendId = UUID(200L, 2L)
        val strangerId = UUID(200L, 3L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(50f, 0f, 2f))
        val friendAv = SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(10f, 0f, 2f))
        val strangerAv = SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(10f, 0f, 2f))

        val filter = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendId),
            maxAvatarDistanceMeters = 20f,
            isolatedLocalId = null,
            selfLocalId = selfAv.localId,
            ownAvatarId = selfId,
        )

        // Self is always exempt from both renderFriendsOnly and maxAvatarDistanceMeters.
        assertTrue(filter.isAvatarVisible(selfAv, distanceSq = 50f * 50f))
        assertFalse(filter.isHiddenByFriendsOnly(selfAv))

        // Friend is exempt from renderFriendsOnly, but still obeys maxAvatarDistanceMeters.
        assertTrue(filter.isAvatarVisible(friendAv, distanceSq = 10f * 10f))
        assertFalse(filter.isAvatarVisible(friendAv, distanceSq = 25f * 25f))
        assertFalse(filter.isHiddenByFriendsOnly(friendAv))

        // Non-friend is hidden by renderFriendsOnly even when close.
        assertFalse(filter.isAvatarVisible(strangerAv, distanceSq = 5f * 5f))
        assertTrue(filter.isHiddenByFriendsOnly(strangerAv))

        // HUD attachments and world-rezzed objects are never hidden.
        assertTrue(filter.isWornAttachmentVisible(10L, 10L, attachmentPoint = 31, ownerAvatar = strangerAv, ownerDistanceSq = 100f * 100f))
        assertTrue(filter.isWornAttachmentVisible(11L, null, attachmentPoint = 0, ownerAvatar = null, ownerDistanceSq = 100f * 100f))
        // Body attachment on stranger is hidden.
        assertFalse(filter.isWornAttachmentVisible(12L, 12L, attachmentPoint = 2, ownerAvatar = strangerAv, ownerDistanceSq = 5f * 5f))

        // Isolation overrides both renderFriendsOnly and maxAvatarDistanceMeters.
        val isolatedFilter = filter.copy(isolatedLocalId = strangerAv.localId)
        assertTrue(isolatedFilter.isAvatarVisible(strangerAv, distanceSq = 100f * 100f))
        assertFalse(isolatedFilter.isHiddenByFriendsOnly(strangerAv))
        assertTrue(isolatedFilter.isWornAttachmentVisible(12L, 12L, attachmentPoint = 2, ownerAvatar = strangerAv, ownerDistanceSq = 100f * 100f))
    }

    @Test
    fun crowdAndMorphPoliciesExcludeHiddenNonFriendsSoVisibleFriendsKeepSlots() {
        val scene = SceneStore()
        val selfId = UUID(201L, 1L)
        val strangerNearAId = UUID(201L, 2L)
        val strangerNearBId = UUID(201L, 3L)
        val friendFartherId = UUID(201L, 4L)

        // Strangers are much closer (4m, 5m) than the visible friend (15m).
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f)))
        scene.putForTest(SimObject(localId = 2L, fullId = strangerNearAId, pcode = PCode.AVATAR, position = Vec3(4f, 0f, 2f)))
        scene.putForTest(SimObject(localId = 3L, fullId = strangerNearBId, pcode = PCode.AVATAR, position = Vec3(5f, 0f, 2f)))
        scene.putForTest(SimObject(localId = 4L, fullId = friendFartherId, pcode = PCode.AVATAR, position = Vec3(15f, 0f, 2f)))

        val vp = morphedAndPhysicsParams()
        for (id in listOf(strangerNearAId, strangerNearBId, friendFartherId)) {
            val _ = scene.applyAvatarAppearance(
                avatarId = id,
                textureEntryBytes = ByteArray(0),
                visualParams = vp,
                appearanceVersion = 1,
                cofVersion = 1,
            )
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.friendAvatarIds = setOf(friendFartherId)
        val friendsOnlyFilter = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendFartherId),
            selfLocalId = 1L,
            ownAvatarId = selfId,
        )

        // Cap non-impostor avatars to 1 and morphed remote avatars to 1.
        // Without filtering, the two closer strangers would steal the 1 slot and demote the friend.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxNonImpostorAvatars = 1,
            maxMorphedRemoteAvatars = 1,
            avatarMorphMaxDistanceMeters = 64f,
            avatarVisibilityFilter = friendsOnlyFilter,
        )

        assertFalse("Visible friend must NOT be crowd-demoted by hidden closer strangers", coordinator.isJellyDolled(4L))
        assertTrue("Visible friend must keep the dedicated morph slot", coordinator.stateFor(4L)!!.vertexMorphEligible)
        assertNull("Hidden stranger A must not even allocate AvatarState when first seen hidden", coordinator.stateFor(2L))
        assertNull("Hidden stranger B must not even allocate AvatarState when first seen hidden", coordinator.stateFor(3L))
    }

    @Test
    fun poseStepProcessorSkipsArcMorphPhysicsAndSkinningForHiddenNonFriendsAndResumesImmediately() {
        val scene = SceneStore()
        val selfId = UUID(202L, 1L)
        val friendId = UUID(202L, 2L)
        val strangerId = UUID(202L, 3L)
        val wornAnimeshId = UUID(202L, 10L)
        val worldAnimeshId = UUID(202L, 11L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f))
        val friendAv = SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(6f, 0f, 2f))
        val strangerAv = SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f))
        val strangerWornAnimesh = SimObject(
            localId = 10L,
            fullId = wornAnimeshId,
            parentId = strangerAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            isAnimesh = true,
            sculpt = SculptInfo(UUID(202L, 100L), type = 5),
        )
        val worldAnimesh = SimObject(
            localId = 11L,
            fullId = worldAnimeshId,
            pcode = PCode.PRIM,
            position = Vec3(10f, 0f, 2f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID(202L, 101L), type = 5),
        )

        scene.putForTest(selfAv)
        scene.putForTest(friendAv)
        scene.putForTest(strangerAv)
        scene.putForTest(strangerWornAnimesh)
        scene.putForTest(worldAnimesh)
        val _ = scene.applyAvatarAppearance(
            avatarId = strangerId,
            textureEntryBytes = ByteArray(0),
            visualParams = morphedAndPhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        coordinator.friendAvatarIds = setOf(friendId)

        var arcLookupCallsForStranger = 0
        val triangleLookup: (SimObject) -> Int = { obj ->
            if (obj.parentId == strangerAv.localId) {
                arcLookupCallsForStranger++
            }
            500
        }

        val unfiltered = AvatarVisibilityFilter(
            renderFriendsOnly = false,
            friendAvatarIds = setOf(friendId),
            selfLocalId = selfAv.localId,
            ownAvatarId = selfId,
        )
        val friendsOnly = unfiltered.copy(renderFriendsOnly = true)

        // Frame 1: unfiltered -> stranger and its worn animesh initialize normally.
        var nowNs = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = triangleLookup,
            avatarVisibilityFilter = unfiltered,
        )
        val strangerStateBefore = coordinator.stateFor(strangerAv.localId)!!
        val strangerRevBefore = strangerStateBefore.poseRevision
        val wornAnimeshRevBefore = coordinator.animeshStateFor(strangerWornAnimesh.localId)!!.poseRevision
        val worldAnimeshRevBefore = coordinator.animeshStateFor(worldAnimesh.localId)!!.poseRevision
        assertTrue(strangerStateBefore.wasPhysicsActive)
        assertTrue(strangerStateBefore.vertexMorphEligible)
        val arcCallsBeforeHide = arcLookupCallsForStranger

        // Frame 2: enable renderFriendsOnly, mutate structural version (add attachment) and advance well past cadence.
        val strangerAtt = SimObject(
            localId = 12L,
            fullId = UUID(202L, 12L),
            parentId = strangerAv.localId,
            attachmentPoint = 4,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
        )
        scene.putForTest(strangerAtt)
        nowNs += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 1.0f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = triangleLookup,
            avatarVisibilityFilter = friendsOnly,
        )

        val strangerStateHidden = coordinator.stateFor(strangerAv.localId)!!
        assertEquals("Hidden stranger must skip ARC evaluation", arcCallsBeforeHide, arcLookupCallsForStranger)
        assertEquals("Hidden stranger must skip skinning/pose updates", strangerRevBefore, strangerStateHidden.poseRevision)
        assertFalse("Hidden stranger must reset physics", strangerStateHidden.wasPhysicsActive)
        assertFalse("Hidden stranger must clear morph eligibility", strangerStateHidden.vertexMorphEligible)
        assertTrue("Hidden stranger must record wasHiddenByVisibilityFilter", strangerStateHidden.wasHiddenByVisibilityFilter)
        assertEquals(
            "Worn animesh on hidden stranger must skip pose updates",
            wornAnimeshRevBefore,
            coordinator.animeshStateFor(strangerWornAnimesh.localId)!!.poseRevision,
        )
        assertTrue(
            "World-rezzed animesh must continue updating while renderFriendsOnly is active",
            coordinator.animeshStateFor(worldAnimesh.localId)!!.poseRevision > worldAnimeshRevBefore,
        )

        // Frame 3: toggle renderFriendsOnly OFF just 1ms later (well below idle cadence) -> must immediately recompute.
        nowNs += 1_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.001f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = triangleLookup,
            avatarVisibilityFilter = unfiltered,
        )
        val strangerStateRevealed = coordinator.stateFor(strangerAv.localId)!!
        assertFalse("wasHiddenByVisibilityFilter must clear on reveal", strangerStateRevealed.wasHiddenByVisibilityFilter)
        assertTrue("Toggling renderFriendsOnly off must immediately trigger a fresh pose update", strangerStateRevealed.poseRevision > strangerRevBefore)
        assertTrue("Toggling renderFriendsOnly off must resume physics", strangerStateRevealed.wasPhysicsActive)
        assertTrue("Toggling renderFriendsOnly off must resume morph eligibility", strangerStateRevealed.vertexMorphEligible)
        assertTrue("Toggling renderFriendsOnly off must re-evaluate ARC", arcLookupCallsForStranger > arcCallsBeforeHide)
        assertTrue(
            "Worn animesh must immediately resume pose updates when renderFriendsOnly turns off",
            coordinator.animeshStateFor(strangerWornAnimesh.localId)!!.poseRevision > wornAnimeshRevBefore,
        )
    }

    @Test
    fun projectedLabelsBadgesLookAtAndPointAtRespectFriendsOnlyDrawDistanceAndIsolation() {
        val scene = SceneStore()
        val selfId = UUID(203L, 1L)
        val friendId = UUID(203L, 2L)
        val strangerId = UUID(203L, 3L)
        val farFriendId = UUID(203L, 4L)
        val absentStrangerId = UUID(203L, 5L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(4f, 0f, 2f))
        val friendAv = SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(10f, -1f, 2f))
        val strangerAv = SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(10f, 1f, 2f))
        val farFriendAv = SimObject(localId = 4L, fullId = farFriendId, pcode = PCode.AVATAR, position = Vec3(35f, 0f, 2f))

        val friendAtt = SimObject(
            localId = 20L,
            fullId = UUID(203L, 20L),
            parentId = friendAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            text = "Friend Hover",
        )
        val strangerAtt = SimObject(
            localId = 21L,
            fullId = UUID(203L, 21L),
            parentId = strangerAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            text = "Stranger Hover",
        )
        val worldPrim = SimObject(
            localId = 22L,
            fullId = UUID(203L, 22L),
            pcode = PCode.PRIM,
            position = Vec3(12f, 0f, 2f),
            text = "World Sign",
        )

        scene.putForTest(selfAv)
        scene.putForTest(friendAv)
        scene.putForTest(strangerAv)
        scene.putForTest(farFriendAv)
        scene.putForTest(friendAtt)
        scene.putForTest(strangerAtt)
        scene.putForTest(worldPrim)

        val nowMs = 10_000L
        val nowNs = 1_000_000_000L
        val chatUtterances = mapOf(
            friendId to listOf(
                OverheadChatUtterance(
                    id = 1L,
                    speakerId = friendId,
                    speakerName = "Friend",
                    ownerId = friendId,
                    isObject = false,
                    text = "Hi!",
                    chatType = ChatType.NORMAL,
                    timestampMs = nowMs - 100L,
                ),
            ),
            strangerId to listOf(
                OverheadChatUtterance(
                    id = 2L,
                    speakerId = strangerId,
                    speakerName = "Stranger",
                    ownerId = strangerId,
                    isObject = false,
                    text = "Hello!",
                    chatType = ChatType.NORMAL,
                    timestampMs = nowMs - 100L,
                ),
            ),
        )
        val voiceInputs = mapOf(
            friendId to ProjectedVoiceCaptionInput(speakerId = friendId, text = "Voice Friend", timestampMs = nowMs - 100L, isFinal = false),
            strangerId to ProjectedVoiceCaptionInput(speakerId = strangerId, text = "Voice Stranger", timestampMs = nowMs - 100L, isFinal = false),
        )
        val scriptGroups = listOf(
            ScriptDebugObjectGroup(
                objectId = friendAtt.fullId!!,
                objectName = "Friend Script",
                ownerId = friendId,
                position = friendAv.position,
                entries = listOf(
                    ScriptDebugEntry(
                        id = 1L,
                        objectId = friendAtt.fullId!!,
                        objectName = "Friend Script",
                        ownerId = friendId,
                        position = friendAv.position,
                        message = "err",
                        timestampMs = nowMs,
                    ),
                ),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
            ScriptDebugObjectGroup(
                objectId = strangerAtt.fullId!!,
                objectName = "Stranger Script",
                ownerId = strangerId,
                position = strangerAv.position,
                entries = listOf(
                    ScriptDebugEntry(
                        id = 2L,
                        objectId = strangerAtt.fullId!!,
                        objectName = "Stranger Script",
                        ownerId = strangerId,
                        position = strangerAv.position,
                        message = "err",
                        timestampMs = nowMs,
                    ),
                ),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
            ScriptDebugObjectGroup(
                objectId = worldPrim.fullId!!,
                objectName = "World Script",
                ownerId = strangerId,
                position = worldPrim.position,
                entries = listOf(
                    ScriptDebugEntry(
                        id = 3L,
                        objectId = worldPrim.fullId!!,
                        objectName = "World Script",
                        ownerId = strangerId,
                        position = worldPrim.position,
                        message = "err",
                        timestampMs = nowMs,
                    ),
                ),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
        )
        val lookAtTargets = listOf(
            LookAtTargetState(sourceId = selfId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            LookAtTargetState(sourceId = friendId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            LookAtTargetState(sourceId = strangerId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            LookAtTargetState(sourceId = farFriendId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            // Absent source avatar targeting a point at 30m (beyond 20m avatar draw distance)
            LookAtTargetState(sourceId = absentStrangerId, targetId = UUID(0L, 0L), targetOffsetX = 30.0, targetOffsetY = 0.0, targetOffsetZ = 2.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
        )
        val pointAtTargets = listOf(
            PointAtTargetState(sourceId = selfId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, pointAtType = PointAtTargetType.SELECT, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            PointAtTargetState(sourceId = friendId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, pointAtType = PointAtTargetType.SELECT, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            PointAtTargetState(sourceId = strangerId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, pointAtType = PointAtTargetType.SELECT, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
            PointAtTargetState(sourceId = farFriendId, targetId = worldPrim.fullId!!, targetOffsetX = 0.0, targetOffsetY = 0.0, targetOffsetZ = 0.0, pointAtType = PointAtTargetType.SELECT, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showWorldHoverTextLabels = true
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            showChatBubbleLabels = true
            allowChatBubbleLabels = true
            showVoiceCaptionBubbles = true
            allowVoiceCaptionBubbles = true
            showComplexityXRay = true
            showLookAtCrosshairs = true
            hideOwnLookAtCrosshair = false
            showSelectionBeam = true
        }

        val friendsOnlyWithDistance = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendId, farFriendId),
            maxAvatarDistanceMeters = 20f,
            isolatedLocalId = null,
            selfLocalId = selfAv.localId,
            ownAvatarId = selfId,
        )

        fun runUpdate(filter: AvatarVisibilityFilter, tsNs: Long) {
            coordinator.update(
                scene = scene,
                selfAvatarId = selfId,
                knownNameProvider = { id ->
                    when (id) {
                        friendId -> "Friend"
                        strangerId -> "Stranger"
                        farFriendId -> "FarFriend"
                        else -> "Resident"
                    }
                },
                pose = camPose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1080,
                viewportHeight = 720,
                nowNanos = tsNs,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                scriptDebugGroups = scriptGroups,
                lookAtTargets = lookAtTargets,
                pointAtTargets = pointAtTargets,
                overheadChatUtterances = chatUtterances,
                nowMs = nowMs,
                avatarComplexityProvider = { localId ->
                    AvatarComplexityReport(
                        avatarId = scene.get(localId)?.fullId ?: UUID(0L, localId),
                        localId = localId,
                        score = 50_000,
                        attachmentCount = 1,
                        triangleEstimate = 5_000,
                        isJellyDoll = false,
                    )
                },
                avatarVisibilityFilter = filter,
            )
        }

        coordinator.voiceCaptionInputs = voiceInputs
        runUpdate(friendsOnlyWithDistance, nowNs)

        val labels = coordinator.projectedWorldLabels.value
        val labelLocalIds = labels.map { it.localId }.toSet()
        // Friend overlays visible (nameplate, chat, voice, hover)
        assertTrue("Friend nameplate must be visible", labels.any { it.localId == friendAv.localId && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE })
        assertTrue("Friend chat bubble must be visible", labels.any { it.localId == friendAv.localId && it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE })
        assertTrue("Friend voice caption must be visible", labels.any { it.localId == friendAv.localId && it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE })
        assertTrue("Friend attachment hover text must be visible", friendAtt.localId in labelLocalIds)
        assertTrue("World hover text must remain visible", worldPrim.localId in labelLocalIds)

        // Stranger and out-of-range farFriend produce ZERO labels
        assertFalse("Hidden stranger must produce zero labels", strangerAv.localId in labelLocalIds)
        assertFalse("Hidden stranger attachment hover text must be hidden", strangerAtt.localId in labelLocalIds)
        assertFalse("Far friend beyond avatarDrawDistanceMeters must produce zero labels", farFriendAv.localId in labelLocalIds)

        // Script error badges: friend attachment & world prim visible; stranger attachment hidden
        val badgeIds = coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet()
        assertTrue("Friend attachment script badge must be visible", friendAtt.fullId in badgeIds)
        assertTrue("World prim script badge must be visible", worldPrim.fullId in badgeIds)
        assertFalse("Stranger attachment script badge must be hidden", strangerAtt.fullId in badgeIds)

        // LookAt crosshairs: self and in-range friend visible; stranger, far friend, and absent stranger hidden
        val lookAtSources = coordinator.projectedLookAtCrosshairs.value.map { it.sourceId }.toSet()
        assertTrue("Self LookAt crosshair must stay visible", selfId in lookAtSources)
        assertTrue("In-range friend LookAt crosshair must stay visible", friendId in lookAtSources)
        assertFalse("Non-friend LookAt crosshair must be hidden", strangerId in lookAtSources)
        assertFalse("Far friend LookAt crosshair beyond avatarDrawDistanceMeters must be hidden", farFriendId in lookAtSources)
        assertFalse("Absent non-friend LookAt crosshair must be hidden", absentStrangerId in lookAtSources)

        // PointAt beams: self and in-range friend visible; stranger and far friend hidden
        val pointAtSources = coordinator.projectedPointAtBeams.value.map { it.sourceId }.toSet()
        assertTrue("Self PointAt beam must stay visible", selfId in pointAtSources)
        assertTrue("In-range friend PointAt beam must stay visible", friendId in pointAtSources)
        assertFalse("Non-friend PointAt beam must be hidden", strangerId in pointAtSources)
        assertFalse("Far friend PointAt beam beyond avatarDrawDistanceMeters must be hidden", farFriendId in pointAtSources)

        // Absent source avatar when renderFriendsOnly=false still respects maxAvatarDistanceMeters using target position
        val absentLookAtFar = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = listOf(LookAtTargetState(sourceId = absentStrangerId, targetId = UUID(0L, 0L), targetOffsetX = 30.0, targetOffsetY = 0.0, targetOffsetZ = 2.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs)),
            selfAvatarId = selfId,
            regionHandle = 0L,
            knownNameProvider = { "Ghost" },
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 720,
            showNames = true,
            allowAvatarNames = true,
            hideOwnCrosshair = false,
            showTargetLines = false,
            nowNanos = nowNs,
            avatarVisibilityFilter = AvatarVisibilityFilter(renderFriendsOnly = false, maxAvatarDistanceMeters = 20f, ownAvatarId = selfId),
        )
        assertTrue("Absent source avatar targeting beyond maxAvatarDistanceMeters must be filtered out", absentLookAtFar.isEmpty())

        val absentLookAtNear = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = listOf(LookAtTargetState(sourceId = absentStrangerId, targetId = UUID(0L, 0L), targetOffsetX = 12.0, targetOffsetY = 0.0, targetOffsetZ = 2.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs)),
            selfAvatarId = selfId,
            regionHandle = 0L,
            knownNameProvider = { "Ghost" },
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 720,
            showNames = true,
            allowAvatarNames = true,
            hideOwnCrosshair = false,
            showTargetLines = false,
            nowNanos = nowNs,
            avatarVisibilityFilter = AvatarVisibilityFilter(renderFriendsOnly = false, maxAvatarDistanceMeters = 20f, ownAvatarId = selfId),
        )
        assertEquals("Absent source avatar targeting within maxAvatarDistanceMeters must remain visible", 1, absentLookAtNear.size)

        // Isolating the non-friend avatar immediately reveals its overlays (even within throttle window!)
        runUpdate(friendsOnlyWithDistance.copy(isolatedLocalId = strangerAv.localId), nowNs + 1_000_000L)
        val isolatedLabels = coordinator.projectedWorldLabels.value
        assertTrue("Isolated non-friend nameplate must be visible under renderFriendsOnly", isolatedLabels.any { it.localId == strangerAv.localId && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE })
        assertTrue("Isolated non-friend attachment hover text must be visible", isolatedLabels.any { it.localId == strangerAtt.localId })
        assertNotNull("Isolated non-friend script error badge must be visible", coordinator.projectedScriptErrorBadges.value.firstOrNull { it.objectId == strangerAtt.fullId })
        assertTrue("Isolated non-friend LookAt crosshair must be visible", strangerId in coordinator.projectedLookAtCrosshairs.value.map { it.sourceId })
        assertTrue("Isolated non-friend PointAt beam must be visible", strangerId in coordinator.projectedPointAtBeams.value.map { it.sourceId })
    }

    @Test
    fun alwaysRenderOverrideExemptsNonFriendsFromFriendsOnlyAndMaxAvatarDistanceAcrossFilterPosesCrowdAndLabels() {
        val scene = SceneStore()
        val selfId = UUID(205L, 1L)
        val pinnedStrangerId = UUID(205L, 2L)
        val jellyStrangerId = UUID(205L, 3L)
        val autoStrangerId = UUID(205L, 4L)
        val nearFriendId = UUID(205L, 5L)

        val selfAv = SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f))
        // Pinned ALWAYS_RENDER non-friend at 35m (beyond 20m maxAvatarDistanceMeters, within 64m worldDrawDistanceMeters).
        val pinnedAv = SimObject(localId = 2L, fullId = pinnedStrangerId, pcode = PCode.AVATAR, position = Vec3(35f, 0f, 2f))
        val pinnedAtt = SimObject(
            localId = 12L,
            fullId = UUID(205L, 12L),
            parentId = pinnedAv.localId,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            text = "Pinned attachment",
            isAnimesh = true,
            sculpt = SculptInfo(UUID(205L, 112L), type = 5),
        )
        // ALWAYS_JELLYDOLL and AUTO non-friends close by (6m, 8m) must remain hidden under renderFriendsOnly.
        val jellyAv = SimObject(localId = 3L, fullId = jellyStrangerId, pcode = PCode.AVATAR, position = Vec3(6f, 0f, 2f))
        val autoAv = SimObject(localId = 4L, fullId = autoStrangerId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f))
        // In-range friend at 10m.
        val nearFriendAv = SimObject(localId = 5L, fullId = nearFriendId, pcode = PCode.AVATAR, position = Vec3(10f, 0f, 2f))

        for (obj in listOf(selfAv, pinnedAv, pinnedAtt, jellyAv, autoAv, nearFriendAv)) {
            scene.putForTest(obj)
        }
        val vp = morphedAndPhysicsParams()
        for (id in listOf(pinnedStrangerId, jellyStrangerId, autoStrangerId, nearFriendId)) {
            val _ = scene.applyAvatarAppearance(
                avatarId = id,
                textureEntryBytes = ByteArray(0),
                visualParams = vp,
                appearanceVersion = 1,
                cofVersion = 1,
            )
        }

        val overrides = mapOf(
            pinnedStrangerId to AvatarRenderOverride.ALWAYS_RENDER,
            jellyStrangerId to AvatarRenderOverride.ALWAYS_JELLYDOLL,
            autoStrangerId to AvatarRenderOverride.AUTO,
        )
        val filter = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(nearFriendId),
            maxAvatarDistanceMeters = 20f,
            isolatedLocalId = null,
            selfLocalId = selfAv.localId,
            ownAvatarId = selfId,
            avatarOverrides = overrides,
        )

        // 1. Direct filter predicates
        assertTrue(filter.isAlwaysRenderAvatar(pinnedStrangerId))
        assertFalse(filter.isAlwaysRenderAvatar(jellyStrangerId))
        assertFalse(filter.isAlwaysRenderAvatar(autoStrangerId))
        assertFalse(filter.isHiddenByFriendsOnly(pinnedAv, scene))
        assertTrue(filter.isAvatarVisible(pinnedAv, distanceSq = 35f * 35f, scene = scene))
        assertTrue(filter.isWornAttachmentVisible(pinnedAtt.localId, pinnedAtt.localId, attachmentPoint = 2, ownerAvatar = pinnedAv, ownerDistanceSq = 35f * 35f))
        assertTrue(filter.isSourceAvatarOverlayVisible(pinnedStrangerId, pinnedAv, pinnedAv.position, Vec3(35f, 0f, 2f), camPose.eye))

        assertTrue(filter.isHiddenByFriendsOnly(jellyAv, scene))
        assertFalse(filter.isAvatarVisible(jellyAv, distanceSq = 6f * 6f, scene = scene))
        assertTrue(filter.isHiddenByFriendsOnly(autoAv, scene))
        assertFalse(filter.isAvatarVisible(autoAv, distanceSq = 8f * 8f, scene = scene))

        // 2. Pose stepping and crowd/morph priority: ALWAYS_RENDER wins top slot even under renderFriendsOnly & beyond maxAvatarDistanceMeters
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.friendAvatarIds = setOf(nearFriendId)
        coordinator.avatarOverrides = overrides
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxNonImpostorAvatars = 1,
            maxMorphedRemoteAvatars = 1,
            avatarMorphMaxDistanceMeters = 64f,
            maxAvatarDistanceMeters = 20f,
            avatarVisibilityFilter = filter,
            worldDrawDistanceMeters = 64f,
        )
        val pinnedState1 = coordinator.stateFor(pinnedAv.localId)
        assertNotNull("ALWAYS_RENDER non-friend must step pose under renderFriendsOnly & beyond maxAvatarDistanceMeters", pinnedState1)
        assertFalse("ALWAYS_RENDER non-friend must win top non-impostor crowd slot", coordinator.isJellyDolled(pinnedAv.localId))
        assertTrue("ALWAYS_RENDER non-friend must win top morph slot", pinnedState1!!.vertexMorphEligible)
        assertTrue("Near friend must yield single crowd slot to ALWAYS_RENDER", coordinator.isJellyDolled(nearFriendAv.localId))
        assertNull("ALWAYS_JELLYDOLL non-friend must stay hidden under renderFriendsOnly", coordinator.stateFor(jellyAv.localId))
        assertNull("AUTO non-friend must stay hidden under renderFriendsOnly", coordinator.stateFor(autoAv.localId))

        val pinnedRev1 = pinnedState1.poseRevision
        val wornAnimeshRev1 = coordinator.animeshStateFor(pinnedAtt.localId)?.poseRevision ?: -1L
        assertTrue("Worn animesh on ALWAYS_RENDER avatar must step beyond maxAvatarDistanceMeters", wornAnimeshRev1 >= 0L)
        coordinator.updatePoses(
            scene = scene,
            dt = 1.0f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
            maxNonImpostorAvatars = 1,
            maxMorphedRemoteAvatars = 1,
            avatarMorphMaxDistanceMeters = 64f,
            maxAvatarDistanceMeters = 20f,
            avatarVisibilityFilter = filter,
            worldDrawDistanceMeters = 64f,
        )
        assertTrue("ALWAYS_RENDER pose must continue advancing beyond maxAvatarDistanceMeters", coordinator.stateFor(pinnedAv.localId)!!.poseRevision > pinnedRev1)
        assertTrue(
            "Worn animesh on ALWAYS_RENDER avatar must continue advancing beyond maxAvatarDistanceMeters",
            coordinator.animeshStateFor(pinnedAtt.localId)!!.poseRevision > wornAnimeshRev1,
        )

        // 3. Projected labels & immediate throttle invalidation when avatarOverrides changes
        val labelCoordinator = SharedProjectedWorldLabelCoordinator().apply {
            showWorldHoverTextLabels = true
            showAvatarNameplateLabels = true
            allowAvatarNameplateLabels = true
            showLookAtCrosshairs = true
            showSelectionBeam = true
        }
        val nowNs = 2_000_000_000L
        val nowMs = 2_000L
        val lookAtTargets = listOf(
            LookAtTargetState(sourceId = pinnedStrangerId, targetId = UUID(0L, 0L), targetOffsetX = 35.0, targetOffsetY = 0.0, targetOffsetZ = 2.0, lookAtType = LookAtTargetType.FREELOOK, colorArgb = 0xFFFFFFFF.toInt(), updatedAtMs = nowMs),
        )
        fun updateLabels(activeFilter: AvatarVisibilityFilter, tsNs: Long) {
            labelCoordinator.update(
                scene = scene,
                selfAvatarId = selfId,
                knownNameProvider = { id -> if (id == pinnedStrangerId) "PinnedStranger" else "Resident" },
                pose = camPose,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 128f,
                selfLocalId = selfAv.localId,
                viewportWidth = 1080,
                viewportHeight = 720,
                nowNanos = tsNs,
                destroyed = false,
                cubemapPoseOverride = null,
                stereoPreviewEnabled = false,
                lastStereoEyes = null,
                lookAtTargets = lookAtTargets,
                nowMs = nowMs,
                minUpdateIntervalNanos = 500_000_000L,
                avatarVisibilityFilter = activeFilter,
            )
        }

        // Start without avatarOverrides: pinnedAv is hidden under renderFriendsOnly + 20m maxAvatarDistanceMeters.
        updateLabels(filter.copy(avatarOverrides = emptyMap()), nowNs)
        assertFalse(
            "Without ALWAYS_RENDER override, stranger nameplate must be hidden",
            labelCoordinator.projectedWorldLabels.value.any { it.localId == pinnedAv.localId },
        )
        assertFalse(
            "Without ALWAYS_RENDER override, stranger LookAt crosshair must be hidden",
            pinnedStrangerId in labelCoordinator.projectedLookAtCrosshairs.value.map { it.sourceId },
        )

        // Adding ALWAYS_RENDER within the 500ms throttle window must invalidate throttling and reveal labels immediately.
        updateLabels(filter, nowNs + 1_000_000L)
        assertTrue(
            "ALWAYS_RENDER non-friend nameplate must appear immediately on override change",
            labelCoordinator.projectedWorldLabels.value.any { it.localId == pinnedAv.localId && it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE },
        )
        assertTrue(
            "ALWAYS_RENDER non-friend attachment hover text must appear immediately",
            labelCoordinator.projectedWorldLabels.value.any { it.localId == pinnedAtt.localId },
        )
        assertTrue(
            "ALWAYS_RENDER non-friend LookAt crosshair must appear immediately",
            pinnedStrangerId in labelCoordinator.projectedLookAtCrosshairs.value.map { it.sourceId },
        )
    }
}
