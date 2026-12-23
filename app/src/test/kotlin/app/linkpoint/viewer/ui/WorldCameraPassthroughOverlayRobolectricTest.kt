package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreFallbackReason
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughBackend
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.SavedVideoClip
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.VideoStopReason
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class WorldCameraPassthroughOverlayRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun arCoreAnchoredOverlayShowsAllControlsMeetsTouchTargetsAndDispatchesCallbacks() {
        var exitClicks = 0
        var resetClicks = 0
        var lightMatchClicks = 0
        var lensClicks = 0
        var phototoolsClicks = 0
        var shutterClicks = 0
        var selectedMode = PhototoolsCaptureMode.PHOTO

        val anchoredState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldCameraPassthroughOverlay(
                    state = anchoredState,
                    notice = null,
                    captureMode = selectedMode,
                    videoRecordingSupported = true,
                    isVideoRecording = false,
                    isCapturingPhoto = false,
                    onExitPassthrough = { exitClicks++ },
                    onResetAnchor = { resetClicks++ },
                    onRecenter = {},
                    onToggleLiveLightMatch = { lightMatchClicks++ },
                    onToggleLens = { lensClicks++ },
                    onOpenPhototools = { phototoolsClicks++ },
                    onSelectCaptureMode = { selectedMode = it },
                    onShutterClick = { shutterClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
        composeRule.onNodeWithText("Surface Anchored").assertIsDisplayed()
        composeRule.onNodeWithText("Reset Anchor").assertIsDisplayed()
        composeRule.onNodeWithText("Live Light Match").assertIsDisplayed()
        composeRule.onNodeWithText("Rear camera").assertIsDisplayed()
        composeRule.onNodeWithText("Phototools").assertIsDisplayed()
        composeRule.onNodeWithText("Photo").assertIsDisplayed()
        composeRule.onNodeWithText("Video").assertIsDisplayed()

        // Verify WCAG 2.2 minimum 48dp touch targets across all interactive controls.
        val interactiveTags = listOf(
            "ar_passthrough_exit",
            "ar_passthrough_reset_anchor",
            "ar_passthrough_live_light_match",
            "ar_passthrough_switch_camera",
            "ar_passthrough_phototools",
            "ar_passthrough_mode_photo",
            "ar_passthrough_mode_video",
            "ar_passthrough_shutter",
        )
        for (tag in interactiveTags) {
            composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        composeRule.onNodeWithTag("ar_passthrough_exit").performClick()
        composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        composeRule.onNodeWithTag("ar_passthrough_live_light_match").performClick()
        composeRule.onNodeWithTag("ar_passthrough_switch_camera").performClick()
        composeRule.onNodeWithTag("ar_passthrough_phototools").performClick()
        composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()

        assertEquals(1, exitClicks)
        assertEquals(1, resetClicks)
        assertEquals(1, lightMatchClicks)
        assertEquals(1, lensClicks)
        assertEquals(1, phototoolsClicks)
        assertEquals(PhototoolsCaptureMode.VIDEO, selectedMode)
        assertEquals(1, shutterClicks)
    }

    @Test
    fun cameraX2dFallbackShowsFallbackTitleNoticeRecenterAndHidesLiveLightMatch() {
        var recenterClicks = 0
        val fallbackState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.FRONT,
            backend = CameraPassthroughBackend.CAMERAX_2D,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreFallbackReason = ArCoreFallbackReason.FRONT_CAMERA,
            liveLightMatchEnabled = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldCameraPassthroughOverlay(
                    state = fallbackState,
                    notice = "Using 2D passthrough on front camera.",
                    captureMode = PhototoolsCaptureMode.PHOTO,
                    videoRecordingSupported = true,
                    isVideoRecording = false,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = { recenterClicks++ },
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {},
                    onShutterClick = {},
                )
            }
        }

        composeRule.onNodeWithText("2D Passthrough").assertIsDisplayed()
        composeRule.onNodeWithText("Recenter").assertIsDisplayed()
        composeRule.onNodeWithText("Front camera").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_live_light_match").assertDoesNotExist()

        composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        assertTrue(recenterClicks == 1)
    }

    @Test
    fun passthroughControlsEmitExpectedSemanticAudioCuesAndSuppressAlreadySelectedMode() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var selectedMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        val anchoredState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    WorldCameraPassthroughOverlay(
                        state = anchoredState,
                        notice = null,
                        captureMode = selectedMode,
                        videoRecordingSupported = true,
                        isVideoRecording = false,
                        isCapturingPhoto = false,
                        onExitPassthrough = {},
                        onResetAnchor = {},
                        onRecenter = {},
                        onToggleLiveLightMatch = {},
                        onToggleLens = {},
                        onOpenPhototools = {},
                        onSelectCaptureMode = { selectedMode = it },
                        onShutterClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // Reset Anchor, pill button, and shutter emit BUTTON_TAP
        composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        composeRule.onNodeWithTag("ar_passthrough_live_light_match").performClick()
        composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                UiInteractionSound.BUTTON_TAP,
                UiInteractionSound.BUTTON_TAP,
                UiInteractionSound.BUTTON_TAP,
            ),
            capturedSounds,
        )

        // Tapping already-selected Photo mode stays quiet
        capturedSounds.clear()
        composeRule.onNodeWithTag("ar_passthrough_mode_photo").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        // Switching to Video mode emits SELECTION_TICK once
        composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // Re-tapping now-selected Video mode stays quiet
        capturedSounds.clear()
        composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)
    }

    @Test
    fun activeRecordingLocksModeSegmentsShowsLiveDurationBadgeAndKeepsStopShutter() {
        var selectedMode by mutableStateOf(PhototoolsCaptureMode.VIDEO)
        var isRecording by mutableStateOf(true)
        var isBusy by mutableStateOf(false)
        var elapsedMs by mutableLongStateOf(65_000L)
        var shutterClicks = 0
        var modeSelectCalls = 0

        val anchoredState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldCameraPassthroughOverlay(
                    state = anchoredState,
                    notice = null,
                    captureMode = selectedMode,
                    videoRecordingSupported = true,
                    isVideoRecording = isRecording,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = {},
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {
                        modeSelectCalls++
                        selectedMode = it
                    },
                    onShutterClick = { shutterClicks++ },
                    isVideoBusy = isBusy,
                    videoElapsedMs = elapsedMs,
                )
            }
        }

        // Recording duration badge is visible with formatted time and mode segments are locked.
        composeRule.onNodeWithTag("ar_passthrough_recording_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_recording_duration").assertTextContains("01:05")
        composeRule.onNodeWithTag("ar_passthrough_mode_photo").assertIsNotEnabled()
        composeRule.onNodeWithTag("ar_passthrough_mode_video").assertIsNotEnabled()
        composeRule.onNodeWithTag("ar_passthrough_shutter")
            .assertIsEnabled()
            .assertContentDescriptionEquals("Stop video recording")
        composeRule.onNodeWithTag("ar_passthrough_shutter_stop_indicator", useUnmergedTree = true)
            .assertIsDisplayed()

        // Tapping Photo while recording does not change captureMode.
        composeRule.onNodeWithTag("ar_passthrough_mode_photo").performClick()
        composeRule.waitForIdle()
        assertEquals(0, modeSelectCalls)
        assertEquals(PhototoolsCaptureMode.VIDEO, selectedMode)

        // Even if captureMode is PHOTO while recording is active, shutter remains Stop.
        composeRule.runOnIdle {
            selectedMode = PhototoolsCaptureMode.PHOTO
            elapsedMs = 72_000L
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_recording_duration").assertTextContains("01:12")
        composeRule.onNodeWithTag("ar_passthrough_shutter")
            .assertContentDescriptionEquals("Stop video recording")
        composeRule.onNodeWithTag("ar_passthrough_shutter_stop_indicator", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()
        assertEquals(1, shutterClicks)

        // While busy (starting/stopping), both mode segments and shutter are disabled.
        composeRule.runOnIdle {
            isRecording = false
            isBusy = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_recording_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_passthrough_mode_photo").assertIsNotEnabled()
        composeRule.onNodeWithTag("ar_passthrough_mode_video").assertIsNotEnabled()
        composeRule.onNodeWithTag("ar_passthrough_shutter").assertIsNotEnabled()
        composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()
        assertEquals(1, shutterClicks)

        // Once idle, mode segments and shutter re-enable.
        composeRule.runOnIdle { isBusy = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_mode_photo").assertIsEnabled()
        composeRule.onNodeWithTag("ar_passthrough_mode_video").assertIsEnabled()
        composeRule.onNodeWithTag("ar_passthrough_shutter").assertIsEnabled()
    }

    @Test
    fun captureStatusRendersInOverlayNoticeWithPriorityOverFallbackNotice() {
        var captureStatus by mutableStateOf<String?>("Not enough free storage to record video.")
        val fallbackNotice = "Using 2D passthrough on front camera."
        val fallbackState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.FRONT,
            backend = CameraPassthroughBackend.CAMERAX_2D,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreFallbackReason = ArCoreFallbackReason.FRONT_CAMERA,
            liveLightMatchEnabled = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldCameraPassthroughOverlay(
                    state = fallbackState,
                    notice = fallbackNotice,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    isVideoRecording = false,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = {},
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {},
                    onShutterClick = {},
                    captureStatus = captureStatus,
                )
            }
        }

        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithText("Not enough free storage to record video.").assertIsDisplayed()
        composeRule.onNodeWithText(fallbackNotice).assertDoesNotExist()

        // Once captureStatus clears, the ambient fallback notice resumes.
        composeRule.runOnIdle { captureStatus = null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithText(fallbackNotice).assertIsDisplayed()
    }

    @Test
    fun videoRecordingSideEffectsSurfacePolicyErrorAndSavedClipInOverlay() {
        val videoStateFlow = MutableStateFlow(VideoRecordingSnapshot())
        var captureStatus by mutableStateOf<String?>(null)
        val anchoredState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = true,
        )

        composeRule.setContent {
            val ctx = LocalContext.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldVideoRecordingSideEffects(
                    videoRecordingStateFlow = videoStateFlow,
                    context = ctx,
                    isFreezeFrameEnabled = { false },
                    onDisableFreezeFrame = {},
                    getCaptureStatus = { captureStatus },
                    onCaptureStatusChange = { captureStatus = it },
                    onHaptic = {},
                )
                val videoState by videoStateFlow.collectAsState()
                WorldCameraPassthroughOverlay(
                    state = anchoredState,
                    notice = null,
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    isVideoRecording = videoState.isRecording,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = {},
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {},
                    onShutterClick = {},
                    captureStatus = captureStatus,
                    isVideoBusy = videoState.isBusy,
                    videoElapsedMs = videoState.elapsedMs,
                )
            }
        }

        // Policy failure sets captureStatus and renders visibly inside the overlay.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(
                state = VideoRecordingState.ERROR,
                lastBlockReason = VideoPolicyBlockReason.INSUFFICIENT_STORAGE,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        val errorStatus = requireNotNull(captureStatus)
        assertTrue(errorStatus.isNotBlank())
        composeRule.onNodeWithText(errorStatus).assertIsDisplayed()

        // Active recording updates captureStatus and displays the live duration badge.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(
                state = VideoRecordingState.RECORDING,
                resolution = VideoResolution.HD_720P,
                elapsedMs = 5_000L,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_recording_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_recording_duration").assertTextContains("00:05")
        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()

        // Stopping with a saved clip hides the duration badge and shows the saved clip confirmation.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(
                state = VideoRecordingState.IDLE,
                lastStopReason = VideoStopReason.USER_STOPPED,
                lastSavedClip = SavedVideoClip(
                    uri = Uri.parse("content://media/external/video/media/42"),
                    displayName = "Linkpoint_AR_Clip.mp4",
                    durationMs = 5_000L,
                    resolution = VideoResolution.HD_720P,
                    shareCaption = null,
                ),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ar_passthrough_recording_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithText("Linkpoint_AR_Clip.mp4", substring = true).assertIsDisplayed()
    }

    @Test
    fun transitionResolversPrioritizeStopRecordingAndGuardModeChanges() {
        val recording = VideoRecordingSnapshot(state = VideoRecordingState.RECORDING)
        val starting = VideoRecordingSnapshot(state = VideoRecordingState.STARTING)
        val stopping = VideoRecordingSnapshot(state = VideoRecordingState.STOPPING)
        val idle = VideoRecordingSnapshot(state = VideoRecordingState.IDLE)

        // Shutter prioritizes STOP_RECORDING even when captureMode is PHOTO or video is unsupported.
        assertEquals(
            ArPassthroughShutterAction.STOP_RECORDING,
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = true,
                captureMode = PhototoolsCaptureMode.PHOTO,
                videoState = recording,
            ),
        )
        assertEquals(
            ArPassthroughShutterAction.STOP_RECORDING,
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = false,
                captureMode = PhototoolsCaptureMode.PHOTO,
                videoState = recording,
            ),
        )
        assertEquals(
            ArPassthroughShutterAction.IGNORE,
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = true,
                captureMode = PhototoolsCaptureMode.VIDEO,
                videoState = starting,
            ),
        )
        assertEquals(
            ArPassthroughShutterAction.START_RECORDING,
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = true,
                captureMode = PhototoolsCaptureMode.VIDEO,
                videoState = idle,
            ),
        )
        assertEquals(
            ArPassthroughShutterAction.CAPTURE_PHOTO,
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = true,
                captureMode = PhototoolsCaptureMode.PHOTO,
                videoState = idle,
            ),
        )

        // Mode changes are blocked while recording or busy, and allowed when idle.
        assertEquals(
            PhototoolsCaptureMode.VIDEO,
            resolveArPassthroughCaptureMode(
                currentMode = PhototoolsCaptureMode.VIDEO,
                requestedMode = PhototoolsCaptureMode.PHOTO,
                videoState = recording,
            ),
        )
        assertEquals(
            PhototoolsCaptureMode.VIDEO,
            resolveArPassthroughCaptureMode(
                currentMode = PhototoolsCaptureMode.VIDEO,
                requestedMode = PhototoolsCaptureMode.PHOTO,
                videoState = stopping,
            ),
        )
        assertEquals(
            PhototoolsCaptureMode.PHOTO,
            resolveArPassthroughCaptureMode(
                currentMode = PhototoolsCaptureMode.VIDEO,
                requestedMode = PhototoolsCaptureMode.PHOTO,
                videoState = idle,
            ),
        )

        // Top notice prioritizes non-blank captureStatus over fallbackNotice.
        assertEquals("Saved clip", resolveArPassthroughTopNotice("Saved clip", "2D fallback"))
        assertEquals("2D fallback", resolveArPassthroughTopNotice("   ", "2D fallback"))
        assertNull(resolveArPassthroughTopNotice(null, ""))
    }
}
