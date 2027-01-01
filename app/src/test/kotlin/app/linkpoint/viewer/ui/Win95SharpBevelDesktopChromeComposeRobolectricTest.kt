package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class Win95SharpBevelDesktopChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeWin95State(
        isWide: Boolean,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 1024.dp,
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = false),
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$ 2,500",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor("win95"),
        desktopChrome = desktopChrome,
        splitMode = if (isWide && desktopChrome.enabled) {
            SplitCockpitMode.DESKTOP_FLOATERS
        } else {
            SplitCockpitMode.NONE
        },
    )

    private fun assertInsetInsideBounds(
        tag: String,
        outerBounds: DpRect,
        minInset: Dp = 4.dp,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $tag left (${bounds.left}) >= outer left + $minInset (${outerBounds.left + minInset})",
            bounds.left >= outerBounds.left + minInset - 0.5.dp,
        )
        assertTrue(
            "Expected $tag right (${bounds.right}) <= outer right - $minInset (${outerBounds.right - minInset})",
            bounds.right <= outerBounds.right - minInset + 0.5.dp,
        )
        assertTrue(
            "Expected $tag top (${bounds.top}) >= outer top + $minInset (${outerBounds.top + minInset})",
            bounds.top >= outerBounds.top + minInset - 0.5.dp,
        )
        assertTrue(
            "Expected $tag bottom (${bounds.bottom}) <= outer bottom - $minInset (${outerBounds.bottom - minInset})",
            bounds.bottom <= outerBounds.bottom - minInset + 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun win95DesktopBars_insetChildrenByFourDpAndBevelTelemetryStatusButtons() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeWin95State(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters(),
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("desktop_menu_header_file", menuBarBounds)
        assertInsetInsideBounds("desktop_status_balance", menuBarBounds)
        assertInsetInsideBounds("desktop_status_theme_trigger", menuBarBounds)

        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("win95_start_button", taskbarBounds)
        assertInsetInsideBounds("desktop_taskbar_cam_hud_toggle", taskbarBounds)
        assertInsetInsideBounds("win95_taskbar_clock_tray", taskbarBounds)

        for (tag in listOf("desktop_status_balance", "desktop_status_theme_trigger")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
            val bevels = node.fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$tag must apply one Bevel3DFrameElement in Win95", 1, bevels.size)
            assertEquals(2.dp, bevels.single().strokeWidth)
            assertTrue(bevels.single().doubleBevel)
            assertFalse("$tag bevel must be raised at rest", bevels.single().sunken)
        }
    }

    @Test
    fun win95ClassicShellTwoRowHeader_insetsTitlebarAndTaskbarByFourDp() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 411.dp, height = 891.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            viewportWidthDp = 411.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("shell_win95_titlebar_icon", topBarBounds)
        assertInsetInsideBounds("win95_menu_file", topBarBounds)

        val taskbarBounds = composeRule.onNodeWithTag("shell_win95_taskbar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("win95_start_button", taskbarBounds)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun win95ClassicShellCompactSingleLineHeader_insetsTitlebarAndActionTrayByFourDp() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("shell_win95_titlebar_icon", topBarBounds)
        assertInsetInsideBounds("shell_header_title_slot", topBarBounds)
        assertInsetInsideBounds("shell_win95_compact_action_tray", topBarBounds)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHud_rendersWin95TitlebarBandAndFourDpInsetOnlyInWin95() {
        var closedCount = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = { closedCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("desktop_camera_hud_win95_titlebar", hudBounds)
        assertInsetInsideBounds("desktop_camera_hud_close", hudBounds)
        assertInsetInsideBounds("desktop_camera_hud_orbit_up", hudBounds)

        val closeNode = composeRule.onNodeWithTag("desktop_camera_hud_close")
        val _ = closeNode.assertWidthIsAtLeast(48.dp)
        val _ = closeNode.assertHeightIsAtLeast(48.dp)
        val _ = closeNode.performClick()
        assertEquals(1, closedCount)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopCameraHud_omitsWin95TitlebarBandInNonWin95Packs() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("mac_aqua"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_camera_hud_win95_titlebar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_close_orb", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertIsDisplayed()
    }
}
