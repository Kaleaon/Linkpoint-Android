package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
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

/**
 * Contract tests verifying that compact navigation chrome (bottom bars, taskbars, and top pivot
 * strips) stays clamped to the logical leading BOOK pane and disjoint from the vertical hinge
 * across all affected Linkpoint layout shells in LTR and RTL directions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w720dp-h900dp-port")
class BookPostureCompactNavClampingAllShellsRobolectricTest {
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

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    private val clampedTargetChromes: List<NavChrome> = NavChrome.entries.filterNot {
        it == NavChrome.LIQUID_GLASS
    }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        isWide: Boolean,
        viewportWidthDp: Dp,
        selected: NavDestination = NavDestination.WORLD,
        desktopChrome: DesktopChromeState = DesktopChromeState(),
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        splitMode = SplitCockpitMode.BOOK,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
        desktopChrome = desktopChrome,
    )

    private fun buildCenteredBookPosture(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        density: Float,
        hingeWidthDp: Float = 16f,
    ): WindowPostureState {
        val hingeLeftPx = ((viewportWidthDp * 0.5f - hingeWidthDp * 0.5f) * density).toInt()
        val hingeRightPx = ((viewportWidthDp * 0.5f + hingeWidthDp * 0.5f) * density).toInt()
        val heightPx = (viewportHeightDp * density).toInt()
        return WindowPostureState(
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
    }

    private fun assertInsideLeadingBookPane(
        label: String,
        bounds: DpRect,
        viewportWidthDp: Float,
        hingeLeftDp: Float,
        hingeRightDp: Float,
        layoutDirection: LayoutDirection,
        toleranceDp: Float = 1.5f,
    ) {
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "$label ($bounds) must stay inside LTR leading pane [0..$hingeLeftDp]",
                bounds.left.value >= -toleranceDp && bounds.right.value <= hingeLeftDp + toleranceDp,
            )
        } else {
            assertTrue(
                "$label ($bounds) must stay inside RTL leading pane [$hingeRightDp..$viewportWidthDp]",
                bounds.left.value >= hingeRightDp - toleranceDp && bounds.right.value <= viewportWidthDp + toleranceDp,
            )
        }
    }

    private fun verifyAllClampedShellsAt720Book(layoutDirection: LayoutDirection) {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val hingeLeftDp = 352f
        val hingeRightDp = 368f
        var activeChrome by mutableStateOf(clampedTargetChromes.first())

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = density,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse("720dp BOOK posture must remain in compact nav mode", isWide)
            val pack = packFor(activeChrome)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        // Verify all 17 affected shells plus PolishedGlassShell and OrbitalHudShell (20 total, excluding LiquidGlass).
        assertEquals(20, clampedTargetChromes.size)
        for (chrome in clampedTargetChromes) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val containerTag = compactContainerTagFor(chrome)
            val containerBounds = composeRule.onNodeWithTag(containerTag, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "${chrome.name} ($layoutDirection) $containerTag",
                bounds = containerBounds,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = layoutDirection,
            )

            // Verify navigation tabs keep >=48dp unclipped touch targets and visible bounds stay inside the leading pane.
            val tabNodes = NavDestination.COMPACT_ITEMS.flatMap { dest ->
                composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNodes()
            }
            for (node in tabNodes) {
                val density = composeRule.density.density
                val widthDp = node.size.width / density
                val heightDp = node.size.height / density
                assertTrue(
                    "${chrome.name} ($layoutDirection) tab height ${heightDp}dp must be >= 48dp",
                    heightDp >= 47.5f,
                )
                assertTrue(
                    "${chrome.name} ($layoutDirection) tab width ${widthDp}dp must be >= 48dp",
                    widthDp >= 47.5f,
                )
                val visibleRect = node.boundsInRoot
                if (visibleRect.width > 1f) {
                    val visibleDpRect = DpRect(
                        left = (visibleRect.left / density).dp,
                        top = (visibleRect.top / density).dp,
                        right = (visibleRect.right / density).dp,
                        bottom = (visibleRect.bottom / density).dp,
                    )
                    assertInsideLeadingBookPane(
                        label = "${chrome.name} ($layoutDirection) visible tab",
                        bounds = visibleDpRect,
                        viewportWidthDp = viewportWidthInt.toFloat(),
                        hingeLeftDp = hingeLeftDp,
                        hingeRightDp = hingeRightDp,
                        layoutDirection = layoutDirection,
                    )
                }
            }
        }
    }

    private fun compactContainerTagFor(chrome: NavChrome): String = when (chrome) {
        NavChrome.LCARS_SPLIT_FRAME -> "shell_lcars_bar"
        NavChrome.TOP_PIVOT -> "shell_metro_appbar"
        NavChrome.LEFT_RAIL -> "shell_rule_rail_bar"
        NavChrome.BOTTOM_TERMINAL -> "shell_terminal_bar"
        NavChrome.BOTTOM_EDITORIAL -> "shell_press_bar"
        NavChrome.BOTTOM_DOCK -> "shell_polished_dock"
        NavChrome.ORBITAL_HUD -> "shell_orbital_dock"
        NavChrome.COMPACT_DOCK -> "shell_compact_bar"
        NavChrome.PIP_BOY -> "shell_pipboy_bottom_dock"
        NavChrome.STARGATE_COMMAND -> "shell_stargate_dock"
        NavChrome.M3_EXPRESSIVE -> "shell_m3_expressive_dock"
        NavChrome.WINAMP_CLASSIC -> "shell_winamp_dock"
        NavChrome.WIN95_CLASSIC -> "shell_win95_taskbar"
        NavChrome.FRUTIGER_AERO -> "shell_frutiger_aero_dock"
        NavChrome.PSP_XMB -> "shell_psp_xmb_crossbar"
        NavChrome.MAC_AQUA -> "shell_mac_aqua_dock"
        NavChrome.SWISS_GRID -> "shell_swiss_bar"
        NavChrome.BRUTALIST -> "shell_brutalist_bar"
        NavChrome.SKEUOMORPH -> "shell_skeuomorph_dock"
        NavChrome.CYBERPUNK -> "shell_cyberpunk_bar"
        NavChrome.LIQUID_GLASS -> "shell_liquid_glass_dock"
    }

    @Test
    fun allAffectedShells_720dpBookLtr_keepNavChromeInsideLeadingPane() {
        verifyAllClampedShellsAt720Book(LayoutDirection.Ltr)
    }

    @Test
    fun allAffectedShells_720dpBookRtl_keepNavChromeInsideLeadingPane() {
        verifyAllClampedShellsAt720Book(LayoutDirection.Rtl)
    }

    @Test
    fun m3ExpressiveHighContrast_720dpBookLtrAndRtl_clampsDockTopDividerToLeadingPane() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val hingeLeftDp = 352f
        val hingeRightDp = 368f
        val m3Pack = packFor(NavChrome.M3_EXPRESSIVE)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = density,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse("720dp BOOK posture must remain in compact nav mode", isWide)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = m3Pack,
                    highContrastOverride = true,
                ) {
                    M3ExpressiveShell(
                        state = makeState(
                            pack = m3Pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { layoutDirection = dir }
            composeRule.waitForIdle()

            val dockBounds = composeRule
                .onNodeWithTag("shell_m3_expressive_dock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dividerBounds = composeRule
                .onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG, useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertInsideLeadingBookPane(
                label = "M3_EXPRESSIVE High Contrast ($dir) $M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG",
                bounds = dividerBounds,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )
            assertEquals(
                "M3_EXPRESSIVE High Contrast ($dir) top divider left edge must match dock",
                dockBounds.left.value,
                dividerBounds.left.value,
                1.5f,
            )
            assertEquals(
                "M3_EXPRESSIVE High Contrast ($dir) top divider right edge must match dock",
                dockBounds.right.value,
                dividerBounds.right.value,
                1.5f,
            )
            assertEquals(
                "M3_EXPRESSIVE High Contrast ($dir) top divider must sit flush with dock top",
                dockBounds.top.value,
                dividerBounds.bottom.value,
                1.5f,
            )
        }
    }

    @Test
    fun win95ClassicShell_wideBook840And960_keepsTaskbarAndStartButtonClearOfHinge() {
        verifyWin95BookTaskbar(viewportWidthInt = 840, layoutDirection = LayoutDirection.Ltr)
    }

    @Test
    fun win95ClassicShell_wideBook840Rtl_hidesClockTrayAndClampsStartMenuToLeadingPane() {
        verifyWin95BookTaskbar(viewportWidthInt = 840, layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    fun win95ClassicShell_wideBook960Rtl_keepsTaskbarAndStartButtonClearOfHinge() {
        verifyWin95BookTaskbar(viewportWidthInt = 960, layoutDirection = LayoutDirection.Rtl)
    }

    private fun verifyWin95BookTaskbar(
        viewportWidthInt: Int,
        layoutDirection: LayoutDirection,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h768dp-land")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val hingeLeftDp = viewportWidthInt * 0.5f - 8f
        val hingeRightDp = viewportWidthInt * 0.5f + 8f
        val pack = packFor(NavChrome.WIN95_CLASSIC)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = 768,
                density = density,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertTrue("${viewportWidthInt}dp BOOK posture must be wide", isWide)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(
                            pack = pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val taskbarBounds = composeRule.onNodeWithTag("shell_win95_taskbar", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertInsideLeadingBookPane(
            label = "Win95 ${viewportWidthInt}dp ($layoutDirection) shell_win95_taskbar",
            bounds = taskbarBounds,
            viewportWidthDp = viewportWidthInt.toFloat(),
            hingeLeftDp = hingeLeftDp,
            hingeRightDp = hingeRightDp,
            layoutDirection = layoutDirection,
        )

        // Leading pane (412dp on 840dp, 472dp on 960dp) is below the 600dp effective width threshold,
        // so the trailing clock tray must stay unmounted inside the clamped taskbar.
        composeRule.onNodeWithTag("win95_taskbar_clock_tray", useUnmergedTree = true).assertDoesNotExist()

        val startNode = composeRule.onNodeWithTag("win95_start_button", useUnmergedTree = true)
        val startBounds = startNode.getUnclippedBoundsInRoot()
        assertInsideLeadingBookPane(
            label = "Win95 ${viewportWidthInt}dp ($layoutDirection) win95_start_button",
            bounds = startBounds,
            viewportWidthDp = viewportWidthInt.toFloat(),
            hingeLeftDp = hingeLeftDp,
            hingeRightDp = hingeRightDp,
            layoutDirection = layoutDirection,
        )
        assertTrue("Win95 Start button must be >= 48dp tall", startBounds.height.value >= 47.5f)
        assertTrue("Win95 Start button must be >= 48dp wide", startBounds.width.value >= 47.5f)

        // Opening Start menu must stay strictly inside the leading book pane clear of the vertical hinge.
        val _ = startNode.performClick()
        composeRule.waitForIdle()
        val popupNode = composeRule.onNodeWithTag("win95_start_menu_popup")
        val _ = popupNode.assertIsDisplayed()
        val popupBounds = popupNode.getUnclippedBoundsInRoot()
        val projectedPopupBounds = if (layoutDirection == LayoutDirection.Ltr) {
            DpRect(
                left = startBounds.left,
                top = startBounds.top - popupBounds.height,
                right = startBounds.left + popupBounds.width,
                bottom = startBounds.top,
            )
        } else {
            DpRect(
                left = startBounds.right - popupBounds.width,
                top = startBounds.top - popupBounds.height,
                right = startBounds.right,
                bottom = startBounds.top,
            )
        }
        assertInsideLeadingBookPane(
            label = "Win95 ${viewportWidthInt}dp ($layoutDirection) win95_start_menu_popup",
            bounds = projectedPopupBounds,
            viewportWidthDp = viewportWidthInt.toFloat(),
            hingeLeftDp = hingeLeftDp,
            hingeRightDp = hingeRightDp,
            layoutDirection = layoutDirection,
        )
    }

    @Test
    fun metroPivotAndPspXmb_720dpBook_clampTopPivotStripsDotAxisAndBottomBars() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val hingeLeftDp = 352f
        val hingeRightDp = 368f
        var activeChrome by mutableStateOf(NavChrome.TOP_PIVOT)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = density,
            )
            val pack = packFor(activeChrome)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = false,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread {
                layoutDirection = dir
                activeChrome = NavChrome.TOP_PIVOT
            }
            composeRule.waitForIdle()

            val metroAppBar = composeRule.onNodeWithTag("shell_metro_appbar", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "Metro ($dir) shell_metro_appbar",
                bounds = metroAppBar,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )
            // First pivot tab (selected World tab) must stay inside the leading BOOK pane.
            val metroWorldPivot = composeRule.onNodeWithTag("nav_tab_world", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "Metro ($dir) top pivot nav_tab_world",
                bounds = metroWorldPivot,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )

            composeRule.runOnUiThread { activeChrome = NavChrome.PSP_XMB }
            composeRule.waitForIdle()

            val xmbPivotStrip = composeRule.onNodeWithTag("shell_psp_xmb_pivot_strip", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "PSP XMB ($dir) shell_psp_xmb_pivot_strip",
                bounds = xmbPivotStrip,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )
            val xmbDotAxis = composeRule.onNodeWithTag("shell_psp_xmb_dot_axis", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "PSP XMB ($dir) shell_psp_xmb_dot_axis",
                bounds = xmbDotAxis,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )
            val xmbCrossbar = composeRule.onNodeWithTag("shell_psp_xmb_crossbar", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "PSP XMB ($dir) shell_psp_xmb_crossbar",
                bounds = xmbCrossbar,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                layoutDirection = dir,
            )
        }
    }

    @Test
    fun shellBottomBarContainer_bookAppliesBottomAndStartInsetsOnly_andFlatPreservesFullWidth() {
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var observedScrollable by mutableStateOf(false)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    observedScrollable = rememberShouldScrollCompactNavBar()
                    ShellBottomBarContainer(
                        minHeight = 56.dp,
                        color = Color.DarkGray,
                        containerModifier = Modifier.testTag("test_bottom_bar_surface"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_bottom_bar_content"),
                        ) {
                            Text("Nav")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // In FLAT 720dp, ShellBottomBarContainer spans full 720dp and compact nav bar is not scrollable.
        val flatSurface = composeRule.onNodeWithTag("test_bottom_bar_surface").getUnclippedBoundsInRoot()
        assertEquals(720f, flatSurface.width.value, 1.5f)
        assertFalse("FLAT 720dp should not force compact nav bar scroll", observedScrollable)

        // Switch to BOOK 720dp with centered 16dp hinge -> leading pane is 352dp (< 360dp -> scrollable).
        val density = composeRule.density.density
        val bookPosture = buildCenteredBookPosture(
            viewportWidthDp = 720,
            viewportHeightDp = 900,
            density = density,
        )
        composeRule.runOnUiThread {
            posture = bookPosture
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val leftInsetPx = (24 * density).toInt()
            val rightInsetPx = (32 * density).toInt()
            val bottomInsetPx = (16 * density).toInt()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(leftInsetPx, 0, rightInsetPx, bottomInsetPx),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        val bookSurface = composeRule.onNodeWithTag("test_bottom_bar_surface").getUnclippedBoundsInRoot()
        val bookContent = composeRule.onNodeWithTag("test_bottom_bar_content").getUnclippedBoundsInRoot()
        assertEquals(0f, bookSurface.left.value, 1.5f)
        assertEquals(352f, bookSurface.right.value, 1.5f)
        assertTrue("BOOK 720dp (352dp leading pane) must enable compact nav bar scroll", observedScrollable)
        // Start inset (24dp) is applied, but trailing inset (32dp) is NOT applied beside the hinge.
        assertEquals(24f, bookContent.left.value, 1.5f)
        assertEquals(352f, bookContent.right.value, 1.5f)
    }

    @Test
    fun shellBottomBarContainer_providesInsetAdjustedWidth_forFlatBookLtrRtlAndDisabledPadding() {
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var applySystemBarPadding by mutableStateOf(true)
        var observedAvailableWidth by mutableStateOf<Dp?>(null)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ShellBottomBarContainer(
                        minHeight = 56.dp,
                        color = Color.DarkGray,
                        applySystemBarPadding = applySystemBarPadding,
                    ) {
                        observedAvailableWidth = LocalCompactNavBarAvailableWidth.current
                        Text("Nav")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        fun dispatchHorizontalInsets(leftDp: Int, rightDp: Int) {
            composeRule.runOnUiThread {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(
                        WindowInsetsCompat.Type.navigationBars(),
                        Insets.of((leftDp * density).toInt(), 0, (rightDp * density).toInt(), (16 * density).toInt()),
                    )
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
            }
            composeRule.waitForIdle()
        }

        // 1. FLAT posture subtracts both left and right insets (720 - 24 - 32 = 664dp).
        dispatchHorizontalInsets(leftDp = 24, rightDp = 32)
        assertEquals(664f, requireNotNull(observedAvailableWidth).value, 1.5f)

        // 2. Extreme insets coerce available width to 0dp (never negative).
        dispatchHorizontalInsets(leftDp = 500, rightDp = 500)
        assertEquals(0f, requireNotNull(observedAvailableWidth).value, 0.5f)

        // 3. BOOK posture LTR subtracts only the logical start (left) inset (352 - 24 = 328dp).
        val bookPosture = buildCenteredBookPosture(
            viewportWidthDp = 720,
            viewportHeightDp = 900,
            density = density,
        )
        composeRule.runOnUiThread {
            posture = bookPosture
            layoutDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        dispatchHorizontalInsets(leftDp = 24, rightDp = 32)
        assertEquals(328f, requireNotNull(observedAvailableWidth).value, 1.5f)

        // 4. BOOK posture RTL subtracts only the logical start (right) inset (352 - 32 = 320dp).
        composeRule.runOnUiThread {
            layoutDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        assertEquals(320f, requireNotNull(observedAvailableWidth).value, 1.5f)

        // 5. applySystemBarPadding = false subtracts zero insets in BOOK and FLAT postures.
        composeRule.runOnUiThread {
            applySystemBarPadding = false
        }
        composeRule.waitForIdle()
        assertEquals(352f, requireNotNull(observedAvailableWidth).value, 1.5f)

        composeRule.runOnUiThread {
            posture = WindowPostureState.FLAT
            layoutDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        assertEquals(720f, requireNotNull(observedAvailableWidth).value, 1.5f)
    }

    @Test
    fun adaptiveCompactNavBar_preservesProvidedInsetAdjustedWidthForChildLabels() {
        var containerOverloadWidth by mutableStateOf<Dp?>(null)
        var itemsOverloadWidth by mutableStateOf<Dp?>(null)
        var containerOverloadLabel by mutableStateOf("")
        var itemsOverloadLabel by mutableStateOf("")
        var expectedShortLabel by mutableStateOf("")
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            expectedShortLabel = stringResource(NavDestination.INVENTORY.compactShortLabelRes)
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShellBottomBarContainer(
                    minHeight = 56.dp,
                    color = Color.DarkGray,
                ) {
                    AdaptiveCompactNavBar {
                        containerOverloadWidth = LocalCompactNavBarAvailableWidth.current
                        containerOverloadLabel = localizedTabLabel(NavDestination.INVENTORY)
                        Text(containerOverloadLabel)
                    }
                    AdaptiveCompactNavBar(
                        items = listOf(NavDestination.INVENTORY),
                        selectedItem = NavDestination.INVENTORY,
                    ) { dest, itemModifier, _ ->
                        itemsOverloadWidth = LocalCompactNavBarAvailableWidth.current
                        itemsOverloadLabel = localizedTabLabel(dest)
                        Box(modifier = itemModifier) {
                            Text(itemsOverloadLabel)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 720dp - (170dp + 170dp) = 380dp: non-scrollable (>= 360dp) but narrow (< 400dp -> short label).
        val density = composeRule.density.density
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of((170 * density).toInt(), 0, (170 * density).toInt(), 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        assertEquals(380f, requireNotNull(containerOverloadWidth).value, 1.5f)
        assertEquals(380f, requireNotNull(itemsOverloadWidth).value, 1.5f)
        assertEquals(expectedShortLabel, containerOverloadLabel)
        assertEquals(expectedShortLabel, itemsOverloadLabel)
    }

    @Test
    fun lcarsSplitFrame_wideBook840NonWorld_ltrAndRtl_clampsTopHeaderInsideLeadingPane() {
        verifyLcarsWideBookTopHeaderClamped(
            viewportWidthInt = 840,
            viewportHeightInt = 900,
            destinations = listOf(NavDestination.CHAT),
        )
    }

    @Test
    fun lcarsSplitFrame_wideBook884TallWorldAndNonWorld_ltrAndRtl_clampsTopHeaderInsideLeadingPane() {
        verifyLcarsWideBookTopHeaderClamped(
            viewportWidthInt = 884,
            viewportHeightInt = 1104,
            destinations = listOf(NavDestination.WORLD, NavDestination.CHAT),
        )
    }

    private fun verifyLcarsWideBookTopHeaderClamped(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
        destinations: List<NavDestination>,
    ) {
        val orientation = if (viewportWidthInt >= viewportHeightInt) "land" else "port"
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-$orientation")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val hingeLeftDp = viewportWidthInt * 0.5f - 8f
        val hingeRightDp = viewportWidthInt * 0.5f + 8f
        val pack = packFor(NavChrome.LCARS_SPLIT_FRAME)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var selectedDestination by mutableStateOf(destinations.first())
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = density,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertTrue("${viewportWidthInt}dp BOOK posture must enable wide nav chrome", isWide)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            pack = pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = selectedDestination,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        for (destination in destinations) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    selectedDestination = destination
                    layoutDirection = dir
                    val insets = WindowInsetsCompat.Builder()
                        .setInsets(
                            WindowInsetsCompat.Type.navigationBars(),
                            Insets.of((20 * density).toInt(), 0, (28 * density).toInt(), 0),
                        )
                        .build()
                    val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
                }
                composeRule.waitForIdle()

                val labelPrefix = "LCARS ${viewportWidthInt}x$viewportHeightInt $destination ($dir)"
                val railBounds = composeRule.onNodeWithTag("shell_lcars_rail", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertInsideLeadingBookPane(
                    label = "$labelPrefix shell_lcars_rail",
                    bounds = railBounds,
                    viewportWidthDp = viewportWidthInt.toFloat(),
                    hingeLeftDp = hingeLeftDp,
                    hingeRightDp = hingeRightDp,
                    layoutDirection = dir,
                )

                val topBarFrameBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertInsideLeadingBookPane(
                    label = "$labelPrefix shell_lcars_top_bar_frame",
                    bounds = topBarFrameBounds,
                    viewportWidthDp = viewportWidthInt.toFloat(),
                    hingeLeftDp = hingeLeftDp,
                    hingeRightDp = hingeRightDp,
                    layoutDirection = dir,
                )

                val elbowBounds = composeRule.onNodeWithTag("shell_lcars_elbow_header", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertInsideLeadingBookPane(
                    label = "$labelPrefix shell_lcars_elbow_header",
                    bounds = elbowBounds,
                    viewportWidthDp = viewportWidthInt.toFloat(),
                    hingeLeftDp = hingeLeftDp,
                    hingeRightDp = hingeRightDp,
                    layoutDirection = dir,
                )

                // Secondary actions (such as balance pill) should fold into overflow when the header is clamped.
                assertTrue(
                    "$labelPrefix topbar_balance_pill should fold into overflow inside clamped leading pane",
                    composeRule.onAllNodesWithTag("topbar_balance_pill", useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isEmpty(),
                )
            }
        }
    }

    @Test
    fun floatingDockShellsAt760dpBookWith20dpHingeActivateScrolling() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 760
        val viewportHeightInt = 900
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-port")
        val floatingDockChromes = listOf(
            NavChrome.BOTTOM_DOCK,
            NavChrome.ORBITAL_HUD,
            NavChrome.FRUTIGER_AERO,
            NavChrome.MAC_AQUA,
            NavChrome.LIQUID_GLASS,
        )
        var activeChrome by mutableStateOf(floatingDockChromes.first())

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = density,
                hingeWidthDp = 20f,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse("760dp BOOK posture must remain in compact nav mode", isWide)
            val pack = packFor(activeChrome)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (chrome in floatingDockChromes) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val containerTag = compactContainerTagFor(chrome)
            val containerBounds = composeRule.onNodeWithTag(containerTag, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertInsideLeadingBookPane(
                label = "${chrome.name} 760dp BOOK $containerTag",
                bounds = containerBounds,
                viewportWidthDp = viewportWidthInt.toFloat(),
                hingeLeftDp = 370f,
                hingeRightDp = 390f,
                layoutDirection = LayoutDirection.Ltr,
            )
            val scrollableNodes = composeRule
                .onAllNodes(
                    hasScrollAction() and hasAnyAncestor(hasTestTag(containerTag)),
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
            assertTrue(
                "${chrome.name} on 760dp BOOK foldable with 20dp hinge must activate horizontal scrolling on $containerTag",
                scrollableNodes.isNotEmpty(),
            )
        }
    }

    @Test
    fun lcarsBookPostureClampsElbowSpineAndCollapsesSubtitleAtLargeFontScale() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-port")
        val lcarsPack = packFor(NavChrome.LCARS_SPLIT_FRAME)

        composeRule.setContent {
            val baseDensity = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = viewportHeightInt,
                density = baseDensity,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalDensity provides androidx.compose.ui.unit.Density(density = baseDensity, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            pack = lcarsPack,
                            isWide = false,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val elbowHeaderBounds = composeRule.onNodeWithTag("shell_lcars_elbow_header", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val elbowLabelBounds = composeRule.onNodeWithTag("shell_lcars_elbow_label", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val maxSpineWidthDp = elbowHeaderBounds.width.value * 0.32f
        assertTrue(
            "LCARS Book-posture elbow label width (${elbowLabelBounds.width}) must stay within 32% of clamped elbow header (${elbowHeaderBounds.width}, cap=${maxSpineWidthDp}dp)",
            elbowLabelBounds.width.value <= maxSpineWidthDp + 1.5f,
        )

        // At 1.5x font scale, rememberShouldCollapseShellHeader collapses the header to a single line (hiding subtitle).
        val subtitleNodes = composeRule.onAllNodesWithTag("shell_header_subtitle", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue(
            "LCARS header must collapse subtitle at 1.5f font scale",
            subtitleNodes.isEmpty(),
        )
    }
}
