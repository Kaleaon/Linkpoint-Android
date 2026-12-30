package app.linkpoint.viewer.world

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.scene.AvatarComplexityReport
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AvatarVisibilityFilterTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val camPos = Vec3(0f, 0f, 2f)
    private val camPose = CameraPose(
        eye = camPos,
        center = Vec3(10f, 0f, 2f),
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
    fun filterPredicatesEnforceIsolationSelfFriendHudAndDistancePrecedence() {
        val selfId = UUID(1L, 1L)
        val friendId = UUID(1L, 2L)
        val strangerId = UUID(1L, 3L)

        val filter = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendId),
            maxAvatarDistanceMeters = 20f,
            isolatedLocalId = 30L,
            selfLocalId = 10L,
            ownAvatarId = selfId,
        )

        // Self is always exempt from renderFriendsOnly and distance.
        assertTrue(filter.isAvatarVisible(10L, selfId, distanceSq = 9000f))
        assertTrue(filter.isSourceAvatarOverlayVisible(selfId, 10L, referenceDistanceSq = 9000f))

        // Friend is exempt from renderFriendsOnly but obeys distance limit.
        assertTrue(filter.isAvatarVisible(20L, friendId, distanceSq = 100f))
        assertFalse(filter.isAvatarVisible(20L, friendId, distanceSq = 500f))

        // Stranger is hidden unless isolated; isolatedLocalId overrides both renderFriendsOnly and distance.
        assertTrue(filter.isAvatarVisible(30L, strangerId, distanceSq = 9000f))
        assertFalse(filter.isAvatarVisible(31L, strangerId, distanceSq = 10f))

        // HUD attachment (point 31) is always exempt; body attachment obeys owner & isolation.
        assertTrue(filter.isWornAttachmentVisible(40L, 40L, attachmentPoint = 31, ownerAvatarLocalId = 31L, ownerAvatarFullId = strangerId, ownerDistanceSq = 9000f))
        assertFalse(filter.isWornAttachmentVisible(41L, 41L, attachmentPoint = 2, ownerAvatarLocalId = 31L, ownerAvatarFullId = strangerId, ownerDistanceSq = 10f))
        assertTrue(filter.isWornAttachmentVisible(42L, 42L, attachmentPoint = 2, ownerAvatarLocalId = 30L, ownerAvatarFullId = strangerId, ownerDistanceSq = 9000f))
    }

    @Test
    fun crowdAndMorphCapsExcludeHiddenNonFriendsSoVisibleFriendsKeepTheirSlots() {
        val selfId = UUID(2L, 1L)
        val stranger1Id = UUID(2L, 2L)
        val stranger2Id = UUID(2L, 3L)
        val friendId = UUID(2L, 4L)

        // Two strangers are closer (4m, 5m) than the visible friend (12m).
        val scene = SceneStore().apply {
            putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(1f, 0f, 2f)))
            putForTest(SimObject(localId = 2L, fullId = stranger1Id, pcode = PCode.AVATAR, position = Vec3(4f, 0f, 2f)))
            putForTest(SimObject(localId = 3L, fullId = stranger2Id, pcode = PCode.AVATAR, position = Vec3(5f, 0f, 2f)))
            putForTest(SimObject(localId = 4L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(12f, 0f, 2f)))
        }
        val morphParams = morphedAndPhysicsParams()
        for (id in listOf(stranger1Id, stranger2Id, friendId)) {
            val _ = scene.applyAvatarAppearance(id, ByteArray(0), morphParams, 1, 1)
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.friendAvatarIds = setOf(friendId)
        val friendsOnly = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendId),
            selfLocalId = 1L,
            ownAvatarId = selfId,
        )

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
            maxMorphedRemoteAvatars = 1,
            avatarVisibilityFilter = friendsOnly,
        )

        assertFalse("Friend must not be crowd-demoted by closer hidden strangers", 4L in coordinator.crowdDemotedAvatarIds)
        assertFalse("Friend must not be morph-demoted by closer hidden strangers", 4L in coordinator.morphCapDemotedAvatarIds)
        assertEquals("Only visible friend should enter avatarRankScratch", listOf(4L), coordinator.avatarRankScratch.map { it.localId })
        assertEquals("Only visible friend should enter morphRankScratch", listOf(4L), coordinator.morphRankScratch.map { it.localId })
        val friendState = coordinator.stateFor(4L)!!
        assertFalse("Visible friend must not be jelly-dolled", friendState.jellyDolled)
        assertTrue("Visible friend must keep morph eligibility", friendState.vertexMorphEligible)
        assertNull("Hidden stranger must not allocate pose state on initial encounter", coordinator.stateFor(2L))
        assertNull("Hidden stranger must not allocate pose state on initial encounter", coordinator.stateFor(3L))
    }

    @Test
    fun poseStepProcessorSkipsHiddenStrangersAndWornAnimeshWhileKeepingWorldAnimeshAndResumesOnUnhide() {
        val selfId = UUID(3L, 1L)
        val strangerId = UUID(3L, 2L)
        val wornAnimeshId = UUID(3L, 10L)
        val worldAnimeshId = UUID(3L, 11L)

        val scene = SceneStore().apply {
            putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f)))
            putForTest(
                SimObject(
                    localId = 2L,
                    fullId = strangerId,
                    pcode = PCode.AVATAR,
                    position = Vec3(6f, 0f, 2f),
                    velocity = Vec3(0f, 0f, 2f),
                    motionTimestampNanos = 1L,
                ),
            )
            putForTest(
                SimObject(
                    localId = 10L,
                    fullId = wornAnimeshId,
                    parentId = 2L,
                    pcode = PCode.PRIM,
                    position = Vec3.ZERO,
                    attachmentPoint = 2,
                    isAnimesh = true,
                    sculpt = SculptInfo(UUID.randomUUID(), 5),
                ),
            )
            putForTest(
                SimObject(
                    localId = 11L,
                    fullId = worldAnimeshId,
                    parentId = 0L,
                    pcode = PCode.PRIM,
                    position = Vec3(8f, 0f, 2f),
                    isAnimesh = true,
                    sculpt = SculptInfo(UUID.randomUUID(), 5),
                ),
            )
        }
        val _ = scene.applyAvatarAppearance(strangerId, ByteArray(0), morphedAndPhysicsParams(), 1, 1)

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        var triangleLookupCalls = 0
        var nowNs = 1_000_000_000L

        // Frame 1: friends-only OFF -> stranger & both animesh evaluate normally.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = {
                triangleLookupCalls++
                100
            },
            avatarVisibilityFilter = AvatarVisibilityFilter(
                renderFriendsOnly = false,
                selfLocalId = 1L,
                ownAvatarId = selfId,
            ),
        )
        val strangerStateBefore = coordinator.stateFor(2L)!!
        val revBefore = strangerStateBefore.poseRevision
        val wornAnimeshRevBefore = coordinator.animeshStateFor(10L)!!.poseRevision
        val worldAnimeshRevBefore = coordinator.animeshStateFor(11L)!!.poseRevision
        val morphRebuildsBefore = coordinator.bodyMorphRebuildCount
        val triangleCallsBefore = triangleLookupCalls

        // Frame 2..4: enable renderFriendsOnly and mutate complexity settings & visual params.
        coordinator.maxAvatarComplexity = 50_000
        val friendsOnly = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = emptySet(),
            selfLocalId = 1L,
            ownAvatarId = selfId,
        )
        for (i in 1..3) {
            nowNs += 400_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.4f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = camPos,
                triangleLookup = {
                    triangleLookupCalls++
                    100
                },
                avatarVisibilityFilter = friendsOnly,
            )
        }
        val hiddenState = coordinator.stateFor(2L)!!
        assertTrue("Hidden stranger state must record wasHiddenByVisibilityFilter", hiddenState.wasHiddenByVisibilityFilter)
        assertFalse("Hidden stranger must clear physics", hiddenState.wasPhysicsActive)
        assertFalse("Hidden stranger must clear vertexMorphEligible", hiddenState.vertexMorphEligible)
        assertEquals("Hidden stranger must skip skinning/pose recomputation", revBefore, hiddenState.poseRevision)
        assertEquals("Hidden stranger must skip ARC triangle lookups", triangleCallsBefore, triangleLookupCalls)
        assertEquals("Hidden stranger must skip morph rebuilds", morphRebuildsBefore, coordinator.bodyMorphRebuildCount)
        assertEquals("Worn animesh on hidden stranger must skip pose recomputation", wornAnimeshRevBefore, coordinator.animeshStateFor(10L)!!.poseRevision)
        assertTrue("World animesh must continue updating while renderFriendsOnly is enabled", coordinator.animeshStateFor(11L)!!.poseRevision > worldAnimeshRevBefore)

        // Frame 5: turn renderFriendsOnly OFF just 1ms later (well inside idle cadence) -> must immediately recompute.
        nowNs += 1_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.001f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = camPos,
            avatarVisibilityFilter = AvatarVisibilityFilter(
                renderFriendsOnly = false,
                selfLocalId = 1L,
                ownAvatarId = selfId,
            ),
        )
        val unhiddenState = coordinator.stateFor(2L)!!
        assertFalse("wasHiddenByVisibilityFilter must clear on unhide", unhiddenState.wasHiddenByVisibilityFilter)
        assertTrue("Toggling renderFriendsOnly off must immediately recompute stranger pose", unhiddenState.poseRevision > revBefore)
        assertTrue("Toggling renderFriendsOnly off must immediately recompute worn animesh pose", coordinator.animeshStateFor(10L)!!.poseRevision > wornAnimeshRevBefore)
    }

    @Test
    fun projectedLabelsScriptBadgesLookAtAndPointAtObeyFriendsOnlyDistanceAndIsolation() {
        val selfId = UUID(4L, 1L)
        val friendId = UUID(4L, 2L)
        val strangerId = UUID(4L, 3L)
        val absentStrangerId = UUID(4L, 4L)
        val absentFriendId = UUID(4L, 5L)
        val strangerAttId = UUID(4L, 20L)
        val friendAttId = UUID(4L, 21L)
        val worldObjId = UUID(4L, 30L)

        val scene = SceneStore().apply {
            putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(4f, 0f, 2f)))
            putForTest(SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(10f, 1f, 2f)))
            putForTest(SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(10f, -1f, 2f)))
            putForTest(
                SimObject(
                    localId = 20L,
                    fullId = strangerAttId,
                    parentId = 3L,
                    pcode = PCode.PRIM,
                    position = Vec3.ZERO,
                    attachmentPoint = 2,
                    text = "Stranger Tag",
                    textColor = 0xFFFFFFFF.toInt(),
                ),
            )
            putForTest(
                SimObject(
                    localId = 21L,
                    fullId = friendAttId,
                    parentId = 2L,
                    pcode = PCode.PRIM,
                    position = Vec3.ZERO,
                    attachmentPoint = 2,
                    text = "Friend Tag",
                    textColor = 0xFFFFFFFF.toInt(),
                ),
            )
            putForTest(
                SimObject(
                    localId = 30L,
                    fullId = worldObjId,
                    parentId = 0L,
                    pcode = PCode.PRIM,
                    position = Vec3(12f, 0f, 2f),
                    text = "World Sign",
                    textColor = 0xFFFFFFFF.toInt(),
                ),
            )
        }

        val nowMs = 10_000L
        val utterances = mapOf(
            friendId to listOf(
                OverheadChatUtterance(
                    id = 1L,
                    speakerId = friendId,
                    speakerName = "Friend",
                    ownerId = null,
                    isObject = false,
                    text = "Hi friend",
                    chatType = ChatType.NORMAL,
                    timestampMs = nowMs,
                ),
            ),
            strangerId to listOf(
                OverheadChatUtterance(
                    id = 2L,
                    speakerId = strangerId,
                    speakerName = "Stranger",
                    ownerId = null,
                    isObject = false,
                    text = "Hi stranger",
                    chatType = ChatType.NORMAL,
                    timestampMs = nowMs,
                ),
            ),
        )
        val voiceInputs = mapOf(
            friendId to ProjectedVoiceCaptionInput(friendId, "Friend speaking", timestampMs = nowMs, isFinal = false, intensity = 0.8f),
            strangerId to ProjectedVoiceCaptionInput(strangerId, "Stranger speaking", timestampMs = nowMs, isFinal = false, intensity = 0.8f),
        )
        val scriptGroups = listOf(
            ScriptDebugObjectGroup(
                objectId = strangerAttId,
                objectName = "StrangerHUD",
                ownerId = strangerId,
                position = Vec3(8f, 0f, 2f),
                entries = listOf(ScriptDebugEntry(1L, strangerAttId, "StrangerHUD", strangerId, Vec3(8f, 0f, 2f), "err", nowMs)),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
            ScriptDebugObjectGroup(
                objectId = friendAttId,
                objectName = "FriendObj",
                ownerId = friendId,
                position = Vec3(10f, 1f, 2f),
                entries = listOf(ScriptDebugEntry(2L, friendAttId, "FriendObj", friendId, Vec3(10f, 1f, 2f), "err", nowMs)),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
            ScriptDebugObjectGroup(
                objectId = worldObjId,
                objectName = "WorldObj",
                ownerId = null,
                position = Vec3(12f, -1f, 2f),
                entries = listOf(ScriptDebugEntry(3L, worldObjId, "WorldObj", null, Vec3(12f, -1f, 2f), "err", nowMs)),
                unreadCount = 1,
                lastTimestampMs = nowMs,
            ),
        )
        val lookAtTargets = listOf(
            LookAtTargetState(selfId, worldObjId, 0.0, 0.0, 0.0, 1, 0xFFFFFFFF.toInt(), nowMs),
            LookAtTargetState(friendId, worldObjId, 0.0, 0.0, 0.0, 1, 0xFFFFFFFF.toInt(), nowMs),
            LookAtTargetState(strangerId, worldObjId, 0.0, 0.0, 0.0, 1, 0xFFFFFFFF.toInt(), nowMs),
            // Absent source avatars (not in SceneStore): distance evaluated against target position (12m vs 25m).
            LookAtTargetState(absentStrangerId, worldObjId, 0.0, 0.0, 0.0, 1, 0xFFFFFFFF.toInt(), nowMs),
            LookAtTargetState(absentFriendId, UUID(0L, 0L), 25.0, 0.0, 2.0, 1, 0xFFFFFFFF.toInt(), nowMs),
        )
        val pointAtTargets = listOf(
            PointAtTargetState(selfId, worldObjId, 0.0, 0.0, 0.0, PointAtTargetType.SELECT, 0xFFFFFFFF.toInt(), nowMs),
            PointAtTargetState(friendId, worldObjId, 0.0, 0.0, 0.0, PointAtTargetType.SELECT, 0xFFFFFFFF.toInt(), nowMs),
            PointAtTargetState(strangerId, worldObjId, 0.0, 0.0, 0.0, PointAtTargetType.SELECT, 0xFFFFFFFF.toInt(), nowMs),
            PointAtTargetState(absentStrangerId, worldObjId, 0.0, 0.0, 0.0, PointAtTargetType.SELECT, 0xFFFFFFFF.toInt(), nowMs),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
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
            voiceCaptionInputs = voiceInputs
        }

        val friendsOnlyFilter = AvatarVisibilityFilter(
            renderFriendsOnly = true,
            friendAvatarIds = setOf(friendId, absentFriendId),
            maxAvatarDistanceMeters = 18f,
            selfLocalId = 1L,
            ownAvatarId = selfId,
        )

        coordinator.update(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { id ->
                when (id) {
                    friendId -> "Friend"
                    strangerId -> "Stranger"
                    else -> "Resident"
                }
            },
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = scriptGroups,
            lookAtTargets = lookAtTargets,
            pointAtTargets = pointAtTargets,
            overheadChatUtterances = utterances,
            nowMs = nowMs,
            avatarComplexityProvider = { localId ->
                val avatarUuid = when (localId) {
                    1L -> selfId
                    2L -> friendId
                    else -> strangerId
                }
                AvatarComplexityReport(
                    avatarId = avatarUuid,
                    localId = localId,
                    score = 12_000,
                    attachmentCount = 1,
                    triangleEstimate = 5_000,
                    isJellyDoll = false,
                )
            },
            avatarVisibilityFilter = friendsOnlyFilter,
        )

        val labels = coordinator.projectedWorldLabels.value
        assertTrue("Friend nameplate/X-Ray must be visible", labels.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.avatarFullId == friendId })
        assertFalse("Stranger nameplate/X-Ray must be hidden", labels.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.avatarFullId == strangerId })
        assertTrue("Friend chat bubble must be visible", labels.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE && it.localId == 2L })
        assertFalse("Stranger chat bubble must be hidden", labels.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE && it.localId == 3L })
        assertTrue("Friend voice caption must be visible", labels.any { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE && it.avatarFullId == friendId })
        assertFalse("Stranger voice caption must be hidden", labels.any { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE && it.avatarFullId == strangerId })
        assertTrue("World hover text must remain visible", labels.any { it.kind == ProjectedWorldLabelKind.HOVER_TEXT && it.localId == 30L })
        assertTrue("Friend attachment hover text must remain visible", labels.any { it.kind == ProjectedWorldLabelKind.HOVER_TEXT && it.localId == 21L })
        assertFalse("Stranger attachment hover text must be hidden", labels.any { it.kind == ProjectedWorldLabelKind.HOVER_TEXT && it.localId == 20L })

        val badgeIds = coordinator.projectedScriptErrorBadges.value.map { it.objectId }.toSet()
        assertTrue("World script error badge must remain visible", worldObjId in badgeIds)
        assertTrue("Friend attachment script error badge must remain visible", friendAttId in badgeIds)
        assertFalse("Stranger attachment script error badge must be hidden", strangerAttId in badgeIds)

        val lookAtSourceIds = coordinator.projectedLookAtCrosshairs.value.map { it.sourceId }.toSet()
        assertTrue("Self LookAt crosshair must stay visible", selfId in lookAtSourceIds)
        assertTrue("In-range friend LookAt crosshair must stay visible", friendId in lookAtSourceIds)
        assertFalse("Stranger LookAt crosshair must be hidden by renderFriendsOnly", strangerId in lookAtSourceIds)
        assertFalse("Absent stranger LookAt crosshair must be hidden by renderFriendsOnly", absentStrangerId in lookAtSourceIds)
        assertFalse("Absent friend LookAt crosshair beyond maxAvatarDistanceMeters (25m > 18m) must be hidden", absentFriendId in lookAtSourceIds)

        val pointAtSourceIds = coordinator.projectedPointAtBeams.value.map { it.sourceId }.toSet()
        assertTrue("Self PointAt beam must stay visible", selfId in pointAtSourceIds)
        assertTrue("In-range friend PointAt beam must stay visible", friendId in pointAtSourceIds)
        assertFalse("Stranger PointAt beam must be hidden by renderFriendsOnly", strangerId in pointAtSourceIds)
        assertFalse("Absent stranger PointAt beam must be hidden by renderFriendsOnly", absentStrangerId in pointAtSourceIds)

        // Isolating the stranger immediately invalidates throttle (1ms later) and shows stranger overlays.
        coordinator.update(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { "Stranger" },
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_001_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = scriptGroups,
            lookAtTargets = lookAtTargets,
            pointAtTargets = pointAtTargets,
            overheadChatUtterances = utterances,
            nowMs = nowMs,
            avatarVisibilityFilter = friendsOnlyFilter.copy(isolatedLocalId = 3L, maxAvatarDistanceMeters = 5f),
        )

        assertTrue(
            "Isolated stranger nameplate must override renderFriendsOnly and maxAvatarDistanceMeters",
            coordinator.projectedWorldLabels.value.any { it.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && it.avatarFullId == strangerId },
        )
        assertTrue(
            "Isolated stranger attachment script badge must override renderFriendsOnly and maxAvatarDistanceMeters",
            coordinator.projectedScriptErrorBadges.value.any { it.objectId == strangerAttId },
        )
        assertTrue(
            "Isolated stranger LookAt crosshair must override renderFriendsOnly and maxAvatarDistanceMeters",
            coordinator.projectedLookAtCrosshairs.value.any { it.sourceId == strangerId },
        )
        assertTrue(
            "Isolated stranger PointAt beam must override renderFriendsOnly and maxAvatarDistanceMeters",
            coordinator.projectedPointAtBeams.value.any { it.sourceId == strangerId },
        )
        assertFalse(
            "Non-isolated friend beyond 5m maxAvatarDistanceMeters must have LookAt hidden",
            coordinator.projectedLookAtCrosshairs.value.any { it.sourceId == friendId },
        )
        assertFalse(
            "Non-isolated friend beyond 5m maxAvatarDistanceMeters must have PointAt hidden",
            coordinator.projectedPointAtBeams.value.any { it.sourceId == friendId },
        )
    }

    @Test
    fun lookAtAndPointAtUseSourceAvatarPositionWhenPresentInSceneStore() {
        val selfId = UUID(5L, 1L)
        val remoteFarId = UUID(5L, 2L)
        val nearObjId = UUID(5L, 10L)

        // Source avatar is 30m away (> 15m limit), while target object is 5m away (< 15m limit).
        val scene = SceneStore().apply {
            putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(2f, 0f, 2f)))
            putForTest(SimObject(localId = 2L, fullId = remoteFarId, pcode = PCode.AVATAR, position = Vec3(30f, 0f, 2f)))
            putForTest(SimObject(localId = 10L, fullId = nearObjId, pcode = PCode.PRIM, position = Vec3(5f, 0f, 2f)))
        }
        val filter = AvatarVisibilityFilter(
            renderFriendsOnly = false,
            maxAvatarDistanceMeters = 15f,
            selfLocalId = 1L,
            ownAvatarId = selfId,
        )

        val lookAt = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = listOf(LookAtTargetState(remoteFarId, nearObjId, 0.0, 0.0, 0.0, 1, 0xFFFFFFFF.toInt(), 10_000L)),
            selfAvatarId = selfId,
            regionHandle = 0L,
            knownNameProvider = { "RemoteFar" },
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
            showNames = true,
            allowAvatarNames = true,
            hideOwnCrosshair = false,
            showTargetLines = true,
            nowNanos = 1_000_000_000L,
            avatarVisibilityFilter = filter,
        )
        assertTrue("LookAt from source avatar at 30m must be hidden when maxAvatarDistanceMeters=15m", lookAt.isEmpty())

        val pointAt = WorldLabelProjector.projectPointAtBeams(
            scene = scene,
            targets = listOf(PointAtTargetState(remoteFarId, nearObjId, 0.0, 0.0, 0.0, PointAtTargetType.SELECT, 0xFFFFFFFF.toInt(), 10_000L)),
            selfAvatarId = selfId,
            regionHandle = 0L,
            pose = camPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
            nowNanos = 1_000_000_000L,
            avatarVisibilityFilter = filter,
        )
        assertTrue("PointAt from source avatar at 30m must be hidden when maxAvatarDistanceMeters=15m", pointAt.isEmpty())
    }
}
