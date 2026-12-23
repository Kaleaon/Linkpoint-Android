package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreFallbackReason
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughBackend
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import org.junit.Assert.assertEquals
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
    fun passthroughOverlayAdaptsToCyberpunkMetroAndPolishedLookShapes() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var observedLook: ResolvedLook? = null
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
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                observedLook = LocalLinkpointLook.current
                WorldCameraPassthroughOverlay(
                    state = anchoredState,
                    notice = "Anchor calibrated.",
                    captureMode = PhototoolsCaptureMode.PHOTO,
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
                )
            }
        }

        val interactiveTags = listOf(
            "ar_passthrough_reset_anchor",
            "ar_passthrough_live_light_match",
            "ar_passthrough_switch_camera",
            "ar_passthrough_phototools",
            "ar_passthrough_mode_photo",
            "ar_passthrough_mode_video",
            "ar_passthrough_shutter",
        )

        fun assertOverlayHealthy() {
            val _ = composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("ar_passthrough_mode_switch").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("ar_passthrough_live_light_match").assertIsSelected()
            val _ = composeRule.onNodeWithTag("ar_passthrough_mode_photo").assertIsSelected()
            for (tag in interactiveTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }

        // CYBERPUNK -> chamfered CutCornerShape for button/badge/chip/seg shapes.
        assertOverlayHealthy()
        assertTrue(observedLook?.buttonShape is CutCornerShape)
        assertTrue(observedLook?.badgeShape is CutCornerShape)
        assertTrue(observedLook?.chipShape is CutCornerShape)
        assertTrue(observedLook?.segShape is CutCornerShape)

        // METRO -> sharp RectangleShape.
        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        assertOverlayHealthy()
        assertEquals(RectangleShape, observedLook?.buttonShape)
        assertEquals(RectangleShape, observedLook?.badgeShape)
        assertEquals(RectangleShape, observedLook?.chipShape)
        assertEquals(RectangleShape, observedLook?.segShape)

        // POLISHED -> rounded shapes.
        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        assertOverlayHealthy()
        assertTrue(observedLook?.buttonShape is RoundedCornerShape)
        assertTrue(observedLook?.badgeShape is RoundedCornerShape)
        assertTrue(observedLook?.chipShape is RoundedCornerShape)
        assertTrue(observedLook?.segShape is RoundedCornerShape)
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
}
