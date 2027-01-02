package app.linkpoint.viewer.ui

import android.net.Uri
import android.view.View
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class WorldCameraPassthroughOverlayRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        var observedColorScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null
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
                observedColorScheme = MaterialTheme.colorScheme
                observedExtra = LocalLinkpoint.current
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

        val brutalistScrims = resolveViewportOverlayScrimColors(
            colorScheme = requireNotNull(observedColorScheme),
            extra = requireNotNull(observedExtra),
            look = look,
        )
        assertEquals(1.0f, brutalistScrims.topScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.topScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.bottomScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.bottomScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.glassPillContainer.alpha, 0.0001f)
        assertEquals(0.0f, brutalistScrims.scrimFeather.alpha, 0.0001f)

        val nonBrutalistPalette = Palettes.ALL.first()
        val nonBrutalistCs = buildLinkpointColorScheme(nonBrutalistPalette, LayoutPacks.LIQUID_GLASS)
        val nonBrutalistExtra = buildLinkpointExtraColors(nonBrutalistPalette, LayoutPacks.LIQUID_GLASS)
        val nonBrutalistLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, nonBrutalistCs, nonBrutalistExtra)
        val nonBrutalistScrims = resolveViewportOverlayScrimColors(
            colorScheme = nonBrutalistCs,
            extra = nonBrutalistExtra,
            look = nonBrutalistLook,
        )
        assertEquals(VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA, nonBrutalistScrims.topScrimStrong.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA, nonBrutalistScrims.topScrimControl.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA, nonBrutalistScrims.bottomScrimControl.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA, nonBrutalistScrims.bottomScrimStrong.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_GLASS_PILL_ALPHA, nonBrutalistScrims.glassPillContainer.alpha, 0.005f)
        assertEquals(0.0f, nonBrutalistScrims.scrimFeather.alpha, 0.0001f)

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
    fun terminalArCoreAnchoredOverlayUsesWireframeScrimsAndMeetsTouchTargetsAndContrast() {
        var exitClicks = 0
        var resetClicks = 0
        var lightMatchClicks = 0
        var lensClicks = 0
        var phototoolsClicks = 0
        var shutterClicks = 0
        var selectedMode = PhototoolsCaptureMode.PHOTO
        var observedLook: ResolvedLook? = null
        var observedColorScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null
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
                layout = LayoutPacks.TERMINAL,
            ) {
                observedLook = LocalLinkpointLook.current
                observedColorScheme = MaterialTheme.colorScheme
                observedExtra = LocalLinkpoint.current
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

        val look = requireNotNull(observedLook) { "Expected LocalLinkpointLook in Terminal composition" }
        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
        assertTrue("Expected Terminal to use wireframe chrome policy", look.usesWireframeChromePolicy)
        assertEquals(1.dp, look.hudOverlayBorderWidth)
        assertTrue(look.uppercaseLabels)

        val cs = requireNotNull(observedColorScheme)
        val extra = requireNotNull(observedExtra)
        for (hc in listOf(false, true)) {
            val hcCs = if (hc) buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.TERMINAL, highContrast = true) else cs
            val hcExtra = if (hc) buildLinkpointExtraColors(Palettes.ALL.first(), LayoutPacks.TERMINAL, hcCs, highContrast = true) else extra
            val hcLook = if (hc) LookResolver.resolve(LayoutPacks.TERMINAL, hcCs, hcExtra, highContrast = true) else look
            val terminalScrims = resolveViewportOverlayScrimColors(
                colorScheme = hcCs,
                extra = hcExtra,
                look = hcLook,
                highContrast = hc,
            )
            val chromeFloor = ColorContrast.chromeFloor(hc)
            for (backdrop in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
                val topBg = ColorContrast.compositeOver(terminalScrims.topScrimStrong, backdrop)
                val bottomBg = ColorContrast.compositeOver(terminalScrims.bottomScrimStrong, backdrop)
                assertTrue(
                    "Terminal(hc=$hc) top scrim text contrast below floor",
                    ColorContrast.contrastRatio(terminalScrims.onScrimText, topBg) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Terminal(hc=$hc) bottom scrim text contrast below floor",
                    ColorContrast.contrastRatio(terminalScrims.onScrimText, bottomBg) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Terminal(hc=$hc) wireframe scrim border contrast below $chromeFloor",
                    ColorContrast.contrastRatio(terminalScrims.glassPillBorder, bottomBg) >= chromeFloor,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_ar_passthrough_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_passthrough_top_scrim").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ar_passthrough_bottom_scrim").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SURFACE ANCHORED").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("RESET ANCHOR").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("LIVE LIGHT MATCH").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("REAR CAMERA").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("PHOTOTOOLS").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("PHOTO").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("VIDEO").assertIsDisplayed()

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
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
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
            val _ = composeRule.onNodeWithTag("ar_passthrough_live_light_match").assertIsOn()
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
                val videoState by videoStateFlow.collectAsStateWithLifecycle()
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

    @Test
    fun videoRecordingSideEffectsKeepsScreenOnDuringActiveCaptureAndRestoresPriorState() {
        val videoStateFlow = MutableStateFlow(VideoRecordingSnapshot(state = VideoRecordingState.IDLE))
        var hostView: View? = null
        var mountSideEffects by mutableStateOf(true)

        composeRule.setContent {
            val ctx = LocalContext.current
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (mountSideEffects) {
                    WorldVideoRecordingSideEffects(
                        videoRecordingStateFlow = videoStateFlow,
                        context = ctx,
                        isFreezeFrameEnabled = { false },
                        onDisableFreezeFrame = {},
                        getCaptureStatus = { null },
                        onCaptureStatusChange = {},
                        onHaptic = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val view = requireNotNull(hostView)
        assertFalse(view.keepScreenOn)

        // Passive ARMED_REPLAY leaves screen timeout unchanged.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.ARMED_REPLAY)
        }
        composeRule.waitForIdle()
        assertFalse(view.keepScreenOn)

        // STARTING and RECORDING keep the screen awake.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.STARTING)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.RECORDING)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        // STOPPING, IDLE, and ERROR restore the prior keepScreenOn value (false).
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.STOPPING)
        }
        composeRule.waitForIdle()
        assertFalse(view.keepScreenOn)

        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.RECORDING)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.ERROR)
        }
        composeRule.waitForIdle()
        assertFalse(view.keepScreenOn)

        // Disposing WorldVideoRecordingSideEffects while RECORDING restores keepScreenOn.
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.RECORDING)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        composeRule.runOnIdle {
            mountSideEffects = false
        }
        composeRule.waitForIdle()
        assertFalse(view.keepScreenOn)

        // Pre-existing keepScreenOn = true is preserved when capture finishes.
        composeRule.runOnUiThread {
            view.keepScreenOn = true
        }
        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.IDLE)
            mountSideEffects = true
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.RECORDING)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)

        composeRule.runOnIdle {
            videoStateFlow.value = VideoRecordingSnapshot(state = VideoRecordingState.IDLE)
        }
        composeRule.waitForIdle()
        assertTrue(view.keepScreenOn)
    }
}
