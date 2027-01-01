package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class AvatarLimbIkSolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun solveLimbReachesReachableTargetsForAllFourLimbsWithoutInversion() {
        val restPose = AvatarRig.computePose(AvatarRig.REST_HEIGHT)

        val targets = mapOf(
            IkLimb.LEFT_ARM to (restPose.jointPosition("mShoulderLeft") + Vec3(0.18f, 0.16f, -0.22f)),
            IkLimb.RIGHT_ARM to (restPose.jointPosition("mShoulderRight") + Vec3(0.18f, -0.16f, -0.22f)),
            IkLimb.LEFT_LEG to (restPose.jointPosition("mAnkleLeft") + Vec3(0.06f, 0f, 0.18f)),
            IkLimb.RIGHT_LEG to (restPose.jointPosition("mAnkleRight") + Vec3(0.06f, 0f, 0.18f)),
        )

        for ((limb, target) in targets) {
            val solution = AvatarLimbIkSolver.solveLimb(limb, target, restPose)
            assertTrue("$limb should reach target within tolerance", solution.reachedWithinTolerance)
            assertWithinBounds(solution.upperRotation)
            assertWithinBounds(solution.midRotation)

            val posed = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                poserOverrides = AvatarPoser.toQuaternionMap(
                    AvatarPoseState(enabled = true, rotations = solution.toRotationMap()),
                ),
            )
            val actualEffector = posed.jointPosition(limb.effectorBone)
            val errorMeters = (actualEffector - target).length()
            assertTrue(
                "$limb effector error $errorMeters m exceeded 0.04m (expected=$target, actual=$actualEffector)",
                errorMeters < 0.04f,
            )

            // Verify anatomical bend direction: knees must bend forward (+X), elbows must not invert forward.
            val midPos = posed.jointPosition(limb.midBone)
            val upperPos = posed.jointPosition(limb.upperBone)
            val chordMid = (upperPos + actualEffector) * 0.5f
            if (limb.isLeg) {
                assertTrue(
                    "$limb knee should bend forward (+X): midX=${midPos.x}, chordX=${chordMid.x}",
                    midPos.x > chordMid.x,
                )
            } else {
                assertTrue(
                    "$limb elbow should bend backward (-X): midX=${midPos.x}, chordX=${chordMid.x}",
                    midPos.x < chordMid.x,
                )
            }
        }
    }

    @Test
    fun solveLimbClampsUnreachableFarAndNearTargetsWithoutNaN() {
        val restPose = AvatarRig.computePose(AvatarRig.REST_HEIGHT)
        val shoulder = restPose.jointPosition("mShoulderLeft")

        val tooFar = AvatarLimbIkSolver.solveLimb(
            limb = IkLimb.LEFT_ARM,
            targetAvatarLocal = shoulder + Vec3(5f, 5f, 5f),
            avatarPose = restPose,
        )
        assertFalse(tooFar.reachedWithinTolerance)
        assertWithinBounds(tooFar.upperRotation)
        assertWithinBounds(tooFar.midRotation)

        val tooClose = AvatarLimbIkSolver.solveLimb(
            limb = IkLimb.LEFT_ARM,
            targetAvatarLocal = shoulder,
            avatarPose = restPose,
        )
        assertFalse(tooClose.reachedWithinTolerance)
        assertWithinBounds(tooClose.upperRotation)
        assertWithinBounds(tooClose.midRotation)

        val nanInput = AvatarLimbIkSolver.solveLimb(
            limb = IkLimb.RIGHT_LEG,
            targetAvatarLocal = Vec3(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            avatarPose = restPose,
        )
        assertWithinBounds(nanInput.upperRotation)
        assertWithinBounds(nanInput.midRotation)
    }

    @Test
    fun solveGroundedLegKeepsAnkleAnchoredWhenPelvisCrouchesAndTilts() {
        val initialPoseState = AvatarPoseState(enabled = true)
        val leftAnchor = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.LEFT_LEG, initialPoseState)
        val rightAnchor = AvatarLimbIkSolver.computeEffectorPosition(IkLimb.RIGHT_LEG, initialPoseState)

        // Crouch pelvis by -0.045m and tilt pitch/roll slightly.
        val crouchedState = initialPoseState.copy(
            rotations = mapOf("mPelvis" to BoneRotationDeg(pitchDeg = 12f, yawDeg = 0f, rollDeg = 6f)),
            positions = mapOf("mPelvis" to BonePositionOffset(x = 0f, y = 0f, z = -0.045f)),
        )
        val leftSol = AvatarLimbIkSolver.solveGroundedLeg(IkLimb.LEFT_LEG, leftAnchor, crouchedState)
        val rightSol = AvatarLimbIkSolver.solveGroundedLeg(IkLimb.RIGHT_LEG, rightAnchor, crouchedState)

        val finalState = AvatarPoser.withBoneRotations(
            state = crouchedState,
            rotations = leftSol.toRotationMap() + rightSol.toRotationMap(),
            applyMirror = false,
        )
        val finalPose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            poserOverrides = AvatarPoser.toQuaternionMap(finalState),
            poserPositionOverrides = AvatarPoser.toPositionOffsetMap(finalState),
        )
        val leftErr = (finalPose.jointPosition("mAnkleLeft") - leftAnchor).length()
        val rightErr = (finalPose.jointPosition("mAnkleRight") - rightAnchor).length()
        assertTrue("Left ankle drift $leftErr m should stay under 0.04m", leftErr < 0.04f)
        assertTrue("Right ankle drift $rightErr m should stay under 0.04m", rightErr < 0.04f)
        assertEquals(IkLimb.LEFT_LEG, IkLimb.forEffectorBone("mAnkleLeft"))
    }

    private fun assertWithinBounds(rot: BoneRotationDeg) {
        assertTrue("pitchDeg must be finite: $rot", rot.pitchDeg.isFinite())
        assertTrue("yawDeg must be finite: $rot", rot.yawDeg.isFinite())
        assertTrue("rollDeg must be finite: $rot", rot.rollDeg.isFinite())
        assertTrue("pitchDeg out of range: $rot", abs(rot.pitchDeg) <= 120.001f)
        assertTrue("yawDeg out of range: $rot", abs(rot.yawDeg) <= 120.001f)
        assertTrue("rollDeg out of range: $rot", abs(rot.rollDeg) <= 120.001f)
    }
}
