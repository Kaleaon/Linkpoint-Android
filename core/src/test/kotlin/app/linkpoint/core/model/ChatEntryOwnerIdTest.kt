package app.linkpoint.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class ChatEntryOwnerIdTest {

    @Test
    fun `ownerId defaults to null for rows without wire provenance`() {
        val entry = ChatEntry(
            id = 1L,
            kind = ChatKind.IM,
            fromId = UUID(1L, 10L),
            fromName = "Maya Linden",
            text = "hello",
            timestampMs = 1_000L,
        )
        assertNull(entry.ownerId)
    }

    @Test
    fun `object chat row keeps wire owner distinct from speaker`() {
        val objectId = UUID(2L, 20L)
        val ownerId = UUID(1L, 99L)
        val entry = ChatEntry(
            id = 2L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "Greeter Bot",
            text = "Welcome!",
            timestampMs = 2_000L,
            ownerId = ownerId,
        )
        assertEquals(objectId, entry.fromId)
        assertEquals(ownerId, entry.ownerId)
    }

    @Test
    fun `copy preserves ownerId when text is replaced`() {
        val ownerId = UUID(1L, 99L)
        val entry = ChatEntry(
            id = 3L,
            kind = ChatKind.LOCAL,
            fromId = UUID(2L, 30L),
            fromName = "Greeter Bot",
            text = "original",
            timestampMs = 3_000L,
            ownerId = ownerId,
        )
        assertEquals(ownerId, entry.copy(text = "filtered").ownerId)
    }

    @Test
    fun `positional callers are unchanged by the trailing defaulted field`() {
        val entry = ChatEntry(4L, ChatKind.LOCAL, UUID(1L, 40L), "Devon K.", "hi", 1, null, false, 4_000L)
        assertEquals("Devon K.", entry.fromName)
        assertNull(entry.ownerId)
    }
}
