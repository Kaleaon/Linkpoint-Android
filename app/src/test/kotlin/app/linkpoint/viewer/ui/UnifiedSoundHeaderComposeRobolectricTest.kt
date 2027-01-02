package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HeaderSoundState
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetContent
import app.linkpoint.viewer.ui.components.resolveHeaderSoundIndicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
class UnifiedSoundHeaderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveHeaderSoundIndicatorEnforcesPriorityErrorOverMutedOverVoiceOverMusicOverIdle() {
        val idle = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = false, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.IDLE),
            voiceState = VoiceSessionState.IDLE,
        )
        assertEquals(HeaderSoundState.IDLE, idle.state)
        assertFalse(idle.isActiveSunken)

        val musicActive = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = false, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.PLAYING),
            voiceState = VoiceSessionState.IDLE,
        )
        assertEquals(HeaderSoundState.MUSIC_ACTIVE, musicActive.state)
        assertTrue(musicActive.isActiveSunken)

        val voiceOverMusic = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = false, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.PLAYING),
            voiceState = VoiceSessionState.CONNECTED,
        )
        assertEquals(HeaderSoundState.VOICE_LIVE, voiceOverMusic.state)
        assertTrue(voiceOverMusic.isActiveSunken)

        val mutedOverVoice = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = true, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.PLAYING),
            voiceState = VoiceSessionState.CONNECTED,
        )
        assertEquals(HeaderSoundState.MASTER_MUTED, mutedOverVoice.state)
        assertTrue(mutedOverVoice.isActiveSunken)

        val voiceErrorOverMuted = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = true, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.PLAYING),
            voiceState = VoiceSessionState.FAILED,
        )
        assertEquals(HeaderSoundState.ERROR, voiceErrorOverMuted.state)
        assertFalse(voiceErrorOverMuted.isActiveSunken)

        val musicErrorOverMuted = resolveHeaderSoundIndicator(
            audioSettings = AudioSettings(masterMuted = true, musicOn = true),
            parcelAudioState = ParcelAudioState(music = StreamStatus.ERROR),
            voiceState = VoiceSessionState.IDLE,
        )
        assertEquals(HeaderSoundState.ERROR, musicErrorOverMuted.state)
        assertFalse(musicErrorOverMuted.isActiveSunken)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactHeaderRendersSingleSoundButtonAndOpensUnifiedSoundSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialMuted = host.audioSettings.value.masterMuted

        try {
            if (initialMuted) {
                host.toggleMasterMute()
            }
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Row {
                        HeaderActionIcons(
                            balance = "L$ 1,250",
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            host = host,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val soundNode = composeRule.onNodeWithTag("topbar_sound_button")
            val _ = soundNode.assertIsDisplayed()
            val bounds = soundNode.getUnclippedBoundsInRoot()
            assertTrue("topbar_sound_button width ${bounds.width} >= 48.dp", bounds.width >= 47.5.dp)
            assertTrue("topbar_sound_button height ${bounds.height} >= 48.dp", bounds.height >= 47.5.dp)

            val _ = soundNode.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_sheet_master_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_sheet_music_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("sound_sheet_voice_section").performScrollTo().assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("sound_sheet_master_mute").performClick()
            composeRule.waitForIdle()
            assertTrue("Master mute switch in Sound sheet must toggle host audioSettings.masterMuted", host.audioSettings.value.masterMuted)
        } finally {
            if (host.audioSettings.value.masterMuted != initialMuted) {
                host.toggleMasterMute()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideHeaderRendersSingleSoundButtonAndOpensUnifiedSoundSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Row {
                    HeaderActionIcons(
                        balance = "L$ 2,500",
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        host = host,
                        forceCollapseSecondary = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val soundNode = composeRule.onNodeWithTag("topbar_sound_button")
        val _ = soundNode.assertIsDisplayed()
        val _ = soundNode.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
    }

    @Test
    fun parcelAudioBarContentDefaultsToSingleCollapsedRowWithoutVolumeSlider() {
        val activeState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Midnight Synth", station = "Grid FM"),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ParcelAudioBarContent(
                    audioState = activeState,
                    audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                    compact = false,
                    onPrimaryAction = {},
                    onToggleMusicMute = {},
                    onVolumeChange = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertIsDisplayed()
    }

    @Test
    fun quickPrefsDrawerExposesDirectShortcutToUnifiedSoundSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val shortcut = composeRule.onNodeWithTag("quick_prefs_open_sound_sheet")
        val _ = shortcut.performScrollTo().assertIsDisplayed()
        val _ = shortcut.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
    }

    @Test
    fun soundSheetMusicMuteButtonEmitsDirectionalToggleAudioWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialMusicOn = host.audioSettings.value.musicOn
        val recordedSounds = mutableListOf<UiInteractionSound>()

        try {
            host.setAudio { it.copy(musicOn = true) }
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { recordedSounds += it }) {
                        UnifiedSoundSheetContent(
                            host = host,
                            onClose = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val muteButton = composeRule.onNodeWithTag("sound_sheet_music_mute_button")
            val _ = muteButton.performScrollTo().assertIsDisplayed()

            val _ = muteButton.performClick()
            composeRule.waitForIdle()
            assertFalse("Clicking music mute button should mute parcel music", host.audioSettings.value.musicOn)
            assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), recordedSounds)

            val _ = muteButton.performClick()
            composeRule.waitForIdle()
            assertTrue("Clicking music mute button again should unmute parcel music", host.audioSettings.value.musicOn)
            assertEquals(
                listOf(UiInteractionSound.TOGGLE_OFF, UiInteractionSound.TOGGLE_ON),
                recordedSounds,
            )
            assertFalse(
                "Music mute button must not emit generic BUTTON_TAP cues",
                UiInteractionSound.BUTTON_TAP in recordedSounds,
            )
        } finally {
            host.setAudio { it.copy(musicOn = initialMusicOn) }
        }
    }

    @Test
    fun dictationStringsClearlyIdentifySpeechToTextDistinctFromSpatialVoice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val startLabel = app.getString(FeatureSocialR.string.world_world_chat_bar_dictate_start)
        val stopLabel = app.getString(FeatureSocialR.string.world_world_chat_bar_dictate_stop)
        assertTrue("Dictation start label should mention speech-to-text: $startLabel", startLabel.contains("Speech-to-text", ignoreCase = true))
        assertTrue("Dictation stop label should mention speech-to-text: $stopLabel", stopLabel.contains("speech-to-text", ignoreCase = true))
    }
}
