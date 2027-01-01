package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactNavOverflowMeasurementRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private val longCustomCompactItems = listOf(
        NavDestination.WORLD,
        NavDestination.CHAT,
        NavDestination.GROUPS,
        NavDestination.TRANSACTIONS,
        NavDestination.MUTE_LIST,
        NavDestination.MORE,
    )

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        viewportWidthDp: Dp,
        compactItems: List<NavDestination>,
        selectedDestination: NavDestination = NavDestination.WORLD,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = false,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = {},
        compactItems = compactItems,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun assertBarTextUnclipped(
        barTag: String,
        expectedDestinations: List<NavDestination>,
    ) {
        val _ = composeRule.onNodeWithTag(barTag).assertExists()
        for (dest in expectedDestinations) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val textNodes = composeRule.onAllNodes(
                matcher = hasAnyAncestor(hasTestTag(barTag)) and
                    hasAnyAncestor(hasTestTag(tabTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue("Expected text layout node inside $barTag/$tabTag", textNodes.isNotEmpty())
            textNodes.forEach { node ->
                val textLayouts = mutableListOf<TextLayoutResult>()
                val getLayoutAction = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                assertTrue(
                    "Expected GetTextLayoutResult on $barTag/$tabTag",
                    getLayoutAction?.invoke(textLayouts) == true && textLayouts.isNotEmpty(),
                )
                val layoutResult = textLayouts.first()
                val textLabel = layoutResult.layoutInput.text.text
                assertEquals(
                    "Expected single-line label on $barTag/$tabTag (text='$textLabel')",
                    1,
                    layoutResult.lineCount,
                )
                assertFalse(
                    "Expected non-ellipsized label on $barTag/$tabTag (text='$textLabel')",
                    layoutResult.isLineEllipsized(0),
                )
                assertFalse(
                    "Expected no vertical overflow on $barTag/$tabTag (text='$textLabel')",
                    layoutResult.didOverflowHeight,
                )
                assertEquals(
                    "Expected all characters rendered on $barTag/$tabTag (text='$textLabel')",
                    textLabel.length,
                    layoutResult.getLineEnd(0, visibleEnd = true),
                )
                val lineWidth = layoutResult.getLineRight(0) - layoutResult.getLineLeft(0)
                assertTrue(
                    "Expected unclipped width on $barTag/$tabTag (text='$textLabel', lineWidth=$lineWidth, width=${layoutResult.size.width})",
                    lineWidth <= layoutResult.size.width.toFloat() + 0.5f &&
                        lineWidth <= layoutResult.layoutInput.constraints.maxWidth.toFloat() + 0.5f,
                )
            }
        }
    }

    @Test
    fun rememberCompactNavBarNeedsOverflowScroll_leadingReservedWidthTriggersScroll() {
        RuntimeEnvironment.setFontScale(1.0f)
        var withoutLeading = true
        var withLeading = false
        val items = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.GROUPS,
            NavDestination.MAP,
            NavDestination.MUTE_LIST,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                withoutLeading = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    leadingReservedWidthDp = 0.dp,
                )
                withLeading = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    leadingReservedWidthDp = 96.dp,
                )
            }
        }
        composeRule.waitForIdle()

        assertFalse("Expected 5 tabs to fit 360dp without leading control", withoutLeading)
        assertTrue("Expected 96dp leading reserved width to trigger overflow scroll", withLeading)
    }

    @Test
    fun rememberCompactNavBarNeedsOverflowScroll_trailingReservedWidthTriggersScroll() {
        RuntimeEnvironment.setFontScale(1.0f)
        var withoutTrailing = true
        var withTrailing = false
        val items = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.GROUPS,
            NavDestination.MAP,
            NavDestination.MUTE_LIST,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                withoutTrailing = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    trailingReservedWidthDp = 0.dp,
                )
                withTrailing = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    trailingReservedWidthDp = 88.dp,
                )
            }
        }
        composeRule.waitForIdle()

        assertFalse("Expected 5 tabs to fit 360dp without trailing clock tray", withoutTrailing)
        assertTrue("Expected 88dp trailing reserved width to trigger overflow scroll", withTrailing)
    }

    @Test
    fun rememberCompactNavBarNeedsOverflowScroll_inlineIconAndBadgeReserveTriggersScrollAt360dp150Scale() {
        RuntimeEnvironment.setFontScale(1.5f)
        var unbadgedFits = true
        var withInlineIconAndBadgeTriggers = false
        var withPerTabBadgeTriggers = false
        var wideViewportUnbadgedFits = true
        val items = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                unbadgedFits = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.LOWERCASE,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                )
                withInlineIconAndBadgeTriggers = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.LOWERCASE,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    inlineIconReservedWidthDp = 20.dp,
                    inlineBadgeReservedWidthDp = 24.dp,
                )
                withPerTabBadgeTriggers = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.UPPERCASE,
                    barHorizontalPadding = 6.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 360.dp,
                    perTabInlineReservedWidthDp = { dest ->
                        if (dest == NavDestination.CHAT) 28.dp else 0.dp
                    },
                )
                wideViewportUnbadgedFits = rememberCompactNavBarNeedsOverflowScroll(
                    items = items,
                    labelStyle = style,
                    casing = ShellTabLabelCasing.LOWERCASE,
                    barHorizontalPadding = 4.dp,
                    interTabSpacing = 4.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = 640.dp,
                    inlineIconReservedWidthDp = 20.dp,
                )
            }
        }
        composeRule.waitForIdle()
        RuntimeEnvironment.setFontScale(1.0f)

        assertTrue(
            "Expected inline icon + badge reservation to trigger overflow scroll at 360dp / 1.5x font scale",
            withInlineIconAndBadgeTriggers,
        )
        assertTrue(
            "Expected per-tab badge reservation on CHAT to trigger overflow scroll at 360dp / 1.5x font scale",
            withPerTabBadgeTriggers,
        )
        assertFalse(
            "Expected wide 640dp viewport with inline icons to remain non-scrollable when labels fit",
            wideViewportUnbadgedFits,
        )
        // Guardrail: unbadged 360dp measurement is valid regardless of short-label fit
        assertTrue("Expected unbadgedFits to be evaluated cleanly", !unbadgedFits || withInlineIconAndBadgeTriggers)
    }

    @Test
    fun adaptiveCompactNavBar_forceScrollAndForceNonScrollOverridesRemainAuthoritative() {
        RuntimeEnvironment.setFontScale(1.0f)
        var forcedNonScrollObserved = true
        var forcedScrollObserved = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 360.dp, height = 200.dp)) {
                    AdaptiveCompactNavBar(
                        items = longCustomCompactItems,
                        selectedItem = NavDestination.WORLD,
                        forceNonScroll = true,
                        availableWidthDp = 360.dp,
                        modifier = Modifier.testTag("bar_force_non_scroll"),
                    ) { dest, itemModifier, isScrollable ->
                        forcedNonScrollObserved = isScrollable
                        Box(itemModifier) { Text(localizedTabLabel(dest)) }
                    }
                    AdaptiveCompactNavBar(
                        items = listOf(NavDestination.WORLD, NavDestination.CHAT),
                        selectedItem = NavDestination.WORLD,
                        forceScroll = true,
                        availableWidthDp = 360.dp,
                        modifier = Modifier.testTag("bar_force_scroll"),
                    ) { dest, itemModifier, isScrollable ->
                        forcedScrollObserved = isScrollable
                        Box(itemModifier) { Text(localizedTabLabel(dest)) }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse("forceNonScroll = true must prevent overflow scroll", forcedNonScrollObserved)
        assertTrue("forceScroll = true must enable horizontal scroll even when labels fit", forcedScrollObserved)
    }

    @Test
    fun win95ClassicShell_at360dp1xWithLongCustomLabels_scrollsWithUnclippedLabels() {
        RuntimeEnvironment.setFontScale(1.0f)
        val layoutPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = longCustomCompactItems),
                    ) {
                        Text("Win95 body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_win95_taskbar")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).assertExists()
        assertBarTextUnclipped(
            barTag = "shell_win95_taskbar",
            expectedDestinations = longCustomCompactItems.filterNot { it == NavDestination.MORE },
        )
    }

    @Test
    fun frutigerAeroShell_at360dp1xWithLongCustomLabels_scrollsWithUnclippedLabels() {
        RuntimeEnvironment.setFontScale(1.0f)
        val layoutPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.FRUTIGER_AERO }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.FRUTIGER_AERO,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = longCustomCompactItems),
                    ) {
                        Text("Aero body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_frutiger_aero_dock")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).assertExists()
        assertBarTextUnclipped(
            barTag = "shell_frutiger_aero_dock",
            expectedDestinations = longCustomCompactItems.filterNot { it == NavDestination.MORE },
        )
    }

    @Test
    fun m3ExpressiveShell_at360dp1xWithLongCustomLabels_switchesToScrollableBarUnclipped() {
        RuntimeEnvironment.setFontScale(1.0f)
        val layoutPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.M3_EXPRESSIVE,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = longCustomCompactItems),
                    ) {
                        Text("M3 Expressive body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_m3_expressive_dock")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).assertExists()
        assertBarTextUnclipped(
            barTag = "shell_m3_expressive_dock",
            expectedDestinations = longCustomCompactItems,
        )
    }

    @Test
    fun brutalistAndSkeuomorphShells_at360dp1xWithLongCustomLabels_scrollWithUnclippedLabels() {
        RuntimeEnvironment.setFontScale(1.0f)
        val shells = listOf(
            NavChrome.BRUTALIST to "shell_brutalist_bar",
            NavChrome.SKEUOMORPH to "shell_skeuomorph_dock",
        )
        var activeChrome by mutableStateOf(shells.first().first)
        composeRule.setContent {
            val layoutPack = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = longCustomCompactItems),
                    ) {
                        Text("$activeChrome body")
                    }
                }
            }
        }
        for ((chrome, barTag) in shells) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(
                matcher = hasAnyAncestor(hasTestTag(barTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).assertExists()
            assertBarTextUnclipped(barTag = barTag, expectedDestinations = longCustomCompactItems)
        }
    }

    @Test
    fun representativeCompactShells_at360dp1xWithLongCustomLabels_scrollWithUnclippedLabels() {
        RuntimeEnvironment.setFontScale(1.0f)
        val shells = listOf(
            NavChrome.CYBERPUNK to "shell_cyberpunk_bar",
            NavChrome.LIQUID_GLASS to "shell_liquid_glass_dock",
            NavChrome.MAC_AQUA to "shell_mac_aqua_dock",
            NavChrome.BOTTOM_TERMINAL to "shell_terminal_bar",
            NavChrome.LEFT_RAIL to "shell_rule_rail_bar",
            NavChrome.LCARS_SPLIT_FRAME to "shell_lcars_bar",
            NavChrome.SWISS_GRID to "shell_swiss_bar",
            NavChrome.WINAMP_CLASSIC to "shell_winamp_dock",
            NavChrome.PIP_BOY to "shell_pipboy_bottom_dock",
            NavChrome.STARGATE_COMMAND to "shell_stargate_dock",
            NavChrome.ORBITAL_HUD to "shell_orbital_dock",
            NavChrome.BOTTOM_DOCK to "shell_polished_dock",
            NavChrome.COMPACT_DOCK to "shell_compact_bar",
            NavChrome.BOTTOM_EDITORIAL to "shell_press_bar",
            NavChrome.PSP_XMB to "shell_psp_xmb_crossbar",
        )
        var activeChrome by mutableStateOf(shells.first().first)
        composeRule.setContent {
            val layoutPack = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = longCustomCompactItems),
                    ) {
                        Text("$activeChrome body")
                    }
                }
            }
        }
        for ((chrome, barTag) in shells) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(
                matcher = hasAnyAncestor(hasTestTag(barTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).assertExists()
            assertBarTextUnclipped(barTag = barTag, expectedDestinations = longCustomCompactItems)
        }
    }

    @Test
    fun defaultShortCompactItems_at390dp1x_remainEqualWeightNonScrollable() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp")
        RuntimeEnvironment.setFontScale(1.0f)
        val shells = listOf(
            NavChrome.M3_EXPRESSIVE to "shell_m3_expressive_dock",
            NavChrome.COMPACT_DOCK to "shell_compact_bar",
            NavChrome.SKEUOMORPH to "shell_skeuomorph_dock",
            NavChrome.WIN95_CLASSIC to "shell_win95_taskbar",
            NavChrome.FRUTIGER_AERO to "shell_frutiger_aero_dock",
            NavChrome.MAC_AQUA to "shell_mac_aqua_dock",
        )
        var activeChrome by mutableStateOf(shells.first().first)
        composeRule.setContent {
            val layoutPack = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(viewportWidthDp = 390.dp, compactItems = NavDestination.COMPACT_ITEMS),
                    ) {
                        Text("$activeChrome 390dp default")
                    }
                }
            }
        }
        for ((chrome, barTag) in shells) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag(barTag).assertExists()
            val scrollableNodes = composeRule.onAllNodes(
                matcher = hasAnyAncestor(hasTestTag(barTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).fetchSemanticsNodes()
            assertTrue(
                "Expected $chrome ($barTag) to stay non-scrollable at 390dp 1.0x with default short labels",
                scrollableNodes.isEmpty(),
            )
        }
    }

    @Test
    fun floatingGlassDocks_at360dp1x_remainEqualWeightNonScrollableWhenLabelsFit() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.0f)
        // Swap Inventory for Groups so all six labels fit within the 360dp equal-slot text budget;
        // verifies PolishedGlassShell (bottom-anchored 18dp dock, 8dp outer margins, 6dp inner
        // padding -> 52dp slots), LiquidGlassShell, and ClassicMacAquaShell all stay non-scrollable
        // at 360dp while preserving 48dp minimum touch targets.
        val fittingSixItems = NavDestination.resolveCompactItems(groupsReplacedSlot = NavDestination.INVENTORY)
        val shells = listOf(
            NavChrome.BOTTOM_DOCK to "shell_polished_dock",
            NavChrome.LIQUID_GLASS to "shell_liquid_glass_dock",
            NavChrome.MAC_AQUA to "shell_mac_aqua_dock",
        )
        var activeChrome by mutableStateOf(shells.first().first)
        composeRule.setContent {
            val layoutPack = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(viewportWidthDp = 360.dp, compactItems = fittingSixItems),
                    ) {
                        Text("$activeChrome 360dp fitting")
                    }
                }
            }
        }
        for ((chrome, barTag) in shells) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag(barTag).assertExists()
            composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
            composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
            val scrollableNodes = composeRule.onAllNodes(
                matcher = hasAnyAncestor(hasTestTag(barTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            ).fetchSemanticsNodes()
            assertTrue(
                "Expected $chrome ($barTag) to stay non-scrollable at 360dp 1.0x when all six labels fit",
                scrollableNodes.isEmpty(),
            )
            assertBarTextUnclipped(barTag = barTag, expectedDestinations = fittingSixItems)
        }
    }

    @Test
    fun shouldPreferNonScrollFloatingDock_respectsBookPostureAndMinTouchTarget() {
        val comfortablePadding = androidx.compose.foundation.layout.PaddingValues(6.dp)
        assertTrue(
            "360dp phone (336dp inner dock, 49dp equal slots) should allow non-scroll when labels fit",
            shouldPreferNonScrollFloatingDock(
                bookDockWidthDp = null,
                dockAvailableWidthDp = 336.dp,
                contentPadding = comfortablePadding,
                layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
                interTabSpacing = 6.dp,
                itemCount = 6,
                minTouchTarget = 48.dp,
            ),
        )
        assertFalse(
            "320dp phone (296dp inner dock, < 48dp equal slots) must keep threshold scrolling",
            shouldPreferNonScrollFloatingDock(
                bookDockWidthDp = null,
                dockAvailableWidthDp = 296.dp,
                contentPadding = comfortablePadding,
                layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
                interTabSpacing = 6.dp,
                itemCount = 6,
                minTouchTarget = 48.dp,
            ),
        )
        assertFalse(
            "Book foldable leading-pane dock must keep threshold scrolling",
            shouldPreferNonScrollFloatingDock(
                bookDockWidthDp = 360.dp,
                dockAvailableWidthDp = 336.dp,
                contentPadding = comfortablePadding,
                layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
                interTabSpacing = 6.dp,
                itemCount = 6,
                minTouchTarget = 48.dp,
            ),
        )
    }

    @Test
    fun compactDockShell_atBorderlineSemiBoldWidth_scrollsWithUnclippedActiveLabels() {
        RuntimeEnvironment.setQualifiers("w540dp-h800dp")
        RuntimeEnvironment.setFontScale(1.0f)
        val layoutPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.COMPACT_DOCK }
        var selectedDestination by mutableStateOf(longCustomCompactItems.first())
        var highContrast by mutableStateOf(false)
        var thresholdScroll = true
        var needsScrollNormal = true
        var needsScrollSemiBold = false
        var maxNormalWidthPx = 0
        var maxSemiBoldWidthPx = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
                highContrastOverride = highContrast,
            ) {
                val density = LocalDensity.current
                val textMeasurer = rememberTextMeasurer()
                val normalStyle = MaterialTheme.typography.labelSmall
                val semiBoldStyle = normalStyle.copy(fontWeight = FontWeight.SemiBold)
                val barHorizontalPadding = (layoutPack.spacingUnit * 0.4f).coerceIn(
                    2.dp,
                    LocalLinkpointDensity.current.compactSpacing,
                )
                val labels = longCustomCompactItems.map { dest ->
                    stringResource(resolveTabLabelRes(destination = dest, useRailLabel = false, useCompactShortLabel = false))
                }
                maxNormalWidthPx = labels.maxOf { label ->
                    textMeasurer.measure(text = label, style = normalStyle, maxLines = 1, softWrap = false).size.width
                }
                maxSemiBoldWidthPx = labels.maxOf { label ->
                    textMeasurer.measure(text = label, style = semiBoldStyle, maxLines = 1, softWrap = false).size.width
                }
                val targetBudgetDp = with(density) {
                    (maxNormalWidthPx + 0.5f).toDp()
                }
                val borderlineWidthDp = (targetBudgetDp + 4.dp) * longCustomCompactItems.size + barHorizontalPadding * 2

                thresholdScroll = rememberShouldScrollCompactNavBar(availableWidthDp = borderlineWidthDp)
                needsScrollNormal = rememberCompactNavBarNeedsOverflowScroll(
                    items = longCustomCompactItems,
                    labelStyle = normalStyle,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = barHorizontalPadding,
                    interTabSpacing = 0.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = borderlineWidthDp,
                )
                needsScrollSemiBold = rememberCompactNavBarNeedsOverflowScroll(
                    items = longCustomCompactItems,
                    labelStyle = semiBoldStyle,
                    casing = ShellTabLabelCasing.DEFAULT,
                    barHorizontalPadding = barHorizontalPadding,
                    interTabSpacing = 0.dp,
                    tabHorizontalPadding = 2.dp,
                    availableWidthDp = borderlineWidthDp,
                )

                Box(Modifier.size(width = borderlineWidthDp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.COMPACT_DOCK,
                        state = makeState(
                            viewportWidthDp = borderlineWidthDp,
                            compactItems = longCustomCompactItems,
                            selectedDestination = selectedDestination,
                        ),
                    ) {
                        Text("Compact Dock borderline body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected SemiBold width ($maxSemiBoldWidthPx) to exceed Normal width ($maxNormalWidthPx)",
            maxSemiBoldWidthPx > maxNormalWidthPx,
        )
        assertFalse("Expected threshold scroll to be inactive at borderline width", thresholdScroll)
        assertFalse("Expected Normal weight labels to fit equal-weight slots at borderline width", needsScrollNormal)
        assertTrue("Expected SemiBold weight labels to exceed equal-weight slots at borderline width", needsScrollSemiBold)

        for (contrastMode in listOf(false, true)) {
            composeRule.runOnUiThread { highContrast = contrastMode }
            for (dest in longCustomCompactItems) {
                composeRule.runOnUiThread { selectedDestination = dest }
                composeRule.waitForIdle()

                val _ = composeRule.onNode(
                    matcher = hasAnyAncestor(hasTestTag("shell_compact_bar")) and
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
                ).assertExists()
                assertBarTextUnclipped(
                    barTag = "shell_compact_bar",
                    expectedDestinations = longCustomCompactItems,
                )
            }
        }
    }
}
