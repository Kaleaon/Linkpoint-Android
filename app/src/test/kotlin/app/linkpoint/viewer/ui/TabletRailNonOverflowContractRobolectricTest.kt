package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Behavioral Compose Robolectric contract tests verifying that:
 * - All 21 tablet layout shells fit all 12 navigation destinations at `1024x768` with
 *   `scrollState.maxValue == 0` and no overflow chevrons.
 * - All eight previously overflowing shells fit all 12 destinations at `1280x800`.
 * - Overflowing rails on constrained viewports reserve scroll-end clearance padding and expose
 *   localized `contentDescription` labels on the top and bottom chevron controls.
 * - `railItemModifier` scrolls an item into view when a nested child receives focus via
 *   `focusState.hasFocus`.
 * - `AdaptiveM3NavigationRail` accounts for vertical `WindowInsets` when solving `fitRail`.
 * - `LcarsSplitFrameShell` expands to its `132.dp` wide-tablet rail outside 3D World mode while
 *   preserving the `76.dp` contract in World mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletRailNonOverflowContractRobolectricTest {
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

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext()

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        isWide: Boolean = true,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 1024.dp,
        selected: NavDestination = NavDestination.WORLD,
        wideItems: List<NavDestination> = NavDestination.ALL_ITEMS,
        onSelect: (NavDestination) -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testApp().host,
        destinationBadges = mapOf(NavDestination.CHAT to 3),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
        // geometry suites exercise the full 12-destination rail by default, or an explicit pinned slice.
        navLayout = NavigationLayoutProjection(wideItems = wideItems),
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    private fun collectVerticalScrollMaxValues(): List<Float> = composeRule
        .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() }

    private fun expectedTabTag(chrome: NavChrome, dest: NavDestination): String = when {
        chrome == NavChrome.FRUTIGER_AERO && dest == NavDestination.MORE -> "aero_start_orb_button"
        chrome == NavChrome.WIN95_CLASSIC && dest == NavDestination.MORE -> "win95_start_button"
        else -> "nav_tab_${dest.testTagKey}"
    }

    @Test
    fun all21TabletShellsAt1024x768_fitWithoutVerticalRailScrollOverflow() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())

        composeRule.setContent {
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tablet_1024_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val maxScrollValues = collectVerticalScrollMaxValues()
            val overflowingValues = maxScrollValues.filter { it > 0f }
            if (overflowingValues.isNotEmpty()) {
                violations += "$chrome: expected rail scrollState.maxValue == 0 at 1024x768, got $overflowingValues"
            }

            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_top").fetchSemanticsNodes().isNotEmpty()) {
                violations += "$chrome: unexpected adaptive_rail_overflow_top at 1024x768"
            }
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                violations += "$chrome: unexpected adaptive_rail_overflow_bottom at 1024x768"
            }

            for (dest in NavDestination.ALL_ITEMS) {
                val tag = expectedTabTag(chrome, dest)
                val nodes = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes()
                if (nodes.isEmpty()) {
                    violations += "$chrome: missing destination $tag at 1024x768"
                }
            }
        }

        assertTrue(
            "Tablet 1024x768 non-overflow contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun pipBoyTabletRelocatesTelemetryWithoutLosingDestinationsOrLiveStatus() {
        val pack = packFor(NavChrome.PIP_BOY)
        val app = testApp()
        var scale by mutableFloatStateOf(1f)
        var selected by mutableStateOf(NavDestination.WORLD)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, scale)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(pack = pack, selected = selected, onSelect = { selected = it }),
                        ) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }

        val balanceDescription = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "L$", "1,250")
        for (fontScale in listOf(1f, 1.5f)) {
            composeRule.runOnUiThread {
                scale = fontScale
                selected = NavDestination.WORLD
            }
            composeRule.waitForIdle()
            val rail = composeRule.onNodeWithTag("shell_pipboy_rail").getUnclippedBoundsInRoot()
            val scrollRanges = collectVerticalScrollMaxValues()
            assertTrue("Pip-Boy rail must expose a measured zero scroll range at $fontScale: $scrollRanges", scrollRanges.isNotEmpty() && scrollRanges.all { it == 0f })
            composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
            for (dest in NavDestination.ALL_ITEMS) {
                val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed()
                val bounds = tab.getUnclippedBoundsInRoot()
                assertTrue("Pip-Boy ${dest.name} must retain its 48dp target at $fontScale", bounds.height >= 48.dp && bounds.width >= 48.dp)
                assertTrue("Pip-Boy ${dest.name} must fit in rail at $fontScale", bounds.top >= rail.top && bounds.bottom <= rail.bottom)
            }
            val toggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").assertIsDisplayed()
            assertTrue(toggle.getUnclippedBoundsInRoot().height >= 48.dp)
            val _ = toggle.performClick()
            val telemetry = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
            val inTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val _ = composeRule.onNode(inTelemetry and hasContentDescription(balanceDescription)).assertIsDisplayed()
            val _ = toggle.performClick()
            telemetry.assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
            composeRule.runOnIdle { assertEquals(NavDestination.CHAT, selected) }
            val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetry and hasContentDescription(balanceDescription)).assertIsDisplayed()
        }
    }

    @Test
    fun pipBoyRailTelemetryPlacementUsesActualAvailableHeightAndFontScale() {
        assertTrue(shouldRelocatePipBoyRailTelemetry(748.dp, 4.dp, 1.dp, 1f))
        assertTrue(shouldRelocatePipBoyRailTelemetry(748.dp, 4.dp, 1.dp, 1.5f))
        assertTrue(!shouldRelocatePipBoyRailTelemetry(400.dp, 4.dp, 1.dp, 1f))
        assertTrue(!shouldRelocatePipBoyRailTelemetry(1000.dp, 4.dp, 1.dp, 1f))
        assertTrue(!shouldRelocatePipBoyRailTelemetry(700.dp, 4.dp, 1.dp, 1.3f))
        assertTrue(!shouldRelocatePipBoyRailTelemetry(700.dp, 4.dp, 1.dp, 1.5f))
        assertTrue(shouldRelocatePipBoyRailTelemetry(900.dp, 4.dp, 1.dp, 1.3f))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun pipBoyRail_sixToTenPinnedItemsOn720To800dpTabletsFitWithoutOverflow() {
        val pack = packFor(NavChrome.PIP_BOY)
        val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
        var viewportHeight by mutableStateOf(720.dp)
        var pinnedItems by mutableStateOf(NavDestination.ALL_ITEMS.take(8))
        var scale by mutableFloatStateOf(1f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, scale)) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 1280.dp, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(
                                pack = pack,
                                viewportWidthDp = 1280.dp,
                                wideItems = pinnedItems,
                            ),
                        ) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }

        val scenarios = listOf(
            Triple(720.dp, 8, 1.0f),
            Triple(800.dp, 8, 1.0f),
            Triple(800.dp, 10, 1.0f),
            Triple(800.dp, 6, 1.3f),
        )
        for ((heightDp, count, fontScale) in scenarios) {
            val expectedItems = NavDestination.ALL_ITEMS.take(count)
            composeRule.runOnUiThread {
                viewportHeight = heightDp
                pinnedItems = expectedItems
                scale = fontScale
            }
            composeRule.waitForIdle()

            val rail = composeRule.onNodeWithTag("shell_pipboy_rail").getUnclippedBoundsInRoot()
            val scrollRanges = collectVerticalScrollMaxValues()
            val strictOverflowTolerancePx = 4f
            assertTrue(
                "Pip-Boy rail ($heightDp, $count items, ${fontScale}x) must not overflow beyond ${strictOverflowTolerancePx}px: $scrollRanges",
                scrollRanges.isNotEmpty() && scrollRanges.all { it <= strictOverflowTolerancePx },
            )
            composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
            for (dest in expectedItems) {
                val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed()
                val bounds = tab.getUnclippedBoundsInRoot()
                assertTrue(
                    "Pip-Boy ${dest.name} ($heightDp, $count items, ${fontScale}x) must retain 48dp target",
                    bounds.height >= 48.dp && bounds.width >= 48.dp,
                )
                assertTrue(
                    "Pip-Boy ${dest.name} ($heightDp, $count items, ${fontScale}x) must stay within rail bounds",
                    bounds.top >= rail.top && bounds.bottom <= rail.bottom,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun pipBoyRail_largeTypeLandscapeTabletsUndockTelemetryWithoutOverflow() {
        val pack = packFor(NavChrome.PIP_BOY)
        val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
        var viewportWidth by mutableStateOf(1280.dp)
        var viewportHeight by mutableStateOf(720.dp)
        var scale by mutableStateOf(1.5f)
        var pinnedItems by mutableStateOf(NavDestination.PRIMARY_ITEMS)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, scale)) {
                LinkpointTheme(
                    palette = palette,
                    layout = pack,
                    largeTypeEnabled = true,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(
                                pack = pack,
                                viewportWidthDp = viewportWidth,
                                wideItems = pinnedItems,
                            ),
                        ) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }

        data class LandscapeLargeTypeScenario(
            val widthDp: Dp,
            val heightDp: Dp,
            val fontScale: Float,
            val items: List<NavDestination>,
        )
        val scenarios = listOf(
            LandscapeLargeTypeScenario(1280.dp, 720.dp, 1.5f, NavDestination.PRIMARY_ITEMS),
            LandscapeLargeTypeScenario(1024.dp, 768.dp, 1.5f, NavDestination.ALL_ITEMS),
            LandscapeLargeTypeScenario(1280.dp, 800.dp, 1.5f, NavDestination.ALL_ITEMS),
            LandscapeLargeTypeScenario(1280.dp, 720.dp, 2.0f, NavDestination.PRIMARY_ITEMS),
            LandscapeLargeTypeScenario(1024.dp, 768.dp, 2.0f, NavDestination.PRIMARY_ITEMS),
            LandscapeLargeTypeScenario(1280.dp, 800.dp, 2.0f, NavDestination.PRIMARY_ITEMS),
        )
        val strictOverflowTolerancePx = 4f
        for (scenario in scenarios) {
            composeRule.runOnUiThread {
                viewportWidth = scenario.widthDp
                viewportHeight = scenario.heightDp
                scale = scenario.fontScale
                pinnedItems = scenario.items
            }
            composeRule.waitForIdle()

            val rail = composeRule.onNodeWithTag("shell_pipboy_rail").getUnclippedBoundsInRoot()
            val scrollRanges = collectVerticalScrollMaxValues()
            assertTrue(
                "Pip-Boy Large Type rail (${scenario.widthDp}x${scenario.heightDp}, ${scenario.items.size} items, ${scenario.fontScale}x) must not overflow beyond ${strictOverflowTolerancePx}px: $scrollRanges",
                scrollRanges.isNotEmpty() && scrollRanges.all { it <= strictOverflowTolerancePx },
            )
            composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
            for (dest in scenario.items) {
                val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed()
                val bounds = tab.getUnclippedBoundsInRoot()
                assertTrue(
                    "Pip-Boy ${dest.name} (${scenario.widthDp}x${scenario.heightDp}, ${scenario.fontScale}x) must retain 48dp target",
                    bounds.height >= 48.dp && bounds.width >= 48.dp,
                )
                assertTrue(
                    "Pip-Boy ${dest.name} (${scenario.widthDp}x${scenario.heightDp}, ${scenario.fontScale}x) must stay within rail bounds",
                    bounds.top >= rail.top && bounds.bottom <= rail.bottom,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun pipBoyRail_largeTypePortrait768x1024UndocksTelemetryWithoutOverflow() {
        val pack = packFor(NavChrome.PIP_BOY)
        val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
        var scale by mutableStateOf(1.5f)
        var pinnedItems by mutableStateOf(NavDestination.ALL_ITEMS)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, scale)) {
                LinkpointTheme(
                    palette = palette,
                    layout = pack,
                    largeTypeEnabled = true,
                ) {
                    Box(Modifier.size(width = 768.dp, height = 1024.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(
                                pack = pack,
                                viewportWidthDp = 768.dp,
                                wideItems = pinnedItems,
                            ),
                        ) { Box(Modifier.fillMaxSize()) }
                    }
                }
            }
        }

        val scenarios = listOf(
            1.5f to NavDestination.ALL_ITEMS,
            2.0f to NavDestination.ALL_ITEMS,
            2.0f to NavDestination.PRIMARY_ITEMS,
        )
        val strictOverflowTolerancePx = 4f
        for ((fontScale, expectedItems) in scenarios) {
            composeRule.runOnUiThread {
                scale = fontScale
                pinnedItems = expectedItems
            }
            composeRule.waitForIdle()

            val rail = composeRule.onNodeWithTag("shell_pipboy_rail").getUnclippedBoundsInRoot()
            val scrollRanges = collectVerticalScrollMaxValues()
            assertTrue(
                "Pip-Boy Large Type 768x1024 rail (${expectedItems.size} items, ${fontScale}x) must not overflow beyond ${strictOverflowTolerancePx}px: $scrollRanges",
                scrollRanges.isNotEmpty() && scrollRanges.all { it <= strictOverflowTolerancePx },
            )
            composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
            if (expectedItems.size == NavDestination.ALL_ITEMS.size) {
                composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
            }
            for (dest in expectedItems) {
                val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertIsDisplayed()
                val bounds = tab.getUnclippedBoundsInRoot()
                assertTrue(
                    "Pip-Boy ${dest.name} (768x1024, ${expectedItems.size} items, ${fontScale}x) must retain 48dp target",
                    bounds.height >= 48.dp && bounds.width >= 48.dp,
                )
                assertTrue(
                    "Pip-Boy ${dest.name} (768x1024, ${expectedItems.size} items, ${fontScale}x) must stay within rail bounds",
                    bounds.top >= rail.top && bounds.bottom <= rail.bottom,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun eightAffectedTabletShellsAt1280x800_renderAll12DestinationsWithoutOverflow() {
        val affectedChromes = listOf(
            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.SWISS_GRID,
            NavChrome.PSP_XMB,
            NavChrome.FRUTIGER_AERO,
            NavChrome.WIN95_CLASSIC,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.M3_EXPRESSIVE,
        )

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(affectedChromes.first())
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = compactHeight,
                            viewportWidthDp = 1280.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tablet_1280_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in affectedChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                compactHeight = false
            }
            composeRule.waitForIdle()

            val overflowingValues = collectVerticalScrollMaxValues().filter { it > 0f }
            if (overflowingValues.isNotEmpty()) {
                violations += "$chrome (1280x800): expected scrollState.maxValue == 0, got $overflowingValues"
            }
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                violations += "$chrome (1280x800): unexpected bottom overflow chevron"
            }
            for (dest in NavDestination.ALL_ITEMS) {
                val tag = expectedTabTag(chrome, dest)
                if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                    violations += "$chrome (1280x800): missing $tag"
                }
            }
        }

        // Also exercise Win95ClassicShell's fitRail-wired start rail directly.
        composeRule.runOnUiThread {
            activeChrome = NavChrome.WIN95_CLASSIC
            compactHeight = true
        }
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithTag("shell_win95_compact_rail").fetchSemanticsNodes().isEmpty()) {
            violations += "WIN95_CLASSIC rail: missing shell_win95_compact_rail"
        }
        val win95Overflow = collectVerticalScrollMaxValues().filter { it > 0f }
        if (win95Overflow.isNotEmpty()) {
            violations += "WIN95_CLASSIC rail (800dp): expected scrollState.maxValue == 0, got $win95Overflow"
        }

        assertTrue(
            "Eight affected tablet shells 1280x800 violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun overflowingRailOnShortViewport_addsScrollEndClearanceAndLocalizedChevronLabels() {
        val app = testApp()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }

        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val pack = packFor(NavChrome.BOTTOM_DOCK)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedScrollDown = app.getString(R.string.shell_rail_scroll_down)
        val expectedScrollUp = app.getString(R.string.shell_rail_scroll_up)

        val bottomChevronNode = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNode()
        val bottomDescriptions = bottomChevronNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Bottom overflow chevron must expose localized contentDescription '$expectedScrollDown', got $bottomDescriptions",
            bottomDescriptions.contains(expectedScrollDown),
        )

        val railBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertDoesNotExist()
        val firstDest = NavDestination.ALL_ITEMS.first()
        val _ = composeRule.onNodeWithTag("nav_tab_${firstDest.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Clicking first destination at scroll=0 must not be intercepted", firstDest, selected)

        repeat(6) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }

        val topChevronNode = composeRule.onNodeWithTag("adaptive_rail_overflow_top").fetchSemanticsNode()
        val topDescriptions = topChevronNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Top overflow chevron must expose localized contentDescription '$expectedScrollUp', got $topDescriptions",
            topDescriptions.contains(expectedScrollUp),
        )

        val lastDest = NavDestination.ALL_ITEMS.last()
        val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Last rail item bottom (${lastTabBounds.bottom}) must reserve at least ${SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT} clearance above rail bottom (${railBounds.bottom})",
            lastTabBounds.bottom <= railBounds.bottom - SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Clicking last destination must not be intercepted by overflow strip", lastDest, selected)
    }

    @Test
    fun railItemModifier_scrollsItemIntoViewWhenNestedChildReceivesFocus() {
        val targetFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 120.dp, height = 240.dp)) {
                    ScrollableShellRail(
                        modifier = Modifier.fillMaxSize().testTag("nested_focus_rail"),
                        applySystemBarPadding = false,
                        itemCount = 12,
                        baseItemHeight = 48.dp,
                    ) {
                        repeat(12) { index ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .railItemModifier(selected = index == 0)
                                    .testTag("nested_focus_item_$index"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .then(
                                            if (index == 11) {
                                                Modifier.focusRequester(targetFocusRequester)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .focusable()
                                        .testTag("nested_focus_child_$index"),
                                ) {
                                    Text("Item $index")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialScroll = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertEquals(0f, initialScroll, 0.01f)

        composeRule.runOnUiThread {
            targetFocusRequester.requestFocus()
        }
        composeRule.waitForIdle()

        val scrolledValue = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertTrue(
            "Expected nested child focus to scroll rail via focusState.hasFocus, got scroll=$scrolledValue",
            scrolledValue > 0f,
        )
    }

    @Test
    fun adaptiveM3NavigationRail_measuresInsideVerticalWindowInsetsWithoutOverflow() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                Box(Modifier.size(width = 120.dp, height = 768.dp)) {
                    AdaptiveM3NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        windowInsets = WindowInsets(top = 28.dp, bottom = 24.dp),
                        modifier = Modifier.width(104.dp).testTag("inset_m3_rail"),
                    ) {
                        NavDestination.ALL_ITEMS.forEach { dest ->
                            AdaptiveM3NavigationRailItem(
                                selected = dest == NavDestination.WORLD,
                                onClick = {},
                                icon = { Text(dest.name.take(1)) },
                                label = { Text(dest.name) },
                                modifier = Modifier.testTag("nav_tab_${dest.testTagKey}"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val maxScrollValues = collectVerticalScrollMaxValues()
        assertTrue(
            "AdaptiveM3NavigationRail with 52dp vertical insets at 768dp must fit with maxValue == 0, got $maxScrollValues",
            maxScrollValues.all { it == 0f },
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
    }

    @Test
    fun lcarsWideTabletRail_expandsTo132dpOutsideWorldModeAndPreserves76dpInWorldMode() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val lcarsPack = packFor(NavChrome.LCARS_SPLIT_FRAME)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            pack = lcarsPack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val worldRailWidth = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot().width
        assertTrue(
            "LCARS rail in 3D World mode ($worldRailWidth) must preserve 76.dp slim contract",
            worldRailWidth in 74.dp..78.dp,
        )
        assertTrue(
            "LCARS rail in World mode must not overflow at 1024x768",
            collectVerticalScrollMaxValues().all { it == 0f },
        )

        composeRule.runOnUiThread {
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val chatRailWidth = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot().width
        assertTrue(
            "LCARS rail outside World mode on 1024dp tablet ($chatRailWidth) must expand to 132.dp",
            chatRailWidth in 130.dp..134.dp,
        )
        // Outside World mode, LCARS hosts inline CHAT sub-views alongside all 12 primary destinations
        // with 48.dp touch-target floors, so at 1024x768 the rail intentionally scrolls rather than
        // compressing targets below 48.dp.
        val chatTabHeight = composeRule.onNodeWithTag("nav_tab_chat").getUnclippedBoundsInRoot().height
        assertTrue(
            "LCARS Chat rail item height ($chatTabHeight) must preserve >= 48.dp touch target",
            chatTabHeight >= 47.5.dp,
        )
        val chatSubViewHeight = composeRule.onNodeWithTag("lcars_subview_chat_local").getUnclippedBoundsInRoot().height
        assertTrue(
            "LCARS inline Chat sub-view height ($chatSubViewHeight) must preserve >= 48.dp touch target",
            chatSubViewHeight >= 47.5.dp,
        )
        val chatMaxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f
        if (chatMaxScrollPx > 2f) {
            val chatFitMetrics = composeRule
                .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .first()
                .config[ShellRailFitMetricsKey]
            assertTrue(
                "LCARS rail in Chat mode with inline sub-views must set requiresScroll=true when scrolling (maxScroll=${chatMaxScrollPx}px)",
                chatFitMetrics.requiresScroll,
            )
            val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
        }
    }

    @Test
    fun polishedGlassShell_compactLandscape430dp_budgetsMergedHeaderAndHandlesOverflow() {
        val app = testApp()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }

        val pack = packFor(NavChrome.BOTTOM_DOCK)
        val packGeometry = LpLayoutModel.geometryFor(pack.key)
        val railBaseGap = (packGeometry.panelGapDp.dp * 0.5f).coerceIn(0.dp, 6.dp)
        val chromeRuleWidth = resolveShellRuleWidth(pack.borderWidth)
        val verticalPadding = (pack.spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2

        val unmergedBudget = resolveCompactDockRailChromeBudget(
            baseGap = railBaseGap,
            mergeHeaderIntoRail = false,
            dividerThickness = chromeRuleWidth,
        )
        assertEquals(0.dp, unmergedBudget.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, unmergedBudget.minHeaderHeight)
        assertEquals(0.dp, unmergedBudget.extraFixedHeight)

        val mergedBudget = resolveCompactDockRailChromeBudget(
            baseGap = railBaseGap,
            mergeHeaderIntoRail = true,
            dividerThickness = chromeRuleWidth,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, mergedBudget.baseHeaderHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, mergedBudget.minHeaderHeight)
        assertEquals(chromeRuleWidth + railBaseGap, mergedBudget.extraFixedHeight)

        val availableHeight = 430.dp - verticalPadding
        val unmergedMetrics = computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 64.dp,
            baseHeaderHeight = unmergedBudget.baseHeaderHeight,
            baseGap = railBaseGap,
            minHeaderHeight = unmergedBudget.minHeaderHeight,
            extraFixedHeight = unmergedBudget.extraFixedHeight,
        )
        val mergedMetrics = computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 64.dp,
            baseHeaderHeight = mergedBudget.baseHeaderHeight,
            baseGap = railBaseGap,
            minHeaderHeight = mergedBudget.minHeaderHeight,
            extraFixedHeight = mergedBudget.extraFixedHeight,
        )
        assertTrue(
            "PolishedGlassShell 430dp landscape rail with merged header must require scroll",
            mergedMetrics.requiresScroll,
        )
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, mergedMetrics.headerHeight)
        assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, mergedMetrics.itemHeight)
        assertTrue(
            "Merged rail total height (${mergedMetrics.totalHeight}) must exceed unmerged height (${unmergedMetrics.totalHeight}) by at least the 48dp header and divider budget",
            mergedMetrics.totalHeight >= unmergedMetrics.totalHeight + SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + chromeRuleWidth,
        )

        var selected by mutableStateOf(NavDestination.WORLD)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 430.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 1024.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertExists()
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
        assertTrue(
            "PolishedGlassShell 430dp compact landscape rail must have positive vertical scroll range",
            collectVerticalScrollMaxValues().any { it > 0f },
        )

        val railBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        repeat(8) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertExists()

        val lastDest = NavDestination.ALL_ITEMS.last()
        val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Last rail item bottom (${lastTabBounds.bottom}) must clear bottom overflow control (${railBounds.bottom - SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT})",
            lastTabBounds.bottom <= railBounds.bottom - SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT + 0.5.dp,
        )
        val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Last destination must remain selectable after scrolling merged compact rail", lastDest, selected)
    }

    @Test
    fun adaptiveM3NavigationRailItem_expandsBeyond108dpAtLargeFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                    Box(Modifier.size(width = 148.dp, height = 768.dp)) {
                        AdaptiveM3NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                            baseWidth = 104.dp,
                            modifier = Modifier.testTag("scaled_m3_rail"),
                        ) {
                            NavDestination.ALL_ITEMS.forEach { dest ->
                                AdaptiveM3NavigationRailItem(
                                    selected = dest == NavDestination.TRANSACTIONS,
                                    onClick = {},
                                    icon = { Text(dest.name.take(1)) },
                                    label = { Text(dest.name, maxLines = 1) },
                                    modifier = Modifier.testTag("nav_tab_${dest.testTagKey}"),
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val transactionsBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.TRANSACTIONS.testTagKey}")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Compressed AdaptiveM3NavigationRailItem at 1.5x font scale must expand beyond former 108dp cap, got ${transactionsBounds.width}",
            transactionsBounds.width > 108.dp,
        )
    }

    @Test
    fun m3ExpressiveShell_compactHeight560dp_budgetsMergedHeaderAndHandlesScroll() {
        val app = testApp()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }

        val pack = packFor(NavChrome.M3_EXPRESSIVE)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 560.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.M3_EXPRESSIVE,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_m3_expressive_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertExists()
        assertTrue(
            "M3ExpressiveShell at 560dp with merged header must report positive scroll range",
            collectVerticalScrollMaxValues().any { it > 0f },
        )
    }

    @Test
    fun frutigerAeroShell_1024x600_preserves48dpStartOrbWithoutSilentOverflow() {
        val app = testApp()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }

        val pack = packFor(NavChrome.FRUTIGER_AERO)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 600.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.FRUTIGER_AERO,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val orbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()
        assertTrue(
            "FrutigerAeroStartOrb must remain at least 48dp tall at 1024x600, got ${orbBounds.height}",
            orbBounds.height >= 48.dp,
        )
    }

    @Test
    fun m3ExpressiveShell_preservesAdaptiveRailWidthUnder48dpStartCutout() {
        val app = testApp()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }

        val pack = packFor(NavChrome.M3_EXPRESSIVE)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.M3_EXPRESSIVE,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val baselineRailBounds = composeRule.onNodeWithTag("shell_m3_expressive_rail").getUnclippedBoundsInRoot()
        val baselineTabBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            .getUnclippedBoundsInRoot()

        val density = hostView.resources.displayMetrics.density
        val startCutoutDp = 48f
        composeRule.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of((startCutoutDp * density).toInt(), 0, 0, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        val cutoutRailBounds = composeRule.onNodeWithTag("shell_m3_expressive_rail").getUnclippedBoundsInRoot()
        val cutoutTabBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            .getUnclippedBoundsInRoot()

        assertTrue(
            "M3 rail surface must remain anchored to the start edge behind cutout, got left=${cutoutRailBounds.left}",
            cutoutRailBounds.left.value <= 0.5f,
        )
        assertEquals(
            "M3 rail outer surface width must expand by the 48dp start cutout instead of shrinking inner content",
            baselineRailBounds.width.value + startCutoutDp,
            cutoutRailBounds.width.value,
            1.5f,
        )
        assertTrue(
            "M3 rail tab must clear the 48dp start cutout, got left=${cutoutTabBounds.left}",
            cutoutTabBounds.left.value >= startCutoutDp - 0.5f,
        )
        assertTrue(
            "M3 rail tab width under 48dp start cutout (${cutoutTabBounds.width}) must match zero-cutout width (${baselineTabBounds.width})",
            abs(cutoutTabBounds.width.value - baselineTabBounds.width.value) <= 1.5f,
        )
        for (dest in NavDestination.ALL_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.name} width (${bounds.width}) must be >= 48.dp under 48dp start cutout",
                bounds.width.value >= 47.5f,
            )
            assertTrue(
                "Tab ${dest.name} height (${bounds.height}) must be >= 48.dp under 48dp start cutout",
                bounds.height.value >= 47.5f,
            )
        }
    }

    @Test
    fun adaptiveM3NavigationRail_topOverflowDoesNotOverlapVisibleTabsAndExposesFitMetrics() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                Box(Modifier.size(width = 160.dp, height = 420.dp)) {
                    AdaptiveM3NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        baseWidth = 104.dp,
                        modifier = Modifier.testTag("overflow_m3_rail"),
                    ) {
                        NavDestination.ALL_ITEMS.forEach { dest ->
                            AdaptiveM3NavigationRailItem(
                                selected = dest == NavDestination.WORLD,
                                onClick = {},
                                icon = { Text(dest.name.take(1)) },
                                label = { Text(dest.name) },
                                modifier = Modifier.testTag("nav_tab_${dest.testTagKey}"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val fitMetricNodes = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue(
            "AdaptiveM3NavigationRail must expose shellRailFitMetrics in the semantics tree",
            fitMetricNodes.isNotEmpty(),
        )
        val solvedMetrics = fitMetricNodes.first().config[ShellRailFitMetricsKey]
        assertTrue(
            "Constrained 420dp AdaptiveM3NavigationRail must report requiresScroll = true",
            solvedMetrics.requiresScroll,
        )

        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
        repeat(3) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }

        val topOverflowNode = composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertExists().fetchSemanticsNode()
        val topOverflowBoundsDp = composeRule.onNodeWithTag("adaptive_rail_overflow_top").getUnclippedBoundsInRoot()
        assertTrue(
            "Top overflow control height (${topOverflowBoundsDp.height}) must be >= 48.dp",
            topOverflowBoundsDp.height.value >= 47.5f,
        )

        val topOverflowBottomPx = topOverflowNode.boundsInRoot.bottom
        var checkedVisibleTabs = 0
        for (dest in NavDestination.ALL_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val clippedBounds = tabNode.boundsInRoot
            if (clippedBounds.height > 1f) {
                checkedVisibleTabs++
                assertTrue(
                    "Visible tab ${dest.name} clipped top (${clippedBounds.top}px) must not overlap top overflow control bottom (${topOverflowBottomPx}px)",
                    clippedBounds.top >= topOverflowBottomPx - 1f,
                )
            }
        }
        assertTrue("Expected at least one visible rail tab after scrolling", checkedVisibleTabs > 0)
    }

    private fun clearSystemBarInsets(hostView: View) {
        composeRule.runOnIdle {
            val cleared = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.NONE)
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, cleared)
        }
        composeRule.waitForIdle()
    }

    private fun dispatchSystemBarInsets(hostView: View, topDp: Float = 24f, bottomDp: Float = 24f) {
        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(0, (topDp * density).toInt(), 0, 0),
                )
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, (bottomDp * density).toInt()),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun all21TabletShellsAt1024x768WithRealisticSystemBarInsetsAndNonWorldDestinations_fitWithoutSilentOverflow() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val nonWorldDestinations = listOf(
            NavDestination.CHAT,
            NavDestination.RADAR,
            NavDestination.PARCEL,
        )

        var activeChrome by mutableStateOf(allChromes.first())
        var activeDestination by mutableStateOf(nonWorldDestinations.first())
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            selected = activeDestination,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tablet_1024_insets_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        val strictOverflowTolerancePx = 4f
        val violations = mutableListOf<String>()
        try {
            for (dest in nonWorldDestinations) {
                for (chrome in allChromes) {
                    composeRule.runOnUiThread {
                        activeDestination = dest
                        activeChrome = chrome
                    }
                    composeRule.waitForIdle()

                    val maxScrollValues = collectVerticalScrollMaxValues()
                    val maxScrollPx = maxScrollValues.maxOrNull() ?: 0f
                    val fitMetricNodes = composeRule
                        .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                    val requiresScroll = fitMetricNodes.any { it.config[ShellRailFitMetricsKey].requiresScroll }
                    if (maxScrollPx > 2f && !requiresScroll) {
                        violations += "$chrome ($dest, 1024x768, 48dp insets): silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                    }
                    if (maxScrollPx > strictOverflowTolerancePx) {
                        val hasBottomChevron = composeRule
                            .onAllNodesWithTag("adaptive_rail_overflow_bottom")
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                        if (!hasBottomChevron) {
                            violations += "$chrome ($dest, 1024x768, 48dp insets): rail overflowed (${maxScrollPx}px > ${strictOverflowTolerancePx}px) without adaptive_rail_overflow_bottom control"
                        }
                    }

                    for (item in NavDestination.ALL_ITEMS) {
                        val tag = expectedTabTag(chrome, item)
                        if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome ($dest, 1024x768, 48dp insets): missing destination $tag"
                        }
                    }
                }
            }
        } finally {
            clearSystemBarInsets(hostView)
        }

        assertTrue(
            "Tablet 1024x768 with 48dp system bar insets and non-World destinations violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21TabletShellsAt1024x640ShortLandscapeWithSystemBarInsets_preserveAll12DestinationsAndOverflowControls() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var activeDestination by mutableStateOf(NavDestination.WORLD)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 640.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            selected = activeDestination,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("tablet_1024x640_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        val strictOverflowTolerancePx = 4f
        val violations = mutableListOf<String>()
        try {
            for (dest in listOf(NavDestination.WORLD, NavDestination.CHAT)) {
                for (chrome in allChromes) {
                    composeRule.runOnUiThread {
                        activeDestination = dest
                        activeChrome = chrome
                    }
                    composeRule.waitForIdle()

                    val maxScrollValues = collectVerticalScrollMaxValues()
                    val maxScrollPx = maxScrollValues.maxOrNull() ?: 0f
                    val fitMetricNodes = composeRule
                        .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                    val requiresScroll = fitMetricNodes.any { it.config[ShellRailFitMetricsKey].requiresScroll }
                    if (maxScrollPx > 2f && !requiresScroll) {
                        violations += "$chrome ($dest, 1024x640, 48dp insets): silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                    }
                    if (maxScrollPx > strictOverflowTolerancePx) {
                        val hasBottomChevron = composeRule
                            .onAllNodesWithTag("adaptive_rail_overflow_bottom")
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                        if (!hasBottomChevron) {
                            violations += "$chrome ($dest, 1024x640, 48dp insets): rail overflowed (${maxScrollPx}px > ${strictOverflowTolerancePx}px) without adaptive_rail_overflow_bottom control"
                        }
                    }

                    for (item in NavDestination.ALL_ITEMS) {
                        val tag = expectedTabTag(chrome, item)
                        if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome ($dest, 1024x640, 48dp insets): missing destination $tag"
                        }
                    }
                }
            }
        } finally {
            clearSystemBarInsets(hostView)
        }

        assertTrue(
            "Tablet 1024x640 short landscape with 48dp system bar insets violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21TabletShellsAt1024x768And1280x800With48dpInsetsAnd13xFontScale_haveZeroSilentClipping() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var viewportWidth by mutableStateOf(1024.dp)
        var viewportHeight by mutableStateOf(768.dp)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = false,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("tablet_scaled_content"))
                        }
                    }
                }
            }
        }
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        val violations = mutableListOf<String>()
        val viewports = listOf(1024.dp to 768.dp, 1280.dp to 800.dp)

        for ((width, height) in viewports) {
            for (chrome in allChromes) {
                composeRule.runOnUiThread {
                    viewportWidth = width
                    viewportHeight = height
                    activeChrome = chrome
                }
                composeRule.waitForIdle()

                for (dest in NavDestination.ALL_ITEMS) {
                    val tag = expectedTabTag(chrome, dest)
                    if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                        violations += "$chrome (${width}x$height @ 1.3x + 48dp insets): missing $tag"
                    }
                }

                val maxScrollValues = collectVerticalScrollMaxValues()
                val maxScrollPx = maxScrollValues.maxOrNull() ?: 0f
                val fitMetricNodes = composeRule
                    .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                val requiresScroll = fitMetricNodes.any { it.config[ShellRailFitMetricsKey].requiresScroll }

                if (maxScrollPx > 2f && !requiresScroll) {
                    violations += "$chrome (${width}x$height @ 1.3x + 48dp insets): silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                }
                if (requiresScroll && maxScrollPx > 4f) {
                    val hasBottomChevron = composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()
                    if (!hasBottomChevron) {
                        violations += "$chrome (${width}x$height @ 1.3x + 48dp insets): requiresScroll=true with maxScroll=${maxScrollPx}px but missing bottom overflow chevron"
                    }
                }
            }
        }

        assertTrue(
            "Tablet 1.3x + 48dp insets silent-clipping violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun constrained1024x640And15xFontScaleWith48dpInsets_enablesScrollAndOverflowChevronsWithClearance() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered at 1.5x font scale", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var viewportHeight by mutableStateOf(640.dp)
        var selected by mutableStateOf(NavDestination.WORLD)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 1024.dp, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = false,
                                viewportWidthDp = 1024.dp,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        val strictOverflowTolerancePx = 4f
        val violations = mutableListOf<String>()
        try {
            for (height in listOf(768.dp, 640.dp)) {
                for (chrome in allChromes) {
                    composeRule.runOnUiThread {
                        viewportHeight = height
                        activeChrome = chrome
                        selected = NavDestination.WORLD
                    }
                    composeRule.waitForIdle()

                    for (dest in NavDestination.ALL_ITEMS) {
                        val tag = expectedTabTag(chrome, dest)
                        if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome (1024x$height @ 1.5x + 48dp insets): missing destination $tag"
                        }
                    }

                    val fitMetricNodes = composeRule
                        .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                    val requiresScroll = fitMetricNodes.any { it.config[ShellRailFitMetricsKey].requiresScroll }
                    val maxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f

                    if (maxScrollPx > 2f && !requiresScroll) {
                        violations += "$chrome (1024x$height @ 1.5x + 48dp insets): silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                    }
                    if (maxScrollPx > strictOverflowTolerancePx) {
                        if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome (1024x$height @ 1.5x + 48dp insets): missing bottom overflow chevron (maxScroll=${maxScrollPx}px)"
                        } else if (height == 640.dp) {
                            repeat(6) {
                                if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                                    val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                                    composeRule.waitForIdle()
                                }
                            }
                            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_top").fetchSemanticsNodes().isEmpty()) {
                                violations += "$chrome (1024x640 @ 1.5x + 48dp insets): missing top overflow chevron after scrolling"
                            }
                        }
                    }
                }
            }
        } finally {
            clearSystemBarInsets(hostView)
        }

        assertTrue(
            "All 21 shells @ 1.5x + 48dp insets overflow contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21TabletShellsAt20xFontScaleWith48dpInsets_preserveAll12DestinationsAndOverflowControls() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered at 2.0x font scale", 21, allChromes.size)

        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var viewportHeight by mutableStateOf(768.dp)
        var selected by mutableStateOf(NavDestination.WORLD)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 1024.dp, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = false,
                                viewportWidthDp = 1024.dp,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("tablet_20x_scaled_content"))
                        }
                    }
                }
            }
        }
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        val strictOverflowTolerancePx = 4f
        val violations = mutableListOf<String>()
        try {
            for (height in listOf(768.dp, 640.dp)) {
                for (chrome in allChromes) {
                    composeRule.runOnUiThread {
                        viewportHeight = height
                        activeChrome = chrome
                        selected = NavDestination.WORLD
                    }
                    composeRule.waitForIdle()

                    for (dest in NavDestination.ALL_ITEMS) {
                        val tag = expectedTabTag(chrome, dest)
                        if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome (1024x$height @ 2.0x + 48dp insets): missing destination $tag"
                        }
                    }

                    val fitMetricNodes = composeRule
                        .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                    val requiresScroll = fitMetricNodes.any { it.config[ShellRailFitMetricsKey].requiresScroll }
                    val maxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f

                    if (maxScrollPx > 2f && !requiresScroll) {
                        violations += "$chrome (1024x$height @ 2.0x + 48dp insets): silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                    }
                    if (maxScrollPx > strictOverflowTolerancePx) {
                        val hasBottomChevron = composeRule
                            .onAllNodesWithTag("adaptive_rail_overflow_bottom")
                            .fetchSemanticsNodes()
                            .isNotEmpty()
                        if (!hasBottomChevron) {
                            violations += "$chrome (1024x$height @ 2.0x + 48dp insets): rail overflowed (${maxScrollPx}px > ${strictOverflowTolerancePx}px) without adaptive_rail_overflow_bottom control"
                        }
                    }
                }
            }
        } finally {
            clearSystemBarInsets(hostView)
        }

        assertTrue(
            "All 21 shells @ 2.0x + 48dp insets overflow contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun pipBoyWideTablet1280x800With48dpInsets_undocksTelemetryAndUsesFullWidthStackedLabels() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val pipBoyPack = packFor(NavChrome.PIP_BOY)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pipBoyPack) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.PIP_BOY,
                        state = makeState(
                            pack = pipBoyPack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1280.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        // Telemetry undocks cleanly to the top strip so the start rail does not overflow.
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertExists()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
        assertTrue(
            "PipBoy start rail at 1280x800 with 48dp insets must not overflow once telemetry undocks",
            collectVerticalScrollMaxValues().all { it == 0f },
        )

        // Stacked icon-over-label tabs give every rail label > 48dp width.
        for (dest in NavDestination.ALL_ITEMS) {
            val labelBounds = composeRule
                .onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "PipBoy rail label for ${dest.name} (${labelBounds.width}) must measure wider than 48.dp",
                labelBounds.width > 48.dp,
            )
        }
    }

    @Test
    fun adaptiveM3NavigationRail_allocatesExactTopSpacerAtPass0AndReclaimsAtPassGreaterThan0() {
        var railHeight by mutableStateOf(740.dp)
        val topSpacer = 10.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                Box(Modifier.size(width = 120.dp, height = railHeight)) {
                    AdaptiveM3NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        topSpacerHeight = topSpacer,
                        baseGap = 4.dp,
                        baseItemHeight = 52.dp,
                        modifier = Modifier.width(104.dp).testTag("spacer_m3_rail"),
                    ) {
                        NavDestination.ALL_ITEMS.forEach { dest ->
                            AdaptiveM3NavigationRailItem(
                                selected = dest == NavDestination.WORLD,
                                onClick = {},
                                icon = { Text(dest.name.take(1)) },
                                label = { Text(dest.name, maxLines = if (fitMetrics.compressionPass > 0) 1 else 2) },
                                modifier = Modifier.testTag("nav_tab_${dest.testTagKey}"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At 740dp, compressionPass == 0: first item top equals NavigationRail built-in 4dp vertical padding + exact topSpacerHeight (10dp), not + baseGap (14dp).
        val pass0Metrics = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[ShellRailFitMetricsKey]
        assertEquals(0, pass0Metrics.compressionPass)
        val railBoundsPass0 = composeRule.onNodeWithTag("spacer_m3_rail").getUnclippedBoundsInRoot()
        val firstTabPass0 = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS.first().testTagKey}").getUnclippedBoundsInRoot()
        val topOffsetPass0 = firstTabPass0.top - railBoundsPass0.top

        // At 640dp, compressionPass > 0: topSpacerHeight is reclaimed completely.
        composeRule.runOnUiThread {
            railHeight = 640.dp
        }
        composeRule.waitForIdle()

        val compressedMetrics = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[ShellRailFitMetricsKey]
        assertTrue("Expected compressionPass > 0 at 640dp", compressedMetrics.compressionPass > 0)
        val railBoundsCompressed = composeRule.onNodeWithTag("spacer_m3_rail").getUnclippedBoundsInRoot()
        val firstTabCompressed = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS.first().testTagKey}").getUnclippedBoundsInRoot()
        val topOffsetCompressed = firstTabCompressed.top - railBoundsCompressed.top
        assertEquals(
            "At compressionPass == 0, AdaptiveM3NavigationRail must allocate exact topSpacerHeight delta without an extra spacedBy gap",
            topSpacer.value,
            (topOffsetPass0 - topOffsetCompressed).value,
            1.0f,
        )
        assertEquals(
            "At compressionPass > 0, AdaptiveM3NavigationRail must reclaim topSpacerHeight down to NavigationRail base padding (4dp)",
            4f,
            topOffsetCompressed.value,
            1.0f,
        )
    }

    @Test
    fun lcarsSplitFrameShell_withInlineSubViewsUnder48dpInsets_scrollsCleanlyWithoutClippingBottomDestination() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val lcarsPack = packFor(NavChrome.LCARS_SPLIT_FRAME)
        var selected by mutableStateOf(NavDestination.INVENTORY)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            pack = lcarsPack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1280.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        dispatchSystemBarInsets(hostView, topDp = 24f, bottomDp = 24f)

        // Confirm 2+ inline sub-views rendered for INVENTORY.
        val subViewEntries = host.subViews.entriesFor("INVENTORY")
        assertTrue("Expected INVENTORY to expose >= 2 inline sub-views", subViewEntries.size >= 2)
        val _ = composeRule.onNodeWithTag("lcars_subview_group_inventory").assertExists()

        val fitMetrics = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[ShellRailFitMetricsKey]
        val maxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f

        if (maxScrollPx > 2f) {
            assertTrue(
                "LCARS rail with ${subViewEntries.size} inline sub-views under 48dp insets must set requiresScroll=true when scrolling (maxScroll=${maxScrollPx}px)",
                fitMetrics.requiresScroll,
            )
            val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
            repeat(6) {
                if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                    val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                    composeRule.waitForIdle()
                }
            }
            val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertExists()
            val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
            val lastDest = NavDestination.ALL_ITEMS.last()
            val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "LCARS bottom destination (${lastTabBounds.bottom}) must not be clipped below rail bottom (${railBounds.bottom})",
                lastTabBounds.bottom <= railBounds.bottom - SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT + 0.5.dp,
            )
            val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performClick()
            composeRule.waitForIdle()
            assertEquals("Bottom LCARS destination must remain selectable", lastDest, selected)
        } else {
            val railBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
            val lastDest = NavDestination.ALL_ITEMS.last()
            val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "LCARS bottom destination (${lastTabBounds.bottom}) must fit inside rail bottom (${railBounds.bottom})",
                lastTabBounds.bottom <= railBounds.bottom + 0.5.dp,
            )
        }
    }

    @Test
    fun cyberpunkAndRuleAndRail_compressedItemsDoNotClipLabelsAcrossFontScales10To20() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val targetChromes = listOf(NavChrome.CYBERPUNK, NavChrome.LEFT_RAIL)
        val fontScales = listOf(1.0f, 1.3f, 1.5f, 2.0f)

        var activeChrome by mutableStateOf(targetChromes.first())
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = false,
                                viewportWidthDp = 1024.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = mutableListOf<String>()
        for (chrome in targetChromes) {
            for (scale in fontScales) {
                composeRule.runOnUiThread {
                    activeChrome = chrome
                    activeFontScale = scale
                }
                composeRule.waitForIdle()

                val fitMetrics = composeRule
                    .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .first()
                    .config[ShellRailFitMetricsKey]
                val maxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f

                if (maxScrollPx > 2f && !fitMetrics.requiresScroll) {
                    violations += "$chrome @ ${scale}x: silent vertical overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                }

                for (dest in NavDestination.ALL_ITEMS) {
                    val tabBounds = composeRule
                        .onNodeWithTag("nav_tab_${dest.testTagKey}")
                        .getUnclippedBoundsInRoot()
                    if (tabBounds.height < 47.5.dp) {
                        violations += "$chrome @ ${scale}x (${dest.name}): tab height ${tabBounds.height} < 48.dp"
                    }
                    val labelTag = "nav_tab_label_${dest.testTagKey}"
                    val labelNodes = composeRule
                        .onAllNodesWithTag(labelTag, useUnmergedTree = true)
                        .fetchSemanticsNodes()
                    if (labelNodes.isNotEmpty() && !fitMetrics.requiresScroll) {
                        val labelBounds = composeRule
                            .onNodeWithTag(labelTag, useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        if (labelBounds.bottom > tabBounds.bottom + 1.dp || labelBounds.top < tabBounds.top - 1.dp) {
                            violations += "$chrome @ ${scale}x (${dest.name}): label bounds [$labelBounds] clipped outside tab [$tabBounds]"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Cyberpunk/RuleAndRail font-scale 1.0x-2.0x rail contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun stargateAndWinamp_enlargedFontScalesBudgetHeadersWithoutSilentOverflowOrClipping() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val targetChromes = listOf(NavChrome.STARGATE_COMMAND, NavChrome.WINAMP_CLASSIC)
        val fontScales = listOf(1.0f, 1.3f, 1.5f, 2.0f)

        var activeChrome by mutableStateOf(targetChromes.first())
        var activeFontScale by mutableFloatStateOf(1.0f)
        var compactHeight by mutableStateOf(false)
        var viewportHeight by mutableStateOf(768.dp)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 1024.dp, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = compactHeight,
                                viewportWidthDp = 1024.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = mutableListOf<String>()
        val lastDest = NavDestination.ALL_ITEMS.last()
        for (chrome in targetChromes) {
            val railTag = if (chrome == NavChrome.STARGATE_COMMAND) "shell_stargate_rail" else "shell_winamp_rail"
            for ((height, compact) in listOf(768.dp to false, 560.dp to true)) {
                for (scale in fontScales) {
                    composeRule.runOnUiThread {
                        activeChrome = chrome
                        viewportHeight = height
                        compactHeight = compact
                        activeFontScale = scale
                    }
                    composeRule.waitForIdle()

                    val fitMetrics = composeRule
                        .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .first()
                        .config[ShellRailFitMetricsKey]
                    val maxScrollPx = collectVerticalScrollMaxValues().maxOrNull() ?: 0f

                    if (maxScrollPx > 2f && !fitMetrics.requiresScroll) {
                        violations += "$chrome ($height, compact=$compact @ ${scale}x): silent overflow (maxScroll=${maxScrollPx}px while requiresScroll=false)"
                    }

                    if (!fitMetrics.requiresScroll) {
                        val railBounds = composeRule.onNodeWithTag(railTag).getUnclippedBoundsInRoot()
                        val lastTabBounds = composeRule
                            .onNodeWithTag("nav_tab_${lastDest.testTagKey}")
                            .getUnclippedBoundsInRoot()
                        if (lastTabBounds.bottom > railBounds.bottom + 1.dp) {
                            violations += "$chrome ($height, compact=$compact @ ${scale}x): bottom destination clipped (${lastTabBounds.bottom} > ${railBounds.bottom})"
                        }
                    } else if (maxScrollPx > 4f) {
                        if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isEmpty()) {
                            violations += "$chrome ($height, compact=$compact @ ${scale}x): requiresScroll=true with maxScroll=${maxScrollPx}px but missing bottom overflow chevron"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Stargate/Winamp font-scale 1.0x-2.0x header budget violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun adaptiveM3NavigationRail_preservesMergedHeaderAtTopOnInitialCompositionAndScrollsOnSelectionChange() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val m3Pack = packFor(NavChrome.M3_EXPRESSIVE)
        val initialSelected = NavDestination.ALL_ITEMS[NavDestination.ALL_ITEMS.size - 2]
        var selected by mutableStateOf(initialSelected)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = m3Pack) {
                Box(Modifier.size(width = 1024.dp, height = 430.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.M3_EXPRESSIVE,
                        state = makeState(
                            pack = m3Pack,
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 1024.dp,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialScroll = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertEquals(
            "AdaptiveM3NavigationRail must stay at scroll=0 on initial composition so the merged header stays visible",
            0f,
            initialScroll,
            0.5f,
        )

        val railBounds = composeRule.onNodeWithTag("shell_m3_expressive_rail").getUnclippedBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header top (${headerBounds.top}) must remain inside rail top (${railBounds.top}) on initial composition",
            headerBounds.top >= railBounds.top - 1.dp,
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertDoesNotExist()

        // Selecting a different off-screen destination later must scroll it into view.
        composeRule.runOnUiThread {
            selected = NavDestination.MORE
        }
        composeRule.waitForIdle()

        val scrolledAfterSelection = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertTrue(
            "AdaptiveM3NavigationRail must scroll newly selected off-screen tab into view on subsequent selection change, got scroll=$scrolledAfterSelection",
            scrolledAfterSelection > 0f,
        )
    }
}
