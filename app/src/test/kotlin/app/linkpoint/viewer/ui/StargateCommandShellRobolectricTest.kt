package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying the Stargate Command shell surfaces:
 * compact dock (`shell_stargate_dock`), 7-chevron telemetry strip (`stargate_chevron_strip`)
 * and chevron lock readout updates, wide rail (`shell_stargate_rail`) geometry parity, and
 * Stargate login header (`login_header_stargate`).
 */
@RunWith(RobolectricTestRunner::class)
class StargateCommandShellRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val stargatePack by lazy { LayoutPacks.byKey("stargate") }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        subtitle: String = "Pegasus Gate · 128,128",
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDock_rendersChevronStripAndUpdatesLockReadoutOnTabSelection() {
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = stargatePack,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.STARGATE_COMMAND,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Stargate compact body")
                }
            }
        }

        // Compact phone layout shows bottom dock and hides wide side rail.
        val _ = composeRule.onNodeWithTag("shell_stargate_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_stargate_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_stargate_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()

        // Initial chevron readout matches semantic 7-sector mapping for CHAT (Chevron 1 · COMMS).
        val initialSector = StargateChevronSector.forDestination(NavDestination.CHAT)
        val initialSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(initialSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${initialSector.chevronNumber} · $initialSectorUpper // LOCKED")
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText("PEGASUS GATE · 128,128")
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("CHEVRON ${initialSector.chevronNumber} · $initialSectorUpper", substring = true)
            .assertDoesNotExist()

        // Selecting a different compact dock tab updates destination and chevron lock readout.
        val targetDestination = NavDestination.COMPACT_ITEMS.first { it != NavDestination.CHAT }
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Stargate tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
        val updatedSector = StargateChevronSector.forDestination(targetDestination)
        val updatedSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(updatedSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${updatedSector.chevronNumber} · $updatedSectorUpper // LOCKED")
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText("PEGASUS GATE · 128,128")
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("CHEVRON ${updatedSector.chevronNumber} · $updatedSectorUpper", substring = true)
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDock_blankSubtitleOmitsDuplicateChevronPrefixWhenReadoutIsVisible() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = stargatePack,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.STARGATE_COMMAND,
                    state = makeState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                        onSelect = {},
                        subtitle = "   ",
                    ),
                ) {
                    Text("Stargate blank subtitle body")
                }
            }
        }

        val sector = StargateChevronSector.forDestination(NavDestination.CHAT)
        val sectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(sector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${sector.chevronNumber} · $sectorUpper // LOCKED")
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("CHEVRON ${sector.chevronNumber}", substring = true)
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(sectorUpper)
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDock_fontScale2xDisplaysRegionSubtitleWithoutChevronPrefix() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_atlantis"),
                    layout = stargatePack,
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.MORE,
                            onSelect = {},
                            subtitle = "Ahern · 128,128",
                        ),
                    ) {
                        Text("Stargate font scale body")
                    }
                }
            }

            val sector = StargateChevronSector.forDestination(NavDestination.MORE)
            val sectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
                .getString(sector.labelRes)
                .uppercase(java.util.Locale.getDefault())
            val _ = composeRule
                .onNodeWithText("CHV-0${sector.chevronNumber} · $sectorUpper // LOCKED")
                .assertIsDisplayed()
            val _ = composeRule
                .onNodeWithText("AHERN · 128,128")
                .assertIsDisplayed()
            composeRule
                .onNodeWithText("CHEVRON ${sector.chevronNumber}", substring = true)
                .assertDoesNotExist()
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideRail_matchesPackGeometryAndUpdatesChevronLockReadoutOnTabSelection() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedState: ShellChromeState? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                val state = makeState(
                    isWide = true,
                    selected = selected,
                    onSelect = { selected = it },
                )
                observedState = state
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = state,
                    ) {
                        Text("Stargate wide body")
                    }
                }
            }
        }

        val state = requireNotNull(observedState) { "Expected ShellChromeState for Stargate wide rail" }
        assertEquals(
            "STARGATE_COMMAND must resolve LpPackGeometry from LpLayoutModel",
            LpLayoutModel.geometryFor("stargate"),
            state.packGeometry,
        )

        // Wide layout shows side rail and hides compact bottom dock.
        val _ = composeRule.onNodeWithTag("shell_stargate_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_stargate_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()

        // Rail width honors canonical bounds matching ResponsiveShellBreakpointsAndFocusRobolectricTest.
        val railBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate rail width ${railBounds.width} must be >= $SHELL_PACK_RAIL_MIN_WIDTH",
            railBounds.width >= SHELL_PACK_RAIL_MIN_WIDTH - 0.5.dp,
        )
        assertTrue(
            "Stargate rail width ${railBounds.width} must be <= $SHELL_ADAPTIVE_RAIL_MAX_WIDTH",
            railBounds.width <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH + 0.5.dp,
        )

        // Wide Chat tab honors >= 48dp touch target.
        val chatBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate wide Chat tab height ${chatBounds.height} must be >= 48.dp",
            chatBounds.height >= 47.5.dp,
        )

        // Selecting Inventory on the rail updates destination and chevron lock readout.
        val targetDestination = NavDestination.INVENTORY
        val _ = composeRule
            .onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
        val updatedSector = StargateChevronSector.forDestination(targetDestination)
        val updatedSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(updatedSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${updatedSector.chevronNumber} · $updatedSectorUpper // LOCKED")
            .assertIsDisplayed()
    }

    @Test
    fun loginScreen_rendersStargateChevronHeaderWhenStargatePackActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout("stargate")
        app.host.setPalette("stargate_atlantis")

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val _ = composeRule.onNodeWithTag("login_header_stargate").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SGC DIALING CONSOLE // GRID LINK").assertIsDisplayed()
    }

    @Test
    fun resolveStargateRailChromeBudget_budgetsMergedAndUnmergedRailChromeAccurately() {
        val merged = resolveStargateRailChromeBudget(
            baseGap = 6.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        assertEquals(68.dp, merged.baseHeaderHeight)
        assertEquals(68.dp, merged.minHeaderHeight)
        assertEquals(20.dp, merged.extraFixedHeight)

        val unmerged = resolveStargateRailChromeBudget(
            baseGap = 6.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
        )
        assertEquals(20.dp, unmerged.minHeaderHeight)
        assertEquals(7.dp, unmerged.extraFixedHeight)

        // Negative gap/divider inputs must coerce safely to 0.dp.
        val coercedMerged = resolveStargateRailChromeBudget(
            baseGap = (-4).dp,
            mergeHeaderIntoRail = true,
            dividerThickness = (-2).dp,
        )
        assertEquals(68.dp, coercedMerged.baseHeaderHeight)
        assertEquals(68.dp, coercedMerged.minHeaderHeight)
        assertEquals(0.dp, coercedMerged.extraFixedHeight)

        val coercedUnmerged = resolveStargateRailChromeBudget(
            baseGap = (-4).dp,
            mergeHeaderIntoRail = false,
            dividerThickness = (-2).dp,
        )
        assertEquals(20.dp, coercedUnmerged.minHeaderHeight)
        assertEquals(0.dp, coercedUnmerged.extraFixedHeight)

        // Compact-landscape height (360dp viewport with 12dp vertical padding -> 348dp available)
        // must lock headerHeight at 68dp and never model a minimum height below the rendered 676dp
        // (12 items * 48dp + 48dp trigger + 20dp SGC label + 2 * 1dp dividers + 15 * 2dp gaps = 676dp).
        val compactLandscapeMetrics = computeFitRailMetrics(
            availableHeight = 348.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 68.dp,
            baseHeaderHeight = merged.baseHeaderHeight,
            baseGap = 6.dp,
            minHeaderHeight = merged.minHeaderHeight,
            extraFixedHeight = merged.extraFixedHeight,
        )
        assertTrue(
            "Compact-landscape Stargate rail must require scroll",
            compactLandscapeMetrics.requiresScroll,
        )
        assertEquals(68.dp, compactLandscapeMetrics.headerHeight)
        assertEquals(48.dp, compactLandscapeMetrics.itemHeight)
        assertTrue(
            "Modeled merged rail totalHeight (${compactLandscapeMetrics.totalHeight}) must be >= 676.dp rendered minimum",
            compactLandscapeMetrics.totalHeight >= 676.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideAndCompactHeightStartRailConsumeStartCutoutWhilePreservingEndAndBottomInsets() {
        lateinit var hostView: View
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val viewportWidth = if (isCompactHeight) 640.dp else 1024.dp
            val viewportHeight = if (isCompactHeight) 360.dp else 768.dp
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("stargate_inset_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = isWide,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("stargate_inset_content_body"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .testTag("stargate_inset_safe_probe"),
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
        val baselineRailBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val baselineTitleBounds = composeRule.onNodeWithText("Local Chat").getUnclippedBoundsInRoot()
        val baselineTitleOffsetFromRail = baselineTitleBounds.left.value - baselineRailBounds.right.value

        // Dispatch 32dp start cutout, 20dp end cutout, and 48dp nav bar in wide mode (1024x768dp).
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

        val wideViewportBounds = composeRule.onNodeWithTag("stargate_inset_viewport").getUnclippedBoundsInRoot()
        val wideRailBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val wideTitleBounds = composeRule.onNodeWithText("Local Chat").getUnclippedBoundsInRoot()
        val wideBodyBounds = composeRule.onNodeWithTag("stargate_inset_content_body").getUnclippedBoundsInRoot()
        val wideSafeProbeBounds = composeRule.onNodeWithTag("stargate_inset_safe_probe").getUnclippedBoundsInRoot()

        val wideTitleOffsetFromRail = wideTitleBounds.left.value - wideRailBounds.right.value
        assertEquals(
            "Stargate top bar title must not receive a duplicate 32dp start cutout gutter beside wide rail",
            baselineTitleOffsetFromRail,
            wideTitleOffsetFromRail,
            1.5f,
        )
        assertTrue(
            "Wide content body (${wideBodyBounds.left}) must start flush beside rail divider (${wideRailBounds.right})",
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

        // Compact-landscape mode (640x360dp, useStartRail == true, mergeHeaderIntoRail == true)
        // must also consume start cutout, preserve end/bottom insets, and render merged header in rail.
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        val compactViewportBounds = composeRule.onNodeWithTag("stargate_inset_viewport").getUnclippedBoundsInRoot()
        val compactRailBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val compactBodyBounds = composeRule.onNodeWithTag("stargate_inset_content_body").getUnclippedBoundsInRoot()
        val compactSafeProbeBounds = composeRule.onNodeWithTag("stargate_inset_safe_probe").getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
        assertTrue(
            "Compact-landscape content body (${compactBodyBounds.left}) must start flush beside rail divider (${compactRailBounds.right})",
            compactBodyBounds.left.value - compactRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Compact-landscape child applying WindowInsets.safeDrawing must not re-apply start cutout",
            compactBodyBounds.left.value,
            compactSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Compact-landscape mode must still respect right-edge display cutout",
            compactViewportBounds.right.value - cutoutRightDp,
            compactSafeProbeBounds.right.value,
            1.5f,
        )
        assertEquals(
            "Compact-landscape mode must still respect bottom navigation bar inset",
            compactViewportBounds.bottom.value - navBottomDp,
            compactSafeProbeBounds.bottom.value,
            1.5f,
        )
    }
}
