package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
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

/**
 * Behavioral Compose Robolectric tests verifying LCARS [app.linkpoint.viewer.theme.DesktopSweepTokens]
 * framing (`LcarsPillCap` and `LcarsSweepBar`) across [DesktopMenuBar], [DesktopTaskbar],
 * and [DesktopCameraHud] inside [DesktopWorkspaceShell].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsDesktopSweepChromeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderDesktopShell(
        layout: LayoutPack,
        paletteKey: String,
        fontScale: Float = 1f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrast: Boolean = false,
    ) {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = layout,
                    highContrastOverride = highContrast,
                ) {
                    val snack = remember { SnackbarHostState() }
                    val state = ShellChromeState(
                        title = "Ahern",
                        subtitle = "Resident",
                        balance = "L$ 2,500",
                        isWide = true,
                        isCompactHeight = false,
                        snack = snack,
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(layout.key),
                        telemetry = ShellTelemetrySummary(
                            fps = 60,
                            simStatus = "SIM OK",
                            regionName = "Ahern",
                            regionMaturity = "G",
                            connectionState = ConnectionState.CONNECTED,
                        ),
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            clockText = "14:25",
                        ),
                    )
                    DesktopWorkspaceShell(state = state) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopBarsRenderPillCapsAndSweepBarsWithClearedTalkBackSemantics() {
        renderDesktopShell(layout = LayoutPacks.LCARS, paletteKey = "lcars_tng")

        val decorativeTags = listOf(
            "desktop_menu_bar_lcars_pill_cap",
            "desktop_menu_bar_lcars_sweep_bar",
            "desktop_taskbar_lcars_sweep_bar",
            "desktop_taskbar_lcars_pill_cap",
        )
        for (tag in decorativeTags) {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            val _ = node.assertIsDisplayed()
            val semanticsConfig = node.fetchSemanticsNode().config
            assertNull("$tag must not expose spoken contentDescription", semanticsConfig.getOrNull(SemanticsProperties.ContentDescription))
            assertNull("$tag must not expose spoken text", semanticsConfig.getOrNull(SemanticsProperties.Text))
        }

        // Verify interactive touch targets remain >= 48.dp
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonLcarsDesktopBarsOmitLcarsCapsAndSweepBars() {
        renderDesktopShell(layout = LayoutPacks.POLISHED, paletteKey = "lcars_tng")

        composeRule.onNodeWithTag("desktop_menu_bar_lcars_pill_cap", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_bar_lcars_sweep_bar", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_lcars_sweep_bar", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun lcarsCompactDesktopTaskbarAtLargeFontScaleKeepsChatAndDockVisible() {
        renderDesktopShell(layout = LayoutPacks.LCARS, paletteKey = "lcars_tng", fontScale = 1.5f)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()

        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val capBounds = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()

        assertTrue("LCARS cap width must be positive", capBounds.width > 0.dp)
        assertTrue("Chat form must remain visible after LCARS cap", chatBounds.left >= capBounds.right)
        assertTrue("Chat form must retain usable width", chatBounds.width >= 120.dp)
        assertTrue("Dock strip must retain usable width", dockBounds.width >= 120.dp)
        assertTrue("Dock strip must not overflow taskbar right edge", dockBounds.right <= taskbarBounds.right + 1.dp)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopCameraHudRendersCapAndSweepPreservingGridAndEscapeDismissal() {
        var closed = false
        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.LCARS,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = { closed = true },
                )
            }
        }

        val capNode = composeRule.onNodeWithTag("desktop_camera_hud_lcars_pill_cap", useUnmergedTree = true)
        val sweepNode = composeRule.onNodeWithTag("desktop_camera_hud_lcars_sweep_bar", useUnmergedTree = true)
        val _ = capNode.assertIsDisplayed()
        val _ = sweepNode.assertIsDisplayed()
        assertNull(capNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(sweepNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))

        val gridTags = listOf(
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_camera_hud_close",
        )
        for (tag in gridTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .requestFocus()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        assertTrue("Escape key must dismiss LCARS DesktopCameraHud", closed)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonLcarsDesktopCameraHudOmitsLcarsCapAndSweep() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("desktop_camera_hud_lcars_pill_cap", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_camera_hud_lcars_sweep_bar", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopBarsInRtlMirrorPillCapsAndPreserveBoundsAndTouchTargets() {
        renderDesktopShell(
            layout = LayoutPacks.LCARS,
            paletteKey = "lcars_tng",
            layoutDirection = LayoutDirection.Rtl,
        )

        val decorativeTags = listOf(
            "desktop_menu_bar_lcars_pill_cap",
            "desktop_menu_bar_lcars_sweep_bar",
            "desktop_taskbar_lcars_sweep_bar",
            "desktop_taskbar_lcars_pill_cap",
        )
        for (tag in decorativeTags) {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            val _ = node.assertIsDisplayed()
            val semanticsConfig = node.fetchSemanticsNode().config
            assertNull("$tag must not expose spoken contentDescription in RTL", semanticsConfig.getOrNull(SemanticsProperties.ContentDescription))
            assertNull("$tag must not expose spoken text in RTL", semanticsConfig.getOrNull(SemanticsProperties.Text))
        }

        val menuCapBounds = composeRule.onNodeWithTag("desktop_menu_bar_lcars_pill_cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val menuFileBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
        assertTrue(
            "In RTL, menu bar LCARS pill cap must sit on the leading (right) edge ahead of File menu",
            menuCapBounds.left >= menuFileBounds.right - 1.dp,
        )

        val taskbarCapBounds = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        assertTrue(
            "In RTL, taskbar LCARS pill cap must sit on the leading (right) edge ahead of chat form",
            taskbarCapBounds.left >= chatBounds.right - 1.dp,
        )

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopBarsAt2xFontScaleKeepChromeVisibleWithinBounds() {
        renderDesktopShell(
            layout = LayoutPacks.LCARS,
            paletteKey = "lcars_tng",
            fontScale = 2.0f,
        )

        val _ = composeRule.onNodeWithTag("desktop_menu_bar_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()

        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val capBounds = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()

        assertTrue("LCARS cap width must be positive at 2.0x font scale", capBounds.width > 0.dp)
        assertTrue("Chat form must remain after LCARS cap at 2.0x font scale", chatBounds.left >= capBounds.right - 1.dp)
        assertTrue("Chat form must retain usable width at 2.0x font scale", chatBounds.width >= 120.dp)
        assertTrue("Dock strip must retain usable width at 2.0x font scale", dockBounds.width >= 120.dp)
        assertTrue("Dock strip must not overflow taskbar right edge at 2.0x font scale", dockBounds.right <= taskbarBounds.right + 1.dp)

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopBarsInHighContrastRenderSweepChromeAndPreserveTouchTargets() {
        renderDesktopShell(
            layout = LayoutPacks.LCARS,
            paletteKey = "lcars_tng",
            highContrast = true,
        )

        val _ = composeRule.onNodeWithTag("desktop_menu_bar_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertHeightIsAtLeast(48.dp)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopCameraHudInRtlMirrorsPillCapAndPreservesGridAndEscape() {
        var closed = false
        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_tng"),
                    layout = LayoutPacks.LCARS,
                ) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = { closed = true },
                    )
                }
            }
        }

        val capNode = composeRule.onNodeWithTag("desktop_camera_hud_lcars_pill_cap", useUnmergedTree = true)
        val sweepNode = composeRule.onNodeWithTag("desktop_camera_hud_lcars_sweep_bar", useUnmergedTree = true)
        val _ = capNode.assertIsDisplayed()
        val _ = sweepNode.assertIsDisplayed()

        val capBounds = capNode.getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("desktop_camera_hud_title").getUnclippedBoundsInRoot()
        assertTrue(
            "In RTL, DesktopCameraHud LCARS pill cap must sit on the leading (right) edge ahead of the title",
            capBounds.left >= titleBounds.right - 1.dp,
        )

        val gridTags = listOf(
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_camera_hud_close",
        )
        for (tag in gridTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .requestFocus()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        assertTrue("Escape key must dismiss RTL LCARS DesktopCameraHud", closed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsDesktopCameraHudAt2xFontScaleAndHighContrastPreservesGridAndEscape() {
        var closed = false
        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_tng"),
                    layout = LayoutPacks.LCARS,
                    highContrastOverride = true,
                ) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = { closed = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_lcars_pill_cap", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_lcars_sweep_bar", useUnmergedTree = true).assertIsDisplayed()

        val gridTags = listOf(
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
            "desktop_camera_hud_close",
        )
        for (tag in gridTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .requestFocus()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        assertTrue("Escape key must dismiss high-contrast 2.0x LCARS DesktopCameraHud", closed)
    }

    private fun SemanticsNodeInteraction.resolveTextLayoutResult(label: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertNotNull("Expected GetTextLayoutResult action on $label", action)
        assertTrue("Expected GetTextLayoutResult to succeed on $label", requireNotNull(action).invoke(layouts))
        assertTrue("Expected non-empty TextLayoutResult list on $label", layouts.isNotEmpty())
        return layouts.first()
    }

    @Test
    fun lcarsDesktopCameraHudTitleRendersWithoutHorizontalOverflowAt100And075Scales() {
        var hudScale by mutableFloatStateOf(1.0f)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.LCARS,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                    hudScale = hudScale,
                )
            }
        }
        composeRule.waitForIdle()

        val interactiveTags = listOf(
            "desktop_camera_hud_close",
            "desktop_camera_hud_orbit_up",
            "desktop_camera_hud_mode_toggle",
            "desktop_camera_hud_orbit_down",
            "desktop_camera_hud_orbit_left",
            "desktop_camera_hud_reset",
            "desktop_camera_hud_orbit_right",
        )

        for (scale in listOf(1.0f, 0.75f)) {
            composeRule.runOnIdle { hudScale = scale }
            composeRule.waitForIdle()

            val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val titleNode = composeRule.onNodeWithTag("desktop_camera_hud_title")
            val _ = titleNode.assertIsDisplayed()
            val titleLayout = titleNode.resolveTextLayoutResult("desktop_camera_hud_title@$scale")
            assertFalse(
                "LCARS desktop_camera_hud_title must not overflow horizontally at ${scale}x HUD scale",
                titleLayout.hasVisualOverflow,
            )
            assertFalse(
                "LCARS desktop_camera_hud_title must not ellipsize at ${scale}x HUD scale",
                titleLayout.isLineEllipsized(0),
            )
            assertTrue(
                "LCARS DesktopCameraHud width (${hudBounds.width}) must not exceed max width ($DESKTOP_CAMERA_HUD_MAX_WIDTH) at ${scale}x",
                hudBounds.width <= DESKTOP_CAMERA_HUD_MAX_WIDTH + 1.dp,
            )

            val closeBounds = composeRule.onNodeWithTag("desktop_camera_hud_close")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Close button right edge (${closeBounds.right}) must stay inside HUD (${hudBounds.right}) at ${scale}x",
                closeBounds.right <= hudBounds.right + 1.dp,
            )
            for (tag in interactiveTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }
    }

    @Test
    fun lcarsDesktopCameraHudEllipsizesTitleSafelyUnderNarrowMaxWidth() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.LCARS,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                    maxWidthDp = 160.dp,
                    hudScale = 1.0f,
                )
            }
        }
        composeRule.waitForIdle()

        val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titleNode = composeRule.onNodeWithTag("desktop_camera_hud_title")
        val _ = titleNode.assertIsDisplayed()
        val titleLayout = titleNode.resolveTextLayoutResult("desktop_camera_hud_title@narrow")
        assertTrue(
            "LCARS desktop_camera_hud_title must ellipsize safely when maxWidthDp is narrow",
            titleLayout.hasVisualOverflow || titleLayout.isLineEllipsized(0),
        )

        val closeBounds = composeRule.onNodeWithTag("desktop_camera_hud_close")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Close button (${closeBounds.right}) must remain inside narrow HUD (${hudBounds.right})",
            closeBounds.right <= hudBounds.right + 1.dp,
        )
    }
}
