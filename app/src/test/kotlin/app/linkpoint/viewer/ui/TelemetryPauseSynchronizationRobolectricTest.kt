package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.telemetryPausedOverride
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.TelemetryPauseController
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveEffectiveTelemetryPaused
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TelemetryPauseSynchronizationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.host.setReduceMotionEnabled(false)
        app.host.setTelemetryPausedOverride(null)
    }

    @After
    fun tearDown() {
        app.host.setReduceMotionEnabled(false)
        app.host.setTelemetryPausedOverride(null)
    }

    @Composable
    private fun makeChromeState(
        isWide: Boolean,
        telemetry: ShellTelemetrySummary?,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = app.host,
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
    fun reducedMotionDefaultsToPausedAndExplicitOverridePersistsAcrossReduceMotionToggles() {
        app.host.setReduceMotionEnabled(true)
        assertNull(app.host.telemetryPausedOverride.value)

        composeRule.setContent {
            val reduceMotion by app.host.reduceMotionEnabled.collectAsStateWithLifecycle()
            val override by app.host.telemetryPausedOverride.collectAsStateWithLifecycle()
            val systemReducedMotion = rememberReducedMotionEnabled()
            val effectiveReducedMotion = reduceMotion || systemReducedMotion
            val effectivePaused = resolveEffectiveTelemetryPaused(override, effectiveReducedMotion)
            val controller = remember(effectivePaused, override, effectiveReducedMotion) {
                TelemetryPauseController(
                    isPaused = effectivePaused,
                    isPausedByReducedMotionDefault = override == null && effectiveReducedMotion,
                    onSetPaused = { app.host.setTelemetryPausedOverride(it) },
                )
            }
            CompositionLocalProvider(
                LocalReduceMotionPreference provides reduceMotion,
                LocalTelemetryPauseController provides controller,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LiveSimulatorTelemetryPanel(
                        simTelemetry = SimTelemetry(simFps = 45.0f, timeDilation = 1.0f, updatedAtMs = 100_000L),
                        circuitPingRttMs = 50L,
                        circuitPacketLossRatio = 0.0f,
                        regionName = "Ahern",
                        nowMs = 101_000L,
                        onCopySnapshot = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Starts paused automatically because Reduce motion is enabled and override is null.
        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertIsDisplayed()

        // Toggling Reduce motion off while no override exists resumes telemetry automatically.
        composeRule.runOnUiThread { app.host.setReduceMotionEnabled(false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertDoesNotExist()

        // Explicitly pausing persists override and shows PAUSED badge.
        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_pause_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(true, app.host.telemetryPausedOverride.value)
        assertEquals(true, app.host.prefs.telemetryPausedOverride)
        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertIsDisplayed()

        // Toggling Reduce motion on then off does NOT clobber the explicit user override.
        composeRule.runOnUiThread {
            app.host.setReduceMotionEnabled(true)
            app.host.setReduceMotionEnabled(false)
        }
        composeRule.waitForIdle()
        assertEquals(true, app.host.telemetryPausedOverride.value)
        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertIsDisplayed()

        // Tapping Resume persists false and hides PAUSED badge.
        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_pause_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(false, app.host.telemetryPausedOverride.value)
        assertEquals(false, app.host.prefs.telemetryPausedOverride)
        composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertDoesNotExist()
    }

    @Test
    fun rememberShellTelemetrySummaryHaltsEmissionsWhilePausedAndResumesWithLatestSnapshot() {
        var paused by mutableStateOf(false)
        var latestSummary: ShellTelemetrySummary? = null

        app.host.latestWorldStats.value = app.host.latestWorldStats.value.copy(fps = 55)

        composeRule.setContent {
            val controller = remember(paused) {
                TelemetryPauseController(
                    isPaused = paused,
                    onSetPaused = { paused = it },
                )
            }
            CompositionLocalProvider(LocalTelemetryPauseController provides controller) {
                latestSummary = rememberShellTelemetrySummary(
                    host = app.host,
                    session = app.host.session,
                    hideLocation = false,
                    enabled = true,
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(55, latestSummary?.fps)

        // Pause telemetry and emit a new FPS reading — summary must remain frozen at 55.
        composeRule.runOnUiThread { paused = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            app.host.latestWorldStats.value = app.host.latestWorldStats.value.copy(fps = 24)
        }
        composeRule.waitForIdle()
        assertEquals(55, latestSummary?.fps)

        // Resume telemetry — summary immediately picks up the latest 24 FPS reading.
        composeRule.runOnUiThread { paused = false }
        composeRule.waitForIdle()
        assertEquals(24, latestSummary?.fps)
    }

    @Test
    fun desktopMenuTelemetryStrip_exposes48dpPauseToggleAndPausedBadge() {
        var paused by mutableStateOf(false)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            val controller = remember(paused) {
                TelemetryPauseController(
                    isPaused = paused,
                    onSetPaused = { paused = it },
                )
            }
            LinkpointTheme(palette = palette, layout = LayoutPacks.ALL.first()) {
                CompositionLocalProvider(LocalTelemetryPauseController provides controller) {
                    val state = makeChromeState(
                        isWide = true,
                        telemetry = ShellTelemetrySummary(
                            fps = 60,
                            simStatus = "SIM OK",
                            regionName = "Ahern",
                            connectionState = ConnectionState.CONNECTED,
                        ),
                    )
                    DesktopMenuTelemetryStrip(state = state)
                }
            }
        }
        composeRule.waitForIdle()

        val pauseBtn = composeRule.onNodeWithTag("desktop_status_telemetry_pause_toggle")
        val _ = pauseBtn
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Live"))
        composeRule.onNodeWithTag("desktop_status_telemetry_paused_badge").assertDoesNotExist()

        val _ = pauseBtn.performClick()
        composeRule.waitForIdle()

        assertTrue(paused)
        val _ = composeRule.onNodeWithTag("desktop_status_telemetry_paused_badge").assertIsDisplayed()
        val _ = pauseBtn
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))

        val _ = pauseBtn.performClick()
        composeRule.waitForIdle()
        assertFalse(paused)
        composeRule.onNodeWithTag("desktop_status_telemetry_paused_badge").assertDoesNotExist()
    }

    @Test
    fun cyberpunkShellTelemetryStrips_expose48dpPauseToggleAndPausedBadge() {
        var paused by mutableStateOf(false)
        val palette = Palettes.requireByKey("cyber_ice")

        composeRule.setContent {
            val controller = remember(paused) {
                TelemetryPauseController(
                    isPaused = paused,
                    onSetPaused = { paused = it },
                )
            }
            LinkpointTheme(palette = palette, layout = LayoutPacks.CYBERPUNK) {
                CompositionLocalProvider(LocalTelemetryPauseController provides controller) {
                    val state = makeChromeState(
                        isWide = true,
                        telemetry = ShellTelemetrySummary(
                            fps = 60,
                            simStatus = "SIM OK",
                            regionName = "Ahern",
                            connectionState = ConnectionState.CONNECTED,
                        ),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.CYBERPUNK,
                        state = state,
                    ) {
                        Text("Cyberpunk World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pauseBtn = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_pause_toggle")
        val _ = pauseBtn
            .assertExists()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Live"))
        composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_paused_badge").assertDoesNotExist()

        val _ = pauseBtn.performClick()
        composeRule.waitForIdle()

        assertTrue(paused)
        val _ = composeRule.onNodeWithTag("shell_cyberpunk_rail_telemetry_paused_badge").assertExists()
        val _ = pauseBtn
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))
    }
}
