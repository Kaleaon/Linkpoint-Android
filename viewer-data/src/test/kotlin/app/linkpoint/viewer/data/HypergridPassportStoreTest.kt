package app.linkpoint.viewer.data

import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.HypergridPassportSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HypergridPassportStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun savesAndLoadsPerAccountWithoutCrossAccountLeakage() {
        val store = HypergridPassportStore(tempFolder.newFolder("passport_root"))
        val scopeA = "osgrid_${"a".repeat(64)}"
        val scopeB = "osgrid_${"b".repeat(64)}"
        val entryA = HypergridPassportEntry(
            id = HypergridPassportReducer.canonicalEntryId("hg.osgrid.org:80", "Wright Plaza"),
            gridHost = "hg.osgrid.org:80",
            regionName = "Wright Plaza",
            x = 128,
            y = 128,
            z = 25,
            visitCount = 4,
            firstVisitedAtMs = 1_000L,
            lastVisitedAtMs = 5_000L,
            pinned = true,
        )
        val entryB = HypergridPassportEntry(
            id = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center"),
            gridHost = "grid.kitely.com:8002",
            regionName = "Kitely Welcome Center",
            x = 120,
            y = 130,
            z = 22,
            visitCount = 1,
            firstVisitedAtMs = 2_000L,
            lastVisitedAtMs = 2_000L,
            pinned = false,
        )

        store.save(scopeA, HypergridPassportSnapshot(entries = listOf(entryA)))
        store.save(scopeB, HypergridPassportSnapshot(entries = listOf(entryB)))

        assertEquals(listOf(entryA), store.load(scopeA).entries)
        assertEquals(listOf(entryB), store.load(scopeB).entries)

        store.clearAccount(scopeA)
        assertTrue(store.load(scopeA).entries.isEmpty())
        assertEquals(listOf(entryB), store.load(scopeB).entries)

        store.clearGrid("osgrid")
        assertTrue(store.load(scopeB).entries.isEmpty())
    }

    @Test
    fun corruptJsonReturnsEmptySnapshotSafely() {
        val root = tempFolder.newFolder("passport_corrupt")
        val store = HypergridPassportStore(root)
        val scope = "osgrid/alice-hash"
        val file = store.fileForAccount(scope)
        assertNotNull(file)
        file!!.parentFile?.mkdirs()
        file.writeText("{not valid json")

        val loaded = store.load(scope)
        assertTrue(loaded.entries.isEmpty())
    }
}
