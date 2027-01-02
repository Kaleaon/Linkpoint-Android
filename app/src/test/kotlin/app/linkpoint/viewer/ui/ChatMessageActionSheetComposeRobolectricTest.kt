package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ChatMessageActionSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun actionSheetShowsSendImDirectlyBelowOpenProfileAndInvokesCallbackAndDismiss() {
        val peerId = UUID.randomUUID()
        var sentIm: Pair<UUID, String>? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 1L,
                        senderId = peerId,
                        senderName = "Alice Resident",
                        bodyText = "Hello there",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                    ),
                    onDismiss = { dismissed = true },
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onSendIm = { id, name -> sentIm = id to name },
                )
            }
        }

        val profileNode = composeRule.onNodeWithTag("chat_message_action_profile")
        val sendImNode = composeRule.onNodeWithTag("chat_message_action_send_im")
        val copyNode = composeRule.onNodeWithTag("chat_message_action_copy")

        val _ = profileNode.assertIsDisplayed()
        val _ = sendImNode.assertIsDisplayed()
        val _ = sendImNode.assertTextContains("Send IM")
        val _ = copyNode.assertIsDisplayed()

        val profileBounds = profileNode.getUnclippedBoundsInRoot()
        val sendImBounds = sendImNode.getUnclippedBoundsInRoot()
        val copyBounds = copyNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Send IM should appear below Open Profile",
            sendImBounds.top >= profileBounds.bottom,
        )
        assertTrue(
            "Send IM should appear above Copy Message",
            copyBounds.top >= sendImBounds.bottom,
        )

        val _ = sendImNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(peerId to "Alice Resident", sentIm)
        assertTrue("Tapping Send IM must dismiss the sheet", dismissed)
    }

    @Test
    fun actionSheetHidesSendImWhenDisabledOrCallbackOmitted() {
        val peerId = UUID.randomUUID()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 2L,
                        senderId = peerId,
                        senderName = "Alice Resident",
                        bodyText = "Hello there",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = false,
                    ),
                    onDismiss = {},
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onSendIm = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_message_action_profile").assertExists()
        composeRule.onNodeWithTag("chat_message_action_send_im").assertDoesNotExist()
    }

    @Test
    fun transcriptListShowsSendImOnlyForIncomingResidentMessagesWhenWired() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        var sentIm: Pair<UUID, String>? = null

        val messages = listOf(
            ChatEntry(
                id = 10L,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Alice Resident",
                text = "Incoming resident line",
                outgoing = false,
                timestampMs = 1_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 11L,
                kind = ChatKind.LOCAL,
                fromId = selfId,
                fromName = "Me",
                text = "Outgoing self line",
                outgoing = true,
                timestampMs = 2_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 12L,
                kind = ChatKind.OBJECT_IM,
                fromId = objectId,
                fromName = "Greeter Prim",
                text = "Welcome!",
                outgoing = false,
                timestampMs = 3_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 13L,
                kind = ChatKind.SYSTEM,
                fromId = peerId,
                fromName = "System",
                text = "Region notice",
                outgoing = false,
                timestampMs = 4_000L,
            ).toTranscriptMessage(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat Message",
                    rowTestTagPrefix = "chat_message_row_",
                    selfId = selfId,
                    onOpenProfile = { _, _ -> },
                    onSendIm = { id, name -> sentIm = id to name },
                )
            }
        }

        // Incoming resident message exposes Send IM and routes callback + dismisses sheet.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_10")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_send_im")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(peerId to "Alice Resident", sentIm)
        composeRule.onNodeWithTag("chat_message_action_sheet").assertDoesNotExist()

        // Outgoing message hides Send IM.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_11")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_sheet").assertExists()
        composeRule.onNodeWithTag("chat_message_action_send_im").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_copy")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Object message hides Send IM.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_12")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_sheet").assertExists()
        composeRule.onNodeWithTag("chat_message_action_send_im").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_copy")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // System message hides Send IM.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_13")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_sheet").assertExists()
        composeRule.onNodeWithTag("chat_message_action_send_im").assertDoesNotExist()
    }

    @Test
    fun transcriptListOmitsSendImWhenCallbackNotProvided() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val messages = listOf(
            ChatEntry(
                id = 20L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Alice Resident",
                text = "Already in IM",
                outgoing = false,
                timestampMs = 1_000L,
            ).toTranscriptMessage(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat Message",
                    rowTestTagPrefix = "chat_message_row_",
                    selfId = selfId,
                    onOpenProfile = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_message_row_actions_20").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_profile").assertExists()
        composeRule.onNodeWithTag("chat_message_action_send_im").assertDoesNotExist()
    }

    @Test
    fun actionSheetShowsQuoteReplyAndMentionSenderBelowCopyMessageAndAboveBookmark() {
        val peerId = UUID.randomUUID()
        var quotedTarget: ChatMessageActionTarget? = null
        var mentionedTarget: ChatMessageActionTarget? = null
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 30L,
                        senderId = peerId,
                        senderName = "Maya Lin",
                        bodyText = "Meet at the north landing pad.",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                        canQuoteReply = true,
                        canMentionSender = true,
                    ),
                    onDismiss = { dismissCount++ },
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onQuoteReply = { quotedTarget = it },
                    onMentionSender = { mentionedTarget = it },
                    onToggleBookmark = {},
                )
            }
        }

        val copyNode = composeRule.onNodeWithTag("chat_message_action_copy")
        val quoteNode = composeRule.onNodeWithTag("chat_message_action_quote_reply")
        val mentionNode = composeRule.onNodeWithTag("chat_message_action_mention_sender")
        val bookmarkNode = composeRule.onNodeWithTag("chat_message_action_bookmark")

        val _ = copyNode.assertIsDisplayed()
        val _ = quoteNode.assertIsDisplayed()
        val _ = quoteNode.assertTextContains("Quote Reply")
        val _ = mentionNode.assertIsDisplayed()
        val _ = mentionNode.assertTextContains("Mention Sender")
        val _ = bookmarkNode.assertIsDisplayed()

        val copyBounds = copyNode.getUnclippedBoundsInRoot()
        val quoteBounds = quoteNode.getUnclippedBoundsInRoot()
        val mentionBounds = mentionNode.getUnclippedBoundsInRoot()
        val bookmarkBounds = bookmarkNode.getUnclippedBoundsInRoot()

        assertTrue("Quote Reply must appear below Copy Message", quoteBounds.top >= copyBounds.bottom)
        assertTrue("Mention Sender must appear below Quote Reply", mentionBounds.top >= quoteBounds.bottom)
        assertTrue("Save Bookmark must appear below Mention Sender", bookmarkBounds.top >= mentionBounds.bottom)

        val _ = quoteNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(30L, quotedTarget?.messageId)
        assertEquals(1, dismissCount)

        val _ = mentionNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(30L, mentionedTarget?.messageId)
        assertEquals(2, dismissCount)
    }

    @Test
    fun actionSheetHidesMentionSenderWhenNamesHiddenEvenIfFlagEnabled() {
        val peerId = UUID.randomUUID()
        var quotedTarget: ChatMessageActionTarget? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 31L,
                        senderId = peerId,
                        senderName = "Resident",
                        bodyText = "Whispered note",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = false,
                        isMuted = false,
                        canQuoteReply = true,
                        canMentionSender = true,
                        namesHidden = true,
                    ),
                    onDismiss = {},
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onQuoteReply = { quotedTarget = it },
                    onMentionSender = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_message_action_quote_reply")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(true, quotedTarget?.namesHidden)
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
    }

    @Test
    fun transcriptListGatesQuoteReplyAndMentionSenderAcrossMessageTypes() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        var quotedTarget: ChatMessageActionTarget? = null
        var mentionedTarget: ChatMessageActionTarget? = null

        val messages = listOf(
            ChatEntry(
                id = 40L,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Maya Lin",
                text = "Incoming resident line",
                outgoing = false,
                timestampMs = 1_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 41L,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Maya Lin",
                text = "Redacted speaker line",
                outgoing = false,
                timestampMs = 2_000L,
            ).toTranscriptMessage(hideNames = true),
            ChatEntry(
                id = 42L,
                kind = ChatKind.LOCAL,
                fromId = selfId,
                fromName = "Me",
                text = "Outgoing self line",
                outgoing = true,
                timestampMs = 3_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 43L,
                kind = ChatKind.OBJECT_IM,
                fromId = objectId,
                fromName = "Greeter Prim",
                text = "Welcome!",
                outgoing = false,
                timestampMs = 4_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 44L,
                kind = ChatKind.SYSTEM,
                fromId = null,
                fromName = "System",
                text = "Region notice",
                outgoing = false,
                timestampMs = 5_000L,
            ).toTranscriptMessage(),
            ChatEntry(
                id = 45L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Maya Lin",
                text = "Mirrored private IM",
                outgoing = false,
                timestampMs = 6_000L,
            ).toTranscriptMessage().copy(
                mirroredReplyTarget = MirroredReplyTarget.DirectIm(
                    peerId = peerId,
                    peerName = "Maya Lin",
                    channelLabel = "IM",
                    accessibleTargetLabel = "IM with Maya Lin",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat Message",
                    rowTestTagPrefix = "chat_message_row_",
                    selfId = selfId,
                    onOpenProfile = { _, _ -> },
                    onQuoteReply = { quotedTarget = it },
                    onMentionSender = { mentionedTarget = it },
                )
            }
        }

        // Incoming resident message exposes both Quote Reply and Mention Sender.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_40")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_quote_reply").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_message_action_mention_sender")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(40L, mentionedTarget?.messageId)
        composeRule.onNodeWithTag("chat_message_action_sheet").assertDoesNotExist()

        // Redacted sender hides Mention Sender and passes namesHidden=true to Quote Reply.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_41")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_quote_reply")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(41L, quotedTarget?.messageId)
        assertEquals(true, quotedTarget?.namesHidden)
        composeRule.onNodeWithTag("chat_message_action_sheet").assertDoesNotExist()

        // Outgoing message allows Quote Reply and hides Mention Sender.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_42")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_quote_reply").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_copy")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Object message allows Quote Reply and hides Mention Sender.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_43")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_action_quote_reply").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_copy")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // System message hides both Quote Reply and Mention Sender.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_44")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_message_action_quote_reply").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_message_action_copy")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Mirrored message hides both Quote Reply and Mention Sender.
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_45")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_message_action_quote_reply").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_message_action_mention_sender").assertDoesNotExist()
    }
}
