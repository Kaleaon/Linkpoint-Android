package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.poser.PoseCaptureMode
import app.linkpoint.viewer.ui.poser.PoserPublishActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests for Avatar Poser Studio `.anim` publishing, local
 * `.anim` export gating, fee quote confirmation, and camera-permission-declined fallback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class PoserDrawerPublishAndCaptureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun poserDrawerDisplaysPublishExportCaptureAndGatesOnActiveBones() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetAvatarPose()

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

        // Capture Pose is always enabled; Publish Animation and Export .anim are disabled with no posed bones
        val _ = composeRule.onNodeWithTag("poser_capture_pose_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        // Selecting a built-in preset poses bones and enables both Publish Animation and Export .anim
        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().assertIsEnabled()
    }

    @Test
    fun publishFlowShowsFeeQuoteConfirmationBeforeUploadAndPlaysInWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetAvatarPose()

        val animationsFolderId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()
        var quoteRequests = 0
        var uploadCalls = 0
        var uploadedBytes: ByteArray? = null
        val playedIds = ArrayList<UUID>()

        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = host.compileCurrentPoseAnim(options)

            override suspend fun requestAnimationUploadQuote(
                name: String,
                description: String,
            ): AssetUploadQuote {
                quoteRequests++
                return AssetUploadQuote(
                    assetType = "animation",
                    inventoryType = "animation",
                    assetTypeCode = 20,
                    invTypeCode = 19,
                    folderId = animationsFolderId,
                    name = name,
                    description = description,
                    nextOwnerMask = 581632,
                    uploaderUrl = "https://example.invalid/upload",
                    uploadPrice = 10,
                )
            }

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult {
                uploadCalls++
                uploadedBytes = animBytes
                return UploadedAssetResult(
                    assetId = uploadedAssetId,
                    inventoryItemId = UUID.randomUUID(),
                    folderId = animationsFolderId,
                )
            }

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {
                if (playInWorld) {
                    host.setAvatarPoserEnabled(false)
                    playedIds += assetId
                }
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        publishActionsOverride = fakeActions,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("poser_preset_wave").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.avatarPoseState.value.enabled)

        // Open Publish Animation dialog and request quote
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.waitForIdle()

        // Fee quote confirmation must appear BEFORE upload is invoked
        assertEquals(1, quoteRequests)
        assertEquals(0, uploadCalls)
        val _ = composeRule.onNodeWithTag("poser_publish_fee_confirm_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_publish_quoted_fee_text")
            .assertIsDisplayed()
            .assertTextContains("L$ 10", substring = true)

        // Confirm upload
        val _ = composeRule.onNodeWithTag("poser_publish_confirm_upload_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, uploadCalls)
        val payload = uploadedBytes
        assertTrue("Uploaded payload must be non-empty", payload != null && payload.isNotEmpty())
        val decoded = AnimDecoder.decode(payload!!)
        assertEquals(4, decoded.basePriority)
        assertTrue(decoded.loop)

        // Post-upload playback disables local selfPoserOverrides and plays the uploaded asset
        assertFalse(host.avatarPoseState.value.enabled)
        assertEquals(listOf(uploadedAssetId), playedIds)
    }

    @Test
    fun decliningCameraOrMissingHardwareKeepsPickPhotoAndPoserWorking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetAvatarPose()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        hasCameraHardwareOverride = false,
                        cameraPermissionGrantedOverride = false,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("poser_capture_pose_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_dialog_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        // Shows friendly unavailable/fallback message without crashing, and Pick Photo stays enabled
        val _ = composeRule.onNodeWithTag("poser_capture_status_message").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_pick_photo_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()

        // Dismiss dialog and verify sliders/presets/export still work cleanly
        val _ = composeRule.onNodeWithTag("poser_capture_cancel_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_preset_heroic").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().assertIsEnabled()
    }

    @Test
    fun faceCaptureModeDefaultsToFrontCameraMirrorsExpressionAndSupportsUndoRedo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetAvatarPose()

        var observedMode: PoseCaptureMode? = null
        var observedFrontCamera: Boolean? = null

        val fakeFaceFrame = FaceCaptureFrame(
            blendshapes = mapOf(
                "mouthSmileLeft" to 0.9f,
                "mouthSmileRight" to 0.9f,
                "eyeBlinkLeft" to 1.0f,
                "jawOpen" to 0.4f,
            ),
            headEulerDeg = FaceHeadEulerDeg(pitchDeg = -4f, yawDeg = 12f, rollDeg = 5f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        hasCameraHardwareOverride = true,
                        cameraPermissionGrantedOverride = true,
                        liveFaceFrameOverride = fakeFaceFrame,
                        liveCameraPreviewOverride = { mode, useFront ->
                            observedMode = mode
                            observedFrontCamera = useFront
                        },
                    )
                }
            }
        }

        // Apply a body preset first so we verify Face Capture merges without erasing body limbs
        val _ = composeRule.onNodeWithTag("poser_preset_wave").performScrollTo().performClick()
        composeRule.waitForIdle()
        val bodyShoulderBefore = host.avatarPoseState.value.rotations["mShoulderRight"]
        assertTrue(bodyShoulderBefore != null)

        // Open Capture Pose dialog and switch to Face mode
        val _ = composeRule.onNodeWithTag("poser_capture_pose_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_mode_face").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Face mode defaults to Front Camera; verify camera toggle switches between Front and Back
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertIsDisplayed()
            .assertTextContains("Front", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertTextContains("Back", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertTextContains("Front", substring = true)

        // Start Live Camera preview and capture the mirrored face frame
        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()
        assertEquals(PoseCaptureMode.FACE, observedMode)
        assertEquals(true, observedFrontCamera)

        val _ = composeRule.onNodeWithTag("poser_capture_frame_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        // Verify mirrored facial capture updated Bento face joints while preserving body shoulder
        val afterCapture = host.avatarPoseState.value
        assertEquals(bodyShoulderBefore, afterCapture.rotations["mShoulderRight"])
        assertTrue("Front camera mirror should map left blink to right eyelid", (afterCapture.rotations["mFaceEyeLidUpperRight"]?.pitchDeg ?: 0f) > 15f)
        assertTrue("Face capture should populate Bento position offsets", (afterCapture.positions["mFaceLipCornerLeft"]?.z ?: 0f) > 0.004f)
        assertEquals(-12f, afterCapture.rotations["mHead"]!!.yawDeg, 0.2f)

        // Verify Bento Face group is selectable in Poser Drawer
        val _ = composeRule.onNodeWithTag("poser_group_face").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_joint_mFaceJaw").performScrollTo().assertIsDisplayed()

        // Verify Undo and Redo in Poser Drawer header revert and restore the face capture
        val _ = composeRule.onNodeWithTag("poser_undo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Undo should clear face capture position offsets", host.avatarPoseState.value.positions.isEmpty())
        assertEquals(bodyShoulderBefore, host.avatarPoseState.value.rotations["mShoulderRight"])

        val _ = composeRule.onNodeWithTag("poser_redo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Redo should restore face capture position offsets", (host.avatarPoseState.value.positions["mFaceLipCornerLeft"]?.z ?: 0f) > 0.004f)
    }

    @Test
    fun publishDialogEmoteFallbackSelectorCompilesIntoAnimHeader() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetAvatarPose()

        var capturedEmote = ""
        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim {
                capturedEmote = options.emoteName
                return host.compileCurrentPoseAnim(options)
            }

            override suspend fun requestAnimationUploadQuote(name: String, description: String): AssetUploadQuote = AssetUploadQuote(
                assetType = "animation",
                inventoryType = "animation",
                assetTypeCode = 20,
                invTypeCode = 19,
                folderId = UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = 581632,
                uploaderUrl = "https://example.invalid/upload",
                uploadPrice = 10,
            )

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult = UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = quote.folderId,
            )

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {}
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        publishActionsOverride = fakeActions,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_publish_emote_express_smile").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.waitForIdle()

        assertEquals("express_smile", capturedEmote)
    }
}
