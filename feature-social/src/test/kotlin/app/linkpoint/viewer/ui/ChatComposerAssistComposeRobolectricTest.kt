package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.test.assertIsFocused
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
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.chat.EmojiCategory
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.chat.EmojiEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ChatComposerAssistComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emojiSuggestionsScrollFocusedLastChipInsideCompactViewport() {
        val entries = EmojiDictionary.entriesForCategory(EmojiCategory.SMILEYS).take(8)
        assertEquals(8, entries.size)
        var selected: EmojiEntry? = null
        val controller = ChatComposerAssistController(
            mentionSuggestions = emptyList(),
            activeMentionQuery = null,
            emojiSuggestions = entries,
            activeEmojiQuery = null,
            hasHistory = false,
            isRecalling = false,
            canRecallPrevious = false,
            canRecallNext = false,
            onFieldValueChange = {},
            handlePreviewKeyEvent = { false },
            onRecallPrevious = {},
            onRecallNext = {},
            onSelectMention = {},
            onSelectEmoji = { selected = it },
            onInsertEmoji = {},
            recordSent = {},
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    ChatComposerAssistStrip(controller)
                }
            }
        }

        composeRule.waitForIdle()
        val last = composeRule.onNodeWithTag("chat_emoji_chip_${entries.last().shortcode}")
        val _ = last.requestFocus()
        composeRule.waitForIdle()
        val _ = last.assertIsFocused().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val stripBounds = composeRule.onNodeWithTag("chat_emoji_strip").getUnclippedBoundsInRoot()
        val chipBounds = last.getUnclippedBoundsInRoot()
        assertTrue(chipBounds.right <= stripBounds.right + 1.dp)
        val _ = last.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(entries.last(), selected)
    }

    @Test
    fun worldChatBarShowsDistanceSortedMentionChipsWith48dpTargetsAndInsertsOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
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
    fun worldChatBarAcceptsTopMentionOnEnterWithoutSendingOrDismissing() {
        assertWorldChatBarAcceptsTopMentionOnKey(Key.Enter)
    }

    @Test
    fun worldChatBarAcceptsTopMentionOnNumPadEnterWithoutSendingOrDismissing() {
        assertWorldChatBarAcceptsTopMentionOnKey(Key.NumPadEnter)
    }

    @Test
    fun worldChatBarAcceptsTopMentionOnTabWithoutDismissingOrLosingFocus() {
        assertWorldChatBarAcceptsTopMentionOnKey(Key.Tab)
    }

    private fun assertWorldChatBarAcceptsTopMentionOnKey(key: Key) {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatDrafts.clear(ChatDraftKey.Local)
        val ariaId = UUID.randomUUID()
        val arikId = UUID.randomUUID()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = arikId, name = "Arik Solis", x = 128, y = 128, z = 24, distance = 14.0),
                NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )

        try {
            var dismissed = false
            composeRule.setContent {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    onDismissed = { dismissed = true },
                )
            }
            composeRule.waitForIdle()

            val input = composeRule.onNodeWithTag("world_chat_input")
            val _ = input.requestFocus()
            composeRule.waitForIdle()
            val _ = input.assertIsFocused()

            input.performTextInput("Hey @ari")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()

            input.performKeyInput {
                pressKey(key)
            }
            composeRule.waitForIdle()

            val _ = input.assertTextContains("Hey @Aria Vance ")
            composeRule.onNodeWithTag("chat_mention_strip").assertDoesNotExist()
            assertTrue(
                "Unmodified $key while @mention suggestions are open must not send local chat",
                app.host.chatSentHistory.historyFor(ChatDraftKey.Local).isEmpty(),
            )
            assertFalse(
                "Unmodified $key while @mention suggestions are open must not dismiss WorldChatBar",
                dismissed,
            )
            val _ = input.assertIsFocused()
        } finally {
            app.host.chatDrafts.clear(ChatDraftKey.Local)
            app.host.chatSentHistory.clearAll()
            seedNearbyAvatars(app.host.session, emptyList())
        }
    }

    @Test
    fun worldChatBarRecallsSentHistoryByTouchAndKeyboardAndRestoresDraftAndPreservesEscape() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "/1 dance_sync start")
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Meet by the fountain")
        RuntimeEnvironment.setQualifiers("w600dp-h800dp")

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
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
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
    @Config(qualifiers = "w840dp-h768dp-land")
    fun chatScreenCollapsesIdleStripAndProvidesInlineRecallTriggerWhenEmpty() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.chatSentHistory.clearAll()
        app.host.chatSentHistory.record(ChatDraftKey.Local, "Previous local line")
        app.host.chatDrafts.setDraft(ChatDraftKey.Local, "")
        RuntimeEnvironment.setQualifiers("w720dp-h800dp")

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
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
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

    @Test
    fun idleAssistControllerSkipsMentionFlowsAndZeroRecompositionsOnNearbyUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val ariaId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()

        val nearbyFlow = sessionStateFlow<List<NearbyAvatar>>(app.host.session, "_nearby")
        val knownNamesFlow = sessionStateFlow<Map<UUID, String>>(app.host.session, "_knownNames")
        val groupRostersFlow =
            sessionStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(app.host.session, "_groupSessionRosters")
        val groupMembersFlow =
            sessionStateFlow<Map<UUID, GroupMembersState>>(app.host.session, "_groupMembers")
        val conferenceSessionsFlow =
            sessionStateFlow<Map<UUID, ConferenceSession>>(app.host.session, "_conferenceSessions")
        val rlvaRestrictionsFlow =
            sessionStateFlow<List<app.linkpoint.core.tools.RlvaRestriction>>(app.host.session, "_rlvaRestrictions")

        var recompositions = 0
        var controllerRef: ChatComposerAssistController? = null
        var currentText by mutableStateOf("")

        composeRule.setContent {
            SideEffect { recompositions++ }
            val autoReplace = rememberChatAutoReplaceController(
                host = app.host,
                text = currentText,
                onTextChange = { currentText = it },
                isLocalChat = true,
            )
            controllerRef = rememberChatComposerAssistController(
                host = app.host,
                threadKey = ChatDraftKey.Local,
                autoReplace = autoReplace,
            )
        }
        composeRule.waitForIdle()

        assertNull(requireNotNull(controllerRef).activeMentionQuery)
        assertTrue(requireNotNull(controllerRef).mentionSuggestions.isEmpty())

        val idleBaseline = recompositions
        for (step in 1..5) {
            nearbyFlow.value = listOf(
                NearbyAvatar(
                    id = ariaId,
                    name = "Aria Vance",
                    x = 128 + step,
                    y = 128,
                    z = 24,
                    distance = 6.0 + step,
                ),
            )
        }
        knownNamesFlow.value = mapOf(ariaId to "Aria Vance")
        groupRostersFlow.value = mapOf(
            groupId to mapOf(ariaId to GroupSessionParticipant(agentId = ariaId, name = "Aria Vance")),
        )
        groupMembersFlow.value = mapOf(groupId to GroupMembersState(groupId = groupId, totalCount = 1))
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(sessionId = conferenceId, title = "Conf"),
        )
        rlvaRestrictionsFlow.value = emptyList()
        composeRule.waitForIdle()

        assertEquals(
            "Idle composer must record zero recompositions on nearby/roster updates",
            idleBaseline,
            recompositions,
        )

        // Typing normal text without '@' still skips mention flow collection.
        composeRule.runOnIdle {
            requireNotNull(controllerRef).onFieldValueChange(
                TextFieldValue(text = "Hello region", selection = TextRange(12)),
            )
        }
        composeRule.waitForIdle()
        val regularTextBaseline = recompositions
        for (step in 6..8) {
            nearbyFlow.value = listOf(
                NearbyAvatar(
                    id = ariaId,
                    name = "Aria Vance",
                    x = 128 + step,
                    y = 128,
                    z = 24,
                    distance = 6.0 + step,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "Non-mention draft must record zero recompositions on nearby updates",
            regularTextBaseline,
            recompositions,
        )

        // First '@' keystroke synchronously resolves current nearby suggestions.
        composeRule.runOnIdle {
            requireNotNull(controllerRef).onFieldValueChange(
                TextFieldValue(text = "Hello @", selection = TextRange(7)),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(ariaId),
            requireNotNull(controllerRef).mentionSuggestions.map { it.id },
        )

        // Clearing '@' unsubscribes again so subsequent nearby emissions cause zero recompositions.
        composeRule.runOnIdle {
            requireNotNull(controllerRef).onFieldValueChange(
                TextFieldValue(text = "Hello ", selection = TextRange(6)),
            )
        }
        composeRule.waitForIdle()
        val afterClearBaseline = recompositions
        for (step in 9..11) {
            nearbyFlow.value = listOf(
                NearbyAvatar(
                    id = ariaId,
                    name = "Aria Vance",
                    x = 128 + step,
                    y = 128,
                    z = 24,
                    distance = 6.0 + step,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "Composer must stop recomposing on nearby updates after clearing @mention",
            afterClearBaseline,
            recompositions,
        )
    }

    @Test
    fun idleWorldChatBarAndComposerZeroRecompositionsOnMentionFlowUpdates() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val ariaId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()
        val host = app.host

        val nearbyFlow = sessionStateFlow<List<NearbyAvatar>>(host.session, "_nearby")
        val knownNamesFlow = sessionStateFlow<Map<UUID, String>>(host.session, "_knownNames")
        val groupRostersFlow =
            sessionStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(host.session, "_groupSessionRosters")
        val groupMembersFlow =
            sessionStateFlow<Map<UUID, GroupMembersState>>(host.session, "_groupMembers")
        val conferenceSessionsFlow =
            sessionStateFlow<Map<UUID, ConferenceSession>>(host.session, "_conferenceSessions")

        var composerBannerRecompositions = 0
        var composerText by mutableStateOf("")

        composeRule.setContent {
            WorldChatBar(
                host = host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
            Composer(
                host = host,
                text = composerText,
                onText = { composerText = it },
                hint = "Say something",
                dictationKey = ChatDraftKey.Local,
                isLocalChat = true,
                previewBanner = { SideEffect { composerBannerRecompositions++ } },
                onSend = {},
            )
        }
        composeRule.waitForIdle()

        val bannerBaseline = composerBannerRecompositions
        for (step in 1..4) {
            nearbyFlow.value = listOf(
                NearbyAvatar(
                    id = ariaId,
                    name = "Aria Vance",
                    x = 128 + step,
                    y = 128,
                    z = 24,
                    distance = 4.0 + step,
                ),
            )
        }
        knownNamesFlow.value = mapOf(ariaId to "Aria Vance")
        groupRostersFlow.value = mapOf(
            groupId to mapOf(ariaId to GroupSessionParticipant(agentId = ariaId, name = "Aria Vance")),
        )
        groupMembersFlow.value = mapOf(groupId to GroupMembersState(groupId = groupId, totalCount = 1))
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(sessionId = conferenceId, title = "Conf"),
        )
        composeRule.waitForIdle()

        assertEquals(bannerBaseline, composerBannerRecompositions)

        // First '@' keystroke in WorldChatBar synchronously surfaces the mention chip.
        composeRule.onNodeWithTag("world_chat_input").performTextInput("@")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_mention_chip_$ariaId").assertIsDisplayed()
    }

    @Test
    fun activeMentionQueryCollectsOnlyFlowsRequiredForThreadKey() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val groupParticipantId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()
        val conferenceParticipantId = UUID.randomUUID()

        val groupRostersFlow =
            sessionStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(app.host.session, "_groupSessionRosters")
        val groupMembersFlow =
            sessionStateFlow<Map<UUID, GroupMembersState>>(app.host.session, "_groupMembers")
        val conferenceSessionsFlow =
            sessionStateFlow<Map<UUID, ConferenceSession>>(app.host.session, "_conferenceSessions")

        var activeKey by mutableStateOf<ChatDraftKey>(ChatDraftKey.Local)
        var currentText by mutableStateOf("@")
        var recompositions = 0
        var controllerRef: ChatComposerAssistController? = null

        composeRule.setContent {
            SideEffect { recompositions++ }
            val autoReplace = rememberChatAutoReplaceController(
                host = app.host,
                text = currentText,
                onTextChange = { currentText = it },
                isLocalChat = activeKey == ChatDraftKey.Local,
                resetKey = activeKey,
            )
            controllerRef = rememberChatComposerAssistController(
                host = app.host,
                threadKey = activeKey,
                autoReplace = autoReplace,
            )
        }
        composeRule.waitForIdle()

        // Local: group and conference flows are not collected and do not recompose the composer.
        val localBaseline = recompositions
        groupRostersFlow.value = mapOf(
            groupId to mapOf(
                groupParticipantId to GroupSessionParticipant(agentId = groupParticipantId, name = "Gwen Group"),
            ),
        )
        groupMembersFlow.value = mapOf(groupId to GroupMembersState(groupId = groupId, totalCount = 1))
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(
                sessionId = conferenceId,
                title = "Conf",
                participantIds = setOf(conferenceParticipantId),
                participantNames = mapOf(conferenceParticipantId to "Cora Conf"),
            ),
        )
        composeRule.waitForIdle()
        assertEquals(localBaseline, recompositions)

        // Im: group and conference flows are still not collected and do not recompose the composer.
        composeRule.runOnIdle { activeKey = ChatDraftKey.Im(peerId) }
        composeRule.waitForIdle()
        val imBaseline = recompositions
        groupRostersFlow.value = mapOf(
            groupId to mapOf(
                groupParticipantId to GroupSessionParticipant(agentId = groupParticipantId, name = "Gwen Group Two"),
            ),
        )
        groupMembersFlow.value = mapOf(groupId to GroupMembersState(groupId = groupId, totalCount = 2))
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(
                sessionId = conferenceId,
                title = "Conf 2",
                participantIds = setOf(conferenceParticipantId),
                participantNames = mapOf(conferenceParticipantId to "Cora Conf Two"),
            ),
        )
        composeRule.waitForIdle()
        assertEquals(imBaseline, recompositions)

        // Group: collects group flows (and includes group participant) but skips conferenceSessions.
        composeRule.runOnIdle { activeKey = ChatDraftKey.Group(groupId) }
        composeRule.waitForIdle()
        assertTrue(
            requireNotNull(controllerRef).mentionSuggestions.any { it.id == groupParticipantId },
        )
        val groupBaseline = recompositions
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(
                sessionId = conferenceId,
                title = "Conf 3",
                participantIds = setOf(conferenceParticipantId),
                participantNames = mapOf(conferenceParticipantId to "Cora Conf Three"),
            ),
        )
        composeRule.waitForIdle()
        assertEquals(groupBaseline, recompositions)

        // Conference: collects conferenceSessions (and includes conference participant) but skips group flows.
        composeRule.runOnIdle { activeKey = ChatDraftKey.Conference(conferenceId) }
        composeRule.waitForIdle()
        assertTrue(
            requireNotNull(controllerRef).mentionSuggestions.any { it.id == conferenceParticipantId },
        )
        val conferenceBaseline = recompositions
        groupRostersFlow.value = emptyMap()
        groupMembersFlow.value = emptyMap()
        composeRule.waitForIdle()
        assertEquals(conferenceBaseline, recompositions)
    }

    @Test
    fun rlvaHiddenNamesSkipsRosterFlowCollectionWhileMentionActive() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val ariaId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()
        val relayId = UUID.randomUUID()
        val nearbyFlow = sessionStateFlow<List<NearbyAvatar>>(app.host.session, "_nearby")
        val knownNamesFlow = sessionStateFlow<Map<UUID, String>>(app.host.session, "_knownNames")
        val groupRostersFlow =
            sessionStateFlow<Map<UUID, Map<UUID, GroupSessionParticipant>>>(app.host.session, "_groupSessionRosters")
        val groupMembersFlow =
            sessionStateFlow<Map<UUID, GroupMembersState>>(app.host.session, "_groupMembers")
        val conferenceSessionsFlow =
            sessionStateFlow<Map<UUID, ConferenceSession>>(app.host.session, "_conferenceSessions")

        nearbyFlow.value = listOf(
            NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
        )
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(relayId, "Relay", "@shownames=n")
        syncRlvaRestrictionsFlow(app.host.session)

        var recompositions = 0
        var controllerRef: ChatComposerAssistController? = null
        var currentText by mutableStateOf("Hey @ari")

        composeRule.setContent {
            SideEffect { recompositions++ }
            val autoReplace = rememberChatAutoReplaceController(
                host = app.host,
                text = currentText,
                onTextChange = { currentText = it },
                isLocalChat = true,
            )
            controllerRef = rememberChatComposerAssistController(
                host = app.host,
                threadKey = ChatDraftKey.Local,
                autoReplace = autoReplace,
            )
        }
        composeRule.waitForIdle()

        assertTrue(requireNotNull(controllerRef).mentionSuggestions.isEmpty())

        val hiddenBaseline = recompositions
        for (step in 1..4) {
            nearbyFlow.value = listOf(
                NearbyAvatar(
                    id = ariaId,
                    name = "Aria Vance",
                    x = 128 + step,
                    y = 128,
                    z = 24,
                    distance = 6.0 + step,
                ),
            )
        }
        knownNamesFlow.value = mapOf(ariaId to "Aria Vance")
        groupRostersFlow.value = mapOf(
            groupId to mapOf(ariaId to GroupSessionParticipant(agentId = ariaId, name = "Aria Vance")),
        )
        groupMembersFlow.value = mapOf(groupId to GroupMembersState(groupId = groupId, totalCount = 1))
        conferenceSessionsFlow.value = mapOf(
            conferenceId to ConferenceSession(sessionId = conferenceId, title = "Conf"),
        )
        composeRule.waitForIdle()
        assertEquals(
            "Hidden RLVa names must skip roster collection and avoid recompositions",
            hiddenBaseline,
            recompositions,
        )
        assertTrue(requireNotNull(controllerRef).mentionSuggestions.isEmpty())

        // Lifting @shownames=y while the query is still active immediately restores suggestions.
        val _ = app.host.session.rlva.processCommand(relayId, "Relay", "@shownames=y")
        syncRlvaRestrictionsFlow(app.host.session)
        composeRule.waitForIdle()
        assertEquals(
            listOf(ariaId),
            requireNotNull(controllerRef).mentionSuggestions.map { it.id },
        )
    }

    @Test
    fun chatDraftStoreBackedComposerPreservesImeCompositionAndMidStringCursor() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val draftKey = ChatDraftKey.Im(UUID.randomUUID())
        app.host.chatDrafts.clear(draftKey)

        var autoReplaceRef: ChatAutoReplaceController? = null
        var recomposeTick by mutableIntStateOf(0)

        composeRule.setContent {
            val _ = recomposeTick
            val text by remember(app.host, draftKey) {
                app.host.chatDrafts.draftFlow(draftKey)
            }.collectAsStateWithLifecycle()
            autoReplaceRef = rememberChatAutoReplaceController(
                host = app.host,
                text = text,
                onTextChange = { app.host.chatDrafts.setDraft(draftKey, it) },
                isLocalChat = false,
                resetKey = draftKey,
            )
        }
        composeRule.waitForIdle()

        // Active IME composition span must survive immediate recomposition before draftFlow catches up
        // as well as after draftFlow emits.
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(
                    text = "hel",
                    selection = TextRange(3),
                    composition = TextRange(0, 3),
                ),
            )
            recomposeTick++
        }
        composeRule.waitForIdle()

        val afterIme = requireNotNull(autoReplaceRef).fieldValue
        assertEquals("hel", afterIme.text)
        assertEquals(TextRange(3), afterIme.selection)
        assertEquals(TextRange(0, 3), afterIme.composition)

        // Rapid multi-keystroke IME updates before collection catches up keep the latest span and cursor.
        composeRule.runOnIdle {
            val ctrl = requireNotNull(autoReplaceRef)
            ctrl.onFieldValueChange(
                TextFieldValue(
                    text = "hell",
                    selection = TextRange(4),
                    composition = TextRange(0, 4),
                ),
            )
            ctrl.onFieldValueChange(
                TextFieldValue(
                    text = "hello world",
                    selection = TextRange(11),
                    composition = TextRange(6, 11),
                ),
            )
            recomposeTick++
        }
        composeRule.waitForIdle()

        val afterRapid = requireNotNull(autoReplaceRef).fieldValue
        assertEquals("hello world", afterRapid.text)
        assertEquals(TextRange(11), afterRapid.selection)
        assertEquals(TextRange(6, 11), afterRapid.composition)

        // Mid-string insertion preserves the cursor at the insertion point instead of jumping to the end.
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(
                    text = "helloX world",
                    selection = TextRange(6),
                    composition = null,
                ),
            )
            recomposeTick++
        }
        composeRule.waitForIdle()

        val afterMidEdit = requireNotNull(autoReplaceRef).fieldValue
        assertEquals("helloX world", afterMidEdit.text)
        assertEquals(TextRange(6), afterMidEdit.selection)
        assertEquals("helloX world", app.host.chatDrafts.draftFor(draftKey))
    }

    @Test
    fun chatDraftStoreBackedComposerPreservesLeadingSpacesAndBlankDrafts() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val draftKey = ChatDraftKey.Group(UUID.randomUUID())
        app.host.chatDrafts.clear(draftKey)

        var autoReplaceRef: ChatAutoReplaceController? = null
        var recomposeTick by mutableIntStateOf(0)

        composeRule.setContent {
            val _ = recomposeTick
            val text by remember(app.host, draftKey) {
                app.host.chatDrafts.draftFlow(draftKey)
            }.collectAsStateWithLifecycle()
            autoReplaceRef = rememberChatAutoReplaceController(
                host = app.host,
                text = text,
                onTextChange = { app.host.chatDrafts.setDraft(draftKey, it) },
                isLocalChat = false,
                resetKey = draftKey,
            )
        }
        composeRule.waitForIdle()

        // Leading spaces stay visible while ChatDraftStore continues pruning blank entries.
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(text = " ", selection = TextRange(1)),
            )
            recomposeTick++
        }
        composeRule.waitForIdle()

        assertEquals(" ", requireNotNull(autoReplaceRef).fieldValue.text)
        assertEquals(TextRange(1), requireNotNull(autoReplaceRef).fieldValue.selection)
        assertEquals("", app.host.chatDrafts.draftFor(draftKey))

        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(text = "  ", selection = TextRange(2)),
            )
            recomposeTick++
        }
        composeRule.waitForIdle()

        assertEquals("  ", requireNotNull(autoReplaceRef).fieldValue.text)
        assertEquals(TextRange(2), requireNotNull(autoReplaceRef).fieldValue.selection)
        assertEquals("", app.host.chatDrafts.draftFor(draftKey))

        // Typing non-blank characters after leading spaces persists the full draft.
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(text = "  hi", selection = TextRange(4)),
            )
        }
        composeRule.waitForIdle()
        assertEquals("  hi", requireNotNull(autoReplaceRef).fieldValue.text)
        assertEquals("  hi", app.host.chatDrafts.draftFor(draftKey))

        // Replacing non-blank text with a space emits "" from ChatDraftStore, which must not wipe the space.
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(text = " ", selection = TextRange(1)),
            )
        }
        composeRule.waitForIdle()
        assertEquals(" ", requireNotNull(autoReplaceRef).fieldValue.text)
        assertEquals("", app.host.chatDrafts.draftFor(draftKey))
    }

    @Test
    fun chatDraftStoreBackedComposerAppliesExternalInsertsClearAndThreadSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val keyA = ChatDraftKey.Im(UUID.randomUUID())
        val keyB = ChatDraftKey.Conference(UUID.randomUUID())
        app.host.chatDrafts.clear(keyA)
        app.host.chatDrafts.setDraft(keyB, "Conference note")

        var activeKey by mutableStateOf<ChatDraftKey>(keyA)
        var autoReplaceRef: ChatAutoReplaceController? = null

        composeRule.setContent {
            val text by remember(app.host, activeKey) {
                app.host.chatDrafts.draftFlow(activeKey)
            }.collectAsStateWithLifecycle()
            autoReplaceRef = rememberChatAutoReplaceController(
                host = app.host,
                text = text,
                onTextChange = { app.host.chatDrafts.setDraft(activeKey, it) },
                isLocalChat = false,
                resetKey = activeKey,
            )
        }
        composeRule.waitForIdle()

        // Local typing followed by genuine external insert (e.g. smart reply or SLURL drop).
        composeRule.runOnIdle {
            requireNotNull(autoReplaceRef).onFieldValueChange(
                TextFieldValue(text = "draft", selection = TextRange(5)),
            )
        }
        composeRule.waitForIdle()
        assertEquals("draft", requireNotNull(autoReplaceRef).fieldValue.text)

        composeRule.runOnIdle {
            app.host.chatDrafts.setDraft(keyA, "On my way!")
        }
        composeRule.waitForIdle()
        assertEquals("On my way!", requireNotNull(autoReplaceRef).fieldValue.text)
        assertEquals(TextRange(10), requireNotNull(autoReplaceRef).fieldValue.selection)

        // External clear resets the field to empty.
        composeRule.runOnIdle {
            app.host.chatDrafts.clear(keyA)
        }
        composeRule.waitForIdle()
        assertEquals("", requireNotNull(autoReplaceRef).fieldValue.text)
        assertNull(requireNotNull(autoReplaceRef).pendingUndo)

        // Switching threads loads the destination thread's draft.
        composeRule.runOnIdle {
            activeKey = keyB
        }
        composeRule.waitForIdle()
        assertEquals("Conference note", requireNotNull(autoReplaceRef).fieldValue.text)
    }

    @Test
    fun chatDraftStoreBackedComposerSubmitsLatestFieldValueAndReconcilesFastSendClear() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val draftKey = ChatDraftKey.Im(UUID.randomUUID())
        app.host.chatDrafts.clear(draftKey)

        val sentPayloads = mutableListOf<String>()
        var shouldClearOnSend = true
        var freezeExternalText by mutableStateOf(false)

        composeRule.setContent {
            val collectedText by remember(app.host, draftKey) {
                app.host.chatDrafts.draftFlow(draftKey)
            }.collectAsStateWithLifecycle()
            val observedText = if (freezeExternalText) "" else collectedText
            Composer(
                host = app.host,
                text = observedText,
                onText = { app.host.chatDrafts.setDraft(draftKey, it) },
                hint = "Message",
                dictationKey = draftKey,
                isLocalChat = false,
                onSend = { outgoing ->
                    sentPayloads += outgoing
                    if (shouldClearOnSend) {
                        app.host.chatDrafts.clear(draftKey)
                    }
                },
            )
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val sendButton = composeRule.onNodeWithTag("chat_composer_send")

        // Fast-send: even when external draftFlow text has not yet emitted (still ""),
        // Send button enables from autoReplace.fieldValue.text, submits the typed text,
        // and reconciles the cleared state when host.chatDrafts.clear(draftKey) runs.
        composeRule.runOnIdle { freezeExternalText = true }
        composeRule.waitForIdle()
        input.performTextInput("Fast msg")
        composeRule.waitForIdle()

        val _ = sendButton.assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Fast msg"), sentPayloads)
        assertEquals("", app.host.chatDrafts.draftFor(draftKey))
        val _ = sendButton.assertIsNotEnabled()

        // Failed send (host does NOT clear ChatDraftStore) preserves the typed draft.
        composeRule.runOnIdle {
            freezeExternalText = false
            shouldClearOnSend = false
        }
        composeRule.waitForIdle()
        input.performTextInput("Keep me")
        composeRule.waitForIdle()

        val _ = sendButton.assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Fast msg", "Keep me"), sentPayloads)
        assertEquals("Keep me", app.host.chatDrafts.draftFor(draftKey))
        val _ = input.assertTextContains("Keep me")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> sessionStateFlow(session: ViewerSession, fieldName: String): MutableStateFlow<T> {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<T>
    }

    private fun seedNearbyAvatars(session: ViewerSession, avatars: List<NearbyAvatar>) {
        sessionStateFlow<List<NearbyAvatar>>(session, "_nearby").value = avatars
    }

    private fun syncRlvaRestrictionsFlow(session: ViewerSession) {
        sessionStateFlow<List<app.linkpoint.core.tools.RlvaRestriction>>(session, "_rlvaRestrictions").value =
            session.rlva.activeRestrictions()
    }
}
