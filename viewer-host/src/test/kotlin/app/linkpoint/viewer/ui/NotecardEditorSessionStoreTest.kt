package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class NotecardEditorSessionStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private fun snapshot(
        initialText: String = "initial",
        body: String = initialText,
        attachments: List<NotecardEmbeddedItem> = emptyList(),
        embeddedItemsBlock: ByteArray? = null,
    ) = NotecardEditorSessionSnapshot(
        initialText = initialText,
        body = body,
        initialAttachments = attachments,
        attachments = attachments,
        embeddedItemsBlock = embeddedItemsBlock,
        embeddedItemCount = attachments.size,
    )

    @Test
    fun boundsEntriesBytesAndProtectsActiveEditorOnTrim() {
        val store = NotecardEditorSessionStore(maxEntries = 2, maxTotalBytes = 400)
        val key1 = "edit:${UUID.randomUUID()}"
        val key2 = "edit:${UUID.randomUUID()}"
        val key3 = "edit:${UUID.randomUUID()}"

        // 40 chars * 2 (initialText) + 40 chars * 2 (body) = 160 bytes each
        store.put(key1, snapshot(initialText = "a".repeat(40), body = "a".repeat(40)))
        store.put(key2, snapshot(initialText = "b".repeat(40), body = "b".repeat(40)))
        assertEquals(2, store.entryCount)
        assertEquals(320, store.retainedBytes)

        // Adding a 3rd snapshot evicts least-recently-used (key1)
        store.put(key3, snapshot(initialText = "c".repeat(40), body = "c".repeat(40)))
        assertNull(store.get(key1))
        assertEquals(2, store.entryCount)
        assertEquals(320, store.retainedBytes)

        // Aggressive trim evicts non-active snapshots while preserving explicitly protected key
        store.trim(aggressive = true, protectedKey = key3)
        assertNull(store.get(key2))
        assertEquals("c".repeat(40), store.get(key3)?.body)
        assertEquals(1, store.entryCount)

        // markActive protects the active key even when trim is invoked without explicit protectedKey
        store.put(key2, snapshot(initialText = "b".repeat(40), body = "b".repeat(40)))
        store.markActive(key3)
        store.trim(aggressive = true)
        assertNull(store.get(key2))
        assertNotNull(store.get(key3))

        store.clearActive(key3)
        store.trim(aggressive = true)
        assertNull(store.get(key3))
        assertEquals(0, store.entryCount)
        assertEquals(0, store.retainedBytes)
    }

    @Test
    fun bindAccountPreservesSameAccountAndClearsDifferentAccount() {
        val store = NotecardEditorSessionStore(maxEntries = 4, maxTotalBytes = 4096)
        val keyA = "edit:${UUID.randomUUID()}"
        val keyB = "edit:${UUID.randomUUID()}"

        store.bindAccount("agni:alice.resident")
        store.put(keyA, snapshot(initialText = "hello", body = "hello edited"))
        val initialBytes = store.retainedBytes
        assertTrue(initialBytes > 0)

        // Blank account keys are ignored without clearing existing snapshots
        store.bindAccount("   ")
        assertEquals("hello edited", store.get(keyA)?.body)
        assertEquals(initialBytes, store.retainedBytes)

        // Re-binding the same normalized account key preserves snapshots and retainedBytes
        store.bindAccount("  agni:alice.resident  ")
        assertEquals("hello edited", store.get(keyA)?.body)
        assertEquals(1, store.entryCount)
        assertEquals(initialBytes, store.retainedBytes)

        // Binding a different account clears all snapshots and resets retainedBytes to zero
        store.bindAccount("osgrid:bob.resident")
        assertNull(store.get(keyA))
        assertEquals(0, store.entryCount)
        assertEquals(0, store.retainedBytes)

        // Subsequent clear() resets bound account so a future bind does not spuriously wipe new snapshots
        store.clear()
        store.put(keyB, snapshot(initialText = "fresh", body = "fresh body"))
        store.bindAccount("agni:alice.resident")
        assertEquals("fresh body", store.get(keyB)?.body)
        assertEquals(1, store.entryCount)
    }

    @Test
    fun defaultBudgetAccommodates64KiBNotecard30NearCapAttachmentsAnd512KiBPaste() {
        val store = NotecardEditorSessionStore()
        val key = "edit:${UUID.randomUUID()}"
        val attachments = List(30) { index ->
            NotecardEmbeddedItem(
                extCharIndex = index,
                itemId = UUID.randomUUID(),
                name = "Attachment $index",
                description = "Near-cap embedded item $index",
                assetType = 0,
                invType = 0,
                assetId = UUID.randomUUID(),
                rawInvItemBlock = "x".repeat(4_096),
            )
        }
        val largeSnapshot = NotecardEditorSessionSnapshot(
            initialText = "a".repeat(65_536),
            body = "b".repeat(524_288),
            initialAttachments = attachments,
            attachments = attachments.drop(1),
            embeddedItemsBlock = ByteArray(120_000) { 1 },
            embeddedItemCount = attachments.size,
        )

        store.put(key, largeSnapshot)

        assertEquals(1, store.entryCount)
        assertEquals(largeSnapshot, store.get(key))
        assertTrue(store.retainedBytes <= NotecardEditorSessionStore.DEFAULT_MAX_TOTAL_BYTES)
    }

    @Test
    fun snapshotEqualityComparesEmbeddedItemsBlockByContent() {
        val first = snapshot(initialText = "note", body = "note", embeddedItemsBlock = byteArrayOf(1, 2, 3))
        val same = snapshot(initialText = "note", body = "note", embeddedItemsBlock = byteArrayOf(1, 2, 3))
        val different = snapshot(initialText = "note", body = "note", embeddedItemsBlock = byteArrayOf(1, 2, 4))

        assertEquals(first, same)
        assertEquals(first.hashCode(), same.hashCode())
        assertNotEquals(first, different)
    }
}
