package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.resolveStargateChevronSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying the Stargate Command shell surfaces:
 * compact dock (`shell_stargate_dock`), 7-chevron telemetry strip (`stargate_chevron_strip`)
 * and chevron lock readout updates, wide rail (`shell_stargate_rail`) geometry parity, and
 * Stargate login header (`login_header_stargate`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StargateCommandShellRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val headerLabel = app.getString(R.string.shell_login_sgc_dialing_console_grid_link)
        val _ = composeRule.onNodeWithText(headerLabel).assertIsDisplayed()

        val expectedStateDescription = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            StargateChevronSector.GATE_ROOM.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(StargateChevronSector.GATE_ROOM.labelRes),
            headerLabel,
        )
        assertTrue("Expected non-empty stateDescription", expectedStateDescription.isNotBlank())
        val stripNode = composeRule
            .onNode(hasTestTag("stargate_chevron_strip") and hasAnyAncestor(hasTestTag("login_header_stargate")))
            .assertIsDisplayed()
        val _ = stripNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedStateDescription),
        )
        val stripBounds = stripNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Login header chevron strip width (${stripBounds.width}) must be positive",
            stripBounds.width > 0.dp,
        )
        assertEquals(
            "Login header chevron strip height must be 10.dp",
            10f,
            stripBounds.height.value,
            0.5f,
        )
    }

    @Test
    fun loginBrandHeader_stargateChevronStripSupportsReducedMotionAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val headerLabel = app.getString(R.string.shell_login_sgc_dialing_console_grid_link)
        val expectedStateDescription = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            StargateChevronSector.GATE_ROOM.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(StargateChevronSector.GATE_ROOM.labelRes),
            headerLabel,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_atlantis"),
                    layout = stargatePack,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        LoginBrandHeader(brandHeader = "LINKPOINT")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("login_header_stargate").assertIsDisplayed()
        val stripNode = composeRule
            .onNode(hasTestTag("stargate_chevron_strip") and hasAnyAncestor(hasTestTag("login_header_stargate")))
            .assertIsDisplayed()
        val _ = stripNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedStateDescription),
        )
        val stripBounds = stripNode.getUnclippedBoundsInRoot()
        assertTrue("RTL chevron strip width (${stripBounds.width}) must be positive", stripBounds.width > 0.dp)
        assertEquals("RTL chevron strip height must be 10.dp", 10f, stripBounds.height.value, 0.5f)
    }

    @Test
    fun resolveStargateRailChromeBudget_budgetsMergedAndUnmergedRailChromeAccurately() {
        val merged = resolveStargateRailChromeBudget(
            baseGap = 6.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        assertEquals(78.dp, merged.baseHeaderHeight)
        assertEquals(78.dp, merged.minHeaderHeight)
        assertEquals(26.dp, merged.extraFixedHeight)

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
        assertEquals(78.dp, coercedMerged.baseHeaderHeight)
        assertEquals(78.dp, coercedMerged.minHeaderHeight)
        assertEquals(0.dp, coercedMerged.extraFixedHeight)

        val coercedUnmerged = resolveStargateRailChromeBudget(
            baseGap = (-4).dp,
            mergeHeaderIntoRail = false,
            dividerThickness = (-2).dp,
        )
        assertEquals(20.dp, coercedUnmerged.minHeaderHeight)
        assertEquals(0.dp, coercedUnmerged.extraFixedHeight)

        // Large Type (24.dp labelLarge line height) scales the SGC header at 1.0x, 1.5x, and 2.0x.
        for ((scale, expectedUnmergedBase, expectedUnmergedMin) in listOf(
            Triple(1.0f, 44.dp, 24.dp),
            Triple(1.5f, 44.dp, 36.dp),
            Triple(2.0f, 48.dp, 48.dp),
        )) {
            val largeUnmerged = resolveStargateRailChromeBudget(
                baseGap = 6.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = scale,
                headerLabelLineHeight = 24.dp,
            )
            assertEquals(expectedUnmergedBase, largeUnmerged.baseHeaderHeight)
            assertEquals(expectedUnmergedMin, largeUnmerged.minHeaderHeight)
            assertEquals(7.dp, largeUnmerged.extraFixedHeight)

            val largeMerged = resolveStargateRailChromeBudget(
                baseGap = 6.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = scale,
                headerLabelLineHeight = 24.dp,
            )
            val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                STARGATE_RAIL_CHEVRON_STRIP_HEIGHT +
                expectedUnmergedMin
            assertEquals(expectedMergedHeader, largeMerged.baseHeaderHeight)
            assertEquals(expectedMergedHeader, largeMerged.minHeaderHeight)
            assertEquals(26.dp, largeMerged.extraFixedHeight)
        }

        // Invalid headerLabelLineHeight inputs must fall back to the 20.dp baseline.
        for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
            val fallbackUnmerged = resolveStargateRailChromeBudget(
                baseGap = 6.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                headerLabelLineHeight = invalidLineHeight,
            )
            assertEquals(44.dp, fallbackUnmerged.baseHeaderHeight)
            assertEquals(30.dp, fallbackUnmerged.minHeaderHeight)

            val fallbackMerged = resolveStargateRailChromeBudget(
                baseGap = 6.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                headerLabelLineHeight = invalidLineHeight,
            )
            assertEquals(88.dp, fallbackMerged.baseHeaderHeight)
            assertEquals(88.dp, fallbackMerged.minHeaderHeight)
        }

        // Compact-landscape height (360dp viewport with 12dp vertical padding -> 348dp available)
        // must lock headerHeight at 78dp and never model a minimum height below the rendered 688dp
        // (12 items * 48dp + 48dp trigger + 20dp SGC label + 10dp chevron strip + 2 * 1dp dividers + 16 * 2dp gaps = 688dp).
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
        assertEquals(78.dp, compactLandscapeMetrics.headerHeight)
        assertEquals(48.dp, compactLandscapeMetrics.itemHeight)
        assertTrue(
            "Modeled merged rail totalHeight (${compactLandscapeMetrics.totalHeight}) must be >= 688.dp rendered minimum",
            compactLandscapeMetrics.totalHeight >= 688.dp,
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
        val compactStripNode = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()
        val compactStripBounds = compactStripNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail chevron strip ($compactStripBounds) must sit inside rail ($compactRailBounds)",
            compactStripBounds.left >= compactRailBounds.left - 0.5.dp &&
                compactStripBounds.right <= compactRailBounds.right + 0.5.dp,
        )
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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun mergedCompactLandscapeRail_rendersChevronStripWithStateDescriptionAndNoDuplicationWhenUnmerged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.CHAT)
        var isCompactHeight by mutableStateOf(true)

        composeRule.setContent {
            val viewportWidth = if (isCompactHeight) 720.dp else 1024.dp
            val viewportHeight = if (isCompactHeight) 360.dp else 768.dp
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("stargate_merged_body"),
                        ) {
                            Text("Stargate compact landscape body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Top bar remains suppressed in merged compact-landscape mode; body starts at viewport top.
        composeRule.onNodeWithTag("shell_stargate_header").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
        val headerTriggerBounds = composeRule
            .onNodeWithTag("shell_compact_rail_header")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header trigger height ${headerTriggerBounds.height} must preserve >= 48.dp touch target",
            headerTriggerBounds.height >= 47.5.dp,
        )
        val bodyBounds = composeRule.onNodeWithTag("stargate_merged_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Main content top (${bodyBounds.top}) must stay at top of viewport when topBar is suppressed",
            bodyBounds.top <= 1.dp,
        )

        // Exactly one chevron strip exists and renders inside the merged start rail.
        val _ = composeRule.onAllNodesWithTag("stargate_chevron_strip").assertCountEquals(1)
        val railBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()
        val stripBounds = stripNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Rail chevron strip ($stripBounds) must fit horizontally inside rail ($railBounds)",
            stripBounds.left >= railBounds.left - 0.5.dp && stripBounds.right <= railBounds.right + 0.5.dp,
        )
        assertTrue(
            "Rail chevron strip width (${stripBounds.width}) must be positive",
            stripBounds.width > 30.dp,
        )
        assertEquals(
            "Rail chevron strip height must match STARGATE_RAIL_CHEVRON_STRIP_HEIGHT",
            STARGATE_RAIL_CHEVRON_STRIP_HEIGHT.value,
            stripBounds.height.value,
            0.5f,
        )

        // TalkBack stateDescription reflects initial active sector (CHAT -> Chevron 1, COMMS).
        val initialSector = StargateChevronSector.forDestination(NavDestination.CHAT)
        val expectedInitialState = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            initialSector.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(initialSector.labelRes),
            app.getString(NavDestination.CHAT.railLabelRes),
        )
        val _ = stripNode.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedInitialState),
        )

        // Selecting another destination updates the merged-rail strip TalkBack stateDescription.
        val targetDestination = NavDestination.INVENTORY
        val _ = composeRule
            .onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(targetDestination, selected)

        val updatedSector = StargateChevronSector.forDestination(targetDestination)
        val expectedUpdatedState = app.getString(
            R.string.shell_stargate_chevron_strip_state,
            updatedSector.chevronNumber,
            StargateChevronSector.CHEVRON_COUNT,
            app.getString(updatedSector.labelRes),
            app.getString(targetDestination.railLabelRes),
        )
        val _ = composeRule
            .onNodeWithTag("stargate_chevron_strip")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedUpdatedState))

        // Switching to unmerged wide mode shows exactly one chevron strip in the top bar and none in the rail.
        composeRule.runOnUiThread {
            isCompactHeight = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_stargate_header").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail_header").assertDoesNotExist()
        val _ = composeRule.onAllNodesWithTag("stargate_chevron_strip").assertCountEquals(1)
        val unmergedRailBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val unmergedStripBounds = composeRule.onNodeWithTag("stargate_chevron_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Unmerged chevron strip ($unmergedStripBounds) must render in top bar to the right of rail ($unmergedRailBounds)",
            unmergedStripBounds.left >= unmergedRailBounds.right - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dp_initiallySelectedTrailingTabScrollsWithinRailBounds() {
        val trailingDestination = NavDestination.MORE

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = true,
                            selected = trailingDestination,
                            onSelect = {},
                            isCompactHeight = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Text("Stargate compact landscape trailing destination")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val trailingTabBounds = composeRule
            .onNodeWithTag("nav_tab_${trailingDestination.testTagKey}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate trailing tab height ${trailingTabBounds.height} must preserve >= 48.dp touch target",
            trailingTabBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Initially selected trailing tab top ${trailingTabBounds.top} must be >= rail top ${railBounds.top}",
            trailingTabBounds.top >= railBounds.top - 1.dp,
        )
        assertTrue(
            "Initially selected trailing tab bottom ${trailingTabBounds.bottom} must be <= rail bottom ${railBounds.bottom}",
            trailingTabBounds.bottom <= railBounds.bottom + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dp_initiallySelectedTopTabPreservesSgcAndMergedHeaderVisibility() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sgcLabel = app.getString(R.string.shell_design_pack_sgc)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                            isCompactHeight = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Text("Stargate compact landscape top destination")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        val mergedHeaderBounds = composeRule
            .onNodeWithTag("shell_compact_rail_header")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val sgcBounds = composeRule
            .onNodeWithText(sgcLabel)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val chatTabBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Merged header top ${mergedHeaderBounds.top} must remain inside rail top ${railBounds.top}",
            mergedHeaderBounds.top >= railBounds.top - 1.dp,
        )
        assertTrue(
            "SGC header top ${sgcBounds.top} must remain inside rail top ${railBounds.top}",
            sgcBounds.top >= railBounds.top - 1.dp,
        )
        assertTrue(
            "Stargate compact-height Chat tab height ${chatTabBounds.height} must preserve >= 48.dp touch target",
            chatTabBounds.height >= 47.5.dp,
        )
    }

    @Test
    fun resolveStargateChevronSegments_keepsAllSevenChevronsVisibleAcrossRailWidthRange() {
        val railWidths = listOf(SHELL_PACK_RAIL_MIN_WIDTH, 88.dp, SHELL_ADAPTIVE_RAIL_MAX_WIDTH)
        for (railWidth in railWidths) {
            // Maximum horizontal contentPadding in ScrollableShellRail is 8.dp per side (16.dp total).
            val innerWidthPx = (railWidth - 16.dp).value
            val segments = resolveStargateChevronSegments(
                totalWidth = innerWidthPx,
                count = StargateChevronSector.CHEVRON_COUNT,
                preferredGapPx = 6f,
                isRtl = false,
            )
            assertEquals(
                "Expected all 7 chevrons at railWidth=$railWidth",
                StargateChevronSector.CHEVRON_COUNT,
                segments.size,
            )
            for (index in segments.indices) {
                val seg = segments[index]
                assertTrue("Chevron $index at $railWidth must have positive width", seg.width > 0f)
                assertTrue("Chevron $index at $railWidth must not clip left", seg.left >= -0.01f)
                assertTrue("Chevron $index at $railWidth must not clip right", seg.right <= innerWidthPx + 0.01f)
                if (index > 0) {
                    assertTrue(
                        "Chevron $index must not overlap previous chevron at $railWidth",
                        seg.left >= segments[index - 1].right - 0.01f,
                    )
                }
            }
        }
    }
}
