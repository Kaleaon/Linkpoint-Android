package app.linkpoint.core.model

import app.linkpoint.core.net.ChatType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OverheadChatBufferTest {

    @Test
    fun `record enforces per-speaker 2-line ring buffer and 128-char line truncation`() {
        val buffer = OverheadChatBuffer()
        val avatarId = UUID(1L, 10L)
        val longLine = "a".repeat(160)

        buffer.record(
            OverheadChatUtterance(
                id = 1L,
                speakerId = avatarId,
                speakerName = "Maya Linden",
                ownerId = null,
                isObject = false,
                text = "First line",
                chatType = ChatType.NORMAL,
                timestampMs = 1_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 2L,
                speakerId = avatarId,
                speakerName = "Maya Linden",
                ownerId = null,
                isObject = false,
                text = "Second\nline",
                chatType = ChatType.NORMAL,
                timestampMs = 2_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 3L,
                speakerId = avatarId,
                speakerName = "Maya Linden",
                ownerId = null,
                isObject = false,
                text = longLine,
                chatType = ChatType.SHOUT,
                timestampMs = 3_000L,
            ),
        )

        val active = buffer.snapshotActive(nowMs = 4_000L, maxAgeMs = 12_000L, includeObjects = false)
        val lines = active.getValue(avatarId)
        assertEquals(2, lines.size)
        assertEquals("Second line", lines[0].text)
        assertEquals(OverheadChatBuffer.MAX_LINE_CHARS, lines[1].text.length)
        assertTrue(lines[1].text.endsWith("…"))
    }

    @Test
    fun `snapshotActive expires stale entries and filters object utterances`() {
        val buffer = OverheadChatBuffer()
        val avatarId = UUID(1L, 20L)
        val objectId = UUID(2L, 30L)
        val ownerId = UUID(1L, 99L)

        buffer.record(
            OverheadChatUtterance(
                id = 1L,
                speakerId = avatarId,
                speakerName = "Devon K.",
                ownerId = null,
                isObject = false,
                text = "Old line",
                chatType = ChatType.NORMAL,
                timestampMs = 1_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 2L,
                speakerId = avatarId,
                speakerName = "Devon K.",
                ownerId = null,
                isObject = false,
                text = "Fresh line",
                chatType = ChatType.WHISPER,
                timestampMs = 8_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 3L,
                speakerId = objectId,
                speakerName = "Greeter Bot",
                ownerId = ownerId,
                isObject = true,
                text = "Welcome to Sunlit Plaza!",
                chatType = ChatType.NORMAL,
                timestampMs = 9_000L,
            ),
        )

        // At t = 13_500ms with 12s duration: "Old line" (age 12.5s) expired; object hidden when includeObjects = false.
        val avatarOnly = buffer.snapshotActive(nowMs = 13_500L, maxAgeMs = 12_000L, includeObjects = false)
        assertEquals(setOf(avatarId), avatarOnly.keys)
        assertEquals(listOf("Fresh line"), avatarOnly.getValue(avatarId).map { it.text })

        // Turning includeObjects = true reveals the buffered object utterance.
        val withObjects = buffer.snapshotActive(nowMs = 13_500L, maxAgeMs = 12_000L, includeObjects = true)
        assertEquals(setOf(avatarId, objectId), withObjects.keys)
        assertEquals(listOf("Welcome to Sunlit Plaza!"), withObjects.getValue(objectId).map { it.text })

        // At t = 25_000ms: all utterances expired.
        assertTrue(buffer.snapshotActive(nowMs = 25_000L, maxAgeMs = 12_000L, includeObjects = true).isEmpty())
    }

    @Test
    fun `record ignores typing and debug messages and purgeMuted removes muted speakers and owners`() {
        val buffer = OverheadChatBuffer()
        val avatarId = UUID(1L, 40L)
        val objectId = UUID(2L, 50L)
        val mutedOwnerId = UUID(1L, 60L)

        buffer.record(
            OverheadChatUtterance(
                id = 1L,
                speakerId = avatarId,
                speakerName = "Alice",
                ownerId = null,
                isObject = false,
                text = "typing",
                chatType = ChatType.START_TYPING,
                timestampMs = 1_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 2L,
                speakerId = objectId,
                speakerName = "Debug Script",
                ownerId = mutedOwnerId,
                isObject = true,
                text = "Stack-heap collision",
                chatType = ChatType.DEBUG_MSG,
                timestampMs = 1_000L,
            ),
        )
        assertTrue(buffer.snapshotActive(nowMs = 1_500L, includeObjects = true).isEmpty())

        buffer.record(
            OverheadChatUtterance(
                id = 3L,
                speakerId = avatarId,
                speakerName = "Alice",
                ownerId = null,
                isObject = false,
                text = "Hello there",
                chatType = ChatType.NORMAL,
                timestampMs = 2_000L,
            ),
        )
        buffer.record(
            OverheadChatUtterance(
                id = 4L,
                speakerId = objectId,
                speakerName = "Loud Vendor",
                ownerId = mutedOwnerId,
                isObject = true,
                text = "Sale now on!",
                chatType = ChatType.SHOUT,
                timestampMs = 2_000L,
            ),
        )

        buffer.purgeMuted { _, _, ownerId -> ownerId == mutedOwnerId }
        val remaining = buffer.snapshotActive(nowMs = 2_500L, includeObjects = true)
        assertTrue(avatarId in remaining)
        assertFalse(objectId in remaining)

        buffer.clear()
        assertTrue(buffer.snapshotActive(nowMs = 2_500L, includeObjects = true).isEmpty())
        assertNull(OverheadChatBuffer.sanitizeLine("   \n\r\t  "))
    }
}
