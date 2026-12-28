package app.linkpoint.core

import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.AvatarShapeMorph
import app.linkpoint.core.scene.BlendedPose
import app.linkpoint.core.scene.IndexedJointPosOverrides
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class BentoSpineChainTest {

    private fun assertQuatEquals(expected: Quat, actual: Quat, label: String, eps: Float = 1e-4f) {
        val dot = expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w
        val sign = if (dot < 0f) -1f else 1f
        assertEquals("$label.x", expected.x, actual.x * sign, eps)
        assertEquals("$label.y", expected.y, actual.y * sign, eps)
        assertEquals("$label.z", expected.z, actual.z * sign, eps)
        assertEquals("$label.w", expected.w, actual.w * sign, eps)
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, label: String, eps: Float = 1e-4f) {
        assertEquals("$label.x", expected.x, actual.x, eps)
        assertEquals("$label.y", expected.y, actual.y, eps)
        assertEquals("$label.z", expected.z, actual.z, eps)
    }

    @Test
    fun jointsPreserveTopologicalOrderAndOfficialFoldedBentoSpineRestPositions() {
        // Every joint's declared parent must appear strictly earlier in AvatarRig.JOINTS.
        for (i in AvatarRig.JOINTS.indices) {
            val joint = AvatarRig.JOINTS[i]
            val pIdx = AvatarRig.PARENT_INDEX[i]
            if (joint.parent == null) {
                assertEquals("${joint.name} root parent index", -1, pIdx)
            } else {
                assertTrue(
                    "${joint.name} (idx=$i) must come after parent ${joint.parent} (idx=$pIdx)",
                    pIdx in 0 until i,
                )
            }
        }

        // Verify official Second Life folded Bento spine parent chain and local offsets.
        val expectedLocal = listOf(
            Triple("mPelvis", null, 0.000f),
            Triple("mSpine1", "mPelvis", 0.084f),
            Triple("mSpine2", "mSpine1", -0.084f),
            Triple("mTorso", "mSpine2", 0.084f),
            Triple("mSpine3", "mTorso", 0.205f),
            Triple("mSpine4", "mSpine3", -0.205f),
            Triple("mChest", "mSpine4", 0.205f),
        )
        for ((name, expectedParent, expectedLocalZ) in expectedLocal) {
            val idx = AvatarRig.JOINT_INDEX.getValue(name)
            val joint = AvatarRig.JOINTS[idx]
            assertEquals("$name parent", expectedParent, joint.parent)
            assertVec3Equals(Vec3(0f, 0f, expectedLocalZ), joint.pos, "$name local pos", eps = 1e-6f)
        }

        // Verify exact rest-pose world Z coordinates in REST_POSITIONS and computeAnimeshPose.
        val expectedWorldZ = mapOf(
            "mPelvis" to 0.000f,
            "mSpine1" to 0.084f,
            "mSpine2" to 0.000f,
            "mTorso" to 0.084f,
            "mSpine3" to 0.289f,
            "mSpine4" to 0.084f,
            "mChest" to 0.289f,
            "mEyeLeft" to AvatarRig.PELVIS_TO_EYE,
            "mEyeRight" to AvatarRig.PELVIS_TO_EYE,
        )
        val bindPose = AvatarRig.computeAnimeshPose()
        for ((name, z) in expectedWorldZ) {
            val idx = AvatarRig.JOINT_INDEX.getValue(name)
            assertEquals("REST_POSITIONS[$name].z", z, AvatarRig.REST_POSITIONS[idx].z, 1e-6f)
            assertEquals("computeAnimeshPose[$name].z", z, bindPose.jointPosition(name).z, 1e-6f)
        }
        assertEquals(0.695f, AvatarRig.PELVIS_TO_EYE, 1e-6f)
    }

    @Test
    fun rotatingBentoSpineJointsPropagatesToUpperBodyAndAttachments() {
        val workspace = AvatarPoseWorkspace()
        AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
        val restPose = AvatarRig.computePoseInto(
            workspace = workspace,
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            phaseSeconds = 0f,
            useWorkspaceAnim = true,
        )

        val restPositions = listOf(
            "mPelvis",
            "mSpine1",
            "mSpine2",
            "mTorso",
            "mSpine3",
            "mSpine4",
            "mChest",
            "mHead",
            "mShoulderLeft",
        ).associateWith { restPose.jointPosition(it) }
        val restChestAttach = restPose.attachmentTransform(1) // Chest
        val restSpineAttach = restPose.attachmentTransform(9) // Spine
        val restStomachAttach = restPose.attachmentTransform(28) // Stomach

        val rot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 4.0).toFloat()) // 45 deg pitch

        val spineJoints = listOf("mSpine1", "mSpine2", "mSpine3", "mSpine4")
        for (spineJoint in spineJoints) {
            val rotatedWorkspace = AvatarPoseWorkspace()
            AvatarRig.resetWorkspaceLocalRotationsToIdentity(rotatedWorkspace)
            val spineIdx = AvatarRig.JOINT_INDEX.getValue(spineJoint)
            val s4 = spineIdx * 4
            rotatedWorkspace.localRot[s4] = rot.x
            rotatedWorkspace.localRot[s4 + 1] = rot.y
            rotatedWorkspace.localRot[s4 + 2] = rot.z
            rotatedWorkspace.localRot[s4 + 3] = rot.w

            val pose = AvatarRig.computePoseInto(
                workspace = rotatedWorkspace,
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                phaseSeconds = 0f,
                useWorkspaceAnim = true,
            )

            val pivot = restPositions.getValue(spineJoint)
            val expectedUpperBody = if (spineJoint == "mSpine1" || spineJoint == "mSpine2") {
                listOf("mTorso", "mChest", "mHead", "mShoulderLeft")
            } else {
                listOf("mChest", "mHead", "mShoulderLeft")
            }

            for (descendant in expectedUpperBody) {
                val expectedPos = pivot + rot.rotate(restPositions.getValue(descendant) - pivot)
                assertVec3Equals(expectedPos, pose.jointPosition(descendant), "$spineJoint -> $descendant pos")
                assertQuatEquals(rot, pose.jointRotation(descendant), "$spineJoint -> $descendant rot")
            }

            // Chest (1) and Spine (9) attachments anchor to mChest, so all four Bento spine joints move them.
            val (chestAttachPos, chestAttachRot) = pose.attachmentTransform(1)
            assertVec3Equals(
                pivot + rot.rotate(restChestAttach.first - pivot),
                chestAttachPos,
                "$spineJoint -> Chest attachment pos",
            )
            assertQuatEquals(rot * restChestAttach.second, chestAttachRot, "$spineJoint -> Chest attachment rot")

            val (spineAttachPos, spineAttachRot) = pose.attachmentTransform(9)
            assertVec3Equals(
                pivot + rot.rotate(restSpineAttach.first - pivot),
                spineAttachPos,
                "$spineJoint -> Spine attachment pos",
            )
            assertQuatEquals(rot * restSpineAttach.second, spineAttachRot, "$spineJoint -> Spine attachment rot")

            // Stomach (28) anchors to mTorso: rotates for mSpine1/mSpine2, stays fixed for mSpine3/mSpine4.
            val (stomachAttachPos, stomachAttachRot) = pose.attachmentTransform(28)
            if (spineJoint == "mSpine1" || spineJoint == "mSpine2") {
                assertVec3Equals(
                    pivot + rot.rotate(restStomachAttach.first - pivot),
                    stomachAttachPos,
                    "$spineJoint -> Stomach attachment pos",
                )
                assertQuatEquals(rot * restStomachAttach.second, stomachAttachRot, "$spineJoint -> Stomach attachment rot")
            } else {
                assertVec3Equals(restStomachAttach.first, stomachAttachPos, "$spineJoint -> Stomach attachment stays fixed")
                assertQuatEquals(restStomachAttach.second, stomachAttachRot, "$spineJoint -> Stomach attachment rot stays fixed")
            }
        }
    }

    @Test
    fun shapeSliderBoneScalesMatchTargetWorldScalesAndCancelAcrossFoldedSpine() {
        val baseVp = VisualParams.defaultParams()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }

        // Drive Height (which scales mChest, mTorso, mSpine3, mSpine4 together in shape_params.json:L3714-L3744)
        // and Torso Length (which scales mTorso, mSpine1..mSpine4).
        val cases = listOf(
            "height-max" to VisualParams.writeSlider(baseVp, heightSpec, 1.0f),
            "height-min" to VisualParams.writeSlider(baseVp, heightSpec, 0.0f),
            "torso-max" to VisualParams.writeSlider(baseVp, torsoSpec, 1.0f),
            "torso-min" to VisualParams.writeSlider(baseVp, torsoSpec, 0.0f),
            "height-and-torso" to VisualParams.writeSlider(
                VisualParams.writeSlider(baseVp, heightSpec, 0.85f),
                torsoSpec,
                0.90f,
            ),
        )

        val spineChain = listOf("mPelvis", "mSpine1", "mSpine2", "mTorso", "mSpine3", "mSpine4", "mChest")
        val workspace = AvatarPoseWorkspace()

        for ((label, vp) in cases) {
            val morph = VisualParams.decode(vp)
            AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
            val pose = AvatarRig.computePoseInto(
                workspace = workspace,
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
                phaseSeconds = 0f,
                shapeMorph = morph,
                useWorkspaceAnim = true,
            )

            // Verify parent-relative scales in morph.jointScales multiply cleanly to each joint's world scale.
            var runningScale = Vec3(1f, 1f, 1f)
            for (jointName in spineChain) {
                val rel = morph.jointScales[jointName] ?: Vec3(1f, 1f, 1f)
                runningScale = Vec3(
                    runningScale.x * rel.x,
                    runningScale.y * rel.y,
                    runningScale.z * rel.z,
                )
                assertVec3Equals(runningScale, pose.jointScale(jointName), "$label worldScale[$jointName]")
            }

            // In shape_params.json, mTorso, mSpine3, and mSpine4 share identical Z scale deltas, so
            // their world Z scales must match and their parent-relative Z ratios along mTorso->mSpine3->mSpine4 must be 1.
            val torsoWorldScaleZ = pose.jointScale("mTorso").z
            val spine3WorldScaleZ = pose.jointScale("mSpine3").z
            val spine4WorldScaleZ = pose.jointScale("mSpine4").z
            assertEquals("$label mSpine3 worldScale.z == mTorso worldScale.z", torsoWorldScaleZ, spine3WorldScaleZ, 1e-4f)
            assertEquals("$label mSpine4 worldScale.z == mTorso worldScale.z", torsoWorldScaleZ, spine4WorldScaleZ, 1e-4f)

            val spine3RelZ = morph.jointScales["mSpine3"]?.z ?: 1f
            val spine4RelZ = morph.jointScales["mSpine4"]?.z ?: 1f
            assertEquals("$label mSpine3 parent-relative scale.z cancels to 1", 1f, spine3RelZ, 1e-4f)
            assertEquals("$label mSpine4 parent-relative scale.z cancels to 1", 1f, spine4RelZ, 1e-4f)

            // Because mTorso, mSpine3, and mSpine4 have identical world Z scale S, the folded offsets
            // (+0.205 * S) + (-0.205 * S) + (+0.205 * S) cancel cleanly to +0.205 * S (plus any morph offsets).
            val offSpine3Z = morph.jointOffsets["mSpine3"]?.z ?: 0f
            val offSpine4Z = morph.jointOffsets["mSpine4"]?.z ?: 0f
            val offChestZ = morph.jointOffsets["mChest"]?.z ?: 0f
            val expectedTorsoToChestZ =
                (0.205f + offSpine3Z) * torsoWorldScaleZ +
                    (-0.205f + offSpine4Z) * spine3WorldScaleZ +
                    (0.205f + offChestZ) * spine4WorldScaleZ
            val actualTorsoToChestZ = pose.jointPosition("mChest").z - pose.jointPosition("mTorso").z
            assertEquals("$label mTorso->mChest folded Z distance", expectedTorsoToChestZ, actualTorsoToChestZ, 1e-4f)
        }
    }

    @Test
    fun eyeOffsetZMatchesComputePoseWithSpineMorphsAndSpineJointOverrides() {
        val baseVp = VisualParams.defaultParams()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }
        val vpMorph = VisualParams.decode(
            VisualParams.writeSlider(
                VisualParams.writeSlider(baseVp, heightSpec, 0.9f),
                torsoSpec,
                0.85f,
            ),
        )

        // Direct custom spine scale morph to verify eyeOffsetZ accumulates non-unit scales on mSpine1..mSpine4.
        val customSpineMorph = AvatarShapeMorph(
            jointScales = mapOf(
                "mSpine1" to Vec3(1f, 1f, 1.15f),
                "mSpine2" to Vec3(1f, 1f, 0.90f),
                "mSpine3" to Vec3(1f, 1f, 1.20f),
                "mSpine4" to Vec3(1f, 1f, 0.85f),
            ),
            jointOffsets = mapOf(
                "mSpine1" to Vec3(0f, 0f, 0.015f),
                "mSpine2" to Vec3(0f, 0f, -0.010f),
                "mSpine3" to Vec3(0f, 0f, 0.025f),
                "mSpine4" to Vec3(0f, 0f, -0.015f),
            ),
            hasVisualParams = true,
        )

        val spineOverrides = IndexedJointPosOverrides.fromMap(
            mapOf(
                "mSpine1" to Vec3(0f, 0f, 0.110f),
                "mSpine2" to Vec3(0f, 0f, -0.070f),
                "mSpine3" to Vec3(0f, 0f, 0.240f),
                "mSpine4" to Vec3(0f, 0f, -0.180f),
            ),
        )

        val morphConfigs = listOf(
            "none" to null,
            "vp-height-torso" to vpMorph,
            "custom-spine-scales" to customSpineMorph,
        )
        val overrideConfigs = listOf(
            "no-override" to null,
            "spine-overrides" to spineOverrides,
        )
        val postures = listOf(
            AvatarMotionPose.STAND,
            AvatarMotionPose.SIT,
            AvatarMotionPose.CROUCH,
            AvatarMotionPose.SIT_GROUND,
        )
        val workspace = AvatarPoseWorkspace()

        for ((morphLabel, morph) in morphConfigs) {
            for ((overrideLabel, overrides) in overrideConfigs) {
                for (motion in postures) {
                    AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
                    val pose = AvatarRig.computePoseInto(
                        workspace = workspace,
                        avatarScaleZ = 1.85f,
                        hoverZ = 0.05f,
                        motion = motion,
                        phaseSeconds = 0f,
                        shapeMorph = morph,
                        indexedJointPosOverrides = overrides,
                        useWorkspaceAnim = true,
                        pelvisOffsetZ = 0.04f,
                    )
                    val expectedEyeZ = 0.5f * (pose.jointPosition("mEyeLeft").z + pose.jointPosition("mEyeRight").z)
                    val actualEyeZ = AvatarRig.eyeOffsetZ(
                        avatarScaleZ = 1.85f,
                        hoverZ = 0.05f,
                        motion = motion,
                        pelvisOffsetZ = 0.04f,
                        shapeMorph = morph,
                        indexedJointPosOverrides = overrides,
                    )
                    assertEquals(
                        "$morphLabel / $overrideLabel / $motion eyeOffsetZ must match computePose eye midpoint",
                        expectedEyeZ,
                        actualEyeZ,
                        1e-4f,
                    )
                }
            }
        }
    }

    @Test
    fun computePoseBlendedBentoSpineAnimationRotatesUpperBody() {
        val rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.5f)
        val basePose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            phaseSeconds = 0f,
        )
        val twistedPose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.STAND,
            phaseSeconds = 0f,
            blendedPose = BlendedPose(rotations = mapOf("mSpine2" to rot, "mSpine4" to rot)),
        )
        assertQuatEquals(
            rot * basePose.jointRotation("mTorso"),
            twistedPose.jointRotation("mTorso"),
            "mTorso inherits mSpine2 rotation",
        )
        assertQuatEquals(
            rot * rot * basePose.jointRotation("mChest"),
            twistedPose.jointRotation("mChest"),
            "mChest inherits mSpine2 * mSpine4 rotation",
        )
        assertQuatEquals(
            rot * rot * basePose.jointRotation("mHead"),
            twistedPose.jointRotation("mHead"),
            "mHead inherits mSpine2 * mSpine4 rotation",
        )
    }
}
