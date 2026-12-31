package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Compose UI tests verifying that compact-height [Win95ClassicShell] wraps
 * [HeaderActionIcons] inside a raised beveled `cs.surface` action tray (`shell_win95_compact_action_tray`)
 * across both `win95_classic` and `retro_os` palettes in expanded and `collapseSecondary` states,
 * preserving 48dp minimum touch targets, [SHELL_COMPACT_HEADER_MAX_HEIGHT], non-clipped title text,
 * and WCAG 2.2 SC 1.4.11 contrast for all icon and notification bell states.
 */
@RunWith(RobolectricTestRunner::class)
class Win95CompactHeaderActionTrayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeWin95State(
        isWide: Boolean,
        isCompactHeight: Boolean,
        viewportWidthDp: Dp,
        isUltraCompactWidth: Boolean = false,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        isUltraCompactWidth = isUltraCompactWidth,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.CHAT,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor("win95"),
    )

    private fun assertContainedInTray(
        tag: String,
        trayBounds: DpRect,
        paletteKey: String,
        checkMinTouchTarget: Boolean = true,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        node.assertIsDisplayed()
        if (checkMinTouchTarget) {
            node.assertWidthIsAtLeast(48.dp)
            node.assertHeightIsAtLeast(48.dp)
        }
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "[$paletteKey] Expected $tag left (${bounds.left}) >= tray left (${trayBounds.left})",
            bounds.left >= trayBounds.left - 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag right (${bounds.right}) <= tray right (${trayBounds.right})",
            bounds.right <= trayBounds.right + 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag top (${bounds.top}) >= tray top (${trayBounds.top})",
            bounds.top >= trayBounds.top - 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag bottom (${bounds.bottom}) <= tray bottom (${trayBounds.bottom})",
            bounds.bottom <= trayBounds.bottom + 0.5.dp,
        )
    }

    private fun assertInsetInsideTopBar(
        tag: String,
        topBarBounds: DpRect,
        paletteKey: String,
        minInset: Dp = 3.dp,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "[$paletteKey] Expected $tag left (${bounds.left}) >= topBar left + $minInset (${topBarBounds.left + minInset})",
            bounds.left >= topBarBounds.left + minInset - 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag right (${bounds.right}) <= topBar right - $minInset (${topBarBounds.right - minInset})",
            bounds.right <= topBarBounds.right - minInset + 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag top (${bounds.top}) >= topBar top + $minInset (${topBarBounds.top + minInset})",
            bounds.top >= topBarBounds.top + minInset - 0.5.dp,
        )
        assertTrue(
            "[$paletteKey] Expected $tag bottom (${bounds.bottom}) <= topBar bottom - $minInset (${topBarBounds.bottom - minInset})",
            bounds.bottom <= topBarBounds.bottom - minInset + 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapeCollapseSecondary_rendersRaisedTrayWith48dpTargetsAndNonClippedTitle() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val win95Pack = LayoutPacks.byKey("win95")
        val paletteKeys = listOf("win95_classic", "retro_os")
        var activePaletteKey by mutableStateOf(paletteKeys.first())

        composeRule.setContent {
            val palette = Palettes.byKey(activePaletteKey)
            LinkpointTheme(palette = palette, layout = win95Pack) {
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

        for (paletteKey in paletteKeys) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
            assertInsetInsideTopBar("shell_win95_titlebar_icon", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_header_title_slot", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_win95_compact_action_tray", topBarBounds, paletteKey)

            val trayNode = composeRule.onNodeWithTag("shell_win95_compact_action_tray")
            trayNode.assertIsDisplayed()
            val trayBounds = trayNode.getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected compact tray height (${trayBounds.height}) <= $SHELL_COMPACT_HEADER_MAX_HEIGHT",
                trayBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
            )

            assertContainedInTray("topbar_sound_button", trayBounds, paletteKey)
            assertContainedInTray("topbar_account_hub_button", trayBounds, paletteKey)

            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()

            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected title slot to keep non-clipped width (${titleBounds.width})",
                titleBounds.width >= 80.dp,
            )
            assertTrue(
                "[$paletteKey] Expected title slot right (${titleBounds.right}) <= tray left (${trayBounds.left})",
                titleBounds.right <= trayBounds.left + 0.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun compactSingleLineExpandedActions_rendersAllActionButtonsInsideTrayAt48dp() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val win95Pack = LayoutPacks.byKey("win95")
        val paletteKeys = listOf("win95_classic", "retro_os")
        var activePaletteKey by mutableStateOf(paletteKeys.first())

        composeRule.setContent {
            val palette = Palettes.byKey(activePaletteKey)
            LinkpointTheme(palette = palette, layout = win95Pack) {
                Box(Modifier.size(width = 840.dp, height = 360.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (paletteKey in paletteKeys) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
            assertInsetInsideTopBar("shell_win95_titlebar_icon", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_header_title_slot", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_win95_compact_action_tray", topBarBounds, paletteKey)

            val trayNode = composeRule.onNodeWithTag("shell_win95_compact_action_tray")
            trayNode.assertIsDisplayed()
            val trayBounds = trayNode.getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected compact tray height (${trayBounds.height}) <= $SHELL_COMPACT_HEADER_MAX_HEIGHT",
                trayBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
            )

            assertContainedInTray("topbar_sound_button", trayBounds, paletteKey)
            assertContainedInTray("topbar_notifications_button", trayBounds, paletteKey)
            assertContainedInTray("topbar_account_hub_button", trayBounds, paletteKey)
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected expanded compact title slot width (${titleBounds.width}) >= 120.dp",
                titleBounds.width >= 120.dp,
            )
            assertTrue(
                "[$paletteKey] Expected title slot right (${titleBounds.right}) <= tray left (${trayBounds.left})",
                titleBounds.right <= trayBounds.left + 0.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun ultraCompactWidth_shrinksTrayCleanlyAroundOverflowWithoutCrowdingTitle() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val win95Pack = LayoutPacks.byKey("win95")
        val paletteKeys = listOf("win95_classic", "retro_os")
        var activePaletteKey by mutableStateOf(paletteKeys.first())

        composeRule.setContent {
            val palette = Palettes.byKey(activePaletteKey)
            LinkpointTheme(palette = palette, layout = win95Pack) {
                Box(Modifier.size(width = 360.dp, height = 360.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 360.dp,
                            isUltraCompactWidth = true,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (paletteKey in paletteKeys) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
            assertInsetInsideTopBar("shell_win95_titlebar_icon", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_header_title_slot", topBarBounds, paletteKey)
            assertInsetInsideTopBar("shell_win95_compact_action_tray", topBarBounds, paletteKey)

            val trayNode = composeRule.onNodeWithTag("shell_win95_compact_action_tray")
            trayNode.assertIsDisplayed()
            val trayBounds = trayNode.getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected ultra-compact tray height (${trayBounds.height}) <= $SHELL_COMPACT_HEADER_MAX_HEIGHT",
                trayBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
            )

            assertContainedInTray("topbar_sound_button", trayBounds, paletteKey)
            assertContainedInTray("topbar_account_hub_button", trayBounds, paletteKey)
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()

            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "[$paletteKey] Expected ultra-compact title slot width (${titleBounds.width}) >= 80.dp",
                titleBounds.width >= 80.dp,
            )
            assertTrue(
                "[$paletteKey] Expected title slot right (${titleBounds.right}) <= tray left (${trayBounds.left})",
                titleBounds.right <= trayBounds.left + 0.5.dp,
            )
        }
    }

    @Test
    fun nonCompactTwoRowWin95Header_keepsExistingSilverMenuBarWithoutCompactTray() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val win95Pack = LayoutPacks.byKey("win95")
        val palette = Palettes.byKey("win95_classic")

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = win95Pack) {
                Box(Modifier.size(width = 411.dp, height = 891.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = 411.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_win95_compact_action_tray").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_sound_button").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
    }

    @Test
    fun win95ClassicAndRetroOsPalettes_meetWcagContrastOnSurfaceTray() {
        for (paletteKey in listOf("win95_classic", "retro_os")) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette)

            val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, cs.surface)
            val idleBellRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, cs.surface)
            val unreadBellRatio = ColorContrast.contrastRatio(cs.primary, cs.surface)
            val cautionBellRatio = ColorContrast.contrastRatio(cs.error, cs.surface)

            assertTrue(
                "[$paletteKey] Expected onSurface/surface contrast >= 11.0:1, got $onSurfaceRatio",
                onSurfaceRatio >= 11.0,
            )
            assertTrue(
                "[$paletteKey] Expected idle NotificationBell (onSurfaceVariant/surface) >= 3.0:1, got $idleBellRatio",
                idleBellRatio >= 3.0,
            )
            assertTrue(
                "[$paletteKey] Expected unread NotificationBell (primary/surface) >= 3.0:1, got $unreadBellRatio",
                unreadBellRatio >= 3.0,
            )
            assertTrue(
                "[$paletteKey] Expected caution NotificationBell (error/surface) >= 3.0:1, got $cautionBellRatio",
                cautionBellRatio >= 3.0,
            )
        }
    }
}
