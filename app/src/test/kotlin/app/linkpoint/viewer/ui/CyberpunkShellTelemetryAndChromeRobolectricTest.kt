package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.TestLinkpointApp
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
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = isWide,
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

        // All navigation tabs remain intact with >= 48dp touch height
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
        }

        // Disconnected / null telemetry falls back gracefully without crashing
        composeRule.runOnUiThread { telemetry = null }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_fps").assertTextEquals("FPS —")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_status").assertTextEquals("OFFLINE")
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_telemetry_region").assertTextEquals("—")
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
}
