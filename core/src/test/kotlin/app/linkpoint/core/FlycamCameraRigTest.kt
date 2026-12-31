package app.linkpoint.core

import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraBookmarkCodec
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.math.PI
import kotlin.math.abs

class FlycamCameraRigTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(15)

    private val avatarPos = Vec3(128f, 128f, 25f)

    private fun Vec3.vecLen(): Float = kotlin.math.sqrt(x * x + y * y + z * z)

    private fun Vec3.vecNorm(): Vec3 {
        val l = vecLen()
        return if (l > 1e-6f) Vec3(x / l, y / l, z / l) else Vec3.ZERO
    }

    @Test
    fun modePropertiesAreDecoupledAndDoNotCoupleAvatarHeading() {
        assertTrue(CameraMode.FLYCAM.isDecoupled)
        assertFalse(CameraMode.FLYCAM.couplesAvatarHeading)
        assertEquals("Flycam", CameraMode.FLYCAM.label)
    }

    @Test
    fun enteringFlycamFromAllModesProducesZeroVisualJump() {
        val modes = listOf(
            CameraMode.ORBIT,
            CameraMode.FOCUS,
            CameraMode.FREE_PAN,
            CameraMode.MOUSELOOK,
        )
        for (startMode in modes) {
            val rig = CameraRig()
            rig.yaw = 0.65f
            rig.pitch = -0.22f
            rig.distance = 6.5f
            rig.rollDegrees = 7f
            when (startMode) {
                CameraMode.ORBIT -> rig.mode = CameraMode.ORBIT

                CameraMode.FOCUS -> {
                    rig.focusOn(
                        CameraFocusTarget(
                            localId = 42L,
                            fallbackPosition = Vec3(135f, 132f, 27f),
                            displayName = "Target",
                        ),
                    )
                }

                CameraMode.FREE_PAN -> {
                    rig.mode = CameraMode.FREE_PAN
                    rig.freeOffset = Vec3(3f, -2f, 1.5f)
                }

                CameraMode.MOUSELOOK -> rig.mode = CameraMode.MOUSELOOK

                CameraMode.FLYCAM -> Unit
            }

            val poseBefore = rig.resolveMono(avatarPos)
            val entered = rig.toggleFlycam(avatarYaw = 0.4f)
            assertTrue("Expected FLYCAM entry from $startMode", entered)
            assertEquals(CameraMode.FLYCAM, rig.mode)

            val poseAfter = rig.resolveMono(avatarPos)
            val eyeDelta = (poseAfter.eye - poseBefore.eye).vecLen()
            assertTrue("Eye jumped by $eyeDelta m from $startMode", eyeDelta <= 1e-3f)

            val fwdBefore = (poseBefore.center - poseBefore.eye).vecNorm()
            val fwdAfter = (poseAfter.center - poseAfter.eye).vecNorm()
            val dot = fwdBefore.dot(fwdAfter)
            assertTrue("Look direction shifted (dot=$dot) from $startMode", dot >= 0.9999f)
            assertTrue("Up vector shifted from $startMode", poseBefore.up.dot(poseAfter.up) >= 0.9999f)
        }
    }

    @Test
    fun stepFlycamMovesAlongAllSixDofAxesAndRespectsFeathering() {
        val snappyRig = CameraRig()
        snappyRig.flycamSpeedMetersPerSec = 10f
        snappyRig.flycamFeathering = 0f
        snappyRig.flycamAutoLeveling = false
        snappyRig.yaw = 0f
        snappyRig.pitch = 0f
        val _ = snappyRig.resolveMono(avatarPos)
        assertTrue(snappyRig.toggleFlycam())
        val startEye = snappyRig.flycamEyePosition

        // Forward (+X when yaw=0, pitch=0)
        snappyRig.stepFlycam(dtSeconds = 0.1f, forwardInput = 1f)
        assertTrue("Expected +X forward movement", snappyRig.flycamEyePosition.x > startEye.x + 0.9f)

        // Strafe right (-Y when yaw=0, forward=+X, up=+Z -> right = forward x up = (0, -1, 0))
        val afterFwd = snappyRig.flycamEyePosition
        snappyRig.stepFlycam(dtSeconds = 0.1f, strafeRightInput = 1f)
        assertTrue("Expected -Y strafe-right movement", snappyRig.flycamEyePosition.y < afterFwd.y - 0.9f)

        // Vertical up (+Z)
        val afterStrafe = snappyRig.flycamEyePosition
        snappyRig.stepFlycam(dtSeconds = 0.1f, verticalInput = 1f)
        assertTrue("Expected +Z vertical movement", snappyRig.flycamEyePosition.z > afterStrafe.z + 0.9f)

        // Angular yaw, pitch, roll, and FOV zoom
        val yaw0 = snappyRig.yaw
        val pitch0 = snappyRig.pitch
        val roll0 = snappyRig.rollDegrees
        val fov0 = snappyRig.fovDegrees
        snappyRig.stepFlycam(
            dtSeconds = 0.1f,
            yawInput = 1f,
            pitchInput = 1f,
            rollInput = 1f,
            zoomInput = 1f,
        )
        assertTrue("Expected positive yawInput to increase yaw", snappyRig.yaw > yaw0 + 0.05f)
        assertTrue("Expected pitch up to increase pitch", snappyRig.pitch > pitch0 + 0.05f)
        assertTrue("Expected roll right to increase roll", snappyRig.rollDegrees > roll0 + 1f)
        assertTrue("Expected zoom in to decrease FOV", snappyRig.fovDegrees < fov0 - 1f)

        // Damped feathering coasts smoothly after input release
        val featheredRig = CameraRig()
        featheredRig.flycamSpeedMetersPerSec = 10f
        featheredRig.flycamFeathering = 0.8f
        featheredRig.yaw = 0f
        featheredRig.pitch = 0f
        val _ = featheredRig.resolveMono(avatarPos)
        assertTrue(featheredRig.toggleFlycam())
        val eye0 = featheredRig.flycamEyePosition
        featheredRig.stepFlycam(dtSeconds = 0.1f, forwardInput = 1f)
        val eyeAfterImpulse = featheredRig.flycamEyePosition
        val impulseDist = (eyeAfterImpulse - eye0).vecLen()
        assertTrue("Feathered step should be smaller than instant 1m step: $impulseDist", impulseDist in 0.05f..0.9f)

        // Releasing input should continue coasting forward
        featheredRig.stepFlycam(dtSeconds = 0.1f, forwardInput = 0f)
        val eyeAfterCoast = featheredRig.flycamEyePosition
        assertTrue("Expected smooth coasting after release", eyeAfterCoast.x > eyeAfterImpulse.x + 0.05f)
    }

    @Test
    fun autoLevelingDecaysRollTowardZeroWhenNoRollInput() {
        val rig = CameraRig()
        rig.flycamAutoLeveling = true
        rig.flycamFeathering = 0.2f
        val _ = rig.resolveMono(avatarPos)
        assertTrue(rig.toggleFlycam())
        rig.rollDegrees = 25f

        repeat(20) {
            rig.stepFlycam(dtSeconds = 0.05f)
        }
        assertTrue("Expected roll to decay toward 0, got ${rig.rollDegrees}", abs(rig.rollDegrees) < 5f)
    }

    @Test
    fun resolveMovementStepSuppressesAvatarMovementInFlycam() {
        val step = CameraRig.resolveMovementStep(
            mode = CameraMode.FLYCAM,
            cameraYaw = 1.2f,
            lockedYawOffset = 0f,
            currentAvatarYaw = 0.3f,
            lastDispatchedAvatarYaw = 0.3f,
            hasMovementInput = true,
            explicitTurn = 1,
            stateChanged = true,
            moveRefreshDue = true,
            autoPilotIdle = true,
            cameraTurnPulseActive = false,
        )
        assertFalse(step.shouldDispatch)
        assertEquals(0, step.effectiveTurn)
        assertFalse(step.headingChangedFromCamera)
        assertEquals(0.3f, step.avatarYaw, 1e-6f)
    }

    @Test
    fun rlvaCamUnlockAndForcedMouselookBlockAndExitFlycam() {
        val rig = CameraRig()
        val _ = rig.resolveMono(avatarPos)
        assertTrue(rig.toggleFlycam())
        assertEquals(CameraMode.FLYCAM, rig.mode)

        // @camunlock=n exits Flycam immediately to ORBIT
        rig.cameraUnlockAllowed = false
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertFalse("Flycam must not activate when @camunlock=n", rig.toggleFlycam())
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Clear @camunlock=n -> Flycam can activate again
        rig.cameraUnlockAllowed = true
        assertTrue(rig.toggleFlycam())
        assertEquals(CameraMode.FLYCAM, rig.mode)

        // @camdistmax:0=n (forced mouselook) exits Flycam immediately to MOUSELOOK
        rig.applyDistanceLimits(minMeters = null, maxMeters = 0f)
        assertTrue(rig.isMouselookForced())
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse("Flycam must not activate when forced mouselook is active", rig.toggleFlycam())
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
    }

    @Test
    fun rlvaDistanceFovAndConstraintPlaneClampFlycamPose() {
        val rig = CameraRig()
        rig.flycamSpeedMetersPerSec = 25f
        rig.flycamFeathering = 0f
        rig.yaw = 0f
        rig.pitch = 0f
        val _ = rig.resolveMono(avatarPos)
        assertTrue(rig.toggleFlycam())

        rig.applyDistanceLimits(minMeters = null, maxMeters = 5f)
        rig.applyZoomLimits(minZoomFactor = 1.5f, maxZoomFactor = null)

        // Fly far forward and try to zoom out past RLVa limit
        repeat(20) {
            rig.stepFlycam(dtSeconds = 0.1f, forwardInput = 1f, zoomInput = -1f)
        }
        val head = Vec3(avatarPos.x, avatarPos.y, avatarPos.z + 1.62f)
        val pose = rig.resolveMono(avatarPos)
        val distFromHead = (pose.eye - head).vecLen()
        assertTrue("Expected Flycam eye clamped to <= 5.05m from head, got $distFromHead", distFromHead <= 5.05f)

        // Check FOV respects RLVa zoom min (max FOV = 60 / 1.5 = 40 deg)
        assertTrue(
            "Expected Flycam FOV clamped by @camzoommin:1.5, got ${pose.fovYDegrees}",
            pose.fovYDegrees <= 40.5f,
        )

        // Check script camera constraint plane (x <= avatarPos.x + 2)
        rig.applyDistanceLimits(minMeters = null, maxMeters = null)
        rig.applyZoomLimits(minZoomFactor = null, maxZoomFactor = null)
        // Plane equation: normal.dot(p) + w >= 0 => (-1, 0, 0) . p + (avatarPos.x + 2) >= 0 => p.x <= avatarPos.x + 2
        rig.applyCameraConstraint(Vec4(-1f, 0f, 0f, avatarPos.x + 2f))
        repeat(10) {
            rig.stepFlycam(dtSeconds = 0.1f, forwardInput = 1f)
        }
        val constrainedPose = rig.resolveMono(avatarPos)
        assertTrue(
            "Expected Flycam eye clamped by constraint plane x <= ${avatarPos.x + 2.05f}, got ${constrainedPose.eye.x}",
            constrainedPose.eye.x <= avatarPos.x + 2.05f,
        )
    }

    @Test
    fun flycamBookmarkPersistsAndRestoresEyePosition() {
        val eye = Vec3(142.5f, 118.25f, 34.75f)
        val bookmark = CameraBookmark(
            id = "flycam-shot-1",
            name = "Aerial Plaza",
            yaw = (PI / 3.0).toFloat(),
            pitch = -0.35f,
            distance = 4f,
            fovDegrees = 48f,
            mode = CameraMode.FLYCAM,
            rollDegrees = -6f,
            flycamEyePosition = eye,
        )

        val encoded = CameraBookmarkCodec.encode(listOf(bookmark))
        val decoded = CameraBookmarkCodec.decode(encoded)
        assertEquals(1, decoded.size)
        val restored = decoded.first()
        assertEquals(CameraMode.FLYCAM, restored.mode)
        val restoredEye = requireNotNull(restored.flycamEyePosition)
        assertEquals(eye.x, restoredEye.x, 1e-3f)
        assertEquals(eye.y, restoredEye.y, 1e-3f)
        assertEquals(eye.z, restoredEye.z, 1e-3f)

        val rig = CameraRig()
        rig.applyBookmark(restored)
        assertEquals(CameraMode.FLYCAM, rig.mode)
        val pose = rig.resolveMono(avatarPos)
        assertEquals(eye.x, pose.eye.x, 1e-3f)
        assertEquals(eye.y, pose.eye.y, 1e-3f)
        assertEquals(eye.z, pose.eye.z, 1e-3f)
        assertEquals(48f, pose.fovYDegrees, 1e-3f)
        assertEquals(-6f, rig.rollDegrees, 1e-3f)
    }
}
