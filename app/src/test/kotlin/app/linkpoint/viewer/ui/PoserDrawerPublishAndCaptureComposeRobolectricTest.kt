package app.linkpoint.viewer.ui

import android.Manifest
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.poser.LiveCameraCapturePreview
import app.linkpoint.viewer.ui.poser.LiveCaptureBudget
import app.linkpoint.viewer.ui.poser.POSER_HAND_POSE_OPTIONS
import app.linkpoint.viewer.ui.poser.PoseCaptureCameraProvider
import app.linkpoint.viewer.ui.poser.PoseCaptureCameraProviderLoader
import app.linkpoint.viewer.ui.poser.PoseCaptureCameraSessionBinder
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import app.linkpoint.viewer.ui.poser.PoseCaptureFrameAnalyzer
import app.linkpoint.viewer.ui.poser.PoseCaptureMode
import app.linkpoint.viewer.ui.poser.PoseModelUnavailableException
import app.linkpoint.viewer.ui.poser.PoserPublishActions
import app.linkpoint.viewer.ui.poser.createLiveCaptureImageAnalysis
import app.linkpoint.viewer.ui.poser.defaultPoseCaptureCameraSessionBinder
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose UI tests for Avatar Poser Studio `.anim` publishing, local
 * `.anim` export gating, fee quote confirmation, and camera-permission-declined fallback.
 */
@RunWith(RobolectricTestRunner::class)
class PoserDrawerPublishAndCaptureComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun expandPoserAccordion(tag: String) {
        val _ = composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun poserDrawerDisplaysPublishExportCaptureAndGatesOnActiveBones() {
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

        expandPoserAccordion("poser_accordion_publish_capture")

        // Capture Pose is always enabled; Publish Animation and Export .anim are disabled with no posed bones
        val _ = composeRule.onNodeWithTag("poser_capture_pose_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        // Selecting a built-in preset poses bones and enables both Publish Animation and Export .anim
        val _ = composeRule.onNodeWithTag("poser_enable_switch").performScrollTo()
        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().assertIsEnabled()
    }

    @Test
    fun publishFlowShowsFeeQuoteConfirmationBeforeUploadAndPlaysInWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val animationsFolderId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()
        var quoteRequests = 0
        var uploadCalls = 0
        var uploadedBytes: ByteArray? = null
        val playedIds = ArrayList<UUID>()

        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = host.avatarPoser.compileCurrentPoseAnim(options)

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
                    host.avatarPoser.setAvatarPoserEnabled(false)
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
        expandPoserAccordion("poser_accordion_publish_capture")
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
        host.avatarPoser.resetAvatarPose()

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

        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_capture_pose_button").performScrollTo().performClick()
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

        val _ = composeRule.onNodeWithTag("poser_enable_switch").performScrollTo()
        val _ = composeRule.onNodeWithTag("poser_preset_heroic").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().assertIsEnabled()
    }

    @Test
    fun faceCaptureModeDefaultsToFrontCameraMirrorsExpressionAndSupportsUndoRedo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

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
        expandPoserAccordion("poser_accordion_publish_capture")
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
        host.avatarPoser.resetAvatarPose()

        var capturedEmote = ""
        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim {
                capturedEmote = options.emoteName
                return host.avatarPoser.compileCurrentPoseAnim(options)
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
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_publish_emote_express_smile").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.waitForIdle()

        assertEquals("express_smile", capturedEmote)
    }

    @Test
    fun publishDialogPreservesFormFieldsAndConfirmFeeQuoteAcrossStateRestoration() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val animationsFolderId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()
        val compiledOptionsHistory = ArrayList<PoseAnimExportOptions>()
        var uploadCalls = 0

        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim {
                compiledOptionsHistory += options
                return host.avatarPoser.compileCurrentPoseAnim(options)
            }

