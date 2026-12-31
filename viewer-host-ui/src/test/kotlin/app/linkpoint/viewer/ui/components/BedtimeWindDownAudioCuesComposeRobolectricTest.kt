package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BedtimeWindDownAudioCuesComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sleepTimerChipEmitsZeroButtonTapAndOpeningBedtimeSheetEmitsOnlyDrawerOpen() {
        val emittedSounds = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(false)
        var standaloneClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { emittedSounds += it }) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SleepTimerChip(
                            sleepTimerState = SleepTimerState(),
                            onClick = { standaloneClicks++ },
                            modifier = Modifier.testTag("standalone_sleep_timer_chip"),
                        )
                        SleepTimerChip(
                            sleepTimerState = SleepTimerState(),
                            onClick = { sheetOpen = true },
                            modifier = Modifier.testTag("modal_sleep_timer_chip"),
                        )
                        if (sheetOpen) {
                            BedtimeWindDownSheet(
                                sleepTimerState = SleepTimerState(),
                                audioSettings = AudioSettings(),
                                onStartPreset = {},
                                onFadeSecondsChange = {},
                                onPostFadeActionChange = {},
                                onExtend15m = {},
                                onCancelTimer = {},
                                onDismiss = { sheetOpen = false },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Default SleepTimerChip suppresses BUTTON_TAP so modal triggers stay silent.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("standalone_sleep_timer_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, standaloneClicks)
        assertEquals(emptyList<UiInteractionSound>(), emittedSounds)

        // Opening BedtimeWindDownSheet from SleepTimerChip emits only DRAWER_OPEN.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("modal_sleep_timer_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), emittedSounds)
    }

    @Test
    fun bedtimeActionRadioRowsEmitSelectionTickOnChangeAndSilenceOnReselection() {
        val emittedSounds = mutableListOf<UiInteractionSound>()
        var selectedAction by mutableStateOf(SleepTimerPostFadeAction.PAUSE_STREAM)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { emittedSounds += it }) {
                    var settings by remember {
                        mutableStateOf(
                            AudioSettings(
                                sleepTimerDefaultMinutes = 30,
                                sleepTimerFadeSeconds = 30,
                                sleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
                            ),
                        )
                    }
                    BedtimeWindDownSheetContent(
                        sleepTimerState = SleepTimerState(),
                        audioSettings = settings,
                        onStartPreset = {},
                        onFadeSecondsChange = {},
                        onPostFadeActionChange = { action ->
                            selectedAction = action
                            settings = settings.copy(sleepTimerPostFadeAction = action)
                        },
                        onExtend15m = {},
                        onCancelTimer = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Tapping the already-selected radio row stays silent.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("bedtime_action_pause").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SleepTimerPostFadeAction.PAUSE_STREAM, selectedAction)
        assertEquals(emptyList<UiInteractionSound>(), emittedSounds)
        val _ = composeRule.onNodeWithTag("bedtime_action_pause").assertIsSelected()

        // Selecting a different radio row emits SELECTION_TICK.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        val _ = composeRule.onNodeWithTag("bedtime_action_away").assertIsSelected()

        // Re-selecting the newly active radio row stays silent.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        assertEquals(emptyList<UiInteractionSound>(), emittedSounds)

        // Switching to the third radio row emits SELECTION_TICK.
        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("bedtime_action_disconnect").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT, selectedAction)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        val _ = composeRule.onNodeWithTag("bedtime_action_disconnect").assertIsSelected()
    }

    @Test
    fun sleepTimerChipOpeningBedtimeSheetAndSelectingPresetEmitsExpectedAudioCues() {
        var startedMinutes = 0
        var sheetOpen by mutableStateOf(false)
        var timerState by mutableStateOf(SleepTimerState())
        val settings = AudioSettings(musicOn = true, musicVolume = 0.7f)
        val emittedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { emittedSounds += it }) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SleepTimerChip(
                            sleepTimerState = timerState,
                            onClick = { sheetOpen = true },
                            modifier = Modifier.testTag("parcel_audio_bar_sleep_timer_chip"),
                        )
                        if (sheetOpen) {
                            BedtimeWindDownSheet(
                                sleepTimerState = timerState,
                                audioSettings = settings,
                                onStartPreset = { minutes ->
                                    startedMinutes = minutes
                                    timerState = SleepTimerState(
                                        isActive = true,
                                        remainingMs = minutes * 60_000L,
                                        totalDurationMs = minutes * 60_000L,
                                        fadeDurationMs = 30_000L,
                                    )
                                    sheetOpen = false
                                },
                                onFadeSecondsChange = {},
                                onPostFadeActionChange = {},
                                onExtend15m = {},
                                onCancelTimer = {},
                                onDismiss = { sheetOpen = false },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), emittedSounds)

        emittedSounds.clear()
        val _ = composeRule.onNodeWithTag("bedtime_preset_45m").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(45, startedMinutes)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
    }
}
