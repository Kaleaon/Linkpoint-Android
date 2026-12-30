package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrutigerAeroShellGeometryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousSessionState: ConnectionState? = null

    @Before
    fun configureViewportQualifiers() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val stateFlow = sessionStateFlow(host.session)
        previousSessionState = stateFlow.value
        stateFlow.value = ConnectionState.CONNECTED
    }

    @After
    fun restoreSessionState() {
        val prev = previousSessionState ?: return
        sessionStateFlow(testHost().session).value = prev
        previousSessionState = null
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionStateFlow(session: ViewerSession): MutableStateFlow<ConnectionState> {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        return field.get(session) as MutableStateFlow<ConnectionState>
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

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

    @Composable
    private fun makeAeroState(
        isWide: Boolean,
        isCompactHeight: Boolean,
        viewportWidthDp: Dp? = null,
        onOpenBalance: () -> Unit = {},
        onOpenMyProfile: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
        onLogout: () -> Unit = {},
    ): ShellChromeState {
        val layout = LocalLinkpointLayout.current
        return ShellChromeState(
            title = "Welcome Island",
            subtitle = "Resident · 128,128",
            balance = "L$1,250",
            isWide = isWide,
            isCompactHeight = isCompactHeight,
            viewportWidthDp = viewportWidthDp,
            snack = SnackbarHostState(),
            host = testHost(),
            onOpenBalance = onOpenBalance,
            onOpenMyProfile = onOpenMyProfile,
            onOpenAppearance = onOpenAppearance,
            onLogout = onLogout,
            selectedDestination = NavDestination.WORLD,
            onSelectDestination = {},
            // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
            // geometry suites exercise the full 12-destination rail, so pin it explicitly.
            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
            layout = layout,
            look = LocalLinkpointLook.current,
            packGeometry = LpLayoutModel.geometryFor("frutiger_aero"),
        )
    }

    @Test
    fun compactPhone360x800_meets85PercentViewportFloorAndBarHeightBudgets() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    FrutigerAeroShell(
                        state = makeAeroState(isWide = false, isCompactHeight = false),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("aero_viewport_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val topBarBounds = composeRule.onNodeWithTag("shell_frutiger_aero_topbar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_frutiger_aero_dock").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()

        val topBarTotalHeight = contentBounds.top
        val dockTotalHeight = 800.dp - contentBounds.bottom

        assertTrue(
            "Total top bar height $topBarTotalHeight (inner=${topBarBounds.height}, totalDock=$dockTotalHeight) must be <= 54.dp",
            topBarTotalHeight <= 54.5.dp,
        )
        assertTrue(
            "Total bottom dock height $dockTotalHeight (inner=${dockBounds.height}) must be <= 56.dp",
            dockTotalHeight <= 56.5.dp,
        )

        val startOrbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Start orb width ${startOrbBounds.width} must be >= 48.dp",
            startOrbBounds.width >= 47.5.dp,
        )
        assertTrue(
            "Compact Start orb height ${startOrbBounds.height} must be >= 48.dp",
            startOrbBounds.height >= 47.5.dp,
        )

        for (dest in NavDestination.COMPACT_ITEMS.filterNot { it == NavDestination.MORE }) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }

        val rawUnobstructedFraction = (contentBounds.width.value * contentBounds.height.value) / (360f * 800f)
        assertTrue(
            "Compact phone raw unobstructed fraction $rawUnobstructedFraction must be >= 0.85",
            rawUnobstructedFraction >= 0.85f,
        )

        // Safe-area inset check (24dp status bar + 24dp navigation bar = 48dp vertical insets).
        val safeHeight = 800f - 48f
        val chromeHeight = topBarTotalHeight.value + dockTotalHeight.value
        val safeUnobstructedFraction = (safeHeight - chromeHeight) / safeHeight
        assertTrue(
            "Compact phone safe-area unobstructed fraction $safeUnobstructedFraction must be >= 0.85",
            safeUnobstructedFraction >= 0.85f,
        )
    }

    @Test
    fun landscapePhone800x360_mergesHeaderIntoRailPreservesErrorBannerAndMeets87PercentFloor() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        var balanceClicks = 0
        var appearanceClicks = 0
        var profileClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                Box(Modifier.size(width = 800.dp, height = 360.dp)) {
                    FrutigerAeroShell(
                        state = makeAeroState(
                            isWide = true,
                            isCompactHeight = true,
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { appearanceClicks++ },
                            onOpenMyProfile = { profileClicks++ },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("aero_viewport_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_frutiger_aero_topbar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail_header").assertExists()

        val railBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()
        val actionsButtonBounds =
            composeRule.onNodeWithTag("shell_frutiger_aero_rail_actions_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Landscape rail right edge (footprint) ${railBounds.right} must be <= 104.dp",
            railBounds.right <= 104.5.dp,
        )
        assertTrue(
            "Rail actions trigger width ${actionsButtonBounds.width} must be >= 48.dp",
            actionsButtonBounds.width >= 47.5.dp,
        )
        assertTrue(
            "Rail actions trigger height ${actionsButtonBounds.height} must be >= 48.dp",
            actionsButtonBounds.height >= 47.5.dp,
        )

        val rawUnobstructedFraction = (contentBounds.width.value * contentBounds.height.value) / (800f * 360f)
        assertTrue(
            "Landscape phone raw unobstructed fraction $rawUnobstructedFraction must be >= 0.87",
            rawUnobstructedFraction >= 0.87f,
        )

        // Short landscape viewport keeps vertical icon-over-label stacking in compressed tabs.
        for (dest in NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            val iconBounds = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val labelBounds = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "Landscape compressed tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Landscape compressed tab ${dest.name} must stack icon above label (iconBottom=${iconBounds.bottom}, labelTop=${labelBounds.top})",
                iconBounds.bottom <= labelBounds.top + 1.dp,
            )
            assertTrue(
                "Landscape compressed tab ${dest.name} icon and label must fit inside tab bounds (tab=${tabBounds.top}..${tabBounds.bottom}, iconTop=${iconBounds.top}, labelBottom=${labelBounds.bottom})",
                iconBounds.top >= tabBounds.top - 0.5.dp && labelBounds.bottom <= tabBounds.bottom + 0.5.dp,
            )
        }

        // Open merged header actions menu and verify Balance / Appearance / My Profile callbacks.
        val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail_actions_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceClicks)

        val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail_actions_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_appearance_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceClicks)

        val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail_actions_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_my_profile_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, profileClicks)

        // Verify ErrorRecoveryBanner remains visible at the top of content when offline.
        try {
            runBlocking { host.errorRecoveryManager.setOnlineStatus(false) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("error_recovery_banner").assertExists()
        } finally {
            runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun tablet1280x800_rendersTrimmedTopBarAnd104dpRailFootprintAbove85PercentFloor() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    FrutigerAeroShell(
                        state = makeAeroState(isWide = true, isCompactHeight = false),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("aero_viewport_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_frutiger_aero_rail_header").assertDoesNotExist()
        val topBarBounds = composeRule.onNodeWithTag("shell_frutiger_aero_topbar").getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()

        val topBarTotalHeight = contentBounds.top
        val railFootprint = contentBounds.left

        assertTrue("Tablet total top bar height $topBarTotalHeight (inner=${topBarBounds.height}) must be <= 54.dp", topBarTotalHeight <= 54.5.dp)
        assertTrue(
            "Tablet rail footprint $railFootprint (railRight=${railBounds.right}) must be <= 104.dp",
            railFootprint <= 104.5.dp,
        )

        val rawUnobstructedFraction = (contentBounds.width.value * contentBounds.height.value) / (1280f * 800f)
        assertTrue(
            "Tablet raw unobstructed fraction $rawUnobstructedFraction must be >= 0.85",
            rawUnobstructedFraction >= 0.85f,
        )

        // Safe-area inset check (24dp status bar inset).
        val safeHeight = 800f - 24f
        val safeUnobstructedFraction =
            ((1280f - railFootprint.value) * (safeHeight - topBarTotalHeight.value)) / (1280f * safeHeight)
        assertTrue(
            "Tablet safe-area unobstructed fraction $safeUnobstructedFraction must be >= 0.85",
            safeUnobstructedFraction >= 0.85f,
        )

        for (dest in NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            val iconBounds = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val labelBounds = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "Tablet rail tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Tablet rail tab ${dest.name} must use vertical icon-over-label layout (iconBottom=${iconBounds.bottom}, labelTop=${labelBounds.top})",
                iconBounds.bottom <= labelBounds.top + 1.dp,
            )
            assertTrue(
                "Tablet rail tab ${dest.name} icon and label must fit inside tab bounds without clipping (tab=${tabBounds.top}..${tabBounds.bottom}, iconTop=${iconBounds.top}, labelBottom=${labelBounds.bottom})",
                iconBounds.top >= tabBounds.top - 0.5.dp && labelBounds.bottom <= tabBounds.bottom + 0.5.dp,
            )
            assertTrue(
                "Tablet rail tab ${dest.name} bottom ${tabBounds.bottom} must fit inside rail bottom ${railBounds.bottom}",
                tabBounds.bottom <= railBounds.bottom + 0.5.dp,
            )
        }
    }

    @Test
    fun tablet1280x800WithSystemInsets_usesCompactHorizontalRowTabsInPass1() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                // 800.dp viewport minus 24.dp top + 24.dp bottom system insets -> Pass 1 rail height.
                Box(Modifier.size(width = 1280.dp, height = 752.dp)) {
                    FrutigerAeroShell(
                        state = makeAeroState(isWide = true, isCompactHeight = false),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("aero_viewport_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        for (dest in NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            val iconBounds = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val labelBounds = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "Pass 1 tablet rail tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Pass 1 tablet rail tab ${dest.name} must keep vertical icon-over-label layout (iconBottom=${iconBounds.bottom}, labelTop=${labelBounds.top})",
                iconBounds.bottom <= labelBounds.top + 1.dp,
            )
            assertTrue(
                "Pass 1 tablet rail tab ${dest.name} icon and label must fit inside tab bounds without clipping (tab=${tabBounds.top}..${tabBounds.bottom}, iconTop=${iconBounds.top}, labelBottom=${labelBounds.bottom})",
                iconBounds.top >= tabBounds.top - 0.5.dp && labelBounds.bottom <= tabBounds.bottom + 0.5.dp,
            )
            assertTrue(
                "Pass 1 tablet rail tab ${dest.name} bottom ${tabBounds.bottom} must fit inside rail bottom ${railBounds.bottom}",
                tabBounds.bottom <= railBounds.bottom + 0.5.dp,
            )
        }
    }

    @Test
    fun shellHeaderRow_appliesHeightInBeforeCallerPadding() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                Box(Modifier.size(width = 360.dp, height = 120.dp)) {
                    ShellHeaderRow(
                        state = makeAeroState(isWide = false, isCompactHeight = false),
                        trailingActions = {},
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("test_shell_header_row"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("test_shell_header_row").getUnclippedBoundsInRoot()
        assertTrue(
            "ShellHeaderRow height ${bounds.height} must stay at toolbarHeightDp (50.dp) without stacking vertical padding",
            bounds.height <= 50.5.dp,
        )
    }

    @Test
    fun startRailConsumesStartCutoutWhilePreservingEndCutoutNavBottomAndCompactPortraitStartInsets() {
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        lateinit var hostView: View
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val viewportWidth = when {
                isWide && isCompactHeight -> 800.dp
                isWide -> 1280.dp
                else -> 360.dp
            }
            val viewportHeight = if (isCompactHeight) 360.dp else 800.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("aero_insets_viewport"),
                ) {
                    FrutigerAeroShell(
                        state = makeAeroState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("aero_viewport_content"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .testTag("aero_safe_drawing_probe"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 24f
        val navBottomDp = 48f
        val cutoutLeftDp = 32f
        val cutoutRightDp = 20f

        // Measure baseline top-bar bounds and title offset from rail right edge without start cutout.
        val baselineRailBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        val baselineTopBarBounds = composeRule.onNodeWithTag("shell_frutiger_aero_topbar").getUnclippedBoundsInRoot()
        val baselineTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val baselineTopBarOffsetFromRail = baselineTopBarBounds.left.value - baselineRailBounds.right.value
        val baselineTitleOffsetFromRail = baselineTitleBounds.left.value - baselineRailBounds.right.value

        // Dispatch 32dp start cutout, 20dp end cutout, 24dp status bar, and 48dp navigation bar.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        // 1. Tablet wide mode (isWide = true, isCompactHeight = false, useStartRail = true).
        val wideViewportBounds = composeRule.onNodeWithTag("aero_insets_viewport").getUnclippedBoundsInRoot()
        val wideRailBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        val wideTopBarBounds = composeRule.onNodeWithTag("shell_frutiger_aero_topbar").getUnclippedBoundsInRoot()
        val wideTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val wideContentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()
        val wideSafeProbeBounds = composeRule.onNodeWithTag("aero_safe_drawing_probe").getUnclippedBoundsInRoot()

        val wideTopBarOffsetFromRail = wideTopBarBounds.left.value - wideRailBounds.right.value
        val wideTitleOffsetFromRail = wideTitleBounds.left.value - wideRailBounds.right.value
        assertEquals(
            "Tablet top bar must not shift right by an extra 32dp start cutout beside rail",
            baselineTopBarOffsetFromRail,
            wideTopBarOffsetFromRail,
            1.5f,
        )
        assertEquals(
            "Tablet top bar title must not receive a duplicate 32dp start cutout gutter beside rail",
            baselineTitleOffsetFromRail,
            wideTitleOffsetFromRail,
            1.5f,
        )
        assertTrue(
            "Tablet content (${wideContentBounds.left}) must start flush beside rail (${wideRailBounds.right}) without extra 32dp cutout",
            wideContentBounds.left.value - wideRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Child applying WindowInsets.safeDrawing in tablet wide mode must not re-apply 32dp start cutout",
            wideContentBounds.left.value,
            wideSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Tablet wide mode must still respect right-edge display cutout",
            wideViewportBounds.right.value - cutoutRightDp,
            wideSafeProbeBounds.right.value,
            1.5f,
        )
        assertEquals(
            "Tablet wide mode must still respect bottom navigation bar inset",
            wideViewportBounds.bottom.value - navBottomDp,
            wideSafeProbeBounds.bottom.value,
            1.5f,
        )

        // 2. Compact-height landscape mode (isWide = true, isCompactHeight = true, useStartRail = true).
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_frutiger_aero_topbar").assertDoesNotExist()
        val landscapeViewportBounds = composeRule.onNodeWithTag("aero_insets_viewport").getUnclippedBoundsInRoot()
        val landscapeRailBounds = composeRule.onNodeWithTag("shell_frutiger_aero_rail").getUnclippedBoundsInRoot()
        val landscapeContentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()
        val landscapeSafeProbeBounds = composeRule.onNodeWithTag("aero_safe_drawing_probe").getUnclippedBoundsInRoot()

        assertTrue(
            "Compact-height landscape content (${landscapeContentBounds.left}) must start flush beside rail (${landscapeRailBounds.right})",
            landscapeContentBounds.left.value - landscapeRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Child applying WindowInsets.safeDrawing in compact-height landscape mode must not re-apply 32dp start cutout",
            landscapeContentBounds.left.value,
            landscapeSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Compact-height landscape mode must still respect right-edge display cutout",
            landscapeViewportBounds.right.value - cutoutRightDp,
            landscapeSafeProbeBounds.right.value,
            1.5f,
        )
        assertEquals(
            "Compact-height landscape mode must still respect bottom navigation bar inset",
            landscapeViewportBounds.bottom.value - navBottomDp,
            landscapeSafeProbeBounds.bottom.value,
            1.5f,
        )

        // 3. Compact portrait mode (isWide = false, isCompactHeight = false, useStartRail = false).
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_frutiger_aero_rail").assertDoesNotExist()
        val portraitViewportBounds = composeRule.onNodeWithTag("aero_insets_viewport").getUnclippedBoundsInRoot()
        val portraitTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val portraitContentBounds = composeRule.onNodeWithTag("aero_viewport_content").getUnclippedBoundsInRoot()
        val portraitSafeProbeBounds = composeRule.onNodeWithTag("aero_safe_drawing_probe").getUnclippedBoundsInRoot()

        assertEquals(
            "Compact portrait scaffold content must honor 32dp start cutout when no start rail is shown",
            portraitViewportBounds.left.value + cutoutLeftDp,
            portraitContentBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Compact portrait safeDrawing probe must honor 32dp start cutout when no start rail is shown",
            portraitViewportBounds.left.value + cutoutLeftDp,
            portraitSafeProbeBounds.left.value,
            1.5f,
        )
        assertTrue(
            "Compact portrait top bar title (${portraitTitleBounds.left}) must clear 32dp start cutout (${portraitViewportBounds.left.value + cutoutLeftDp})",
            portraitTitleBounds.left.value >= portraitViewportBounds.left.value + cutoutLeftDp - 1.5f,
        )
        assertEquals(
            "Compact portrait mode must still respect right-edge display cutout",
            portraitViewportBounds.right.value - cutoutRightDp,
            portraitSafeProbeBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun bookFoldable720_clampsDockToLeadingPaneAndEnablesHorizontalScroll() {
        RuntimeEnvironment.setQualifiers("w720dp-h600dp-land")
        val aeroPack = LayoutPacks.ALL.first { it.key == "frutiger_aero" }
        val viewportWidth = 720.dp
        val viewportHeight = 600.dp
        val hingeLeftDp = 352.dp
        val hingeRightDp = 368.dp

        composeRule.setContent {
            val density = LocalDensity.current
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { hingeLeftDp.roundToPx() },
                    top = 0,
                    right = with(density) { hingeRightDp.roundToPx() },
                    bottom = with(density) { viewportHeight.roundToPx() },
                ),
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = aeroPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        FrutigerAeroShell(
                            state = makeAeroState(
                                isWide = false,
                                isCompactHeight = false,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("aero_book_viewport_content"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_frutiger_aero_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "720dp BOOK dock ($dockBounds) must stay inside leading pane before hinge left ($hingeLeftDp)",
            dockBounds.left.value >= -1.5f && dockBounds.right.value <= hingeLeftDp.value + 1.5f,
        )

        val _ = composeRule
            .onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("shell_frutiger_aero_dock")))
            .assertExists()

        val startOrbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()
        assertTrue(
            "720dp BOOK Start orb must keep >= 48.dp touch target (width=${startOrbBounds.width}, height=${startOrbBounds.height})",
            startOrbBounds.width >= 47.5.dp && startOrbBounds.height >= 47.5.dp,
        )
    }
}
