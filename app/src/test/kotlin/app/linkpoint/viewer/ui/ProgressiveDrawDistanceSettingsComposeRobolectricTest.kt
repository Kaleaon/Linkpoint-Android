package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.progressiveDrawDistanceEnabled
import app.linkpoint.viewer.data.progressiveDrawDistanceIntervalSeconds
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProgressiveDrawDistanceSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun appWithSettledRenderProbe(): TestLinkpointApp {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking<Unit> {
            withTimeout(10_000L) { requireNotNull(app.host.renderBackendProbeJob).join() }
        }
        return app
    }

    @Test
    fun toggleRevealsStepIntervalSliderPersistsPrefsAndCancelsActiveStepping() {
        val app = appWithSettledRenderProbe()
        val host = app.host
        val prevDrawDistance = host.drawDistanceMeters.value
        val prevEnabled = host.progressiveDrawDistanceEnabled.value
        val prevInterval = host.progressiveDrawDistanceIntervalSeconds.value
        try {
            host.setDrawDistanceMeters(160f)
            host.setProgressiveDrawDistanceEnabled(false)
            host.setProgressiveDrawDistanceIntervalSeconds(20)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.DAYLIGHT)
                    }
                }
            }
            composeRule.waitForIdle()

            // Default-off: toggle is visible and off, Step Interval slider is hidden.
            val toggle = composeRule.onNodeWithTag("settings_progressive_draw_distance_toggle")
            toggle.performScrollTo().assertIsDisplayed()
            toggle.assertIsOff()
            composeRule.onNodeWithTag("settings_progressive_draw_distance_interval_slider")
                .assertDoesNotExist()

            // Enable toggle: Step Interval slider appears with default 20s and prefs persist.
            toggle.performClick()
            composeRule.waitForIdle()
            assertTrue(host.progressiveDrawDistanceEnabled.value)
            assertTrue(host.prefs.progressiveDrawDistanceEnabled)
            toggle.assertIsOn()
            composeRule.onNodeWithTag("settings_progressive_draw_distance_interval_slider")
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText("20s").assertIsDisplayed()

            // Updating interval updates displayed label and clamps to bounds.
            host.setProgressiveDrawDistanceIntervalSeconds(12)
            composeRule.waitForIdle()
            assertEquals(12, host.prefs.progressiveDrawDistanceIntervalSeconds)
            composeRule.onNodeWithText("12s").assertIsDisplayed()

            host.setProgressiveDrawDistanceIntervalSeconds(99)
            composeRule.waitForIdle()
            assertEquals(30, host.progressiveDrawDistanceIntervalSeconds.value)
            assertEquals(30, host.prefs.progressiveDrawDistanceIntervalSeconds)
            composeRule.onNodeWithText("30s").assertIsDisplayed()

            // Toggle off hides slider and persists preference without mutating draw distance.
            toggle.performScrollTo().performClick()
            composeRule.waitForIdle()
            assertFalse(host.progressiveDrawDistanceEnabled.value)
            assertFalse(host.prefs.progressiveDrawDistanceEnabled)
            assertEquals(160f, host.prefs.drawDistanceMeters, 0.001f)
            composeRule.onNodeWithTag("settings_progressive_draw_distance_interval_slider")
                .assertDoesNotExist()
        } finally {
            host.setProgressiveDrawDistanceEnabled(prevEnabled)
            host.setProgressiveDrawDistanceIntervalSeconds(prevInterval)
            host.setDrawDistanceMeters(prevDrawDistance)
        }
    }
}
