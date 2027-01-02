package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.Locale
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WinampClassicShellRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeWinampState(
        isWide: Boolean,
        selected: NavDestination,
        isCompactHeight: Boolean = false,
        destinationBadges: Map<NavDestination, Int> = mapOf(NavDestination.CHAT to 3),
        onSelect: (NavDestination) -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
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
    @Config(qualifiers = "+ja")
    fun wideWinampShellJapaneseFontScale20x_keepsTrailingControlsInsideTitlebarWithoutOverlappingTitle() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.JAPANESE)
            RuntimeEnvironment.setQualifiers("+w600dp-h768dp")
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val expectedJapaneseTitle = app.getString(R.string.shell_classic_app_linkpoint_winamp)
            assertEquals("LINKPOINT // WINAMP(リンクポイント)", expectedJapaneseTitle)

            val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
            val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                    LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                        WinampClassicShell(
                            state = makeWinampState(
                                isWide = true,
                                selected = NavDestination.CHAT,
                            ),
                        ) {
                            Text("Constrained wide Japanese body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val titlebarBounds = composeRule
                .onNodeWithTag("shell_winamp_titlebar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val controlsBounds = composeRule
                .onNodeWithTag("shell_winamp_titlebar_controls")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val titleBounds = composeRule
                .onNodeWithText(expectedJapaneseTitle)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Trailing controls width ${controlsBounds.width} must remain uncollapsed (>= 42.dp)",
                controlsBounds.width >= 42.dp,
            )
            assertTrue(
                "Trailing controls left (${controlsBounds.left}) must stay inside titlebar left (${titlebarBounds.left})",
                controlsBounds.left >= titlebarBounds.left,
            )
            assertTrue(
                "Trailing controls right (${controlsBounds.right}) must stay inside titlebar right (${titlebarBounds.right})",
                controlsBounds.right <= titlebarBounds.right + 0.5.dp,
            )
            assertTrue(
                "Title left (${titleBounds.left}) must stay inside titlebar left (${titlebarBounds.left})",
                titleBounds.left >= titlebarBounds.left,
            )
            assertTrue(
                "Title right (${titleBounds.right}) must not overlap trailing controls left (${controlsBounds.left})",
                titleBounds.right <= controlsBounds.left + 0.5.dp,
            )

            // Decorative window button glyphs "-", "^", "x" remain cleared from TalkBack (merged) semantics.
            for (glyph in listOf("-", "^", "x")) {
                composeRule.onAllNodesWithText(glyph).assertCountEquals(0)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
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
    fun resolveWinampRailChromeBudget_scalesWithLargeTypeLineHeightAndSanitizesInvalidInputs() {
        for ((scale, expectedUnmergedHeader) in listOf(
            1.0f to 26.dp,
            1.5f to 37.dp,
            2.0f to 48.dp,
        )) {
            val unmerged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = scale,
                labelLineHeight = 22.dp,
            )
            assertEquals(expectedUnmergedHeader, unmerged.baseHeaderHeight)
            assertEquals(expectedUnmergedHeader, unmerged.minHeaderHeight)
            assertEquals(0.dp, unmerged.extraFixedHeight)

            val merged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.5.dp,
                fontScale = scale,
                labelLineHeight = 22.dp,
            )
            val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedHeader
            assertEquals(expectedMergedHeader, merged.baseHeaderHeight)
            assertEquals(expectedMergedHeader, merged.minHeaderHeight)
            assertEquals(9.5.dp, merged.extraFixedHeight)
        }

        for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
            val unmergedFallback = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.5.dp,
                fontScale = 1.5f,
                labelLineHeight = invalidLineHeight,
            )
            assertEquals(28.dp, unmergedFallback.baseHeaderHeight)
            assertEquals(28.dp, unmergedFallback.minHeaderHeight)

            val mergedFallback = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.5.dp,
                fontScale = 1.5f,
                labelLineHeight = invalidLineHeight,
            )
            assertEquals(76.dp, mergedFallback.baseHeaderHeight)
            assertEquals(76.dp, mergedFallback.minHeaderHeight)
        }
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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun topBarAudioAndVoiceButtonsUseRetroBevelChromeAndButtonShapeOnWinampAndFlatBorderOnNonRetroPack() {
        val host = testHost()
        if (host.audioSettings.value.masterMuted) {
            host.toggleMasterMute()
        }
        var activePackKey by mutableStateOf("winamp")
        var capturedButtonShape: Shape? = null

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "cyber_ice"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                capturedButtonShape = LocalLinkpointLook.current.buttonShape
                if (activePackKey == "winamp") {
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = true,
                            selected = NavDestination.INVENTORY,
                        ),
                    ) {
                        Text("Winamp top-bar body")
                    }
                } else {
                    Row {
                        HeaderActionIcons(
                            balance = "L$1,250",
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("Winamp look.buttonShape must be RectangleShape", RectangleShape, capturedButtonShape)

        val soundBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        assertTrue("Sound button width ${soundBounds.width} must be >= 48.dp", soundBounds.width >= 47.5.dp)
        assertTrue("Sound button height ${soundBounds.height} must be >= 48.dp", soundBounds.height >= 47.5.dp)

        val winampSoundNode = composeRule.onNodeWithTag("topbar_sound_button", useUnmergedTree = true).fetchSemanticsNode()
        val winampSoundModifiers = winampSoundNode.layoutInfo.getModifierInfo().map { it.modifier }
        val winampSoundBevels = winampSoundModifiers.filterIsInstance<Bevel3DFrameElement>()
        assertEquals("Winamp topbar_sound_button must attach one Bevel3DFrameElement", 1, winampSoundBevels.size)
        assertFalse("Idle Winamp topbar_sound_button must render raised bevel", winampSoundBevels.single().sunken)
        assertTrue(
            "Winamp topbar_sound_button must not attach a flat border modifier",
            winampSoundModifiers.none { it.javaClass.simpleName.contains("Border") },
        )

        // Toggle master mute and verify bevel polarity flips to sunken.
        composeRule.runOnUiThread { host.toggleMasterMute() }
        composeRule.waitForIdle()
        val mutedWinampNode = composeRule.onNodeWithTag("topbar_sound_button", useUnmergedTree = true).fetchSemanticsNode()
        val mutedWinampBevels = mutedWinampNode.layoutInfo
            .getModifierInfo()
            .map { it.modifier }
            .filterIsInstance<Bevel3DFrameElement>()
        assertEquals("Muted Winamp topbar_sound_button must attach one Bevel3DFrameElement", 1, mutedWinampBevels.size)
        assertTrue("Muted Winamp topbar_sound_button must render sunken bevel", mutedWinampBevels.single().sunken)
        // Restore unmuted host state.
        composeRule.runOnUiThread { host.toggleMasterMute() }
        composeRule.waitForIdle()

        // Switch to non-retro, non-tonal pack and verify flat border is preserved without retro bevels.
        activePackKey = "polished"
        composeRule.waitForIdle()

        val flatSoundModifiers = composeRule
            .onNodeWithTag("topbar_sound_button", useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier }
        assertTrue(
            "Non-retro topbar_sound_button must not attach Bevel3DFrameElement",
            flatSoundModifiers.none { it is Bevel3DFrameElement },
        )
        assertTrue(
            "Non-retro topbar_sound_button must keep a flat border modifier",
            flatSoundModifiers.any { it.javaClass.simpleName.contains("Border") },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun topBarBellAndAccountButtonsFillSurfaceWithRaisedBevelOnWinampAndStayTransparentOnNonRetroPack() {
        val host = testHost()
        var activePackKey by mutableStateOf("winamp")
        var winampSurfaceColor: Color? = null

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "cyber_ice"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                if (activePackKey == "winamp") {
                    winampSurfaceColor = MaterialTheme.colorScheme.surface
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = true,
                            selected = NavDestination.INVENTORY,
                        ),
                    ) {
                        Text("Winamp header action fill body")
                    }
                } else {
                    Row {
                        HeaderActionIcons(
                            balance = "L$1,250",
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedSurface = requireNotNull(winampSurfaceColor) { "Winamp surface color must be captured" }
        val retroActionTags = listOf("topbar_notifications_button", "topbar_account_hub_button")
        for (tag in retroActionTags) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Winamp $tag width ${bounds.width} must be >= 48.dp", bounds.width >= 47.5.dp)
            assertTrue("Winamp $tag height ${bounds.height} must be >= 48.dp", bounds.height >= 47.5.dp)

            val modifiers = composeRule
                .onNodeWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val bgColors = extractBackgroundColors(modifiers)
            assertTrue(
                "Winamp $tag must paint cs.surface ($expectedSurface) via BackgroundElement, got $bgColors",
                bgColors.any { it == expectedSurface && it.alpha >= 0.999f },
            )
            val bevels = modifiers.filterIsInstance<Bevel3DFrameElement>()
            assertEquals("Winamp $tag must attach one Bevel3DFrameElement", 1, bevels.size)
            assertFalse("Idle Winamp $tag must render raised bevel", bevels.single().sunken)
        }

        activePackKey = "firestorm"
        composeRule.waitForIdle()

        for (tag in retroActionTags) {
            val modifiers = composeRule
                .onNodeWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val bgColors = extractBackgroundColors(modifiers)
            assertTrue(
                "Non-retro $tag must keep transparent container without opaque BackgroundElement, got $bgColors",
                bgColors.none { it.alpha > 0f },
            )
            assertTrue(
                "Non-retro $tag must not attach Bevel3DFrameElement",
                modifiers.none { it is Bevel3DFrameElement },
            )
        }
    }

    private fun extractBackgroundColors(modifiers: List<Modifier>): List<Color> = modifiers.mapNotNull { modifier ->
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = modifier.javaClass.declaredFields.firstOrNull { it.name == "color" }
            ?: return@mapNotNull null
        colorField.isAccessible = true
        when (val rawColor = colorField.get(modifier)) {
            is Color -> rawColor
            is Long -> Color(rawColor.toULong())
            else -> null
        }
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertBadgedWinampChatTabGeometry(
        contextLabel: String,
        layoutDirection: LayoutDirection,
    ) {
        val tabBounds = composeRule.onNodeWithTag("nav_tab_chat").getUnclippedBoundsInRoot()
        val pipBounds = composeRule.onNodeWithTag("winamp_tab_pip_chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val iconBounds = composeRule.onNodeWithTag("nav_tab_icon_glyph_chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bevelInset = 1.dp

        assertFalse(
            "$contextLabel: icon ($iconBounds) must not overlap badge ($badgeBounds)",
            rectsOverlap(iconBounds, badgeBounds),
        )
        assertFalse(
            "$contextLabel: icon ($iconBounds) must not overlap LED pip ($pipBounds)",
            rectsOverlap(iconBounds, pipBounds),
        )
        assertFalse(
            "$contextLabel: badge ($badgeBounds) must not overlap LED pip ($pipBounds)",
            rectsOverlap(badgeBounds, pipBounds),
        )
        assertTrue(
            "$contextLabel: icon ($iconBounds) must stay inside tab bevel ($tabBounds)",
            iconBounds.left >= tabBounds.left + bevelInset &&
                iconBounds.right <= tabBounds.right - bevelInset &&
                iconBounds.top >= tabBounds.top + bevelInset &&
                iconBounds.bottom <= tabBounds.bottom - bevelInset,
        )
        assertTrue(
            "$contextLabel: badge ($badgeBounds) must stay inside tab bevel ($tabBounds)",
            badgeBounds.left >= tabBounds.left + bevelInset &&
                badgeBounds.right <= tabBounds.right - bevelInset &&
                badgeBounds.top >= tabBounds.top + bevelInset &&
                badgeBounds.bottom <= tabBounds.bottom - bevelInset,
        )
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "$contextLabel: LTR badge left (${badgeBounds.left}) must be >= icon right (${iconBounds.right})",
                badgeBounds.left >= iconBounds.right - 0.5.dp,
            )
        } else {
            assertTrue(
                "$contextLabel: RTL badge right (${badgeBounds.right}) must be <= icon left (${iconBounds.left})",
                badgeBounds.right <= iconBounds.left + 0.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampBadgedChatTab_keepsIconBadgePipAndBevelSeparatedInLtrAndRtl() {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var chatBadgeCount by mutableIntStateOf(3)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = false,
                            selected = NavDestination.WORLD,
                            destinationBadges = mapOf(NavDestination.CHAT to chatBadgeCount),
                        ),
                    ) {
                        Text("Compact badged geometry body")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertBadgedWinampChatTabGeometry("LTR single-digit 1.0x", LayoutDirection.Ltr)

        val dockHeight = composeRule.onNodeWithTag("shell_winamp_dock").getUnclippedBoundsInRoot().height
        assertTrue("Compact Winamp dock height ($dockHeight) must remain <= 52.5.dp", dockHeight <= 52.5.dp)

        composeRule.runOnUiThread { chatBadgeCount = 120 }
        composeRule.waitForIdle()
        assertBadgedWinampChatTabGeometry("LTR 99+ 1.0x", LayoutDirection.Ltr)

        composeRule.runOnUiThread {
            layoutDirection = LayoutDirection.Rtl
            chatBadgeCount = 3
        }
        composeRule.waitForIdle()
        assertBadgedWinampChatTabGeometry("RTL single-digit 1.0x", LayoutDirection.Rtl)

        composeRule.runOnUiThread { chatBadgeCount = 120 }
        composeRule.waitForIdle()
        assertBadgedWinampChatTabGeometry("RTL 99+ 1.0x", LayoutDirection.Rtl)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampBadgedChatTab_keepsIconBadgePipAndBevelSeparatedAt150PercentFontScale() {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var chatBadgeCount by mutableIntStateOf(3)

        RuntimeEnvironment.setFontScale(1.5f)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                        WinampClassicShell(
                            state = makeWinampState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                destinationBadges = mapOf(NavDestination.CHAT to chatBadgeCount),
                            ),
                        ) {
                            Text("Compact 1.5x badged body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR single-digit 1.5x", LayoutDirection.Ltr)

            composeRule.runOnUiThread { chatBadgeCount = 120 }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR 99+ 1.5x", LayoutDirection.Ltr)

            composeRule.runOnUiThread {
                layoutDirection = LayoutDirection.Rtl
                chatBadgeCount = 3
            }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("RTL single-digit 1.5x", LayoutDirection.Rtl)

            composeRule.runOnUiThread { chatBadgeCount = 120 }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("RTL 99+ 1.5x", LayoutDirection.Rtl)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampBadgedChatTab_keepsIconBadgePipAndBevelSeparatedAt200PercentFontScale() {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var chatBadgeCount by mutableIntStateOf(3)

        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                        WinampClassicShell(
                            state = makeWinampState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                destinationBadges = mapOf(NavDestination.CHAT to chatBadgeCount),
                            ),
                        ) {
                            Text("Compact 2.0x badged body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR single-digit 2.0x", LayoutDirection.Ltr)

            composeRule.runOnUiThread { chatBadgeCount = 120 }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR 99+ 2.0x", LayoutDirection.Ltr)

            composeRule.runOnUiThread {
                layoutDirection = LayoutDirection.Rtl
                chatBadgeCount = 3
            }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("RTL single-digit 2.0x", LayoutDirection.Rtl)

            composeRule.runOnUiThread { chatBadgeCount = 120 }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("RTL 99+ 2.0x", LayoutDirection.Rtl)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    private fun winampTabBevel(destination: NavDestination): Bevel3DFrameElement {
        composeRule.waitForIdle()
        val bevels = composeRule.onNodeWithTag("nav_tab_${destination.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(
            "Winamp tab ${destination.testTagKey} must apply exactly one Bevel3DFrameElement",
            1,
            bevels.size,
        )
        return bevels.single()
    }

    private fun assertWinampTransportTabPressBevelBehavior(
        isWide: Boolean,
        layoutLabel: String,
    ) {
        val winampLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC }
        val winampPalette = Palettes.ALL.first { it.key == "winamp_classic" }
        var selected by mutableStateOf(NavDestination.WORLD)
        var applySelection by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = isWide,
                        selected = selected,
                        onSelect = { dest ->
                            if (applySelection) {
                                selected = dest
                            }
                        },
                    ),
                ) {
                    Text("$layoutLabel body")
                }
            }
        }
        composeRule.waitForIdle()

        val inactiveTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)

        // Active tab is sunken at rest; inactive tab is raised 1.25dp single bevel at rest.
        val activeAtRest = winampTabBevel(NavDestination.WORLD)
        assertTrue("$layoutLabel: active tab must be sunken at rest", activeAtRest.sunken)
        assertEquals(1.25.dp, activeAtRest.strokeWidth)
        assertFalse(activeAtRest.doubleBevel)

        val inactiveAtRest = winampTabBevel(NavDestination.CHAT)
        assertFalse("$layoutLabel: inactive tab must be raised at rest", inactiveAtRest.sunken)
        assertEquals(1.25.dp, inactiveAtRest.strokeWidth)
        assertFalse(inactiveAtRest.doubleBevel)

        // Touch down inverts inactive tab to sunken 1.25dp single bevel; touch cancel restores raised.
        val _ = inactiveTab.performTouchInput { down(center) }
        val pressedForCancel = winampTabBevel(NavDestination.CHAT)
        assertTrue("$layoutLabel: inactive tab must invert to sunken while touched", pressedForCancel.sunken)
        assertEquals(1.25.dp, pressedForCancel.strokeWidth)
        assertFalse(pressedForCancel.doubleBevel)

        val _ = inactiveTab.performTouchInput { cancel() }
        val afterCancel = winampTabBevel(NavDestination.CHAT)
        assertFalse("$layoutLabel: inactive tab must return to raised on touch cancel", afterCancel.sunken)
        assertEquals(1.25.dp, afterCancel.strokeWidth)
        assertFalse(afterCancel.doubleBevel)

        // Touch down -> up while still inactive returns to raised on release.
        val _ = inactiveTab.performTouchInput { down(center) }
        val pressedForRelease = winampTabBevel(NavDestination.CHAT)
        assertTrue("$layoutLabel: inactive tab must sink during press before release", pressedForRelease.sunken)

        val _ = inactiveTab.performTouchInput { up() }
        val afterRelease = winampTabBevel(NavDestination.CHAT)
        assertFalse("$layoutLabel: inactive tab must return to raised on release", afterRelease.sunken)
        assertEquals(1.25.dp, afterRelease.strokeWidth)
        assertFalse(afterRelease.doubleBevel)

        // When selection updates on click, newly active tab stays sunken and previous tab returns to raised.
        applySelection = true
        val _ = inactiveTab.performClick()
        val nowActive = winampTabBevel(NavDestination.CHAT)
        assertTrue("$layoutLabel: newly selected tab must render sunken", nowActive.sunken)
        assertEquals(1.25.dp, nowActive.strokeWidth)
        assertFalse(nowActive.doubleBevel)

        val previouslyActive = winampTabBevel(NavDestination.WORLD)
        assertFalse("$layoutLabel: previously active tab must return to raised", previouslyActive.sunken)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideWinampTransportTab_invertsBevelOnPressAndRestoresOnCancelOrRelease() {
        assertWinampTransportTabPressBevelBehavior(
            isWide = true,
            layoutLabel = "wide playlist rail",
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampTransportTab_invertsBevelOnPressAndRestoresOnCancelOrRelease() {
        assertWinampTransportTabPressBevelBehavior(
            isWide = false,
            layoutLabel = "compact bottom dock",
        )
    }

    private fun extractGradientColors(modifiers: List<Modifier>): List<Color> = modifiers.flatMap { modifier ->
        if (modifier.javaClass.simpleName != "BackgroundElement") return@flatMap emptyList()
        val brushField = modifier.javaClass.declaredFields.firstOrNull { it.name == "brush" }
            ?: return@flatMap emptyList()
        brushField.isAccessible = true
        val brush = brushField.get(modifier) as? Brush ?: return@flatMap emptyList()
        val colorsField = brush.javaClass.declaredFields.firstOrNull { it.name == "colors" }
            ?: return@flatMap emptyList()
        colorsField.isAccessible = true
        (colorsField.get(brush) as? List<*>)?.filterIsInstance<Color>().orEmpty()
    }

    private fun hasEdgeFadeMaskModifiers(modifiers: List<Modifier>): Boolean = modifiers.any { it.javaClass.simpleName.contains("GraphicsLayer") } &&
        modifiers.any { it.javaClass.simpleName.contains("DrawWithContent") }

    @Test
    fun compactWinampDockOverflow_matchesSurfaceContainerHighAndSkipsEdgeFadeMask() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        RuntimeEnvironment.setFontScale(1.5f)
        val winampLayout = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")
        var expectedContainerHigh: Color? = null
        var distinctSurface: Color? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                    expectedContainerHigh = MaterialTheme.colorScheme.surfaceContainerHigh
                    distinctSurface = MaterialTheme.colorScheme.surface
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Text("Narrow Winamp dock body")
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBg = requireNotNull(expectedContainerHigh) { "surfaceContainerHigh must be captured" }
            val surface = requireNotNull(distinctSurface) { "surface must be captured" }
            assertTrue("winamp_classic surfaceContainerHigh must differ from surface", dockBg != surface)

            val endGutterModifiers = composeRule
                .onNodeWithTag("adaptive_nav_overflow_end", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val gradientColors = extractGradientColors(endGutterModifiers).filter { it.alpha > 0f }
            assertTrue(
                "Winamp compact dock overflow gutter must paint gradient stops based on surfaceContainerHigh ($dockBg), got $gradientColors",
                gradientColors.isNotEmpty() && gradientColors.all { it.copy(alpha = 1f) == dockBg.copy(alpha = 1f) },
            )

            val scrollableRowModifiers = composeRule
                .onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .parentInfo
                ?.getModifierInfo()
                ?.map { it.modifier }
                .orEmpty()
            assertFalse(
                "Winamp compact dock scrollable row must skip BlendMode.DstIn edge fade mask for retro bevels",
                hasEdgeFadeMaskModifiers(scrollableRowModifiers),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactWinampDock320dp_fillsEqualWidthTabsWithoutTrailingGap() {
        val winampLayout = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")

        composeRule.setContent {
            LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                    ),
                ) {
                    Text("320dp Winamp dock body")
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("adaptive_nav_overflow_end", useUnmergedTree = true).assertDoesNotExist()
        val dockBounds = composeRule.onNodeWithTag("shell_winamp_dock").getUnclippedBoundsInRoot()
        val tabBoundsList = NavDestination.COMPACT_ITEMS.map { dest ->
            dest to composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstWidth = tabBoundsList.first().second.width
        for ((dest, bounds) in tabBoundsList) {
            assertTrue(
                "320dp tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "320dp tab ${dest.testTagKey} width ${bounds.width} must match equal slot width $firstWidth",
                abs(bounds.width.value - firstWidth.value) <= 1.5f,
            )
        }
        val trailingGap = dockBounds.right - tabBoundsList.last().second.right
        assertTrue(
            "320dp Winamp dock trailing gap ($trailingGap) must be <= 8.dp (dock=$dockBounds, lastTab=${tabBoundsList.last().second})",
            trailingGap <= 8.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun compactWinampDockFoldableBook600dp_fillsLeadingPaneWithEqualWidthTabs() {
        val winampLayout = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")

        composeRule.setContent {
            val densityScale = LocalDensity.current.density
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = (290f * densityScale).toInt(),
                    top = 0,
                    right = (310f * densityScale).toInt(),
                    bottom = (900f * densityScale).toInt(),
                ),
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Text("600dp foldable book Winamp dock body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("adaptive_nav_overflow_end", useUnmergedTree = true).assertDoesNotExist()
        val dockBounds = composeRule.onNodeWithTag("shell_winamp_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "600dp BOOK Winamp dock width (${dockBounds.width}) must stay within 290.dp leading pane",
            dockBounds.width <= 290.5.dp,
        )
        val tabBoundsList = NavDestination.COMPACT_ITEMS.map { dest ->
            dest to composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        val firstWidth = tabBoundsList.first().second.width
        for ((dest, bounds) in tabBoundsList) {
            assertTrue(
                "600dp BOOK tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "600dp BOOK tab ${dest.testTagKey} width ${bounds.width} must match equal slot width $firstWidth",
                abs(bounds.width.value - firstWidth.value) <= 1.5f,
            )
        }
        val trailingGap = dockBounds.right - tabBoundsList.last().second.right
        assertTrue(
            "600dp BOOK Winamp dock trailing gap ($trailingGap) must be <= 8.dp (dock=$dockBounds, lastTab=${tabBoundsList.last().second})",
            trailingGap <= 8.dp,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactWinampDock320dpElevatedFontScale_fallsBackToHorizontalScroll() {
        val winampLayout = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")

        RuntimeEnvironment.setFontScale(1.5f)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = winampPalette, layout = winampLayout) {
                    WinampClassicShell(
                        state = makeWinampState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Text("320dp 1.5x Winamp dock body")
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("adaptive_nav_overflow_end", useUnmergedTree = true)
                .assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun adaptiveCompactNavBar_bothOverloadsSkipEdgeFadeMaskForRetroBevelAndKeepForStandardAndFrosted() {
        val sampleItems = listOf("Chat", "People", "Map", "World", "Inventory", "More")
        val palette = Palettes.byKey("winamp_classic")
        var activePack by mutableStateOf(LayoutPacks.WINAMP)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                androidx.compose.foundation.layout.Column {
                    // Container-form AdaptiveCompactNavBar overload
                    AdaptiveCompactNavBar(
                        forceScroll = true,
                        availableWidthDp = 240.dp,
                        overflowFadeColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.width(240.dp),
                    ) {
                        sampleItems.forEachIndexed { index, label ->
                            Text(
                                text = label,
                                modifier = Modifier
                                    .adaptiveItemModifier(selected = index == 0, minScrollItemWidth = 72.dp)
                                    .testTag("container_overload_tab_$index"),
                            )
                        }
                    }
                    // Items-form AdaptiveCompactNavBar overload
                    AdaptiveCompactNavBar(
                        items = sampleItems,
                        selectedItem = sampleItems.first(),
                        forceScroll = true,
                        availableWidthDp = 240.dp,
                        minScrollItemWidth = 72.dp,
                        overflowFadeColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.width(240.dp),
                    ) { item, itemModifier, _ ->
                        Text(
                            text = item,
                            modifier = itemModifier.testTag("items_overload_tab_$item"),
                        )
                    }
                }
            }
        }

        val expectedMaskByPack = listOf(
            LayoutPacks.WINAMP to false,
            LayoutPacks.WIN95 to false,
            LayoutPacks.M3_EXPRESSIVE to true,
            LayoutPacks.LIQUID_GLASS to true,
        )

        for ((pack, expectMask) in expectedMaskByPack) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            // Scroll one tab to ensure overflow is active on both overloads.
            val _ = composeRule.onNodeWithTag("container_overload_tab_0", useUnmergedTree = true).performScrollTo()
            val _ = composeRule.onNodeWithTag("items_overload_tab_Chat", useUnmergedTree = true).performScrollTo()
            composeRule.waitForIdle()

            val containerRowModifiers = composeRule
                .onNodeWithTag("container_overload_tab_0", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .parentInfo
                ?.getModifierInfo()
                ?.map { it.modifier }
                .orEmpty()
            assertEquals(
                "${pack.key}: container-form AdaptiveCompactNavBar edge fade mask active=$expectMask",
                expectMask,
                hasEdgeFadeMaskModifiers(containerRowModifiers),
            )

            val itemsRowModifiers = composeRule
                .onNodeWithTag("items_overload_tab_Chat", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .parentInfo
                ?.getModifierInfo()
                ?.map { it.modifier }
                .orEmpty()
            assertEquals(
                "${pack.key}: items-form AdaptiveCompactNavBar edge fade mask active=$expectMask",
                expectMask,
                hasEdgeFadeMaskModifiers(itemsRowModifiers),
            )
        }
    }

    private fun setStateFlow(target: Any, fieldName: String, value: Any?) {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(target) as MutableStateFlow<Any?>).value = value
    }

    private fun withConnectedActiveAudio(
        host: ViewerHost,
        block: () -> Unit,
    ) {
        val previousConnectionState = host.session.state.value
        val previousParcelAudioState = host.parcelAudio.state.value
        val wasMasterMuted = host.audioSettings.value.masterMuted
        if (wasMasterMuted) {
            host.toggleMasterMute()
        }
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.parcelAudio, "_state", ParcelAudioState(music = StreamStatus.PLAYING))
        try {
            block()
        } finally {
            setStateFlow(host.parcelAudio, "_state", previousParcelAudioState)
            setStateFlow(host.session, "_state", previousConnectionState)
            if (wasMasterMuted && !host.audioSettings.value.masterMuted) {
                host.toggleMasterMute()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideWinampShellHighContrast_upgradesInactiveTabPipAndRendersTitlebarOnDarkAndLightPalettes() {
        val palettes = listOf(
            Palettes.byKey("winamp_classic"),
            Palettes.ALL.first { it.light },
        )
        var paletteIndex by mutableIntStateOf(0)
        var highContrastOverride by mutableStateOf(false)
        var capturedHighContrastLocal = false
        var capturedLookHighContrast = false
        var capturedOutline: Color? = null
        var capturedOutlineVariant: Color? = null
        var capturedOk: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palettes[paletteIndex],
                layout = LayoutPacks.WINAMP,
                highContrastOverride = highContrastOverride,
            ) {
                capturedHighContrastLocal = LocalHighContrastEnabled.current
                capturedLookHighContrast = LocalLinkpointLook.current.highContrast
                capturedOutline = MaterialTheme.colorScheme.outline
                capturedOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                capturedOk = LocalLinkpoint.current.ok
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ),
                ) {
                    Text("Wide HC body")
                }
            }
        }

        palettes.forEachIndexed { index, palette ->
            composeRule.runOnUiThread {
                paletteIndex = index
                highContrastOverride = false
            }
            composeRule.waitForIdle()
            assertFalse("${palette.key} default mode must not enable LocalHighContrastEnabled", capturedHighContrastLocal)
            assertFalse("${palette.key} default mode must not enable look.highContrast", capturedLookHighContrast)
            val _ = composeRule.onNodeWithTag("shell_winamp_titlebar").assertIsDisplayed()

            val defaultInactivePipColors = extractBackgroundColors(
                composeRule
                    .onNodeWithTag("winamp_tab_pip_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier },
            )
            val expectedDefaultInactive = requireNotNull(capturedOutlineVariant).copy(alpha = 0.35f)
            assertTrue(
                "${palette.key} default inactive pip must use outlineVariant@0.35 ($expectedDefaultInactive), got $defaultInactivePipColors",
                defaultInactivePipColors.any { it == expectedDefaultInactive },
            )

            composeRule.runOnUiThread {
                highContrastOverride = true
            }
            composeRule.waitForIdle()
            assertTrue("${palette.key} HC mode must enable LocalHighContrastEnabled", capturedHighContrastLocal)
            assertTrue("${palette.key} HC mode must enable look.highContrast", capturedLookHighContrast)
            val _ = composeRule.onNodeWithTag("shell_winamp_titlebar").assertIsDisplayed()

            val hcInactivePipColors = extractBackgroundColors(
                composeRule
                    .onNodeWithTag("winamp_tab_pip_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier },
            )
            val expectedHcInactive = requireNotNull(capturedOutline)
            assertTrue(
                "${palette.key} HC inactive pip must use full-opacity outline ($expectedHcInactive), got $hcInactivePipColors",
                hcInactivePipColors.any { it == expectedHcInactive && it.alpha >= 0.999f },
            )

            val hcActivePipColors = extractBackgroundColors(
                composeRule
                    .onNodeWithTag("winamp_tab_pip_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier },
            )
            val expectedOk = requireNotNull(capturedOk)
            assertTrue(
                "${palette.key} HC active pip must keep semantic ok ($expectedOk), got $hcActivePipColors",
                hcActivePipColors.any { it == expectedOk },
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWinampShellHighContrast_upgradesInactiveTabPipOnDarkAndLightPalettes() {
        val palettes = listOf(
            Palettes.byKey("winamp_classic"),
            Palettes.ALL.first { it.light },
        )
        var paletteIndex by mutableIntStateOf(0)
        var capturedOutline: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palettes[paletteIndex],
                layout = LayoutPacks.WINAMP,
                highContrastOverride = true,
            ) {
                capturedOutline = MaterialTheme.colorScheme.outline
                WinampClassicShell(
                    state = makeWinampState(
                        isWide = false,
                        selected = NavDestination.WORLD,
                    ),
                ) {
                    Text("Compact HC body")
                }
            }
        }

        palettes.forEachIndexed { index, palette ->
            composeRule.runOnUiThread { paletteIndex = index }
            composeRule.waitForIdle()
            val hcInactivePipColors = extractBackgroundColors(
                composeRule
                    .onNodeWithTag("winamp_tab_pip_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .layoutInfo
                    .getModifierInfo()
                    .map { it.modifier },
            )
            val expectedOutline = requireNotNull(capturedOutline)
            assertTrue(
                "${palette.key} compact HC inactive pip must use full-opacity outline ($expectedOutline), got $hcInactivePipColors",
                hcInactivePipColors.any { it == expectedOutline && it.alpha >= 0.999f },
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun connectedActiveAudioCompactWinampShell_renders4BarLiveEqAndAnimatesWithoutRecomposing() {
        val host = testHost()
        val initialSessionState = host.session.state.value
        val initialParcelAudio = host.parcelAudio.state.value
        composeRule.mainClock.autoAdvance = false
        var compositionCount = 0

        withConnectedActiveAudio(host) {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("winamp_classic"),
                    layout = LayoutPacks.WINAMP,
                ) {
                    CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                        SideEffect { compositionCount++ }
                        WinampClassicShell(
                            state = makeWinampState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Text("Active EQ compact body")
                        }
                    }
                }
            }

            composeRule.mainClock.advanceTimeByFrame()
            val initialCompositions = compositionCount
            val eqBounds = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals("Compact Winamp live EQ width must match 24.dp (4-bar)", 24f, eqBounds.width.value, 0.5f)
            assertEquals("Compact Winamp live EQ height must match 26.dp", 26f, eqBounds.height.value, 0.5f)

            repeat(60) {
                composeRule.mainClock.advanceTimeBy(50L)
            }
            assertEquals(
                "Connected active-audio LiveWinampEqVisualizer must animate in draw phase without recomposing shell host",
                initialCompositions,
                compositionCount,
            )
        }

        assertEquals("Session state must be restored after scoped active audio", initialSessionState, host.session.state.value)
        assertEquals("Parcel audio state must be restored after scoped active audio", initialParcelAudio, host.parcelAudio.state.value)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun connectedActiveAudioWideHighContrastWinampShell_renders8BarLiveEqWithoutRecomposing() {
        val host = testHost()
        composeRule.mainClock.autoAdvance = false
        var compositionCount = 0

        withConnectedActiveAudio(host) {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("winamp_classic"),
                    layout = LayoutPacks.WINAMP,
                    highContrastOverride = true,
                ) {
                    CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                        SideEffect { compositionCount++ }
                        WinampClassicShell(
                            state = makeWinampState(
                                isWide = true,
                                selected = NavDestination.INVENTORY,
                            ),
                        ) {
                            Text("Active EQ wide HC body")
                        }
                    }
                }
            }

            composeRule.mainClock.advanceTimeByFrame()
            val initialCompositions = compositionCount
            val eqBounds = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals("Wide Winamp live EQ width must match 52.dp (8-bar)", 52f, eqBounds.width.value, 0.5f)
            assertEquals("Wide Winamp live EQ height must match 26.dp", 26f, eqBounds.height.value, 0.5f)

            repeat(60) {
                composeRule.mainClock.advanceTimeBy(50L)
            }
            assertEquals(
                "Wide High Contrast LiveWinampEqVisualizer must animate in draw phase without recomposing shell host",
                initialCompositions,
                compositionCount,
            )
        }
    }
}
