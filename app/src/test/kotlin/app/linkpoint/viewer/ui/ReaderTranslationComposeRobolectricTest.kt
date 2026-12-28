package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ReaderTranslationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeReaderEngine(
        var detectedLanguage: String = "es",
        var requireModelDownload: Boolean = false,
        var failWith: String? = null,
    ) : ChatTranslationEngine {
        val downloaded = linkedSetOf("en", "es")

        override suspend fun identifyLanguage(text: String): String = detectedLanguage

        override suspend fun identifyLanguage(
            text: String,
            excludeSlashCommands: Boolean,
        ): String = detectedLanguage

        override suspend fun isModelDownloaded(languageCode: String): Boolean = languageCode in downloaded

        override suspend fun translate(
            text: String,
            targetLanguage: String,
            sourceLanguageHint: String?,
            allowDownload: Boolean,
            requireWifi: Boolean,
        ): TranslationResult = translate(
            text = text,
            targetLanguage = targetLanguage,
            sourceLanguageHint = sourceLanguageHint,
            allowDownload = allowDownload,
            requireWifi = requireWifi,
            excludeSlashCommands = true,
        )

        override suspend fun translate(
            text: String,
            targetLanguage: String,
            sourceLanguageHint: String?,
            allowDownload: Boolean,
            requireWifi: Boolean,
            excludeSlashCommands: Boolean,
        ): TranslationResult {
            failWith?.let { return TranslationResult.Error(it) }
            val src = sourceLanguageHint ?: detectedLanguage
            if (requireModelDownload && !allowDownload) {
                return TranslationResult.ModelDownloadRequired(
                    sourceLanguage = src,
                    targetLanguage = targetLanguage,
                    estimatedSizeMb = 30,
                )
            }
            if (requireModelDownload && allowDownload) {
                downloaded += src
                downloaded += targetLanguage
            }
            return TranslationResult.Translated(
                translatedText = "[$src->$targetLanguage] $text",
                sourceLanguage = src,
                targetLanguage = targetLanguage,
            )
        }

        override suspend fun listDownloadedModels(): Set<String> = downloaded.toSet()

        override suspend fun downloadModel(
            languageCode: String,
            requireWifi: Boolean,
        ): Result<Unit> {
            downloaded += languageCode
            return Result.success(Unit)
        }

        override suspend fun deleteModel(languageCode: String): Result<Unit> {
            downloaded -= languageCode
            return Result.success(Unit)
        }

        override fun close() = Unit
    }

    @Test
    fun translatableTextBlockExposes48dpControlsAcrossIdleLoadingTranslatedAndErrorStates() {
        val stateHolder = mutableStateOf<MessageTranslationState?>(null)
        var translateClicks = 0
        var toggleClicks = 0
        var retryClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranslatableTextBlock(
                    contentKey = "sample_1",
                    rawText = "Hola mundo",
                    translationState = stateHolder.value,
                    onTranslate = { translateClicks++ },
                    onToggleOriginal = { toggleClicks++ },
                    onRetry = { retryClicks++ },
                )
            }
        }

        val translateButton = composeRule.onNodeWithTag("reader_translate_button_sample_1")
        translateButton.assertIsDisplayed()
        translateButton.assertHeightIsAtLeast(48.dp)
        translateButton.assertWidthIsAtLeast(48.dp)
        translateButton.performClick()
        assertEquals(1, translateClicks)

        // Loading state
        composeRule.runOnIdle { stateHolder.value = MessageTranslationState.Loading }
        composeRule.onNodeWithTag("reader_translation_loading_sample_1").assertIsDisplayed()

        // Translated state + 48dp toggle footer
        composeRule.runOnIdle {
            stateHolder.value = MessageTranslationState.Translated(
                translatedText = "Hello world",
                sourceLanguage = "es",
                targetLanguage = "en",
                showingOriginal = false,
            )
        }
        composeRule.onNodeWithText("Hello world").assertIsDisplayed()
        val toggleRow = composeRule.onNodeWithTag("reader_translation_toggle_sample_1")
        toggleRow.assertIsDisplayed()
        toggleRow.assertHeightIsAtLeast(48.dp)
        toggleRow.performClick()
        assertEquals(1, toggleClicks)

        // Error state + 48dp retry button
        composeRule.runOnIdle {
            stateHolder.value = MessageTranslationState.Error("Language detection unavailable")
        }
        composeRule.onNodeWithTag("reader_translation_error_sample_1").assertIsDisplayed()
        val retryButton = composeRule.onNodeWithTag("reader_translation_retry_sample_1")
        retryButton.assertIsDisplayed()
        retryButton.assertHeightIsAtLeast(48.dp)
        retryButton.performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun notecardReaderBottomSheetTranslatesBodyKeepsSlurlsAndAttachmentsAndTogglesOriginal() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FakeReaderEngine(detectedLanguage = "es")
        val controller = ChatTranslationController(
            engine = engine,
            scope = scope,
            targetLanguageProvider = { "en" },
            wifiOnlyProvider = { true },
            isMeteredNetworkProvider = { false },
        )
        val embedded = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = UUID.randomUUID(),
            name = "Event Landmark",
            assetType = 3,
            invType = 3,
            assetId = UUID.randomUUID(),
            description = "Landmark",
        )
        val rawNotecard = "Bienvenidos al concierto.\n\nsecondlife://Ahern/128/128/24\n\nNos vemos pronto."

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardReaderBottomSheet(
                        notecardKey = "nc-1",
                        title = "Evento",
                        loading = false,
                        error = null,
                        body = rawNotecard,
                        embeddedItems = listOf(embedded),
                        canEdit = false,
                        onDismiss = {},
                        onRetryLoad = {},
                        onEdit = {},
                        onTeleportSlurl = {},
                        onCopyItem = {},
                        translationController = controller,
                    )
                }
            }

            composeRule.onNodeWithTag("notecard_reader_body_text")
                .assertTextContains("Bienvenidos al concierto.", substring = true)
            composeRule.onNodeWithTag("notecard_attachment_row_0").assertIsDisplayed()

            val translateBtn = composeRule.onNodeWithTag("reader_translate_button_notecard:nc-1")
            translateBtn.assertIsDisplayed()
            translateBtn.assertHeightIsAtLeast(48.dp)
            translateBtn.performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("notecard_reader_body_text")
                .assertTextContains("[es->en] Bienvenidos al concierto.", substring = true)
                .assertTextContains("secondlife://Ahern/128/128/24", substring = true)
                .assertTextContains("[es->en] Nos vemos pronto.", substring = true)

            val toggle = composeRule.onNodeWithTag("reader_translation_toggle_notecard:nc-1")
            toggle.assertIsDisplayed()
            toggle.assertHeightIsAtLeast(48.dp)
            toggle.performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("notecard_reader_body_text")
                .assertTextContains("Bienvenidos al concierto.", substring = true)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun profileBiographiesTranslateIndependentlyForSecondLifeAndFirstLife() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FakeReaderEngine(detectedLanguage = "fr")
        val controller = ChatTranslationController(
            engine = engine,
            scope = scope,
            targetLanguageProvider = { "en" },
            wifiOnlyProvider = { true },
            isMeteredNetworkProvider = { false },
        )
        val residentId = UUID.randomUUID()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        TranslatableTextBlock(
                            contentKey = "profile_about:$residentId",
                            rawText = "Bonjour, créateur de mondes virtuels.",
                            controller = controller,
                        )
                        TranslatableTextBlock(
                            contentKey = "profile_fl_about:$residentId",
                            rawText = "J'habite à Lyon et j'aime la musique.",
                            controller = controller,
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("reader_translate_button_profile_about:$residentId").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("[fr->en] Bonjour, créateur de mondes virtuels.").assertIsDisplayed()
            // First Life bio remains untranslated until explicitly tapped.
            composeRule.onNodeWithText("J'habite à Lyon et j'aime la musique.").assertIsDisplayed()
            composeRule.onNodeWithTag("reader_translate_button_profile_fl_about:$residentId").assertIsDisplayed()

            composeRule.onNodeWithTag("reader_translate_button_profile_fl_about:$residentId").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("[fr->en] J'habite à Lyon et j'aime la musique.").assertIsDisplayed()
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun scriptDialogPromptTranslatesWithoutChangingButtonWireLabelsOrIndices() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FakeReaderEngine(detectedLanguage = "de")
        val controller = ChatTranslationController(
            engine = engine,
            scope = scope,
            targetLanguageProvider = { "en" },
            wifiOnlyProvider = { true },
            isMeteredNetworkProvider = { false },
        )
        val dialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "Teleporter",
            ownerName = "Resident",
            message = "Wähle dein Ziel aus.",
            buttons = listOf("Nord", "Süd", "Abbrechen"),
            channel = 42,
            imageId = UUID.randomUUID(),
        )
        val contentKey = "script_dialog:${dialog.objectId}:${dialog.channel}:${dialog.message.hashCode()}"
        val selectedWireIndices = mutableListOf<Int>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        TranslatableTextBlock(
                            contentKey = contentKey,
                            rawText = dialog.message,
                            controller = controller,
                        )
                        ScriptDialogInteractionContent(
                            dialog = dialog,
                            worldInput = WorldInputController(),
                            isConnected = true,
                            onSelectButton = { wireIndex -> selectedWireIndices += wireIndex },
                            onSubmitText = { true },
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("reader_translate_button_$contentKey").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("[de->en] Wähle dein Ziel aus.").assertIsDisplayed()
            // Wire button labels remain verbatim German and preserve original wireIndex.
            composeRule.onNodeWithText("Nord").assertIsDisplayed()
            composeRule.onNodeWithText("Süd").assertIsDisplayed().performClick()
            assertEquals(listOf(1), selectedWireIndices)
        } finally {
            controller.close()
            scope.cancel()
        }
    }

    @Test
    fun readerModelDownloadConfirmationHostShowsDialogAndCompletesTranslationAfterConfirm() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FakeReaderEngine(
            detectedLanguage = "ja",
            requireModelDownload = true,
        )
        val controller = ChatTranslationController(
            engine = engine,
            scope = scope,
            targetLanguageProvider = { "en" },
            wifiOnlyProvider = { true },
            isMeteredNetworkProvider = { true },
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        TranslatableTextBlock(
                            contentKey = "notecard:metered-1",
                            rawText = "こんにちは世界",
                            controller = controller,
                        )
                        ReaderModelDownloadConfirmationHost(controller = controller)
                    }
                }
            }

            composeRule.onNodeWithTag("reader_translate_button_notecard:metered-1").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("model_download_confirmation_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("model_download_confirm_button").performClick()
            composeRule.waitForIdle()

            assertTrue(controller.contentStates.value["notecard:metered-1"] is MessageTranslationState.Translated)
            composeRule.onNodeWithText("[ja->en] こんにちは世界").assertIsDisplayed()
        } finally {
            controller.close()
            scope.cancel()
        }
    }
}
