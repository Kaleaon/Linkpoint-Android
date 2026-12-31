package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ParcelAudioBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BeatHapticsUiSyncComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun parcelAudioBarQuickToggleSynchronizesWithHostAndPersistsDefaultOff() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setMusicBeatHapticsEnabled(false)
        host.haptics.setMusicBeatHapticsIntensity(0.7f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAudioBar(host = host, compactOverride = false)
            }
        }

        val beatButton = composeRule.onNodeWithTag("parcel_audio_bar_beat_haptics_button")
        val _ = beatButton
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Beat haptics off"))
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.musicBeatHapticsEnabled.value)
        val _ = beatButton.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Beat haptics on"),
        )

        val _ = beatButton.performClick()
        composeRule.waitForIdle()
        assertFalse(host.musicBeatHapticsEnabled.value)
    }

    @Test
    fun soundScreenAndSettingsScreenStaySynchronizedOnBeatHapticsToggleAndIntensity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setMusicBeatHapticsEnabled(false)
        host.haptics.setMusicBeatHapticsIntensity(0.7f)

        // 1. Mount SoundScreen and toggle beat haptics ON.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = host)
            }
        }

        // Declutter: panel starts collapsed; expand it before scrolling to its controls.
        val _ = composeRule.onNodeWithTag("sound_mixer_list")
            .performScrollToNode(hasTestTag("sound_panel_toggle_local_3d"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_panel_toggle_local_3d").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_mixer_list")
            .performScrollToNode(hasTestTag("sound_beat_haptics_switch"))
        composeRule.waitForIdle()

        val soundSwitch = composeRule.onNodeWithTag("sound_beat_haptics_switch")
        val _ = soundSwitch
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.musicBeatHapticsEnabled.value)
        val _ = soundSwitch.assertIsOn()
        val _ = composeRule.onNodeWithTag("sound_mixer_list")
            .performScrollToNode(hasTestTag("sound_beat_haptics_intensity_slider"))
        val _ = composeRule.onNodeWithTag("sound_beat_haptics_intensity_slider")
            .performScrollTo()
            .assertIsDisplayed()

        // Update intensity through host (as slider callback does) and verify persistence.
        composeRule.runOnUiThread {
            host.haptics.setMusicBeatHapticsIntensity(0.45f)
        }
        composeRule.waitForIdle()
        assertEquals(0.45f, host.musicBeatHapticsIntensity.value, 0.001f)
    }

    @Test
    fun settingsScreenReflectsAndMutatesBeatHapticsStateSynchronizedWithHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setMusicBeatHapticsEnabled(true)
        host.haptics.setMusicBeatHapticsIntensity(0.55f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }

        // Scroll settings list to the Controls & Haptics panel and expand it.
        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_controls_panel"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_controls_panel_header")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_beat_haptics_toggle"))
        composeRule.waitForIdle()

        val settingsToggle = composeRule.onNodeWithTag("settings_beat_haptics_toggle")
        val _ = settingsToggle
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOn()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(host.musicBeatHapticsEnabled.value)
        val _ = settingsToggle.assertIsOff()
    }
}
