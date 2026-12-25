package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.voice.VoiceCaptionDisplayMode
import app.linkpoint.viewer.voice.VoiceCaptionError
import app.linkpoint.viewer.voice.VoiceCaptionModelDownloadPrompt
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.VoiceCaptionTranslationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class VoiceLiveCaptionUiRobolectricTest {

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
                    feedbackMessage = null,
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
                    feedbackMessage = null,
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
        composeRule.onNodeWithTag("voice_mixer_captions_clear_button").assertIsDisplayed().performClick()

        assertEquals(1, copyClicks)
        assertEquals(1, saveClicks)
        assertEquals(1, clearClicks)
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
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density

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
        val positionButton = composeRule.onNodeWithTag("voice_captions_position_button")

        positionButton
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val initialY = overlay.fetchSemanticsNode().positionInRoot.y
        assertEquals(
            context.getString(R.string.social_voice_captions_position_default),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Default (0dp) -> Middle (-130dp)
        positionButton.performClick()
        composeRule.waitForIdle()
        assertEquals(initialY - 130f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_middle),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Middle (-130dp) -> Top (-260dp)
        positionButton.performClick()
        composeRule.waitForIdle()
        assertEquals(initialY - 260f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_top),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Top (-260dp) -> Bottom (+24dp)
        positionButton.performClick()
        composeRule.waitForIdle()
        assertEquals(initialY + 24f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_bottom),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Bottom (+24dp) -> Default (0dp)
        positionButton.performClick()
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_default),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )
    }

    @Test
    fun captionOverlayCycleButtonAdvancesToDistinctDetentAfterManualDrag() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density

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
        val positionButton = composeRule.onNodeWithTag("voice_captions_position_button")
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y

        overlay.performTouchInput {
            down(center)
            moveBy(Offset(0f, -50f * density))
            up()
        }
        composeRule.waitForIdle()
        val draggedY = overlay.fetchSemanticsNode().positionInRoot.y
        assertTrue("Expected manual drag to move overlay upward", draggedY < initialY - 10f)

        positionButton.performClick()
        composeRule.waitForIdle()
        val cycledY = overlay.fetchSemanticsNode().positionInRoot.y
        assertTrue(
            "Expected cycle button after manual drag to move to a distinct detent",
            abs(cycledY - draggedY) > 20f,
        )
        assertEquals(initialY - 130f * density, cycledY, 2f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun captionOverlayKeyboardStepsClampAndResetPosition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density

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
        val positionButton = composeRule.onNodeWithTag("voice_captions_position_button")
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y

        positionButton.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        // While not captured, Up/Down arrows must not trap focus or move captions.
        val _ = positionButton.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        // Enter capture mode on position button with DirectionCenter, then move with Up/Down.
        val _ = positionButton.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        val _ = positionButton.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(initialY - 48f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        repeat(10) {
            val _ = positionButton.performKeyInput { pressKey(Key.DirectionUp) }
        }
        composeRule.waitForIdle()
        assertEquals(initialY - 260f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_top),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        val _ = positionButton.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        repeat(3) {
            val _ = positionButton.performKeyInput { pressKey(Key.DirectionDown) }
        }
        composeRule.waitForIdle()
        assertEquals(initialY + 24f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(
            context.getString(R.string.social_voice_captions_position_bottom),
            overlay.fetchSemanticsNode().config[SemanticsProperties.StateDescription],
        )

        // Back exits capture mode; MoveHome still resets position while uncaptured.
        val _ = positionButton.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = positionButton.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertEquals(initialY + 24f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        val _ = overlay.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
    }

    @Test
    fun captionOverlayCustomAccessibilityActionsMoveClampAndResetPosition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density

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
        val moveUpLabel = context.getString(R.string.social_voice_captions_move_up)
        val moveDownLabel = context.getString(R.string.social_voice_captions_move_down)
        val resetLabel = context.getString(R.string.social_voice_captions_reset_position)

        fun customAction(label: String) = overlay.fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .firstOrNull { it.label == label }

        val moveUpAction = customAction(moveUpLabel)
        val moveDownAction = customAction(moveDownLabel)
        val resetAction = customAction(resetLabel)
        assertNotNull("Expected Move captions up custom action", moveUpAction)
        assertNotNull("Expected Move captions down custom action", moveDownAction)
        assertNotNull("Expected Reset captions position custom action", resetAction)

        composeRule.runOnIdle {
            val _ = moveUpAction!!.action()
        }
        composeRule.waitForIdle()
        assertEquals(initialY - 48f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        composeRule.runOnIdle {
            repeat(10) {
                val _ = customAction(moveUpLabel)!!.action()
            }
        }
        composeRule.waitForIdle()
        assertEquals(initialY - 260f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        composeRule.runOnIdle {
            val _ = customAction(resetLabel)!!.action()
        }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        composeRule.runOnIdle {
            repeat(3) {
                val _ = customAction(moveDownLabel)!!.action()
            }
        }
        composeRule.waitForIdle()
        assertEquals(initialY + 24f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)

        composeRule.runOnIdle {
            val _ = customAction(resetLabel)!!.action()
        }
        composeRule.waitForIdle()
        assertEquals(initialY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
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
                    feedbackMessage = null,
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
    fun captionOverlayGridOwnedPlacementDisablesIndependentVerticalDragAndPositionButton() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density
        var persistedFractionCalls = 0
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
                        positionControlsEnabled = false,
                        onVerticalOffsetFractionChange = { persistedFractionCalls++ },
                        onOffsetYPxChanged = { lastReportedOffsetPx = it },
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        composeRule.onNodeWithTag("voice_captions_position_button").assertDoesNotExist()
        val initialY = overlay.fetchSemanticsNode().positionInRoot.y

        // Dragging a grid-owned caption must not apply a second independent vertical offset.
        overlay.performTouchInput {
            down(center)
            moveBy(Offset(0f, -240f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterDragY = overlay.fetchSemanticsNode().positionInRoot.y
        assertEquals(initialY, afterDragY, 1f)
        assertEquals(0, persistedFractionCalls)
        assertEquals(0, lastReportedOffsetPx)
    }

    @Test
    fun captionOverlayRestoresSavedOffsetWhenGridStopsOwningPlacement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density
        var independentPositioning by mutableStateOf(false)
        var lastReportedOffsetPx: Int? = null
        var persistedFractionCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize().padding(top = 300.dp)) {
                    VoiceLiveCaptionOverlayContent(
                        state = VoiceCaptionState(
                            supported = true,
                            enabled = true,
                            active = true,
                            verticalOffsetFraction = -0.5f,
                        ),
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                        verticalBounds = VoiceCaptionVerticalBounds(-200f, 24f),
                        positionControlsEnabled = independentPositioning,
                        onVerticalOffsetFractionChange = { persistedFractionCalls++ },
                        onOffsetYPxChanged = { lastReportedOffsetPx = it },
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("voice_live_caption_overlay")
        val positionButton = composeRule.onNodeWithTag("voice_captions_position_button")
        positionButton.assertDoesNotExist()
        val gridY = overlay.fetchSemanticsNode().positionInRoot.y
        assertEquals(0, lastReportedOffsetPx)

        composeRule.runOnIdle { independentPositioning = true }
        composeRule.waitForIdle()
        positionButton.assertIsDisplayed()
        assertEquals(gridY - 100f * density, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(-100f * density, lastReportedOffsetPx!!.toFloat(), 1f)

        composeRule.runOnIdle { independentPositioning = false }
        composeRule.waitForIdle()
        positionButton.assertDoesNotExist()
        assertEquals(gridY, overlay.fetchSemanticsNode().positionInRoot.y, 2f)
        assertEquals(0, lastReportedOffsetPx)
        assertEquals(0, persistedFractionCalls)
    }

    @Test
    fun captionOverlayScalePreservesMinimumTouchTargetHeights() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = context.resources.displayMetrics.density
        val minTouchPx = 48f * density
        var activeScale by mutableStateOf(0.75f)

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
}