            override suspend fun requestAnimationUploadQuote(
                name: String,
                description: String,
            ): AssetUploadQuote = AssetUploadQuote(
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

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult {
                uploadCalls++
                return UploadedAssetResult(
                    assetId = uploadedAssetId,
                    inventoryItemId = UUID.randomUUID(),
                    folderId = animationsFolderId,
                )
            }

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {}
        }

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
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
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Mutate name, priority, loop, ease-in/out sliders, hand pose, and emote
        composeRule.onNodeWithTag("poser_publish_name_input").performTextClearance()
        composeRule.onNodeWithTag("poser_publish_name_input").performTextInput("Moonwalk Pose")
        val _ = composeRule.onNodeWithTag("poser_publish_priority_6").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_loop_switch").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_ease_in_step_inc").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_ease_out_step_inc").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_ease_out_step_inc").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_hand_pose_3").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("poser_publish_emote_express_smile").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Advance to ConfirmFee
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_fee_confirm_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_publish_quoted_fee_text")
            .assertIsDisplayed()
            .assertTextContains("L$ 10", substring = true)
            .assertTextContains("Moonwalk Pose", substring = true)
        assertEquals(1, compiledOptionsHistory.size)

        // Simulate configuration change / activity recreation
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // Publish dialog must stay open on ConfirmFee without auto-uploading, and re-compile from saved options
        assertEquals(0, uploadCalls)
        assertEquals(2, compiledOptionsHistory.size)
        val restoredOptions = compiledOptionsHistory.last()
        assertEquals(6, restoredOptions.priority)
        assertFalse(restoredOptions.loop)
        assertEquals(0.4f, restoredOptions.easeInSec, 0.05f)
        assertEquals(0.5f, restoredOptions.easeOutSec, 0.05f)
        assertEquals(3, restoredOptions.handPose)
        assertEquals("express_smile", restoredOptions.emoteName)

        val _ = composeRule.onNodeWithTag("poser_publish_fee_confirm_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_publish_quoted_fee_text")
            .assertIsDisplayed()
            .assertTextContains("L$ 10", substring = true)
            .assertTextContains("Moonwalk Pose", substring = true)

        // Step back to Configure and verify all edited form values survived restoration
        val _ = composeRule.onNodeWithTag("poser_publish_cancel_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_publish_name_input")
            .performScrollTo()
            .assertTextContains("Moonwalk Pose", substring = true)
        val _ = composeRule.onNodeWithTag("poser_publish_priority_6").performScrollTo().assertIsSelected()
        val _ = composeRule.onNodeWithTag("poser_publish_loop_switch").performScrollTo().assertIsOff()
        val _ = composeRule.onNodeWithTag("poser_publish_ease_in_value_pill")
            .performScrollTo()
            .assertTextContains("0.4s", substring = true)
        val _ = composeRule.onNodeWithTag("poser_publish_ease_out_value_pill")
            .performScrollTo()
            .assertTextContains("0.5s", substring = true)
        val _ = composeRule.onNodeWithTag("poser_publish_hand_pose_3").performScrollTo().assertIsSelected()
        val _ = composeRule.onNodeWithTag("poser_publish_emote_express_smile").performScrollTo().assertIsSelected()
    }

    @Test
    fun publishDialogFallsBackToConfigureWithoutChargingWhenInterruptedDuringQuoting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val pendingQuote = CompletableDeferred<AssetUploadQuote>()
        var uploadCalls = 0

        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = host.avatarPoser.compileCurrentPoseAnim(options)

            override suspend fun requestAnimationUploadQuote(
                name: String,
                description: String,
            ): AssetUploadQuote = pendingQuote.await()

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult {
                uploadCalls++
                return UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = quote.folderId,
                )
            }

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {}
        }

        val registryState = mutableStateOf(SaveableStateRegistry(null) { true })
        val mountedState = mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registryState.value) {
                if (mountedState.value) {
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
            }
        }

        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().performClick()
        composeRule.waitForIdle()
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("poser_publish_name_input").performTextClearance()
        composeRule.onNodeWithTag("poser_publish_name_input").performTextInput("Interrupted Pose")
        val _ = composeRule.onNodeWithTag("poser_publish_priority_5").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Pause auto-advance while the indeterminate Quoting spinner is active
        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("poser_publish_quoting_indicator").assertIsDisplayed()

        // Simulate rotation interrupting in-flight quoting: save state, dispose, and restore into a fresh registry
        val savedState = composeRule.runOnUiThread {
            val saved = registryState.value.performSave()
            mountedState.value = false
            saved
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.runOnUiThread {
            registryState.value = SaveableStateRegistry(savedState) { true }
            mountedState.value = true
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        // Must return to Configure with form inputs intact and never trigger upload
        assertEquals(0, uploadCalls)
        composeRule.onNodeWithTag("poser_publish_quoting_indicator").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_publish_name_input")
            .performScrollTo()
            .assertTextContains("Interrupted Pose", substring = true)
        val _ = composeRule.onNodeWithTag("poser_publish_priority_5").performScrollTo().assertIsSelected()
    }

    @Test
    fun captureDialogPreservesLiveCameraFrontToggleAndStatusAcrossRestorationAndMirrorsBodyCapture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        var observedFrontCamera: Boolean? = null
        var onLandmarksCallback: ((Map<BodyLandmarkType, BodyLandmark3D>) -> Unit)? = null
        var onErrorCallback: ((Throwable) -> Unit)? = null

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(412.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                        hasCameraHardwareOverride = true,
                        cameraPermissionGrantedOverride = true,
                        liveCameraPreviewOverride = { _, useFront ->
                            observedFrontCamera = useFront
                        },
                        onLiveCaptureCallbacksReadyOverride = { onLandmarks, onError ->
                            onLandmarksCallback = onLandmarks
                            onErrorCallback = onError
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open Capture Pose dialog from PoserDrawer so showCaptureDialog persistence is also exercised
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_capture_pose_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switch body capture to Front Camera and activate Live Camera
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Back", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertTextContains("Front", substring = true)

        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()
        assertEquals(true, observedFrontCamera)

        // Surface a status message before rotation
        composeRule.runOnUiThread {
            onErrorCallback?.invoke(IllegalStateException("Low light warning"))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains("Low light warning", substring = true)

        // Simulate configuration change
        observedFrontCamera = null
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        // Verify dialog stayed open and liveCameraActive, useFrontCamera, and statusMessage all survived
        assertEquals(true, observedFrontCamera)
        val _ = composeRule.onNodeWithTag("poser_capture_dialog_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button")
            .assertIsDisplayed()
            .assertTextContains("Front", substring = true)
        val _ = composeRule.onNodeWithTag("poser_capture_frame_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains("Low light warning", substring = true)

        // Deliver asymmetric arm landmarks (left arm raised, right arm neutral) and capture from front camera.
        // With mirrorCamera = true, the raised left arm must mirror onto the avatar's right arm.
        val sampleLandmarks = mapOf(
            BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(-0.2f, 0.5f, 0f, 0.95f),
            BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(0.2f, 0.5f, 0f, 0.95f),
            BodyLandmarkType.LEFT_ELBOW to BodyLandmark3D(-0.2f, 0.9f, 0f, 0.95f),
            BodyLandmarkType.RIGHT_ELBOW to BodyLandmark3D(0.2f, 0.2f, 0f, 0.95f),
            BodyLandmarkType.LEFT_WRIST to BodyLandmark3D(-0.2f, 1.2f, 0f, 0.95f),
            BodyLandmarkType.RIGHT_WRIST to BodyLandmark3D(0.2f, 0.0f, 0f, 0.95f),
            BodyLandmarkType.LEFT_HIP to BodyLandmark3D(-0.12f, 0.0f, 0f, 0.95f),
            BodyLandmarkType.RIGHT_HIP to BodyLandmark3D(0.12f, 0.0f, 0f, 0.95f),
        )
        composeRule.runOnUiThread {
            onLandmarksCallback?.invoke(sampleLandmarks)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("poser_capture_status_message").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("poser_capture_frame_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Front-camera body capture must apply avatar pose", host.avatarPoseState.value.enabled)
        assertNotNull(host.avatarPoseState.value.rotations["mShoulderRight"])
    }

    @Test
    fun captureDialogPassesMirrorCameraTrueWhenCapturingFromFrontCamera() {
        var onLandmarksCallback: ((Map<BodyLandmarkType, BodyLandmark3D>) -> Unit)? = null
        var capturedMirrorFlag: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, mirrorCamera ->
                        capturedMirrorFlag = mirrorCamera
                    },
                    onDismiss = {},
                    hasCameraHardwareOverride = true,
                    cameraPermissionGrantedOverride = true,
                    liveCameraPreviewOverride = { _, _ -> },
                    onLiveCaptureCallbacksReady = { onLandmarks, _ ->
                        onLandmarksCallback = onLandmarks
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("poser_capture_camera_switch_button").performClick()
        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            onLandmarksCallback?.invoke(
                mapOf(
                    BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(-0.2f, 0.5f, 0f, 0.95f),
                    BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(0.2f, 0.5f, 0f, 0.95f),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_frame_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(true, capturedMirrorFlag)
    }

    @Test
    fun captureDialogSurfacesMlKitFrameFailureWithLocalizedFallbackAndClearsOnValidFrame() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedFallback = app.getString(R.string.world_poser_capture_detection_failed)

        var onLandmarksCallback: ((Map<BodyLandmarkType, BodyLandmark3D>) -> Unit)? = null
        var onErrorCallback: ((Throwable) -> Unit)? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, _ -> },
                    onDismiss = {},
                    hasCameraHardwareOverride = true,
                    cameraPermissionGrantedOverride = true,
                    liveCameraPreviewOverride = { _, _ -> },
                    onLiveCaptureCallbacksReady = { onLandmarks, onError ->
                        onLandmarksCallback = onLandmarks
                        onErrorCallback = onError
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        // Blank exception message must fall back to the localized error resource
        composeRule.runOnUiThread {
            onErrorCallback?.invoke(RuntimeException(""))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains(expectedFallback, substring = true)

        // Rapid consecutive error inside throttle window must not overwrite the active error
        composeRule.runOnUiThread {
            onErrorCallback?.invoke(RuntimeException("Throttled duplicate error"))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains(expectedFallback, substring = true)

        // Valid landmark frame clears the error and resets throttle
        val validFrame = mapOf(
            BodyLandmarkType.NOSE to BodyLandmark3D(0f, 0.7f, 0f, 0.99f),
            BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(-0.2f, 0.5f, 0f, 0.99f),
            BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(0.2f, 0.5f, 0f, 0.99f),
        )
        composeRule.runOnUiThread {
            onLandmarksCallback?.invoke(validFrame)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("poser_capture_status_message").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("poser_capture_frame_button").assertIsEnabled()

        // Subsequent error after a valid frame is reported immediately
        composeRule.runOnUiThread {
            onErrorCallback?.invoke(IllegalStateException("ML Kit detector error"))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains("ML Kit detector error", substring = true)
    }

    @Test
    fun poserPublishHandPoseAndErrorStringsExistInAllElevenLocales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        for (option in POSER_HAND_POSE_OPTIONS) {
            val resolved = app.getString(option.labelRes)
            assertTrue("HandPoseOption(${option.id}) labelRes must resolve to non-blank text", resolved.isNotBlank())
        }

        val requiredKeys = setOf(
            "world_poser_capture_detection_failed",
            "world_poser_publish_default_name",
            "world_poser_publish_error_compile",
            "world_poser_publish_error_quote",
            "world_poser_publish_error_upload",
            "world_poser_publish_hand_pose_fist",
            "world_poser_publish_hand_pose_open_palm",
            "world_poser_publish_hand_pose_peace",
            "world_poser_publish_hand_pose_point",
            "world_poser_publish_hand_pose_relaxed",
            "world_poser_publish_hand_pose_spread",
        )
        val expectedLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val resRoot = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val factory = DocumentBuilderFactory.newInstance()

        for (localeDir in expectedLocaleDirs) {
            val xmlFile = resolveLocaleCatalogFile(resRoot, localeDir, "strings_world.xml")
            assertTrue("Missing $xmlFile", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val nodes = doc.getElementsByTagName("string")
            val presentKeys = HashSet<String>(nodes.length)
            for (i in 0 until nodes.length) {
                val name = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
                val text = nodes.item(i).textContent?.trim().orEmpty()
                if (!name.isNullOrEmpty() && text.isNotEmpty()) {
                    presentKeys += name
                }
            }
            val missing = requiredKeys - presentKeys
            assertTrue("Locale $localeDir/strings_world.xml missing keys: $missing", missing.isEmpty())
        }
    }

    private fun denyingPermissionRegistryOwner(
        onLaunchCount: () -> Unit = {},
    ): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                onLaunchCount()
                dispatchResult(requestCode, false)
            }
        }
    }

    @Test
    fun poseCaptureDialogPermanentDenialOpensSettingsAndAutoResumesLiveCapture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

        val fakeLifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var launchCount = 0
        val fakeRegistryOwner = denyingPermissionRegistryOwner { launchCount++ }
        var livePreviewOpened = false

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoseCaptureDialog(
                        onLandmarksCaptured = { _, _ -> },
                        onDismiss = {},
                        hasCameraHardwareOverride = true,
                        hasRequestedCameraPermission = { true },
                        markCameraPermissionRequested = {},
                        liveCameraPreviewOverride = { _, _ -> livePreviewOpened = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.camera_permission_recovery_pose_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals(Uri.fromParts("package", app.packageName, null), started.data)
        assertFalse(livePreviewOpened)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        assertTrue("Live camera preview should auto-resume after Settings grant", livePreviewOpened)
    }

    @Test
    fun poseCaptureDialogRecoveryDismissShowsDeniedMessageAndKeepsPickPhotoUsable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

        var launchCount = 0
        val fakeRegistryOwner = denyingPermissionRegistryOwner { launchCount++ }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoseCaptureDialog(
                        onLandmarksCaptured = { _, _ -> },
                        onDismiss = {},
                        hasCameraHardwareOverride = true,
                        hasRequestedCameraPermission = { true },
                        markCameraPermissionRequested = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_status_message")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_poser_capture_camera_denied))
        val _ = composeRule.onNodeWithTag("poser_capture_pick_photo_button")
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    private class FakePoseCaptureImageProxy : ImageProxy {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
        }

        override fun getCropRect(): Rect = Rect(0, 0, 640, 480)

        override fun setCropRect(rect: Rect?) = Unit

        override fun getFormat(): Int = ImageFormat.YUV_420_888

        override fun getHeight(): Int = 480

        override fun getWidth(): Int = 640

        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = emptyArray()

        override fun getImageInfo(): ImageInfo = throw UnsupportedOperationException("Not used in fake analyzer")

        @ExperimentalGetImage
        override fun getImage(): Image? = null
    }

    private class FakePoseCaptureCameraProvider(
        private val availableSelectors: Set<CameraSelector> = setOf(
            CameraSelector.DEFAULT_BACK_CAMERA,
            CameraSelector.DEFAULT_FRONT_CAMERA,
        ),
    ) : PoseCaptureCameraProvider {
        val boundSelectors = ArrayList<CameraSelector>()
        val boundPreviews = ArrayList<Preview>()
        val boundAnalyses = ArrayList<ImageAnalysis>()
        val unboundUseCases = ArrayList<UseCase>()

        override fun hasCamera(cameraSelector: CameraSelector): Boolean = cameraSelector in availableSelectors

        override fun bindToLifecycle(
            lifecycleOwner: LifecycleOwner,
            cameraSelector: CameraSelector,
            preview: Preview,
            analysis: ImageAnalysis,
        ) {
            boundSelectors += cameraSelector
            boundPreviews += preview
            boundAnalyses += analysis
        }

        override fun unbind(vararg useCases: UseCase) {
            unboundUseCases += useCases
        }
    }

    @Test
    fun liveCameraCapturePreviewDoesNotRebindOnRecompositionAndRebindsOnModeOrLensSwitch() {
        val fakeLifecycleOwner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var captureMode by mutableStateOf(PoseCaptureMode.BODY)
        var useFrontCamera by mutableStateOf(false)
        var visible by mutableStateOf(true)
        var parentTick by mutableIntStateOf(0)

        val boundConfigs = ArrayList<Pair<PoseCaptureMode, Boolean>>()
        val disposeCalls = AtomicInteger(0)
        var latestOnCameraError: ((Throwable) -> Unit)? = null
        val observedErrors = ArrayList<Pair<Int, String?>>()

        val fakeBinder: PoseCaptureCameraSessionBinder = { _, mode, front, _, _, _, _, onCameraError ->
            boundConfigs += mode to front
            latestOnCameraError = onCameraError
            {
                val _ = disposeCalls.incrementAndGet()
            }
        }

        composeRule.setContent {
            val tick = parentTick
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (visible) {
                        LiveCameraCapturePreview(
                            captureMode = captureMode,
                            useFrontCamera = useFrontCamera,
                            onLandmarksDetected = {},
                            onFaceDetected = {},
                            onDetectionError = {},
                            onCameraError = { err -> observedErrors += tick to err.message },
                            cameraSessionBinder = fakeBinder,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf(PoseCaptureMode.BODY to false), boundConfigs)
        assertEquals(0, disposeCalls.get())

        // Recomposition with new inline callbacks must not rebind CameraX.
        composeRule.runOnIdle { parentTick = 1 }
        composeRule.waitForIdle()
        composeRule.runOnIdle { parentTick = 2 }
        composeRule.waitForIdle()
        assertEquals(1, boundConfigs.size)
        assertEquals(0, disposeCalls.get())

        latestOnCameraError?.invoke(IllegalStateException("Camera hardware busy"))
        assertEquals(listOf(2 to "Camera hardware busy"), observedErrors)

        // Toggling front/back camera disposes previous binding and rebinds once.
        composeRule.runOnIdle { useFrontCamera = true }
        composeRule.waitForIdle()
        assertEquals(
            listOf(PoseCaptureMode.BODY to false, PoseCaptureMode.BODY to true),
            boundConfigs,
        )
        assertEquals(1, disposeCalls.get())

        // Switching capture mode disposes previous binding and rebinds once.
        composeRule.runOnIdle { captureMode = PoseCaptureMode.FACE }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                PoseCaptureMode.BODY to false,
                PoseCaptureMode.BODY to true,
                PoseCaptureMode.FACE to true,
            ),
            boundConfigs,
        )
        assertEquals(2, disposeCalls.get())

        // Removing composable disposes the active session.
        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()
        assertEquals(3, disposeCalls.get())
    }

    @Test
    fun defaultPoseCaptureCameraSessionBinderSkipsBindSuppressesErrorAndClosesResourcesOnEarlyDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previewView = PreviewView(app)
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED

        var pendingOnReady: ((() -> PoseCaptureCameraProvider) -> Unit)? = null
        var getProviderCalls = 0
        var analyzerClosed = false
        val executor = Executors.newSingleThreadExecutor()
        val errors = ArrayList<Throwable>()

        val dispose = defaultPoseCaptureCameraSessionBinder(
            previewView = previewView,
            captureMode = PoseCaptureMode.BODY,
            useFrontCamera = false,
            lifecycleOwner = owner,
            onLandmarksDetected = {},
            onFaceDetected = {},
            onDetectionError = {},
            onCameraError = { errors += it },
            providerLoader = PoseCaptureCameraProviderLoader { _, _, onReady ->
                pendingOnReady = onReady
            },
            frameAnalyzerFactory = { _, _, _, _, _ ->
                Result.success(
                    object : PoseCaptureFrameAnalyzer {
                        override fun analyze(imageProxy: ImageProxy) {
                            imageProxy.close()
                        }

                        override fun close() {
                            analyzerClosed = true
                        }
                    },
                )
            },
            mainExecutorProvider = { Executor { it.run() } },
            analysisExecutorFactory = { executor },
        )

        assertNotNull(pendingOnReady)

        // Dispose BEFORE providerFuture resolves.
        dispose()

        assertTrue("Detector/landmarker must be closed on dispose", analyzerClosed)
        assertTrue("Analysis executor must be shut down on dispose", executor.isShutdown)

        // Resolving after disposal must skip get()/bindToLifecycle and suppress errors.
        pendingOnReady?.invoke {
            getProviderCalls++
            throw IllegalStateException("Should not resolve provider after disposal")
        }

        assertEquals(0, getProviderCalls)
        assertTrue("Camera errors must be suppressed after disposal", errors.isEmpty())
    }

    @Test
    fun defaultPoseCaptureCameraSessionBinderUnbindsSelectivelyAndClosesLateImageProxyFrames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previewView = PreviewView(app)
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED

        val fakeProvider = FakePoseCaptureCameraProvider()
        val executor = Executors.newSingleThreadExecutor()
        var capturedAnalyzer: ImageAnalysis.Analyzer? = null
        var analyzedFrames = 0
        var analyzerClosed = false

        val dispose = defaultPoseCaptureCameraSessionBinder(
            previewView = previewView,
            captureMode = PoseCaptureMode.FACE,
            useFrontCamera = true,
            lifecycleOwner = owner,
            onLandmarksDetected = {},
            onFaceDetected = {},
            onDetectionError = {},
            onCameraError = {},
            providerLoader = PoseCaptureCameraProviderLoader { _, _, onReady ->
                onReady { fakeProvider }
            },
            frameAnalyzerFactory = { _, _, _, _, _ ->
                Result.success(
                    object : PoseCaptureFrameAnalyzer {
                        override fun analyze(imageProxy: ImageProxy) {
                            check(!analyzerClosed) { "Analyzer invoked after close()" }
                            analyzedFrames++
                            imageProxy.close()
                        }

                        override fun close() {
                            analyzerClosed = true
                        }
                    },
                )
            },
            mainExecutorProvider = { Executor { it.run() } },
            analysisExecutorFactory = { executor },
            imageAnalysisFactory = { analysisExec, analyzer ->
                capturedAnalyzer = analyzer
                createLiveCaptureImageAnalysis().apply {
                    setAnalyzer(analysisExec, analyzer)
                }
            },
        )

        assertEquals(listOf(CameraSelector.DEFAULT_FRONT_CAMERA), fakeProvider.boundSelectors)
        assertEquals(1, fakeProvider.boundPreviews.size)
        assertEquals(1, fakeProvider.boundAnalyses.size)
        val analyzer = capturedAnalyzer
        assertNotNull(analyzer)

        // Active frame before disposal is processed and closed.
        val activeFrame = FakePoseCaptureImageProxy()
        analyzer?.analyze(activeFrame)
        assertEquals(1, analyzedFrames)
        assertTrue(activeFrame.closed)

        // Dispose selectively unbinds only bound Preview and ImageAnalysis, closes detector, shuts down executor.
        dispose()
        assertEquals(
            listOf<UseCase>(fakeProvider.boundPreviews.single(), fakeProvider.boundAnalyses.single()),
            fakeProvider.unboundUseCases,
        )
        assertTrue(analyzerClosed)
        assertTrue(executor.isShutdown)

        // Late frame arriving after disposal must close ImageProxy immediately without calling closed detector.
        val lateFrame = FakePoseCaptureImageProxy()
        analyzer?.analyze(lateFrame)
        assertTrue("Late ImageProxy must be closed immediately after disposal", lateFrame.closed)
        assertEquals("Closed detector must not be invoked for late frames", 1, analyzedFrames)
    }

    @Test
    fun timelineControlsManageKeyframesAndPublishMultiKeyframeAnim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        var uploadedBytes: ByteArray? = null
        val animationsFolderId = UUID.randomUUID()
        val uploadedAssetId = UUID.randomUUID()

        val fakeActions = object : PoserPublishActions {
            override fun compilePose(options: PoseAnimExportOptions): CompiledPoseAnim = host.avatarPoser.compileCurrentPoseAnim(options)

            override suspend fun requestAnimationUploadQuote(name: String, description: String): AssetUploadQuote = AssetUploadQuote(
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

            override suspend fun uploadAnimationAsset(
                name: String,
                animBytes: ByteArray,
                description: String,
                quote: AssetUploadQuote,
            ): UploadedAssetResult {
                uploadedBytes = animBytes
                return UploadedAssetResult(
                    assetId = uploadedAssetId,
                    inventoryItemId = UUID.randomUUID(),
                    folderId = animationsFolderId,
                )
            }

            override fun finishPublish(assetId: UUID, playInWorld: Boolean) {
                if (playInWorld) {
                    host.avatarPoser.setAvatarPoserEnabled(false)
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

        // Apply preset 1 and add keyframe #1
        val _ = composeRule.onNodeWithTag("poser_preset_relaxed").performScrollTo().performClick()
        composeRule.waitForIdle()
        expandPoserAccordion("poser_accordion_timeline")
        val _ = composeRule.onNodeWithTag("poser_timeline_add_keyframe_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, host.avatarPoseTimelineState.value.keyframes.size)

        // Apply preset 2 and add keyframe #2
        val _ = composeRule.onNodeWithTag("poser_preset_wave").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_timeline_add_keyframe_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)

        // Duplicate and move keyframe #3 later, then toggle play/pause
        val _ = composeRule.onNodeWithTag("poser_timeline_duplicate_keyframe_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(3, host.avatarPoseTimelineState.value.keyframes.size)

        val timeBeforeMove = host.avatarPoseTimelineState.value.keyframes.last().timeSec
        val _ = composeRule.onNodeWithTag("poser_timeline_move_later_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(host.avatarPoseTimelineState.value.keyframes.last().timeSec > timeBeforeMove)

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("poser_timeline_play_button")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.mainClock.advanceTimeBy(64L)
            assertTrue(host.avatarPoseTimelineState.value.isPlaying)
            val _ = composeRule.onNodeWithTag("poser_timeline_play_button").performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertFalse(host.avatarPoseTimelineState.value.isPlaying)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()

        // Publish the multi-keyframe timeline through the two-step fee quote dialog
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_publish_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_request_quote_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_publish_fee_confirm_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_publish_confirm_upload_button").performClick()
        composeRule.waitForIdle()

        val payload = uploadedBytes
        assertNotNull("Multi-keyframe animation payload must be uploaded", payload)
        val decoded = AnimDecoder.decode(payload!!)
        assertTrue("Multi-keyframe animation duration should exceed 0.5s", decoded.duration > 0.5f)
        assertTrue(
            "Expected multiple rotation keyframes in compiled .anim",
            decoded.joints.any { it.rotations.size >= 2 },
        )
    }

    @Test
    fun poseCaptureDialogRecordsBodyAndFaceMocapClipsAndStopsAt60sLimit() {
        var fakeClockMs = 1_000L
        var capturedClip: MocapProcessResult? = null
        var liveLandmarksCb: ((Map<BodyLandmarkType, BodyLandmark3D>) -> Unit)? = null
        var liveFaceCb: ((FaceCaptureFrame?) -> Unit)? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseCaptureDialog(
                    onDismiss = {},
                    onLandmarksCaptured = { _, _ -> },
                    onFaceCaptured = { _, _ -> },
                    onMocapClipCaptured = { clip -> capturedClip = clip },
                    hasCameraHardwareOverride = true,
                    cameraPermissionGrantedOverride = true,
                    liveCameraPreviewOverride = { _, _ -> },
                    onLiveCaptureCallbacksReady = { onLandmarks, _ -> liveLandmarksCb = onLandmarks },
                    onLiveFaceCallbackReady = { onFace -> liveFaceCb = onFace },
                    recordingClockMs = { fakeClockMs },
                )
            }
        }

        // Switch to Record Clip mode and activate live camera
        val _ = composeRule.onNodeWithTag("poser_capture_action_record")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_record_status_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_record_start_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Feed body pose frames over 1.2s
        val baseLandmarks = mapOf(
            BodyLandmarkType.LEFT_HIP to BodyLandmark3D(0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_HIP to BodyLandmark3D(-0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(-0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_ELBOW to BodyLandmark3D(0.32f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_WRIST to BodyLandmark3D(0.45f, -0.50f, 0.0f, 0.95f),
        )
        for (step in 0..8) {
            fakeClockMs = 1_000L + step * 150L
            val raisedY = -0.50f - step * 0.05f
            val frameLandmarks = baseLandmarks + mapOf(
                BodyLandmarkType.LEFT_ELBOW to BodyLandmark3D(0.28f, raisedY, 0.0f, 0.95f),
                BodyLandmarkType.LEFT_WRIST to BodyLandmark3D(0.36f, raisedY - 0.15f, 0.0f, 0.95f),
            )
            composeRule.runOnIdle {
                liveLandmarksCb?.invoke(frameLandmarks)
            }
            composeRule.waitForIdle()
        }

        // Skeleton overlay and frame counter must be visible during body recording
        val _ = composeRule.onNodeWithTag("poser_capture_skeleton_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_record_frames")
            .assertTextContains("9", substring = true)

        // Stop & Import delivers the processed clip
        val _ = composeRule.onNodeWithTag("poser_capture_record_stop_button").performClick()
        composeRule.waitForIdle()

        val bodyClip = capturedClip
        assertNotNull("Stopping body recording must emit a processed MocapProcessResult", bodyClip)
        assertTrue(bodyClip!!.keyframes.size >= 2)
        assertTrue(bodyClip.durationSec > 0.5f)

        // Switch to Face mode and test auto-stop at 60.0s hard limit
        capturedClip = null
        val _ = composeRule.onNodeWithTag("poser_capture_mode_face").performClick()
        composeRule.waitForIdle()
        fakeClockMs = 10_000L
        val _ = composeRule.onNodeWithTag("poser_capture_record_start_button").performClick()
        composeRule.waitForIdle()

        val faceTimestamps = listOf(10_000L, 10_500L, 11_000L, 70_100L)
        for ((idx, ts) in faceTimestamps.withIndex()) {
            fakeClockMs = ts
            val smile = 0.2f + idx * 0.2f
            composeRule.runOnIdle {
                liveFaceCb?.invoke(
                    FaceCaptureFrame(
                        blendshapes = mapOf("mouthSmileLeft" to smile, "mouthSmileRight" to smile),
                        headEulerDeg = FaceHeadEulerDeg(pitchDeg = -2f, yawDeg = idx * 4f, rollDeg = 0f),
                    ),
                )
            }
            composeRule.waitForIdle()
        }

        val faceClip = capturedClip
        assertNotNull("Exceeding 60.0s must auto-stop and emit the recorded face clip", faceClip)
        assertTrue(faceClip!!.durationSec <= 60.0f)
        assertTrue(faceClip.keyframes.size >= 2)
    }

    @Test
    fun defaultPoseCaptureCameraSessionBinderEnforcesTierFrameIntervalAndClosesSkippedFrames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED

        val cases = listOf(
            Triple(DeviceTier.CONSTRAINED, 100L, Size(320, 240)),
            Triple(DeviceTier.STANDARD, 33L, Size(640, 480)),
        )
        for ((tier, expectedIntervalMs, expectedTargetSize) in cases) {
            val previewView = PreviewView(app)
            val fakeProvider = FakePoseCaptureCameraProvider()
            val executor = Executors.newSingleThreadExecutor()
            var nowMs = 1_000L
            var capturedAnalyzer: ImageAnalysis.Analyzer? = null
            var analyzedFrames = 0

            val dispose = defaultPoseCaptureCameraSessionBinder(
                previewView = previewView,
                captureMode = PoseCaptureMode.BODY,
                useFrontCamera = false,
                lifecycleOwner = owner,
                onLandmarksDetected = {},
                onFaceDetected = {},
                onDetectionError = {},
                onCameraError = {},
                deviceTier = tier,
                clockMs = { nowMs },
                providerLoader = PoseCaptureCameraProviderLoader { _, _, onReady ->
                    onReady { fakeProvider }
                },
                frameAnalyzerFactory = { _, _, _, _, _ ->
                    Result.success(
                        object : PoseCaptureFrameAnalyzer {
                            override fun analyze(imageProxy: ImageProxy) {
                                analyzedFrames++
                                imageProxy.close()
                            }

                            override fun close() = Unit
                        },
                    )
                },
                mainExecutorProvider = { Executor { it.run() } },
                analysisExecutorFactory = { executor },
                imageAnalysisFactory = { analysisExec, analyzer ->
                    capturedAnalyzer = analyzer
                    createLiveCaptureImageAnalysis(
                        targetSize = LiveCaptureBudget.forTier(tier).analysisTargetSize,
                    ).apply {
                        setAnalyzer(analysisExec, analyzer)
                    }
                },
            )
            try {
                assertEquals(
                    expectedTargetSize,
                    fakeProvider.boundAnalyses.single().resolutionSelector?.resolutionStrategy?.boundSize,
                )
                val analyzer = requireNotNull(capturedAnalyzer)

                // First frame is always processed.
                val firstFrame = FakePoseCaptureImageProxy()
                analyzer.analyze(firstFrame)
                assertEquals(1, analyzedFrames)
                assertTrue(firstFrame.closed)

                // Excess frame arriving before expectedIntervalMs is skipped and closed immediately.
                nowMs += expectedIntervalMs - 1L
                val skippedFrame = FakePoseCaptureImageProxy()
                analyzer.analyze(skippedFrame)
                assertEquals("Excess frame for $tier must not invoke analyzer", 1, analyzedFrames)
                assertTrue("Skipped ImageProxy for $tier must be closed immediately", skippedFrame.closed)

                // Frame arriving at expectedIntervalMs is processed.
                nowMs += 1L
                val nextFrame = FakePoseCaptureImageProxy()
                analyzer.analyze(nextFrame)
                assertEquals(2, analyzedFrames)
                assertTrue(nextFrame.closed)
            } finally {
                dispose()
            }
        }
    }

    @Test
    fun poseCaptureDialogStopsActiveLiveCameraOnAggressiveMemoryTrimFromViewerHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activePreviewCount = 0
        var previewDisposeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseCaptureDialog(
                    onDismiss = {},
                    onLandmarksCaptured = { _, _ -> },
                    onFaceCaptured = { _, _ -> },
                    hasCameraHardwareOverride = true,
                    cameraPermissionGrantedOverride = true,
                    deviceTier = DeviceTier.CONSTRAINED,
                    trimEvent = host.poserCaptureTrimEvent,
                    liveCameraPreviewOverride = { _, _ ->
                        DisposableEffect(Unit) {
                            activePreviewCount += 1
                            onDispose {
                                activePreviewCount -= 1
                                previewDisposeCount += 1
                            }
                        }
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, activePreviewCount)
        assertEquals(0, previewDisposeCount)

        // Normal trim keeps live camera active.
        composeRule.runOnIdle {
            host.trimMemory(MemoryTrimTier.NORMAL)
        }
        composeRule.waitForIdle()
        assertEquals(1, activePreviewCount)
        assertEquals(0, previewDisposeCount)

        // Aggressive trim stops active live camera and displays localized low-memory notice.
        composeRule.runOnIdle {
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        }
        composeRule.waitForIdle()
        assertEquals(0, activePreviewCount)
        assertEquals(1, previewDisposeCount)
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.world_poser_capture_paused_low_memory),
        ).assertIsDisplayed()
    }

    @Test
    fun defaultPoseCaptureCameraSessionBinderReportsMissingPoseModelAndShutsDownExecutorCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED
        val previewView = PreviewView(app)
        val executor = Executors.newSingleThreadExecutor()
        var reportedError: Throwable? = null

        val dispose = defaultPoseCaptureCameraSessionBinder(
            previewView = previewView,
            captureMode = PoseCaptureMode.BODY,
            useFrontCamera = false,
            lifecycleOwner = owner,
            onLandmarksDetected = {},
            onFaceDetected = {},
            onDetectionError = {},
            onCameraError = { reportedError = it },
            mainExecutorProvider = { Executor { it.run() } },
            analysisExecutorFactory = { executor },
        )
        try {
            assertTrue(
                "Expected PoseModelUnavailableException when pose_landmarker.task is absent, got $reportedError",
                reportedError is PoseModelUnavailableException,
            )
            assertTrue(
                "Analysis executor must shut down when PoseLandmarker creation fails",
                executor.isShutdown,
            )
        } finally {
            dispose()
        }
    }

    @Test
    fun timelineDeleteKeyframeShowsUndoSnackbarAndRestoresDeletedKeyframe() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()
        host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 20f, yawDeg = 5f, rollDeg = 0f))
        host.avatarPoser.commitAvatarPoseEdit()
        val firstKf = host.avatarPoser.addTimelineKeyframe(0f)
        host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 35f, yawDeg = -10f, rollDeg = 0f))
        host.avatarPoser.commitAvatarPoseEdit()
        val secondKf = host.avatarPoser.addTimelineKeyframe(1.0f)
        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(modifier = Modifier.size(412.dp, 900.dp)) {
                        PoserDrawer(host = host, onClose = {})
                        SnackbarHost(hostState = snack)
                    }
                }
            }
        }

        expandPoserAccordion("poser_accordion_timeline")
        val _ = composeRule.onNodeWithTag("poser_timeline_delete_keyframe_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, host.avatarPoseTimelineState.value.keyframes.size)
        assertEquals(firstKf.id, host.avatarPoseTimelineState.value.keyframes.single().id)

        val _ = composeRule.onNodeWithText(app.getString(R.string.world_poser_timeline_delete_keyframe_undo))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)
        assertTrue(host.avatarPoseTimelineState.value.keyframes.any { it.id == secondKf.id })
        assertFalse(host.avatarPoseTimelineState.value.isPlaying)
    }

    @Test
    fun resetJointShowsUndoSnackbarOnlyWhenPosedAndRestoresJoint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val snackbarHostState = SnackbarHostState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.size(412.dp, 900.dp)) {
                        PoserDrawer(host = host, onClose = {})
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        // Tapping Reset Joint with no posed bone must not show an undo snackbar.
        val _ = composeRule.onNodeWithTag("poser_reset_joint_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(null, snackbarHostState.currentSnackbarData)

        // Pose mHead (default active joint in HEAD_SPINE) and reset it.
        composeRule.runOnIdle {
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 22f, yawDeg = -14f, rollDeg = 6f))
            host.avatarPoser.commitAvatarPoseEdit()
        }
        composeRule.waitForIdle()
        assertTrue(host.avatarPoseState.value.rotations.containsKey("mHead"))

        val _ = composeRule.onNodeWithTag("poser_reset_joint_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(host.avatarPoseState.value.rotations.containsKey("mHead"))
        assertNotNull(snackbarHostState.currentSnackbarData)

        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action)).performClick()
        composeRule.waitForIdle()
        val restored = host.avatarPoseState.value.rotations["mHead"]
        assertNotNull(restored)
        assertEquals(22f, restored!!.pitchDeg, 1e-3f)
        assertEquals(-14f, restored.yawDeg, 1e-3f)
    }

    @Test
    fun resetTargetAndResetAllRestoreClearedTimelineKeyframesOnUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        val snackbarHostState = SnackbarHostState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.size(412.dp, 900.dp)) {
                        PoserDrawer(host = host, onClose = {})
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        // Tapping Reset Target with no active pose, offset, or keyframes skips undo snackbar.
        expandPoserAccordion("poser_accordion_spatial_alignment")
        val _ = composeRule.onNodeWithTag("poser_reset_target_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(null, snackbarHostState.currentSnackbarData)

        // Stage a pose, spatial offset, and two timeline keyframes.
        composeRule.runOnIdle {
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 15f, yawDeg = 0f, rollDeg = 0f))
            host.avatarPoser.commitAvatarPoseEdit()
            host.avatarPoser.setAvatarSpatialOffset(AvatarSpatialOffset(deltaX = 0.4f))
            val _ = host.avatarPoser.addTimelineKeyframe(0f)
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 30f, yawDeg = 0f, rollDeg = 0f))
            host.avatarPoser.commitAvatarPoseEdit()
            val _ = host.avatarPoser.addTimelineKeyframe(1.2f)
        }
        composeRule.waitForIdle()
        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)

        // Reset Target clears pose, offset, and timeline; Undo restores all of them.
        val _ = composeRule.onNodeWithTag("poser_reset_target_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.avatarPoseTimelineState.value.keyframes.isEmpty())
        assertTrue(host.avatarPoser.activeTargetSpatialOffset().isZero)
        val _ = composeRule.onNodeWithText(app.getString(R.string.world_poser_reset_target_undo)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action)).performClick()
        composeRule.waitForIdle()
        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)
        assertEquals(0.4f, host.avatarPoser.activeTargetSpatialOffset().deltaX, 1e-3f)

        // Reset All clears pose and timeline; Undo restores cleared timeline keyframes.
        val _ = composeRule.onNodeWithTag("poser_reset_all_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.avatarPoseTimelineState.value.keyframes.isEmpty())
        val _ = composeRule.onNodeWithText(app.getString(R.string.world_poser_reset_all_undo)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action)).performClick()
        composeRule.waitForIdle()
        assertEquals(2, host.avatarPoseTimelineState.value.keyframes.size)
        assertFalse(host.avatarPoseTimelineState.value.isPlaying)
    }

    @Test
    fun exportAnimSanitizesCompileAndSafWriteFailures() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        // Stage a nearby avatar pose while self pose is empty so Export is enabled via active target
        // bones, causing compileCurrentPoseAnim (which compiles self pose) to fail with an internal error.
        val partnerId = UUID.randomUUID()
        host.avatarPoser.selectTargetAvatar(partnerId)
        host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 12f, yawDeg = 0f, rollDeg = 0f))
        host.avatarPoser.commitAvatarPoseEdit()

        val snackbarHostState = SnackbarHostState()
        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    dispatchResult(requestCode, Uri.parse("content://invalid.linkpoint.test/secret_path.anim"))
                }
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalActivityResultRegistryOwner provides fakeRegistryOwner,
                ) {
                    Box(modifier = Modifier.size(412.dp, 900.dp)) {
                        PoserDrawer(host = host, onClose = {})
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        // Compile failure must display localized world_poser_invalid_pose, not raw exception text.
        expandPoserAccordion("poser_accordion_publish_capture")
        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val expectedCompileMsg = app.getString(
            R.string.world_poser_export_failed,
            app.getString(R.string.world_poser_invalid_pose),
        )
        assertEquals(expectedCompileMsg, snackbarHostState.currentSnackbarData?.visuals?.message)
        composeRule.runOnIdle { snackbarHostState.currentSnackbarData?.dismiss() }

        // Now pose self so compilation succeeds and SAF write fails on the unopenable URI.
        composeRule.runOnIdle {
            host.avatarPoser.selectTargetAvatar(null)
            host.avatarPoser.setAvatarPoseBone("mHead", BoneRotationDeg(pitchDeg = 18f, yawDeg = 4f, rollDeg = 0f))
            host.avatarPoser.commitAvatarPoseEdit()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_export_anim_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            snackbarHostState.currentSnackbarData != null
        }
        val actualIoMsg = snackbarHostState.currentSnackbarData?.visuals?.message.orEmpty()
        val expectedIoMsg = app.getString(
            R.string.world_poser_export_failed,
            app.getString(R.string.world_poser_export_io_error),
        )
        assertEquals(expectedIoMsg, actualIoMsg)
        assertFalse("Export error must not leak raw URI", actualIoMsg.contains("secret_path.anim"))
    }
}
