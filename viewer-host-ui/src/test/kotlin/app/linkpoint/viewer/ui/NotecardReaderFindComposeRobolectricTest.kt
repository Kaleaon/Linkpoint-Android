package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.ChatTranslationEngine
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicBoolean
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotecardReaderFindComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else UiComponentsR.string.notecard_find_open_cd
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else UiComponentsR.plurals.chat_inline_search_match_announcement
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun resetResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun headerSearchButtonAndCtrlFEscapeNavigateMatchesWithCaseToggle() {
        val dismissed = AtomicBoolean(false)
        val body = buildString {
            appendLine("Vendor channel_id = -84210")
            appendLine()
            appendLine("Secondary CHANNEL_ID = -84211")
            appendLine()
            appendLine("Fallback channel_id = -84212")
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "reader-find-1",
                    title = "Vendor Config",
                    loading = false,
                    error = null,
                    body = body,
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = { dismissed.set(true) },
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()

        val searchBtn = composeRule.onNodeWithTag("notecard_reader_search_button")
        val _ = searchBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Ctrl+F opens the find bar from a focused control inside the reader sheet.
        val _ = searchBtn.requestFocus()
        composeRule.waitForIdle()
        val _ = searchBtn.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_bar").assertIsDisplayed()

        // Close via header toggle, then re-open via header search button click.
        val _ = searchBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("notecard_reader_find_bar").fetchSemanticsNodes().size)
        val _ = searchBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_reader_find_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_match_case").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notecard_reader_find_prev").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notecard_reader_find_next").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notecard_reader_find_close").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithTag("notecard_reader_find_input").performTextInput("channel_id")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("1 / 3")

        val _ = composeRule.onNodeWithTag("notecard_reader_find_next").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("2 / 3")

        val _ = composeRule.onNodeWithTag("notecard_reader_find_prev").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("1 / 3")

        // Wrap around from first to last.
        val _ = composeRule.onNodeWithTag("notecard_reader_find_prev").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("3 / 3")

        // Enable Match Case -> excludes uppercase CHANNEL_ID.
        val _ = composeRule.onNodeWithTag("notecard_reader_find_match_case").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("1 / 2")

        // Escape closes find bar without dismissing the reader sheet.
        val _ = composeRule.onNodeWithTag("notecard_reader_find_input").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed.get())
        assertEquals(0, composeRule.onAllNodesWithTag("notecard_reader_find_bar").fetchSemanticsNodes().size)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun readerSearchMatchesTranslatedBodyWhenTranslationIsActive() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val fakeEngine = object : ChatTranslationEngine {
            override suspend fun identifyLanguage(text: String): String = "en"
            override suspend fun isModelDownloaded(languageCode: String): Boolean = true
            override suspend fun translate(
                text: String,
                targetLanguage: String,
                sourceLanguageHint: String?,
                allowDownload: Boolean,
                requireWifi: Boolean,
            ): TranslationResult = TranslationResult.Translated(
                translatedText = "Bienvenido a la tienda de la plaza. Tienda abierta.",
                sourceLanguage = "en",
                targetLanguage = targetLanguage,
            )
            override suspend fun listDownloadedModels(): Set<String> = setOf("en", "es")
            override suspend fun downloadModel(
                languageCode: String,
                requireWifi: Boolean,
            ): Result<Unit> = Result.success(Unit)
            override suspend fun deleteModel(languageCode: String): Result<Unit> = Result.success(Unit)
            override fun close() = Unit
        }
        val translationController = ChatTranslationController(
            engine = fakeEngine,
            scope = scope,
            targetLanguageProvider = { "es" },
            wifiOnlyProvider = { true },
            isMeteredNetworkProvider = { false },
        )
        val notecardKey = "reader-translated-1"
        val contentKey = "notecard:$notecardKey"
        val statesField = ChatTranslationController::class.java.getDeclaredField("_contentStates")
        statesField.isAccessible = true
        val flow = statesField.get(translationController) as MutableStateFlow<Map<String, MessageTranslationState>>
        flow.value = mapOf(
            contentKey to MessageTranslationState.Translated(
                translatedText = "Bienvenido a la tienda de la plaza. Tienda abierta.",
                sourceLanguage = "en",
                targetLanguage = "es",
                showingOriginal = false,
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardReaderBottomSheet(
                        notecardKey = notecardKey,
                        title = "Store Info",
                        loading = false,
                        error = null,
                        body = "Welcome to the plaza store.",
                        embeddedItems = emptyList(),
                        canEdit = false,
                        onDismiss = {},
                        onRetryLoad = {},
                        onEdit = {},
                        onTeleportSlurl = {},
                        onCopyItem = {},
                        translationController = translationController,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_reader_search_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("notecard_reader_find_input").performTextInput("tienda")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_reader_find_counter").assertTextContains("1 / 2")
        } finally {
            scope.cancel()
        }
    }
}
