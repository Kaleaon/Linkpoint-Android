package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarLimbIkSolver
import app.linkpoint.core.scene.BentoFinger
import app.linkpoint.core.scene.BentoHandSide
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.PoserBodySilhouetteMap
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests for the 2D anatomical body silhouette picker,
 * zoomable 30-bone Bento hand diagram, FK/IK control mode toggle, and per-foot grounding locks.
 */
@RunWith(RobolectricTestRunner::class)
@Suppress("ReturnValueIgnored")
class PoserSilhouetteAndIkComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bodySilhouetteTapSelectsBoneShowsModifiedCountAndClearsOnReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }

        // Body silhouette canvas is visible by default.
        val bodyCanvas = composeRule.onNodeWithTag("poser_body_silhouette_canvas")
        bodyCanvas.performScrollTo().assertIsDisplayed()

        // Tap the left shoulder joint coordinate on the 2D silhouette.
        val leftShoulderNode = PoserBodySilhouetteMap.BODY_JOINTS.first { it.boneName == "mShoulderLeft" }
        bodyCanvas.performTouchInput {
            click(Offset(width * leftShoulderNode.u, height * leftShoulderNode.v))
        }
        composeRule.waitForIdle()

        // Tapping mShoulderLeft syncs the LEFT_ARM group chip and mShoulderLeft joint chip.
        composeRule.onNodeWithTag("poser_group_left_arm").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("poser_joint_mShoulderLeft").performScrollTo().assertIsSelected()

        // Modifying mShoulderLeft shows the modified-bone badge; resetting clears it immediately.
        host.avatarPoser.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 20f, yawDeg = 0f, rollDeg = 15f))
        host.avatarPoser.commitAvatarPoseEdit()
        composeRule.waitForIdle()

        val modifiedBadge = composeRule.onNodeWithTag("poser_silhouette_modified_count")
        modifiedBadge.performScrollTo().assertIsDisplayed()
        assertTrue(PoserBodySilhouetteMap.modifiedBones(host.avatarPoser.avatarPoseState.value).contains("mShoulderLeft"))

        host.avatarPoser.resetAvatarPose()
        composeRule.waitForIdle()
        assertTrue(PoserBodySilhouetteMap.modifiedBones(host.avatarPoser.avatarPoseState.value).isEmpty())
        composeRule.onNodeWithTag("poser_silhouette_modified_count").assertDoesNotExist()
    }

    @Test
    fun bentoHandDiagramExposesAllFingerJointsAndAppliesMirroredFingerCurl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()
        host.avatarPoser.setAvatarPoserMirror(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }

        // Switch to the zoomable Left Bento hand diagram.
        composeRule.onNodeWithTag("poser_silhouette_left_hand_tab").performScrollTo().performClick()
        composeRule.waitForIdle()

        val handCanvas = composeRule.onNodeWithTag("poser_bento_hand_canvas")
        handCanvas.performScrollTo().assertIsDisplayed()

        // Tap the left index distal finger joint on the hand diagram.
        val indexTip = PoserBodySilhouetteMap.LEFT_HAND_JOINTS.first { it.boneName == "mHandIndex3Left" }
        handCanvas.performTouchInput {
            click(Offset(width * indexTip.u, height * indexTip.v))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("poser_group_hands").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("poser_joint_mHandIndex3Left").performScrollTo().assertIsSelected()

        // Switch to Right hand and verify right-hand joints can be selected too.
        composeRule.onNodeWithTag("poser_silhouette_right_hand_tab").performScrollTo().performClick()
        composeRule.waitForIdle()
        val rightThumbTip = PoserBodySilhouetteMap.RIGHT_HAND_JOINTS.first { it.boneName == "mHandThumb3Right" }
        handCanvas.performTouchInput {
            click(Offset(width * rightThumbTip.u, height * rightThumbTip.v))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("poser_joint_mHandThumb3Right").performScrollTo().assertIsSelected()

        // Finger curl slider is rendered and mirror symmetry applies curls to both hands.
        composeRule.onNodeWithTag("poser_finger_curl_slider").performScrollTo().assertIsDisplayed()
        val curlRotations = PoserBodySilhouetteMap.computeFingerCurlRotations(
            side = BentoHandSide.LEFT,
            finger = BentoFinger.INDEX,
            curlNormalized = 0.75f,
        )
        host.avatarPoser.setAvatarPoseBones(curlRotations)
        host.avatarPoser.commitAvatarPoseEdit()
        composeRule.waitForIdle()

        val rotations = host.avatarPoser.avatarPoseState.value.rotations
        assertTrue("Expected left index phalanges to curl", "mHandIndex1Left" in rotations)
        assertTrue("Expected mirror symmetry to curl right index phalanges", "mHandIndex1Right" in rotations)
    }

    @Test
    fun fkIkToggleFootGroundingAndSingleStepIkUndoWorkEndToEnd() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()
        var ikModeState by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        ikModeOverride = ikModeState,
                        onIkModeChangeOverride = { ikModeState = it },
                    )
                }
            }
        }

        // Toggle FK -> IK mode chip.
        composeRule.onNodeWithTag("poser_mode_fk_chip").performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("poser_mode_ik_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(ikModeState)
        composeRule.onNodeWithTag("poser_mode_ik_chip").performScrollTo().assertIsSelected()

        // Ground both feet and verify pelvis height crouch keeps ankles anchored.
        val initialLeftAnkle = AvatarLimbIkSolver.computeEffectorPosition(
            IkLimb.LEFT_LEG,
            host.avatarPoser.avatarPoseState.value,
        )
        composeRule.onNodeWithTag("poser_ground_left_foot_chip").performScrollTo().performClick()
        composeRule.onNodeWithTag("poser_ground_right_foot_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(IkLimb.LEFT_LEG, IkLimb.RIGHT_LEG), host.avatarPoser.groundedFeet.value)

        // Pelvis height slider appears when feet are grounded.
        composeRule.onNodeWithTag("poser_pelvis_height_slider").performScrollTo().assertIsDisplayed()
        host.avatarPoser.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(z = -0.045f))
        host.avatarPoser.commitAvatarPoseEdit()
        composeRule.waitForIdle()

        val crouchedLeftAnkle = AvatarLimbIkSolver.computeEffectorPosition(
            IkLimb.LEFT_LEG,
            host.avatarPoser.avatarPoseState.value,
        )
        assertTrue(
            "Grounded left ankle should stay planted during pelvis crouch",
            (crouchedLeftAnkle - initialLeftAnkle).length() < 0.04f,
        )

        // Apply a 2-bone arm IK edit and verify single-step undo reverts both upper and mid bones.
        val preArmIk = host.avatarPoser.avatarPoseState.value
        host.avatarPoser.setAvatarPoseBones(
            mapOf(
                IkLimb.LEFT_ARM.upperBone to BoneRotationDeg(pitchDeg = 15f, yawDeg = -10f, rollDeg = 25f),
                IkLimb.LEFT_ARM.midBone to BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -35f),
            ),
        )
        host.avatarPoser.commitAvatarPoseEdit()
        composeRule.waitForIdle()

        assertTrue(IkLimb.LEFT_ARM.upperBone in host.avatarPoser.avatarPoseState.value.rotations)
        assertTrue(IkLimb.LEFT_ARM.midBone in host.avatarPoser.avatarPoseState.value.rotations)

        assertTrue(host.avatarPoser.undoAvatarPose())
        assertEquals(preArmIk, host.avatarPoser.avatarPoseState.value)
        assertFalse(IkLimb.LEFT_ARM.upperBone in host.avatarPoser.avatarPoseState.value.rotations)
        assertFalse(IkLimb.LEFT_ARM.midBone in host.avatarPoser.avatarPoseState.value.rotations)

        // Verify TalkBack semantics on body silhouette include custom actions.
        composeRule.onNodeWithTag("poser_body_silhouette_canvas")
            .performScrollTo()
            .assert(
                SemanticsMatcher("has custom accessibility actions") { node ->
                    node.config.contains(SemanticsActions.CustomActions)
                },
            )
    }
}
