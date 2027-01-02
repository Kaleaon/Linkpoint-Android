package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SleepTimerPostFadeAction
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BedtimeWindDownSheet
import app.linkpoint.viewer.ui.components.BedtimeWindDownSheetContent
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class BedtimeWindDownComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun parcelAudioBarStartsTimerInTwoTapsAndFitsCompact320dpViewport() {
        var startedMinutes = 0
        var sheetOpen by mutableStateOf(false)
        var timerState by mutableStateOf(SleepTimerState())
        val settings = AudioSettings(musicOn = true, musicVolume = 0.7f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(
                            activeMusicUrl = "https://stream.example.com/lofi",
                            music = StreamStatus.PLAYING,
                            musicMeta = StreamMeta(nowPlaying = "Night Drift", station = "Lo-Fi Radio"),
                        ),
                        audioSettings = settings,
                        compact = true,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                        sleepTimerState = timerState,
                        onOpenSleepTimer = { sheetOpen = true },
                    )
                    if (sheetOpen) {
                        BedtimeWindDownSheetContent(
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
                        )
                    }
                }
            }
        }

        // Tap 1: open bedtime sheet from ParcelAudioBar sleep timer chip
        val chipNode = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
        chipNode.assertIsDisplayed()
        chipNode.assertHeightIsAtLeast(48.dp)
        val bounds = chipNode.getUnclippedBoundsInRoot()
        assertTrue("Sleep timer chip must stay within 320dp viewport: $bounds", bounds.right <= 321.dp)
        chipNode.performClick()

        // Tap 2: select 30m preset to start countdown
        composeRule.onNodeWithTag("bedtime_preset_30m").assertIsDisplayed().performClick()
        assertEquals(30, startedMinutes)

        // Bar now shows live countdown readout
        composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
            .assertIsDisplayed()
            .assertTextContains("30:00", substring = true)
    }

    @Test
    fun bedtimeWindDownSheetSupportsPresetsCustomFadePostFadeExtendAndCancel() {
        var startedMinutes = 0
        var selectedAction by mutableStateOf(SleepTimerPostFadeAction.PAUSE_STREAM)
        var extendedCount = 0
        var canceledCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                var settings by remember {
                    mutableStateOf(
                        AudioSettings(
                            sleepTimerDefaultMinutes = 30,
                            sleepTimerFadeSeconds = 30,
                            sleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
                        ),
                    )
                }
                var activeState by remember {
                    mutableStateOf(
                        SleepTimerState(
                            isActive = true,
                            remainingMs = (28 * 60 + 14) * 1_000L,
                            totalDurationMs = 30 * 60_000L,
                            fadeDurationMs = 30_000L,
                            postFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
                        ),
                    )
                }
                BedtimeWindDownSheetContent(
                    sleepTimerState = activeState,
                    audioSettings = settings,
                    onStartPreset = { mins ->
                        startedMinutes = mins
                        activeState = activeState.copy(
                            isActive = true,
                            remainingMs = mins * 60_000L,
                            totalDurationMs = mins * 60_000L,
                        )
                    },
                    onFadeSecondsChange = { fade ->
                        settings = settings.copy(sleepTimerFadeSeconds = fade)
                    },
                    onPostFadeActionChange = { action ->
                        selectedAction = action
                        settings = settings.copy(sleepTimerPostFadeAction = action)
                        activeState = activeState.copy(postFadeAction = action)
                    },
                    onExtend15m = { extendedCount++ },
                    onCancelTimer = {
                        canceledCount++
                        activeState = activeState.copy(isActive = false, remainingMs = 0L)
                    },
                )
            }
        }

        // Countdown readout and all 4 presets visible
        composeRule.onNodeWithTag("bedtime_countdown_readout")
            .assertIsDisplayed()
            .assertTextContains("28:14", substring = true)
        composeRule.onNodeWithTag("bedtime_preset_15m").assertIsDisplayed()
        composeRule.onNodeWithTag("bedtime_preset_30m").assertIsDisplayed()
        composeRule.onNodeWithTag("bedtime_preset_45m").assertIsDisplayed()
        composeRule.onNodeWithTag("bedtime_preset_60m").assertIsDisplayed()

        // Custom duration entry
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle").performClick()
        composeRule.onNodeWithTag("bedtime_custom_minutes_input").performTextClearance()
        composeRule.onNodeWithTag("bedtime_custom_minutes_input").performTextInput("20")
        composeRule.onNodeWithTag("bedtime_custom_minutes_start").performClick()
        assertEquals(20, startedMinutes)

        // Post-fade actions & lock-screen preview strip
        composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        composeRule.onNodeWithTag("bedtime_action_disconnect").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT, selectedAction)
        composeRule.onNodeWithTag("bedtime_notification_preview").performScrollTo().assertIsDisplayed()

        // +15m and Cancel timer actions meet 48dp touch target
        composeRule.onNodeWithTag("bedtime_extend_15m_button")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, extendedCount)

        composeRule.onNodeWithTag("bedtime_cancel_timer_button")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, canceledCount)

        // After cancel, +15m and Cancel become disabled
        composeRule.onNodeWithTag("bedtime_extend_15m_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("bedtime_cancel_timer_button").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun skeuomorphSleepTimerChipFitsCompact320dpViewportAndOpensSheet() {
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
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ParcelAudioBarContent(
                            audioState = ParcelAudioState(
                                activeMusicUrl = "https://stream.example.com/lofi",
                                music = StreamStatus.PLAYING,
                                musicMeta = StreamMeta(nowPlaying = "Night Drift", station = "Lo-Fi Radio"),
                            ),
                            audioSettings = settings,
                            compact = true,
                            onPrimaryAction = {},
                            onToggleMusicMute = {},
                            onVolumeChange = {},
                            sleepTimerState = timerState,
                            onOpenSleepTimer = { sheetOpen = true },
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

        val chipNode = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
        chipNode.assertIsDisplayed()
        chipNode.assertHeightIsAtLeast(48.dp)
        val inactiveBounds = chipNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Skeuomorph sleep timer chip must stay within 320dp viewport: $inactiveBounds",
            inactiveBounds.right <= 321.dp,
        )
        emittedSounds.clear()
        chipNode.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), emittedSounds)

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_preset_45m").assertIsDisplayed().performClick()
        assertEquals(45, startedMinutes)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)

        val activeChipNode = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
        activeChipNode
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("45:00", substring = true)
        val activeBounds = activeChipNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Active Skeuomorph sleep timer chip must stay within 320dp viewport: $activeBounds",
            activeBounds.right <= 321.dp,
        )
    }

    @Test
    fun skeuomorphBedtimeSheetRendersThemedPresetsAndSkeuomorphRadioIndicators() {
        val startedPresets = mutableListOf<Int>()
        var selectedAction by mutableStateOf(SleepTimerPostFadeAction.PAUSE_STREAM)
        val emittedSounds = mutableListOf<UiInteractionSound>()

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
                    var activeState by remember {
                        mutableStateOf(
                            SleepTimerState(
                                isActive = true,
                                remainingMs = 30 * 60_000L,
                                totalDurationMs = 30 * 60_000L,
                                fadeDurationMs = 30_000L,
                                postFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
                            ),
                        )
                    }
                    BedtimeWindDownSheetContent(
                        sleepTimerState = activeState,
                        audioSettings = settings,
                        onStartPreset = { mins ->
                            startedPresets += mins
                            activeState = activeState.copy(
                                isActive = true,
                                remainingMs = mins * 60_000L,
                                totalDurationMs = mins * 60_000L,
                            )
                        },
                        onFadeSecondsChange = { fade ->
                            settings = settings.copy(sleepTimerFadeSeconds = fade)
                        },
                        onPostFadeActionChange = { action ->
                            selectedAction = action
                            settings = settings.copy(sleepTimerPostFadeAction = action)
                            activeState = activeState.copy(postFadeAction = action)
                        },
                        onExtend15m = {},
                        onCancelTimer = {},
                    )
                }
            }
        }

        // All five preset pills remain clickable with their existing bedtime_preset_* tags and emit 1 sound each
        for (minutes in listOf(15, 30, 45, 60)) {
            emittedSounds.clear()
            composeRule.onNodeWithTag("bedtime_preset_${minutes}m")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        }
        assertEquals(listOf(15, 30, 45, 60), startedPresets)

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        composeRule.onNodeWithTag("bedtime_custom_minutes_input").assertIsDisplayed()
        // Collapse custom input before scrolling to radio rows
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle").performClick()

        // All three post-fade rows render skin_radio_skeuomorph indicators and preserve callbacks
        composeRule.onNodeWithTag("bedtime_action_pause").performScrollTo().assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("bedtime_action_disconnect").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag("skin_radio_skeuomorph", useUnmergedTree = true).assertCountEquals(3)

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_action_pause").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_STREAM, selectedAction)
        assertEquals(emptyList<UiInteractionSound>(), emittedSounds)
        composeRule.onNodeWithTag("bedtime_action_pause").assertIsSelected()

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        composeRule.onNodeWithTag("bedtime_action_away").assertIsSelected()

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        assertEquals(emptyList<UiInteractionSound>(), emittedSounds)

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_action_disconnect").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_DISCONNECT, selectedAction)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        composeRule.onNodeWithTag("bedtime_action_disconnect").assertIsSelected()

        emittedSounds.clear()
        composeRule.onNodeWithTag("bedtime_action_pause").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_STREAM, selectedAction)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), emittedSounds)
        composeRule.onNodeWithTag("bedtime_action_pause").assertIsSelected()
    }

    @Test
    fun metroChipDisabledPackAndSkeuomorphHighContrastPreservePresetAndRadioControls() {
        var startedMinutes = 0
        var selectedAction by mutableStateOf(SleepTimerPostFadeAction.PAUSE_STREAM)
        var layoutPack by mutableStateOf(LayoutPacks.METRO)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
                highContrastOverride = highContrast,
            ) {
                BedtimeWindDownSheetContent(
                    sleepTimerState = SleepTimerState(),
                    audioSettings = AudioSettings(sleepTimerPostFadeAction = selectedAction),
                    onStartPreset = { startedMinutes = it },
                    onFadeSecondsChange = {},
                    onPostFadeActionChange = { selectedAction = it },
                    onExtend15m = {},
                    onCancelTimer = {},
                )
            }
        }

        // Metro disables chip fills (look.chipsEnabled == false); hairline fallback must remain clickable
        composeRule.onNodeWithTag("bedtime_preset_15m").assertIsDisplayed().performClick()
        assertEquals(15, startedMinutes)
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("bedtime_custom_minutes_input").assertIsDisplayed()

        // High-contrast Skeuomorph keeps all three SkinRadioIndicator wells rendered and selectable
        composeRule.runOnUiThread {
            layoutPack = LayoutPacks.SKEUOMORPH
            highContrast = true
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bedtime_action_away").performScrollTo().performClick()
        assertEquals(SleepTimerPostFadeAction.PAUSE_AND_AWAY, selectedAction)
        composeRule.onAllNodesWithTag("skin_radio_skeuomorph", useUnmergedTree = true).assertCountEquals(3)
    }

    @Test
    fun bedtimeWindDownSheetExposesTalkBackSemanticsHeadingsLiveRegionAndMergedPreview() {
        var settings by mutableStateOf(
            AudioSettings(
                sleepTimerDefaultMinutes = 30,
                sleepTimerFadeSeconds = 45,
                sleepTimerPostFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
            ),
        )
        val activeState = SleepTimerState(
            isActive = true,
            remainingMs = (28 * 60 + 14) * 1_000L,
            totalDurationMs = 30 * 60_000L,
            fadeDurationMs = 45_000L,
            postFadeAction = SleepTimerPostFadeAction.PAUSE_STREAM,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BedtimeWindDownSheet(
                    sleepTimerState = activeState,
                    audioSettings = settings,
                    onStartPreset = {},
                    onFadeSecondsChange = { fade -> settings = settings.copy(sleepTimerFadeSeconds = fade) },
                    onPostFadeActionChange = {},
                    onExtend15m = {},
                    onCancelTimer = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Headings: sheet title and "When timer ends" section label
        val titleNode = composeRule.onNodeWithText("Bedtime Wind-Down").fetchSemanticsNode()
        assertTrue(
            "Sheet title must expose Heading semantics",
            SemanticsProperties.Heading in titleNode.config,
        )
        val whenEndsNode = composeRule.onNodeWithText("When timer ends")
            .performScrollTo()
            .fetchSemanticsNode()
        assertTrue(
            "When timer ends label must expose Heading semantics",
            SemanticsProperties.Heading in whenEndsNode.config,
        )

        // Polite live region on countdown subtitle only (not on per-second readout)
        val subtitleNode = composeRule.onNodeWithTag("bedtime_countdown_subtitle").fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            subtitleNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val readoutNode = composeRule.onNodeWithTag("bedtime_countdown_readout").fetchSemanticsNode()
        assertNull(
            "Countdown readout must not set LiveRegion to avoid per-second TalkBack chatter",
            readoutNode.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Preset group: SelectableGroup + Role.RadioButton on the 4 duration pills
        val presetGroupNode = composeRule.onNodeWithTag("bedtime_preset_group").fetchSemanticsNode()
        assertTrue(
            "Duration preset container must expose SelectableGroup semantics",
            SemanticsProperties.SelectableGroup in presetGroupNode.config,
        )
        for (minutes in listOf(15, 30, 45, 60)) {
            val pillNode = composeRule.onNodeWithTag("bedtime_preset_${minutes}m").fetchSemanticsNode()
            assertEquals(
                "Preset ${minutes}m pill must expose Role.RadioButton",
                Role.RadioButton,
                pillNode.config.getOrNull(SemanticsProperties.Role),
            )
        }

        // Custom toggle: Role.Button + expandable stateDescription
        val customToggleCollapsed = composeRule.onNodeWithTag("bedtime_preset_custom_toggle").fetchSemanticsNode()
        assertEquals(Role.Button, customToggleCollapsed.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Collapsed", customToggleCollapsed.config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle").performClick()
        composeRule.waitForIdle()
        val customToggleExpanded = composeRule.onNodeWithTag("bedtime_preset_custom_toggle").fetchSemanticsNode()
        assertEquals("Expanded", customToggleExpanded.config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithTag("bedtime_preset_custom_toggle").performClick()
        composeRule.waitForIdle()

        // Fade slider: ContentDescription and StateDescription bound to label and formatted value
        val sliderNode = composeRule.onNodeWithTag("bedtime_fade_slider")
            .performScrollTo()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Fade-out duration"),
            sliderNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            "45s",
            sliderNode.config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Post-fade radio rows: Role.RadioButton without stateDescription overriding native selection state
        for (tag in listOf("bedtime_action_pause", "bedtime_action_away", "bedtime_action_disconnect")) {
            val rowNode = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .fetchSemanticsNode()
            assertEquals(Role.RadioButton, rowNode.config.getOrNull(SemanticsProperties.Role))
            assertNull(
                "Radio row $tag must not overwrite native TalkBack selection stateDescription",
                rowNode.config.getOrNull(SemanticsProperties.StateDescription),
            )
        }

        // Notification preview: single merged non-clickable node without decorative middle-dot separators
        val previewNode = composeRule.onNodeWithTag("bedtime_notification_preview")
            .performScrollTo()
            .fetchSemanticsNode()
        assertTrue(
            "Notification preview must merge descendants into a single node",
            previewNode.children.isEmpty(),
        )
        assertNull(
            "Notification preview must not expose an OnClick action",
            previewNode.config.getOrNull(SemanticsActions.OnClick),
        )
        val mergedTexts = previewNode.config.getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text }
        assertTrue("Merged preview should include status text: $mergedTexts", mergedTexts.any { it.contains("Sleep timer") })
        assertTrue("Merged preview should include Pause label: $mergedTexts", mergedTexts.any { it.equals("Pause", ignoreCase = true) })
        assertTrue("Merged preview should include Stop label: $mergedTexts", mergedTexts.any { it.equals("Stop", ignoreCase = true) })
        assertTrue("Merged preview should include +15m label: $mergedTexts", mergedTexts.contains("+15m"))
        assertFalse(
            "Decorative middle-dot separators must be cleared from preview semantics: $mergedTexts",
            mergedTexts.any { it == "·" },
        )
    }

    @Test
    fun pressHighContrastScalesBedtimeDividersToTwoDpAndPreservesRectangularCardShape() {
        var layoutPack by mutableStateOf(LayoutPacks.PRESS)
        var highContrast by mutableStateOf(false)
        var capturedCardShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = layoutPack,
                highContrastOverride = highContrast,
            ) {
                capturedCardShape = LocalLinkpointLook.current.cardShape
                BedtimeWindDownSheetContent(
                    sleepTimerState = SleepTimerState(
                        isActive = true,
                        remainingMs = 15 * 60_000L,
                        totalDurationMs = 15 * 60_000L,
                        fadeDurationMs = 30_000L,
                    ),
                    audioSettings = AudioSettings(),
                    onStartPreset = {},
                    onFadeSecondsChange = {},
                    onPostFadeActionChange = {},
                    onExtend15m = {},
                    onCancelTimer = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Standard Press: 1.dp hairline dividers and RectangleShape cards
        assertEquals("Press cardShape must be RectangleShape", RectangleShape, capturedCardShape)
        for (tag in listOf("bedtime_action_divider_1", "bedtime_action_divider_2")) {
            val height = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .getUnclippedBoundsInRoot()
                .height
            assertTrue(
                "Standard Press $tag height ($height) must stay ~1.dp",
                height >= 0.5.dp && height <= 1.5.dp,
            )
        }
        composeRule.onNodeWithTag("bedtime_notification_preview").performScrollTo().assertIsDisplayed()

        // High Contrast Press: >= 2.dp dividers and RectangleShape cards
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        assertEquals("High Contrast Press cardShape must stay RectangleShape", RectangleShape, capturedCardShape)
        for (tag in listOf("bedtime_action_divider_1", "bedtime_action_divider_2")) {
            val height = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .getUnclippedBoundsInRoot()
                .height
            assertTrue(
                "High Contrast Press $tag height ($height) must be >= 2.dp",
                height >= 2.dp,
            )
        }

        // Non-Press pack preserves its own rounded card shape
        composeRule.runOnUiThread {
            layoutPack = LayoutPacks.DEFAULT
            highContrast = false
        }
        composeRule.waitForIdle()
        assertTrue(
            "Default pack cardShape must remain non-rectangular (got $capturedCardShape)",
            capturedCardShape != RectangleShape,
        )
    }
}
