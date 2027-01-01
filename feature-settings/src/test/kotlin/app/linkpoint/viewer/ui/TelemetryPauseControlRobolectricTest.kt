package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.TelemetryPauseController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TelemetryPauseControlRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun liveSimulatorTelemetryPanel_showsPausedBadgeSuppressesStaleAndExposesToggleSemantics() {
        var paused by mutableStateOf(true)
        var copiedSnapshot = ""
        val sample = SimTelemetry(
            simFps = 44.8f,
            timeDilation = 0.99f,
            pingRttMs = 68L,
            packetLossRatio = 0.0f,
            updatedAtMs = 100_000L,
        )

        composeRule.setContent {
            val controller = TelemetryPauseController(
                isPaused = paused,
                isPausedByReducedMotionDefault = paused,
                onSetPaused = { paused = it },
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalTelemetryPauseController provides controller) {
                    LiveSimulatorTelemetryPanel(
                        simTelemetry = sample,
                        circuitPingRttMs = null,
                        circuitPacketLossRatio = null,
                        regionName = "Ahern",
                        // Far past updatedAtMs: must stay in PAUSED state rather than flipping to stale error block.
                        nowMs = 200_000L,
                        onCopySnapshot = { copiedSnapshot = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("PAUSED").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Paused · Reduced motion active · Ahern").assertIsDisplayed()
        composeRule.onNodeWithTag("linkpoint_state_block_stale").assertDoesNotExist()

        val pauseBtn = composeRule.onNodeWithTag("diagnostics_telemetry_pause_toggle")
        val _ = pauseBtn
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))
        val _ = composeRule.onNodeWithText("Resume telemetry").assertIsDisplayed()

        // Copy snapshot works on frozen data while paused.
        val _ = composeRule.onNodeWithTag("diagnostics_copy_telemetry_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected copied snapshot to include Ahern, got: $copiedSnapshot", copiedSnapshot.contains("Ahern"))
        assertTrue("Expected copied snapshot to include 44.8, got: $copiedSnapshot", copiedSnapshot.contains("44.8"))

        // Tapping Resume clears PAUSED badge and updates TalkBack toggle semantics to Off / Live.
        val _ = pauseBtn.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("diagnostics_telemetry_paused_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Pause telemetry").assertIsDisplayed()
        val _ = pauseBtn
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Live"))
    }
}
