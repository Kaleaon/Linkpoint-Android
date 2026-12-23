package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.linkpoint.viewer.theme.ChromeProfile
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private fun readTextStyle(
        node: SemanticsNodeInteraction,
        label: String,
    ): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected non-empty TextLayoutResult on $label", results.isNotEmpty())
        return results.first().layoutInput.style
    }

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

        val _ = composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Surface Anchored").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Reset Anchor").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Live Light Match").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Rear camera").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Phototools").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Photo").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Video").assertIsDisplayed()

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
            val _ = composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("ar_passthrough_exit").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_live_light_match").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_switch_camera").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_phototools").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()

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

        val _ = composeRule.onNodeWithText("2D Passthrough").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Recenter").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Front camera").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_live_light_match").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        assertTrue(recenterClicks == 1)
    }

    @Test
    fun brutalistArCoreAnchoredOverlayUsesBrutalistLookTokensMonospaceUppercaseAndMeetsTouchTargets() {
        var exitClicks = 0
        var resetClicks = 0
        var lightMatchClicks = 0
        var lensClicks = 0
        var phototoolsClicks = 0
        var shutterClicks = 0
        var selectedMode = PhototoolsCaptureMode.PHOTO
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
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                observedLook = LocalLinkpointLook.current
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

        val look = requireNotNull(observedLook) { "Expected LocalLinkpointLook in Brutalist composition" }
        assertEquals(ChromeProfile.BRUTALIST, look.chromeProfile)
        assertEquals(RectangleShape, look.chipShape)
        assertEquals(RectangleShape, look.buttonShape)
        assertEquals(RectangleShape, look.segShape)
        assertEquals(RectangleShape, look.badgeShape)
        assertEquals(RectangleShape, look.hudStatusIndicatorShape)
        assertEquals(1.0f, look.hudOverlaySurfaceAlpha, 0.001f)
        assertEquals(1.0f, look.hudOverlayBorderAlpha, 0.001f)
        assertEquals(1.0f, look.hudChipInactiveAlpha, 0.001f)
        assertEquals(1.dp, look.hudOverlayBorderWidth)
        assertEquals(4.dp, look.densityTokens.listSpacing)
        assertEquals(8.dp, look.densityTokens.screenPadding)
        assertTrue(look.uppercaseLabels)

        val _ = composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
        val statusNode = composeRule.onNodeWithText("SURFACE ANCHORED").assertIsDisplayed()
        val resetNode = composeRule.onNodeWithText("RESET ANCHOR").assertIsDisplayed()
        val lightMatchNode = composeRule.onNodeWithText("LIVE LIGHT MATCH").assertIsDisplayed()
        val rearCameraNode = composeRule.onNodeWithText("REAR CAMERA").assertIsDisplayed()
        val phototoolsNode = composeRule.onNodeWithText("PHOTOTOOLS").assertIsDisplayed()
        val photoModeNode = composeRule.onNodeWithText("PHOTO").assertIsDisplayed()
        val videoModeNode = composeRule.onNodeWithText("VIDEO").assertIsDisplayed()

        for ((label, node) in listOf(
            "status" to statusNode,
            "reset" to resetNode,
            "live light match" to lightMatchNode,
            "rear camera" to rearCameraNode,
            "phototools" to phototoolsNode,
            "photo mode" to photoModeNode,
            "video mode" to videoModeNode,
        )) {
            val style = readTextStyle(node, "Brutalist $label")
            assertEquals("Expected monospace font on Brutalist $label", FontFamily.Monospace, style.fontFamily)
            assertEquals("Expected 0em letter spacing on Brutalist $label", 0.0f.em, style.letterSpacing)
        }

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
            val _ = composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("ar_passthrough_exit").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_live_light_match").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_switch_camera").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_phototools").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()

        assertEquals(1, exitClicks)
        assertEquals(1, resetClicks)
        assertEquals(1, lightMatchClicks)
        assertEquals(1, lensClicks)
        assertEquals(1, phototoolsClicks)
        assertEquals(PhototoolsCaptureMode.VIDEO, selectedMode)
        assertEquals(1, shutterClicks)
    }

    @Test
    fun brutalistCameraX2dFallbackAndVideoRecordingPreservesTouchTargetsLabelsAndCallbacks() {
        var recenterClicks = 0
        var shutterClicks = 0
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
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                WorldCameraPassthroughOverlay(
                    state = fallbackState,
                    notice = "Using 2D passthrough on front camera.",
                    captureMode = PhototoolsCaptureMode.VIDEO,
                    videoRecordingSupported = true,
                    isVideoRecording = true,
                    isCapturingPhoto = false,
                    onExitPassthrough = {},
                    onResetAnchor = {},
                    onRecenter = { recenterClicks++ },
                    onToggleLiveLightMatch = {},
                    onToggleLens = {},
                    onOpenPhototools = {},
                    onSelectCaptureMode = {},
                    onShutterClick = { shutterClicks++ },
                )
            }
        }

        val titleNode = composeRule.onNodeWithText("2D PASSTHROUGH").assertIsDisplayed()
        val recenterNode = composeRule.onNodeWithText("RECENTER").assertIsDisplayed()
        val frontCameraNode = composeRule.onNodeWithText("FRONT CAMERA").assertIsDisplayed()
        val noticeTextNode = composeRule.onNodeWithText("Using 2D passthrough on front camera.").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_passthrough_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("ar_passthrough_live_light_match").assertDoesNotExist()

        assertEquals(FontFamily.Monospace, readTextStyle(titleNode, "Brutalist 2D title").fontFamily)
        assertEquals(FontFamily.Monospace, readTextStyle(recenterNode, "Brutalist recenter").fontFamily)
        assertEquals(FontFamily.Monospace, readTextStyle(frontCameraNode, "Brutalist front camera").fontFamily)
        assertEquals(FontFamily.Monospace, readTextStyle(noticeTextNode, "Brutalist notice").fontFamily)

        val shutterStopNode = composeRule.onNodeWithContentDescription("Stop video recording").assertIsDisplayed()
        assertNotNull(shutterStopNode)
        val _ = composeRule.onNodeWithTag("ar_passthrough_shutter")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_reset_anchor")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, recenterClicks)
        assertEquals(1, shutterClicks)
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

        // Reset Anchor and shutter emit BUTTON_TAP; Live Light Match switch emits TOGGLE_OFF
        val _ = composeRule.onNodeWithTag("ar_passthrough_reset_anchor").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_live_light_match").performClick()
        val _ = composeRule.onNodeWithTag("ar_passthrough_shutter").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                UiInteractionSound.BUTTON_TAP,
                UiInteractionSound.TOGGLE_OFF,
                UiInteractionSound.BUTTON_TAP,
            ),
            capturedSounds,
        )

        // Tapping already-selected Photo mode stays quiet
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("ar_passthrough_mode_photo").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        // Switching to Video mode emits SELECTION_TICK once
        val _ = composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // Re-tapping now-selected Video mode stays quiet
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("ar_passthrough_mode_video").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)
    }

    @Test
    fun passthroughOverlayExposesPaneLiveRegionSelectableGroupAndSwitchSemantics() {
        var liveLightMatchEnabled by mutableStateOf(true)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    WorldCameraPassthroughOverlay(
                        state = CameraPassthroughState(
                            requested = true,
                            active = true,
                            lens = CameraPassthroughLens.REAR,
                            backend = CameraPassthroughBackend.ARCORE_6DOF,
                            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
                            liveLightMatchEnabled = liveLightMatchEnabled,
                        ),
                        notice = "Move slowly to refine anchor.",
                        captureMode = PhototoolsCaptureMode.PHOTO,
                        videoRecordingSupported = true,
                        isVideoRecording = false,
                        isCapturingPhoto = false,
                        onExitPassthrough = {},
                        onResetAnchor = {},
                        onRecenter = {},
                        onToggleLiveLightMatch = { liveLightMatchEnabled = !liveLightMatchEnabled },
                        onToggleLens = {},
                        onOpenPhototools = {},
                        onSelectCaptureMode = {},
                        onShutterClick = {},
                    )
                }
            }
        }

        // Root overlay exposes localized PaneTitle and IsTraversalGroup
        val _ = composeRule.onNodeWithTag("world_ar_passthrough_overlay")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Camera Passthrough"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true))

        // Dynamic tracking status title and transient notice expose Polite LiveRegion
        val _ = composeRule.onNodeWithTag("ar_passthrough_status_title")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("ar_passthrough_notice")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Photo/Video capture mode toggle exposes SelectableGroup on its Row container
        val modeSwitchNode = composeRule.onNodeWithTag("ar_passthrough_mode_switch").fetchSemanticsNode()
        val hasSelectableGroup = modeSwitchNode.config.contains(SemanticsProperties.SelectableGroup) ||
            modeSwitchNode.children.any { it.config.contains(SemanticsProperties.SelectableGroup) }
        assertTrue("Expected SelectableGroup semantics on ar_passthrough_mode_switch", hasSelectableGroup)

        // Live Light Match exposes Role.Switch + ToggleableState and toggles On/Off with TOGGLE_OFF/TOGGLE_ON cues
        val lightMatchNode = composeRule.onNodeWithTag("ar_passthrough_live_light_match")
        val _ = lightMatchNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        assertFalse(
            "Switch toggle should not expose Selected semantics",
            lightMatchNode.fetchSemanticsNode().config.contains(SemanticsProperties.Selected),
        )

        val _ = lightMatchNode.performClick()
        composeRule.waitForIdle()
        val _ = lightMatchNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)

        capturedSounds.clear()
        val _ = lightMatchNode.performClick()
        composeRule.waitForIdle()
        val _ = lightMatchNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

        // Stateless action pills expose Role.Button without Selected or ToggleableState
        for (tag in listOf("ar_passthrough_switch_camera", "ar_passthrough_phototools")) {
            val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
            assertEquals("Expected Role.Button on $tag", Role.Button, config.getOrNull(SemanticsProperties.Role))
            assertFalse("Stateless pill $tag should not expose Selected", config.contains(SemanticsProperties.Selected))
            assertFalse(
                "Stateless pill $tag should not expose ToggleableState",
                config.contains(SemanticsProperties.ToggleableState),
            )
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun hardwareEscapeDismissesPassthroughOverlay() {
        var exitCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldCameraPassthroughOverlay(
                    state = CameraPassthroughState(
                        requested = true,
                        active = true,
                        lens = CameraPassthroughLens.REAR,
                        backend = CameraPassthroughBackend.ARCORE_6DOF,
                        arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                        arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
                        liveLightMatchEnabled = false,
                    ),
                    notice = null,
                    captureMode = PhototoolsCaptureMode.PHOTO,
                    videoRecordingSupported = true,
                    isVideoRecording = false,
                    isCapturingPhoto = false,
                    onExitPassthrough = { exitCount++ },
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

        val focusedControl = composeRule.onNodeWithTag("ar_passthrough_exit")
        val _ = focusedControl.requestFocus()
        composeRule.waitForIdle()

        // Non-Escape key does not dismiss
        val _ = focusedControl.performKeyInput { pressKey(Key.A) }
        composeRule.waitForIdle()
        assertEquals(0, exitCount)

        // Hardware Escape invokes onExitPassthrough
        val _ = focusedControl.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, exitCount)
    }
}
