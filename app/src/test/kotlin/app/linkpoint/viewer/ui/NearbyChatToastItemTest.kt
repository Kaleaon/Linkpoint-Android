package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NearbyChatToastItemTest {
    @Test
    fun passiveDisplayItemRetainsConstructorComponentsAndCopy() {
        val entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = null, fromName = "Fixture", text = "Sample", timestampMs = 10L)
        val item = NearbyChatToastItem(entry, expiresAtMs = 80L)
        val (storedEntry, expiry) = item
        assertSame(entry, storedEntry)
        assertEquals(80L, expiry)
        assertEquals(item, item.copy())
        assertSame(entry, item.copy(expiresAtMs = 90L).entry)
        assertEquals(90L, item.copy(expiresAtMs = 90L).expiresAtMs)
    }

    @Test
    fun equalDisplayItemsRetainStructuralEqualityAndHashCode() {
        val entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = null, fromName = "Fixture", text = "Sample", timestampMs = 20L)
        val item = NearbyChatToastItem(entry, expiresAtMs = Long.MAX_VALUE)
        val equivalent = NearbyChatToastItem(entry.copy(), expiresAtMs = Long.MAX_VALUE)
        assertEquals(item, equivalent)
        assertEquals(item.hashCode(), equivalent.hashCode())
        assertNotEquals(item, equivalent.copy(expiresAtMs = 0L))
        assertNotEquals(item, equivalent.copy(entry = entry.copy(id = 3L)))
    }
}
