package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ChatDraftInsertionsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun formatQuoteReplyDraftFormatsBasicQuoteIntoEmptyDraft() {
        val result = formatQuoteReplyDraft(
            existingDraft = "",
            senderName = "Maya Lin",
            bodyText = "Meet at the north landing pad before the showcase.",
        )
        assertEquals(
            "> Maya Lin: Meet at the north landing pad before the showcase.\n",
            result,
        )
    }

    @Test
    fun formatQuoteReplyDraftCollapsesMultilineWhitespaceAndTruncatesTo140Chars() {
        val longBody = "   First line\n\nSecond\tline   " + "word ".repeat(40)
        val result = formatQuoteReplyDraft(
            existingDraft = "",
            senderName = "Maya   Lin",
            bodyText = longBody,
        )
        assertTrue(result.startsWith("> Maya Lin: First line Second line "))
        assertTrue(result.endsWith("…\n"))
        val excerpt = result.removePrefix("> Maya Lin: ").removeSuffix("\n")
        assertTrue("Excerpt length ${excerpt.length} must be <= 140", excerpt.length <= QUOTE_REPLY_MAX_EXCERPT_CHARS)
        assertFalse("Excerpt must not contain newlines", excerpt.contains('\n'))
    }

    @Test
    fun formatQuoteReplyDraftPreservesExistingDraftText() {
        val result = formatQuoteReplyDraft(
            existingDraft = "On my way with the lighting rig.",
            senderName = "Maya Lin",
            bodyText = "Meet at the north landing pad.",
        )
        assertEquals(
            "> Maya Lin: Meet at the north landing pad.\nOn my way with the lighting rig.",
            result,
        )
    }

    @Test
    fun formatQuoteReplyDraftOmitsSenderWhenNamesHiddenOrBlank() {
        val redacted = formatQuoteReplyDraft(
            existingDraft = "Coming!",
            senderName = "Maya Lin",
            bodyText = "Meet at the north landing pad.",
            namesHidden = true,
        )
        assertEquals("> Meet at the north landing pad.\nComing!", redacted)
        assertFalse("Redacted sender name must never leak into draft", redacted.contains("Maya Lin"))

        val blankSender = formatQuoteReplyDraft(
            existingDraft = "",
            senderName = "   ",
            bodyText = "Hello there",
        )
        assertEquals("> Hello there\n", blankSender)
    }

    @Test
    fun formatQuoteReplyDraftLeavesDraftUnchangedWhenBodyIsBlank() {
        assertEquals(
            "Existing draft",
            formatQuoteReplyDraft(
                existingDraft = "Existing draft",
                senderName = "Maya Lin",
                bodyText = " \n\t ",
            ),
        )
    }

    @Test
    fun insertMentionIntoDraftFormatsTokenAndPreservesExistingDraft() {
        assertEquals("@Maya Lin ", insertMentionIntoDraft("", "Maya Lin"))
        assertEquals(
            "See you soon @Maya Lin ",
            insertMentionIntoDraft("See you soon", "Maya Lin"),
        )
        assertEquals(
            "> Maya Lin: Hello\n@Maya Lin ",
            insertMentionIntoDraft("> Maya Lin: Hello\n", "Maya Lin"),
        )
        assertEquals(
            "Hey @Maya Lin ",
            insertMentionIntoDraft("Hey ", "Maya Lin"),
        )
    }

    @Test
    fun insertMentionIntoDraftPreventsDuplicateMentions() {
        assertEquals(
            "@Maya Lin ",
            insertMentionIntoDraft("@Maya Lin ", "Maya Lin"),
        )
        assertEquals(
            "Hey @maya lin, are you ready?",
            insertMentionIntoDraft("Hey @maya lin, are you ready?", "Maya Lin"),
        )
        assertEquals(
            "Ping @Maya Lin",
            insertMentionIntoDraft("Ping @Maya Lin", "Maya Lin"),
        )
    }

    @Test
    fun insertMentionIntoDraftRespectsNamesHiddenAndBlankSender() {
        assertEquals(
            "Existing text",
            insertMentionIntoDraft("Existing text", "Maya Lin", namesHidden = true),
        )
        assertEquals(
            "Existing text",
            insertMentionIntoDraft("Existing text", "   ", namesHidden = false),
        )
    }

    @Test
    fun capabilityHelpersGateQuoteReplyAndMentionSender() {
        val selfId = UUID(0L, 1L)
        val peerId = UUID(0L, 2L)
        val objectId = UUID(0L, 3L)

        val incoming = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = peerId,
            fromName = "Maya Lin",
            text = "Hello world",
            outgoing = false,
            timestampMs = 1_000L,
        ).toTranscriptMessage()
        val outgoing = incoming.copy(id = 2L, senderId = selfId, outgoing = true)
        val objectMsg = incoming.copy(id = 3L, senderId = objectId, isObject = true)
        val systemMsg = incoming.copy(id = 4L, isSystem = true)
        val hiddenNameMsg = incoming.copy(id = 5L, namesHidden = true)
        val blankSenderMsg = incoming.copy(id = 6L, actionSenderName = " ")
        val blankBodyMsg = incoming.copy(id = 7L, bodyText = "   ")
        val mirroredMsg = incoming.copy(
            id = 8L,
            mirroredReplyTarget = MirroredReplyTarget.DirectIm(
                peerId = peerId,
                peerName = "Maya Lin",
                channelLabel = "IM",
                accessibleTargetLabel = "IM with Maya Lin",
            ),
        )

        assertTrue(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = incoming))
        assertTrue(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = incoming, selfId = selfId))

        // readOnly and missing handler disable both
        assertFalse(canQuoteReplyForMessage(readOnly = true, hasQuoteReplyHandler = true, msg = incoming))
        assertFalse(canMentionSenderForMessage(readOnly = true, hasMentionSenderHandler = true, msg = incoming, selfId = selfId))
        assertFalse(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = false, msg = incoming))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = false, msg = incoming, selfId = selfId))

        // System and mirrored messages disable both
        assertFalse(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = systemMsg))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = systemMsg, selfId = selfId))
        assertFalse(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = mirroredMsg))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = mirroredMsg, selfId = selfId))

        // Blank body disables quote reply
        assertFalse(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = blankBodyMsg))

        // Outgoing, object, namesHidden, and blank sender name disable mention sender but still allow quote reply
        assertTrue(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = outgoing))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = outgoing, selfId = selfId))
        assertTrue(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = objectMsg))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = objectMsg, selfId = selfId))
        assertTrue(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = hiddenNameMsg))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = hiddenNameMsg, selfId = selfId))
        assertTrue(canQuoteReplyForMessage(readOnly = false, hasQuoteReplyHandler = true, msg = blankSenderMsg))
        assertFalse(canMentionSenderForMessage(readOnly = false, hasMentionSenderHandler = true, msg = blankSenderMsg, selfId = selfId))
    }
}
