package app.linkpoint.core

import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.CORE_POSTURE_JOINTS
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.animatesCorePostureJoints
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.core.tools.ExternalAoConflictKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ExternalAoDetectionTest {

    private fun testKeyframeAnim(vararg jointNames: String): KeyframeAnim = KeyframeAnim(
        version = 1,
        subVersion = 0,
        basePriority = 4,
        duration = 2.0f,
        emoteName = "",
        loopInPoint = 0f,
        loopOutPoint = 2.0f,
        loop = true,
        easeInDuration = 0.2f,
        easeOutDuration = 0.2f,
        handPose = 0,
        joints = jointNames.map { jointName ->
            KeyframeAnim.JointTrack(
                name = jointName,
                priority = 4,
                rotations = listOf(KeyframeAnim.RotKey(0f, Quat.IDENTITY)),
                positions = emptyList(),
            )
        },
    )

    @Test
    fun animatesCorePostureJointsMatchesAllSevenCoreJointsAndExcludesBento() {
        for (joint in CORE_POSTURE_JOINTS) {
            assertTrue("Expected $joint to be classified as core posture", animatesCorePostureJoints(testKeyframeAnim(joint)))
        }
        assertFalse(
            "Bento face/hand/wing/tail tracks must not trigger core posture classification",
            animatesCorePostureJoints(
                testKeyframeAnim(
                    "mFaceLipUpperCenter",
                    "mFaceEyeLidLeft",
                    "mHandIndex1Left",
                    "mHandThumb1Right",
                    "mWing1Left",
                    "mTail1",
                ),
            ),
        )
        val emptyTrackAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 3,
            duration = 1f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = false,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mPelvis",
                    priority = 3,
                    rotations = emptyList(),
                    positions = emptyList(),
                ),
            ),
        )
        assertFalse("Empty keyframe track on mPelvis must not count as animating posture", animatesCorePostureJoints(emptyTrackAnim))
    }

    @Test
    fun detectsWornHudRootAndChildPrimUnconditionally() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val hudRootId = UUID.randomUUID()
        val hudChildId = UUID.randomUUID()
        val hudAnimId = UUID.randomUUID()

        scene.putObject(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putObject(
            SimObject(
                localId = 10L,
                fullId = hudRootId,
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 11L,
                fullId = hudChildId,
                parentId = 10L,
            ),
        )
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(hudAnimId),
            animationSources = listOf(hudChildId),
        )

        val result = scene.activeExternalAoSources(selfId)
        assertEquals(1, result.sources.size)
        assertEquals(ExternalAoConflictKind.HUD, result.primarySource?.kind)
        assertEquals(10L, result.primarySource?.simObject?.localId)
        assertTrue(result.pendingBodyAttachmentAnimationIds.isEmpty())
    }

    @Test
    fun bodyAttachmentClassifiesPostureClipsExcludesBentoAndQueuesUncachedAnims() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val bentoHandsId = UUID.randomUUID()
        val uncachedBodyId = UUID.randomUUID()
        val postureAnimId = UUID.randomUUID()
        val bentoAnimId = UUID.randomUUID()
        val uncachedAnimId = UUID.randomUUID()

        scene.putObject(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putObject(
            SimObject(
                localId = 20L,
                fullId = collarId,
                parentId = 1L,
                attachmentPoint = 1, // Chest
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 21L,
                fullId = bentoHandsId,
                parentId = 1L,
                attachmentPoint = 6, // Right Hand
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 22L,
                fullId = uncachedBodyId,
                parentId = 1L,
                attachmentPoint = 10, // Pelvis
                attachItemId = UUID.randomUUID(),
            ),
        )

        val decodedCache = mapOf(
            postureAnimId to testKeyframeAnim("mPelvis", "mTorso"),
            bentoAnimId to testKeyframeAnim("mHandIndex1Right", "mHandPinky1Right", "mFaceSmileLeft"),
        )

        // 1. Bento-only body attachment must NOT flag a conflict.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(bentoAnimId),
            animationSources = listOf(bentoHandsId),
        )
        val bentoOnly = scene.activeExternalAoSources(selfId, peekAnimation = decodedCache::get)
        assertTrue(bentoOnly.sources.isEmpty())
        assertTrue(bentoOnly.pendingBodyAttachmentAnimationIds.isEmpty())

        // 2. Uncached body-attachment animation must NOT flag yet, but must be queued for async decode.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(uncachedAnimId),
            animationSources = listOf(uncachedBodyId),
        )
        val uncached = scene.activeExternalAoSources(selfId, peekAnimation = decodedCache::get)
        assertTrue(uncached.sources.isEmpty())
        assertEquals(setOf(uncachedAnimId), uncached.pendingBodyAttachmentAnimationIds)

        // 3. Body attachment with core posture joints flags BODY_ATTACHMENT alongside Bento hands.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(bentoAnimId, postureAnimId),
            animationSources = listOf(bentoHandsId, collarId),
        )
        val bodyConflict = scene.activeExternalAoSources(selfId, peekAnimation = decodedCache::get)
        assertEquals(1, bodyConflict.sources.size)
        assertEquals(ExternalAoConflictKind.BODY_ATTACHMENT, bodyConflict.primarySource?.kind)
        assertEquals(20L, bodyConflict.primarySource?.simObject?.localId)
    }

    @Test
    fun serverSideOverrideClassifiedForNullAndSelfSourcesExcludingBuiltInAndLocalAnims() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val serverOverrideNullSourceAnim = UUID.randomUUID()
        val serverOverrideSelfSourceAnim = UUID.randomUUID()
        val localClientAoAnim = UUID.randomUUID()
        val builtInStand = AvatarAnimations.STAND_ID
        val builtInTyping = AvatarAnimations.TYPE_ANIM_ID

        scene.putObject(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR))

        // Built-in and locally started animations must NOT be classified as server overrides.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(builtInStand, builtInTyping, localClientAoAnim),
            animationSources = listOf(Messages.NULL_UUID, selfId, selfId),
        )
        val clean = scene.activeExternalAoSources(
            avatarFullId = selfId,
            locallyStartedAnimations = setOf(localClientAoAnim),
        )
        assertTrue(clean.sources.isEmpty())

        // Non-built-in animation with NULL_UUID source -> SERVER_OVERRIDE.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(builtInStand, serverOverrideNullSourceAnim),
            animationSources = listOf(Messages.NULL_UUID, Messages.NULL_UUID),
        )
        val nullSourceResult = scene.activeExternalAoSources(selfId)
        assertEquals(ExternalAoConflictKind.SERVER_OVERRIDE, nullSourceResult.primarySource?.kind)
        assertEquals(serverOverrideNullSourceAnim, nullSourceResult.primarySource?.animationId)

        // Non-built-in animation with selfId source -> SERVER_OVERRIDE.
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(serverOverrideSelfSourceAnim),
            animationSources = listOf(selfId),
        )
        val selfSourceResult = scene.activeExternalAoSources(selfId)
        assertEquals(ExternalAoConflictKind.SERVER_OVERRIDE, selfSourceResult.primarySource?.kind)
        assertEquals(serverOverrideSelfSourceAnim, selfSourceResult.primarySource?.animationId)
    }

    @Test
    fun inWorldFurnitureRemainsWorldSourceAndNotExternalAo() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val chairId = UUID.randomUUID()
        val sitAnimId = UUID.randomUUID()

        scene.putObject(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putObject(SimObject(localId = 50L, fullId = chairId, parentId = 0L, position = Vec3(10f, 10f, 20f)))
        scene.applyAvatarAnimation(
            avatarId = selfId,
            animations = listOf(sitAnimId),
            animationSources = listOf(chairId),
        )

        val external = scene.activeExternalAoSources(selfId)
        assertTrue(external.sources.isEmpty())
        assertEquals(1, scene.activeWorldAnimationSources(selfId).size)
    }

    @Test
    fun localAnimationTrackerSurvivesStopRoundTripAndPrunesOnSimulatorConfirmation() {
        val tracker = LocalAnimationTracker()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()

        tracker.recordUpdate(animA, start = true)
        assertTrue(animA in tracker.snapshot())

        // Simulator confirms animA is playing.
        tracker.reconcileSimulatorAnimations(setOf(animA))
        assertTrue(animA in tracker.snapshot())

        // Client stops animA; must stay tracked while still reported by simulator.
        tracker.recordUpdate(animA, start = false)
        assertTrue(animA in tracker.snapshot())
        tracker.reconcileSimulatorAnimations(setOf(animA))
        assertTrue(animA in tracker.snapshot())

        // Simulator stops reporting animA -> pruned cleanly.
        tracker.reconcileSimulatorAnimations(emptySet())
        assertFalse(animA in tracker.snapshot())

        // One-shot animation confirmed then finished naturally on simulator -> pruned.
        tracker.recordUpdate(animB, start = true)
        tracker.reconcileSimulatorAnimations(setOf(animB))
        assertTrue(animB in tracker.snapshot())
        tracker.reconcileSimulatorAnimations(emptySet())
        assertFalse(animB in tracker.snapshot())
    }

    @Test
    fun clientAoControllerYieldsToBodyAndServerConflictsAndResumesWhenCleared() {
        val controller = ClientAoController()
        val standId = UUID.randomUUID()
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(AoAnimEntry(UUID.randomUUID(), standId, "Stand 1"))),
            yieldToHudAo = true,
        )
        val profile = AoProfile(enabled = true, activeSetId = "main", sets = listOf(set))
        val locomotion = AoLocomotionState()

        val (startUpdates, startState) = controller.evaluate(profile, locomotion, nowMs = 1_000L)
        assertEquals(listOf(standId to true), startUpdates)
        assertNull(startState.externalAoConflictKind)
        assertFalse(startState.yieldedToHudAo)

        // Server-side override triggers yield and stops Client AO stand.
        val (yieldUpdates, yieldState) = controller.evaluate(
            profile = profile,
            locomotion = locomotion,
            nowMs = 2_000L,
            hudAoConflictDetected = true,
            externalAoConflictKind = ExternalAoConflictKind.SERVER_OVERRIDE,
        )
        assertEquals(listOf(standId to false), yieldUpdates)
        assertTrue(yieldState.yieldedToHudAo)
        assertTrue(yieldState.yieldedToExternalAo)
        assertEquals(ExternalAoConflictKind.SERVER_OVERRIDE, yieldState.externalAoConflictKind)
        assertNull(yieldState.playingAssetId)

        // Clearing conflict resumes Client AO automatically.
        val (resumeUpdates, resumeState) = controller.evaluate(
            profile = profile,
            locomotion = locomotion,
            nowMs = 3_000L,
            hudAoConflictDetected = false,
            externalAoConflictKind = null,
        )
        assertEquals(listOf(standId to true), resumeUpdates)
        assertFalse(resumeState.yieldedToHudAo)
        assertNull(resumeState.externalAoConflictKind)
        assertEquals(standId, resumeState.playingAssetId)

        // When yieldToHudAo is disabled, BODY_ATTACHMENT conflict is surfaced without stopping playback.
        val noYieldProfile = profile.copy(sets = listOf(set.copy(yieldToHudAo = false)))
        val (noYieldUpdates, noYieldState) = controller.evaluate(
            profile = noYieldProfile,
            locomotion = locomotion,
            nowMs = 4_000L,
            hudAoConflictDetected = true,
            hudAoConflictSourceName = "Collar AO",
            externalAoConflictKind = ExternalAoConflictKind.BODY_ATTACHMENT,
        )
        assertTrue(noYieldUpdates.isEmpty())
        assertFalse(noYieldState.yieldedToHudAo)
        assertTrue(noYieldState.externalAoConflictDetected)
        assertEquals(ExternalAoConflictKind.BODY_ATTACHMENT, noYieldState.externalAoConflictKind)
        assertEquals("Collar AO", noYieldState.hudAoConflictSourceName)
        assertEquals(standId, noYieldState.playingAssetId)
    }
}
