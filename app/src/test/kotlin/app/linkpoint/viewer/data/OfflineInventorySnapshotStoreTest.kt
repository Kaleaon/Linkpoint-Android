package app.linkpoint.viewer.data

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ui.OfflineCompanionHubLogic
import app.linkpoint.viewer.ui.OfflineInventoryAssetFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class OfflineInventorySnapshotStoreTest {

    private fun canonicalScope(grid: String, suffixHex: String): String = "${grid}_${suffixHex.repeat(64 / suffixHex.length).take(64)}"

    private fun sampleInventoryState(itemCount: Int = 3): InventoryState {
        val rootId = UUID.randomUUID()
        val notecardsId = UUID.randomUUID()
        val landmarksId = UUID.randomUUID()
        val items = ArrayList<InventoryItem>(itemCount)
        for (i in 0 until itemCount) {
            items += InventoryItem(
                id = UUID.randomUUID(),
                parentId = if (i % 2 == 0) notecardsId else landmarksId,
                name = if (i % 2 == 0) "Notecard $i" else "Landmark $i",
                assetType = if (i % 2 == 0) 7 else 3,
                invType = if (i % 2 == 0) 7 else 3,
                description = "Description $i",
                assetId = UUID.randomUUID(),
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                notecardsId to InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
                landmarksId to InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
            ),
            items = items.groupBy { it.parentId },
            loaded = setOf(rootId, notecardsId, landmarksId),
        )
    }

    @Test
    fun saveLoadRoundTripIsolatesAccountsAndNeverStoresRawAccountNamesInPaths() {
        val rootDir = Files.createTempDirectory("inv-snap-isolation").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val aliceScope = canonicalScope("agni", "a1")
            val bobScope = canonicalScope("osgrid", "b2")
            val rawNameScope = "agni_Aria Vance Secret Name"

            assertTrue(store.saveSnapshot(aliceScope, sampleInventoryState(4), savedAtMs = 1_000L))
            assertTrue(store.saveSnapshot(bobScope, sampleInventoryState(2), savedAtMs = 2_000L))
            assertTrue(store.saveSnapshot(rawNameScope, sampleInventoryState(1), savedAtMs = 3_000L))

            val aliceLoaded = store.loadSnapshot(aliceScope)
            val bobLoaded = store.loadSnapshot(bobScope)
            assertNotNull(aliceLoaded)
            assertNotNull(bobLoaded)
            assertEquals(4, aliceLoaded!!.items.size)
            assertEquals(2, bobLoaded!!.items.size)
            assertEquals(1_000L, aliceLoaded.savedAtMs)
            assertEquals(2_000L, bobLoaded.savedAtMs)

            // Verify no raw account name reaches any filesystem path.
            val allPaths = rootDir.walkTopDown().map { it.absolutePath }.toList()
            assertTrue(allPaths.none { it.contains("Aria Vance", ignoreCase = true) })
            assertTrue(allPaths.none { it.contains("Secret Name", ignoreCase = true) })

            // Verify per-grid accounting and isolated clearing.
            val perGrid = store.perGridBytesOnDisk()
            assertTrue((perGrid["agni"] ?: 0L) > 0L)
            assertTrue((perGrid["osgrid"] ?: 0L) > 0L)

            store.clearAccount(aliceScope)
            assertNull(store.loadSnapshot(aliceScope))
            assertNotNull(store.loadSnapshot(bobScope))

            store.clearGrid("osgrid")
            assertNull(store.loadSnapshot(bobScope))
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun corruptSnapshotAndNotecardIndexFailClosedWithoutThrowing() {
        val rootDir = Files.createTempDirectory("inv-snap-corrupt").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "c3")
            assertTrue(store.saveSnapshot(scope, sampleInventoryState(2), savedAtMs = 5_000L))
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = UUID.randomUUID().toString(),
                        assetId = UUID.randomUUID().toString(),
                        title = "Rules",
                        folderPath = "Notecards",
                        lastReadAtMs = 5_100L,
                    ),
                ),
            )

            // Corrupt both files on disk.
            rootDir.walkTopDown().filter { it.isFile }.forEach { file ->
                file.writeText("{corrupt-json", Charsets.UTF_8)
            }

            assertNull(store.loadSnapshot(scope))
            assertTrue(store.loadCachedNotecards(scope).isEmpty())
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun cachedNotecardIndexDeduplicatesAndOrdersByMostRecentRead() {
        val rootDir = Files.createTempDirectory("inv-snap-notecards").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "d4")
            val assetA = UUID.randomUUID().toString()
            val assetB = UUID.randomUUID().toString()

            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = "item-a",
                        assetId = assetA,
                        title = "Welcome Rules",
                        folderPath = "Notecards / Events",
                        lastReadAtMs = 1_000L,
                    ),
                ),
            )
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = "item-b",
                        assetId = assetB,
                        title = "Shop Landmarks",
                        folderPath = "Notecards / Shopping",
                        lastReadAtMs = 2_000L,
                    ),
                ),
            )
            // Re-read assetA at a newer timestamp with blank path; prior path should be preserved.
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = null,
                        assetId = assetA,
                        title = "Welcome Rules",
                        folderPath = "",
                        lastReadAtMs = 3_000L,
                    ),
                ),
            )

            val entries = store.loadCachedNotecards(scope)
            assertEquals(2, entries.size)
            assertEquals(assetA, entries[0].assetId)
            assertEquals("item-a", entries[0].itemId)
            assertEquals("Notecards / Events", entries[0].folderPath)
            assertEquals(3_000L, entries[0].lastReadAtMs)
            assertEquals(assetB, entries[1].assetId)
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun recordCachedNotecardReplacesStaleEntryWithSameItemIdWhilePreservingDistinctAndNullItems() {
        val rootDir = Files.createTempDirectory("inv-snap-notecards-item-dedup").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "d5")
            val oldAssetA = UUID.randomUUID().toString()
            val newAssetA = UUID.randomUUID().toString()
            val assetB = UUID.randomUUID().toString()
            val taskAsset1 = UUID.randomUUID().toString()
            val taskAsset2 = UUID.randomUUID().toString()

            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = "item-a",
                        assetId = oldAssetA,
                        title = "Welcome Rules",
                        folderPath = "Notecards / Events",
                        lastReadAtMs = 1_000L,
                    ),
                ),
            )
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = "item-b",
                        assetId = assetB,
                        title = "Other Note",
                        folderPath = "Notecards",
                        lastReadAtMs = 1_500L,
                    ),
                ),
            )
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = null,
                        assetId = taskAsset1,
                        title = "Task Note 1",
                        folderPath = "",
                        lastReadAtMs = 1_600L,
                    ),
                ),
            )
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = null,
                        assetId = taskAsset2,
                        title = "Task Note 2",
                        folderPath = "",
                        lastReadAtMs = 1_700L,
                    ),
                ),
            )

            // Saving an edit to item-a mints newAssetA and must replace the stale oldAssetA entry.
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = "item-a",
                        assetId = newAssetA,
                        title = "Welcome Rules",
                        folderPath = "Notecards / Events",
                        lastReadAtMs = 2_000L,
                    ),
                ),
            )

            val entries = store.loadCachedNotecards(scope)
            assertEquals(4, entries.size)
            assertTrue(entries.none { it.assetId == oldAssetA })
            assertEquals(newAssetA, entries[0].assetId)
            assertEquals("item-a", entries[0].itemId)
            assertEquals(taskAsset2, entries[1].assetId)
            assertNull(entries[1].itemId)
            assertEquals(taskAsset1, entries[2].assetId)
            assertNull(entries[2].itemId)
            assertEquals(assetB, entries[3].assetId)
            assertEquals("item-b", entries[3].itemId)
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun globalQuotaReclaimsOldestAccountsWithoutDeletingProtectedAccount() {
        val rootDir = Files.createTempDirectory("inv-snap-quota").toFile()
        try {
            val store = OfflineInventorySnapshotStore(
                rootDir = rootDir,
                maxBytesPerAccount = 512L * 1024L,
                maxTotalBytes = 1024L * 1024L,
            )
            val oldScope = canonicalScope("agni", "e5")
            val newScope = canonicalScope("agni", "f6")
            assertTrue(store.saveSnapshot(oldScope, sampleInventoryState(50), savedAtMs = 1_000L))
            // Backdate files in oldScope so reclamation deterministically evicts oldScope first.
            rootDir.walkTopDown().filter { it.isFile }.forEach {
                val _ = it.setLastModified(1_000L)
            }
            assertTrue(store.saveSnapshot(newScope, sampleInventoryState(50), savedAtMs = 2_000L))

            val reclaimed = store.reclaimBytes(1L)
            assertTrue(reclaimed.filesRemoved > 0)
            assertTrue(reclaimed.bytesFreed > 0L)
            assertNull(store.loadSnapshot(oldScope))
            assertNotNull(store.loadSnapshot(newScope))
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun localSearchAcrossTenThousandCachedItemsCompletesWellWithin100Ms() {
        val rootId = "root"
        val folders = listOf(
            OfflineInventoryFolder(rootId, null, "My Inventory", 8),
            OfflineInventoryFolder("f-nc", rootId, "Notecards", 7),
            OfflineInventoryFolder("f-events", "f-nc", "Events", -1),
            OfflineInventoryFolder("f-obj", rootId, "Objects", 6),
        )
        val items = ArrayList<OfflineInventoryItem>(10_000)
        for (i in 0 until 10_000) {
            val isTarget = i == 7_777
            items += OfflineInventoryItem(
                id = "item-$i",
                parentId = if (isTarget || i % 10 == 0) "f-events" else "f-obj",
                name = if (isTarget) "Caledon Autumn Gallery Rules" else "Inventory Asset #$i",
                assetType = if (isTarget || i % 10 == 0) 7 else 6,
                description = if (isTarget) "Opening night guide" else "Standard item $i",
                assetId = "asset-$i",
            )
        }
        val snapshot = OfflineInventorySnapshot(
            savedAtMs = 10_000L,
            rootId = rootId,
            folders = folders,
            items = items,
        )
        val index = OfflineCompanionHubLogic.buildInventoryIndex(
            snapshot = snapshot,
            cachedNotecards = emptyList(),
            hasCachedAssetBytes = { it == "asset-7777" },
        )

        // Warm up once, then measure filtering across 10,000 items.
        val _ = OfflineCompanionHubLogic.filterInventory(index, "caledon", OfflineInventoryAssetFilter.NOTECARDS)
        val startNs = System.nanoTime()
        val matches = OfflineCompanionHubLogic.filterInventory(index, "caledon", OfflineInventoryAssetFilter.NOTECARDS)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(1, matches.size)
        assertEquals("Caledon Autumn Gallery Rules", matches.first().item.name)
        assertTrue(matches.first().isNotecardCached)
        assertEquals("Notecards / Events", matches.first().folderPath)
        assertTrue("Expected < 100ms search across 10k items, took ${elapsedMs}ms", elapsedMs < 100L)
        assertFalse(index.isEmpty)
    }
}
