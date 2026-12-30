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

    @Test
    fun perGridAndSharedLegacyBytesOnDiskTrackCanonicalAndFallbackFilesAcrossClears() {
        val store = HypergridPassportStore(tempFolder.newFolder("passport_bytes"))
        val osgridScopeA = "osgrid_${"a".repeat(64)}"
        val osgridScopeB = "osgrid_${"b".repeat(64)}"
        val kitelyScope = "kitely_${"c".repeat(64)}"
        val fallbackScope = "legacy-passport-scope"

        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())

        val entryA = HypergridPassportEntry(
            id = HypergridPassportReducer.canonicalEntryId("hg.osgrid.org:80", "Wright Plaza"),
            gridHost = "hg.osgrid.org:80",
            regionName = "Wright Plaza",
            x = 128,
            y = 128,
            z = 25,
            visitCount = 2,
            firstVisitedAtMs = 1_000L,
            lastVisitedAtMs = 2_000L,
            pinned = true,
        )
        val entryB = HypergridPassportEntry(
            id = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center"),
            gridHost = "grid.kitely.com:8002",
            regionName = "Kitely Welcome Center",
            x = 128,
            y = 128,
            z = 25,
            visitCount = 1,
            firstVisitedAtMs = 3_000L,
            lastVisitedAtMs = 3_000L,
            pinned = false,
        )

        store.save(osgridScopeA, HypergridPassportSnapshot(entries = listOf(entryA)))
        store.save(osgridScopeB, HypergridPassportSnapshot(entries = listOf(entryB)))
        store.save(kitelyScope, HypergridPassportSnapshot(entries = listOf(entryB)))
        store.save(fallbackScope, HypergridPassportSnapshot(entries = listOf(entryA)))

        val osgridFileA = requireNotNull(store.fileForAccount(osgridScopeA))
        val osgridFileB = requireNotNull(store.fileForAccount(osgridScopeB))
        val kitelyFile = requireNotNull(store.fileForAccount(kitelyScope))
        val fallbackFile = requireNotNull(store.fileForAccount(fallbackScope))

        val initialPerGrid = store.perGridBytesOnDisk()
        assertEquals(osgridFileA.length() + osgridFileB.length(), initialPerGrid["osgrid"])
        assertEquals(kitelyFile.length(), initialPerGrid["kitely"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())

        store.clearAccount(osgridScopeA)
        val afterClearAccountA = store.perGridBytesOnDisk()
        assertEquals(osgridFileB.length(), afterClearAccountA["osgrid"])
        assertEquals(kitelyFile.length(), afterClearAccountA["kitely"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())

        store.clearGrid("osgrid")
        val afterClearOsgrid = store.perGridBytesOnDisk()
        assertEquals(null, afterClearOsgrid["osgrid"])
        assertEquals(kitelyFile.length(), afterClearOsgrid["kitely"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())

        store.clearAccount(fallbackScope)
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(kitelyFile.length(), store.perGridBytesOnDisk()["kitely"])

        store.clearGrid("kitely")
        assertTrue(store.perGridBytesOnDisk().isEmpty())
    }
}
