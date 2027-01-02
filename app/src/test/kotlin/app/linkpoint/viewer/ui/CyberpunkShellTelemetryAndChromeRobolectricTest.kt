package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.TelemetryPauseController
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.resolveEffectiveTelemetryPaused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class CyberpunkShellTelemetryAndChromeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        telemetry: ShellTelemetrySummary?,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = telemetry,
    )

    @Test
    fun formatCyberpunkRailTelemetry_handlesLiveDegradedAndDisconnectedStates() {
        val live = formatCyberpunkRailTelemetry(
            ShellTelemetrySummary(
                fps = 58,
                simStatus = resolveShellSimStatus(
                    ConnectionState.CONNECTED,
                    SimTelemetry(simFps = 44.8f, timeDilation = 0.99f, updatedAtMs = 1_000L),
                ),
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )
        assertEquals("FPS 58", live.fpsLabel)
        assertEquals("SIM OK", live.statusLabel)
        assertEquals("AHERN", live.regionLabel)
        assertTrue(live.isHealthy)
        assertFalse(live.isDegraded)

        val lag = formatCyberpunkRailTelemetry(
            ShellTelemetrySummary(
                fps = 24,
                simStatus = resolveShellSimStatus(
                    ConnectionState.CONNECTED,
                    SimTelemetry(simFps = 14.0f, timeDilation = 0.42f, updatedAtMs = 1_000L),
                ),
                regionName = "Sandbox",
                connectionState = ConnectionState.CONNECTED,
            ),
        )
        assertEquals("FPS 24", lag.fpsLabel)
        assertEquals("SIM LAG", lag.statusLabel)
        assertEquals("SANDBOX", lag.regionLabel)
        assertFalse(lag.isHealthy)
        assertTrue(lag.isDegraded)

        val fallback = formatCyberpunkRailTelemetry(null)
        assertEquals("FPS —", fallback.fpsLabel)
        assertEquals("OFFLINE", fallback.statusLabel)
        assertEquals("—", fallback.regionLabel)
        assertFalse(fallback.isHealthy)
        assertTrue(fallback.isDegraded)
    }

    @Test
    fun formatCyberpunkRailTelemetryAccessibility_localizesAllStatusTokensAndOmitsEmDash() {
        val resources = ApplicationProvider.getApplicationContext<TestLinkpointApp>().resources

        val cases = listOf(
            ShellTelemetrySummary(
                fps = 58,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: 58 FPS, Status: Simulator healthy, Region: Ahern",
            ShellTelemetrySummary(
                fps = 41,
                simStatus = "SIM WARN",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: 41 FPS, Status: Simulator warning, Region: Ahern",
            ShellTelemetrySummary(
                fps = 24,
                simStatus = "SIM LAG",
                regionName = "Sandbox",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: 24 FPS, Status: Simulator lagging, Region: Sandbox",
            ShellTelemetrySummary(
                fps = null,
                simStatus = "ONLINE",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: Unavailable, Status: Online, Region: Ahern",
            ShellTelemetrySummary(
                fps = 0,
                simStatus = null,
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTING,
            ) to "Frame rate: Unavailable, Status: Connecting, Region: Unavailable",
            ShellTelemetrySummary(
                fps = 45,
                simStatus = null,
                regionName = "Ahern",
                connectionState = ConnectionState.RECONNECTING,
            ) to "Frame rate: Unavailable, Status: Reconnecting, Region: Unavailable",
            ShellTelemetrySummary(
                fps = null,
                simStatus = "OFFLINE",
                regionName = "—",
                connectionState = ConnectionState.DISCONNECTED,
            ) to "Frame rate: Unavailable, Status: Offline, Region: Unavailable",
            null to "Frame rate: Unavailable, Status: Offline, Region: Unavailable",
        )

        for ((summary, expected) in cases) {
            val actual = formatCyberpunkRailTelemetryAccessibility(resources, summary)
            assertEquals(expected, actual)
            assertFalse(
                "Spoken telemetry summary must not contain raw em-dash characters: '$actual'",
                actual.contains('—'),
            )
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCyberpunkRailTelemetry_mergesIntoSingleAccessibleNodeWithLocalizedSummary() {
        var telemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 60,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(isWide = true, telemetry = telemetry),
                    ) {
                        Text("Cyberpunk World")
                    }
                }
            }
        }

        val stateExpectations = listOf(
            ShellTelemetrySummary(
                fps = 60,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: 60 FPS, Status: Simulator healthy, Region: Ahern",
            ShellTelemetrySummary(
                fps = 19,
                simStatus = "SIM LAG",
                regionName = "Sandbox",
                connectionState = ConnectionState.CONNECTED,
            ) to "Frame rate: 19 FPS, Status: Simulator lagging, Region: Sandbox",
            ShellTelemetrySummary(
                fps = null,
                simStatus = null,
                regionName = null,
                connectionState = ConnectionState.RECONNECTING,
            ) to "Frame rate: Unavailable, Status: Reconnecting, Region: Unavailable",
            null to "Frame rate: Unavailable, Status: Offline, Region: Unavailable",
        )

        for ((nextTelemetry, expectedDescription) in stateExpectations) {
            composeRule.runOnUiThread { telemetry = nextTelemetry }
            composeRule.waitForIdle()

            val mergedNode = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry")
            val _ = mergedNode.assertExists()
            val _ = mergedNode.assertContentDescriptionEquals(expectedDescription)

            val semanticsNode = mergedNode.fetchSemanticsNode()
            assertTrue(
                "Merged telemetry container must expose zero separate child accessibility stops",
                semanticsNode.children.isEmpty(),
            )
            assertEquals(
                "Merged telemetry container must clear raw child Text semantics so TalkBack does not append raw labels",
                null,
                semanticsNode.config.getOrNull(SemanticsProperties.Text),
            )
            val descriptions = semanticsNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            assertTrue(
                "Merged telemetry contentDescription must not contain raw em-dash characters: $descriptions",
                descriptions.none { it.contains('—') },
            )

            // Child tags are absent from the merged tree (one focus stop) but still exist in the unmerged tree.
            composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCyberpunkRail_rendersLiveAndFallbackTelemetryWithinRailBoundsWithoutClippingTabs() {
        var telemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 60,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(isWide = true, telemetry = telemetry),
                    ) {
                        Text("Cyberpunk World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertExists()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS 60")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status", useUnmergedTree = true).assertTextEquals("SIM OK")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true).assertTextEquals("AHERN")

        val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
        val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip must stay horizontally inside the adaptive rail bounds " +
                "(strip=${telemetryBounds.left}..${telemetryBounds.right}, rail=${railBounds.left}..${railBounds.right})",
            telemetryBounds.left >= railBounds.left && telemetryBounds.right <= railBounds.right,
        )
        assertTrue("Telemetry strip must have positive height", telemetryBounds.height > 0.dp)
        assertTrue(
            "Telemetry strip must stay vertically inside the rail bounds without clipping " +
                "(strip=${telemetryBounds.top}..${telemetryBounds.bottom}, rail=${railBounds.top}..${railBounds.bottom})",
            telemetryBounds.top >= railBounds.top && telemetryBounds.bottom <= railBounds.bottom + 0.5.dp,
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()

        // All navigation tabs remain intact with >= 48dp touch height and sit above the telemetry strip
        var previousTabBottom = railBounds.top
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} width ${tabBounds.width} must stay inside rail width ${railBounds.width}",
                tabBounds.width <= railBounds.width,
            )
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} (${tabBounds.top}) must not overlap previous item ($previousTabBottom)",
                tabBounds.top >= previousTabBottom - 0.5.dp,
            )
            previousTabBottom = tabBounds.bottom
        }
        assertTrue(
            "Telemetry strip (${telemetryBounds.top}) must sit below the last tab ($previousTabBottom)",
            telemetryBounds.top >= previousTabBottom - 0.5.dp,
        )

        // Disconnected / null telemetry falls back gracefully without crashing
        composeRule.runOnUiThread { telemetry = null }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS —")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status", useUnmergedTree = true).assertTextEquals("OFFLINE")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true).assertTextEquals("—")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeCompactHeight360dp_rendersMergedHeaderTabsAndTelemetryWithAccurateOverflow() {
        assertCompactLandscapeCyberpunkRail(viewportWidthDp = 800, viewportHeightDp = 360)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeCompactHeight390dp_rendersMergedHeaderTabsAndTelemetryWithAccurateOverflow() {
        assertCompactLandscapeCyberpunkRail(viewportWidthDp = 844, viewportHeightDp = 390)
    }

    private fun assertCompactLandscapeCyberpunkRail(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
    ) {
        val telemetry = ShellTelemetrySummary(
            fps = 55,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = true,
                            telemetry = telemetry,
                        ),
                    ) {
                        Text("Cyberpunk Landscape")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertExists()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertExists()
        composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()

        val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged header height ${headerBounds.height} must be >= 48.dp at ${viewportHeightDp}dp viewport",
            headerBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Merged header must stay horizontally inside rail bounds " +
                "(header=${headerBounds.left}..${headerBounds.right}, rail=${railBounds.left}..${railBounds.right})",
            headerBounds.left >= railBounds.left && headerBounds.right <= railBounds.right,
        )

        var previousBottom = headerBounds.bottom
        for (dest in NavDestination.ALL_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp at ${viewportHeightDp}dp viewport",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} width ${tabBounds.width} must stay inside rail width ${railBounds.width}",
                tabBounds.width <= railBounds.width,
            )
            assertTrue(
                "Cyberpunk rail tab ${dest.testTagKey} (${tabBounds.top}) must not overlap previous item ($previousBottom)",
                tabBounds.top >= previousBottom - 0.5.dp,
            )
            previousBottom = tabBounds.bottom
        }

        val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip must stay horizontally inside rail bounds at ${viewportHeightDp}dp viewport",
            telemetryBounds.left >= railBounds.left && telemetryBounds.right <= railBounds.right,
        )
        assertTrue("Telemetry strip must have positive height at ${viewportHeightDp}dp viewport", telemetryBounds.height > 0.dp)
        assertTrue(
            "Telemetry strip (${telemetryBounds.top}) must sit below the last tab ($previousBottom) without overlap",
            telemetryBounds.top >= previousBottom - 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").performScrollTo()
        composeRule.waitForIdle()
        repeat(3) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertIsDisplayed()
        val revealedTelemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
        assertTrue(
            "Scrolled telemetry strip must stay vertically inside rail bounds at ${viewportHeightDp}dp viewport " +
                "(strip=${revealedTelemetryBounds.top}..${revealedTelemetryBounds.bottom}, rail=${railBounds.top}..${railBounds.bottom})",
            revealedTelemetryBounds.top >= railBounds.top - 0.5.dp &&
                revealedTelemetryBounds.bottom <= railBounds.bottom + 0.5.dp,
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertExists()
    }

    @Test
    fun cyberpunkRailChromeBudget_preservesMergedHeaderFloorAndFits800dpWithoutScroll() {
        val standardBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
        )
        assertEquals(0.dp, standardBudget.baseHeaderHeight)
        // 3dp accent + (20dp chrome + 48dp 3x16dp rows + 48dp pause toggle + 2dp outer gap) + 8dp rail gaps = 129dp
        assertEquals(129.dp, standardBudget.extraFixedHeight)

        val pausedStandardBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            isTelemetryPaused = true,
        )
        assertEquals(0.dp, pausedStandardBudget.baseHeaderHeight)
        // Paused adds 6dp badge padding + 16dp labelSmall line + 2dp outer gap = +24dp => 153dp
        assertEquals(153.dp, pausedStandardBudget.extraFixedHeight)

        // Negative, unspecified, or non-finite outerItemGap sanitizes to 0.dp.
        val zeroGapLive = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            outerItemGap = 0.dp,
        )
        assertEquals(127.dp, zeroGapLive.extraFixedHeight)
        assertEquals(
            zeroGapLive,
            resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                outerItemGap = (-4).dp,
            ),
        )
        assertEquals(
            zeroGapLive,
            resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                outerItemGap = Dp.Unspecified,
            ),
        )
        assertEquals(
            zeroGapLive,
            resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                outerItemGap = Dp.Infinity,
            ),
        )

        val tabletMetrics = computeFitRailMetrics(
            availableHeight = 785.dp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = standardBudget.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = standardBudget.minHeaderHeight,
            extraFixedHeight = standardBudget.extraFixedHeight,
        )
        assertFalse("800dp tablet rail must fit without scrolling", tabletMetrics.requiresScroll)
        assertTrue("800dp tablet tab height must be >= 48.dp", tabletMetrics.itemHeight >= 48.dp)

        val mergedBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        assertEquals(48.dp, mergedBudget.baseHeaderHeight)
        assertEquals(48.dp, mergedBudget.minHeaderHeight)
        assertEquals(134.dp, mergedBudget.extraFixedHeight)

        val pausedMergedBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
            isTelemetryPaused = true,
        )
        assertEquals(48.dp, pausedMergedBudget.baseHeaderHeight)
        assertEquals(48.dp, pausedMergedBudget.minHeaderHeight)
        assertEquals(158.dp, pausedMergedBudget.extraFixedHeight)

        for (viewportHeight in listOf(360.dp, 390.dp)) {
            val compactMetrics = computeFitRailMetrics(
                availableHeight = viewportHeight - 15.dp,
                itemCount = NavDestination.ALL_ITEMS.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = mergedBudget.baseHeaderHeight,
                baseGap = 4.dp,
                minHeaderHeight = mergedBudget.minHeaderHeight,
                extraFixedHeight = mergedBudget.extraFixedHeight,
            )
            assertTrue("Compact $viewportHeight rail must require scroll", compactMetrics.requiresScroll)
            assertEquals("Merged header must preserve 48.dp floor at $viewportHeight", 48.dp, compactMetrics.headerHeight)
            assertEquals("Tabs must preserve 48.dp floor at $viewportHeight", 48.dp, compactMetrics.itemHeight)
        }
    }

    @Test
    fun compactCyberpunkBar_rendersCleanlyWithoutRailTelemetry() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(isWide = false, telemetry = null),
                    ) {
                        Text("Cyberpunk Compact")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_bar").assertExists()
        composeRule.onNodeWithTag("shell_cyberpunk_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertDoesNotExist()
    }

    @Test
    fun cyberpunkElevationHierarchy_alignsChamferCardsShellChromeAndFloatingPanels() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra)

            assertEquals("Cyberpunk shadowPolicy must be ELEVATED for ${palette.key}", ShadowPolicy.ELEVATED, look.shadowPolicy)
            assertEquals("Cyberpunk cardElevation must be 2.dp for ${palette.key}", 2.dp, look.cardElevation)

            val shellChromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
            assertEquals("Cyberpunk shell chrome elevation must match cardElevation", 2.dp, shellChromeElevation)

            val panelElevation = chromeElevationFor(
                shadowPolicy = look.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 4.dp,
            )
            assertTrue(
                "Floating tool panels (${panelElevation.shadow}) must sit above chamfered cards ($shellChromeElevation)",
                panelElevation.shadow > shellChromeElevation && shellChromeElevation > 0.dp,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCompactLandscapeCyberpunkRail_rendersContrastVerifiedRailDividerWhenHeaderMerged() {
        val regressionPaletteKeys = listOf("noir", "cyberv", "vaporwave", "solarpunk", "aero", "liquid_glass")
        var activePaletteKey by mutableStateOf(regressionPaletteKeys.first())
        var compactHeight by mutableStateOf(true)
        var composeView: View? = null

        composeRule.setContent {
            composeView = LocalView.current
            val palette = Palettes.byKey(activePaletteKey)
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 800.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            telemetry = null,
                            isCompactHeight = compactHeight,
                            viewportWidthDp = 800.dp,
                        ),
                    ) {
                        Text("Cyberpunk Wide Compact")
                    }
                }
            }
        }

        for (paletteKey in regressionPaletteKeys) {
            composeRule.runOnUiThread {
                activePaletteKey = paletteKey
                compactHeight = true
            }
            composeRule.waitForIdle()

            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val expectedDivider = resolveCyberpunkShellChromeColors(cs).railDivider

            val dividerNode = composeRule.onNodeWithTag("shell_cyberpunk_compact_rail_divider")
            val _ = dividerNode.assertExists()

            val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
            val dividerBounds = dividerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "$paletteKey: compact rail divider must stay within rail bounds",
                dividerBounds.left >= railBounds.left && dividerBounds.right <= railBounds.right,
            )
            assertTrue("$paletteKey: compact rail divider must have positive height", dividerBounds.height > 0.dp)

            val hostView = requireNotNull(composeView) { "$paletteKey: compose host view must be attached" }
            val dividerPx = dividerNode.fetchSemanticsNode().boundsInRoot
            val bitmap = Bitmap.createBitmap(hostView.width, hostView.height, Bitmap.Config.ARGB_8888)
            composeRule.runOnUiThread {
                hostView.draw(Canvas(bitmap))
            }
            val sampleX = ((dividerPx.left + dividerPx.right) / 2f).toInt().coerceIn(0, bitmap.width - 1)
            val sampleY = ((dividerPx.top + dividerPx.bottom) / 2f).toInt().coerceIn(0, bitmap.height - 1)
            val centerPixel = bitmap.getPixel(sampleX, sampleY)
            bitmap.recycle()

            assertEquals(
                "$paletteKey: compact rail header divider must render cyberpunkChrome.railDivider",
                expectedDivider.toArgb(),
                centerPixel,
            )
            val renderedContrast = ColorContrast.contrastRatio(Color(centerPixel), cs.surfaceContainerLowest.copy(alpha = 1f))
            assertTrue(
                "$paletteKey: rendered compact rail divider contrast ${"%.2f".format(renderedContrast)}:1 must be >= 3.0:1",
                renderedContrast >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        // When mergeHeaderIntoRail is inactive (non-compact wide viewport), compact rail divider is omitted.
        composeRule.runOnUiThread { compactHeight = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_cyberpunk_compact_rail_divider").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactHeightLandscape560To719dp_rendersLiveTelemetryAndDisconnectedFallbackWithoutClippingTabs() {
        var viewportWidthDp by mutableStateOf(560.dp)
        var connected by mutableStateOf(true)
        val liveSummary = ShellTelemetrySummary(
            fps = 58,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )
        val disconnectedSummary = ShellTelemetrySummary(
            fps = null,
            simStatus = "OFFLINE",
            regionName = null,
            connectionState = ConnectionState.DISCONNECTED,
        )

        composeRule.setContent {
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = viewportWidthDp,
                keypadActive = LocalKeypadMode.current.isKeypadActive,
            )
            val telemetryEnabled = shouldCollectShellTelemetry(
                navChrome = NavChrome.CYBERPUNK,
                compactPolicy = compactPolicy,
                desktopModeEnabled = false,
                keypadActive = LocalKeypadMode.current.isKeypadActive,
            )
            val resolvedTelemetry = if (telemetryEnabled) {
                if (connected) liveSummary else disconnectedSummary
            } else {
                null
            }
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = viewportWidthDp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidthDp,
                            telemetry = resolvedTelemetry,
                        ),
                    ) {
                        Text("Cyberpunk Compact Landscape")
                    }
                }
            }
        }

        for (width in listOf(560.dp, 640.dp, 719.dp)) {
            composeRule.runOnUiThread {
                viewportWidthDp = width
                connected = true
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail").assertExists()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertExists()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS 58")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status", useUnmergedTree = true).assertTextEquals("SIM OK")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true).assertTextEquals("AHERN")

            val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
            val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
            assertTrue(
                "Telemetry strip must stay horizontally inside rail bounds at $width",
                telemetryBounds.left >= railBounds.left && telemetryBounds.right <= railBounds.right,
            )
            assertTrue("Telemetry strip must have positive height at $width", telemetryBounds.height > 0.dp)

            var previousBottom = railBounds.top
            for (dest in NavDestination.ALL_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "Cyberpunk rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp at $width",
                    tabBounds.height >= 47.5.dp,
                )
                assertTrue(
                    "Cyberpunk rail tab ${dest.testTagKey} width ${tabBounds.width} must stay inside rail width ${railBounds.width} at $width",
                    tabBounds.width <= railBounds.width,
                )
                assertTrue(
                    "Cyberpunk rail tab ${dest.testTagKey} (${tabBounds.top}) must not overlap previous item ($previousBottom) at $width",
                    tabBounds.top >= previousBottom - 0.5.dp,
                )
                previousBottom = tabBounds.bottom
            }
            assertTrue(
                "Telemetry strip (${telemetryBounds.top}) must sit below the last tab ($previousBottom) at $width",
                telemetryBounds.top >= previousBottom - 0.5.dp,
            )

            // Disconnected session at the same compact landscape viewport renders OFFLINE fallbacks.
            composeRule.runOnUiThread { connected = false }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS —")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status", useUnmergedTree = true).assertTextEquals("OFFLINE")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true).assertTextEquals("—")
        }
    }

    @Test
    fun keypadActiveOnCompactLandscape640x360_disablesRailAndTelemetryCollection() {
        var observedTelemetryEnabled = true
        var observedUseStartRail = true

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
            ) {
                val keypadActive = LocalKeypadMode.current.isKeypadActive
                val compactPolicy = resolveShellCompactHeightPolicy(
                    isWide = false,
                    isCompactHeight = true,
                    windowWidthDp = 640.dp,
                    keypadActive = keypadActive,
                )
                observedUseStartRail = compactPolicy.useStartRail
                observedTelemetryEnabled = shouldCollectShellTelemetry(
                    navChrome = NavChrome.CYBERPUNK,
                    compactPolicy = compactPolicy,
                    desktopModeEnabled = false,
                    keypadActive = keypadActive,
                )
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                                telemetry = if (observedTelemetryEnabled) {
                                    ShellTelemetrySummary(
                                        fps = 60,
                                        simStatus = "SIM OK",
                                        regionName = "Ahern",
                                        connectionState = ConnectionState.CONNECTED,
                                    )
                                } else {
                                    null
                                },
                            ),
                        ) {
                            Text("Cyberpunk Keypad")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse("Keypad mode must suppress start rail at 640x360dp", observedUseStartRail)
        assertFalse("Keypad mode must keep telemetry collection disabled at 640x360dp", observedTelemetryEnabled)
        composeRule.onNodeWithTag("shell_cyberpunk_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compressedLandscapeCyberpunkRail_rendersFullUppercaseLabelsWithoutTruncationAt89dpWidth() {
        assertCompressedRailLabelsUnclipped(
            viewports = listOf(800 to 360, 844 to 390),
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compressedLandscapeCyberpunkRail_rtlPreservesBoundsAndUnclippedLabels() {
        assertCompressedRailLabelsUnclipped(
            viewports = listOf(800 to 360, 844 to 390),
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    private fun assertCompressedRailLabelsUnclipped(
        viewports: List<Pair<Int, Int>>,
        layoutDirection: LayoutDirection,
    ) {
        var viewportWidthDp by mutableStateOf(viewports.first().first)
        var viewportHeightDp by mutableStateOf(viewports.first().second)
        val telemetry = ShellTelemetrySummary(
            fps = 58,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyberv"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = true,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidthDp.dp,
                                telemetry = telemetry,
                            ),
                        ) {
                            Text("Cyberpunk Compressed")
                        }
                    }
                }
            }
        }

        for ((widthDp, heightDp) in viewports) {
            composeRule.runOnUiThread {
                viewportWidthDp = widthDp
                viewportHeightDp = heightDp
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
            assertEquals(
                "Cyberpunk rail base width must stay at 89.dp at 1.0x font scale ($widthDp x $heightDp, $layoutDirection)",
                89f,
                railBounds.width.value,
                0.5f,
            )
            if (layoutDirection == LayoutDirection.Rtl) {
                assertTrue(
                    "RTL rail must sit on the right edge of the viewport (railRight=${railBounds.right}, viewport=$widthDp)",
                    railBounds.right.value >= widthDp - 0.5f,
                )
            } else {
                assertTrue(
                    "LTR rail must sit on the left edge of the viewport (railLeft=${railBounds.left})",
                    railBounds.left.value <= 0.5f,
                )
            }

            val headerBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
            assertTrue(
                "Merged header must stay inside rail bounds in $layoutDirection",
                headerBounds.left >= railBounds.left - 0.5.dp && headerBounds.right <= railBounds.right + 0.5.dp,
            )
            assertTrue("Merged header height ${headerBounds.height} must be >= 48.dp", headerBounds.height >= 47.5.dp)

            var previousBottom = headerBounds.bottom
            for (dest in NavDestination.ALL_ITEMS) {
                val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                val tabBounds = tabNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "Tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                    tabBounds.height >= 47.5.dp,
                )
                assertTrue(
                    "Tab ${dest.testTagKey} must stay inside rail bounds in $layoutDirection",
                    tabBounds.left >= railBounds.left - 0.5.dp && tabBounds.right <= railBounds.right + 0.5.dp,
                )
                assertTrue(
                    "Tab ${dest.testTagKey} (${tabBounds.top}) must not overlap previous item ($previousBottom)",
                    tabBounds.top >= previousBottom - 0.5.dp,
                )
                previousBottom = tabBounds.bottom

                val layouts = mutableListOf<TextLayoutResult>()
                val getLayoutAction = tabNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
                assertTrue(
                    "Tab ${dest.testTagKey} must expose GetTextLayoutResult",
                    getLayoutAction?.action?.invoke(layouts) == true && layouts.isNotEmpty(),
                )
                val labelLayout = layouts.first()
                assertEquals(
                    "Compressed tab ${dest.testTagKey} label must render on a single line at ${widthDp}x${heightDp}dp",
                    1,
                    labelLayout.lineCount,
                )
                assertFalse(
                    "Compressed tab ${dest.testTagKey} label '${labelLayout.layoutInput.text}' must not overflow or ellipsize at ${widthDp}x${heightDp}dp",
                    labelLayout.hasVisualOverflow,
                )
            }

            val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
            assertTrue(
                "Telemetry strip must stay horizontally inside rail bounds in $layoutDirection",
                telemetryBounds.left >= railBounds.left - 0.5.dp && telemetryBounds.right <= railBounds.right + 0.5.dp,
            )
            assertTrue(
                "Telemetry strip (${telemetryBounds.top}) must sit below the last tab ($previousBottom)",
                telemetryBounds.top >= previousBottom - 0.5.dp,
            )
        }
    }

    @Test
    fun cyberpunkRailChromeBudget_scalesExtraFixedHeightWithFontScale() {
        val defaultBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
        )
        val subUnityBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 0.85f,
        )
        val unityBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.0f,
        )
        val nonFiniteBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = Float.NaN,
        )
        assertEquals(defaultBudget, subUnityBudget)
        assertEquals(defaultBudget, unityBudget)
        assertEquals(defaultBudget, nonFiniteBudget)

        val scale15Standard = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.5f,
        )
        val scale20Standard = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 2.0f,
        )
        // Default 16dp labelSmall lineHeight, 20dp strip chrome, 48dp pause toggle + 2dp outerItemGap:
        // 1.5x live => 20 + ceil(16 * 3 * 2 * 1.5) + 50 = 214dp strip => 3 + 214 + 8 = 225dp
        // 2.0x live => 20 + ceil(16 * 3 * 2 * 2.0) + 50 = 262dp strip => 3 + 262 + 8 = 273dp
        assertEquals(225.dp, scale15Standard.extraFixedHeight)
        assertEquals(273.dp, scale20Standard.extraFixedHeight)

        val scale15Merged = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
            fontScale = 1.5f,
        )
        val scale20Merged = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
            fontScale = 2.0f,
        )
        assertEquals(230.dp, scale15Merged.extraFixedHeight)
        assertEquals(278.dp, scale20Merged.extraFixedHeight)

        // Paused adds 6dp badge vertical padding + ceil(labelLineHeight * fontScale) + 2dp outerItemGap:
        // 1.0x paused => 129 + 24 = 153dp, 1.5x paused => 225 + 32 = 257dp, 2.0x paused => 273 + 40 = 313dp
        val scale10Paused = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.0f,
            isTelemetryPaused = true,
        )
        val scale15Paused = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.5f,
            isTelemetryPaused = true,
        )
        val scale20Paused = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 2.0f,
            isTelemetryPaused = true,
        )
        assertEquals(153.dp, scale10Paused.extraFixedHeight)
        assertEquals(257.dp, scale15Paused.extraFixedHeight)
        assertEquals(313.dp, scale20Paused.extraFixedHeight)

        // Large Type (labelSmall.lineHeight = 22.sp) reserves 264dp live / 305dp paused at 1.5x
        // and 330dp live / 382dp paused at 2.0x.
        val largeType15 = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.5f,
            labelLineHeight = 22.dp,
            stripChromeHeight = 16.dp,
        )
        val largeType20 = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 2.0f,
            labelLineHeight = 22.dp,
            stripChromeHeight = 16.dp,
        )
        val largeType15Paused = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 1.5f,
            labelLineHeight = 22.dp,
            stripChromeHeight = 16.dp,
            isTelemetryPaused = true,
        )
        val largeType20Paused = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
            fontScale = 2.0f,
            labelLineHeight = 22.dp,
            stripChromeHeight = 16.dp,
            isTelemetryPaused = true,
        )
        assertEquals(264.dp, largeType15.extraFixedHeight - 11.dp)
        assertEquals(330.dp, largeType20.extraFixedHeight - 11.dp)
        assertEquals(305.dp, largeType15Paused.extraFixedHeight - 11.dp)
        assertEquals(382.dp, largeType20Paused.extraFixedHeight - 11.dp)

        // At an intermediate available height where 1.0x fits without compression,
        // 1.5x and 2.0x scaled budgets trigger compression / scrolling earlier.
        val heightDp = 640.dp
        val metrics10 = computeFitRailMetrics(
            availableHeight = heightDp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = unityBudget.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = unityBudget.minHeaderHeight,
            extraFixedHeight = unityBudget.extraFixedHeight,
        )
        val metrics15 = computeFitRailMetrics(
            availableHeight = heightDp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = scale15Standard.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = scale15Standard.minHeaderHeight,
            extraFixedHeight = scale15Standard.extraFixedHeight,
        )
        val metrics20 = computeFitRailMetrics(
            availableHeight = heightDp,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = 66.dp,
            baseHeaderHeight = scale20Standard.baseHeaderHeight,
            baseGap = 4.dp,
            minHeaderHeight = scale20Standard.minHeaderHeight,
            extraFixedHeight = scale20Standard.extraFixedHeight,
        )
        assertTrue(
            "1.5x budget must compress at least as aggressively as 1.0x (1.5x=${metrics15.itemHeight}, 1.0x=${metrics10.itemHeight})",
            metrics15.itemHeight <= metrics10.itemHeight,
        )
        assertTrue(
            "2.0x budget must trigger compression or scrolling at $heightDp",
            metrics20.compressionPass > 0 || metrics20.requiresScroll,
        )
        assertTrue("2.0x tabs must keep >= 48.dp touch height", metrics20.itemHeight >= 48.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun standardFontTelemetryBudgetRemainsSingleLineEvenForLongRegionNames() {
        var telemetry by mutableStateOf(
            ShellTelemetrySummary(
                fps = 120,
                simStatus = "SIM WARN",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(isWide = true, telemetry = telemetry),
                        ) {
                            Text("Cyberpunk Default Font")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val railNode = composeRule.onNodeWithTag("shell_cyberpunk_rail")
        val telemetryNode = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry")
        val before = telemetryNode.getUnclippedBoundsInRoot()
        val longRegion = "Long Region Name With Several Words"
        composeRule.runOnUiThread { telemetry = telemetry.copy(regionName = longRegion) }
        composeRule.waitForIdle()
        val after = telemetryNode.getUnclippedBoundsInRoot()
        val railBounds = railNode.getUnclippedBoundsInRoot()
        assertEquals(89f, railBounds.width.value, 0.5f)
        assertEquals("Default-font fixed telemetry budget must not grow with a long name", before.height.value, after.height.value, 0.5f)
        assertTrue(after.bottom <= railBounds.bottom + 0.5.dp)
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()

        val regionLayouts = mutableListOf<TextLayoutResult>()
        val action = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region", useUnmergedTree = true)
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue(action?.action?.invoke(regionLayouts) == true)
        assertEquals(1, regionLayouts.single().lineCount)
        assertEquals(1, regionLayouts.single().layoutInput.maxLines)
        val resources = ApplicationProvider.getApplicationContext<TestLinkpointApp>().resources
        val _ = telemetryNode.assertContentDescriptionEquals(
            formatCyberpunkRailTelemetryAccessibility(resources, telemetry),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeFontScaleCyberpunkRail_keepsTelemetryInsideRailBoundsWithoutClippingTabs() {
        var activeFontScale by mutableFloatStateOf(1.5f)
        val connectedTelemetry = ShellTelemetrySummary(
            fps = 120,
            simStatus = "SIM WARN",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )
        val offlineTelemetry = ShellTelemetrySummary(
            fps = 0,
            simStatus = "",
            regionName = "",
            connectionState = ConnectionState.DISCONNECTED,
        )
        var activeTelemetry by mutableStateOf(connectedTelemetry)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 840.dp, height = 620.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(isWide = true, telemetry = activeTelemetry),
                        ) {
                            Text("Cyberpunk Large Font")
                        }
                    }
                }
            }
        }

        val telemetryScenarios = listOf(
            "connected" to connectedTelemetry,
            "offline" to offlineTelemetry,
        )
        val telemetryTags = listOf(
            "shell_cyberpunk_telemetry_fps",
            "shell_cyberpunk_telemetry_status",
            "shell_cyberpunk_telemetry_region",
        )

        for (scale in listOf(1.5f, 2.0f)) {
            for ((scenarioName, scenarioTelemetry) in telemetryScenarios) {
                composeRule.runOnUiThread {
                    activeFontScale = scale
                    activeTelemetry = scenarioTelemetry
                }
                composeRule.waitForIdle()

                val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
                assertTrue(
                    "Cyberpunk rail width (${railBounds.width}) must expand beyond 89.dp and stay <= 220.dp at ${scale}x ($scenarioName)",
                    railBounds.width > 89.dp && railBounds.width <= SHELL_TEXT_RAIL_MAX_WIDTH + 0.5.dp,
                )
                if (scale >= 2.0f) {
                    assertTrue(
                        "Cyberpunk rail width (${railBounds.width}) must expand beyond 148.dp cap at ${scale}x ($scenarioName)",
                        railBounds.width > SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
                    )
                }
                val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
                assertTrue(
                    "Telemetry strip must stay horizontally inside rail bounds at ${scale}x fontScale ($scenarioName)",
                    telemetryBounds.left >= railBounds.left - 0.5.dp && telemetryBounds.right <= railBounds.right + 0.5.dp,
                )
                assertTrue("Telemetry strip must have positive height at ${scale}x fontScale ($scenarioName)", telemetryBounds.height > 0.dp)

                var previousBottom = railBounds.top
                for (dest in NavDestination.ALL_ITEMS) {
                    val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                    val tabBounds = tabNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "Tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp at ${scale}x fontScale ($scenarioName)",
                        tabBounds.height >= 47.5.dp,
                    )
                    assertTrue(
                        "Tab ${dest.testTagKey} must stay inside rail bounds at ${scale}x fontScale ($scenarioName)",
                        tabBounds.left >= railBounds.left - 0.5.dp && tabBounds.right <= railBounds.right + 0.5.dp,
                    )
                    assertTrue(
                        "Tab ${dest.testTagKey} (${tabBounds.top}) must not overlap previous item ($previousBottom) at ${scale}x fontScale ($scenarioName)",
                        tabBounds.top >= previousBottom - 0.5.dp,
                    )
                    previousBottom = tabBounds.bottom

                    val tabLayouts = mutableListOf<TextLayoutResult>()
                    val getTabLayout = tabNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
                    assertTrue(
                        "Tab ${dest.testTagKey} must expose GetTextLayoutResult at ${scale}x ($scenarioName)",
                        getTabLayout?.action?.invoke(tabLayouts) == true && tabLayouts.isNotEmpty(),
                    )
                    val tabLayout = tabLayouts.first()
                    assertFalse(
                        "Tab ${dest.testTagKey} label '${tabLayout.layoutInput.text}' must not visually overflow at ${scale}x ($scenarioName)",
                        tabLayout.hasVisualOverflow,
                    )
                }
                assertTrue(
                    "Telemetry strip (${telemetryBounds.top}) must sit below the last tab ($previousBottom) at ${scale}x fontScale ($scenarioName)",
                    telemetryBounds.top >= previousBottom - 0.5.dp,
                )

                for (tag in telemetryTags) {
                    val telemetryTextNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    val telemetryLayouts = mutableListOf<TextLayoutResult>()
                    val getTelemetryLayout = telemetryTextNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
                    assertTrue(
                        "Telemetry node $tag must expose GetTextLayoutResult at ${scale}x ($scenarioName)",
                        getTelemetryLayout?.action?.invoke(telemetryLayouts) == true && telemetryLayouts.isNotEmpty(),
                    )
                    val telemetryLayout = telemetryLayouts.first()
                    assertFalse(
                        "Telemetry node $tag text '${telemetryLayout.layoutInput.text}' must not visually overflow at ${scale}x ($scenarioName)",
                        telemetryLayout.hasVisualOverflow,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactCyberpunkBar_overflowFadeMatchesSurfaceContainerLowestInLtrAndRtl() {
        val palette = Palettes.requireByKey("cyber_ice")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                telemetry = null,
                            ),
                        ) {
                            Text("Cyberpunk Compact Overflow")
                        }
                    }
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { layoutDirection = direction }
            composeRule.waitForIdle()

            val barBounds = composeRule.onNodeWithTag("shell_cyberpunk_bar").getUnclippedBoundsInRoot()
            val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
            val _ = overflowEndNode.assertIsDisplayed()
            val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
            assertTrue(
                "$direction: overflow fade ($overflowEndBounds) must sit inside compact bar bounds ($barBounds)",
                overflowEndBounds.left >= barBounds.left - 0.5.dp &&
                    overflowEndBounds.right <= barBounds.right + 0.5.dp &&
                    overflowEndBounds.top >= barBounds.top - 0.5.dp &&
                    overflowEndBounds.bottom <= barBounds.bottom + 0.5.dp,
            )
            if (direction == LayoutDirection.Rtl) {
                assertTrue(
                    "RTL overflow end fade must align to the left edge of the compact bar",
                    abs(overflowEndBounds.left.value - barBounds.left.value) <= 2.dp.value,
                )
            } else {
                assertTrue(
                    "LTR overflow end fade must align to the right edge of the compact bar",
                    abs(overflowEndBounds.right.value - barBounds.right.value) <= 2.dp.value,
                )
            }

            val rootView = requireNotNull(hostView) { "$direction: compose host view must be attached" }
            val overflowRect = overflowEndNode.fetchSemanticsNode().boundsInRoot
            val fullBitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
            composeRule.runOnUiThread {
                rootView.draw(Canvas(fullBitmap))
            }
            val sampleXFraction = if (direction == LayoutDirection.Rtl) 0.12f else 0.88f
            val sampleX = (overflowRect.left + overflowRect.width * sampleXFraction)
                .roundToInt()
                .coerceIn(0, fullBitmap.width - 1)
            val sampleY = (overflowRect.top + overflowRect.height * 0.2f)
                .roundToInt()
                .coerceIn(0, fullBitmap.height - 1)
            val sampledColor = Color(fullBitmap.getPixel(sampleX, sampleY))
            fullBitmap.recycle()

            val distToLowest = colorDistance(sampledColor, scheme.surfaceContainerLowest)
            val distToSurface = colorDistance(sampledColor, scheme.surface)
            assertTrue(
                "$direction: compact bar overflow fade pixel ($sampledColor) must match surfaceContainerLowest " +
                    "(${scheme.surfaceContainerLowest}, dist=$distToLowest) closer than surface " +
                    "(${scheme.surface}, dist=$distToSurface)",
                distToLowest <= 0.08f && distToLowest <= distToSurface,
            )
        }
    }

    private fun colorDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }

    @Test
    fun resolveShellTabBadgeClearance_scalesTopClearanceWithFontScaleAndClampsInvalidInputs() {
        val defaultClearance = resolveShellTabBadgeClearance()
        val unityClearance = resolveShellTabBadgeClearance(fontScale = 1.0f)
        val subUnityClearance = resolveShellTabBadgeClearance(fontScale = 0.85f)
        val nanClearance = resolveShellTabBadgeClearance(fontScale = Float.NaN)
        val infClearance = resolveShellTabBadgeClearance(fontScale = Float.POSITIVE_INFINITY)

        assertEquals(5.dp, defaultClearance.top)
        assertEquals(8.dp, defaultClearance.end)
        assertEquals(defaultClearance, unityClearance)
        assertEquals(defaultClearance, subUnityClearance)
        assertEquals(defaultClearance, nanClearance)
        assertEquals(defaultClearance, infClearance)

        val scale13 = resolveShellTabBadgeClearance(fontScale = 1.3f)
        val scale15 = resolveShellTabBadgeClearance(fontScale = 1.5f)
        val scale20 = resolveShellTabBadgeClearance(fontScale = 2.0f)
        assertTrue("1.3x top clearance (${scale13.top}) must exceed 1.0x (${defaultClearance.top})", scale13.top > defaultClearance.top)
        assertTrue("1.5x top clearance (${scale15.top}) must exceed 1.3x (${scale13.top})", scale15.top > scale13.top)
        assertTrue("2.0x top clearance (${scale20.top}) must exceed 1.5x (${scale15.top})", scale20.top > scale15.top)
        assertEquals(9.dp, scale15.top)
        assertEquals(13.dp, scale20.top)
        assertEquals(8.dp, resolveShellTabBadgeClearance(fontScale = 1.5f, iconSize = 20.dp, badgeCount = 120).end)
        assertEquals(8.dp, resolveShellTabBadgeClearance(fontScale = 1.0f, iconSize = 18.dp, badgeCount = 120).end)
    }

    @Test
    fun resolveShellTabBadgeClearance_expandsEndClearanceForCompactIconsAndMultiDigitBadges() {
        val singleDigit = resolveShellTabBadgeClearance(fontScale = 1.0f, iconSize = 16.dp, badgeCount = 3)
        val twoDigit = resolveShellTabBadgeClearance(fontScale = 1.0f, iconSize = 16.dp, badgeCount = 42)
        val overflow = resolveShellTabBadgeClearance(fontScale = 1.0f, iconSize = 16.dp, badgeCount = 120)
        val overflowScaled15 = resolveShellTabBadgeClearance(fontScale = 1.5f, iconSize = 16.dp, badgeCount = 120)
        val overflowScaled20 = resolveShellTabBadgeClearance(fontScale = 2.0f, iconSize = 16.dp, badgeCount = 120)

        assertEquals(5.dp, singleDigit.top)
        assertEquals(16.dp, singleDigit.end)
        assertEquals(5.dp, twoDigit.top)
        assertTrue("2-digit compact clearance (${twoDigit.end}) must exceed single-digit (${singleDigit.end})", twoDigit.end > singleDigit.end)
        assertEquals(5.dp, overflow.top)
        assertTrue("99+ compact clearance (${overflow.end}) must exceed 2-digit (${twoDigit.end})", overflow.end > twoDigit.end)
        assertTrue("1.5x 99+ compact clearance (${overflowScaled15.end}) must exceed 1.0x (${overflow.end})", overflowScaled15.end > overflow.end)
        assertTrue("1.5x 99+ compact clearance (${overflowScaled15.end}) must stay capped <= 32.dp", overflowScaled15.end <= 32.dp)
        assertEquals(32.dp, overflowScaled20.end)
    }

    @Test
    fun hasAbbreviatedRailLabel_matchesOnlyAbbreviatedRailDestinations() {
        assertTrue(hasAbbreviatedRailLabel(NavDestination.INVENTORY))
        assertTrue(hasAbbreviatedRailLabel(NavDestination.MUTE_LIST))
        assertTrue(hasAbbreviatedRailLabel(NavDestination.TRANSACTIONS))

        // Longer or distinct non-abbreviated rail labels must remain untouched.
        assertFalse(hasAbbreviatedRailLabel(NavDestination.WORLD))
        assertFalse(hasAbbreviatedRailLabel(NavDestination.FRIENDS))
        assertFalse(hasAbbreviatedRailLabel(NavDestination.CHAT))
        assertFalse(hasAbbreviatedRailLabel(NavDestination.MAP))
        assertFalse(hasAbbreviatedRailLabel(NavDestination.MORE))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compressedLandscapeCyberpunkRail_badgesStayInsideClippedTabsInLtrAndRtl() {
        val badgedDestinations = mapOf(
            NavDestination.CHAT to 3,
            NavDestination.FRIENDS to 12,
            NavDestination.INVENTORY to 120,
            NavDestination.MUTE_LIST to 2,
            NavDestination.TRANSACTIONS to 5,
        )
        var viewportWidthDp by mutableIntStateOf(800)
        var viewportHeightDp by mutableIntStateOf(360)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        val telemetry = ShellTelemetrySummary(
            fps = 58,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyberv"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = true,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidthDp.dp,
                                telemetry = telemetry,
                                destinationBadges = badgedDestinations,
                            ),
                        ) {
                            Text("Cyberpunk Compressed Badges")
                        }
                    }
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for ((widthDp, heightDp) in listOf(800 to 360, 844 to 390)) {
                composeRule.runOnUiThread {
                    layoutDirection = direction
                    viewportWidthDp = widthDp
                    viewportHeightDp = heightDp
                }
                composeRule.waitForIdle()

                val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
                assertEquals(
                    "Cyberpunk rail base width must stay at 89.dp with badges (${widthDp}x${heightDp}dp, $direction)",
                    89f,
                    railBounds.width.value,
                    0.5f,
                )

                for (dest in badgedDestinations.keys) {
                    val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                    val badgeBounds = composeRule
                        .onNodeWithTag("nav_tab_badge_${dest.testTagKey}", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Compressed rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                        tabBounds.height >= 47.5.dp,
                    )
                    assertTrue(
                        "$direction ${widthDp}x${heightDp}dp: badge ${dest.testTagKey} ($badgeBounds) must stay inside tab bounds ($tabBounds)",
                        badgeBounds.left >= tabBounds.left - 0.5.dp &&
                            badgeBounds.right <= tabBounds.right + 0.5.dp &&
                            badgeBounds.top >= tabBounds.top - 0.5.dp &&
                            badgeBounds.bottom <= tabBounds.bottom + 0.5.dp,
                    )
                    assertTrue(
                        "$direction ${widthDp}x${heightDp}dp: badge ${dest.testTagKey} top (${badgeBounds.top}) must have positive clearance inside tab top (${tabBounds.top})",
                        badgeBounds.top > tabBounds.top,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactCyberpunkBottomBar_badgesStayInsideClippedTabsAtDefaultAndEnlargedFontScales() {
        val badgedDestinations = mapOf(
            NavDestination.CHAT to 7,
            NavDestination.FRIENDS to 120,
            NavDestination.INVENTORY to 4,
        )
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                telemetry = null,
                                destinationBadges = badgedDestinations,
                            ),
                        ) {
                            Text("Cyberpunk Compact Badges")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.3f, 1.5f)) {
            composeRule.runOnUiThread { activeFontScale = scale }
            composeRule.waitForIdle()

            for (dest in badgedDestinations.keys) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                val badgeBounds = composeRule
                    .onNodeWithTag("nav_tab_badge_${dest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "fontScale=${scale}x: compact bar badge ${dest.testTagKey} ($badgeBounds) must stay inside tab bounds ($tabBounds)",
                    badgeBounds.left >= tabBounds.left - 0.5.dp &&
                        badgeBounds.right <= tabBounds.right + 0.5.dp &&
                        badgeBounds.top >= tabBounds.top - 0.5.dp &&
                        badgeBounds.bottom <= tabBounds.bottom + 0.5.dp,
                )
                assertTrue(
                    "fontScale=${scale}x: compact bar badge ${dest.testTagKey} top (${badgeBounds.top}) must clear tab top (${tabBounds.top})",
                    badgeBounds.top > tabBounds.top,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun cyberpunkRailTabs_exposeFullTalkBackLabelsForAbbreviatedTabsAndPreserveBadgeSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var viewportWidthDp by mutableIntStateOf(800)
        var viewportHeightDp by mutableIntStateOf(360)
        var isCompactHeight by mutableStateOf(true)
        var badges by mutableStateOf<Map<NavDestination, Int>>(emptyMap())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidthDp.dp,
                            telemetry = ShellTelemetrySummary(
                                fps = 60,
                                simStatus = "SIM OK",
                                regionName = "Ahern",
                                connectionState = ConnectionState.CONNECTED,
                            ),
                            destinationBadges = badges,
                        ),
                    ) {
                        Text("Cyberpunk Rail Semantics")
                    }
                }
            }
        }

        val configurations = listOf(
            Triple(800, 360, true),
            Triple(1280, 800, false),
        )
        for ((widthDp, heightDp, compactHeight) in configurations) {
            composeRule.runOnUiThread {
                viewportWidthDp = widthDp
                viewportHeightDp = heightDp
                isCompactHeight = compactHeight
                badges = emptyMap()
            }
            composeRule.waitForIdle()

            val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_inventory).uppercase()),
                inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_inventory)),
                inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val muteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list).uppercase()),
                muteNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list)),
                muteNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val transactionsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.TRANSACTIONS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_transactions).uppercase()),
                transactionsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_transactions)),
                transactionsNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            // Non-abbreviated rail labels ("3D World", "Friends") must keep their spoken clarity.
            val worldNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_world_rail).uppercase()),
                worldNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(worldNode.config.getOrNull(SemanticsProperties.ContentDescription))

            val friendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(FeatureSocialR.string.tab_friends).uppercase()),
                friendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(friendsNode.config.getOrNull(SemanticsProperties.ContentDescription))

            // With unread badges visible, child shell_tab_unread_count semantics are exposed via StateDescription alongside full names.
            composeRule.runOnUiThread {
                badges = mapOf(
                    NavDestination.INVENTORY to 3,
                    NavDestination.MUTE_LIST to 1,
                    NavDestination.TRANSACTIONS to 5,
                    NavDestination.FRIENDS to 2,
                )
            }
            composeRule.waitForIdle()

            val badgedInventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_inventory)),
                badgedInventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3),
                badgedInventoryNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedMuteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list)),
                badgedMuteNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 1, 1),
                badgedMuteNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedTransactionsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.TRANSACTIONS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_transactions)),
                badgedTransactionsNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5),
                badgedTransactionsNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedFriendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(FeatureSocialR.string.tab_friends).uppercase()),
                badgedFriendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(badgedFriendsNode.config.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2),
                badgedFriendsNode.config.getOrNull(SemanticsProperties.StateDescription),
            )
        }
    }

    @Test
    fun cyberpunkShellHighContrastOverrideExposesElevatedFloorsAndRendersTelemetryStrip() {
        var observedHighContrast = false
        var observedTextFloor = 0.0
        var observedChromeFloor = 0.0
        var observedHudBorderWidth = 0.dp

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = true,
            ) {
                val look = LocalLinkpointLook.current
                observedHighContrast = look.highContrast
                observedTextFloor = look.textFloor
                observedChromeFloor = look.chromeFloor
                observedHudBorderWidth = look.hudOverlayBorderWidth
                Box(modifier = Modifier.size(1024.dp, 768.dp)) {
                    CyberpunkShell(
                        state = makeState(
                            isWide = true,
                            telemetry = ShellTelemetrySummary(
                                fps = 60,
                                simStatus = "SIM OK",
                                regionName = "Ahern",
                                connectionState = ConnectionState.CONNECTED,
                            ),
                        ),
                    ) {
                        Text("World")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("LocalLinkpointLook.highContrast must be true", observedHighContrast)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, observedTextFloor, 0.0)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, observedChromeFloor, 0.0)
        assertEquals(2.dp, observedHudBorderWidth)
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertExists()
    }

    @Test
    @Config(qualifiers = "w480dp-h1400dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactCyberpunkBar_at480dp13xFontScale_enablesOverflowScrollAndRendersFullInventoryWithoutOverflow() {
        RuntimeEnvironment.setFontScale(1.3f)
        assertFalse(
            "Global shouldScrollCompactNavBar must stay false at 480dp 1.3x so overflow measurement drives scroll fallback",
            shouldScrollCompactNavBar(windowWidthDp = 480.dp, fontScale = 1.3f),
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 480.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = false,
                            viewportWidthDp = 480.dp,
                            telemetry = null,
                        ),
                    ) {
                        Text("Cyberpunk Compact 480dp 1.3x")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_bar").assertExists()
        val _ = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_cyberpunk_bar")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).assertExists()

        val inventoryTag = "nav_tab_${NavDestination.INVENTORY.testTagKey}"
        val inventoryNode = composeRule.onNodeWithTag(inventoryTag)
        assertEquals(
            listOf(app.getString(R.string.tab_inventory).uppercase()),
            inventoryNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val textNode = composeRule.onNode(
                matcher = hasAnyAncestor(hasTestTag("shell_cyberpunk_bar")) and
                    hasAnyAncestor(hasTestTag(tabTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
            val _ = textNode.assertExists()
            val textLayouts = mutableListOf<TextLayoutResult>()
            val getLayoutAction = textNode.fetchSemanticsNode().config
                .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue(
                "Expected GetTextLayoutResult on $tabTag",
                getLayoutAction?.invoke(textLayouts) == true && textLayouts.isNotEmpty(),
            )
            val layoutResult = textLayouts.first()
            val textLabel = layoutResult.layoutInput.text.text
            assertEquals(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must render on a single line",
                1,
                layoutResult.lineCount,
            )
            assertFalse(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must not be ellipsized at 480dp 1.3x",
                layoutResult.isLineEllipsized(0),
            )
            assertFalse(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must not overflow height at 480dp 1.3x",
                layoutResult.didOverflowHeight,
            )
            assertEquals(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must render all characters without truncation at 480dp 1.3x",
                textLabel.length,
                layoutResult.getLineEnd(0, visibleEnd = true),
            )
            assertTrue(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' lineRight (${layoutResult.getLineRight(0)}) " +
                    "must fit within width ${layoutResult.size.width} (maxWidth=${layoutResult.layoutInput.constraints.maxWidth})",
                layoutResult.getLineRight(0) <= layoutResult.size.width.toFloat() + 0.5f &&
                    layoutResult.getLineRight(0) <= layoutResult.layoutInput.constraints.maxWidth.toFloat() + 0.5f,
            )
            if (dest == NavDestination.INVENTORY) {
                assertEquals(
                    "Scrollable Cyberpunk inventory tab must use TextOverflow.Clip at 480dp 1.3x",
                    androidx.compose.ui.text.style.TextOverflow.Clip,
                    layoutResult.layoutInput.overflow,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactCyberpunkBar_at400dp10xFontScale_staysNonScrollableWhenAbbreviatedMonospaceLabelsFit() {
        RuntimeEnvironment.setQualifiers("w400dp-h800dp")
        RuntimeEnvironment.setFontScale(1.0f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 400.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = false,
                            viewportWidthDp = 400.dp,
                            telemetry = null,
                        ),
                    ) {
                        Text("Cyberpunk Compact 400dp 1.0x")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_bar").assertExists()
        composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_cyberpunk_bar")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()

        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_inventory).uppercase()),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertEquals(
            listOf(app.getString(R.string.tab_inventory)),
            inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val textNode = composeRule.onNode(
                matcher = hasAnyAncestor(hasTestTag("shell_cyberpunk_bar")) and
                    hasAnyAncestor(hasTestTag(tabTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
            val _ = textNode.assertExists()
            val textLayouts = mutableListOf<TextLayoutResult>()
            val getLayoutAction = textNode.fetchSemanticsNode().config
                .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue(
                "Expected GetTextLayoutResult on $tabTag",
                getLayoutAction?.invoke(textLayouts) == true && textLayouts.isNotEmpty(),
            )
            val layoutResult = textLayouts.first()
            val textLabel = layoutResult.layoutInput.text.text
            assertEquals(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must render on a single line",
                1,
                layoutResult.lineCount,
            )
            assertFalse(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must not be ellipsized at 400dp 1.0x",
                layoutResult.isLineEllipsized(0),
            )
            assertFalse(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must not overflow height at 400dp 1.0x",
                layoutResult.didOverflowHeight,
            )
            assertEquals(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' must render all characters without truncation at 400dp 1.0x",
                textLabel.length,
                layoutResult.getLineEnd(0, visibleEnd = true),
            )
            assertTrue(
                "Cyberpunk compact tab ${dest.testTagKey} label '$textLabel' lineRight (${layoutResult.getLineRight(0)}) " +
                    "must fit within width ${layoutResult.size.width} (maxWidth=${layoutResult.layoutInput.constraints.maxWidth})",
                layoutResult.getLineRight(0) <= layoutResult.size.width.toFloat() + 0.5f &&
                    layoutResult.getLineRight(0) <= layoutResult.layoutInput.constraints.maxWidth.toFloat() + 0.5f,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCyberpunkRail_rendersContrastVerifiedTopAccentBarAcrossRegressionPalettes() {
        val regressionPaletteKeys = listOf("noir", "cyberv", "vaporwave", "solarpunk", "aero", "liquid_glass")
        var activePaletteKey by mutableStateOf(regressionPaletteKeys.first())
        var composeView: View? = null

        composeRule.setContent {
            composeView = LocalView.current
            val palette = Palettes.byKey(activePaletteKey)
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            telemetry = null,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Text("Cyberpunk Wide Top Accent")
                    }
                }
            }
        }

        for (paletteKey in regressionPaletteKeys) {
            composeRule.runOnUiThread {
                activePaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val expectedAccent = resolveCyberpunkShellChromeColors(cs).railDivider

            val accentNode = composeRule.onNodeWithTag("shell_cyberpunk_rail_top_accent")
            val _ = accentNode.assertExists()

            val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
            val accentBounds = accentNode.getUnclippedBoundsInRoot()
            assertTrue(
                "$paletteKey: top rail accent bar must stay within rail bounds",
                accentBounds.left >= railBounds.left && accentBounds.right <= railBounds.right,
            )
            assertEquals(
                "$paletteKey: top rail accent bar height must stay at 3.dp",
                3f,
                accentBounds.height.value,
                0.5f,
            )

            val hostView = requireNotNull(composeView) { "$paletteKey: compose host view must be attached" }
            val accentPx = accentNode.fetchSemanticsNode().boundsInRoot
            val bitmap = Bitmap.createBitmap(hostView.width, hostView.height, Bitmap.Config.ARGB_8888)
            composeRule.runOnUiThread {
                hostView.draw(Canvas(bitmap))
            }
            val sampleX = ((accentPx.left + accentPx.right) / 2f).toInt().coerceIn(0, bitmap.width - 1)
            val sampleY = ((accentPx.top + accentPx.bottom) / 2f).toInt().coerceIn(0, bitmap.height - 1)
            val centerPixel = bitmap.getPixel(sampleX, sampleY)
            bitmap.recycle()

            assertEquals(
                "$paletteKey: top rail accent bar must render cyberpunkChrome.railDivider",
                expectedAccent.toArgb(),
                centerPixel,
            )
            val renderedContrast = ColorContrast.contrastRatio(Color(centerPixel), cs.surfaceContainerLowest.copy(alpha = 1f))
            assertTrue(
                "$paletteKey: rendered top rail accent bar contrast ${"%.2f".format(renderedContrast)}:1 must be >= 3.0:1",
                renderedContrast >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCyberpunkRail_exposesSharedVerticalRailItemTagsInNormalAndCompressedStates() {
        var viewportHeightDp by mutableStateOf(1100.dp)
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("midcentury"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 840.dp, height = viewportHeightDp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = compactHeight,
                            viewportWidthDp = 840.dp,
                            telemetry = null,
                            destinationBadges = mapOf(
                                NavDestination.WORLD to 3,
                                NavDestination.CHAT to 7,
                            ),
                        ),
                    ) {
                        Text("Cyberpunk Shared Rail")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Normal (uncompressed) wide rail exposes standard nav_tab_icon_* and nav_tab_label_* tags.
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true).assertExists()
        }
        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true).assertExists()

        // Compressed wide rail (compact landscape height) continues to expose nav_tab_icon_* and nav_tab_label_* tags.
        composeRule.runOnUiThread {
            viewportHeightDp = 360.dp
            compactHeight = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertExists()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true).assertExists()
        }
        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_badge_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true).assertExists()
    }

    @Test
    fun resolveCyberpunkHeaderRuleFillFraction_usesLiveTelemetryWhenConnectedAndNullWhenOffline() {
        assertNull(resolveCyberpunkHeaderRuleFillFraction(null))
        assertNull(
            resolveCyberpunkHeaderRuleFillFraction(
                ShellTelemetrySummary(
                    fps = 60,
                    simStatus = "OFFLINE",
                    regionName = "Ahern",
                    connectionState = ConnectionState.DISCONNECTED,
                ),
            ),
        )
        assertNull(
            resolveCyberpunkHeaderRuleFillFraction(
                ShellTelemetrySummary(
                    fps = 45,
                    simStatus = "RETRY",
                    regionName = "Ahern",
                    connectionState = ConnectionState.RECONNECTING,
                ),
            ),
        )
        assertEquals(
            0.5f,
            requireNotNull(
                resolveCyberpunkHeaderRuleFillFraction(
                    ShellTelemetrySummary(
                        fps = 30,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                ),
            ),
            0.0001f,
        )
        assertEquals(
            1.0f,
            requireNotNull(
                resolveCyberpunkHeaderRuleFillFraction(
                    ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                ),
            ),
            0.0001f,
        )
        assertEquals(
            0.75f,
            requireNotNull(
                resolveCyberpunkHeaderRuleFillFraction(
                    ShellTelemetrySummary(
                        fps = null,
                        simStatus = "ONLINE",
                        regionName = "Ahern",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                ),
            ),
            0.0001f,
        )
        assertEquals(
            0.25f,
            requireNotNull(
                resolveCyberpunkHeaderRuleFillFraction(
                    ShellTelemetrySummary(
                        fps = null,
                        simStatus = "SIM LAG",
                        regionName = "Ahern",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                ),
            ),
            0.0001f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun portraitCyberpunkShell_rendersTrackedTitleSweepRuleAndCompactTopBarTelemetryTicker() {
        var telemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 58,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = 360.dp,
                            telemetry = telemetry,
                        ),
                    ) {
                        Text("Cyberpunk Portrait")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Sweep rule is present and rail telemetry is omitted on portrait phones.
        val ruleNode = composeRule.onNodeWithTag("shell_cyberpunk_header_rule")
        val _ = ruleNode.assertExists()
        assertTrue(
            "Sweep header rule must have positive dimensions",
            ruleNode.getUnclippedBoundsInRoot().let { it.width > 0.dp && it.height > 0.dp },
        )
        composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertDoesNotExist()

        // Header title applies canonical Cyberpunk headerLetterSpacing.
        val titleLayoutResults = mutableListOf<TextLayoutResult>()
        val titleAction = composeRule.onNode(
            hasAnyAncestor(hasTestTag("shell_header_title_slot")) and hasText("AHERN"),
            useUnmergedTree = true,
        ).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Header title must expose GetTextLayoutResult", titleAction != null)
        val _ = titleAction?.invoke(titleLayoutResults)
        assertTrue("Header title must produce a TextLayoutResult", titleLayoutResults.isNotEmpty())
        assertEquals(
            "Cyberpunk header title must apply LayoutPacks.CYBERPUNK.headerLetterSpacing.sp",
            LayoutPacks.CYBERPUNK.headerLetterSpacing.sp,
            titleLayoutResults.first().layoutInput.style.letterSpacing,
        )

        // Compact top-bar telemetry ticker displays live FPS, status, region, and merged localized TalkBack semantics.
        val tickerNode = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry")
        val _ = tickerNode.assertExists()
        val _ = tickerNode.assertContentDescriptionEquals("Frame rate: 58 FPS, Status: Simulator healthy, Region: Ahern")
        val tickerSemantics = tickerNode.fetchSemanticsNode()
        assertTrue("Merged compact ticker must expose zero separate child accessibility stops", tickerSemantics.children.isEmpty())
        assertNull("Merged compact ticker must clear raw child Text semantics", tickerSemantics.config.getOrNull(SemanticsProperties.Text))

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS 58")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_status", useUnmergedTree = true).assertTextEquals("SIM OK")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_region", useUnmergedTree = true).assertTextEquals("AHERN")

        // Single-line constraint: ticker bounds stay inside 360dp width and single-line height.
        val tickerBounds = tickerNode.getUnclippedBoundsInRoot()
        assertTrue("Compact ticker must fit inside 360dp viewport width", tickerBounds.right <= 360.5.dp)

        // hideLocation (null regionName while connected) shows safe fallback without leaking region name.
        composeRule.runOnUiThread {
            telemetry = ShellTelemetrySummary(
                fps = 52,
                simStatus = "SIM OK",
                regionName = null,
                connectionState = ConnectionState.CONNECTED,
            )
        }
        composeRule.waitForIdle()
        val _ = tickerNode.assertContentDescriptionEquals("Frame rate: 52 FPS, Status: Simulator healthy, Region: Unavailable")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_region", useUnmergedTree = true).assertTextEquals("—")

        // Disconnected state shows safe fallbacks and omits raw em-dash from TalkBack description.
        composeRule.runOnUiThread { telemetry = null }
        composeRule.waitForIdle()
        val _ = tickerNode.assertContentDescriptionEquals("Frame rate: Unavailable, Status: Offline, Region: Unavailable")
        val descriptions = tickerNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue("TalkBack description must not contain raw em-dash: $descriptions", descriptions.none { it.contains('—') })
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS —")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_status", useUnmergedTree = true).assertTextEquals("OFFLINE")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_region", useUnmergedTree = true).assertTextEquals("—")
    }

    @Test
    fun portraitCyberpunkCompactTopBarTelemetryTicker_stacksAt15xAnd20xOn280dpAnd320dpViewports() {
        var viewportWidth by mutableStateOf(280.dp)
        var viewportHeight by mutableStateOf(640.dp)
        var activeFontScale by mutableFloatStateOf(1.5f)
        var telemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 58,
                simStatus = "SIM OK",
                regionName = "Welcome Island Sandbox",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        CyberpunkShell(
                            state = makeState(
                                isWide = false,
                                isCompactHeight = false,
                                viewportWidthDp = viewportWidth,
                                telemetry = telemetry,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val viewports = listOf(280.dp to 640.dp, 320.dp to 640.dp)
        val fontScales = listOf(1.5f, 2.0f)
        for ((width, height) in viewports) {
            for (scale in fontScales) {
                composeRule.runOnIdle {
                    viewportWidth = width
                    viewportHeight = height
                    activeFontScale = scale
                    telemetry = ShellTelemetrySummary(
                        fps = 58,
                        simStatus = "SIM OK",
                        regionName = "Welcome Island Sandbox",
                        connectionState = ConnectionState.CONNECTED,
                    )
                }
                composeRule.waitForIdle()

                val tickerNode = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry")
                val _ = tickerNode.assertExists()
                val _ = tickerNode.assertContentDescriptionEquals(
                    "Frame rate: 58 FPS, Status: Simulator healthy, Region: Welcome Island Sandbox",
                )
                val tickerSemantics = tickerNode.fetchSemanticsNode()
                assertTrue(
                    "Merged compact ticker must expose zero separate child accessibility stops at ${width}x$height ${scale}x",
                    tickerSemantics.children.isEmpty(),
                )
                assertNull(
                    "Merged compact ticker must clear raw child Text semantics at ${width}x$height ${scale}x",
                    tickerSemantics.config.getOrNull(SemanticsProperties.Text),
                )

                val tickerBounds = tickerNode.getUnclippedBoundsInRoot()
                val fpsBounds = composeRule
                    .onNodeWithTag("shell_cyberpunk_topbar_telemetry_fps", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val statusBounds = composeRule
                    .onNodeWithTag("shell_cyberpunk_topbar_telemetry_status", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val regionNode = composeRule.onNodeWithTag(
                    "shell_cyberpunk_topbar_telemetry_region",
                    useUnmergedTree = true,
                )
                val regionBounds = regionNode.getUnclippedBoundsInRoot()

                assertTrue(
                    "Compact ticker ($tickerBounds) must fit inside $width viewport at ${scale}x",
                    tickerBounds.left >= -0.5.dp && tickerBounds.right <= width + 0.5.dp,
                )
                for ((label, bounds) in listOf(
                    "fps" to fpsBounds,
                    "status" to statusBounds,
                    "region" to regionBounds,
                )) {
                    assertTrue(
                        "$label ($bounds) must fit inside ticker ($tickerBounds) and $width viewport at ${scale}x",
                        bounds.left >= tickerBounds.left - 0.5.dp &&
                            bounds.right <= tickerBounds.right + 0.5.dp &&
                            bounds.right <= width + 0.5.dp &&
                            bounds.top >= tickerBounds.top - 0.5.dp &&
                            bounds.bottom <= tickerBounds.bottom + 0.5.dp &&
                            bounds.height > 0.dp,
                    )
                }
                assertTrue(
                    "FPS ($fpsBounds) and status ($statusBounds) must not overlap horizontally at ${width}x$height ${scale}x",
                    fpsBounds.right <= statusBounds.left + 0.5.dp,
                )
                assertTrue(
                    "Region ($regionBounds) must stack below FPS ($fpsBounds) and status ($statusBounds) at ${width}x$height ${scale}x",
                    regionBounds.top >= fpsBounds.bottom - 0.5.dp &&
                        regionBounds.top >= statusBounds.bottom - 0.5.dp,
                )
                val expectedFullInnerWidth = tickerBounds.width - (fpsBounds.left - tickerBounds.left) * 2
                assertTrue(
                    "Region width (${regionBounds.width}) must receive full ticker inner width (~$expectedFullInnerWidth) at ${width}x$height ${scale}x",
                    regionBounds.width >= expectedFullInnerWidth - 2.dp &&
                        regionBounds.left <= fpsBounds.left + 0.5.dp,
                )

                val regionLayoutResults = mutableListOf<TextLayoutResult>()
                val regionLayoutAction = regionNode
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsActions.GetTextLayoutResult)
                    ?.action
                assertTrue("Region label must expose GetTextLayoutResult at ${width}x$height ${scale}x", regionLayoutAction != null)
                val _ = regionLayoutAction?.invoke(regionLayoutResults)
                assertTrue("Region label must produce a TextLayoutResult at ${width}x$height ${scale}x", regionLayoutResults.isNotEmpty())
                val regionLayout = regionLayoutResults.first()
                assertTrue(
                    "Region label must wrap within 1..2 lines (got ${regionLayout.lineCount}) at ${width}x$height ${scale}x",
                    regionLayout.lineCount in 1..2,
                )
                assertFalse(
                    "Region label must not overflow vertically at ${width}x$height ${scale}x",
                    regionLayout.didOverflowHeight,
                )
                assertFalse(
                    "Region label must not be truncated on full-width stacked row at ${width}x$height ${scale}x",
                    regionLayout.hasVisualOverflow,
                )
            }
        }

        // Disconnected fallback at 2.0x on 280dp keeps merged semantics and bounded stacked layout.
        composeRule.runOnIdle {
            viewportWidth = 280.dp
            viewportHeight = 640.dp
            activeFontScale = 2.0f
            telemetry = null
        }
        composeRule.waitForIdle()
        val tickerNode = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry")
        val _ = tickerNode.assertContentDescriptionEquals("Frame rate: Unavailable, Status: Offline, Region: Unavailable")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_fps", useUnmergedTree = true).assertTextEquals("FPS —")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_status", useUnmergedTree = true).assertTextEquals("OFFLINE")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry_region", useUnmergedTree = true).assertTextEquals("—")
        val disconnectedTickerBounds = tickerNode.getUnclippedBoundsInRoot()
        val disconnectedFpsBounds = composeRule
            .onNodeWithTag("shell_cyberpunk_topbar_telemetry_fps", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val disconnectedStatusBounds = composeRule
            .onNodeWithTag("shell_cyberpunk_topbar_telemetry_status", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val disconnectedRegionBounds = composeRule
            .onNodeWithTag("shell_cyberpunk_topbar_telemetry_region", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Disconnected stacked ticker ($disconnectedTickerBounds) must fit inside 280dp at 2.0x",
            disconnectedTickerBounds.right <= 280.5.dp && disconnectedTickerBounds.height > 0.dp,
        )
        assertTrue(
            "Disconnected FPS ($disconnectedFpsBounds) and status ($disconnectedStatusBounds) must not overlap at 280dp 2.0x",
            disconnectedFpsBounds.right <= disconnectedStatusBounds.left + 0.5.dp &&
                disconnectedStatusBounds.right <= 280.5.dp,
        )
        assertTrue(
            "Disconnected region ($disconnectedRegionBounds) must stack below top row at 280dp 2.0x",
            disconnectedRegionBounds.top >= disconnectedFpsBounds.bottom - 0.5.dp &&
                disconnectedRegionBounds.top >= disconnectedStatusBounds.bottom - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCyberpunkShell_rendersSweepRuleAndTrackedTitleWithoutDuplicateTopBarTicker() {
        val telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            telemetry = telemetry,
                        ),
                    ) {
                        Text("Cyberpunk Tablet")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertExists()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_header_rule").assertExists()
        composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry").assertDoesNotExist()

        val titleLayoutResults = mutableListOf<TextLayoutResult>()
        val titleAction = composeRule.onNode(
            hasAnyAncestor(hasTestTag("shell_header_title_slot")) and hasText("AHERN"),
            useUnmergedTree = true,
        ).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        val _ = titleAction?.invoke(titleLayoutResults)
        assertEquals(
            "Wide Cyberpunk header title must apply LayoutPacks.CYBERPUNK.headerLetterSpacing.sp",
            LayoutPacks.CYBERPUNK.headerLetterSpacing.sp,
            titleLayoutResults.first().layoutInput.style.letterSpacing,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactHeightNonRailCyberpunkShell_omitsTopBarTickerKeepsSweepRuleAndStaysWithin48dpBudget() {
        val telemetry = ShellTelemetrySummary(
            fps = 48,
            simStatus = "SIM OK",
            regionName = "Ahern",
            connectionState = ConnectionState.CONNECTED,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Box(Modifier.size(width = 480.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 480.dp,
                            telemetry = telemetry,
                        ),
                    ) {
                        Text("Cyberpunk Compact Non-Rail")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_cyberpunk_bar").assertExists()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_header_rule").assertExists()
        composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_cyberpunk_topbar_telemetry").assertDoesNotExist()

        val ruleBounds = composeRule.onNodeWithTag("shell_cyberpunk_header_rule").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height non-rail top bar bottom (${ruleBounds.bottom}) must stay within 48.dp budget",
            ruleBounds.bottom <= 48.5.dp,
        )
    }

    @Test
    fun cyberpunkDialogs_renderCyberpunkTelemetryFooterRuleAboveActionRowOnlyForCyberpunkPack() {
        var activePack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var highContrast by mutableStateOf(false)
        var showAlertDialog by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (showAlertDialog) {
                        ThemedAlertDialog(
                            onDismissRequest = {},
                            title = { Text("Cyberpunk Alert") },
                            text = { Text("Alert body") },
                            confirmButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Confirm")
                                }
                            },
                            playTransitionSound = false,
                        )
                    } else {
                        ThemedDialog(
                            title = "Cyberpunk Dialog",
                            onDismissRequest = {},
                            playTransitionSound = false,
                            confirmButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Confirm")
                                }
                            },
                        ) {
                            Text("Dialog body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Standard Cyberpunk ThemedDialog: renders Cyberpunk footer rule directly above action row.
        val dividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val actionRowBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Cyberpunk footer divider bottom (${dividerBounds.bottom}) must sit above action row top (${actionRowBounds.top})",
            dividerBounds.bottom <= actionRowBounds.top + 0.5.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        // High-contrast Cyberpunk + ThemedAlertDialog delegation: still renders Cyberpunk footer rule.
        composeRule.runOnIdle {
            highContrast = true
            showAlertDialog = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed()

        // Sibling pack (Swiss Grid): keeps Swiss hairline divider and omits Cyberpunk footer rule.
        composeRule.runOnIdle {
            activePack = LayoutPacks.SWISS
            highContrast = false
            showAlertDialog = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        // Sibling pack (Default): omits Cyberpunk footer rule.
        composeRule.runOnIdle {
            activePack = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG).assertDoesNotExist()
    }

    @Test
    fun cyberpunkRailTelemetryStrip_largeTypeAt15xAnd20xFitsWithoutVerticalClippingOnTablets() {
        var viewportWidth by mutableStateOf(1024.dp)
        var viewportHeight by mutableStateOf(768.dp)
        var activeFontScale by mutableFloatStateOf(1.5f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.CYBERPUNK,
                    largeTypeEnabled = true,
                ) {
                    Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                        CyberpunkShell(
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = viewportWidth,
                                telemetry = ShellTelemetrySummary(
                                    fps = 58,
                                    simStatus = resolveShellSimStatus(
                                        ConnectionState.CONNECTED,
                                        SimTelemetry(simFps = 44.8f, timeDilation = 0.99f, updatedAtMs = 1_000L),
                                    ),
                                    regionName = "Welcome Island Sandbox",
                                    connectionState = ConnectionState.CONNECTED,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val viewports = listOf(1024.dp to 768.dp, 1280.dp to 800.dp)
        val fontScales = listOf(1.5f, 2.0f)
        for ((width, height) in viewports) {
            for (scale in fontScales) {
                composeRule.runOnIdle {
                    viewportWidth = width
                    viewportHeight = height
                    activeFontScale = scale
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").performScrollTo()
                composeRule.waitForIdle()

                val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()
                val telemetryBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry").getUnclippedBoundsInRoot()
                assertTrue(
                    "Telemetry strip ($telemetryBounds) must stay inside rail bounds ($railBounds) at ${width}x$height ${scale}x Large Type",
                    telemetryBounds.top >= railBounds.top - 0.5.dp &&
                        telemetryBounds.bottom <= railBounds.bottom + 0.5.dp &&
                        telemetryBounds.left >= railBounds.left - 0.5.dp &&
                        telemetryBounds.right <= railBounds.right + 0.5.dp,
                )

                for (childTag in listOf(
                    "shell_cyberpunk_telemetry_fps",
                    "shell_cyberpunk_telemetry_status",
                    "shell_cyberpunk_telemetry_region",
                )) {
                    val childBounds = composeRule.onNodeWithTag(childTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
                    assertTrue(
                        "$childTag ($childBounds) must stay vertically inside telemetry strip ($telemetryBounds) at ${width}x$height ${scale}x Large Type",
                        childBounds.top >= telemetryBounds.top - 0.5.dp &&
                            childBounds.bottom <= telemetryBounds.bottom + 0.5.dp &&
                            childBounds.bottom <= railBounds.bottom + 0.5.dp &&
                            childBounds.height > 0.dp,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun portraitTabletBadgedRailTabs_cyberpunkAndRuleAndRailDoNotClipAt15xLargeType() {
        var useRuleAndRail by mutableStateOf(false)
        val ruleAndRailPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LEFT_RAIL }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val activePack = if (useRuleAndRail) ruleAndRailPack else LayoutPacks.CYBERPUNK
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = activePack,
                    largeTypeEnabled = true,
                ) {
                    Box(modifier = Modifier.size(768.dp, 1024.dp)) {
                        val shellState = makeState(
                            isWide = true,
                            viewportWidthDp = 768.dp,
                            telemetry = ShellTelemetrySummary(
                                fps = 60,
                                simStatus = resolveShellSimStatus(
                                    ConnectionState.CONNECTED,
                                    SimTelemetry(simFps = 45f, timeDilation = 1f, updatedAtMs = 1_000L),
                                ),
                                regionName = "Ahern",
                                connectionState = ConnectionState.CONNECTED,
                            ),
                            destinationBadges = mapOf(
                                NavDestination.CHAT to 12,
                                NavDestination.FRIENDS to 3,
                            ),
                        )
                        if (useRuleAndRail) {
                            RuleAndRailShell(state = shellState) {
                                Box(Modifier.fillMaxSize())
                            }
                        } else {
                            CyberpunkShell(state = shellState) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        for (ruleMode in listOf(false, true)) {
            composeRule.runOnIdle {
                useRuleAndRail = ruleMode
            }
            composeRule.waitForIdle()
            val shellName = if (ruleMode) "RuleAndRailShell" else "CyberpunkShell"

            for (dest in listOf(NavDestination.CHAT, NavDestination.FRIENDS)) {
                val _ = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").performScrollTo()
                composeRule.waitForIdle()

                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                val iconBounds = composeRule
                    .onNodeWithTag("nav_tab_icon_glyph_${dest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val badgeBounds = composeRule
                    .onNodeWithTag("nav_tab_badge_${dest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val labelBounds = composeRule
                    .onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()

                assertTrue(
                    "$shellName ${dest.name} icon ($iconBounds) must fit vertically inside tab ($tabBounds) at 1.5x Large Type",
                    iconBounds.top >= tabBounds.top - 0.5.dp && iconBounds.bottom <= tabBounds.bottom + 0.5.dp,
                )
                assertTrue(
                    "$shellName ${dest.name} badge ($badgeBounds) must fit vertically inside tab ($tabBounds) at 1.5x Large Type",
                    badgeBounds.top >= tabBounds.top - 0.5.dp && badgeBounds.bottom <= tabBounds.bottom + 0.5.dp,
                )
                assertTrue(
                    "$shellName ${dest.name} label ($labelBounds) must fit vertically inside tab ($tabBounds) at 1.5x Large Type",
                    labelBounds.top >= tabBounds.top - 0.5.dp &&
                        labelBounds.bottom <= tabBounds.bottom + 0.5.dp &&
                        labelBounds.height > 0.dp,
                )
                assertTrue(
                    "$shellName ${dest.name} label top (${labelBounds.top}) must sit below icon bottom (${iconBounds.bottom})",
                    labelBounds.top >= iconBounds.bottom - 0.5.dp,
                )
            }
        }
    }

    private fun assertLandscapeTabletCyberpunkRailDoesNotClip(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
    ) {
        var reducedMotionPaused by mutableStateOf(false)
        val previousScale = ReducedMotionTestHarness.enableOsReducedMotion()
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                val effectivePaused = resolveEffectiveTelemetryPaused(
                    override = if (reducedMotionPaused) null else false,
                    reducedMotionEnabled = reducedMotionPaused,
                )
                val telemetryController = remember(effectivePaused, reducedMotionPaused) {
                    TelemetryPauseController(
                        isPaused = effectivePaused,
                        isPausedByReducedMotionDefault = reducedMotionPaused,
                        onSetPaused = { paused -> reducedMotionPaused = paused },
                    )
                }
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1f),
                    LocalTelemetryPauseController provides telemetryController,
                ) {
                    LinkpointTheme(
                        palette = Palettes.requireByKey("cyber_ice"),
                        layout = LayoutPacks.CYBERPUNK,
                    ) {
                        Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                            CyberpunkShell(
                                state = makeState(
                                    isWide = true,
                                    viewportWidthDp = viewportWidthDp.dp,
                                    telemetry = ShellTelemetrySummary(
                                        fps = 60,
                                        simStatus = resolveShellSimStatus(
                                            ConnectionState.CONNECTED,
                                            SimTelemetry(simFps = 45f, timeDilation = 1f, updatedAtMs = 1_000L),
                                        ),
                                        regionName = "Ahern",
                                        connectionState = ConnectionState.CONNECTED,
                                    ),
                                ),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }

            for (pausedMode in listOf(false, true)) {
                composeRule.runOnIdle {
                    reducedMotionPaused = pausedMode
                }
                composeRule.waitForIdle()

                val modeLabel = if (pausedMode) "reduced-motion paused" else "live"
                val railBounds = composeRule.onNodeWithTag("shell_cyberpunk_rail").getUnclippedBoundsInRoot()

                if (pausedMode) {
                    val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_paused_badge").assertExists()
                } else {
                    composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_paused_badge").assertDoesNotExist()
                }

                for (dest in NavDestination.ALL_ITEMS) {
                    val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                    val _ = tabNode.performScrollTo()
                    composeRule.waitForIdle()
                    val tabBounds = tabNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "Tab ${dest.name} ($tabBounds) must stay vertically inside rail ($railBounds) at ${viewportWidthDp}x$viewportHeightDp ($modeLabel)",
                        tabBounds.top >= railBounds.top - 0.5.dp &&
                            tabBounds.bottom <= railBounds.bottom + 0.5.dp &&
                            tabBounds.height >= 48.dp - 0.5.dp,
                    )
                }

                if (pausedMode) {
                    val badgeNode = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_paused_badge")
                    val _ = badgeNode.performScrollTo()
                    composeRule.waitForIdle()
                    val badgeBounds = badgeNode.getUnclippedBoundsInRoot()
                    assertTrue(
                        "Paused badge ($badgeBounds) must stay vertically inside rail ($railBounds) at ${viewportWidthDp}x$viewportHeightDp ($modeLabel)",
                        badgeBounds.top >= railBounds.top - 0.5.dp &&
                            badgeBounds.bottom <= railBounds.bottom + 0.5.dp &&
                            badgeBounds.height > 0.dp,
                    )
                }

                val pauseToggleNode = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_pause_toggle")
                val _ = pauseToggleNode.performScrollTo()
                composeRule.waitForIdle()
                val pauseToggleBounds = pauseToggleNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "Pause toggle ($pauseToggleBounds) must stay vertically inside rail ($railBounds) at ${viewportWidthDp}x$viewportHeightDp ($modeLabel)",
                    pauseToggleBounds.top >= railBounds.top - 0.5.dp &&
                        pauseToggleBounds.bottom <= railBounds.bottom + 0.5.dp &&
                        pauseToggleBounds.height >= 48.dp - 0.5.dp,
                )
            }
        } finally {
            ReducedMotionTestHarness.restoreOsReducedMotion(previousScale)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeTablet1024x768_cyberpunkRailTabsAndPauseToggleDoNotClipInLiveOrPausedState() {
        assertLandscapeTabletCyberpunkRailDoesNotClip(
            viewportWidthDp = 1024,
            viewportHeightDp = 768,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun landscapeTablet1280x800_cyberpunkRailTabsAndPauseToggleDoNotClipInLiveOrPausedState() {
        assertLandscapeTabletCyberpunkRailDoesNotClip(
            viewportWidthDp = 1280,
            viewportHeightDp = 800,
        )
    }
}
