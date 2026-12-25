package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PerformanceDeckScreenComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun performanceDeckRendersCoreSectionsAndTogglesLiveSetAndAutoAnnounce() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PerformanceDeckScreen(host = host)
            }
        }

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.assertExists()

        // Start Set toggle updates controller state
        assertFalse(host.performanceDeckState.value.isSetActive)
        val _ = composeRule.onNodeWithTag("performance_deck_set_toggle").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.isSetActive)
        val _ = composeRule.onNodeWithTag("performance_deck_set_toggle").assertIsOn()

        // Now Playing & Announcer section and Auto-Announce toggle
        val _ = list.performScrollToNode(hasTestTag("performance_deck_auto_announce_switch"))
        assertFalse(host.performanceDeckState.value.config.autoAnnounceEnabled)
        val _ = composeRule.onNodeWithTag("performance_deck_auto_announce_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.config.autoAnnounceEnabled)

        // Tip Jar section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_announcer_settings_toggle"))
        val settingsToggle = composeRule.onNodeWithTag("performance_deck_announcer_settings_toggle")
        val _ = settingsToggle.assertIsOff().performClick()
        val _ = settingsToggle.assertIsOn()
        val _ = settingsToggle.performClick()
        val _ = settingsToggle.assertIsOff()
        val _ = list.performScrollToNode(hasTestTag("performance_deck_tip_jar_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_tip_total").assertIsDisplayed()

        // Host Cue Pad section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_welcome").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_edit_toggle"))
        val editToggle = composeRule.onNodeWithTag("performance_deck_cue_edit_toggle")
        val _ = editToggle.assertIsOff().performClick()
        val _ = editToggle.assertIsOn()
        val _ = editToggle.performClick()
        val _ = editToggle.assertIsOff()

        // Venue Stream Switcher section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_stream_switcher_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_stream_switcher_panel").assertIsDisplayed()
    }

    @Test
    fun unauthorizedResidentSeesReadOnlyNoticeAndDisabledPushToParcelButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.parcelAudio.addBookmark(
            label = "DJ Kael Live",
            url = "https://stream.example.com:8000/live",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PerformanceDeckScreen(host = host)
            }
        }

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_push_parcel_btn"))
        val _ = composeRule.onNodeWithTag("performance_deck_parcel_readonly_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("performance_deck_push_parcel_btn").assertIsNotEnabled()
    }

    @Test
    fun performanceDeckStacksCuePadToSingleColumnAt360dpLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(360, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp)) {
                        PerformanceDeckScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val cues = host.performanceDeckState.value.config.cueMacros
        assertTrue("Expected at least 2 default cues", cues.size >= 2)
        val firstCueBounds = composeRule.onNodeWithTag("performance_deck_cue_btn_${cues[0].id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val secondCueBounds = composeRule.onNodeWithTag("performance_deck_cue_btn_${cues[1].id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected HostCuePadGrid to switch to 1 column at 360dp 1.5x font scale",
            secondCueBounds.top >= firstCueBounds.bottom - 1.dp,
        )
    }
}
