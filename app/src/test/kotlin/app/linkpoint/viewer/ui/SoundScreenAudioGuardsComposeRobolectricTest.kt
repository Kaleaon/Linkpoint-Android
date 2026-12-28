package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SoundScreenAudioGuardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveSoundTargetIndexMapsNamedPanelKeys() {
        assertEquals(0, resolveSoundTargetIndex(SOUND_VOICE_PANEL_KEY))
        assertEquals(4, resolveSoundTargetIndex(SOUND_UI_SOUNDS_PANEL_KEY))
        assertEquals(5, resolveSoundTargetIndex(SOUND_NOTIFICATIONS_PANEL_KEY))
        assertEquals(-1, resolveSoundTargetIndex("unknown_panel"))
    }

    @Test
    fun uiSoundCategorySwitchesDisableWhenUiSoundsOffAndReenableWhenOn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSoundTargetKey.value = SOUND_UI_SOUNDS_PANEL_KEY
        app.host.setAudio {
            it.copy(
                masterMuted = false,
                uiSoundsOn = true,
                chatSoundsOn = true,
                imAndGroupSoundsOn = true,
                inventoryAndCommerceSoundsOn = true,
                worldEventSoundsOn = true,
                cameraAndUiSoundsOn = true,
                uiInteractionSoundsOn = true,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Deep-link target key should be consumed after scrolling to local_ui_sounds
        assertNull(app.host.openSoundTargetKey.value)

        val categoryTags = listOf(
            "sound_category_chat",
            "sound_category_im_groups",
            "sound_category_inventory_commerce",
            "sound_category_world_events",
            "sound_category_camera_ui",
        )
        val list = composeRule.onNodeWithTag("sound_mixer_list")

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
        }

        // Turning off UI sounds disables all five category switches and interaction cues
        app.host.setAudio { it.copy(uiSoundsOn = false) }
        composeRule.waitForIdle()

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsNotEnabled()
        }
        val _ = list.performScrollToNode(hasTestTag("sound_ui_interaction_switch"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_ui_interaction_switch").assertIsNotEnabled()

        // Turning UI sounds back on re-enables all five category switches
        app.host.setAudio { it.copy(uiSoundsOn = true) }
        composeRule.waitForIdle()

        for (tag in categoryTags) {
            val _ = list.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(tag).assertIsEnabled()
        }
    }

    @Test
    fun masterVolumeSliderDisablesWhenMutedAndDeepLinkScrollsToVoiceSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSoundTargetKey.value = SOUND_VOICE_PANEL_KEY
        app.host.setAudio { it.copy(masterMuted = true, masterVolume = 0.6f) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        assertNull(app.host.openSoundTargetKey.value)
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_master_slider"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_master_slider").assertIsNotEnabled()

        app.host.setAudio { it.copy(masterMuted = false) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_master_slider").assertIsEnabled()
    }
}
