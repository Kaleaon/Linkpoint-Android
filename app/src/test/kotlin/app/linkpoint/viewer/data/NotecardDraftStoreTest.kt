package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Behavioral tests for the account-scoped [NotecardDraftStore]. */
class NotecardDraftStoreTest {

    private fun newStore(): Pair<NotecardDraftStore, File> {
        val root = Files.createTempDirectory("notecard-drafts").toFile()
        return NotecardDraftStore(root) to root
    }

    @Test
    fun roundTripsTitleAndBodyWithUnicodeAndNewlines() {
        val (store, _) = newStore()
        val key = NotecardDraftKey.Edit(UUID.randomUUID())
        val draft = NotecardDraft(key, "Título ✎", "line one\nline two\t☃", 1_700_000_000_000L)

        assertTrue(store.save("grid:alice", key, draft))
        assertTrue(store.exists("grid:alice", key))
        assertEquals(draft, store.load("grid:alice", key))
    }

    @Test
    fun draftsAreIsolatedPerAccountAndPerTarget() {
        val (store, _) = newStore()
        val itemId = UUID.randomUUID()
        val edit = NotecardDraftKey.Edit(itemId)
        val create = NotecardDraftKey.Create(itemId)
        val draft = NotecardDraft(edit, "Mine", "secret body", 42L)

        assertTrue(store.save("grid:alice", edit, draft))
        assertNull(store.load("grid:bob", edit))
        assertNull(store.load("other-grid:alice", edit))
        assertNull(store.load("grid:alice", create))
        assertEquals(draft, store.load("grid:alice", edit))
    }

    @Test
    fun corruptOrMismatchedContentFailsClosed() {
        val (store, root) = newStore()
        val key = NotecardDraftKey.Edit(UUID.randomUUID())
        assertTrue(store.save("grid:alice", key, NotecardDraft(key, "T", "B", 1L)))
        val file = root.walkTopDown().first { it.name.endsWith(NotecardDraftStore.FILE_SUFFIX) }

        file.writeText("not a draft\n")
        assertNull(store.load("grid:alice", key))

        file.writeText(
            "linkpoint-notecard-draft-v1\nedit-${UUID.randomUUID()}\n1\nVA==\nQg==\n",
        )
        assertNull(store.load("grid:alice", key))
    }

    @Test
    fun clearRemovesDraftAndMissingClearSucceeds() {
        val (store, _) = newStore()
        val key = NotecardDraftKey.Create(UUID.randomUUID())
        assertTrue(store.clear("grid:alice", key))
        assertTrue(store.save("grid:alice", key, NotecardDraft(key, "T", "B", 1L)))
        assertTrue(store.clear("grid:alice", key))
        assertFalse(store.exists("grid:alice", key))
        assertNull(store.load("grid:alice", key))
    }

    @Test
    fun blankAccountAndOverCapBodyAreRejected() {
        val (store, _) = newStore()
        val key = NotecardDraftKey.Edit(UUID.randomUUID())
        val draft = NotecardDraft(key, "T", "B", 1L)
        assertFalse(store.save("  ", key, draft))
        assertNull(store.load("", key))
        assertFalse(store.exists("", key))
        assertFalse(store.clear("", key))

        val overCap = NotecardDraft(
            key,
            "T",
            "x".repeat(NotecardDraftStore.MAX_BODY_CHARS + 1),
            1L,
        )
        assertFalse(store.save("grid:alice", key, overCap))
        assertFalse(store.exists("grid:alice", key))
    }

    @Test
    fun saveLeavesNoTempFileAndOverwritesAtomically() {
        val (store, root) = newStore()
        val key = NotecardDraftKey.Edit(UUID.randomUUID())
        assertTrue(store.save("grid:alice", key, NotecardDraft(key, "Old", "old", 1L)))
        val updated = NotecardDraft(key, "New", "new", 2L)
        assertTrue(store.save("grid:alice", key, updated))
        assertEquals(updated, store.load("grid:alice", key))
        assertTrue(root.walkTopDown().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun meaningfulChangesTruthTable() {
        val create = NotecardDraftKey.Create(UUID.randomUUID())
        val edit = NotecardDraftKey.Edit(UUID.randomUUID())
        fun draft(key: NotecardDraftKey, title: String, body: String) =
            NotecardDraft(key, title, body, 0L)

        assertFalse(draft(create, "New Notecard", "").hasMeaningfulChanges(true, "New Notecard", ""))
        assertFalse(draft(create, "New Notecard", "  \n").hasMeaningfulChanges(true, "New Notecard", ""))
        assertTrue(draft(create, "Renamed", "").hasMeaningfulChanges(true, "New Notecard", ""))
        assertTrue(draft(create, "New Notecard", "hi").hasMeaningfulChanges(true, "New Notecard", ""))
        assertFalse(draft(edit, "Card", "same").hasMeaningfulChanges(false, "New Notecard", "same"))
        assertTrue(draft(edit, "Card", "changed").hasMeaningfulChanges(false, "New Notecard", "same"))
    }
}
