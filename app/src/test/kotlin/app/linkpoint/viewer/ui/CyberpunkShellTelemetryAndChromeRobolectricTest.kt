package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.TestLinkpointApp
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
import app.linkpoint.viewer.ui.components.chromeElevationFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class CyberpunkShellTelemetryAndChromeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        telemetry: ShellTelemetrySummary?,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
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
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertTextEquals("FPS 60")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertTextEquals("SIM OK")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertTextEquals("AHERN")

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
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertTextEquals("FPS —")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertTextEquals("OFFLINE")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertTextEquals("—")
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
    }

    @Test
    fun cyberpunkRailChromeBudget_preservesMergedHeaderFloorAndFits800dpWithoutScroll() {
        val standardBudget = resolveCyberpunkRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = false,
            dividerThickness = 1.dp,
        )
        assertEquals(0.dp, standardBudget.baseHeaderHeight)
        assertEquals(79.dp, standardBudget.extraFixedHeight)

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
        assertEquals(84.dp, mergedBudget.extraFixedHeight)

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
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertTextEquals("FPS 58")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertTextEquals("SIM OK")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertTextEquals("AHERN")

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
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertTextEquals("FPS —")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertTextEquals("OFFLINE")
            val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertTextEquals("—")
        }
    }

    @Test
    fun keypadActiveOnCompactLandscape640x360_disablesRailAndTelemetryCollection() {
        var observedTelemetryEnabled = true
        var observedUseStartRail = true

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(developerOverrideEnabled = true),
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
}
