package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PoserBodySilhouetteMapTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun handsGroupExposesAll30BentoFingerBonesWithSymmetricMirrorPairs() {
        val handJoints = PoseBoneGroup.HANDS.joints
        assertEquals(30, handJoints.size)

        val names = handJoints.map { it.boneName }.toSet()
        assertEquals(30, names.size)
        for (joint in handJoints) {
            assertTrue("Bone ${joint.boneName} must exist in AvatarRig.JOINT_INDEX", joint.boneName in AvatarRig.JOINT_INDEX)
            val mirror = joint.mirrorBoneName
            assertNotNull("Hand bone ${joint.boneName} must define a mirrorBoneName", mirror)
            assertTrue("Mirror $mirror must be in PoseBoneGroup.HANDS", mirror in names)
        }
        assertEquals(15, PoserBodySilhouetteMap.LEFT_HAND_JOINTS.size)
        assertEquals(15, PoserBodySilhouetteMap.RIGHT_HAND_JOINTS.size)
    }

    @Test
    fun hitTestsBodyAndHandJointsAccurately() {
        for (node in PoserBodySilhouetteMap.BODY_JOINTS) {
            val hit = PoserBodySilhouetteMap.hitTestBodyJoint(node.u, node.v)
            assertEquals("Expected exact hit for ${node.boneName}", node.boneName, hit?.boneName)
        }
        assertNull(PoserBodySilhouetteMap.hitTestBodyJoint(0.01f, 0.01f, maxRadiusNorm = 0.05f))

        for (side in BentoHandSide.entries) {
            for (node in PoserBodySilhouetteMap.handJointsFor(side)) {
                val hit = PoserBodySilhouetteMap.hitTestHandJoint(side, node.u, node.v)
                assertEquals("Expected exact hand hit for ${node.boneName}", node.boneName, hit?.boneName)
            }
        }
    }

    @Test
    fun dpadNavigationMovesAcrossBodyAndHandJoints() {
        val belowHead = PoserBodySilhouetteMap.nextBodyJointInDirection("mHead", dx = 0, dy = 1)
        assertEquals("mNeck", belowHead.boneName)

        val rightOfChest = PoserBodySilhouetteMap.nextBodyJointInDirection("mChest", dx = 1, dy = 0)
        assertEquals("mCollarLeft", rightOfChest.boneName)

        val tipAboveMid = PoserBodySilhouetteMap.nextHandJointInDirection(
            side = BentoHandSide.LEFT,
            currentBone = "mHandIndex2Left",
            dx = 0,
            dy = -1,
        )
        assertEquals("mHandIndex3Left", tipAboveMid.boneName)
    }

    @Test
    fun fingerCurlComputesCoordinatedPhalanxRotationsAndMirrorsCleanly() {
        val curlMap = PoserBodySilhouetteMap.computeFingerCurlRotations(
            side = BentoHandSide.LEFT,
            finger = BentoFinger.INDEX,
            curlNormalized = 0.75f,
        )
        assertEquals(3, curlMap.size)
        assertTrue(curlMap.getValue("mHandIndex1Left").rollDeg > 0f)
        assertTrue(curlMap.getValue("mHandIndex2Left").rollDeg > 0f)
        assertTrue(curlMap.getValue("mHandIndex3Left").rollDeg > 0f)

        val mirrored = AvatarPoser.withBoneRotations(
            state = AvatarPoseState(enabled = true, mirrorSymmetry = true),
            rotations = curlMap,
        )
        assertTrue("Right index base should mirror", mirrored.rotations.containsKey("mHandIndex1Right"))
        assertTrue("Right index mid should mirror", mirrored.rotations.containsKey("mHandIndex2Right"))
        assertTrue("Right index tip should mirror", mirrored.rotations.containsKey("mHandIndex3Right"))
        assertEquals(
            -mirrored.rotations.getValue("mHandIndex2Left").rollDeg,
            mirrored.rotations.getValue("mHandIndex2Right").rollDeg,
            1e-3f,
        )
    }
}
