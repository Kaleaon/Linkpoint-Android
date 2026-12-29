package app.linkpoint.viewer

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompanionChatTailIdentityTest {
    private fun entry(id: Long, historical: Boolean = false) = ChatEntry(
        id = id,
        kind = ChatKind.IM,
        fromId = null,
        fromName = "Resident",
        text = "Message",
        timestampMs = 0,
        isHistorical = historical,
    )

    @Test
    fun coalescedConcurrentAppendsAreDeliveredInAppendOrder() {
        val seen = mutableListOf<Long>()
        val entries = listOf(entry(-1, historical = true), entry(5), entry(7), entry(3), entry(8))
        val tail = entries.forEachLiveChatAfterTail(5) { val _ = seen.add(it.id) }
        assertEquals(listOf(7L, 3L, 8L), seen)
        assertEquals(8L, tail)
        seen.clear()
        assertEquals(tail, entries.forEachLiveChatAfterTail(tail) { val _ = seen.add(it.id) })
        assertEquals(emptyList<Long>(), seen)
    }

    @Test
    fun evictedAnchorReplaysRetainedLiveEntriesButNotHistory() {
        val seen = mutableListOf<Long>()
        val entries = listOf(entry(-2, historical = true), entry(9), entry(4))
        assertEquals(4L, entries.forEachLiveChatAfterTail(5) { val _ = seen.add(it.id) })
        assertEquals(listOf(9L, 4L), seen)
        assertNull(emptyList<ChatEntry>().forEachLiveChatAfterTail(4) { error("Unexpected entry") })
    }
}
