package app.linkpoint.core

import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AnimConstraints
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimationPlayer
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BlendedPose
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

/**
 * Verifies the priority-bucketed animation player, `AnimSequenceID` wire-to-player pipeline,
 * deferred download start timers, smoothed IK reachability weights, and `GROUND_TARGET_VOLUME`
 * constraint resolution.
 */
class AnimationPriorityPipelineTest {

    private fun singleJointAnim(
        basePriority: Int,
        jointName: String = "mHead",
        jointPriority: Int = basePriority,
        rot: Quat,
        duration: Float = 1f,
        loop: Boolean = true,
        easeIn: Float = 0f,
        easeOut: Float = 0f,
    ): KeyframeAnim = KeyframeAnim(
        version = 1,
        subVersion = 0,
        basePriority = basePriority,
        duration = duration,
        emoteName = "",
        loopInPoint = 0f,
        loopOutPoint = duration,
        loop = loop,
        easeInDuration = easeIn,
        easeOutDuration = easeOut,
        handPose = 0,
        joints = listOf(
            KeyframeAnim.JointTrack(
                name = jointName,
                priority = jointPriority,
                rotations = listOf(KeyframeAnim.RotKey(0f, rot)),
                positions = emptyList(),
            ),
        ),
    )

    @Test
    fun easingHighPriorityTrackBlendsDirectlyWithLowerPriorityTrackWithZeroBaseBleed() {
        val pri4Id = UUID.randomUUID()
        val pri3Id = UUID.randomUUID()

        // Priority-4 targets +90 deg about Z; priority-3 targets -90 deg about Z.
        // A 50/50 blend between them is identity (0 deg), whereas baseRotations is 180 deg about X
        // so any bleed from baseRotations shows up immediately in the X component.
        val rotPos90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val rotNeg90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (-Math.PI / 2.0).toFloat())
        val base180X = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), Math.PI.toFloat())

        val pri4Anim = singleJointAnim(basePriority = 4, rot = rotPos90Z, easeIn = 1f)
        val pri3Anim = singleJointAnim(basePriority = 3, rot = rotNeg90Z, easeIn = 0f)

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(pri4Id to 10, pri3Id to 5), nowSec = 0f)

        // At t = 0.5s: pri4 is at 50% ease-in, pri3 is at 100% weight.
        // Expected: 50% pri4 + 50% pri3 = Quat.IDENTITY, 0% baseRotations.
        val pose = player.evaluate(
            nowSec = 0.5f,
            baseRotations = mapOf("mHead" to base180X),
        ) { id ->
            when (id) {
                pri4Id -> pri4Anim
                pri3Id -> pri3Anim
                else -> null
            }
        }
        val headRot = pose.rotations["mHead"]
        assertNotNull(headRot)
        assertEquals("Base pose X component must not bleed when track weight sums to 1.0", 0f, abs(headRot!!.x), 1e-4f)
        assertEquals(0f, abs(headRot.y), 1e-4f)
        assertEquals("50% +90Z and 50% -90Z must cancel to 0Z", 0f, abs(headRot.z), 1e-4f)
        assertEquals(1f, abs(headRot.w), 1e-4f)
    }

    @Test
    fun equalPriorityTracksResolveInFavorOfHigherAnimSequenceId() {
        val olderId = UUID.randomUUID()
        val newerId = UUID.randomUUID()
        val olderRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val newerRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())

        val olderAnim = singleJointAnim(basePriority = 4, rot = olderRot)
        val newerAnim = singleJointAnim(basePriority = 4, rot = newerRot)

        // Intentionally pass newerId first in the list to prove ordering uses sequenceId, not list order.
        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(newerId to 42, olderId to 7), nowSec = 0f)
        val pose = player.evaluate(nowSec = 0.25f) { id ->
            when (id) {
                olderId -> olderAnim
                newerId -> newerAnim
                else -> null
            }
        }
        val headRot = pose.rotations["mHead"]
        assertNotNull(headRot)
        assertEquals("Higher AnimSequenceID track must win on equal priority", newerRot.x, headRot!!.x, 1e-4f)
        assertEquals(newerRot.z, headRot.z, 1e-4f)
    }

    @Test
    fun wireDecoderAndSceneStorePreserveAnimSequenceIdsAndResetTimerOnAdvance() {
        val avatarId = UUID.randomUUID()
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()

        val w = WireWriter()
            .uuid(avatarId)
            .u8(2)
            .uuid(animA).s32(11)
            .uuid(animB).s32(25)
            .u8(0)
            .u8(0)
        val parsed = Messages.parse(Msg.AvatarAnimation, w.toByteArray()) as Incoming.AvatarAnimation
        assertEquals(listOf(animA to 11, animB to 25), parsed.animationSequences)

        val store = SceneStore()
        store.applyAvatarAnimation(parsed.avatarId, parsed.animations, parsed.animationSources, parsed.animationSequences)
        val st1 = store.avatarAppearance(avatarId)!!
        assertEquals(listOf(animA, animB), st1.animations)
        assertEquals(listOf(animA to 11, animB to 25), st1.animationSequences)
        val rev1 = st1.revision

        // Re-triggering the same UUIDs with a higher sequenceId must update state and bump revision.
        store.applyAvatarAnimation(avatarId, listOf(animA, animB), emptyList(), listOf(animA to 30, animB to 25))
        val st2 = store.avatarAppearance(avatarId)!!
        assertEquals(listOf(animA to 30, animB to 25), st2.animationSequences)
        assertTrue("Advancing AnimSequenceID must bump appearance revision", st2.revision > rev1)

        // Advancing sequenceId for an active non-looping track resets its playback timer.
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat()),
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0f,
        )
        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(animA to 1), nowSec = 0f)
        assertNotNull(player.evaluate(nowSec = 0.2f) { gesture }.rotations["mHead"])
        // Advance past duration -> expires.
        assertFalse(player.evaluate(nowSec = 0.6f) { gesture }.hasActiveKeyframeTracks)

        // Re-trigger with higher sequenceId at t = 1.0s -> plays again from t = 0.
        player.syncActiveSequenced(listOf(animA to 2), nowSec = 1.0f)
        val replayed = player.evaluate(nowSec = 1.25f) { gesture }
        assertTrue("Re-triggered track with higher sequenceId must play again", replayed.hasActiveKeyframeTracks)
    }

    @Test
    fun lowerPerJointPriorityYieldsToHigherPriorityLayerWhileNegativeFallsBackToBasePriority() {
        val standId = UUID.randomUUID()
        val bentoId = UUID.randomUUID()

        val standHeadRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val standTorsoRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (Math.PI / 2.0).toFloat())
        val bentoHeadRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())
        val bentoTorsoRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (-Math.PI / 2.0).toFloat())

        // Priority-4 stand clip authors mHead at priority 2 (should yield to pri-3 Bento layer)
        // and mTorso at priority -1 (should fall back to basePriority 4 and beat pri-3 Bento layer).
        val standAnim = KeyframeAnim(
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
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 2,
                    rotations = listOf(KeyframeAnim.RotKey(0f, standHeadRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = -1,
                    rotations = listOf(KeyframeAnim.RotKey(0f, standTorsoRot)),
                    positions = emptyList(),
                ),
            ),
        )
        val bentoAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 3,
            duration = 1f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 3,
                    rotations = listOf(KeyframeAnim.RotKey(0f, bentoHeadRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = 3,
                    rotations = listOf(KeyframeAnim.RotKey(0f, bentoTorsoRot)),
                    positions = emptyList(),
                ),
            ),
        )

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(standId to 1, bentoId to 2), nowSec = 0f)
        val pose = player.evaluate(nowSec = 0.1f) { id ->
            when (id) {
                standId -> standAnim
                bentoId -> bentoAnim
                else -> null
            }
        }

        val headRot = pose.rotations["mHead"]!!
        assertEquals("Priority-2 joint in pri-4 clip must yield to pri-3 layer", bentoHeadRot.x, headRot.x, 1e-4f)
        assertEquals(bentoHeadRot.z, headRot.z, 1e-4f)

        val torsoRot = pose.rotations["mTorso"]!!
        assertEquals("Negative joint priority must fall back to basePriority 4", standTorsoRot.y, torsoRot.y, 1e-4f)
        assertEquals(standTorsoRot.z, torsoRot.z, 1e-4f)
    }

    @Test
    fun shortNonLoopingClipStartsTimerWhenAssetResolvesInsteadOfExpiringImmediately() {
        val gestureId = UUID.randomUUID()
        val rot0 = Quat.IDENTITY
        val rotEnd = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val shortClip = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 0.5f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 0.5f,
            loop = false,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, rot0),
                        KeyframeAnim.RotKey(0.5f, rotEnd),
                    ),
                    positions = emptyList(),
                ),
            ),
        )

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 0f)

        // Simulate 2.0 seconds of download delay while resolve() returns null.
        assertFalse(player.evaluate(nowSec = 0.5f) { null }.hasActiveKeyframeTracks)
        assertFalse(player.evaluate(nowSec = 1.5f) { null }.hasActiveKeyframeTracks)

        // Asset finishes decoding at t = 2.0s: plays from clip t = 0.0 to t = 0.5.
        val atStart = player.evaluate(nowSec = 2.0f) { shortClip }
        assertTrue("Clip must play at t = 2.0s (clip t = 0.0)", atStart.hasActiveKeyframeTracks)
        assertEquals(0f, atStart.rotations["mHead"]!!.z, 1e-4f)

        val atMid = player.evaluate(nowSec = 2.25f) { shortClip }
        assertTrue("Clip must be active at t = 2.25s (clip t = 0.25)", atMid.hasActiveKeyframeTracks)
        val expectedMidZ = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 4.0).toFloat()).z
        assertEquals(expectedMidZ, atMid.rotations["mHead"]!!.z, 1e-3f)

        // At t = 2.55s (clip elapsed 0.55s >= 0.5s, easeOut = 0): clip finishes cleanly.
        val afterEnd = player.evaluate(nowSec = 2.55f) { shortClip }
        assertFalse("Clip must expire after playing its full 0.5s duration", afterEnd.hasActiveKeyframeTracks)
    }

    @Test
    fun applyInPlaceRampsReachabilityWeightSmoothlyAcrossFrames() {
        val ws = AvatarPoseWorkspace()
        val unconstrained = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
        )
        val unconstrainedHand = unconstrained.jointPosition("L_HAND")

        val reachableConstraint = KeyframeAnim.AnimConstraint(
            chainLength = 2,
            constraintType = AnimConstraints.CONSTRAINT_TYPE_POINT,
            sourceVolume = "L_HAND",
            sourceOffset = Vec3.ZERO,
            targetVolume = "CHEST",
            targetOffset = Vec3.ZERO,
            targetDir = Vec3.ZERO,
            easeInStart = 0f,
            easeInStop = 0f,
            easeOutStart = 9f,
            easeOutStop = 10f,
        )
        val unreachableConstraint = reachableConstraint.copy(targetOffset = Vec3(0f, 8f, 0f))

        // Frame 1: reachable -> full reach weight (1.0), hand moves noticeably from unconstrained pose.
        val frame1Pose = AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                constraints = listOf(AnimConstraints.ConstraintApplication(reachableConstraint, 5f)),
            ),
        )
        val dist1 = (frame1Pose.jointPosition("L_HAND") - unconstrainedHand).length()
        assertTrue("Reachable frame 1 must displace L_HAND", dist1 > 0.05f)

        // Frame 2: target jumps outside reach -> smoothed reachability decays to 0.9 instead of snapping to 0.
        AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                constraints = listOf(AnimConstraints.ConstraintApplication(unreachableConstraint, 5f)),
            ),
        )
        assertEquals(1, ws.constraintStateCount)
        val wAfter1Unreachable = ws.constraintReachWeights[0]
        assertEquals(0.9f, wAfter1Unreachable, 1e-4f)

        // Frame 3: still unreachable -> decays smoothly to 0.81.
        AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                constraints = listOf(AnimConstraints.ConstraintApplication(unreachableConstraint, 5f)),
            ),
        )
        val wAfter2Unreachable = ws.constraintReachWeights[0]
        assertEquals(0.81f, wAfter2Unreachable, 1e-4f)
        assertTrue(wAfter2Unreachable < wAfter1Unreachable && wAfter2Unreachable > 0f)

        // Frame 4: returns inside reach -> ramps smoothly back toward 1.0 (0.81 + 0.3 * 0.19 = 0.867).
        AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                constraints = listOf(AnimConstraints.ConstraintApplication(reachableConstraint, 5f)),
            ),
        )
        val wBackInReach = ws.constraintReachWeights[0]
        assertEquals(0.867f, wBackInReach, 1e-3f)
        assertTrue(wBackInReach > wAfter2Unreachable && wBackInReach < 1f)
    }

    @Test
    fun applyInPlaceSolvesGroundTargetVolumeUsingCollisionPlane() {
        val avatarWorldPos = Vec3(128f, 128f, 25f)
        // Ground plane at world Z = 24.4m -> local Z = -0.6m (raised 0.3m above default -0.9m sole Z
        // so the standing foot must bend upward onto the ground plane).
        val collisionPlane = Vec4(0f, 0f, 1f, -24.4f)
        val groundConstraint = KeyframeAnim.AnimConstraint(
            chainLength = 2,
            constraintType = AnimConstraints.CONSTRAINT_TYPE_POINT,
            sourceVolume = "L_FOOT",
            sourceOffset = Vec3.ZERO,
            targetVolume = AnimConstraints.GROUND_TARGET_VOLUME,
            targetOffset = Vec3.ZERO,
            targetDir = Vec3.ZERO,
            easeInStart = 0f,
            easeInStop = 0f,
            easeOutStart = 9f,
            easeOutStop = 10f,
        )

        val withoutConstraint = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            collisionPlane = collisionPlane,
            avatarWorldPos = avatarWorldPos,
        )
        // With a ground plane at local Z = -0.6m, resolveGroundedSoleZ raises the whole rig so soles
        // are near -0.6m. Lift the left knee slightly via blendedPose (bending the shin back under
        // the hip so the vertical ground projection stays within true leg reach) so L_FOOT starts
        // above the plane, then verify GROUND_TARGET_VOLUME pulls L_FOOT back down closer to z=-0.6m.
        val raisedLegRot = mapOf(
            "mHipLeft" to Quat.fromAxisAngle(Vec3(0f, 1f, 0f), -0.35f),
            "mKneeLeft" to Quat.fromAxisAngle(Vec3(0f, 1f, 0f), 0.7f),
        )
        val raisedWithoutGround = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(rotations = raisedLegRot),
            collisionPlane = collisionPlane,
            avatarWorldPos = avatarWorldPos,
            pelvisOffsetZ = -0.08f,
        )
        val raisedWithGround = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                rotations = raisedLegRot,
                constraints = listOf(AnimConstraints.ConstraintApplication(groundConstraint, 5f)),
            ),
            collisionPlane = collisionPlane,
            avatarWorldPos = avatarWorldPos,
            pelvisOffsetZ = -0.08f,
        )
        val localGroundZ = -0.6f
        val distBefore = abs(raisedWithoutGround.jointPosition("L_FOOT").z - localGroundZ)
        val distAfter = abs(raisedWithGround.jointPosition("L_FOOT").z - localGroundZ)
        assertTrue(
            "GROUND_TARGET_VOLUME should move L_FOOT closer to ground plane z=$localGroundZ: before=$distBefore, after=$distAfter",
            distAfter < distBefore,
        )

        // Without collisionPlane, GROUND_TARGET_VOLUME is skipped and pose is unchanged.
        val noPlaneBaseline = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(rotations = raisedLegRot),
        )
        val noPlaneWithGround = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(
                rotations = raisedLegRot,
                constraints = listOf(AnimConstraints.ConstraintApplication(groundConstraint, 5f)),
            ),
        )
        assertEquals(noPlaneBaseline.jointPosition("L_FOOT"), noPlaneWithGround.jointPosition("L_FOOT"))
        assertNotNull(withoutConstraint.jointPosition("L_FOOT"))
    }

    @Test
    fun groundConstraintOnSlopedPlaneIsInvariantUnder90And180DegreeAvatarYaw() {
        val avatarWorldPos = Vec3(128f, 128f, 25f)
        val groundOrigin = Vec3(avatarWorldPos.x, avatarWorldPos.y, avatarWorldPos.z - 0.6f)
        // 30-degree slope rising along world +X (unit normal = (-sin 30°, 0, cos 30°)).
        val baseNormal = Vec3(-0.5f, 0f, kotlin.math.sqrt(0.75f))

        fun planeFor(worldNormal: Vec3): Vec4 {
            val d = -worldNormal.dot(groundOrigin)
            return Vec4(worldNormal.x, worldNormal.y, worldNormal.z, d)
        }

        // Stride/lift left leg forward (+X) so L_FOOT has significant local X/Y offset from origin.
        val raisedLegRot = mapOf(
            "mHipLeft" to Quat.fromAxisAngle(Vec3(0f, 1f, 0f), -0.6f),
            "mKneeLeft" to Quat.fromAxisAngle(Vec3(0f, 1f, 0f), 0.6f),
        )

        val rot0 = Quat.IDENTITY
        val rot90 = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val rot180 = Quat.aroundZ(Math.PI.toFloat())
        val plane0 = planeFor(baseNormal)
        val plane90 = planeFor(rot90.rotate(baseNormal))
        val plane180 = planeFor(rot180.rotate(baseNormal))

        for (constraintType in intArrayOf(AnimConstraints.CONSTRAINT_TYPE_POINT, AnimConstraints.CONSTRAINT_TYPE_PLANE)) {
            val groundConstraint = KeyframeAnim.AnimConstraint(
                chainLength = 2,
                constraintType = constraintType,
                sourceVolume = "L_FOOT",
                sourceOffset = Vec3.ZERO,
                targetVolume = AnimConstraints.GROUND_TARGET_VOLUME,
                targetOffset = Vec3.ZERO,
                targetDir = Vec3.ZERO,
                easeInStart = 0f,
                easeInStop = 0f,
                easeOutStart = 9f,
                easeOutStop = 10f,
            )
            val blended = BlendedPose(
                rotations = raisedLegRot,
                constraints = listOf(AnimConstraints.ConstraintApplication(groundConstraint, 5f)),
            )

            val pose0 = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                blendedPose = blended,
                collisionPlane = plane0,
                avatarWorldPos = avatarWorldPos,
                avatarWorldRot = rot0,
            )
            val pose90 = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                blendedPose = blended,
                collisionPlane = plane90,
                avatarWorldPos = avatarWorldPos,
                avatarWorldRot = rot90,
            )
            val pose180 = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                blendedPose = blended,
                collisionPlane = plane180,
                avatarWorldPos = avatarWorldPos,
                avatarWorldRot = rot180,
            )
            val unrotated180 = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                blendedPose = blended,
                collisionPlane = plane180,
                avatarWorldPos = avatarWorldPos,
                avatarWorldRot = null,
            )

            val foot0 = pose0.jointPosition("L_FOOT")
            val foot90 = pose90.jointPosition("L_FOOT")
            val foot180 = pose180.jointPosition("L_FOOT")
            val footUnrotated180 = unrotated180.jointPosition("L_FOOT")

            assertEquals("type=$constraintType 90° yaw L_FOOT.x must match 0°", foot0.x, foot90.x, 1e-4f)
            assertEquals("type=$constraintType 90° yaw L_FOOT.y must match 0°", foot0.y, foot90.y, 1e-4f)
            assertEquals("type=$constraintType 90° yaw L_FOOT.z must match 0°", foot0.z, foot90.z, 1e-4f)

            assertEquals("type=$constraintType 180° yaw L_FOOT.x must match 0°", foot0.x, foot180.x, 1e-4f)
            assertEquals("type=$constraintType 180° yaw L_FOOT.y must match 0°", foot0.y, foot180.y, 1e-4f)
            assertEquals("type=$constraintType 180° yaw L_FOOT.z must match 0°", foot0.z, foot180.z, 1e-4f)

            val unrotatedError = (footUnrotated180 - foot0).length()
            assertTrue(
                "type=$constraintType omitting avatarWorldRot on 180° rotated slope should diverge (err=$unrotatedError)",
                unrotatedError > 0.05f,
            )
        }

        // Also verify AnimConstraints.apply directly rotates the ground normal into avatar space.
        val chainConstraint = KeyframeAnim.AnimConstraint(
            chainLength = 0,
            constraintType = AnimConstraints.CONSTRAINT_TYPE_POINT,
            sourceVolume = "L_FOOT",
            sourceOffset = Vec3.ZERO,
            targetVolume = AnimConstraints.GROUND_TARGET_VOLUME,
            targetOffset = Vec3.ZERO,
            targetDir = Vec3.ZERO,
            easeInStart = 0f,
            easeInStop = 0f,
            easeOutStart = 9f,
            easeOutStop = 10f,
        )
        val ws = AvatarPoseWorkspace()
        val _ = AvatarRig.computePoseInto(
            workspace = ws,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = BlendedPose(rotations = raisedLegRot),
            collisionPlane = plane0,
            avatarWorldPos = avatarWorldPos,
            avatarWorldRot = rot0,
        )
        val localOffsets = Array(AvatarRig.JOINTS.size) { i ->
            Vec3(ws.localOffsets[i * 3], ws.localOffsets[i * 3 + 1], ws.localOffsets[i * 3 + 2])
        }
        val worldPositions = Array(AvatarRig.JOINTS.size) { i ->
            Vec3(ws.worldPos[i * 3], ws.worldPos[i * 3 + 1], ws.worldPos[i * 3 + 2])
        }
        val worldRotations = Array(AvatarRig.JOINTS.size) { i ->
            Quat(ws.worldRot[i * 4], ws.worldRot[i * 4 + 1], ws.worldRot[i * 4 + 2], ws.worldRot[i * 4 + 3])
        }
        val appList = listOf(AnimConstraints.ConstraintApplication(chainConstraint, 5f))
        val solved0 = AnimConstraints.apply(
            joints = AvatarRig.JOINTS,
            localOffsets = localOffsets,
            localRotations = raisedLegRot,
            worldPositions = worldPositions,
            worldRotations = worldRotations,
            applications = appList,
            collisionPlane = plane0,
            avatarWorldPos = avatarWorldPos,
            avatarWorldRot = rot0,
        ) { _, _ -> worldPositions to worldRotations }
        val solved90 = AnimConstraints.apply(
            joints = AvatarRig.JOINTS,
            localOffsets = localOffsets,
            localRotations = raisedLegRot,
            worldPositions = worldPositions,
            worldRotations = worldRotations,
            applications = appList,
            collisionPlane = plane90,
            avatarWorldPos = avatarWorldPos,
            avatarWorldRot = rot90,
        ) { _, _ -> worldPositions to worldRotations }
        val solved180 = AnimConstraints.apply(
            joints = AvatarRig.JOINTS,
            localOffsets = localOffsets,
            localRotations = raisedLegRot,
            worldPositions = worldPositions,
            worldRotations = worldRotations,
            applications = appList,
            collisionPlane = plane180,
            avatarWorldPos = avatarWorldPos,
            avatarWorldRot = rot180,
        ) { _, _ -> worldPositions to worldRotations }

        val delta0 = solved0.positions.getValue("L_FOOT")
        val delta90 = solved90.positions.getValue("L_FOOT")
        val delta180 = solved180.positions.getValue("L_FOOT")
        assertEquals(delta0.x, delta90.x, 1e-4f)
        assertEquals(delta0.y, delta90.y, 1e-4f)
        assertEquals(delta0.z, delta90.z, 1e-4f)
        assertEquals(delta0.x, delta180.x, 1e-4f)
        assertEquals(delta0.y, delta180.y, 1e-4f)
        assertEquals(delta0.z, delta180.z, 1e-4f)
    }

    @Test
    fun completedNonLoopingTrackDoesNotRestartOnRepeatedSyncActiveSequencedAndReplaysOnHigherSequenceId() {
        val gestureId = UUID.randomUUID()
        val rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = rot,
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0.2f,
        )

        val player = AnimationPlayer()
        var resolveCalls = 0
        val resolve: (UUID) -> KeyframeAnim? = {
            resolveCalls++
            gesture
        }

        // Start playback at t = 0.0.
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 0f)
        assertTrue(player.hasTracks())
        assertEquals(setOf(gestureId), player.trackIds())
        assertTrue(player.evaluate(nowSec = 0.25f, resolve = resolve).hasActiveKeyframeTracks)

        // Advance past duration + easeOut (0.5 + 0.2 = 0.7) -> completes cleanly.
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 0.8f)
        val afterDone = player.evaluate(nowSec = 0.8f, resolve = resolve)
        assertFalse("Completed non-looping clip must not contribute after ease-out", afterDone.hasActiveKeyframeTracks)
        assertFalse("hasTracks must exclude completed tracks", player.hasTracks())
        assertTrue("trackIds must exclude completed tracks", player.trackIds().isEmpty())

        // Repeated per-frame sync with the same (UUID, sequenceId) must NOT restart the track
        // and must NOT even invoke resolve() for the completed track.
        val resolveBefore = resolveCalls
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 1.0f)
        assertFalse(player.hasTracks())
        assertTrue(player.trackIds().isEmpty())
        assertFalse(player.evaluate(nowSec = 1.0f, resolve = resolve).hasActiveKeyframeTracks)
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 1.2f)
        assertFalse(player.evaluate(nowSec = 1.2f, resolve = resolve).hasActiveKeyframeTracks)
        assertEquals("Completed tracks must be skipped before resolve()", resolveBefore, resolveCalls)

        // Advancing sequenceId (including via duplicate UUID in one sync call) replays from t = 0.
        player.syncActiveSequenced(listOf(gestureId to 1, gestureId to 2), nowSec = 2.0f)
        assertTrue(player.hasTracks())
        assertEquals(setOf(gestureId), player.trackIds())
        val replayed = player.evaluate(nowSec = 2.2f, resolve = resolve)
        assertTrue("Higher sequenceId must replay completed non-looping track", replayed.hasActiveKeyframeTracks)
    }

    @Test
    fun completedNonLoopingTrackDoesNotRestartOnRepeatedSyncActiveAndReplaysAfterRemovalAndReAdd() {
        val gestureId = UUID.randomUUID()
        val rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = rot,
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0f,
        )

        // Zero-ease-out clip transitions to completed on the same frame autoStopped triggers.
        val player = AnimationPlayer()
        player.syncActive(listOf(gestureId), nowSec = 0f)
        assertTrue(player.evaluate(nowSec = 0.25f) { gesture }.hasActiveKeyframeTracks)

        player.syncActive(listOf(gestureId), nowSec = 0.55f)
        assertFalse(player.evaluate(nowSec = 0.55f) { gesture }.hasActiveKeyframeTracks)
        assertFalse(player.hasTracks())
        assertTrue(player.trackIds().isEmpty())

        // Repeated syncActive with the same UUID must keep it completed.
        player.syncActive(listOf(gestureId), nowSec = 0.8f)
        assertFalse(player.hasTracks())
        assertFalse(player.evaluate(nowSec = 0.8f) { gesture }.hasActiveKeyframeTracks)

        // Simulator removes the UUID -> completed track is pruned.
        player.syncActive(emptyList(), nowSec = 1.0f)
        assertFalse(player.hasTracks())

        // Simulator re-adds the UUID -> replays cleanly from t = 0.
        player.syncActive(listOf(gestureId), nowSec = 1.1f)
        assertTrue(player.hasTracks())
        assertEquals(setOf(gestureId), player.trackIds())
        assertTrue(player.evaluate(nowSec = 1.25f) { gesture }.hasActiveKeyframeTracks)
    }

    @Test
    fun completedNonLoopingTrackReplaysAfterRemovalAndReAddWithSameSequenceId() {
        val gestureId = UUID.randomUUID()
        val rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = rot,
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0f,
        )

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(gestureId to 7), nowSec = 0f)
        assertTrue(player.evaluate(nowSec = 0.2f) { gesture }.hasActiveKeyframeTracks)
        assertFalse(player.evaluate(nowSec = 0.6f) { gesture }.hasActiveKeyframeTracks)
        assertFalse(player.hasTracks())

        // Simulator drops UUID, then later re-adds it with the same sequenceId.
        player.syncActiveSequenced(emptyList(), nowSec = 0.7f)
        player.syncActiveSequenced(listOf(gestureId to 7), nowSec = 1.0f)
        assertTrue(player.hasTracks())
        assertTrue(player.evaluate(nowSec = 1.2f) { gesture }.hasActiveKeyframeTracks)
    }

    @Test
    fun midEaseOutNonLoopingSyncDoesNotResetStopTimeAndRemovalDuringAutoEaseOutDeletesOnFinish() {
        val gestureId = UUID.randomUUID()
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = rot90Z,
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0.4f,
        )

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 0f)
        assertTrue(player.evaluate(nowSec = 0.2f) { gesture }.hasActiveKeyframeTracks)

        // At t = 0.6s: elapsed = 0.6 >= 0.5 -> autoStopped = true, stopTimeSec = 0.5, sinceStop = 0.1,
        // easeOutW = 1 - 0.1 / 0.4 = 0.75.
        val poseAt06 = player.evaluate(nowSec = 0.6f) { gesture }
        assertTrue(poseAt06.hasActiveKeyframeTracks)
        val expected06 = KeyframeAnim.slerpQuat(Quat.IDENTITY, rot90Z, 0.75f)
        assertEquals(expected06.z, poseAt06.rotations["mHead"]!!.z, 1e-4f)

        // Resyncing the same (UUID, sequenceId) mid-ease-out must NOT clear stopTimeSec.
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 0.7f)
        val poseAt07 = player.evaluate(nowSec = 0.7f) { gesture }
        assertTrue(poseAt07.hasActiveKeyframeTracks)
        // sinceStop = 0.2, easeOutW = 0.5.
        val expected07 = KeyframeAnim.slerpQuat(Quat.IDENTITY, rot90Z, 0.5f)
        assertEquals(
            "Mid-ease-out sync must preserve auto-stop ease-out weight",
            expected07.z,
            poseAt07.rotations["mHead"]!!.z,
            1e-4f,
        )

        // Simulator removes the track during auto-ease-out -> track finishes easing out then deletes.
        player.syncActiveSequenced(emptyList(), nowSec = 0.8f)
        val poseAt08 = player.evaluate(nowSec = 0.8f) { gesture }
        assertTrue(poseAt08.hasActiveKeyframeTracks)
        val expected08 = KeyframeAnim.slerpQuat(Quat.IDENTITY, rot90Z, 0.25f)
        assertEquals(expected08.z, poseAt08.rotations["mHead"]!!.z, 1e-4f)

        // Ease-out finishes at t = 0.95s -> track is deleted (not retained as completed).
        assertFalse(player.evaluate(nowSec = 0.95f) { gesture }.hasActiveKeyframeTracks)
        assertFalse(player.hasTracks())

        // Re-adding with the same sequenceId replays immediately because it was deleted on ease-out finish.
        player.syncActiveSequenced(listOf(gestureId to 1), nowSec = 1.0f)
        assertTrue(player.evaluate(nowSec = 1.2f) { gesture }.hasActiveKeyframeTracks)
    }

    @Test
    fun evaluateAndEvaluateIntoMaintainParityAcrossNonLoopingCompletionAndReplay() {
        val gestureId = UUID.randomUUID()
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val gesture = singleJointAnim(
            basePriority = 4,
            rot = rot90Z,
            duration = 0.5f,
            loop = false,
            easeIn = 0.1f,
            easeOut = 0.2f,
        )
        val resolve: (UUID) -> KeyframeAnim? = { if (it == gestureId) gesture else null }

        val legacyPlayer = AnimationPlayer()
        val flatPlayer = AnimationPlayer()
        val workspace = AvatarPoseWorkspace()
        val headIdx = AvatarRig.JOINTS.indexOfFirst { it.name == "mHead" }

        fun stepAndVerify(label: String, anims: List<Pair<UUID, Int>>, nowSec: Float) {
            legacyPlayer.syncActiveSequenced(anims, nowSec)
            flatPlayer.syncActiveSequenced(anims, nowSec)
            assertEquals("$label: hasTracks", legacyPlayer.hasTracks(), flatPlayer.hasTracks())
            assertEquals("$label: trackIds", legacyPlayer.trackIds(), flatPlayer.trackIds())

            AvatarRig.writeProceduralLocalRotationsInto(workspace, AvatarMotionPose.STAND, nowSec)
            val procedural = HashMap<String, Quat>(AvatarRig.JOINTS.size).apply {
                for (i in AvatarRig.JOINTS.indices) {
                    val i4 = i * 4
                    put(
                        AvatarRig.JOINTS[i].name,
                        Quat(
                            workspace.localRot[i4],
                            workspace.localRot[i4 + 1],
                            workspace.localRot[i4 + 2],
                            workspace.localRot[i4 + 3],
                        ),
                    )
                }
            }
            val blended = legacyPlayer.evaluate(nowSec, baseRotations = procedural, resolve = resolve)

            val applied = flatPlayer.evaluateInto(nowSec, workspace, resolve)

            assertEquals("$label: hasActiveKeyframeTracks", blended.hasActiveKeyframeTracks, applied)
            assertEquals("$label: post-eval hasTracks", legacyPlayer.hasTracks(), flatPlayer.hasTracks())
            assertEquals("$label: post-eval trackIds", legacyPlayer.trackIds(), flatPlayer.trackIds())

            val expectedHead = blended.rotations["mHead"] ?: procedural["mHead"] ?: Quat.IDENTITY
            val h4 = headIdx * 4
            val actualHead = Quat(
                workspace.localRot[h4],
                workspace.localRot[h4 + 1],
                workspace.localRot[h4 + 2],
                workspace.localRot[h4 + 3],
            )
            val dot = abs(
                expectedHead.x * actualHead.x +
                    expectedHead.y * actualHead.y +
                    expectedHead.z * actualHead.z +
                    expectedHead.w * actualHead.w,
            )
            assertEquals("$label: mHead quaternion parity", 1f, dot, 1e-4f)
        }

        val seq1 = listOf(gestureId to 1)
        val seq2 = listOf(gestureId to 2)
        stepAndVerify("active", seq1, 0.25f)
        stepAndVerify("auto-ease-out", seq1, 0.60f)
        stepAndVerify("completed-first-frame", seq1, 0.75f)
        stepAndVerify("completed-resync-same-seq", seq1, 1.00f)
        stepAndVerify("completed-resync-same-seq-2", seq1, 1.25f)
        stepAndVerify("replay-higher-seq", seq2, 1.50f)
        stepAndVerify("replay-active", seq2, 1.75f)
        stepAndVerify("replay-completed", seq2, 2.30f)
        stepAndVerify("removed-from-sync", emptyList(), 2.50f)
        stepAndVerify("readded-after-removal", seq2, 2.70f)
    }

    @Test
    fun synthesizedHandPoseAndEmoteNamePoseBentoJointsWithEvaluateAndEvaluateIntoParity() {
        val raw = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 2.0f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 2.0f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // HAND_POSE_FIST
            joints = emptyList(),
        )
        val decoded = AnimDecoder.decode(AnimDecoder.encode(raw))
        assertEquals("express_smile", decoded.emoteName)
        assertEquals(3, decoded.handPose)

        val clipId = UUID.randomUUID()
        val legacyPlayer = AnimationPlayer()
        val flatPlayer = AnimationPlayer()
        legacyPlayer.syncActiveSequenced(listOf(clipId to 1), nowSec = 0f)
        flatPlayer.syncActiveSequenced(listOf(clipId to 1), nowSec = 0f)

        val blended = legacyPlayer.evaluate(nowSec = 0.5f) { if (it == clipId) decoded else null }
        assertTrue("Synthesized handPose/emoteName must activate pose", blended.hasActiveKeyframeTracks)

        val handRot = blended.rotations["mHandIndex1Left"]
        assertNotNull("Fist handPose must pose mHandIndex1Left", handRot)
        assertTrue("mHandIndex1Left rotation must be non-identity", abs(handRot!!.w) < 0.999f)

        val rightHandRot = blended.rotations["mHandIndex1Right"]
        assertNotNull("Fist handPose must pose mHandIndex1Right", rightHandRot)
        assertTrue("mHandIndex1Right rotation must be non-identity", abs(rightHandRot!!.w) < 0.999f)

        val faceRot = blended.rotations["mFaceLipCornerLeft"]
        assertNotNull("express_smile must rotate mFaceLipCornerLeft", faceRot)
        assertTrue("mFaceLipCornerLeft rotation must be non-identity", abs(faceRot!!.w) < 0.9999f)

        val facePos = blended.positions["mFaceCheekUpperLeft"]
        assertNotNull("express_smile must offset mFaceCheekUpperLeft", facePos)
        assertTrue("mFaceCheekUpperLeft offset must be non-zero", abs(facePos!!.z) > 1e-4f)

        val workspace = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
        val applied = flatPlayer.evaluateInto(0.5f, workspace) { if (it == clipId) decoded else null }
        assertTrue("evaluateInto must report applied=true for synthesized poses", applied)

        // Verify parity between evaluate and evaluateInto across all synthesized rotations and positions.
        for ((jointName, expectedQ) in blended.rotations) {
            val jIdx = AvatarRig.JOINT_INDEX.getValue(jointName)
            val j4 = jIdx * 4
            val dot = abs(
                expectedQ.x * workspace.localRot[j4] +
                    expectedQ.y * workspace.localRot[j4 + 1] +
                    expectedQ.z * workspace.localRot[j4 + 2] +
                    expectedQ.w * workspace.localRot[j4 + 3],
            )
            assertEquals("Rotation parity for $jointName", 1f, dot, 1e-4f)
        }
        assertEquals("Position override count parity", blended.positions.size, workspace.animPosCount)
        for (i in 0 until workspace.animPosCount) {
            val jIdx = workspace.animPosJointIndices[i]
            val name = AvatarRig.JOINTS[jIdx].name
            val expectedP = blended.positions[name]
            assertNotNull("Unexpected workspace pos joint $name", expectedP)
            val k3 = i * 3
            assertEquals(expectedP!!.x, workspace.animPos[k3], 1e-5f)
            assertEquals(expectedP.y, workspace.animPos[k3 + 1], 1e-5f)
            assertEquals(expectedP.z, workspace.animPos[k3 + 2], 1e-5f)
        }

        // Verify all standard emotes produce non-identity face overrides and unknown/neutral values are ignored.
        val standardEmotes = listOf(
            "express_smile",
            "express_frown",
            "express_laugh_short",
            "express_surprise_emote",
            "express_wink_emote",
            "express_sad_emote",
            "express_anger_emote",
            "express_afraid_emote",
        )
        for (emote in standardEmotes) {
            val emoteAnim = raw.copy(emoteName = emote, handPose = 0)
            val p = AnimationPlayer()
            p.syncActiveSequenced(listOf(clipId to 1), nowSec = 0f)
            val pose = p.evaluate(0.1f) { emoteAnim }
            assertTrue("$emote must produce active face overrides", pose.hasActiveKeyframeTracks)
            assertTrue("$emote must touch at least one mFace* joint", pose.rotations.keys.any { it.startsWith("mFace") })
        }

        // Neutral handPose (0), out-of-range handPose (-1, 99), and unknown emoteName must be safely ignored.
        for (badHand in listOf(0, -1, 99)) {
            val noopAnim = raw.copy(emoteName = "express_unknown_emote", handPose = badHand)
            val p = AnimationPlayer()
            p.syncActiveSequenced(listOf(clipId to 1), nowSec = 0f)
            val pose = p.evaluate(0.1f) { noopAnim }
            assertFalse("Unknown emote and handPose=$badHand must produce no overrides", pose.hasActiveKeyframeTracks)
            assertTrue(pose.rotations.isEmpty())
            assertTrue(pose.positions.isEmpty())
        }
    }

    @Test
    fun explicitBentoKeyframesOverrideSynthesizedHandPoseAndEmote() {
        val classicId = UUID.randomUUID()
        val bentoId = UUID.randomUUID()

        val explicitFingerRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 3.0).toFloat())
        val explicitJawRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), 0.35f)

        val classicAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = emptyList(),
        )
        // Explicit Bento track at equal priority (4) and lower sequenceId (1 < 10) must still win over synthesized metadata.
        val bentoAnim = KeyframeAnim(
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
                KeyframeAnim.JointTrack(
                    name = "mHandIndex1Left",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, explicitFingerRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceJaw",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, explicitJawRot)),
                    positions = emptyList(),
                ),
            ),
        )

        val resolve: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                classicId -> classicAnim
                bentoId -> bentoAnim
                else -> null
            }
        }

        val legacyPlayer = AnimationPlayer()
        val flatPlayer = AnimationPlayer()
        legacyPlayer.syncActiveSequenced(listOf(classicId to 10, bentoId to 1), nowSec = 0f)
        flatPlayer.syncActiveSequenced(listOf(classicId to 10, bentoId to 1), nowSec = 0f)

        val pose = legacyPlayer.evaluate(nowSec = 0.25f, resolve = resolve)
        val actualFinger = pose.rotations["mHandIndex1Left"]!!
        val actualJaw = pose.rotations["mFaceJaw"]!!
        val fingerDot = abs(
            actualFinger.x * explicitFingerRot.x +
                actualFinger.y * explicitFingerRot.y +
                actualFinger.z * explicitFingerRot.z +
                actualFinger.w * explicitFingerRot.w,
        )
        val jawDot = abs(
            actualJaw.x * explicitJawRot.x +
                actualJaw.y * explicitJawRot.y +
                actualJaw.z * explicitJawRot.z +
                actualJaw.w * explicitJawRot.w,
        )
        assertEquals("Explicit Bento finger keyframe must override synthesized handPose", 1f, fingerDot, 1e-4f)
        assertEquals("Explicit Bento face keyframe must override synthesized emoteName", 1f, jawDot, 1e-4f)
        // Untouched finger joint still gets the synthesized fist pose.
        assertNotNull(pose.rotations["mHandMiddle1Left"])

        val workspace = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
        assertTrue(flatPlayer.evaluateInto(0.25f, workspace, resolve))
        val f4 = AvatarRig.JOINT_INDEX.getValue("mHandIndex1Left") * 4
        val flatFingerDot = abs(
            workspace.localRot[f4] * explicitFingerRot.x +
                workspace.localRot[f4 + 1] * explicitFingerRot.y +
                workspace.localRot[f4 + 2] * explicitFingerRot.z +
                workspace.localRot[f4 + 3] * explicitFingerRot.w,
        )
        assertEquals("evaluateInto explicit Bento finger must override synthesized handPose", 1f, flatFingerDot, 1e-4f)
    }

    @Test
    fun higherPrioritySynthesizedPoseOverridesLowerPriorityBentoAndSuppressesConstraints() {
        val classicId = UUID.randomUUID()
        val bentoId = UUID.randomUUID()

        val lowerFingerRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val lowerJawRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), -0.6f)
        val lowerLipPos = Vec3(0.02f, -0.02f, -0.02f)

        val classicAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 5,
            duration = 1f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = emptyList(),
        )
        // Constraint targets mHandMiddle1Left (which only classicAnim's synthesized handPose touches,
        // with no explicit Bento track on that joint) so the priority-5 synthesized pose still suppresses
        // the priority-3 constraint via jointPriorities.
        val fingerConstraint = KeyframeAnim.AnimConstraint(
            chainLength = 0,
            constraintType = AnimConstraints.CONSTRAINT_TYPE_POINT,
            sourceVolume = "mHandMiddle1Left",
            sourceOffset = Vec3.ZERO,
            targetVolume = "mHead",
            targetOffset = Vec3(0.05f, 0f, 0.05f),
            targetDir = Vec3.ZERO,
            easeInStart = 0f,
            easeInStop = 0f,
            easeOutStart = 0.9f,
            easeOutStop = 1.0f,
        )
        val lowerBentoAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 3,
            duration = 1f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHandIndex1Left",
                    priority = 3,
                    rotations = listOf(KeyframeAnim.RotKey(0f, lowerFingerRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceJaw",
                    priority = 3,
                    rotations = listOf(KeyframeAnim.RotKey(0f, lowerJawRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceLipCornerLeft",
                    priority = 3,
                    rotations = emptyList(),
                    positions = listOf(KeyframeAnim.PosKey(0f, lowerLipPos)),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceLipUpperCenter",
                    priority = 3,
                    rotations = emptyList(),
                    positions = listOf(KeyframeAnim.PosKey(0f, lowerLipPos)),
                ),
            ),
            constraints = listOf(fingerConstraint),
        )

        // Baseline: classic synthesized pose alone.
        val baselinePlayer = AnimationPlayer()
        baselinePlayer.syncActiveSequenced(listOf(classicId to 1), nowSec = 0f)
        val baselinePose = baselinePlayer.evaluate(nowSec = 0.25f) { if (it == classicId) classicAnim else null }
        val baselineMiddleFingerRot = baselinePose.rotations["mHandMiddle1Left"]!!
        val baselineRigPose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = baselinePose,
        )
        val baselineMiddleWorldPos = baselineRigPose.jointPosition("mHandMiddle1Left")

        // Sanity check: when playing alone, lowerBentoAnim's constraint noticeably displaces mHandMiddle1Left.
        val constraintOnlyPlayer = AnimationPlayer()
        constraintOnlyPlayer.syncActiveSequenced(listOf(bentoId to 10), nowSec = 0f)
        val constraintOnlyPose = constraintOnlyPlayer.evaluate(nowSec = 0.25f) { if (it == bentoId) lowerBentoAnim else null }
        val constraintOnlyRig = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = constraintOnlyPose,
        )
        assertTrue(
            "Priority-3 constraint must displace mHandMiddle1Left when no higher-priority pose owns it",
            (constraintOnlyRig.jointPosition("mHandMiddle1Left") - baselineMiddleWorldPos).length() > 0.01f,
        )

        val resolve: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                classicId -> classicAnim
                bentoId -> lowerBentoAnim
                else -> null
            }
        }

        // Combined: priority-5 synthesized pose (seq=1) vs priority-3 explicit Bento + constraint (seq=10).
        val legacyPlayer = AnimationPlayer()
        val flatPlayer = AnimationPlayer()
        legacyPlayer.syncActiveSequenced(listOf(classicId to 1, bentoId to 10), nowSec = 0f)
        flatPlayer.syncActiveSequenced(listOf(classicId to 1, bentoId to 10), nowSec = 0f)

        val combinedPose = legacyPlayer.evaluate(nowSec = 0.25f, resolve = resolve)
        assertEquals("Explicit priority-3 finger owns joint over priority-5 synthesized pose", 3, combinedPose.jointPriorities["mHandIndex1Left"])
        assertEquals("Explicit priority-3 jaw owns joint over priority-5 synthesized pose", 3, combinedPose.jointPriorities["mFaceJaw"])
        assertEquals("Explicit priority-3 lip upper center owns joint over priority-5 synthesized pose", 3, combinedPose.jointPriorities["mFaceLipUpperCenter"])
        assertEquals("Uncontested synthesized rotation on mFaceLipCornerLeft retains priority 5", 5, combinedPose.jointPriorities["mFaceLipCornerLeft"])
        assertEquals("Uncontested synthesized finger retains priority 5", 5, combinedPose.jointPriorities["mHandMiddle1Left"])

        val actualFinger = combinedPose.rotations["mHandIndex1Left"]!!
        val fingerDot = abs(
            actualFinger.x * lowerFingerRot.x +
                actualFinger.y * lowerFingerRot.y +
                actualFinger.z * lowerFingerRot.z +
                actualFinger.w * lowerFingerRot.w,
        )
        assertEquals("Explicit lower-priority Bento finger track must beat higher-priority synthesized handPose", 1f, fingerDot, 1e-4f)

        val actualJaw = combinedPose.rotations["mFaceJaw"]!!
        val jawDot = abs(
            actualJaw.x * lowerJawRot.x +
                actualJaw.y * lowerJawRot.y +
                actualJaw.z * lowerJawRot.z +
                actualJaw.w * lowerJawRot.w,
        )
        assertEquals("Explicit lower-priority Bento face track must beat higher-priority synthesized emote rot", 1f, jawDot, 1e-4f)

        val actualLipPos = combinedPose.positions["mFaceLipCornerLeft"]!!
        assertEquals(lowerLipPos.x, actualLipPos.x, 1e-5f)
        assertEquals(lowerLipPos.y, actualLipPos.y, 1e-5f)
        assertEquals(lowerLipPos.z, actualLipPos.z, 1e-5f)

        val actualMiddleFinger = combinedPose.rotations["mHandMiddle1Left"]!!
        val middleFingerDot = abs(
            actualMiddleFinger.x * baselineMiddleFingerRot.x +
                actualMiddleFinger.y * baselineMiddleFingerRot.y +
                actualMiddleFinger.z * baselineMiddleFingerRot.z +
                actualMiddleFinger.w * baselineMiddleFingerRot.w,
        )
        assertEquals("Uncontested finger joint keeps synthesized fist pose", 1f, middleFingerDot, 1e-4f)

        val combinedRig = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            blendedPose = combinedPose,
        )
        assertEquals(
            "Priority-5 synthesized pose must suppress priority-3 constraint on uncontested joint in computePose",
            0f,
            (combinedRig.jointPosition("mHandMiddle1Left") - baselineMiddleWorldPos).length(),
            1e-4f,
        )

        // Zero-allocation evaluateInto + computePoseInto(useWorkspaceAnim = true) path.
        val workspace = AvatarPoseWorkspace()
        AvatarRig.writeProceduralLocalRotationsInto(workspace, AvatarMotionPose.STAND, 0f)
        assertTrue(flatPlayer.evaluateInto(0.25f, workspace, resolve))

        val fingerIdx = AvatarRig.JOINT_INDEX.getValue("mHandIndex1Left")
        val jawIdx = AvatarRig.JOINT_INDEX.getValue("mFaceJaw")
        val lipIdx = AvatarRig.JOINT_INDEX.getValue("mFaceLipCornerLeft")
        val lipUpperIdx = AvatarRig.JOINT_INDEX.getValue("mFaceLipUpperCenter")
        val middleIdx = AvatarRig.JOINT_INDEX.getValue("mHandMiddle1Left")
        assertEquals("Workspace priority for explicit finger", 3, workspace.animJointPriority[fingerIdx])
        assertEquals("Workspace priority for explicit jaw", 3, workspace.animJointPriority[jawIdx])
        assertEquals("Workspace priority for explicit lip upper center", 3, workspace.animJointPriority[lipUpperIdx])
        assertEquals("Workspace priority for mFaceLipCornerLeft with uncontested synthesized rot", 5, workspace.animJointPriority[lipIdx])
        assertEquals("Workspace unshifted priority for uncontested synthesized middle finger", 5, workspace.animJointPriority[middleIdx])

        val f4 = fingerIdx * 4
        val flatFingerDot = abs(
            workspace.localRot[f4] * lowerFingerRot.x +
                workspace.localRot[f4 + 1] * lowerFingerRot.y +
                workspace.localRot[f4 + 2] * lowerFingerRot.z +
                workspace.localRot[f4 + 3] * lowerFingerRot.w,
        )
        assertEquals("evaluateInto explicit Bento finger must beat higher-priority synthesized handPose", 1f, flatFingerDot, 1e-4f)

        val j4 = jawIdx * 4
        val flatJawDot = abs(
            workspace.localRot[j4] * lowerJawRot.x +
                workspace.localRot[j4 + 1] * lowerJawRot.y +
                workspace.localRot[j4 + 2] * lowerJawRot.z +
                workspace.localRot[j4 + 3] * lowerJawRot.w,
        )
        assertEquals("evaluateInto explicit Bento jaw must beat higher-priority synthesized emote", 1f, flatJawDot, 1e-4f)

        var foundLipPos = false
        for (i in 0 until workspace.animPosCount) {
            if (workspace.animPosJointIndices[i] == lipIdx) {
                val k3 = i * 3
                assertEquals(lowerLipPos.x, workspace.animPos[k3], 1e-5f)
                assertEquals(lowerLipPos.y, workspace.animPos[k3 + 1], 1e-5f)
                assertEquals(lowerLipPos.z, workspace.animPos[k3 + 2], 1e-5f)
                foundLipPos = true
            }
        }
        assertTrue("Expected explicit mFaceLipCornerLeft position in workspace", foundLipPos)

        val hotRig = AvatarRig.computePoseInto(
            workspace = workspace,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            useWorkspaceAnim = true,
        )
        assertEquals(
            "Priority-5 synthesized pose must suppress priority-3 constraint on uncontested joint in computePoseInto",
            0f,
            (hotRig.jointPosition("mHandMiddle1Left") - baselineMiddleWorldPos).length(),
            1e-4f,
        )
    }

    @Test
    fun explicitBentoTracksAcrossPrioritiesZeroToThreeOverridePriorityFourClassicSynthesizedPoses() {
        val classicId = UUID.randomUUID()
        val bentoId = UUID.randomUUID()

        val explicitFingerRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 1.1f)
        val explicitJawRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), -0.45f)
        val explicitLipPos = Vec3(0.015f, -0.01f, 0.008f)

        for (handPose in listOf(1, 3)) { // HAND_POSE_RELAXED, HAND_POSE_FIST
            val classicAnim = KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 4,
                duration = 1f,
                emoteName = "express_smile",
                loopInPoint = 0f,
                loopOutPoint = 1f,
                loop = true,
                easeInDuration = 0f,
                easeOutDuration = 0f,
                handPose = handPose,
                joints = emptyList(),
            )

            for (bentoPriority in 0..3) {
                val bentoAnim = KeyframeAnim(
                    version = 1,
                    subVersion = 0,
                    basePriority = bentoPriority,
                    duration = 1f,
                    emoteName = "",
                    loopInPoint = 0f,
                    loopOutPoint = 1f,
                    loop = true,
                    easeInDuration = 0f,
                    easeOutDuration = 0f,
                    handPose = 0,
                    joints = listOf(
                        KeyframeAnim.JointTrack(
                            name = "mHandIndex1Left",
                            priority = bentoPriority,
                            rotations = listOf(KeyframeAnim.RotKey(0f, explicitFingerRot)),
                            positions = emptyList(),
                        ),
                        KeyframeAnim.JointTrack(
                            name = "mFaceJaw",
                            priority = bentoPriority,
                            rotations = listOf(KeyframeAnim.RotKey(0f, explicitJawRot)),
                            positions = emptyList(),
                        ),
                        KeyframeAnim.JointTrack(
                            name = "mFaceLipUpperCenter",
                            priority = bentoPriority,
                            rotations = emptyList(),
                            positions = listOf(KeyframeAnim.PosKey(0f, explicitLipPos)),
                        ),
                    ),
                )

                val resolve: (UUID) -> KeyframeAnim? = { id ->
                    when (id) {
                        classicId -> classicAnim
                        bentoId -> bentoAnim
                        else -> null
                    }
                }

                for (syncOrder in listOf(listOf(classicId to 10, bentoId to 1), listOf(bentoId to 1, classicId to 10))) {
                    val legacy = AnimationPlayer()
                    val flat = AnimationPlayer()
                    legacy.syncActiveSequenced(syncOrder, nowSec = 0f)
                    flat.syncActiveSequenced(syncOrder, nowSec = 0f)

                    val pose = legacy.evaluate(nowSec = 0.25f, resolve = resolve)
                    val ws = AvatarPoseWorkspace()
                    AvatarRig.resetWorkspaceLocalRotationsToIdentity(ws)
                    assertTrue(flat.evaluateInto(0.25f, ws, resolve))

                    // Explicit joints match the Bento track and report bentoPriority in both paths.
                    val actualFinger = pose.rotations.getValue("mHandIndex1Left")
                    val fingerDot = abs(
                        actualFinger.x * explicitFingerRot.x +
                            actualFinger.y * explicitFingerRot.y +
                            actualFinger.z * explicitFingerRot.z +
                            actualFinger.w * explicitFingerRot.w,
                    )
                    assertEquals("handPose=$handPose bentoPri=$bentoPriority finger rot", 1f, fingerDot, 1e-4f)
                    assertEquals(bentoPriority, pose.jointPriorities["mHandIndex1Left"])

                    val actualJaw = pose.rotations.getValue("mFaceJaw")
                    val jawDot = abs(
                        actualJaw.x * explicitJawRot.x +
                            actualJaw.y * explicitJawRot.y +
                            actualJaw.z * explicitJawRot.z +
                            actualJaw.w * explicitJawRot.w,
                    )
                    assertEquals("handPose=$handPose bentoPri=$bentoPriority jaw rot", 1f, jawDot, 1e-4f)
                    assertEquals(bentoPriority, pose.jointPriorities["mFaceJaw"])

                    val actualLip = pose.positions.getValue("mFaceLipUpperCenter")
                    assertEquals(explicitLipPos.x, actualLip.x, 1e-5f)
                    assertEquals(explicitLipPos.y, actualLip.y, 1e-5f)
                    assertEquals(explicitLipPos.z, actualLip.z, 1e-5f)
                    assertEquals(bentoPriority, pose.jointPriorities["mFaceLipUpperCenter"])

                    // Full parity across all rotations, positions, and joint priorities between evaluate and evaluateInto.
                    for ((jointName, expectedQ) in pose.rotations) {
                        val jIdx = AvatarRig.JOINT_INDEX.getValue(jointName)
                        val j4 = jIdx * 4
                        val dot = abs(
                            expectedQ.x * ws.localRot[j4] +
                                expectedQ.y * ws.localRot[j4 + 1] +
                                expectedQ.z * ws.localRot[j4 + 2] +
                                expectedQ.w * ws.localRot[j4 + 3],
                        )
                        assertEquals("Rotation parity for $jointName (handPose=$handPose, bentoPri=$bentoPriority)", 1f, dot, 1e-4f)
                    }
                    assertEquals(pose.positions.size, ws.animPosCount)
                    for (i in 0 until ws.animPosCount) {
                        val jIdx = ws.animPosJointIndices[i]
                        val jointName = AvatarRig.JOINTS[jIdx].name
                        val expectedP = pose.positions.getValue(jointName)
                        val k3 = i * 3
                        assertEquals(expectedP.x, ws.animPos[k3], 1e-5f)
                        assertEquals(expectedP.y, ws.animPos[k3 + 1], 1e-5f)
                        assertEquals(expectedP.z, ws.animPos[k3 + 2], 1e-5f)
                    }
                    for ((jointName, expectedPri) in pose.jointPriorities) {
                        val jIdx = AvatarRig.JOINT_INDEX.getValue(jointName)
                        assertEquals("Ownership priority parity for $jointName", expectedPri, ws.animJointPriority[jIdx])
                    }
                }
            }
        }
    }

    @Test
    fun higherPrioritySynthesizedPoseOverridesLowerPrioritySynthesizedPoseWhenUncontested() {
        val lowSynthId = UUID.randomUUID()
        val highSynthId = UUID.randomUUID()

        val lowSynthAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 2,
            duration = 1f,
            emoteName = "express_frown",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 2, // PointBoth
            joints = emptyList(),
        )
        val highSynthAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = emptyList(),
        )
        val resolve: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                lowSynthId -> lowSynthAnim
                highSynthId -> highSynthAnim
                else -> null
            }
        }

        val expectedPlayer = AnimationPlayer()
        expectedPlayer.syncActiveSequenced(listOf(highSynthId to 1), nowSec = 0f)
        val expectedPose = expectedPlayer.evaluate(nowSec = 0.25f, resolve = resolve)

        // Even with lower sequenceId (1 < 20), priority-4 synthesized pose beats priority-2 synthesized pose.
        val legacy = AnimationPlayer()
        val flat = AnimationPlayer()
        legacy.syncActiveSequenced(listOf(lowSynthId to 20, highSynthId to 1), nowSec = 0f)
        flat.syncActiveSequenced(listOf(lowSynthId to 20, highSynthId to 1), nowSec = 0f)

        val actualPose = legacy.evaluate(nowSec = 0.25f, resolve = resolve)
        val ws = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(ws)
        assertTrue(flat.evaluateInto(0.25f, ws, resolve))

        val expectedFinger = expectedPose.rotations.getValue("mHandIndex1Left")
        val actualFinger = actualPose.rotations.getValue("mHandIndex1Left")
        val fingerDot = abs(
            actualFinger.x * expectedFinger.x +
                actualFinger.y * expectedFinger.y +
                actualFinger.z * expectedFinger.z +
                actualFinger.w * expectedFinger.w,
        )
        assertEquals("Higher-priority synthesized handPose must win over lower-priority synthesized handPose", 1f, fingerDot, 1e-4f)
        assertEquals(4, actualPose.jointPriorities["mHandIndex1Left"])

        val expectedLip = expectedPose.positions.getValue("mFaceLipCornerLeft")
        val actualLip = actualPose.positions.getValue("mFaceLipCornerLeft")
        assertEquals(expectedLip.x, actualLip.x, 1e-5f)
        assertEquals(expectedLip.y, actualLip.y, 1e-5f)
        assertEquals(expectedLip.z, actualLip.z, 1e-5f)
        assertEquals(4, actualPose.jointPriorities["mFaceLipCornerLeft"])

        val fingerIdx = AvatarRig.JOINT_INDEX.getValue("mHandIndex1Left")
        val f4 = fingerIdx * 4
        val flatDot = abs(
            ws.localRot[f4] * expectedFinger.x +
                ws.localRot[f4 + 1] * expectedFinger.y +
                ws.localRot[f4 + 2] * expectedFinger.z +
                ws.localRot[f4 + 3] * expectedFinger.w,
        )
        assertEquals("evaluateInto higher-priority synthesized handPose must win", 1f, flatDot, 1e-4f)
        assertEquals(4, ws.animJointPriority[fingerIdx])
    }

    @Test
    fun partiallyEasedExplicitTrackFlowsLeftoverWeightToLowerExplicitThenSynthesizedWithParity() {
        val classicId = UUID.randomUUID()
        val highBentoId = UUID.randomUUID()
        val lowBentoId = UUID.randomUUID()

        val highBentoRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 1.2f)
        val lowBentoRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.3f)
        val highBentoPos = Vec3(0.02f, 0f, 0f)
        val lowBentoPos = Vec3(0f, 0.02f, 0f)

        val classicAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 2f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 2f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = emptyList(),
        )
        // Ease-in over 1.0s => at t = 0.4s, weight = 0.4 (leaving 0.6 remaining).
        val highBentoAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 2,
            duration = 2f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 2f,
            loop = true,
            easeInDuration = 1.0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHandIndex1Left",
                    priority = 2,
                    rotations = listOf(KeyframeAnim.RotKey(0f, highBentoRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceLipUpperCenter",
                    priority = 2,
                    rotations = emptyList(),
                    positions = listOf(KeyframeAnim.PosKey(0f, highBentoPos)),
                ),
            ),
        )
        // Ease-in over 0.8s => at t = 0.4s, weight = 0.5 (takes 0.5 * 0.6 = 0.3, leaving 0.3 for synthesized).
        val lowBentoAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 1,
            duration = 2f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 2f,
            loop = true,
            easeInDuration = 0.8f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHandIndex1Left",
                    priority = 1,
                    rotations = listOf(KeyframeAnim.RotKey(0f, lowBentoRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceLipUpperCenter",
                    priority = 1,
                    rotations = emptyList(),
                    positions = listOf(KeyframeAnim.PosKey(0f, lowBentoPos)),
                ),
            ),
        )

        val resolve: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                classicId -> classicAnim
                highBentoId -> highBentoAnim
                lowBentoId -> lowBentoAnim
                else -> null
            }
        }

        // Reference synthesized pose values.
        val synthOnly = AnimationPlayer()
        synthOnly.syncActiveSequenced(listOf(classicId to 10), nowSec = 0f)
        val synthPose = synthOnly.evaluate(nowSec = 0.4f, resolve = resolve)
        val synthFingerRot = synthPose.rotations.getValue("mHandIndex1Left")
        val synthLipPos = synthPose.positions.getValue("mFaceLipUpperCenter")

        // Expected sequential blend: highBento (0.4), lowBento (0.3), synth (0.3).
        val step1 = KeyframeAnim.slerpQuat(highBentoRot, lowBentoRot, 0.3f / 0.7f)
        val expectedFingerRot = KeyframeAnim.slerpQuat(step1, synthFingerRot, 0.3f / 1.0f)
        val expectedLipPos = Vec3(
            highBentoPos.x * 0.4f + lowBentoPos.x * 0.3f + synthLipPos.x * 0.3f,
            highBentoPos.y * 0.4f + lowBentoPos.y * 0.3f + synthLipPos.y * 0.3f,
            highBentoPos.z * 0.4f + lowBentoPos.z * 0.3f + synthLipPos.z * 0.3f,
        )

        val legacy = AnimationPlayer()
        val flat = AnimationPlayer()
        legacy.syncActiveSequenced(listOf(classicId to 10, lowBentoId to 2, highBentoId to 1), nowSec = 0f)
        flat.syncActiveSequenced(listOf(classicId to 10, lowBentoId to 2, highBentoId to 1), nowSec = 0f)

        val pose = legacy.evaluate(nowSec = 0.4f, resolve = resolve)
        val ws = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(ws)
        assertTrue(flat.evaluateInto(0.4f, ws, resolve))

        val actualFinger = pose.rotations.getValue("mHandIndex1Left")
        val fingerDot = abs(
            actualFinger.x * expectedFingerRot.x +
                actualFinger.y * expectedFingerRot.y +
                actualFinger.z * expectedFingerRot.z +
                actualFinger.w * expectedFingerRot.w,
        )
        assertEquals("Partial ease must blend explicit(pri=2) -> explicit(pri=1) -> synthesized(pri=4)", 1f, fingerDot, 1e-4f)
        assertEquals(2, pose.jointPriorities["mHandIndex1Left"])
        assertEquals(0.4f, pose.jointWeights.getValue("mHandIndex1Left"), 1e-4f)

        val actualLip = pose.positions.getValue("mFaceLipUpperCenter")
        assertEquals(expectedLipPos.x, actualLip.x, 1e-5f)
        assertEquals(expectedLipPos.y, actualLip.y, 1e-5f)
        assertEquals(expectedLipPos.z, actualLip.z, 1e-5f)
        assertEquals(2, pose.jointPriorities["mFaceLipUpperCenter"])
        assertEquals(0.4f, pose.jointWeights.getValue("mFaceLipUpperCenter"), 1e-4f)

        // Parity with evaluateInto.
        val fingerIdx = AvatarRig.JOINT_INDEX.getValue("mHandIndex1Left")
        val f4 = fingerIdx * 4
        val flatFingerDot = abs(
            ws.localRot[f4] * expectedFingerRot.x +
                ws.localRot[f4 + 1] * expectedFingerRot.y +
                ws.localRot[f4 + 2] * expectedFingerRot.z +
                ws.localRot[f4 + 3] * expectedFingerRot.w,
        )
        assertEquals("evaluateInto partial ease rotation blend parity", 1f, flatFingerDot, 1e-4f)
        assertEquals(2, ws.animJointPriority[fingerIdx])
        assertEquals(0.4f, ws.animJointWeight[fingerIdx], 1e-4f)

        val lipIdx = AvatarRig.JOINT_INDEX.getValue("mFaceLipUpperCenter")
        var foundLip = false
        for (i in 0 until ws.animPosCount) {
            if (ws.animPosJointIndices[i] == lipIdx) {
                val k3 = i * 3
                assertEquals(expectedLipPos.x, ws.animPos[k3], 1e-5f)
                assertEquals(expectedLipPos.y, ws.animPos[k3 + 1], 1e-5f)
                assertEquals(expectedLipPos.z, ws.animPos[k3 + 2], 1e-5f)
                foundLip = true
            }
        }
        assertTrue("Expected blended mFaceLipUpperCenter position in workspace", foundLip)
        assertEquals(2, ws.animJointPriority[lipIdx])
        assertEquals(0.4f, ws.animJointWeight[lipIdx], 1e-4f)
    }

    @Test
    fun synthesizedPoseTieBreakersPreferExplicitSameAnimAndHigherSequenceId() {
        // Case 1: Same animation carries both explicit Bento tracks and synthesized handPose/emoteName at equal priority & sequenceId.
        val hybridId = UUID.randomUUID()
        val explicitFingerRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 3.0).toFloat())
        val explicitLipPos = Vec3(0.012f, 0.004f, -0.008f)
        val hybridAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHandIndex1Left",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, explicitFingerRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mFaceLipCornerLeft",
                    priority = 4,
                    rotations = emptyList(),
                    positions = listOf(KeyframeAnim.PosKey(0f, explicitLipPos)),
                ),
            ),
        )

        val hybridLegacy = AnimationPlayer()
        val hybridFlat = AnimationPlayer()
        hybridLegacy.syncActiveSequenced(listOf(hybridId to 7), nowSec = 0f)
        hybridFlat.syncActiveSequenced(listOf(hybridId to 7), nowSec = 0f)

        val hybridPose = hybridLegacy.evaluate(nowSec = 0.2f) { if (it == hybridId) hybridAnim else null }
        val hybridFinger = hybridPose.rotations["mHandIndex1Left"]!!
        val hybridFingerDot = abs(
            hybridFinger.x * explicitFingerRot.x +
                hybridFinger.y * explicitFingerRot.y +
                hybridFinger.z * explicitFingerRot.z +
                hybridFinger.w * explicitFingerRot.w,
        )
        assertEquals("Same-anim explicit rotation must beat synthesized handPose", 1f, hybridFingerDot, 1e-4f)
        val hybridLip = hybridPose.positions["mFaceLipCornerLeft"]!!
        assertEquals(explicitLipPos.x, hybridLip.x, 1e-5f)
        assertEquals(explicitLipPos.y, hybridLip.y, 1e-5f)
        assertEquals(explicitLipPos.z, hybridLip.z, 1e-5f)
        assertEquals(4, hybridPose.jointPriorities["mHandMiddle1Left"])

        val hybridWs = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(hybridWs)
        assertTrue(hybridFlat.evaluateInto(0.2f, hybridWs) { if (it == hybridId) hybridAnim else null })
        val f4 = AvatarRig.JOINT_INDEX.getValue("mHandIndex1Left") * 4
        val flatHybridFingerDot = abs(
            hybridWs.localRot[f4] * explicitFingerRot.x +
                hybridWs.localRot[f4 + 1] * explicitFingerRot.y +
                hybridWs.localRot[f4 + 2] * explicitFingerRot.z +
                hybridWs.localRot[f4 + 3] * explicitFingerRot.w,
        )
        assertEquals("evaluateInto same-anim explicit rotation must beat synthesized handPose", 1f, flatHybridFingerDot, 1e-4f)
        val lipIdx = AvatarRig.JOINT_INDEX.getValue("mFaceLipCornerLeft")
        var foundHybridLip = false
        for (i in 0 until hybridWs.animPosCount) {
            if (hybridWs.animPosJointIndices[i] == lipIdx) {
                val k3 = i * 3
                assertEquals(explicitLipPos.x, hybridWs.animPos[k3], 1e-5f)
                assertEquals(explicitLipPos.y, hybridWs.animPos[k3 + 1], 1e-5f)
                assertEquals(explicitLipPos.z, hybridWs.animPos[k3 + 2], 1e-5f)
                foundHybridLip = true
            }
        }
        assertTrue("Expected explicit mFaceLipCornerLeft position in workspace", foundHybridLip)

        // Case 2: Two synthesized poses at equal priority (4) break ties by descending sequenceId regardless of sync order.
        val fistSmileId = UUID.randomUUID()
        val pointFrownId = UUID.randomUUID()
        val fistSmileAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1f,
            emoteName = "express_smile",
            loopInPoint = 0f,
            loopOutPoint = 1f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 3, // Fist
            joints = emptyList(),
        )
        val pointFrownAnim = fistSmileAnim.copy(
            emoteName = "express_frown",
            handPose = 2, // PointBoth
        )
        val resolvePair: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                fistSmileId -> fistSmileAnim
                pointFrownId -> pointFrownAnim
                else -> null
            }
        }

        // Capture expected pose from pointFrownAnim (the higher-sequenceId winner).
        val winnerOnly = AnimationPlayer()
        winnerOnly.syncActiveSequenced(listOf(pointFrownId to 20), nowSec = 0f)
        val expectedWinner = winnerOnly.evaluate(nowSec = 0.2f, resolve = resolvePair)
        val expectedFinger = expectedWinner.rotations["mHandIndex1Left"]!!
        val expectedLip = expectedWinner.positions["mFaceLipCornerLeft"]!!

        for (syncOrder in listOf(listOf(fistSmileId to 5, pointFrownId to 20), listOf(pointFrownId to 20, fistSmileId to 5))) {
            val legacy = AnimationPlayer()
            val flat = AnimationPlayer()
            legacy.syncActiveSequenced(syncOrder, nowSec = 0f)
            flat.syncActiveSequenced(syncOrder, nowSec = 0f)

            val pose = legacy.evaluate(nowSec = 0.2f, resolve = resolvePair)
            val actualFinger = pose.rotations["mHandIndex1Left"]!!
            val dot = abs(
                actualFinger.x * expectedFinger.x +
                    actualFinger.y * expectedFinger.y +
                    actualFinger.z * expectedFinger.z +
                    actualFinger.w * expectedFinger.w,
            )
            assertEquals("Higher-sequenceId synthesized handPose must win at equal priority", 1f, dot, 1e-4f)
            val actualLip = pose.positions["mFaceLipCornerLeft"]!!
            assertEquals(expectedLip.x, actualLip.x, 1e-5f)
            assertEquals(expectedLip.y, actualLip.y, 1e-5f)
            assertEquals(expectedLip.z, actualLip.z, 1e-5f)
            assertEquals(4, pose.jointPriorities["mHandIndex1Left"])

            val ws = AvatarPoseWorkspace()
            AvatarRig.resetWorkspaceLocalRotationsToIdentity(ws)
            assertTrue(flat.evaluateInto(0.2f, ws, resolvePair))
            val flatDot = abs(
                ws.localRot[f4] * expectedFinger.x +
                    ws.localRot[f4 + 1] * expectedFinger.y +
                    ws.localRot[f4 + 2] * expectedFinger.z +
                    ws.localRot[f4 + 3] * expectedFinger.w,
            )
            assertEquals("evaluateInto higher-sequenceId synthesized handPose must win", 1f, flatDot, 1e-4f)
            var foundLip = false
            for (i in 0 until ws.animPosCount) {
                if (ws.animPosJointIndices[i] == lipIdx) {
                    val k3 = i * 3
                    assertEquals(expectedLip.x, ws.animPos[k3], 1e-5f)
                    assertEquals(expectedLip.y, ws.animPos[k3 + 1], 1e-5f)
                    assertEquals(expectedLip.z, ws.animPos[k3 + 2], 1e-5f)
                    foundLip = true
                }
            }
            assertTrue("Expected higher-sequenceId synthesized lip position in workspace", foundLip)
        }
    }

    @Test
    fun stoppedLoopingClipPlaysOutroTailBeforeEaseOutAndClampsMalformedDurations() {
        val loopId = UUID.randomUUID()
        val rampKeys = listOf(
            KeyframeAnim.RotKey(0.0f, Quat.IDENTITY),
            KeyframeAnim.RotKey(4.0f, Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())),
        )
        val loopWithOutro = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 4.0f,
            emoteName = "",
            loopInPoint = 1.0f,
            loopOutPoint = 3.0f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0.5f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 4,
                    rotations = rampKeys,
                    positions = emptyList(),
                ),
            ),
        )

        // Direct sampleTime check: stopping at sampleTime=1.5 advances monotonically through [3.0, 4.0].
        assertEquals(1.5f, loopWithOutro.sampleTime(5.5f), 1e-4f)
        assertEquals(3.0f, loopWithOutro.sampleTime(7.0f, stopSampleTimeSec = 1.5f, sinceStopSec = 1.5f), 1e-4f)
        assertEquals(3.5f, loopWithOutro.sampleTime(7.5f, stopSampleTimeSec = 1.5f, sinceStopSec = 2.0f), 1e-4f)
        assertEquals(4.0f, loopWithOutro.sampleTime(8.5f, stopSampleTimeSec = 1.5f, sinceStopSec = 3.0f), 1e-4f)

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(loopId to 1), nowSec = 0f)
        // Evaluate while looping so assetResolved = true.
        val activeAtLoop = player.evaluate(nowSec = 5.5f) { loopWithOutro }
        assertTrue(activeAtLoop.hasActiveKeyframeTracks)

        // Stop at t = 5.5s (stopSampleTime = 1.5s; outro reaches duration = 4.0s at t = 8.0s; ease-out finishes at t = 8.5s).
        player.syncActiveSequenced(emptyList(), nowSec = 5.5f)
        val atLoopOut = player.evaluate(nowSec = 7.0f) { loopWithOutro }
        val atMidOutro = player.evaluate(nowSec = 7.5f) { loopWithOutro }
        val atEndOutro = player.evaluate(nowSec = 8.0f) { loopWithOutro }
        assertTrue(atLoopOut.hasActiveKeyframeTracks)
        assertTrue(atMidOutro.hasActiveKeyframeTracks)
        assertTrue(atEndOutro.hasActiveKeyframeTracks)
        // Rotation Z component increases monotonically from t=3.0 -> t=3.5 -> t=4.0 at full weight.
        assertTrue(atMidOutro.rotations["mHead"]!!.z > atLoopOut.rotations["mHead"]!!.z + 0.05f)
        assertTrue(atEndOutro.rotations["mHead"]!!.z > atMidOutro.rotations["mHead"]!!.z + 0.05f)
        assertEquals(1f, atEndOutro.jointWeights["mHead"] ?: 0f, 1e-4f)

        // Halfway through ease-out (t = 8.25s -> weight = 0.5).
        val midEaseOut = player.evaluate(nowSec = 8.25f) { loopWithOutro }
        assertEquals(0.5f, midEaseOut.jointWeights["mHead"] ?: 0f, 1e-3f)

        // Past ease-out (t = 8.55s -> expired and pruned).
        val finished = player.evaluate(nowSec = 8.55f) { loopWithOutro }
        assertFalse(finished.hasActiveKeyframeTracks)
        assertFalse(player.hasTracks())

        // Clip with loopOutPoint >= duration eases out immediately upon stop.
        val loopNoOutro = loopWithOutro.copy(loopOutPoint = 4.0f)
        val noOutroPlayer = AnimationPlayer()
        noOutroPlayer.syncActiveSequenced(listOf(loopId to 1), nowSec = 0f)
        assertTrue(noOutroPlayer.evaluate(nowSec = 2.0f) { loopNoOutro }.hasActiveKeyframeTracks)
        noOutroPlayer.syncActiveSequenced(emptyList(), nowSec = 2.0f)
        val immediateMidEase = noOutroPlayer.evaluate(nowSec = 2.25f) { loopNoOutro }
        assertEquals(0.5f, immediateMidEase.jointWeights["mHead"] ?: 0f, 1e-3f)
        assertFalse(noOutroPlayer.evaluate(nowSec = 2.55f) { loopNoOutro }.hasActiveKeyframeTracks)

        // Malformed asset with extreme duration and easeOutDuration is capped and expires cleanly.
        val malformed = loopWithOutro.copy(duration = 1_000_000f, loopOutPoint = 1.0f, easeOutDuration = 1_000_000f)
        val malformedPlayer = AnimationPlayer()
        malformedPlayer.syncActiveSequenced(listOf(loopId to 1), nowSec = 0f)
        assertTrue(malformedPlayer.evaluate(nowSec = 1.0f) { malformed }.hasActiveKeyframeTracks)
        malformedPlayer.syncActiveSequenced(emptyList(), nowSec = 1.0f)
        val cappedTotal = KeyframeAnim.MAX_SAFE_OUTRO_SEC * 2f + 1f
        assertFalse(
            "Malformed stopped looping clip must expire within capped outro+easeOut budget",
            malformedPlayer.evaluate(nowSec = 1.0f + cappedTotal) { malformed }.hasActiveKeyframeTracks,
        )
    }

    @Test
    fun localPreviewTrackDoesNotRestartOnUnrelatedServerUpdatesAndRestartsOnRetrigger() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val standId = UUID.randomUUID()
        val blinkId = UUID.randomUUID()
        val previewId = UUID.randomUUID()

        val previewAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1.0f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1.0f,
            loop = false,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, Quat.IDENTITY),
                        KeyframeAnim.RotKey(1.0f, Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())),
                    ),
                    positions = emptyList(),
                ),
            ),
        )
        val resolve: (UUID) -> KeyframeAnim? = { if (it == previewId) previewAnim else null }

        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(standId),
            animationSequences = listOf(standId to 10),
        )
        store.setLocalPreviewAnimation(avatarId, previewId)

        val player = AnimationPlayer()
        player.syncActiveSequenced(store.avatarAppearance(avatarId)!!.animationSequences, nowSec = 0.0f)
        val at0 = player.evaluate(nowSec = 0.0f, resolve = resolve).rotations["mHead"]!!
        assertEquals(0f, at0.z, 1e-4f)

        // Unrelated server blink packet arrives at t = 0.5s with a higher server sequence ID (50).
        store.applyAvatarAnimation(
            avatarId = avatarId,
            animations = listOf(standId, blinkId),
            animationSequences = listOf(standId to 10, blinkId to 50),
        )
        player.syncActiveSequenced(store.avatarAppearance(avatarId)!!.animationSequences, nowSec = 0.5f)

        // At t = 0.6s, preview must be at elapsed = 0.6s (not restarted to 0.1s).
        val expectedAt06 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (0.6 * Math.PI / 2.0).toFloat())
        val actualAt06 = player.evaluate(nowSec = 0.6f, resolve = resolve).rotations["mHead"]!!
        assertEquals("Preview must not reset on unrelated server packet", expectedAt06.z, actualAt06.z, 1e-3f)

        // Re-triggering preview explicitly at t = 0.7s must advance sequence ID and reset playback to t = 0.
        store.setLocalPreviewAnimation(avatarId, previewId)
        player.syncActiveSequenced(store.avatarAppearance(avatarId)!!.animationSequences, nowSec = 0.7f)
        val expectedAt01 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (0.1 * Math.PI / 2.0).toFloat())
        val actualAfterRetrigger = player.evaluate(nowSec = 0.8f, resolve = resolve).rotations["mHead"]!!
        assertEquals("Explicit re-trigger must reset preview to t=0", expectedAt01.z, actualAfterRetrigger.z, 1e-3f)
    }

    @Test
    fun sceneStoreAnimationEpochAdvancesOnAdvanceCallAndClear() {
        val store = SceneStore()
        assertEquals(0L, store.animationEpoch)
        store.advanceAnimationEpoch()
        assertEquals(1L, store.animationEpoch)
        store.clear()
        assertEquals(2L, store.animationEpoch)
    }

    @Test
    fun sequenceEpochRebasesTiebreaksWithoutPoppingActiveLoopsAndPreservesIntraEpochRejection() {
        val loopId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val loopHeadRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val peerHeadRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())

        // loopAnim drives mHead (for equal-priority tiebreak) and mTorso (ramping 0 -> +90Z over 1s
        // so we can verify active loops keep their phase across an epoch rebase without popping).
        val loopAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 1.0f,
            emoteName = "",
            loopInPoint = 0f,
            loopOutPoint = 1.0f,
            loop = true,
            easeInDuration = 0f,
            easeOutDuration = 0f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mHead",
                    priority = 4,
                    rotations = listOf(KeyframeAnim.RotKey(0f, loopHeadRot)),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, Quat.IDENTITY),
                        KeyframeAnim.RotKey(1.0f, loopHeadRot),
                    ),
                    positions = emptyList(),
                ),
            ),
        )
        val peerAnim = singleJointAnim(basePriority = 4, jointName = "mHead", rot = peerHeadRot)
        val resolve: (UUID) -> KeyframeAnim? = { id ->
            when (id) {
                loopId -> loopAnim
                peerId -> peerAnim
                else -> null
            }
        }

        val player = AnimationPlayer()
        player.syncActiveSequenced(listOf(loopId to 50), nowSec = 0.0f, sequenceEpoch = 0L)
        val poseAt04 = player.evaluate(nowSec = 0.4f, resolve = resolve)
        assertEquals(loopHeadRot.z, poseAt04.rotations["mHead"]!!.z, 1e-4f)

        // Within the same epoch, an out-of-order lower sequenceId for loopId must be ignored,
        // so loopId keeps seqId = 50 and still beats peerId at seqId = 20.
        player.syncActiveSequenced(listOf(loopId to 1, peerId to 20), nowSec = 0.5f, sequenceEpoch = 0L)
        val intraEpochPose = player.evaluate(nowSec = 0.5f, resolve = resolve)
        assertEquals(
            "Out-of-order lower seqId within the same epoch must be ignored",
            loopHeadRot.z,
            intraEpochPose.rotations["mHead"]!!.z,
            1e-4f,
        )
        assertEquals(0f, abs(intraEpochPose.rotations["mHead"]!!.x), 1e-4f)

        // Advancing sequenceEpoch rebases loopId from 50 -> 1 so peerId (seqId = 2) wins the
        // equal-priority mHead tiebreak while loopId continues smoothly on mTorso without popping.
        player.syncActiveSequenced(listOf(loopId to 1, peerId to 2), nowSec = 0.6f, sequenceEpoch = 1L)
        val rebasedPose = player.evaluate(nowSec = 0.7f, resolve = resolve)
        assertEquals(
            "Newer lower seqId must win equal-priority tiebreak after epoch rebase",
            peerHeadRot.x,
            rebasedPose.rotations["mHead"]!!.x,
            1e-4f,
        )
        val expectedTorsoAt07 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (0.7 * Math.PI / 2.0).toFloat())
        assertEquals(
            "Active looping track must not pop back to t=0 on epoch rebase",
            expectedTorsoAt07.z,
            rebasedPose.rotations["mTorso"]!!.z,
            1e-3f,
        )
    }

    @Test
    fun sequenceEpochRestartsCompletedOneShotHandlesDuplicateUuidsAndEmptyTransitionFrame() {
        val oneShotId = UUID.randomUUID()
        val dupAId = UUID.randomUUID()
        val dupBId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val rotZ = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val rotX = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 2.0).toFloat())

        val oneShotAnim = singleJointAnim(
            basePriority = 4,
            rot = rotZ,
            duration = 0.5f,
            loop = false,
            easeIn = 0f,
            easeOut = 0f,
        )
        val easingLoopAnim = singleJointAnim(
            basePriority = 4,
            rot = rotZ,
            duration = 1.0f,
            loop = true,
            easeIn = 0f,
            easeOut = 1.0f,
        )
        val peerAnim = singleJointAnim(basePriority = 4, rot = rotX)

        // 1. Completed one-shot ignores lower seqId in the same epoch, then restarts on epoch advance.
        val oneShotPlayer = AnimationPlayer()
        oneShotPlayer.syncActiveSequenced(listOf(oneShotId to 50), nowSec = 0.0f, sequenceEpoch = 0L)
        assertTrue(oneShotPlayer.evaluate(nowSec = 0.2f) { oneShotAnim }.hasActiveKeyframeTracks)
        assertFalse(oneShotPlayer.evaluate(nowSec = 0.6f) { oneShotAnim }.hasActiveKeyframeTracks)

        oneShotPlayer.syncActiveSequenced(listOf(oneShotId to 1), nowSec = 0.7f, sequenceEpoch = 0L)
        assertFalse(
            "Same-epoch lower seqId must not restart completed one-shot",
            oneShotPlayer.evaluate(nowSec = 0.8f) { oneShotAnim }.hasActiveKeyframeTracks,
        )

        oneShotPlayer.syncActiveSequenced(listOf(oneShotId to 1), nowSec = 1.0f, sequenceEpoch = 1L)
        assertTrue(
            "Completed one-shot must restart cleanly on epoch advance even with lower seqId",
            oneShotPlayer.evaluate(nowSec = 1.2f) { oneShotAnim }.hasActiveKeyframeTracks,
        )

        // 2. Intra-packet duplicate UUIDs during epoch rebase promote to the highest seqId in either order.
        val dupPlayer = AnimationPlayer()
        dupPlayer.syncActiveSequenced(listOf(dupAId to 50, dupBId to 50), nowSec = 0.0f, sequenceEpoch = 0L)
        dupPlayer.syncActiveSequenced(
            listOf(dupAId to 1, dupAId to 3, dupBId to 3, dupBId to 1, peerId to 2),
            nowSec = 0.5f,
            sequenceEpoch = 1L,
        )
        val dupAPose = dupPlayer.evaluate(nowSec = 0.6f) { id ->
            when (id) {
                dupAId -> easingLoopAnim
                peerId -> peerAnim
                else -> null
            }
        }
        assertEquals(
            "Ascending duplicate UUID (1 then 3) must promote to 3 and beat peer seqId 2",
            rotZ.z,
            dupAPose.rotations["mHead"]!!.z,
            1e-4f,
        )
        val dupBPose = dupPlayer.evaluate(nowSec = 0.6f) { id ->
            when (id) {
                dupBId -> easingLoopAnim
                peerId -> peerAnim
                else -> null
            }
        }
        assertEquals(
            "Descending duplicate UUID (3 then 1) must retain 3 and beat peer seqId 2",
            rotZ.z,
            dupBPose.rotations["mHead"]!!.z,
            1e-4f,
        )

        // 3. Empty sync frame at the start of a new epoch before the new simulator's packet still
        //    rebases an easing-out track cleanly when the subsequent packet arrives.
        val transitionPlayer = AnimationPlayer()
        transitionPlayer.syncActiveSequenced(listOf(dupAId to 50), nowSec = 0.0f, sequenceEpoch = 0L)
        assertTrue(transitionPlayer.evaluate(nowSec = 0.2f) { easingLoopAnim }.hasActiveKeyframeTracks)
        transitionPlayer.syncActiveSequenced(emptyList(), nowSec = 0.3f, sequenceEpoch = 1L)
        transitionPlayer.syncActiveSequenced(listOf(dupAId to 1, peerId to 2), nowSec = 0.35f, sequenceEpoch = 1L)
        val postEmptyPose = transitionPlayer.evaluate(nowSec = 0.4f) { id ->
            when (id) {
                dupAId -> easingLoopAnim
                peerId -> peerAnim
                else -> null
            }
        }
        assertEquals(
            "Easing-out track must rebase to seqId 1 after an empty epoch-transition frame",
            rotX.x,
            postEmptyPose.rotations["mHead"]!!.x,
            1e-4f,
        )
    }
}
