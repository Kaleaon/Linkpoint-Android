package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        var chatBadgeCount by mutableIntStateOf(3)

        RuntimeEnvironment.setFontScale(1.5f)
        try {
            composeRule.setContent {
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
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR single-digit 1.5x", LayoutDirection.Ltr)

            composeRule.runOnUiThread { chatBadgeCount = 120 }
            composeRule.waitForIdle()
            assertBadgedWinampChatTabGeometry("LTR 99+ 1.5x", LayoutDirection.Ltr)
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
        val winampLayout = LayoutPacks.WINAMP
        val winampPalette = Palettes.byKey("winamp_classic")
        var expectedContainerHigh: Color? = null
        var distinctSurface: Color? = null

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
}
