package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellOverlayComposeRobolectricPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = compactItems,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = subscreenHeader,
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun scrollableContentClearsFloatingDockWhenNavBottomIsNonZero() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var hostView: View
        lateinit var listState: LazyListState

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        listState = rememberLazyListState()
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = insets.calculateBottomPadding()),
                        ) {
                            items(25) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("polished_nav_list_item_$idx"),
                                ) {
                                    Text("Item $idx")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            listState.requestScrollToItem(24)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("polished_nav_list_item_24").getUnclippedBoundsInRoot()
        assertTrue(
            "Last list item bottom (${lastItemBounds.bottom}) must clear floating dock top (${dockBounds.top}) with navBottom=48dp",
            lastItemBounds.bottom.value <= dockBounds.top.value + 1.5f,
        )
    }

    @Test
    fun wideAndCompactHeightStartRailConsumeStartCutoutWhilePreservingEndCutoutAndNavBottom() {
        lateinit var hostView: View
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val viewportWidth = if (isWide) 800.dp else 640.dp
            val viewportHeight = if (isCompactHeight) 360.dp else 600.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("polished_wide_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("polished_wide_content_body"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .testTag("polished_wide_safe_probe"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val cutoutLeftDp = 32f
        val cutoutRightDp = 20f
        val navBottomDp = 48f

        // Measure baseline top-bar title offset from rail right edge without start cutout.
        val baselineRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val baselineTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val baselineTitleOffsetFromRail = baselineTitleBounds.left.value - baselineRailBounds.right.value

        // Dispatch 32dp start cutout, 20dp end cutout, and 48dp nav bar in wide mode.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val wideViewportBounds = composeRule.onNodeWithTag("polished_wide_viewport").getUnclippedBoundsInRoot()
        val wideRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val wideTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val wideBodyBounds = composeRule.onNodeWithTag("polished_wide_content_body").getUnclippedBoundsInRoot()
        val wideSafeProbeBounds = composeRule.onNodeWithTag("polished_wide_safe_probe").getUnclippedBoundsInRoot()

        val wideTitleOffsetFromRail = wideTitleBounds.left.value - wideRailBounds.right.value
        assertEquals(
            "Top bar title must not receive a duplicate 32dp start cutout gutter beside wide rail",
            baselineTitleOffsetFromRail,
            wideTitleOffsetFromRail,
            1.5f,
        )
        assertTrue(
            "Wide content body (${wideBodyBounds.left}) must start flush beside rail divider (${wideRailBounds.right}) without extra 32dp cutout",
            wideBodyBounds.left.value - wideRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Child applying WindowInsets.safeDrawing inside wide mode must not re-apply start cutout",
            wideBodyBounds.left.value,
            wideSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Wide mode must still respect right-edge display cutout",
            wideViewportBounds.right.value - cutoutRightDp,
            wideSafeProbeBounds.right.value,
            1.5f,
        )
        assertEquals(
            "Wide mode must still respect bottom navigation bar inset",
            wideViewportBounds.bottom.value - navBottomDp,
            wideSafeProbeBounds.bottom.value,
            1.5f,
        )

        // Compact-height mode (640x360dp, useStartRail == true) must also consume start cutout.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        val compactHeightViewportBounds = composeRule.onNodeWithTag("polished_wide_viewport").getUnclippedBoundsInRoot()
        val compactHeightRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val compactHeightBodyBounds = composeRule.onNodeWithTag("polished_wide_content_body").getUnclippedBoundsInRoot()
        val compactHeightSafeProbeBounds = composeRule.onNodeWithTag("polished_wide_safe_probe").getUnclippedBoundsInRoot()

        assertTrue(
            "Compact-height content body (${compactHeightBodyBounds.left}) must start flush beside rail divider (${compactHeightRailBounds.right})",
            compactHeightBodyBounds.left.value - compactHeightRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Compact-height child applying WindowInsets.safeDrawing must not re-apply start cutout",
            compactHeightBodyBounds.left.value,
            compactHeightSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Compact-height mode must still respect right-edge display cutout",
            compactHeightViewportBounds.right.value - cutoutRightDp,
            compactHeightSafeProbeBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun compactImeLiftsContentAboveKeyboardAndPreservesEndCutout() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("polished_ime_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(viewportWidthDp = viewportWidth),
                    ) {
                        measuredInsets = LocalShellOverlayInsets.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .testTag("polished_ime_content_probe"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val navBottomDp = 48f
        val imeBottomDp = 260f
        val cutoutRightDp = 20f

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
                imeBottom = (imeBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("polished_ime_viewport").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("polished_ime_content_probe").getUnclippedBoundsInRoot()

        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Destination content must clear full IME height without double-counting navBottom",
            viewportBounds.bottom.value - imeBottomDp,
            contentBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "Destination content must still respect right-edge display cutout when IME is visible",
            viewportBounds.right.value - cutoutRightDp,
            contentBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun polishedGlassShellLiftsMoreSubscreenHeaderAboveSubViewBarAndPopsRouteStack() {
        val host = testHost()
        var restoredDestination: NavDestination? = null
        var returnDest by mutableStateOf<NavDestination?>(NavDestination.WORLD)

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides { header -> liftedHeader = header },
                ) {
                    Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                selected = NavDestination.MORE,
                                subscreenHeader = liftedHeader,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                val activeMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                                val subViewKey = resolveSubViewKey(
                                    destination = NavDestination.MORE,
                                    activeMoreSubscreen = activeMore,
                                    activeWorldToolName = null,
                                )
                                Box(Modifier.fillMaxWidth().testTag("test_subview_host_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = subViewKey,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = returnDest,
                                        onReturnToDestination = { restoredDestination = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate directly into Settings from More with returnDestination = WORLD.
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        // Only one back button exists, inside the shell top bar above SubViewBarHost, with >= 48dp touch target.
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backNode = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val returnChipNode = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val subViewNode = composeRule.onNodeWithTag("test_subview_host_slot").assertIsDisplayed()

        val backBounds = backNode.getUnclippedBoundsInRoot()
        val returnChipBounds = returnChipNode.getUnclippedBoundsInRoot()
        val subViewBounds = subViewNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Lifted more_back_button bottom (${backBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            backBounds.bottom <= subViewBounds.top + 1.dp,
        )
        assertTrue(
            "Lifted more_return_tab_chip bottom (${returnChipBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            returnChipBounds.bottom <= subViewBounds.top + 1.dp,
        )
        val titleBounds = composeRule.onNodeWithText("Settings & appearance")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Lifted subscreen title bottom (${titleBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            titleBounds.bottom <= subViewBounds.top + 1.dp,
        )

        // Tapping return chip pops MoreRouteStack and restores returnDestination.
        val _ = returnChipNode.performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, restoredDestination)
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()

        // Re-open Settings without a returnDestination and verify more_back_button returns to More hub.
        composeRule.runOnUiThread {
            returnDest = null
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun polishedGlassShellCompactHeightLiftsMoreHeaderIntoShellHeaderRow() {
        val host = testHost()

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides { header -> liftedHeader = header },
                ) {
                    Box(Modifier.size(width = 411.dp, height = 420.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isCompactHeight = true,
                                selected = NavDestination.MORE,
                                subscreenHeader = liftedHeader,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().testTag("compact_subview_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_SETTINGS,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = NavDestination.WORLD,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backBounds = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val subViewBounds = composeRule.onNodeWithTag("compact_subview_slot").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height ShellHeaderRow more_back_button (${backBounds.bottom}) must sit above SubViewBarHost (${subViewBounds.top})",
            backBounds.bottom <= subViewBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun polishedGlassShellWideCompactHeightRendersInlineMoreHeaderAndHandlesTransitions() {
        val host = testHost()
        var restoredDestination: NavDestination? = null
        var returnDest by mutableStateOf<NavDestination?>(NavDestination.WORLD)
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(true)
        var viewportWidth by mutableStateOf(800.dp)
        var viewportHeight by mutableStateOf(360.dp)

        // Policy contract: only wide compact-height disables shell hosting via mergeHeaderIntoRail.
        val wideCompactPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
            keypadActive = false,
        )
        assertTrue(wideCompactPolicy.mergeHeaderIntoRail)
        assertFalse(
            shouldHostMoreHeaderInShell(
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                isDesktopShellActive = false,
                zenMode = false,
                compactPolicy = wideCompactPolicy,
            ),
        )
        val liftedPolicies = listOf(
            resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = 411.dp),
            resolveShellCompactHeightPolicy(isWide = true, isCompactHeight = false, windowWidthDp = 1024.dp),
            resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = true, windowWidthDp = 411.dp),
        )
        for (policy in liftedPolicies) {
            assertFalse(policy.mergeHeaderIntoRail)
            assertTrue(
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                    isDesktopShellActive = false,
                    zenMode = false,
                    compactPolicy = policy,
                ),
            )
        }

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                windowWidthDp = viewportWidth,
                keypadActive = false,
            )
            val hostMoreHeaderInShell = shouldHostMoreHeaderInShell(
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                isDesktopShellActive = false,
                zenMode = false,
                compactPolicy = compactPolicy,
            )
            val moreHeaderHostCallback: ((ShellSubscreenHeader?) -> Unit)? = remember(hostMoreHeaderInShell) {
                if (hostMoreHeaderInShell) {
                    { header -> liftedHeader = header }
                } else {
                    null
                }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                isCompactHeight = isCompactHeight,
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                                subscreenHeader = if (hostMoreHeaderInShell) liftedHeader else null,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().testTag("wide_compact_subview_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_SETTINGS,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = returnDest,
                                        onReturnToDestination = { restoredDestination = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate directly into Settings with returnDestination = WORLD on wide compact-height (800dp x 360dp).
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        // Rail merges the top bar, so MoreScreen renders exactly one inline back button, title, and return chip below SubViewBarHost.
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backNode = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val returnChipNode = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val titleNode = composeRule.onNodeWithText("Settings & appearance").assertIsDisplayed()
        val subViewBounds = composeRule.onNodeWithTag("wide_compact_subview_slot").getUnclippedBoundsInRoot()
        val backBounds = backNode.getUnclippedBoundsInRoot()
        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        val returnChipBounds = returnChipNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Inline more_back_button top (${backBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            backBounds.top >= subViewBounds.bottom - 1.dp,
        )
        assertTrue(
            "Inline title top (${titleBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            titleBounds.top >= subViewBounds.bottom - 1.dp,
        )
        assertTrue(
            "Inline more_return_tab_chip top (${returnChipBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            returnChipBounds.top >= subViewBounds.bottom - 1.dp,
        )

        // Transitioning to portrait lifts the header above SubViewBarHost without duplicating controls.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
            viewportWidth = 411.dp
            viewportHeight = 700.dp
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val portraitBackBounds = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val portraitSubViewBounds = composeRule.onNodeWithTag("wide_compact_subview_slot").getUnclippedBoundsInRoot()
        assertTrue(
            "Portrait lifted more_back_button bottom (${portraitBackBounds.bottom}) must sit above SubViewBarHost top (${portraitSubViewBounds.top})",
            portraitBackBounds.bottom <= portraitSubViewBounds.top + 1.dp,
        )

        // Transitioning back to wide compact-height restores the inline header with no duplicates.
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = true
            viewportWidth = 800.dp
            viewportHeight = 360.dp
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)

        // Tapping more_return_tab_chip invokes onReturnToDestination and returns to the More hub.
        val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, restoredDestination)
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()

        // Re-open Settings without returnDestination and verify more_back_button pops MoreRouteStack to More hub.
        composeRule.runOnUiThread {
            returnDest = null
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun moreHubSectionPaddingAndSpacingScaleBetweenComfortableAndCompactDensityPacks() {
        val host = testHost()
        val compactPack = LayoutPacks.ALL.first { it.densityProfile == app.linkpoint.viewer.theme.DensityProfile.COMPACT }
        var activePack by mutableStateOf(polishedPack)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val comfortableCard = composeRule.onNodeWithTag("more_section_card_world_and_assets").getUnclippedBoundsInRoot()
        val comfortableGrid = composeRule.onNodeWithTag("more_section_grid_world_and_assets").getUnclippedBoundsInRoot()
        val comfortablePadding = comfortableGrid.left - comfortableCard.left
        assertEquals(
            "Polished Glass section card padding must adopt COMFORTABLE cardPadding (16.dp)",
            16f,
            comfortablePadding.value,
            1.0f,
        )

        composeRule.runOnUiThread {
            activePack = compactPack
        }
        composeRule.waitForIdle()

        val compactCard = composeRule.onNodeWithTag("more_section_card_world_and_assets").getUnclippedBoundsInRoot()
        val compactGrid = composeRule.onNodeWithTag("more_section_grid_world_and_assets").getUnclippedBoundsInRoot()
        val compactPadding = compactGrid.left - compactCard.left
        assertEquals(
            "Compact pack section card padding must adopt COMPACT cardPadding (8.dp)",
            8f,
            compactPadding.value,
            1.0f,
        )
        assertTrue(
            "COMFORTABLE section card padding ($comfortablePadding) must exceed COMPACT ($compactPadding)",
            comfortablePadding > compactPadding,
        )
    }

    @Test
    fun bottomAnchoredControlsClearFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var mode by mutableStateOf("inventory_bulk")
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        val host = testHost()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = when (mode) {
                                    "inventory_bulk" -> NavDestination.INVENTORY
                                    "conference_bar" -> NavDestination.FRIENDS
                                    else -> NavDestination.WORLD
                                },
                            ),
                        ) {
                            when (mode) {
                                "inventory_bulk" -> Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f).fillMaxWidth())
                                    InventoryBulkActionBar(
                                        capabilities = InventoryBulkCapabilities(
                                            selectedCount = 2,
                                            canMove = true,
                                            canMoveToTrash = true,
                                            canWearOrAdd = true,
                                        ),
                                        busy = false,
                                        progress = null,
                                        progressVerb = null,
                                        canCopySelection = true,
                                        onCopySelection = {},
                                        onMove = {},
                                        onDeleteToTrash = {},
                                        onRestoreFromTrash = {},
                                        onDeletePermanently = {},
                                        onWearOrAdd = {},
                                        onDetach = {},
                                        onShare = {},
                                        onPermissions = {},
                                    )
                                }

                                "conference_bar" -> Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f).fillMaxWidth())
                                    ConferenceSelectionActionBar(
                                        selectedCount = 2,
                                        onStart = {},
                                        onCancel = {},
                                        barTestTag = "friends_conference_action_bar",
                                        buttonTestTag = "friends_conference_start_btn",
                                        onTeleport = {},
                                        teleportEnabled = true,
                                        teleportButtonTestTag = "friends_conference_teleport_btn",
                                    )
                                }

                                else -> RootDestinationBody(
                                    host = host,
                                    currentDestination = NavDestination.WORLD,
                                    isZen = false,
                                    canSplit = true,
                                    splitMode = splitMode,
                                    splitCockpitEnabled = false,
                                    mountWorldViewport = false,
                                    returnDestination = null,
                                    toggleZen = {},
                                    onExpandSplitCockpit = {},
                                    onSelectDestination = {},
                                    onReturnToDestination = {},
                                    worldViewport = { _, _, _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                mode = "inventory_bulk"
            }
            composeRule.waitForIdle()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val bulkBarBounds = composeRule.onNodeWithTag("inventory_bulk_action_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "InventoryBulkActionBar bottom (${bulkBarBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                bulkBarBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                mode = "conference_bar"
            }
            composeRule.waitForIdle()
            val confBarBounds = composeRule.onNodeWithTag("friends_conference_action_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "ConferenceSelectionActionBar bottom (${confBarBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                confBarBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                mode = "split_expand"
                splitMode = SplitCockpitMode.TABLETOP
            }
            composeRule.waitForIdle()
            val tabletopChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
            assertTrue(
                "Tabletop split_cockpit_expand bottom (${tabletopChipBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                tabletopChipBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
            }
            composeRule.waitForIdle()
            val sideChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
            assertTrue(
                "Side-by-side split_cockpit_expand must remain centered above tabletop position (glass=$effectsEnabled)",
                sideChipBounds.top < tabletopChipBounds.top,
            )
        }
    }

    @Test
    fun responsiveLazyColumnAndGroupLandTabClearFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var applyOverlay by mutableStateOf(true)
        var showGroupLandTab by mutableStateOf(false)
        lateinit var listState: LazyListState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.FRIENDS,
                            ),
                        ) {
                            if (showGroupLandTab) {
                                val groupId = remember { UUID.randomUUID() }
                                GroupLandAndMoneyTab(
                                    groupId = groupId,
                                    personalContribution = 512,
                                    totalContributed = 1024,
                                    parcelsState = GroupParcelsState(groupId = groupId),
                                    accountingState = GroupAccountingState(groupId = groupId),
                                    canViewAccounting = false,
                                    activeSubView = GroupAccountingSubView.PLANNING,
                                    onSelectSubView = {},
                                    onSelectInterval = {},
                                    onApplyContribution = { GroupContributionResult.Submitted },
                                    onTeleportToParcel = {},
                                    onRefreshParcels = {},
                                    onRefreshAccounting = {},
                                )
                            } else {
                                listState = rememberLazyListState()
                                ResponsiveLazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    listModifier = Modifier.testTag("responsive_overlay_list"),
                                    state = listState,
                                    applyShellOverlayBottomPadding = applyOverlay,
                                ) {
                                    items(25) { idx ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("responsive_item_$idx"),
                                        ) {
                                            Text("Row $idx")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                showGroupLandTab = false
                applyOverlay = true
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                listState.requestScrollToItem(24)
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val listBounds = composeRule.onNodeWithTag("responsive_overlay_list").getUnclippedBoundsInRoot()
            val lastItemBounds = composeRule.onNodeWithTag("responsive_item_24").getUnclippedBoundsInRoot()
            assertTrue(
                "ResponsiveLazyColumn must extend behind floating dock (glass=$effectsEnabled)",
                listBounds.bottom > dockBounds.top,
            )
            assertTrue(
                "ResponsiveLazyColumn last item (${lastItemBounds.bottom}) must clear floating dock (${dockBounds.top}) when opted in (glass=$effectsEnabled)",
                lastItemBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            // Opting out prevents double-padding for lists hosted above a bottom composer/bar.
            composeRule.runOnUiThread {
                applyOverlay = false
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                listState.requestScrollToItem(24)
            }
            composeRule.waitForIdle()
            val unpaddedLastItemBounds = composeRule.onNodeWithTag("responsive_item_24").getUnclippedBoundsInRoot()
            assertTrue(
                "ResponsiveLazyColumn with applyShellOverlayBottomPadding=false must not add overlay inset (glass=$effectsEnabled)",
                unpaddedLastItemBounds.bottom > dockBounds.top,
            )

            composeRule.runOnUiThread {
                showGroupLandTab = true
            }
            composeRule.waitForIdle()
            val landTabBounds = composeRule.onNodeWithTag("group_land_and_money_tab").getUnclippedBoundsInRoot()
            assertTrue(
                "GroupLandAndMoneyTab must extend behind floating dock (glass=$effectsEnabled)",
                landTabBounds.bottom > dockBounds.top,
            )
        }
    }

    @Test
    fun unwrappedDestinationsExtendBehindFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var activeDestination by mutableStateOf(NavDestination.OUTFITS)
        val host = testHost()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = activeDestination,
                            ),
                        ) {
                            RootDestinationBody(
                                host = host,
                                currentDestination = activeDestination,
                                isZen = false,
                                canSplit = false,
                                splitMode = SplitCockpitMode.NONE,
                                splitCockpitEnabled = false,
                                mountWorldViewport = false,
                                returnDestination = null,
                                toggleZen = {},
                                onExpandSplitCockpit = {},
                                onSelectDestination = {},
                                onReturnToDestination = {},
                                worldViewport = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        val destinationTags = listOf(
            NavDestination.OUTFITS to "outfits_content_grid",
            NavDestination.OBJECTS to "area_search_results_list",
            NavDestination.PARCEL to "parcel_admin_screen",
            NavDestination.TRANSACTIONS to "transactions_notices_list",
            NavDestination.MUTE_LIST to "blocked_list_lazy_column",
            NavDestination.MORE to "more_menu_list",
        )

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            for ((destination, containerTag) in destinationTags) {
                composeRule.runOnUiThread {
                    activeDestination = destination
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
                val containerBounds = composeRule.onNodeWithTag(containerTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$destination ($containerTag) bottom (${containerBounds.bottom}) must extend behind floating dock top (${dockBounds.top}) without hard clipping (glass=$effectsEnabled)",
                    containerBounds.bottom > dockBounds.top,
                )
            }
        }
    }

    @Test
    fun nestedMoreScreenRoutesApplyFloatingDockInsetOnceForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        val host = testHost()
        var navSeq = 100L

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                            ),
                        ) {
                            RootDestinationBody(
                                host = host,
                                currentDestination = NavDestination.MORE,
                                isZen = false,
                                canSplit = false,
                                splitMode = SplitCockpitMode.NONE,
                                splitCockpitEnabled = false,
                                mountWorldViewport = false,
                                returnDestination = null,
                                toggleZen = {},
                                onExpandSplitCockpit = {},
                                onSelectDestination = {},
                                onReturnToDestination = {},
                                worldViewport = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                host.pendingMoreNavigation.value = (++navSeq) to MoreScreen.GROUPS.name
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val groupsBounds = composeRule.onNodeWithTag("groups_screen_content").getUnclippedBoundsInRoot()
            assertTrue(
                "Nested MoreScreen.GROUPS must extend behind floating dock without outer dock-padded wrapper (glass=$effectsEnabled)",
                groupsBounds.bottom > dockBounds.top,
            )

            composeRule.runOnUiThread {
                host.pendingMoreNavigation.value = (++navSeq) to MoreScreen.SETTINGS.name
            }
            composeRule.waitForIdle()
            val settingsBounds = composeRule.onNodeWithTag("settings_prefs_section").getUnclippedBoundsInRoot()
            assertEquals(
                "Nested MoreScreen.SETTINGS must reach viewport bottom without outer dock-padded wrapper (glass=$effectsEnabled)",
                viewportHeight.value,
                settingsBounds.bottom.value,
                2.0f,
            )
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w600dp-h900dp-port")
    fun book600dpFloatingDockClearsVerticalHingeForBothGlassStates() {
        val viewportWidth = 600.dp
        val viewportHeight = 900.dp
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 290.dp.roundToPx() }
            val hingeRightPx = with(density) { 310.dp.roundToPx() }
            val heightPx = with(density) { viewportHeight.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalGlassEffectsEnabled provides glassEnabled,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("polished_book_world_body"))
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread { glassEnabled = effectsEnabled }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            assertTrue(
                "600dp BOOK shell_polished_dock ($dockBounds) must stay disjoint from vertical hinge [290dp..310dp] (glass=$effectsEnabled)",
                dockBounds.right.value <= 290f + 1.5f || dockBounds.left.value >= 310f - 1.5f,
            )
            assertTrue(
                "600dp BOOK shell_polished_dock ($dockBounds) must stay within viewport width (glass=$effectsEnabled)",
                dockBounds.left.value >= -1.5f && dockBounds.right.value <= viewportWidth.value + 1.5f,
            )
        }
    }

    @Test
    fun bookFoldable640PolishedDockStaysInsideLeadingPaneAndClearsHinge() {
        verifyBookPolishedDock(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable720PolishedDockStaysInsideLeadingPaneAndClearsHinge() {
        verifyBookPolishedDock(
            viewportWidthInt = 720,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable760With20dpHingeActivatesScrollingAndRendersUnclippedLabels() {
        RuntimeEnvironment.setQualifiers("w760dp-h600dp-land")
        RuntimeEnvironment.setFontScale(1.0f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewportWidthInt = 760
        val hingeHalfWidthDp = 10f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(density) { 600.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse("760dp BOOK posture must remain in compact bottom-dock mode", isWide)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
                            compactItems = listOf(
                                NavDestination.CHAT,
                                NavDestination.FRIENDS,
                                NavDestination.MAP,
                                NavDestination.WORLD,
                                NavDestination.INVENTORY,
                                NavDestination.MORE,
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertEquals(
            "760dp BOOK leading pane (370dp) minus 16dp horizontal margins must produce a 354dp dock",
            354f,
            dockBounds.width.value,
            1.5f,
        )
        assertTrue(
            "760dp BOOK dock ($dockBounds) must stay strictly left of the 20dp hinge ($hingeLeftDp)",
            dockBounds.right.value <= hingeLeftDp + 1f,
        )
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val expectedFullLabel = app.getString(dest.labelRes)
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val labelTexts = tabNode.config[SemanticsProperties.Text].map { it.text }
            assertTrue(
                "Scrollable 760dp BOOK dock tab ${dest.testTagKey} must render full label '$expectedFullLabel', got $labelTexts",
                expectedFullLabel in labelTexts,
            )
            val textLayoutResults = mutableListOf<TextLayoutResult>()
            val _ = tabNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayoutResults)
            assertTrue(
                "Expected TextLayoutResult for tab ${dest.testTagKey}",
                textLayoutResults.isNotEmpty(),
            )
            for (layoutResult in textLayoutResults) {
                assertFalse(
                    "Tab ${dest.testTagKey} label '${layoutResult.layoutInput.text}' must not visually overflow on 760dp BOOK dock",
                    layoutResult.hasVisualOverflow,
                )
            }
        }
    }

    private fun verifyBookPolishedDock(
        viewportWidthInt: Int,
        layoutDirection: LayoutDirection,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val widthPx = with(density) { viewportWidthInt.dp.toPx() }
            val heightPx = with(density) { 600.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx.toInt(),
                ),
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse(
                "shouldUseWideNavChrome must return false for ${viewportWidthInt}dp BOOK posture",
                isWide,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
                        ),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.BOOK,
                            currentPosture = bookPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = 0.5f,
                            dockedWeight = 0.5f,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = 24,
                navBottom = 16,
                cutoutLeft = 12,
                cutoutRight = 12,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertFalse(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not intersect hinge ($hingeBounds)",
            rectsIntersect(dockBounds, hingeBounds),
        )
        assertFalse(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            rectsIntersect(dockBounds, secondaryPaneBounds),
        )
        assertEquals(
            "Trailing split pane must reach full bottom (600dp) without unnecessary bottom padding for leading-pane dock",
            600f,
            secondaryPaneBounds.bottom.value,
            2f,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK shell_polished_dock ($dockBounds) must stay strictly left of hinge ($hingeBounds)",
                dockBounds.left.value >= 0f && dockBounds.right.value <= hingeBounds.left.value + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK shell_polished_dock ($dockBounds) must stay strictly right of hinge ($hingeBounds)",
                dockBounds.left.value >= hingeBounds.right.value - 1f &&
                    dockBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
        }

        val navBottomDp = 16f / hostView.resources.displayMetrics.density
        assertEquals(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock bottom must sit flush with viewport bottom",
            600f,
            dockBounds.bottom.value,
            1.5f,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom inset in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.bottom.value <= 600f - navBottomDp + 1.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.height.value >= 48f - 0.5f,
            )
        }
    }

    private fun rectsIntersect(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}
