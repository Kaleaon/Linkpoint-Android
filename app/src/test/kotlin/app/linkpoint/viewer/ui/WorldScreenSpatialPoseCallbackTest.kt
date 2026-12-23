package app.linkpoint.viewer.ui

import app.linkpoint.core.AgentUpdateCoordinator
import app.linkpoint.core.LookAtPrivacyPolicy
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class WorldScreenSpatialPoseCallbackTest {
    private data class RecordedSoundPose(
        val eye: Vec3,
        val center: Vec3,
        val avatarPos: Vec3,
    )

    private data class RecordedSessionPose(
        val eye: Vec3,
        val center: Vec3,
        val up: Vec3,
    )

    @Test
    fun bindSpatialPoseCallbackForwardsRolledCameraPoseToSessionAndAudio() {
        val engine = FakeWorldRenderEngine()
        val soundPoses = mutableListOf<RecordedSoundPose>()
        val sessionPoses = mutableListOf<RecordedSessionPose>()

        bindSpatialPoseCallback(
            engine = engine,
            updateSoundPose = { eye, center, avatarPos ->
                soundPoses += RecordedSoundPose(eye, center, avatarPos)
            },
            updateSessionCameraPose = { eye, center, up ->
                sessionPoses += RecordedSessionPose(eye, center, up)
            },
        )

        val avatarPos = Vec3(128f, 128f, 25f)
        val rig = CameraRig()
        rig.rollDegrees = 25f
        val rolledPose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.7f)

        val callback = engine.onSpatialPoseUpdated
        assertNotNull("bindSpatialPoseCallback must register onSpatialPoseUpdated", callback)
        callback!!.invoke(rolledPose, avatarPos)

        assertEquals(1, soundPoses.size)
        assertEquals(rolledPose.eye, soundPoses[0].eye)
        assertEquals(rolledPose.center, soundPoses[0].center)
        assertEquals(avatarPos, soundPoses[0].avatarPos)

        assertEquals(1, sessionPoses.size)
        assertEquals(rolledPose.eye, sessionPoses[0].eye)
        assertEquals(rolledPose.center, sessionPoses[0].center)
        assertEquals(rolledPose.up, sessionPoses[0].up)
        assertTrue("rolled pose.up must not fall back to level Z-up", sessionPoses[0].up.z < 0.95f)
    }

    @Test
    fun gyroViewfinderRollPropagatesThroughSpatialPoseCallbackIntoAgentUpdateCoordinator() {
        val engine = FakeWorldRenderEngine()
        val now = AtomicLong(2_000L)
        val coordinator = AgentUpdateCoordinator(clock = { now.get() }, minUpdateIntervalMs = 100L)
        val emissions = mutableListOf<Boolean>()

        bindSpatialPoseCallback(
            engine = engine,
            updateSoundPose = { _, _, _ -> },
            updateSessionCameraPose = { eye, center, up ->
                emissions += coordinator.updateCameraPose(eye = eye, center = center, up = up)
            },
        )

        val avatarPos = Vec3(128f, 128f, 25f)
        val rig = CameraRig()
        rig.beginGyroViewfinder()
        val levelPose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.7f)
        engine.onSpatialPoseUpdated!!.invoke(levelPose, avatarPos)
        assertEquals(listOf(true), emissions)

        // Tilt device in gyro viewfinder mode (roll-only delta).
        rig.applyGyroViewfinderDelta(
            deltaYawRad = 0f,
            deltaPitchRad = 0f,
            deltaRollDeg = -30f,
            applyRoll = true,
        )
        val rolledPose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.7f)
        now.addAndGet(150L)
        engine.onSpatialPoseUpdated!!.invoke(rolledPose, avatarPos)

        assertEquals(listOf(true, true), emissions)
        val snap = coordinator.currentSnapshot!!
        assertEquals(rolledPose.up.normalized().x, snap.upAxis.x, 1e-3f)
        assertEquals(rolledPose.up.normalized().y, snap.upAxis.y, 1e-3f)
        assertEquals(rolledPose.up.normalized().z, snap.upAxis.z, 1e-3f)
        val rotatedUp = snap.headRotation.rotate(Vec3(0f, 0f, 1f))
        assertEquals(snap.upAxis.x, rotatedUp.x, 1e-3f)
        assertEquals(snap.upAxis.y, rotatedUp.y, 1e-3f)
        assertEquals(snap.upAxis.z, rotatedUp.z, 1e-3f)

        // LookAt privacy neutralizes outgoing camera roll to level avatar heading.
        val privatePolicy = LookAtPrivacyPolicy(dontSendLookAtToOthers = true, dontSendAnyLookAt = false)
        val privateCoord = AgentUpdateCoordinator(clock = { now.get() }, minUpdateIntervalMs = 100L)
        assertTrue(
            privateCoord.updateCameraPose(
                eye = levelPose.eye,
                center = levelPose.center,
                up = levelPose.up,
                bodyYaw = 0.5f,
                lookAtPrivacy = privatePolicy,
            ),
        )
        now.addAndGet(150L)
        assertFalse(
            privateCoord.updateCameraPose(
                eye = rolledPose.eye,
                center = rolledPose.center,
                up = rolledPose.up,
                bodyYaw = 0.5f,
                lookAtPrivacy = privatePolicy,
            ),
        )
        val resolvedPrivate =
            privateCoord.resolveSnapshot(
                fallbackPosition = avatarPos,
                bodyYaw = 0.5f,
                lookAtPrivacy = privatePolicy,
            )
        assertEquals(0f, resolvedPrivate.upAxis.x, 1e-4f)
        assertEquals(0f, resolvedPrivate.upAxis.y, 1e-4f)
        assertEquals(1f, resolvedPrivate.upAxis.z, 1e-4f)
    }
}
