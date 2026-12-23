package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WinampClassicShellRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeWinampState(
        isWide: Boolean,
        selected: NavDestination,
        isCompactHeight: Boolean = false,
        onSelect: (NavDestination) -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = mapOf(NavDestination.CHAT to 3),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    fun shouldShowWinampTitlebar_onlyOnWideTallNonWorldViewports() {
        assertFalse(shouldShowWinampTitlebar(isWide = false, windowHeightDp = 800.dp, selectedDestination = NavDestination.CHAT))
        assertFalse(shouldShowWinampTitlebar(isWide = false, windowHeightDp = 360.dp, selectedDestination = NavDestination.WORLD))
        assertFalse(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 360.dp, selectedDestination = NavDestination.CHAT))
        assertFalse(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 479.dp, selectedDestination = NavDestination.CHAT))
        assertFalse(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 768.dp, selectedDestination = NavDestination.WORLD))

        assertTrue(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 480.dp, selectedDestination = NavDestination.CHAT))
        assertTrue(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 768.dp, selectedDestination = NavDestination.CHAT))
        assertTrue(shouldShowWinampTitlebar(isWide = true, windowHeightDp = 768.dp, selectedDestination = NavDestination.INVENTORY))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampShell_collapsesTitlebarFits104dpChromeAndSeparatesLedPip() {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                    ),
                ) {
                    Text("Compact body")
                }
            }
        }
        composeRule.waitForIdle()

        // Decorative titlebar is hidden on compact phones.
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()

        // Top sunken LED bar (52dp) + bottom transport dock (52dp) = 104dp total compact chrome.
        val topBarHeight = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot().height
        val dockHeight = composeRule.onNodeWithTag("shell_winamp_dock").getUnclippedBoundsInRoot().height
        val totalChromeHeight = topBarHeight + dockHeight

        assertTrue(
            "Expected compact top bar <= 52.5.dp, got $topBarHeight (dock=$dockHeight, total=$totalChromeHeight)",
            topBarHeight <= 52.5.dp,
        )
        assertTrue("Expected compact bottom dock <= 52.5.dp, got $dockHeight", dockHeight <= 52.5.dp)
        assertTrue("Expected total compact Winamp chrome <= 104.5.dp, got $totalChromeHeight", totalChromeHeight <= 104.5.dp)

        // All compact dock tabs keep >= 48dp touch targets and clear LED pip separation.
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )

            val pipBounds = composeRule
                .onNodeWithTag("winamp_tab_pip_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val contentBounds = composeRule
                .onNodeWithTag("winamp_tab_content_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} content top (${contentBounds.top}) must be below LED pip bottom (${pipBounds.bottom})",
                contentBounds.top >= pipBounds.bottom,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideWinampShell_showsTitlebarOnNonWorldHidesOnWorldAndSilencesDecorativeGlyphs() {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = true,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Wide body")
                }
            }
        }
        composeRule.waitForIdle()

        // Wide non-world screen keeps the classic grooved titlebar.
        val _ = composeRule.onNodeWithTag("shell_winamp_titlebar").assertExists()
        val _ = composeRule.onNodeWithTag("shell_winamp_rail").assertExists()

        // Decorative window button glyphs "-", "^", "x" are cleared from TalkBack (merged) semantics.
        for (glyph in listOf("-", "^", "x")) {
            composeRule.onAllNodesWithText(glyph).assertCountEquals(0)
        }

        // Switching to the 3D world hides the decorative titlebar even on wide screens.
        composeRule.runOnUiThread {
            selected = NavDestination.WORLD
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
    }

    @Test
    fun resolveWinampRailChromeBudget_budgetsPlaylistHeaderAndMergedCompactChromeAccurately() {
        val unmerged = resolveWinampRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.5.dp,
        )
        assertEquals(20.dp, unmerged.baseHeaderHeight)
        assertEquals(20.dp, unmerged.minHeaderHeight)
        assertEquals(0.dp, unmerged.extraFixedHeight)

        // Wide tall tablet viewport (768dp minus 9.6dp vertical padding -> 758.4dp available)
        // fits without scrolling while preserving the 20dp PLAYLIST header and >= 48dp tabs.
        val tabletMetrics = computeFitRailMetrics(
            availableHeight = 758.4.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = unmerged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = unmerged.minHeaderHeight,
            extraFixedHeight = unmerged.extraFixedHeight,
        )
        assertFalse("Tall wide tablet Winamp rail must fit without scrolling", tabletMetrics.requiresScroll)
        assertEquals(20.dp, tabletMetrics.headerHeight)
        assertTrue(
            "Tall wide tablet Winamp rail tab height ${tabletMetrics.itemHeight} must be >= 48.dp",
            tabletMetrics.itemHeight >= 48.dp,
        )

        val merged = resolveWinampRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.5.dp,
        )
        assertEquals(68.dp, merged.baseHeaderHeight)
        assertEquals(68.dp, merged.minHeaderHeight)
        assertEquals(9.5.dp, merged.extraFixedHeight)

        val clampedMerged = resolveWinampRailChromeBudget(
            baseGap = (-4).dp,
            mergeHeaderIntoRail = true,
            dividerThickness = (-1.5f).dp,
        )
        assertEquals(68.dp, clampedMerged.baseHeaderHeight)
        assertEquals(68.dp, clampedMerged.minHeaderHeight)
        assertEquals(0.dp, clampedMerged.extraFixedHeight)

        // Wide compact-height viewport (360dp minus 9.6dp vertical padding -> 350.4dp available)
        // must hold the 68dp merged header floor (48dp trigger + 20dp PLAYLIST) and 48dp tabs.
        val compactLandscapeMetrics = computeFitRailMetrics(
            availableHeight = 350.4.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertTrue("Compact landscape 360dp Winamp rail must require scroll", compactLandscapeMetrics.requiresScroll)
        assertEquals(68.dp, compactLandscapeMetrics.headerHeight)
        assertEquals(48.dp, compactLandscapeMetrics.itemHeight)
        assertEquals(
            48.dp * NavDestination.ALL_ITEMS.size + 68.dp + 2.dp * NavDestination.ALL_ITEMS.size + 9.5.dp,
            compactLandscapeMetrics.totalHeight,
        )
    }

    @Test
    fun shortLandscapeWinampShell_hidesTitlebarEvenWhenWide() {
        RuntimeEnvironment.setQualifiers("w840dp-h360dp-land")
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = true,
                        selected = NavDestination.CHAT,
                        isCompactHeight = true,
                    ),
                ) {
                    Text("Short landscape body")
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertExists()
        val _ = composeRule.onNodeWithTag("shell_winamp_rail").assertExists()

        val compactHeaderHeight = composeRule
            .onNodeWithTag("shell_compact_rail_header")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Merged compact rail header height $compactHeaderHeight must be >= 48.dp",
            compactHeaderHeight >= 47.5.dp,
        )

        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Short-landscape rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }
    }
}
