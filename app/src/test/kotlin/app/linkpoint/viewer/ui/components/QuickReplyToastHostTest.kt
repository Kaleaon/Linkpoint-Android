package app.linkpoint.viewer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickReplyToastHostTest {

    @Test
    fun `blank drafts cannot be sent`() {
        assertFalse(canSendQuickReply(""))
        assertFalse(canSendQuickReply("   "))
        assertFalse(canSendQuickReply("\n\t"))
    }

    @Test
    fun `typed drafts can be sent`() {
        assertTrue(canSendQuickReply("hi"))
        assertTrue(canSendQuickReply("  hi there  "))
    }

    @Test
    fun `announcement is title then text for a single message`() {
        assertEquals(
            "Ada: see you at the landing",
            quickReplyAnnouncement("Ada", "see you at the landing", 1, null),
        )
    }

    @Test
    fun `announcement carries the folded count label`() {
        assertEquals(
            "Builders: meeting moved (3 new messages)",
            quickReplyAnnouncement("Builders", "meeting moved", 3, "3 new messages"),
        )
    }

    @Test
    fun `announcement drops empty parts and a missing count label`() {
        assertEquals(
            "just text",
            quickReplyAnnouncement("  ", "just text", 1, null),
        )
        assertEquals(
            "Ada: ping",
            quickReplyAnnouncement("Ada", "ping", 4, null),
        )
        assertEquals(
            "Ada: ping",
            quickReplyAnnouncement("Ada", "ping", 4, "  "),
        )
    }
}
