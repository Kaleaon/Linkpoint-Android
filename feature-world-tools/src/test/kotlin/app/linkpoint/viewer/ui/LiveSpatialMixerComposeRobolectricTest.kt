package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.ActiveSoundInfo
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LiveSpatialMixerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun liveSpatialMixerRendersActiveEmittersTogglesSessionMuteAndResetsAllOverrides() {
        val boomboxId = UUID.fromString("11111111-0000-4000-8000-000000000001")
        val fountainId = UUID.fromString("11111111-0000-4000-8000-000000000002")
        val soundA = UUID.fromString("22222222-0000-4000-8000-000000000001")
        val soundB = UUID.fromString("22222222-0000-4000-8000-000000000002")

        var overrides by mutableStateOf(SoundSourceOverrides(gains = mapOf(boomboxId to 0.25f)))
        val sources = listOf(
            ActiveSoundInfo(
                objectId = boomboxId,
                ownerId = null,
                soundId = soundA,
                label = "Gesture Boombox",
                distanceMeters = 3.2f,
                loudness = 0.85f,
                looping = true,
                sourceCategory = SoundSourceCategory.OBJECT,
            ),
            ActiveSoundInfo(
                objectId = fountainId,
                ownerId = null,
                soundId = soundB,
                label = "Fountain Ambience",
                distanceMeters = 8.4f,
                loudness = 0.40f,
                looping = true,
                sourceCategory = SoundSourceCategory.OBJECT,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSpatialMixerSection(
                    activeSources = sources,
                    overrides = overrides,
                    onSetSourceGain = { key, gain ->
                        overrides = overrides.copy(
                            gains = overrides.gains + (key to gain),
                            muted = overrides.muted - key,
                        )
                    },
                    onToggleSessionMute = { key ->
                        val nextMuted = if (key in overrides.muted) {
                            overrides.muted - key
                        } else {
                            overrides.muted + key
                        }
                        overrides = overrides.copy(muted = nextMuted)
                    },
                    onResetAllOverrides = {
                        overrides = SoundSourceOverrides()
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("live_spatial_mixer_section").assertIsDisplayed()
        // Live Spatial Mixer accordion starts collapsed by default with an active-override badge.
        composeRule.onNodeWithTag("live_spatial_mixer_reset_all").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("sound_live_mixer_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_live_mixer_accordion").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Gesture Boombox").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Fountain Ambience").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("live_mixer_percent_$boomboxId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("25%").assertIsDisplayed()

        // Verify 48dp touch targets on mute toggle, slider, and Reset All button.
        val muteBtn = composeRule.onNodeWithTag("live_mixer_mute_$boomboxId")
        val slider = composeRule.onNodeWithTag("live_mixer_slider_$boomboxId")
        val resetAll = composeRule.onNodeWithTag("live_spatial_mixer_reset_all")
        val _ = muteBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = slider.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = resetAll.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Toggling session mute keeps the row visible so the resident can unmute it.
        val _ = muteBtn.performClick()
        assertTrue(overrides.isMuted(boomboxId))
        val _ = composeRule.onNodeWithTag("live_mixer_row_$boomboxId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("0%").assertIsDisplayed()

        // Tapping Reset All clears all gain and mute overrides and hides the Reset All button.
        val _ = resetAll.performClick()
        assertFalse(overrides.hasOverrides)
        assertEquals(1f, overrides.gainFor(boomboxId), 1e-5f)
        composeRule.onNodeWithTag("live_spatial_mixer_reset_all").assertDoesNotExist()
    }

    @Test
    fun liveSpatialMixerShowsEmptyStateWhenNoActiveSources() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSpatialMixerSection(
                    activeSources = emptyList(),
                    overrides = SoundSourceOverrides(),
                    onSetSourceGain = { _, _ -> },
                    onToggleSessionMute = {},
                    onResetAllOverrides = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("live_spatial_mixer_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_live_mixer_accordion").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("live_spatial_mixer_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("live_spatial_mixer_reset_all").assertDoesNotExist()
    }
}
