package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.PoseFileCodec
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Behavioral Robolectric Compose UI tests for Avatar Poser Studio's Rotation/Position transform
 * toggle, one-tap Flip/Symmetrize chips, and SAF Pose Import/Export actions.
 */
@RunWith(RobolectricTestRunner::class)
class PoserDrawerPositionFlipImportComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun transformModeToggleSwitchesToPositionSlidersAndResetJointClearsBothWithUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()
        host.avatarPoser.setAvatarPoseBone("mPelvis", BoneRotationDeg(pitchDeg = 0f, yawDeg = 12f, rollDeg = 0f))
        host.avatarPoser.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(x = 0.02f, y = 0.0f, z = -0.15f))
        host.avatarPoser.commitAvatarPoseEdit()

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

        // Select Pelvis joint
        val _ = composeRule.onNodeWithTag("poser_joint_mPelvis").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Default mode shows Rotation sliders and hides Position sliders
        val _ = composeRule.onNodeWithTag("poser_transform_mode_rotation").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_transform_mode_position").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_pitch_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("poser_pos_x_slider").assertDoesNotExist()

        // Switch to Position mode: reuses the 3 slider slots for X, Y, Z in millimeters
        val _ = composeRule.onNodeWithTag("poser_transform_mode_position").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("poser_pitch_slider").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("poser_pos_x_slider").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_pos_y_slider").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_pos_z_slider").performScrollTo().assertIsDisplayed()

        // Nudge Pelvis Z via the + stepper (+1 mm) and verify setAvatarPoseBonePosition updated state
        val beforeZ = host.avatarPoseState.value.positions["mPelvis"]!!.z
        val _ = composeRule.onNodeWithTag("poser_pos_z_step_inc").performScrollTo().performClick()
        composeRule.waitForIdle()
        val afterZ = host.avatarPoseState.value.positions["mPelvis"]!!.z
        assertEquals(beforeZ + 0.001f, afterZ, 1e-4f)

        // Reset Joint clears both rotation and position offsets for mPelvis
        val _ = composeRule.onNodeWithTag("poser_reset_joint_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNull(host.avatarPoseState.value.rotations["mPelvis"])
        assertNull(host.avatarPoseState.value.positions["mPelvis"])

        // Undo restores both rotation and position offsets
        val _ = composeRule.onNodeWithTag("poser_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(12f, host.avatarPoseState.value.rotations["mPelvis"]?.yawDeg ?: 0f, 0.01f)
        assertEquals(afterZ, host.avatarPoseState.value.positions["mPelvis"]?.z ?: 0f, 1e-4f)
    }

    @Test
    fun flipAndSymmetrizeChipsMeetTouchTargetHeightAndUndoInOneTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()
        host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = -5f, yawDeg = 14f, rollDeg = 6f))
        host.avatarPoser.setAvatarPoseBone("mShoulderLeft", BoneRotationDeg(pitchDeg = 10f, yawDeg = 20f, rollDeg = 35f))
        host.avatarPoser.commitAvatarPoseEdit()
        val baseline = host.avatarPoseState.value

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

        // Verify all 4 symmetry chips meet >= 48dp minimum touch target height
        val _ = composeRule.onNodeWithTag("poser_flip_pose_chip").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_flip_joint_chip").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_symmetrize_lr_chip").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_symmetrize_rl_chip").performScrollTo().assertHeightIsAtLeast(48.dp)

        // Flip Pose swaps paired shoulders and negates mHead yaw/roll
        val _ = composeRule.onNodeWithTag("poser_flip_pose_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(BoneRotationDeg(pitchDeg = -5f, yawDeg = -14f, rollDeg = -6f), host.avatarPoseState.value.rotations["mHead"])
        assertEquals(BoneRotationDeg(pitchDeg = 10f, yawDeg = -20f, rollDeg = -35f), host.avatarPoseState.value.rotations["mShoulderRight"])
        assertFalse("mShoulderLeft" in host.avatarPoseState.value.rotations)

        // Single Undo tap restores baseline
        val _ = composeRule.onNodeWithTag("poser_undo_button").performClick()
        composeRule.waitForIdle()
        assertEquals(baseline.rotations, host.avatarPoseState.value.rotations)

        // L -> R symmetrize copies left shoulder mirrored onto right shoulder
        val _ = composeRule.onNodeWithTag("poser_symmetrize_lr_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(baseline.rotations["mShoulderLeft"], host.avatarPoseState.value.rotations["mShoulderLeft"])
        assertEquals(BoneRotationDeg(pitchDeg = 10f, yawDeg = -20f, rollDeg = -35f), host.avatarPoseState.value.rotations["mShoulderRight"])
    }

    @Test
    fun safExportAndImportRoundTripsFirestormXmlPoseFile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val tempDir = File(app.cacheDir, "poser_saf_test").apply { val _ = mkdirs() }
        val exportFile = File(tempDir, "studio_pose.xml").apply {
            if (exists()) {
                val _ = delete()
            }
        }
        val exportUri = Uri.fromFile(exportFile)

        val fakeRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, exportUri)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = fakeRegistry
        }

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides registryOwner,
                    LocalSnackbarHostState provides snackbarHostState,
                ) {
                    Box(modifier = Modifier.size(412.dp, 900.dp)) {
                        PoserDrawer(
                            host = host,
                            onClose = {},
                        )
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        // Expand the Publish & Capture accordion (collapsed by default) before checking import/export buttons
        val _ = composeRule.onNodeWithTag("poser_accordion_publish_capture").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Import Pose is always enabled; Export Pose is disabled with 0 active bones
        val _ = composeRule.onNodeWithTag("poser_import_pose_button").performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_export_pose_button").performScrollTo().assertHeightIsAtLeast(48.dp).assertIsNotEnabled()

        // Pose mHead rotation and mPelvis grounding offset, then export as Firestorm XML
        host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = -8f, yawDeg = 16f, rollDeg = 4f))
        host.avatarPoser.setAvatarPoseBonePosition("mPelvis", BonePositionOffset(x = 0.01f, y = -0.02f, z = -0.30f))
        host.avatarPoser.commitAvatarPoseEdit()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_export_pose_button").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_export_pose_format_xml").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { exportFile.exists() && exportFile.length() > 0L }

        val writtenXml = exportFile.readText(Charsets.UTF_8)
        assertTrue(writtenXml.contains("<llsd>"))
        assertTrue(PoseFileCodec.decode(writtenXml).isSuccess)

        // Reset pose, then import the exported Firestorm XML via SAF
        host.avatarPoser.resetAvatarPose()
        assertEquals(0, host.avatarPoseState.value.activeBoneCount)

        val _ = composeRule.onNodeWithTag("poser_import_pose_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { host.avatarPoseState.value.activeBoneCount == 2 }

        val restoredHead = host.avatarPoseState.value.rotations["mHead"]
        val restoredPelvis = host.avatarPoseState.value.positions["mPelvis"]
        assertNotNull(restoredHead)
        assertNotNull(restoredPelvis)
        assertEquals(-8f, restoredHead!!.pitchDeg, 0.05f)
        assertEquals(16f, restoredHead.yawDeg, 0.05f)
        assertEquals(-0.30f, restoredPelvis!!.z, 1e-4f)
    }
}
