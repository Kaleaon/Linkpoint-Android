package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class ChatComposerAssistComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldChatBarShowsDistanceSortedMentionChipsWith48dpTargetsAndInsertsOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ariaId = UUID.randomUUID()
        val arikId = UUID.randomUUID()
        val arisId = UUID.randomUUID()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = arisId, name = "Aris Thorne", x = 128, y = 128, z = 24, distance = 28.0),
                NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
                NearbyAvatar(id = arikId, name = "Arik Solis", x = 128, y = 128, z = 24, distance = 14.0),
            ),
        )

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("Hey @ari")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()
        val ariaChip = composeRule.onNodeWithTag("chat_mention_chip_$ariaId")
        val _ = ariaChip.assertIsDisplayed()
        val _ = ariaChip.assertHeightIsAtLeast(48.dp)
        val _ = ariaChip.assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("@Aria Vance", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("· 6m", substring = true).assertIsDisplayed()

        val _ = ariaChip.performClick()
        composeRule.waitForIdle()

        val _ = input.assertTextContains("Hey @Aria Vance ")
        composeRule.onNodeWithTag("chat_mention_strip").assertDoesNotExist()
    }

    @Test
    fun worldChatBarRecallsSentHistoryByTouchAndKeyboardAndRestoresDraftAndPreservesEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "/1 dance_sync start")
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Meet by the fountain")

        var dismissed = false
        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
                onDismissed = { dismissed = true },
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        val inlineRecallBtn = composeRule.onNodeWithTag("world_chat_history_recall")

        // Assist strip stays unmounted while idle even after messages have been sent.
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
        val _ = inlineRecallBtn
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        input.performTextInput("unsent draft")
        composeRule.waitForIdle()

        // Inline touch recall -> newest sent line and opens assist strip with 48dp Prev/Next controls
        val _ = inlineRecallBtn.performClick()
        composeRule.waitForIdle()
        val _ = input.assertTextContains("Meet by the fountain")
        val _ = composeRule.onNodeWithTag("chat_composer_assist_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_chat_history_recall").assertDoesNotExist()

        val prevBtn = composeRule.onNodeWithTag("chat_history_recall_prev")
        val nextBtn = composeRule.onNodeWithTag("chat_history_recall_next")
        val _ = prevBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val _ = nextBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)

        // Keyboard DirectionUp -> older sent line
        input.performKeyInput {
            pressKey(Key.DirectionUp)
        }
        composeRule.waitForIdle()
        val _ = input.assertTextContains("/1 dance_sync start")
        val _ = prevBtn.assertIsNotEnabled()

        // Keyboard DirectionDown -> newer sent line, then restores active draft and collapses strip
        input.performKeyInput {
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        val _ = input.assertTextContains("Meet by the fountain")

        val _ = nextBtn.performClick()
        composeRule.waitForIdle()
        val _ = input.assertTextContains("unsent draft")
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
        val _ = inlineRecallBtn.assertIsDisplayed()

        // Existing Escape dismissal still works
        input.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun compactWorldChatBarStartsRecallFromOverflowMenuAndPreservesInputWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Meet by the fountain")

        composeRule.setContent {
            Box(
                modifier = Modifier
                    .width(360.dp)
                    .padding(horizontal = 8.dp),
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    compactLayout = true,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
        val inputBounds = composeRule.onNodeWithTag("world_chat_input").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact WorldChatBar input width (${inputBounds.width}) must be >= 180.dp on 360.dp phone",
            inputBounds.width >= 180.dp,
        )

        val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_overflow_menu").assertIsDisplayed()
        val recallItem = composeRule.onNodeWithTag("world_chat_history_recall")
        val _ = recallItem.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_input").assertTextContains("Meet by the fountain")
        val _ = composeRule.onNodeWithTag("chat_composer_assist_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_history_recall_prev").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("chat_history_recall_next").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun rlvaShowNamesRestrictionHidesMentionCandidates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ariaId = UUID.randomUUID()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Relay", "@shownames=n")
        syncRlvaRestrictionsFlow(app.host.session)

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("Hey @ari")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_mention_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_mention_chip_$ariaId").assertDoesNotExist()
    }

    @Test
    fun imeCompositionAppliesMentionImmediatelyAndClearsComposition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ariaId = UUID.randomUUID()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )

        var controllerRef: ChatComposerAssistController? = null
        var autoReplaceRef: ChatAutoReplaceController? = null
        var currentText by mutableStateOf("")

        composeRule.setContent {
            val autoReplace = rememberChatAutoReplaceController(
                host = app.host,
                text = currentText,
                onTextChange = { currentText = it },
                isLocalChat = true,
            )
            val assist = rememberChatComposerAssistController(
                host = app.host,
                threadKey = ChatDraftKey.Local,
                autoReplace = autoReplace,
            )
            autoReplaceRef = autoReplace
            controllerRef = assist
        }

        composeRule.runOnIdle {
            // Simulate active Android IME composing span on "@ari"
            controllerRef!!.onFieldValueChange(
                TextFieldValue(
                    text = "Hey @ari",
                    selection = TextRange(8),
                    composition = TextRange(4, 8),
                ),
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            val assist = requireNotNull(controllerRef)
            val candidate = assist.mentionSuggestions.single()
            assist.onSelectMention(candidate)
        }
        composeRule.waitForIdle()

        // Mention replacement applies immediately and clears the active IME composing span.
        assertEquals("Hey @Aria Vance ", currentText)
        assertNull(requireNotNull(autoReplaceRef).fieldValue.composition)
    }

    @Test
    fun chatScreenCollapsesIdleStripAndProvidesInlineRecallTriggerWhenEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Previous local line")
        app.host.chatDrafts.setDraft(ChatDraftKey.Local, "")

        composeRule.setContent {
            ChatScreen(host = app.host)
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
        val recallBtn = composeRule.onNodeWithTag("chat_composer_history_recall")
        val _ = recallBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)

        // Tapping inline trigger recalls newest sent message and mounts the assist strip.
        val _ = recallBtn.performClick()
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.assertTextContains("Previous local line")
        val _ = composeRule.onNodeWithTag("chat_composer_assist_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_composer_history_recall").assertDoesNotExist()

        // Returning to empty draft collapses the strip and restores the inline trigger.
        val _ = composeRule.onNodeWithTag("chat_history_recall_next").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
        val _ = recallBtn.assertIsDisplayed()

        // Typing into the draft hides the inline recall trigger while keeping the strip unmounted.
        input.performTextInput("new draft")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_composer_history_recall").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_composer_assist_strip").assertDoesNotExist()
    }

    @Test
    fun chatScreenLocalComposerSupportsCtrlUpDownInMultilineAndAccountSwitchClearsHistory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.bindAccount("resident-a@agni")
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Previous local line")
        app.host.chatSentHistory.record(ChatDraftKey.Im(UUID.randomUUID()), "Private IM line")
        app.host.chatDrafts.setDraft(ChatDraftKey.Local, "line 1\nline 2")

        composeRule.setContent {
            ChatScreen(host = app.host)
        }

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.assertIsDisplayed()
        val _ = input.performClick()
        composeRule.waitForIdle()

        // Plain DirectionUp in multi-line text must NOT replace the multi-line draft.
        input.performKeyInput {
            pressKey(Key.DirectionUp)
        }
        composeRule.waitForIdle()
        val _ = input.assertTextContains("line 1\nline 2")

        // Ctrl+DirectionUp DOES recall sent history even in multi-line text.
        input.performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                pressKey(Key.DirectionUp)
            }
        }
        composeRule.waitForIdle()
        val _ = input.assertTextContains("Previous local line")

        // Account switch clears all per-thread sent-history buffers.
        app.host.chatSentHistory.bindAccount("resident-b@agni")
        assertTrue(app.host.chatSentHistory.historyFor(ChatDraftKey.Local).isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedNearbyAvatars(session: ViewerSession, avatars: List<NearbyAvatar>) {
        val field = ViewerSession::class.java.getDeclaredField("_nearby")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<NearbyAvatar>>
        flow.value = avatars
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncRlvaRestrictionsFlow(session: ViewerSession) {
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<app.linkpoint.core.tools.RlvaRestriction>>
        flow.value = session.rlva.activeRestrictions()
    }
}
