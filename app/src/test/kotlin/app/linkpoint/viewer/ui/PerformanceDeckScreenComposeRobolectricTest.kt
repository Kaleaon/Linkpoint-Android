package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
        val _ = composeRule.onNodeWithTag("performance_deck_set_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.isSetActive)

        // Now Playing & Announcer section and Auto-Announce toggle
        val _ = list.performScrollToNode(hasTestTag("performance_deck_auto_announce_switch"))
        assertFalse(host.performanceDeckState.value.config.autoAnnounceEnabled)
        val _ = composeRule.onNodeWithTag("performance_deck_auto_announce_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.config.autoAnnounceEnabled)

        // Tip Jar section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_tip_jar_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_tip_total").assertIsDisplayed()

        // Host Cue Pad section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_welcome").assertIsDisplayed()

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
}
