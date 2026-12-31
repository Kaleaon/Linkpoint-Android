package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AvatarPoserAndCodecTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun pelvisAllowsHalfMeterGroundingWhileOtherBonesClampToFiveCentimeters() {
        var state = AvatarPoseState.INACTIVE
        state = AvatarPoser.withBonePosition(state, "mPelvis", BonePositionOffset(x = 0.25f, y = -0.10f, z = -0.45f))
        assertEquals(
            BonePositionOffset(x = 0.25f, y = -0.10f, z = -0.45f),
            state.positions["mPelvis"],
        )

        // Pelvis clamps at ±0.50m
        state = AvatarPoser.withBonePosition(state, "mPelvis", BonePositionOffset(x = 1.2f, y = -0.9f, z = -0.8f))
        assertEquals(
            BonePositionOffset(x = 0.50f, y = -0.50f, z = -0.50f),
            state.positions["mPelvis"],
        )

        // Bento face and limb bones stay clamped at ±0.05m
        state = AvatarPoser.withBonePosition(state, "mFaceLipUpperCenter", BonePositionOffset(x = 0.20f, y = -0.20f, z = 0.15f))
        assertEquals(
            BonePositionOffset(x = 0.05f, y = -0.05f, z = 0.05f),
            state.positions["mFaceLipUpperCenter"],
        )

        val offsetMap = AvatarPoser.toPositionOffsetMap(state)
        assertEquals(Vec3(0.50f, -0.50f, -0.50f), offsetMap["mPelvis"])
        assertEquals(Vec3(0.05f, -0.05f, 0.05f), offsetMap["mFaceLipUpperCenter"])
    }

    @Test
    fun flipPoseSwapsPairedBonesAndNegatesCenterYawRollAndY() {
        val initial = AvatarPoseState(
            enabled = true,
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = -6f, yawDeg = 14f, rollDeg = 8f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 12f, yawDeg = 18f, rollDeg = 35f),
                "mElbowRight" to BoneRotationDeg(pitchDeg = -20f, yawDeg = -10f, rollDeg = -15f),
            ),
            positions = mapOf(
                "mPelvis" to BonePositionOffset(x = 0.04f, y = 0.12f, z = -0.25f),
                "mFaceLipCornerLeft" to BonePositionOffset(x = 0.01f, y = 0.02f, z = 0.015f),
            ),
            activePresetName = "Relaxed Portrait",
        )

        val flipped = AvatarPoser.flipPose(initial)

        assertNull(flipped.activePresetName)
        // Center bone negates yaw & roll, preserves pitch
        assertEquals(
            BoneRotationDeg(pitchDeg = -6f, yawDeg = -14f, rollDeg = -8f),
            flipped.rotations["mHead"],
        )
        // Center bone position negates Y, preserves X and Z
        assertEquals(
            BonePositionOffset(x = 0.04f, y = -0.12f, z = -0.25f),
            flipped.positions["mPelvis"],
        )
        // Paired bones swap mirrored values
        assertEquals(
            BoneRotationDeg(pitchDeg = 12f, yawDeg = -18f, rollDeg = -35f),
            flipped.rotations["mShoulderRight"],
        )
        assertFalse("mShoulderLeft" in flipped.rotations)
        assertEquals(
            BoneRotationDeg(pitchDeg = -20f, yawDeg = 10f, rollDeg = 15f),
            flipped.rotations["mElbowLeft"],
        )
        assertFalse("mElbowRight" in flipped.rotations)
        assertEquals(
            BonePositionOffset(x = 0.01f, y = -0.02f, z = 0.015f),
            flipped.positions["mFaceLipCornerRight"],
        )
        assertFalse("mFaceLipCornerLeft" in flipped.positions)

        // Flipping twice restores exact initial transforms
        val doubleFlipped = AvatarPoser.flipPose(flipped)
        assertEquals(initial.rotations, doubleFlipped.rotations)
        assertEquals(initial.positions, doubleFlipped.positions)
    }

    @Test
    fun flipBoneTargetsSinglePairOrCenterBoneWithoutMutatingOthers() {
        val initial = AvatarPoseState(
            enabled = true,
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = 5f, yawDeg = 20f, rollDeg = -10f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 10f, yawDeg = 15f, rollDeg = 30f),
                "mHipRight" to BoneRotationDeg(pitchDeg = -8f, yawDeg = 4f, rollDeg = -6f),
            ),
            positions = mapOf(
                "mPelvis" to BonePositionOffset(x = 0.02f, y = 0.05f, z = -0.10f),
            ),
        )

        val flippedShoulder = AvatarPoser.flipBone(initial, "mShoulderLeft")
        assertEquals(
            BoneRotationDeg(pitchDeg = 10f, yawDeg = -15f, rollDeg = -30f),
            flippedShoulder.rotations["mShoulderRight"],
        )
        assertFalse("mShoulderLeft" in flippedShoulder.rotations)
        // Unrelated bones stay untouched
        assertEquals(initial.rotations["mHead"], flippedShoulder.rotations["mHead"])
        assertEquals(initial.rotations["mHipRight"], flippedShoulder.rotations["mHipRight"])

        val flippedPelvis = AvatarPoser.flipBone(initial, "mPelvis")
        assertEquals(
            BonePositionOffset(x = 0.02f, y = -0.05f, z = -0.10f),
            flippedPelvis.positions["mPelvis"],
        )
        assertEquals(initial.rotations, flippedPelvis.rotations)
    }

    @Test
    fun symmetrizeLimbsCopiesSourceSideToDestinationAndPreservesCenterBones() {
        val initial = AvatarPoseState(
            enabled = true,
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = -4f, yawDeg = 12f, rollDeg = 5f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 14f, yawDeg = 22f, rollDeg = 40f),
                "mShoulderRight" to BoneRotationDeg(pitchDeg = -5f, yawDeg = -3f, rollDeg = -10f),
                "mElbowRight" to BoneRotationDeg(pitchDeg = -30f, yawDeg = 0f, rollDeg = -12f),
            ),
            positions = mapOf(
                "mFaceLipCornerLeft" to BonePositionOffset(x = 0.004f, y = 0.012f, z = 0.008f),
            ),
        )

        val leftToRight = AvatarPoser.symmetrizeLimbs(initial, leftToRight = true)
        assertEquals(initial.rotations["mHead"], leftToRight.rotations["mHead"])
        assertEquals(initial.rotations["mShoulderLeft"], leftToRight.rotations["mShoulderLeft"])
        assertEquals(
            BoneRotationDeg(pitchDeg = 14f, yawDeg = -22f, rollDeg = -40f),
            leftToRight.rotations["mShoulderRight"],
        )
        // Left elbow was unset, so right elbow is cleared when symmetrizing L -> R
        assertFalse("mElbowRight" in leftToRight.rotations)
        assertEquals(
            BonePositionOffset(x = 0.004f, y = -0.012f, z = 0.008f),
            leftToRight.positions["mFaceLipCornerRight"],
        )

        val rightToLeft = AvatarPoser.symmetrizeLimbs(initial, leftToRight = false)
        assertEquals(initial.rotations["mHead"], rightToLeft.rotations["mHead"])
        assertEquals(
            BoneRotationDeg(pitchDeg = -5f, yawDeg = 3f, rollDeg = 10f),
            rightToLeft.rotations["mShoulderLeft"],
        )
        assertEquals(
            BoneRotationDeg(pitchDeg = -30f, yawDeg = 0f, rollDeg = 12f),
            rightToLeft.rotations["mElbowLeft"],
        )
        // Right lip corner was unset, so left lip corner is cleared when symmetrizing R -> L
        assertFalse("mFaceLipCornerLeft" in rightToLeft.positions)
    }

    @Test
    fun poseFileCodecRoundTripsLinkpointJsonWithPositionsAndPelvisGrounding() {
        val preset = PosePreset(
            id = "portrait1",
            name = "Seated Portrait",
            rotations = mapOf(
                "mHead" to BoneRotationDeg(pitchDeg = -8f, yawDeg = 14f, rollDeg = 4f),
                "mShoulderLeft" to BoneRotationDeg(pitchDeg = 10f, yawDeg = -6f, rollDeg = 22f),
            ),
            positions = mapOf(
                "mPelvis" to BonePositionOffset(x = 0.02f, y = 0.0f, z = -0.32f),
                "mFaceLipUpperCenter" to BonePositionOffset(x = 0.005f, y = 0.0f, z = 0.012f),
            ),
        )

        val encoded = PoseFileCodec.encodeJson(preset)
        val decoded = PoseFileCodec.decode(encoded).getOrThrow()

        assertEquals(PoseFileFormat.LINKPOINT_JSON, decoded.format)
        assertEquals("Seated Portrait", decoded.name)
        assertEquals(0, decoded.skippedBoneCount)
        assertEquals(preset.rotations, decoded.rotations)
        assertEquals(preset.positions, decoded.positions)
    }

    @Test
    fun poseFileCodecRoundTripsFirestormLlsdXmlAndSkipsUnknownBonesSafely() {
        val rotations = mapOf(
            "mHead" to BoneRotationDeg(pitchDeg = -10f, yawDeg = 18f, rollDeg = 6f),
            "mShoulderRight" to BoneRotationDeg(pitchDeg = 15f, yawDeg = -20f, rollDeg = -45f),
        )
        val positions = mapOf(
            "mPelvis" to BonePositionOffset(x = 0.0f, y = 0.05f, z = -0.28f),
            "mFaceLipCornerLeft" to BonePositionOffset(x = 0.003f, y = 0.011f, z = 0.007f),
        )

        val xml = PoseFileCodec.encodeFirestormXml("Firestorm Studio", rotations, positions)
        val decoded = PoseFileCodec.decode(xml).getOrThrow()

        assertEquals(PoseFileFormat.FIRESTORM_XML, decoded.format)
        assertEquals("Firestorm Studio", decoded.name)
        assertEquals(0, decoded.skippedBoneCount)
        assertEquals(rotations.keys, decoded.rotations.keys)
        assertEquals(positions.keys, decoded.positions.keys)

        for ((bone, expected) in rotations) {
            val actual = decoded.rotations[bone]
            assertNotNull(actual)
            assertEquals(expected.pitchDeg, actual!!.pitchDeg, 0.01f)
            assertEquals(expected.yawDeg, actual.yawDeg, 0.01f)
            assertEquals(expected.rollDeg, actual.rollDeg, 0.01f)
        }
        for ((bone, expected) in positions) {
            val actual = decoded.positions[bone]
            assertNotNull(actual)
            assertEquals(expected.x, actual!!.x, 1e-4f)
            assertEquals(expected.y, actual.y, 1e-4f)
            assertEquals(expected.z, actual.z, 1e-4f)
        }

        // Firestorm XML with unknown bone, wrong-case bone, disabled bone, and out-of-range values
        val messyXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <llsd><map>
              <key>version</key><integer>1</integer>
              <key>name</key><string>Imported Pose</string>
              <key>mUnknownFakeBone</key><map>
                <key>enabled</key><boolean>1</boolean>
                <key>rotation</key><array><real>0.1</real><real>0.2</real><real>0.3</real></array>
              </map>
              <key>mpelvis</key><map>
                <key>enabled</key><boolean>1</boolean>
                <key>position</key><array><real>0.0</real><real>0.0</real><real>-0.2</real></array>
              </map>
              <key>mChest</key><map>
                <key>enabled</key><boolean>0</boolean>
                <key>rotation</key><array><real>0.5</real><real>0.5</real><real>0.5</real></array>
              </map>
              <key>mPelvis</key><map>
                <key>enabled</key><boolean>1</boolean>
                <key>position</key><array><real>0.0</real><real>0.0</real><real>-2.5</real></array>
              </map>
              <key>mHead</key><map>
                <key>enabled</key><boolean>1</boolean>
                <key>rotation</key><array><real>0.0</real><real>5.0</real><real>0.0</real></array>
              </map>
            </map></llsd>
        """.trimIndent()

        val messyDecoded = PoseFileCodec.decode(messyXml).getOrThrow()
        assertEquals(2, messyDecoded.skippedBoneCount)
        assertFalse("mChest" in messyDecoded.rotations)
        assertEquals(BonePositionOffset(0f, 0f, -0.50f), messyDecoded.positions["mPelvis"])
        assertEquals(120f, messyDecoded.rotations["mHead"]!!.pitchDeg, 0.01f)
    }

    @Test
    fun poseFileCodecRejectsEmptyMalformedAndNoValidBoneInputs() {
        assertTrue(PoseFileCodec.decode("").isFailure)
        assertTrue(PoseFileCodec.decode("not xml or json").isFailure)
        assertTrue(PoseFileCodec.decode("<llsd><map><key>mHead</key>").isFailure)
        assertTrue(PoseFileCodec.decode("{ invalid json }").isFailure)
        assertTrue(
            PoseFileCodec.decode("""{"id":"1","name":"Empty","rotations":{"mFakeBone":{"pitchDeg":10}}}""").isFailure,
        )
    }
}
