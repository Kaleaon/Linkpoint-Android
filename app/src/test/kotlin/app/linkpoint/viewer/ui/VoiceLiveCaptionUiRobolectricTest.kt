package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.voice.VoiceCaptionDisplayMode
import app.linkpoint.viewer.voice.VoiceCaptionError
import app.linkpoint.viewer.voice.VoiceCaptionModelDownloadPrompt
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.VoiceCaptionTranslationStatus
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.voice.createVoiceLiveCaptionController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class VoiceLiveCaptionUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun captionOverlayRendersTwoSpeakerAttributedLinesAndMeetsTouchTargets() {
        var copyClicks = 0
        var saveClicks = 0
        var hideClicks = 0

        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Alice Linden",
                    text = "First earlier line",
                    timestampMs = 1_000L,
                    isFinal = true,
                ),
                VoiceCaptionSegment(
                    id = 2L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Bob Builder",
                    text = "Meet at the sandbox plaza",
                    timestampMs = 2_000L,
                    isFinal = true,
                ),
            ),
            partialSegment = VoiceCaptionSegment(
                id = 3L,
                speakerId = UUID.randomUUID(),
                speakerName = "Carol Resident",
                text = "On my way there now",
                timestampMs = 3_000L,
                isFinal = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = state,
                    onCopyTranscript = { copyClicks++ },
                    onSaveTranscript = { saveClicks++ },
                    onHideCaptions = { hideClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("voice_live_caption_overlay").assertIsDisplayed()
        // Only the latest 2 lines (id=2 finalized + id=3 partial) are rendered in the compact overlay.
        composeRule.onNodeWithTag("voice_caption_line_1").assertDoesNotExist()
        composeRule.onNodeWithTag("voice_caption_line_2").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_caption_line_3").assertIsDisplayed()
        composeRule.onNodeWithText("Bob Builder: Meet at the sandbox plaza", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Carol Resident: On my way there now", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("voice_captions_copy_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("voice_captions_save_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("voice_captions_hide_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, copyClicks)
        assertEquals(1, saveClicks)
        assertEquals(1, hideClicks)
    }

    @Test
    fun mixerSectionHidesLiveCaptionsToggleWhenUnsupported() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionsMixerSection(
                    state = VoiceCaptionState(supported = false, enabled = false),
                    feedback = null,
                    onToggleEnabled = {},
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onClearTranscript = {},
                )
            }
        }

        composeRule.onNodeWithTag("voice_live_captions_switch").assertDoesNotExist()
    }

    @Test
    fun mixerSectionShowsToggleAndTranscriptActionsWhenSupported() {
        var toggledTo: Boolean? = null
        var copyClicks = 0
        var saveClicks = 0
        var clearClicks = 0

        val state = VoiceCaptionState(
            supported = true,
            enabled = false,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Alice Linden",
                    text = "Hello world",
                    timestampMs = 1_000L,
                    isFinal = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionsMixerSection(
                    state = state,
                    feedback = null,
                    onToggleEnabled = { toggledTo = it },
                    onCopyTranscript = { copyClicks++ },
                    onSaveTranscript = { saveClicks++ },
                    onClearTranscript = { clearClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("voice_live_captions_switch")
            .assertIsDisplayed()
            .performClick()
        assertEquals(true, toggledTo)

        composeRule.onNodeWithTag("voice_mixer_captions_copy_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("voice_mixer_captions_save_button").assertIsDisplayed().performClick()

        // Tapping Clear opens ConfirmDestructiveDialog instead of clearing immediately.
        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertIsDisplayed().performClick()
        assertEquals(0, clearClicks)
        composeRule.onNodeWithTag("voice_mixer_captions_clear_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(0, clearClicks)
        composeRule.onNodeWithTag("voice_mixer_captions_clear_confirm").assertDoesNotExist()

        // Confirming Clear invokes onClearTranscript once and dismisses the dialog.
        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").performClick()
        composeRule.onNodeWithTag("voice_mixer_captions_clear_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, copyClicks)
        assertEquals(1, saveClicks)
        assertEquals(1, clearClicks)
        composeRule.onNodeWithTag("voice_mixer_captions_clear_confirm").assertDoesNotExist()
    }

    @Test
    fun captionOverlayRendersLocalizedResourceForEveryErrorVariant() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var currentError by mutableStateOf<VoiceCaptionError?>(VoiceCaptionError.LANGUAGE_UNAVAILABLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        error = currentError,
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                )
            }
        }

        val expectedByError = listOf(
            VoiceCaptionError.LANGUAGE_UNAVAILABLE to R.string.social_voice_captions_error_language_unavailable,
            VoiceCaptionError.RECOGNIZER_BUSY to R.string.social_voice_captions_error_recognizer_busy,
            VoiceCaptionError.AUDIO_INTERRUPTED to R.string.social_voice_captions_error_audio_interrupted,
            VoiceCaptionError.UNAVAILABLE to R.string.social_voice_captions_error_unavailable,
        )

        for ((error, resId) in expectedByError) {
            composeRule.runOnIdle { currentError = error }
            composeRule.onNodeWithTag("voice_captions_error")
                .assertIsDisplayed()
                .assertTextEquals(context.getString(resId))
        }
    }

    @Test
    @Config(qualifiers = "+ja")
    fun captionOverlayRendersJapaneseLocalizedErrorString() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        error = VoiceCaptionError.LANGUAGE_UNAVAILABLE,
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                )
            }
        }

        composeRule.onNodeWithTag("voice_captions_error")
            .assertIsDisplayed()
            .assertTextEquals("端末内の音声言語パックが利用できません。")
    }

    @Test
    fun captionOverlayPositionButtonMeetsTouchTargetAndCyclesDetents() {
        // Position detents retired: Hud2dClusterId.VOICE_CAPTIONS owns placement,
        // so no position button composes and the overlay stays at its host offset.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 300.dp),
                ) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        composeRule.onNodeWithTag("voice_captions_position_button").assertDoesNotExist()
        overlay.assertIsDisplayed()
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 1f)
        // Remaining header controls keep the 48dp touch target.
        composeRule.onNodeWithTag("voice_captions_hide_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun captionOverlayCycleButtonAdvancesToDistinctDetentAfterManualDrag() {
        // Manual drag no longer offsets the overlay (retired with the detent button).
        val density = ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 300.dp),
                ) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        composeRule.onNodeWithTag("voice_captions_position_button").assertDoesNotExist()
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y
        overlay.performTouchInput {
            down(center)
            moveBy(Offset(0f, -50f * density))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun captionOverlayKeyboardStepsClampAndResetPosition() {
        // Keyboard positioning retired with the detent button: arrows traverse
        // past the overlay controls without moving the overlay.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 300.dp),
                ) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        composeRule.onNodeWithTag("voice_captions_position_button").assertDoesNotExist()
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y
        val hideButton = composeRule.onNodeWithTag("voice_captions_hide_button")
        hideButton.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = hideButton.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 1f)
        val _ = hideButton.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    fun captionOverlayCustomAccessibilityActionsMoveClampAndResetPosition() {
        // Move/reset custom accessibility actions retired with drag positioning;
        // the overlay must not expose them (Hud2d editor owns placement).
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 300.dp),
                ) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y
        val customActions = overlay.fetchSemanticsNode().config
            .getOrElse(SemanticsActions.CustomActions) { emptyList() }
        assertTrue(
            "Retired caption move/reset custom actions must not be exposed: $customActions",
            customActions.isEmpty(),
        )
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    fun mixerSectionShowsTranslationControlsSpokenLanguageAndDisplayModeWhenEnabled() {
        var translationToggledTo: Boolean? = null
        var selectedLanguage: String? = "unset"
        var selectedDisplayMode: VoiceCaptionDisplayMode? = null

        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            translationEnabled = true,
            spokenLanguageTag = null,
            displayMode = VoiceCaptionDisplayMode.BILINGUAL,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionsMixerSection(
                    state = state,
                    feedback = null,
                    onToggleEnabled = {},
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onClearTranscript = {},
                    onToggleTranslation = { translationToggledTo = it },
                    onSelectSpokenLanguage = { selectedLanguage = it },
                    onSelectDisplayMode = { selectedDisplayMode = it },
                )
            }
        }

        composeRule.onNodeWithTag("voice_live_captions_translate_switch")
            .assertIsDisplayed()
            .performClick()
        assertEquals(false, translationToggledTo)

        composeRule.onNodeWithTag("voice_captions_spoken_lang_ja")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("ja", selectedLanguage)

        composeRule.onNodeWithTag("voice_captions_display_translated_only")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(VoiceCaptionDisplayMode.TRANSLATED_ONLY, selectedDisplayMode)
    }

    @Test
    fun overlayRendersBilingualAndTranslatedOnlyModesAndPreservesTouchTargets() {
        var displayMode by mutableStateOf(VoiceCaptionDisplayMode.BILINGUAL)
        var toggleTranslationClicks = 0
        var lastDisplayModeChange: VoiceCaptionDisplayMode? = null

        val translatedSegment = VoiceCaptionSegment(
            id = 1L,
            speakerId = UUID.randomUUID(),
            speakerName = "Alice Linden",
            text = "おはようございます",
            timestampMs = 1_000L,
            isFinal = true,
            translatedText = "Good morning",
            sourceLanguage = "ja",
            targetLanguage = "en",
            translationStatus = VoiceCaptionTranslationStatus.TRANSLATED,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        translationEnabled = true,
                        spokenLanguageTag = "ja",
                        displayMode = displayMode,
                        segments = listOf(translatedSegment),
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                    onToggleTranslation = { toggleTranslationClicks++ },
                    onSelectSpokenLanguage = {},
                    onSelectDisplayMode = { lastDisplayModeChange = it },
                )
            }
        }

        composeRule.onNodeWithTag("voice_captions_translate_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, toggleTranslationClicks)

        composeRule.onNodeWithTag("voice_captions_overlay_spoken_lang_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithTag("voice_captions_overlay_display_mode_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(VoiceCaptionDisplayMode.TRANSLATED_ONLY, lastDisplayModeChange)

        // Bilingual mode renders both translated line and original line.
        composeRule.onNodeWithTag("voice_caption_line_1")
            .assertIsDisplayed()
            .assertTextEquals("Alice Linden: Good morning")
        composeRule.onNodeWithTag("voice_caption_original_line_1")
            .assertIsDisplayed()
            .assertTextEquals("おはようございます")

        // Translated-only mode hides the original line while keeping translated line.
        composeRule.runOnIdle { displayMode = VoiceCaptionDisplayMode.TRANSLATED_ONLY }
        composeRule.onNodeWithTag("voice_caption_line_1")
            .assertIsDisplayed()
            .assertTextEquals("Alice Linden: Good morning")
        composeRule.onNodeWithTag("voice_caption_original_line_1").assertDoesNotExist()
    }

    @Test
    fun overlayShowsGovernedModelDownloadBannerAndLowStorageWarningWhileKeepingOriginalCaptions() {
        var confirmClicks = 0
        var dismissClicks = 0
        var lowStorage by mutableStateOf(false)

        val originalSegment = VoiceCaptionSegment(
            id = 7L,
            speakerId = UUID.randomUUID(),
            speakerName = "Bob Builder",
            text = "Hola desde Second Life",
            timestampMs = 5_000L,
            isFinal = true,
            translationStatus = VoiceCaptionTranslationStatus.MODEL_DOWNLOAD_REQUIRED,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        translationEnabled = true,
                        segments = listOf(originalSegment),
                        pendingModelDownload = VoiceCaptionModelDownloadPrompt(
                            segmentId = 7L,
                            sourceText = "Hola desde Second Life",
                            sourceLanguage = "es",
                            targetLanguage = "en",
                            estimatedSizeMb = 30,
                            isMeteredConnection = true,
                            wifiOnlyEnabled = true,
                            isLowStorage = lowStorage,
                        ),
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                    onConfirmModelDownload = { confirmClicks++ },
                    onDismissModelDownload = { dismissClicks++ },
                )
            }
        }

        // Original caption stays visible while governed prompt is displayed.
        composeRule.onNodeWithTag("voice_caption_line_7")
            .assertIsDisplayed()
            .assertTextEquals("Bob Builder: Hola desde Second Life")
        composeRule.onNodeWithTag("voice_captions_model_download_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_captions_model_download_metered").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_captions_model_download_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("voice_captions_model_download_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, confirmClicks)
        assertEquals(1, dismissClicks)

        // Low-storage warning hides Download action while keeping original caption & Dismiss.
        composeRule.runOnIdle { lowStorage = true }
        composeRule.onNodeWithTag("voice_captions_model_download_low_storage").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_captions_model_download_confirm").assertDoesNotExist()
        composeRule.onNodeWithTag("voice_captions_model_download_dismiss").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_caption_line_7").assertIsDisplayed()
    }

    @Test
    fun captionOverlayRetiresLegacyVerticalDragAndPositionDetentButton() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density
        var lastReportedOffsetPx: Int? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 198.dp),
                ) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                        onOffsetYPxChanged = { lastReportedOffsetPx = it },
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        composeRule.onNodeWithTag("voice_captions_position_button").assertDoesNotExist()
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y

        // Dragging vertically must no longer apply an ad-hoc offset; positioning is owned by Hud2dClusterId.VOICE_CAPTIONS.
        overlay.performTouchInput {
            down(center)
            moveBy(Offset(0f, -240f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterDragY = overlay.fetchSemanticsNode().positionInRoot.y
        assertEquals(initialY, afterDragY, 1f)
        assertEquals(0, lastReportedOffsetPx)
    }

    @Test
    fun captionOverlayScalePreservesMinimumTouchTargetHeights() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density
        val minTouchPx = 48f * density
        var activeScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceLiveCaptionOverlayContent(
                    state = VoiceCaptionState(
                        supported = true,
                        enabled = true,
                        active = true,
                        segments = listOf(
                            VoiceCaptionSegment(
                                id = 1L,
                                speakerId = null,
                                speakerName = "Alice",
                                text = "Testing scaled live captions",
                                timestampMs = 1_000L,
                                isFinal = true,
                            ),
                        ),
                    ),
                    onCopyTranscript = {},
                    onSaveTranscript = {},
                    onHideCaptions = {},
                    scale = activeScale,
                )
            }
        }

        for (scale in listOf(0.75f, 1.0f, 1.35f)) {
            composeRule.runOnIdle { activeScale = scale }
            composeRule.waitForIdle()
            val hideBounds = composeRule.onNodeWithTag("voice_captions_hide_button")
                .fetchSemanticsNode()
                .boundsInRoot
            assertTrue(
                "Hide button height (${hideBounds.height}px) must stay >= ${minTouchPx}px at scale=$scale",
                hideBounds.height >= minTouchPx - 1f,
            )
            assertTrue(
                "Hide button width (${hideBounds.width}px) must stay >= ${minTouchPx}px at scale=$scale",
                hideBounds.width >= minTouchPx - 1f,
            )
        }
    }

    @Test
    fun mixerSectionAndOverlayRenderErrorFeedbackWithAssertiveAlertSemantics() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val copiedNotice = context.getString(R.string.social_voice_captions_copied)
        val copyFailedNotice = context.getString(R.string.social_voice_captions_copy_failed)
        var feedback by mutableStateOf<VoiceCaptionFeedback?>(
            VoiceCaptionFeedback(message = copiedNotice, isError = false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    VoiceLiveCaptionsMixerSection(
                        state = VoiceCaptionState(supported = true, enabled = true),
                        feedback = feedback,
                        onToggleEnabled = {},
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onClearTranscript = {},
                    )
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(supported = true, enabled = true, active = true),
                        feedback = feedback,
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                    )
                }
            }
        }

        // Success notices use polite live region semantics on both mixer and overlay.
        val mixerNodePolite = composeRule.onNodeWithTag("voice_mixer_captions_feedback")
            .assertIsDisplayed()
            .assertTextEquals(copiedNotice)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            mixerNodePolite.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val overlayNodePolite = composeRule.onNodeWithTag("voice_captions_overlay_feedback")
            .assertIsDisplayed()
            .assertTextEquals(copiedNotice)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Polite,
            overlayNodePolite.config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Error notices switch to assertive alert semantics on both surfaces.
        composeRule.runOnIdle {
            feedback = VoiceCaptionFeedback(message = copyFailedNotice, isError = true)
        }
        val mixerNodeAssertive = composeRule.onNodeWithTag("voice_mixer_captions_feedback")
            .assertIsDisplayed()
            .assertTextEquals(copyFailedNotice)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            mixerNodeAssertive.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        val overlayNodeAssertive = composeRule.onNodeWithTag("voice_captions_overlay_feedback")
            .assertIsDisplayed()
            .assertTextEquals(copyFailedNotice)
            .fetchSemanticsNode()
        assertEquals(
            LiveRegionMode.Assertive,
            overlayNodeAssertive.config.getOrNull(SemanticsProperties.LiveRegion),
        )
    }

    @Test
    fun copyVoiceCaptionTranscriptReportsClipboardWriteSuccessAndFailure() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nativeClipboard = context.getSystemService(ClipboardManager::class.java)!!
        val copiedNotice = context.getString(R.string.social_voice_captions_copied)
        val copyFailedNotice = context.getString(R.string.social_voice_captions_copy_failed)
        var capturedEntry: ClipEntry? = null

        val succeedingClipboard = object : Clipboard {
            override val nativeClipboard: ClipboardManager = nativeClipboard
            override suspend fun getClipEntry(): ClipEntry? = capturedEntry
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                capturedEntry = clipEntry
            }
        }
        val failingClipboard = object : Clipboard {
            override val nativeClipboard: ClipboardManager = nativeClipboard
            override suspend fun getClipEntry(): ClipEntry? = null
            override suspend fun setClipEntry(clipEntry: ClipEntry?): Unit = throw SecurityException("Clipboard write denied")
        }

        val successFeedback = runBlocking {
            copyVoiceCaptionTranscript(
                clipboard = succeedingClipboard,
                transcript = "[12:00:00] Alice: Hello",
                copiedNotice = copiedNotice,
                copyFailedNotice = copyFailedNotice,
            )
        }
        assertEquals(copiedNotice, successFeedback.message)
        assertFalse(successFeedback.isError)
        assertNotNull(capturedEntry)

        val failureFeedback = runBlocking {
            copyVoiceCaptionTranscript(
                clipboard = failingClipboard,
                transcript = "[12:00:00] Alice: Hello",
                copiedNotice = copiedNotice,
                copyFailedNotice = copyFailedNotice,
            )
        }
        assertEquals(copyFailedNotice, failureFeedback.message)
        assertTrue(failureFeedback.isError)
    }

    @Test
    fun mixerSectionClearConfirmationWithUndoSnackbarRestoresTranscript() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clearedNotice = context.getString(R.string.social_voice_captions_cleared)
        val undoLabel = context.getString(UiComponentsR.string.shell_undo_action)
        val initialSegments = listOf(
            VoiceCaptionSegment(
                id = 1L,
                speakerId = UUID.randomUUID(),
                speakerName = "Alice Linden",
                text = "Important voice note",
                timestampMs = 1_000L,
                isFinal = true,
            ),
        )
        var segments by mutableStateOf(initialSegments)
        var feedback by mutableStateOf<VoiceCaptionFeedback?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        VoiceLiveCaptionsMixerSection(
                            state = VoiceCaptionState(
                                supported = true,
                                enabled = true,
                                segments = segments,
                            ),
                            feedback = feedback,
                            onToggleEnabled = {},
                            onCopyTranscript = {},
                            onSaveTranscript = {},
                            onClearTranscript = {
                                val saved = segments
                                segments = emptyList()
                                feedback = VoiceCaptionFeedback(clearedNotice)
                                scope.launch {
                                    val _ = showUndoSnackbar(
                                        hostState = snackbarHostState,
                                        message = clearedNotice,
                                        undoLabel = undoLabel,
                                    ) {
                                        segments = saved
                                        feedback = null
                                    }
                                }
                            },
                        )
                        LinkpointSnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }

        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").performClick()
        composeRule.onNodeWithTag("voice_mixer_captions_clear_confirm").performClick()
        assertTrue(segments.isEmpty())
        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertDoesNotExist()
        composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed().performClick()
        assertEquals(initialSegments, segments)
        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertIsDisplayed()
    }

    @Test
    fun pendingTranscriptExportCannotBeReplacedByNewSessionText() {
        val export = PendingVoiceCaptionExport()
        assertFalse(export.begin(""))
        assertTrue(export.begin("Transcript selected when Save was pressed"))
        assertFalse(export.begin("New session transcript"))
        assertEquals("Transcript selected when Save was pressed", export.take())
        assertEquals(null, export.take())

        assertTrue(export.begin("Cancelled transcript"))
        export.cancel()
        assertEquals(null, export.take())
        assertTrue(export.begin("Next explicit request"))
        assertEquals("Next explicit request", export.take())
    }

    @Test
    fun captionOverlayRedactsPreviouslyCapturedSpeakersAndBlocksExportUnderRlvaAndPrivacyShield() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val redactedLabel = app.getString(R.string.social_voice_captions_speaker_redacted)
        val controllerObjectId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        var lastCopiedText: String? = null
        val fakeClipboard = object : Clipboard {
            override suspend fun getClipEntry(): ClipEntry? = null
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                lastCopiedText = clipEntry?.clipData?.getItemAt(0)?.text?.toString()
            }
            override val nativeClipboard: ClipboardManager
                get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        }

        val stateField = VoiceLiveCaptionController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val captionStateFlow = stateField.get(host.voiceLiveCaptions) as MutableStateFlow<VoiceCaptionState>
        val originalCaptionState = captionStateFlow.value
        try {
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(false)
            captionStateFlow.value = VoiceCaptionState(
                supported = true,
                enabled = true,
                active = true,
                segments = listOf(
                    VoiceCaptionSegment(
                        id = 1L,
                        speakerId = aliceId,
                        speakerName = "Alice Linden",
                        text = "Meet by the fountain",
                        timestampMs = 1_000L,
                        isFinal = true,
                    ),
                    VoiceCaptionSegment(
                        id = 2L,
                        speakerId = bobId,
                        speakerName = "Bob Builder",
                        text = "On my way",
                        timestampMs = 2_000L,
                        isFinal = true,
                    ),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalClipboard provides fakeClipboard) {
                        VoiceLiveCaptionOverlay(host = host)
                    }
                }
            }

            // Unrestricted: both previously captured names render and export.
            composeRule.onNodeWithText("Alice Linden: Meet by the fountain", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Bob Builder: On my way", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("voice_captions_copy_button").assertIsEnabled()
            composeRule.onNodeWithTag("voice_captions_save_button").assertIsEnabled()

            // RLVa @shownames=n with per-avatar exception for Bob: Alice is redacted, Bob remains visible.
            composeRule.runOnIdle {
                host.setRlvaEnabled(true)
                val _ = host.session.rlva.processCommand(
                    controllerObjectId,
                    "Collar",
                    "@shownames=n,shownames:$bobId=add",
                )
                host.setRlvaEnabled(true)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("$redactedLabel: Meet by the fountain", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Alice Linden", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("Bob Builder: On my way", substring = true).assertIsDisplayed()

            composeRule.onNodeWithTag("voice_captions_copy_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val copiedUnderShowNames = lastCopiedText
            assertNotNull(copiedUnderShowNames)
            assertTrue(copiedUnderShowNames!!.contains("$redactedLabel: Meet by the fountain"))
            assertTrue(copiedUnderShowNames.contains("Bob Builder: On my way"))
            assertFalse(copiedUnderShowNames.contains("Alice Linden"))

            // RLVa @recvchat=n disables copy and save actions on the overlay.
            composeRule.runOnIdle {
                val _ = host.session.rlva.processCommand(controllerObjectId, "Collar", "@recvchat=n")
                host.setRlvaEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("voice_captions_copy_button").assertIsNotEnabled()
            composeRule.onNodeWithTag("voice_captions_save_button").assertIsNotEnabled()

            // Privacy Shield redacts ALL speakers (overriding per-avatar RLVa exception) and disables export.
            composeRule.runOnIdle {
                val _ = host.session.rlva.processCommand(controllerObjectId, "Collar", "@recvchat=y")
                host.setRlvaEnabled(true)
                host.setPrivacyShieldManualEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("$redactedLabel: Meet by the fountain", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("$redactedLabel: On my way", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Bob Builder", substring = true).assertDoesNotExist()
            composeRule.onNodeWithTag("voice_captions_copy_button").assertIsNotEnabled()
            composeRule.onNodeWithTag("voice_captions_save_button").assertIsNotEnabled()
        } finally {
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(false)
            captionStateFlow.value = originalCaptionState
        }
    }

    @Test
    fun mixerHostSectionHidesExportActionsUnderRecvChatAndPrivacyShieldAndRedactsOnCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val redactedLabel = app.getString(R.string.social_voice_captions_speaker_redacted)
        val controllerObjectId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        var lastCopiedText: String? = null
        val fakeClipboard = object : Clipboard {
            override suspend fun getClipEntry(): ClipEntry? = null
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                lastCopiedText = clipEntry?.clipData?.getItemAt(0)?.text?.toString()
            }
            override val nativeClipboard: ClipboardManager
                get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        }
        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = aliceId,
                    speakerName = "Alice Linden",
                    text = "Private discussion",
                    timestampMs = 1_000L,
                    isFinal = true,
                ),
            ),
        )

        try {
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(false)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalClipboard provides fakeClipboard) {
                        VoiceLiveCaptionsMixerHostSection(
                            host = host,
                            captionState = state,
                        )
                    }
                }
            }

            // Under @shownames=n (with chat allowed), Copy/Save stay visible but export redacted names.
            composeRule.runOnIdle {
                host.setRlvaEnabled(true)
                val _ = host.session.rlva.processCommand(controllerObjectId, "Collar", "@shownames=n")
                host.setRlvaEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("voice_mixer_captions_copy_button").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("voice_mixer_captions_save_button").assertIsDisplayed()
            composeRule.waitForIdle()
            assertTrue(lastCopiedText.orEmpty().contains("$redactedLabel: Private discussion"))
            assertFalse(lastCopiedText.orEmpty().contains("Alice Linden"))

            // Under @recvchat=n, Copy and Save are hidden while Clear remains available.
            composeRule.runOnIdle {
                val _ = host.session.rlva.processCommand(controllerObjectId, "Collar", "@recvchat=n")
                host.setRlvaEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("voice_mixer_captions_copy_button").assertDoesNotExist()
            composeRule.onNodeWithTag("voice_mixer_captions_save_button").assertDoesNotExist()
            composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertIsDisplayed()

            // Under Privacy Shield (even with RLVa off), Copy and Save stay hidden.
            composeRule.runOnIdle {
                host.setRlvaEnabled(false)
                host.setPrivacyShieldManualEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("voice_mixer_captions_copy_button").assertDoesNotExist()
            composeRule.onNodeWithTag("voice_mixer_captions_save_button").assertDoesNotExist()
            composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertIsDisplayed()
        } finally {
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun viewerHostVoiceCaptionControllerRedactsSpeakerAtCaptureWithoutUuidFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val redactedLabel = app.getString(R.string.social_voice_captions_speaker_redacted)
        val controllerObjectId = UUID.randomUUID()
        val restrictedSpeakerId = UUID.randomUUID()
        val allowedSpeakerId = UUID.randomUUID()
        val controller = host.createVoiceLiveCaptionController()
        val resolveDisplayName = VoiceLiveCaptionController::class.java
            .getDeclaredMethod("resolveDisplayName", UUID::class.java)
            .apply { isAccessible = true }

        try {
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(true)
            val _ = host.session.rlva.processCommand(
                controllerObjectId,
                "Collar",
                "@shownames=n,shownames:$allowedSpeakerId=add",
            )
            host.setRlvaEnabled(true)

            val restrictedName = resolveDisplayName.invoke(controller, restrictedSpeakerId) as String
            assertEquals(redactedLabel, restrictedName)
            assertFalse(restrictedName.contains(restrictedSpeakerId.toString().take(8)))

            val exceptedName = resolveDisplayName.invoke(controller, allowedSpeakerId) as String
            assertEquals(allowedSpeakerId.toString().take(8), exceptedName)

            host.setPrivacyShieldManualEnabled(true)
            val shieldName = resolveDisplayName.invoke(controller, allowedSpeakerId) as String
            assertEquals(redactedLabel, shieldName)
        } finally {
            controller.release()
            host.setPrivacyShieldManualEnabled(false)
            host.setRlvaEnabled(false)
        }
    }
}
