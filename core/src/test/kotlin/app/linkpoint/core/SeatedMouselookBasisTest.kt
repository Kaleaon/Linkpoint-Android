package app.linkpoint.core

import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SeatedMouselookBasisTest {

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float = 1e-4f, message: String = "") {
        assertEquals("$message (x)", expected.x, actual.x, eps)
        assertEquals("$message (y)", expected.y, actual.y, eps)
        assertEquals("$message (z)", expected.z, actual.z, eps)
    }

    private fun forwardOf(pose: CameraPose): Vec3 = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))

    @Test
    fun rotatingSeatBy90DegreesAroundZRotatesMonoAndStereoLookDir() {
        val avatarPos = Vec3(128f, 128f, 25f)
        val eyeHeight = 1.2f
        val rig = CameraRig()
        rig.updateSitFrame(avatarPos, Quat.IDENTITY)
        rig.updateSeatedAvatarRotation(Quat.IDENTITY)
        rig.toggleMouselook(avatarYaw = 0f)
        rig.pitch = 0f

        val initialMono = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        assertVec3Equals(Vec3(1f, 0f, 0f), forwardOf(initialMono), message = "Initial forward should be +X")
        assertVec3Equals(Vec3(0f, 0f, 1f), initialMono.up, message = "Initial up should be +Z")

        val rot90 = Quat.aroundZ((PI / 2.0).toFloat())
        rig.updateSitFrame(avatarPos, rot90)
        rig.updateSeatedAvatarRotation(rot90)

        val turnedMono = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        val (leftEye, rightEye) = rig.resolveStereoEyes(avatarPos, avatarEyeHeight = eyeHeight)

        assertVec3Equals(Vec3(0f, 1f, 0f), forwardOf(turnedMono), message = "Mono lookDir must rotate 90 deg to +Y")
        assertVec3Equals(Vec3(0f, 0f, 1f), turnedMono.up, message = "Level turn keeps +Z up")
        assertVec3Equals(Vec3(0f, 1f, 0f), forwardOf(leftEye), message = "Left stereo eye lookDir must rotate 90 deg")
        assertVec3Equals(Vec3(0f, 1f, 0f), forwardOf(rightEye), message = "Right stereo eye lookDir must rotate 90 deg")
        assertEquals("World yaw should track rotated seat heading", (PI / 2.0).toFloat(), rig.yaw, 1e-4f)
    }

    @Test
    fun pitchingAndRollingSeatBy45DegreesRotatesEyeOffsetAndUpVector() {
        val avatarPos = Vec3(100f, 110f, 30f)
        val eyeHeight = 1.4f
        val angle45 = (PI / 4.0).toFloat()

        // 1. Pitch 45 degrees around +Y.
        val pitchRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), angle45)
        val pitchRig = CameraRig()
        pitchRig.updateSitFrame(avatarPos, Quat.IDENTITY)
        pitchRig.updateSeatedAvatarRotation(Quat.IDENTITY)
        pitchRig.toggleMouselook(avatarYaw = 0f)
        pitchRig.pitch = 0f
        pitchRig.updateSitFrame(avatarPos, pitchRot)
        pitchRig.updateSeatedAvatarRotation(pitchRot)

        val pitchedMono = pitchRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        val expectedPitchedEye = avatarPos + pitchRot.rotate(Vec3(0f, 0f, eyeHeight))
        val expectedPitchedFwd = pitchRot.rotate(Vec3(1f, 0f, 0f))
        val expectedPitchedUp = pitchRot.rotate(Vec3(0f, 0f, 1f))
        assertVec3Equals(expectedPitchedEye, pitchedMono.eye, message = "Pitched eye must follow rotated avatar +Z")
        assertVec3Equals(expectedPitchedFwd, forwardOf(pitchedMono), message = "Pitched forward must follow seat pitch")
        assertVec3Equals(expectedPitchedUp, pitchedMono.up, message = "Pitched up must tilt by 45 deg")

        // 2. Roll 45 degrees around +X (banked vehicle).
        val rollRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), angle45)
        val rollRig = CameraRig()
        rollRig.updateSitFrame(avatarPos, Quat.IDENTITY)
        rollRig.updateSeatedAvatarRotation(Quat.IDENTITY)
        rollRig.toggleMouselook(avatarYaw = 0f)
        rollRig.pitch = 0f
        rollRig.updateSitFrame(avatarPos, rollRot)
        rollRig.updateSeatedAvatarRotation(rollRot)

        val rolledMono = rollRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        val (leftEye, rightEye) = rollRig.resolveStereoEyes(avatarPos, avatarEyeHeight = eyeHeight)
        val expectedRolledEye = avatarPos + rollRot.rotate(Vec3(0f, 0f, eyeHeight))
        val expectedRolledUp = rollRot.rotate(Vec3(0f, 0f, 1f))
        assertVec3Equals(expectedRolledEye, rolledMono.eye, message = "Banked eye must follow rotated avatar +Z")
        assertVec3Equals(Vec3(1f, 0f, 0f), forwardOf(rolledMono), message = "Banked forward stays +X")
        assertVec3Equals(expectedRolledUp, rolledMono.up, message = "Banked up must tilt by 45 deg")
        assertVec3Equals(expectedRolledUp, leftEye.up, message = "Left stereo up must inherit 45 deg bank")
        assertVec3Equals(expectedRolledUp, rightEye.up, message = "Right stereo up must inherit 45 deg bank")

        // Stereo eye separation must lie along the banked right axis (tilted in Z).
        val eyeSpan = (rightEye.eye - leftEye.eye).normalized()
        val expectedRight = rollRot.rotate(Vec3(0f, -1f, 0f))
        assertVec3Equals(expectedRight, eyeSpan, message = "Stereo IPD axis must follow banked right vector")
    }

    @Test
    fun touchDragAndGyroPanRelativeToSeatFrameWithZeroDriftWhileTurning() {
        val avatarPos = Vec3(50f, 60f, 22f)
        val rig = CameraRig()
        rig.updateSitFrame(avatarPos, Quat.IDENTITY)
        rig.updateSeatedAvatarRotation(Quat.IDENTITY)
        rig.toggleMouselook(avatarYaw = 0f)
        rig.pitch = 0f

        // Touch drag inside cockpit.
        rig.handleTouchDrag(deltaXPx = -50f, deltaYPx = -25f)
        val expectedLocalYawAfterDrag = 50f * 0.006f
        val expectedLocalPitchAfterDrag = 25f * 0.004f

        // Gyro delta inside cockpit.
        rig.applyGyroDelta(deltaYaw = 0.15f, deltaPitch = -0.05f)
        val expectedLocalYaw = expectedLocalYawAfterDrag + 0.15f
        val expectedLocalPitch = expectedLocalPitchAfterDrag - 0.05f

        // Spin vehicle through 36 incremental turns (total 360 deg + 90 deg = 450 deg).
        val stepAngle = (PI / 18.0).toFloat()
        for (i in 1..45) {
            val rot = Quat.aroundZ(stepAngle * i)
            rig.updateSitFrame(avatarPos, rot)
            rig.updateSeatedAvatarRotation(rot)
        }

        val finalRot = Quat.aroundZ(stepAngle * 45)
        val pose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        val cp = cos(expectedLocalPitch)
        val expectedLocalDir = Vec3(cos(expectedLocalYaw) * cp, sin(expectedLocalYaw) * cp, sin(expectedLocalPitch))
        val expectedWorldDir = finalRot.rotate(expectedLocalDir).normalized()
        assertVec3Equals(expectedWorldDir, forwardOf(pose), eps = 1e-3f, message = "Zero drift after 45 seat turns")
    }

    @Test
    fun sitStandAndOrbitMouselookTransitionsPreserveViewDirectionWithoutSnapping() {
        val avatarPos = Vec3(128f, 128f, 25f)
        val seatRot = Quat.fromEulerDegrees(xDeg = 15f, yDeg = -20f, zDeg = 60f)

        // 1. Seated ORBIT -> MOUSELOOK -> ORBIT preserves world look direction.
        val rig = CameraRig()
        rig.updateSitFrame(avatarPos, seatRot)
        rig.updateSeatedAvatarRotation(seatRot)
        rig.yaw = 0.8f
        rig.pitch = 0.25f

        val orbitBefore = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        val orbitFwdBefore = forwardOf(orbitBefore)

        rig.toggleMouselook() // avatarYaw = null preserves current view direction
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        val mouselookPose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        assertVec3Equals(orbitFwdBefore, forwardOf(mouselookPose), eps = 1e-3f, message = "ORBIT->MOUSELOOK must not snap")

        // Turn seat by +30 deg around Z while in mouselook, then exit to ORBIT.
        val turnedRot = Quat.aroundZ((PI / 6.0).toFloat()) * seatRot
        rig.updateSitFrame(avatarPos, turnedRot)
        rig.updateSeatedAvatarRotation(turnedRot)
        val mouselookTurnedFwd = forwardOf(rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))

        rig.toggleMouselook()
        assertEquals(CameraMode.ORBIT, rig.mode)
        val orbitAfter = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        assertVec3Equals(mouselookTurnedFwd, forwardOf(orbitAfter), eps = 1e-3f, message = "MOUSELOOK->ORBIT must not snap")

        // 2. Standing MOUSELOOK -> sit -> turn -> stand preserves world look direction cleanly.
        val standRig = CameraRig()
        standRig.toggleMouselook(avatarYaw = 1.1f)
        standRig.pitch = 0.2f
        val standingFwdBefore = forwardOf(standRig.resolveMono(avatarPos, avatarEyeHeight = 1.62f))

        standRig.updateSitFrame(avatarPos, seatRot)
        standRig.updateSeatedAvatarRotation(seatRot)
        val seatedFwdRightAfterSit = forwardOf(standRig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))
        assertVec3Equals(standingFwdBefore, seatedFwdRightAfterSit, eps = 1e-3f, message = "Sitting while in mouselook must not snap")

        standRig.updateSitFrame(avatarPos, turnedRot)
        standRig.updateSeatedAvatarRotation(turnedRot)
        val seatedFwdBeforeStand = forwardOf(standRig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))

        standRig.clearSitCamera()
        assertNull(standRig.seatedAvatarRotation)
        assertNull(standRig.sitFrameRotation)
        val standingFwdAfterStand = forwardOf(standRig.resolveMono(avatarPos, avatarEyeHeight = 1.62f))
        assertVec3Equals(seatedFwdBeforeStand, standingFwdAfterStand, eps = 1e-3f, message = "Standing up via clearSitCamera must not snap")
        assertVec3Equals(Vec3(0f, 0f, 1f), standRig.resolveMono(avatarPos, avatarEyeHeight = 1.62f).up, message = "Standing mouselook restores world +Z up")
    }

    @Test
    fun fallbackToSitFrameRotationWhenAvatarRotationUnavailableDoesNotSnap() {
        val avatarPos = Vec3(100f, 100f, 25f)
        val seatRot = Quat.aroundZ((PI / 2.0).toFloat())
        val avatarRot = Quat.aroundZ(PI.toFloat()) // Avatar sits facing -X on a +Y seat

        val rig = CameraRig()
        rig.updateSitFrame(avatarPos, seatRot)
        rig.updateSeatedAvatarRotation(avatarRot)
        rig.toggleMouselook()
        rig.yaw = PI.toFloat()
        rig.pitch = 0f

        val withAvatarFwd = forwardOf(rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))
        assertVec3Equals(Vec3(-1f, 0f, 0f), withAvatarFwd)

        // Avatar transform temporarily drops out -> falls back to sitFrameRotation without snapping.
        rig.updateSeatedAvatarRotation(null)
        assertNull(rig.seatedAvatarRotation)
        val fallbackFwd = forwardOf(rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))
        assertVec3Equals(withAvatarFwd, fallbackFwd, eps = 1e-3f, message = "Fallback to sitFrameRotation must not snap")

        // Seat rotates by +45 deg while in fallback mode -> lookDir rotates by +45 deg.
        val seatRot2 = Quat.aroundZ((3.0 * PI / 4.0).toFloat())
        rig.updateSitFrame(avatarPos, seatRot2)
        val turnedFallbackFwd = forwardOf(rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f))
        val expectedTurned = Quat.aroundZ((PI / 4.0).toFloat()).rotate(withAvatarFwd)
        assertVec3Equals(expectedTurned, turnedFallbackFwd, eps = 1e-3f, message = "Fallback seat rotation must rotate lookDir")
    }

    @Test
    fun withRollComposesRelativeToBankedSeatedMouselookUpAndStereoEyes() {
        val avatarPos = Vec3(128f, 128f, 25f)
        val bank30 = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (PI / 6.0).toFloat())

        val rig = CameraRig()
        rig.updateSitFrame(avatarPos, Quat.IDENTITY)
        rig.updateSeatedAvatarRotation(Quat.IDENTITY)
        rig.toggleMouselook(avatarYaw = 0f)
        rig.pitch = 0f
        rig.updateSitFrame(avatarPos, bank30)
        rig.updateSeatedAvatarRotation(bank30)

        // Add Phototools roll of +30 deg around forward (+X):
        // Note: right = fwd x up = (1,0,0) x (0,0,1) = (0,-1,0), so +30 deg roll rotates up from +Z toward -Y,
        // which matches +30 deg around +X (right-hand rule around +X rotates +Z toward -Y).
        // Total tilt from +Z toward -Y should be 30 + 30 = 60 deg!
        rig.rollDegrees = 30f
        val mono = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        val (leftEye, rightEye) = rig.resolveStereoEyes(avatarPos, avatarEyeHeight = 1.2f)

        val expectedUp = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (PI / 3.0).toFloat()).rotate(Vec3(0f, 0f, 1f))
        assertVec3Equals(expectedUp, mono.up, eps = 1e-3f, message = "withRoll must compose on top of banked seated up")
        assertVec3Equals(expectedUp, leftEye.up, eps = 1e-3f, message = "Left stereo eye must reflect composed bank + roll")
        assertVec3Equals(expectedUp, rightEye.up, eps = 1e-3f, message = "Right stereo eye must reflect composed bank + roll")
    }

    @Test
    fun nonFiniteAndUnnormalizedQuaternionsAreGuardedAndCopyFromPreservesState() {
        val avatarPos = Vec3(128f, 128f, 25f)
        val rig = CameraRig()
        rig.toggleMouselook(avatarYaw = 0f)
        rig.pitch = 0f

        // Non-finite and zero quaternions are rejected safely.
        rig.updateSitFrame(avatarPos, Quat(Float.NaN, 0f, 0f, 1f))
        assertNull(rig.sitFrameRotation)
        rig.updateSeatedAvatarRotation(Quat(Float.POSITIVE_INFINITY, 0f, 0f, 1f))
        assertNull(rig.seatedAvatarRotation)
        rig.updateSeatedAvatarRotation(Quat(0f, 0f, 0f, 0f))
        assertNull(rig.seatedAvatarRotation)

        val safePose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        assertTrue(safePose.eye.x.isFinite() && safePose.eye.y.isFinite() && safePose.eye.z.isFinite())
        assertTrue(safePose.up.x.isFinite() && safePose.up.y.isFinite() && safePose.up.z.isFinite())

        // Unnormalized valid quaternion is normalized cleanly.
        val unnormalized = Quat(0f, 0f, 2f, 2f) // 90 deg around +Z, scaled by 2*sqrt(2)
        rig.updateSitFrame(avatarPos, unnormalized)
        rig.updateSeatedAvatarRotation(unnormalized)
        val expectedNorm = unnormalized.normalized()
        assertEquals(expectedNorm.z, rig.seatedAvatarRotation!!.z, 1e-5f)
        assertEquals(expectedNorm.w, rig.seatedAvatarRotation!!.w, 1e-5f)

        // copyFrom preserves seatedAvatarRotation and seated mouselook local state.
        val copied = CameraRig()
        copied.copyFrom(rig)
        assertEquals(rig.seatedAvatarRotation, copied.seatedAvatarRotation)
        val origPose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        val copiedPose = copied.resolveMono(avatarPos, avatarEyeHeight = 1.2f)
        assertVec3Equals(origPose.eye, copiedPose.eye, message = "copyFrom must preserve seated eye")
        assertVec3Equals(origPose.center, copiedPose.center, message = "copyFrom must preserve seated center")
        assertVec3Equals(origPose.up, copiedPose.up, message = "copyFrom must preserve seated up")
    }
}
