package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.GestureTriggerSuggestion
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSlashCommandAssistStripTest {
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
                if (id != 0) id else FeatureSocialR.string.social_chat_history_recalling
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun shouldShowChatComposerAssistStripReflectsSlashCommandsFlag() {
        assertFalse(
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = false,
                showGestureTriggers = false,
                showHistory = false,
                showSlashCommands = false,
            ),
        )
        assertTrue(
            shouldShowChatComposerAssistStrip(
                showMentions = false,
                showEmojis = false,
                showGestureTriggers = false,
                showHistory = false,
                showSlashCommands = true,
            ),
        )
    }

    @Test
    fun slashCommandStripRendersChipsWithSyntaxHintsAndInvokesOnSelect() {
        val query = extractChatSlashCommandQuery(text = "/tp", cursorPosition = 3)!!
        val suggestions = matchChatSlashCommandSuggestions(query)
        var selected: ChatSlashCommandSuggestion? = null
        val controller = ChatComposerAssistController(
            mentionSuggestions = emptyList(),
            activeMentionQuery = null,
            emojiSuggestions = emptyList(),
            activeEmojiQuery = null,
            slashCommandSuggestions = suggestions,
            activeSlashCommandQuery = query,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = {},
            onInsertEmoji = {},
            onSelectSlashCommand = { selected = it },
            recordSent = {},
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatComposerAssistStrip(controller)
            }
        }

        val _ = composeRule.onNodeWithTag("chat_slash_command_strip").assertIsDisplayed()
        val tpChip = composeRule.onNodeWithTag("chat_slash_command_chip_tp")
        val _ = tpChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("/tp").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("<x> <y> [z]").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Teleport to coords").assertIsDisplayed()

        val _ = tpChip.performClick()
        composeRule.waitForIdle()
        assertEquals("tp", selected?.spec?.token)
    }

    @Test
    fun argumentHintChipDisplaysSyntaxAndDoesNotInvokeSelectionOnTap() {
        val query = extractChatSlashCommandQuery(text = "/lookat Ari", cursorPosition = 11)!!
        val suggestions = matchChatSlashCommandSuggestions(query)
        var selected: ChatSlashCommandSuggestion? = null
        val controller = ChatComposerAssistController(
            mentionSuggestions = emptyList(),
            activeMentionQuery = null,
            emojiSuggestions = emptyList(),
            activeEmojiQuery = null,
            slashCommandSuggestions = suggestions,
            activeSlashCommandQuery = query,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = {},
            onInsertEmoji = {},
            onSelectSlashCommand = { selected = it },
            recordSent = {},
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatComposerAssistStrip(controller)
            }
        }

        val hintChip = composeRule.onNodeWithTag("chat_slash_command_hint_lookat")
        val _ = hintChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNull(selected)
    }

    @Test
    fun gestureTriggersAndSlashCommandsCoexistInStrip() {
        val gestureId = UUID.randomUUID()
        val gesture = ActiveGesture(
            itemId = gestureId,
            assetId = UUID.randomUUID(),
            name = "Friendly Wave",
            trigger = "/wave",
            steps = listOf(GestureStep.Chat("Hello!")),
            loaded = true,
        )
        val gestureSuggestion = GestureTriggerSuggestion(
            gesture = gesture,
            trigger = "/wave",
            displayName = "Friendly Wave",
            isFavorite = false,
            lastUsedAtMs = 0L,
        )
        val slashQuery = extractChatSlashCommandQuery(text = "/", cursorPosition = 1)!!
        val slashSuggestions = matchChatSlashCommandSuggestions(slashQuery, maxResults = 3)
        val controller = ChatComposerAssistController(
            mentionSuggestions = emptyList(),
            activeMentionQuery = null,
            emojiSuggestions = emptyList(),
            activeEmojiQuery = null,
            gestureTriggerSuggestions = listOf(gestureSuggestion),
            slashCommandSuggestions = slashSuggestions,
            activeSlashCommandQuery = slashQuery,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = {},
            onInsertEmoji = {},
            recordSent = {},
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatComposerAssistStrip(controller)
            }
        }

        val _ = composeRule.onNodeWithTag("chat_gesture_trigger_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_slash_command_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_gesture_chip_$gestureId").assertIsDisplayed()
    }

    @Test
    fun composerAssistShowsSlashCommandChipsCompletesOnTabAndShowsSyntaxHint() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            host.chatBarCommandLineEnabled.value = true
            var text by mutableStateOf("")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val autoReplace = rememberChatAutoReplaceController(
                        host = host,
                        text = text,
                        onTextChange = { text = it },
                        isLocalChat = true,
                    )
                    val assist = rememberChatComposerAssistController(
                        host = host,
                        threadKey = ChatDraftKey.Local,
                        autoReplace = autoReplace,
                    )
                    Column {
                        ChatComposerAssistStrip(assist)
                        BasicTextField(
                            value = autoReplace.fieldValue,
                            onValueChange = assist.onFieldValueChange,
                            modifier = Modifier
                                .testTag("test_local_chat_input")
                                .onPreviewKeyEvent(assist.handlePreviewKeyEvent),
                        )
                    }
                }
            }

            val input = composeRule.onNodeWithTag("test_local_chat_input")
            input.performTextInput("/tp")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_slash_command_strip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_slash_command_chip_tp").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_slash_command_chip_tp2").assertIsDisplayed()

            val _ = input.performKeyInput { pressKey(Key.Tab) }
            composeRule.waitForIdle()

            val _ = input.assertTextContains("/tp ")
            val _ = composeRule.onNodeWithTag("chat_slash_command_hint_tp").assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun slashCommandAutocompleteRespectsThreadKeyCommandLineFlagAndImeComposition() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            host.chatBarCommandLineEnabled.value = true

            var threadKey by mutableStateOf<ChatDraftKey>(ChatDraftKey.Local)
            var text by mutableStateOf("gt")
            var controllerRef: ChatComposerAssistController? = null
            var autoReplaceRef: ChatAutoReplaceController? = null

            composeRule.setContent {
                val autoReplace = rememberChatAutoReplaceController(
                    host = host,
                    text = text,
                    onTextChange = { text = it },
                    isLocalChat = threadKey == ChatDraftKey.Local,
                )
                autoReplaceRef = autoReplace
                controllerRef = rememberChatComposerAssistController(
                    host = host,
                    threadKey = threadKey,
                    autoReplace = autoReplace,
                )
            }
            composeRule.waitForIdle()

            assertEquals(
                listOf("gth", "gtp"),
                requireNotNull(controllerRef).slashCommandSuggestions.map { it.displayToken },
            )

            // Disabling chatBarCommandLineEnabled suppresses bare Firestorm tokens.
            composeRule.runOnIdle { host.chatBarCommandLineEnabled.value = false }
            composeRule.waitForIdle()
            assertTrue(requireNotNull(controllerRef).slashCommandSuggestions.isEmpty())

            // Slash prefix still works on Local when commandLineEnabled is false.
            composeRule.runOnIdle { text = "/look" }
            composeRule.waitForIdle()
            assertEquals(
                listOf("/lookat"),
                requireNotNull(controllerRef).slashCommandSuggestions.map { it.displayToken },
            )

            // Active IME composition suppresses slash command suggestions.
            composeRule.runOnIdle {
                requireNotNull(autoReplaceRef).onFieldValueChange(
                    TextFieldValue(
                        text = "/look",
                        selection = TextRange(5),
                        composition = TextRange(0, 5),
                    ),
                )
            }
            composeRule.waitForIdle()
            assertTrue(requireNotNull(controllerRef).slashCommandSuggestions.isEmpty())

            // Non-Local (IM) threads do not surface local-only slash commands.
            composeRule.runOnIdle {
                requireNotNull(autoReplaceRef).onFieldValueChange(
                    TextFieldValue(
                        text = "/look",
                        selection = TextRange(5),
                        composition = null,
                    ),
                )
                threadKey = ChatDraftKey.Im(UUID.randomUUID())
            }
            composeRule.waitForIdle()
            assertTrue(requireNotNull(controllerRef).slashCommandSuggestions.isEmpty())
        } finally {
            host.close()
        }
    }

    @Test
    fun composerAssistCoexistsWithActiveGestureTriggersOnSlash() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val danceId = UUID.randomUUID()
            seedActiveGestures(
                host.session,
                listOf(
                    ActiveGesture(
                        itemId = danceId,
                        assetId = UUID.randomUUID(),
                        name = "Club Dance",
                        trigger = "/dance",
                        steps = listOf(GestureStep.Chat("Dancing!")),
                        loaded = true,
                    ),
                ),
            )
            var text by mutableStateOf("")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val autoReplace = rememberChatAutoReplaceController(
                        host = host,
                        text = text,
                        onTextChange = { text = it },
                        isLocalChat = true,
                    )
                    val assist = rememberChatComposerAssistController(
                        host = host,
                        threadKey = ChatDraftKey.Local,
                        autoReplace = autoReplace,
                    )
                    Column {
                        ChatComposerAssistStrip(assist)
                        BasicTextField(
                            value = autoReplace.fieldValue,
                            onValueChange = assist.onFieldValueChange,
                            modifier = Modifier
                                .testTag("test_local_chat_input")
                                .onPreviewKeyEvent(assist.handlePreviewKeyEvent),
                        )
                    }
                }
            }

            val input = composeRule.onNodeWithTag("test_local_chat_input")
            input.performTextInput("/")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_gesture_trigger_strip").assertIsDisplayed()
            val danceChip = composeRule.onNodeWithTag("chat_gesture_chip_$danceId")
            val _ = danceChip.assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = input.assertTextContains("/dance ")
            composeRule.onNodeWithTag("chat_gesture_trigger_strip").assertDoesNotExist()
        } finally {
            host.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }
}
