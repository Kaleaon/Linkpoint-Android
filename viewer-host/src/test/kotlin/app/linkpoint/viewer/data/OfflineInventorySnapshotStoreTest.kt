package app.linkpoint.viewer.data

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ui.OfflineCompanionHubLogic
import app.linkpoint.viewer.ui.OfflineInventoryAssetFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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

    @Test
    fun editedNotecardDeduplicatesByItemIdInStoreAndInventoryIndex() {
        val rootDir = Files.createTempDirectory("inv-snap-edited-nc").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "1a")
            val itemId = UUID.randomUUID().toString()
            val oldAssetId = UUID.randomUUID().toString()
            val newAssetId = UUID.randomUUID().toString()

            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = itemId,
                        assetId = oldAssetId,
                        title = "Guild Charter v1",
                        folderPath = "Notecards / Guild",
                        lastReadAtMs = 1_000L,
                    ),
                ),
            )
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = itemId,
                        assetId = newAssetId,
                        title = "Guild Charter v2",
                        folderPath = "",
                        lastReadAtMs = 2_000L,
                    ),
                ),
            )

            val storedEntries = store.loadCachedNotecards(scope)
            assertEquals(1, storedEntries.size)
            assertEquals(newAssetId, storedEntries.first().assetId)
            assertEquals(itemId, storedEntries.first().itemId)
            assertEquals("Notecards / Guild", storedEntries.first().folderPath)

            // Even if a stale index entry with the old assetId and same itemId is present alongside
            // a snapshot containing the new assetId, buildInventoryIndex must emit only one entry.
            val rootId = "root-id"
            val ncFolderId = "nc-folder"
            val snapshot = OfflineInventorySnapshot(
                savedAtMs = 3_000L,
                rootId = rootId,
                folders = listOf(
                    OfflineInventoryFolder(rootId, null, "My Inventory", 8),
                    OfflineInventoryFolder(ncFolderId, rootId, "Notecards", 7),
                ),
                items = listOf(
                    OfflineInventoryItem(
                        id = itemId,
                        parentId = ncFolderId,
                        name = "Guild Charter v2",
                        assetType = 7,
                        assetId = newAssetId,
                    ),
                ),
            )
            val staleCachedList = listOf(
                CachedNotecardIndexEntry(
                    itemId = itemId,
                    assetId = oldAssetId,
                    title = "Guild Charter v1",
                    folderPath = "Notecards",
                    lastReadAtMs = 1_000L,
                ),
            )

            val index = OfflineCompanionHubLogic.buildInventoryIndex(
                snapshot = snapshot,
                cachedNotecards = staleCachedList,
                hasCachedAssetBytes = { it == oldAssetId || it == newAssetId },
            )
            assertEquals(1, index.allEntries.size)
            assertEquals(itemId, index.allEntries.first().item.id)
            assertEquals(newAssetId, index.allEntries.first().item.assetId)
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun slurlToOfflineLandmarkItemPreservesHypergridHostAndResolvesGridKey() {
        val destination = SlurlDestination(
            region = "Plaza Central",
            x = 128,
            y = 64,
            z = 25,
            gridHost = "  hg.osgrid.org:80  ",
        )
        val landmark = OfflineCompanionHubLogic.slurlToOfflineLandmarkItem(destination)
        assertNotNull(landmark)
        assertEquals("hop://hg.osgrid.org:80/Plaza%20Central/128/64/25", landmark!!.slurl)
        assertEquals("hg.osgrid.org:80", landmark.destination.gridHost)

        val resolvedBuiltIn = SlurlParser.resolveGridKey(landmark.destination.gridHost, emptyList())
        assertEquals("osgrid", resolvedBuiltIn)

        val customDest = SlurlDestination(
            region = "Welcome Hub",
            x = 128,
            y = 128,
            z = 25,
            gridHost = "hg.other-grid.example:8002",
        )
        val customLandmark = OfflineCompanionHubLogic.slurlToOfflineLandmarkItem(customDest)
        assertNotNull(customLandmark)
        assertEquals("hop://hg.other-grid.example:8002/Welcome%20Hub/128/128/25", customLandmark!!.slurl)
        assertEquals("hg.other-grid.example:8002", customLandmark.destination.gridHost)

        val customGrid = Grid(
            key = "custom_other",
            label = "Other Grid",
            loginUrl = "http://hg.other-grid.example:8002/",
        )
        val resolvedCustomKey = SlurlParser.resolveGridKey(customLandmark.destination.gridHost, listOf(customGrid))
        assertEquals("custom_other", resolvedCustomKey)
    }

    @Test
    fun saveSnapshotMergesUnloadedFoldersReplacesLoadedFoldersAndDropsDeletedFolders() {
        val rootDir = Files.createTempDirectory("inv-snap-merge").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "2b")

            val rootId = UUID.randomUUID()
            val loadedFolderId = UUID.randomUUID()
            val unloadedFolderId = UUID.randomUUID()
            val emptiedFolderId = UUID.randomUUID()
            val deletedFolderId = UUID.randomUUID()

            val oldLoadedItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = loadedFolderId,
                name = "Old Loaded Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val cachedUnloadedItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = unloadedFolderId,
                name = "Cached Unloaded Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val oldEmptiedItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = emptiedFolderId,
                name = "Deleted From Loaded Folder",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val deletedFolderItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = deletedFolderId,
                name = "From Deleted Folder",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )

            val initialState = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    loadedFolderId to InventoryFolder(loadedFolderId, rootId, "Loaded", -1, 1),
                    unloadedFolderId to InventoryFolder(unloadedFolderId, rootId, "Unloaded", -1, 1),
                    emptiedFolderId to InventoryFolder(emptiedFolderId, rootId, "Emptied", -1, 1),
                    deletedFolderId to InventoryFolder(deletedFolderId, rootId, "Deleted", -1, 1),
                ),
                items = mapOf(
                    loadedFolderId to listOf(oldLoadedItem),
                    unloadedFolderId to listOf(cachedUnloadedItem),
                    emptiedFolderId to listOf(oldEmptiedItem),
                    deletedFolderId to listOf(deletedFolderItem),
                ),
                loaded = setOf(rootId, loadedFolderId, unloadedFolderId, emptiedFolderId, deletedFolderId),
            )
            assertTrue(store.saveSnapshot(scope, initialState, savedAtMs = 1_000L))

            // Later partial login: deletedFolderId is gone; only loadedFolderId and emptiedFolderId are loaded;
            // unloadedFolderId is present in folders but omitted from loaded and items.
            val newLoadedItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = loadedFolderId,
                name = "Fresh Loaded Note",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = UUID.randomUUID(),
            )
            val partialLoginState = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    loadedFolderId to InventoryFolder(loadedFolderId, rootId, "Loaded", -1, 1),
                    unloadedFolderId to InventoryFolder(unloadedFolderId, rootId, "Unloaded", -1, 1),
                    emptiedFolderId to InventoryFolder(emptiedFolderId, rootId, "Emptied", -1, 1),
                ),
                items = mapOf(
                    loadedFolderId to listOf(newLoadedItem),
                ),
                loaded = setOf(rootId, loadedFolderId, emptiedFolderId),
            )
            assertTrue(store.saveSnapshot(scope, partialLoginState, savedAtMs = 2_000L))

            val merged = store.loadSnapshot(scope)
            assertNotNull(merged)
            val mergedIds = merged!!.items.map { it.id }.toSet()
            assertTrue(newLoadedItem.id.toString() in mergedIds)
            assertTrue(cachedUnloadedItem.id.toString() in mergedIds)
            assertFalse(oldLoadedItem.id.toString() in mergedIds)
            assertFalse(oldEmptiedItem.id.toString() in mergedIds)
            assertFalse(deletedFolderItem.id.toString() in mergedIds)
            assertEquals(2, merged.items.size)
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun saveSnapshotTrimsDeepestFoldersWhenFolderMetadataExceedsPerAccountQuota() {
        val rootDir = Files.createTempDirectory("inv-snap-large-folders").toFile()
        try {
            val store = OfflineInventorySnapshotStore(
                rootDir = rootDir,
                maxBytesPerAccount = 64L * 1024L,
                maxTotalBytes = 256L * 1024L,
            )
            val scope = canonicalScope("agni", "3c")
            val rootId = UUID.randomUUID()
            val shallowId = UUID.randomUUID()
            val folders = LinkedHashMap<UUID, InventoryFolder>()
            folders[rootId] = InventoryFolder(rootId, null, "My Inventory", 8, 1)
            folders[shallowId] = InventoryFolder(shallowId, rootId, "Top Shallow Folder", -1, 1)

            // Create enough deep leaf folders to easily exceed 64 KiB of folder JSON alone.
            var parentId = shallowId
            for (depth in 1..4) {
                val branchId = UUID.randomUUID()
                folders[branchId] = InventoryFolder(branchId, parentId, "Branch Level $depth", -1, 1)
                parentId = branchId
            }
            for (i in 0 until 700) {
                val leafId = UUID.randomUUID()
                folders[leafId] = InventoryFolder(
                    id = leafId,
                    parentId = parentId,
                    name = "Deep Leaf Folder Number $i With Long Metadata Payload",
                    typeDefault = -1,
                    version = 1,
                )
            }

            val largeTreeState = InventoryState(
                rootId = rootId,
                folders = folders,
                items = emptyMap(),
                loaded = setOf(rootId),
            )
            assertTrue(store.saveSnapshot(scope, largeTreeState, savedAtMs = 5_000L))

            val loaded = store.loadSnapshot(scope)
            assertNotNull(loaded)
            assertTrue(loaded!!.truncated)
            assertTrue(loaded.folders.size < folders.size)
            val keptIds = loaded.folders.map { it.id }.toSet()
            assertTrue(rootId.toString() in keptIds)
            assertTrue(shallowId.toString() in keptIds)
            // Every kept non-root folder must still have its parent in the kept set.
            for (folder in loaded.folders) {
                if (folder.id != rootId.toString() && folder.parentId != null) {
                    assertTrue(folder.parentId in keptIds)
                }
            }
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun staleWriteEpochsCapturedBeforeClearNeverRecreateDeletedDirectories() {
        val rootDir = Files.createTempDirectory("inv-snap-epoch").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val agniScope = canonicalScope("agni", "4d")
            val osgridScope = canonicalScope("osgrid", "5e")
            val state = sampleInventoryState(2)
            val notecard = CachedNotecardIndexEntry(
                itemId = UUID.randomUUID().toString(),
                assetId = UUID.randomUUID().toString(),
                title = "Stale Note",
                folderPath = "Notecards",
                lastReadAtMs = 1_000L,
            )

            // 1. clearAccount invalidates captured epoch
            val accountEpoch = store.currentWriteEpoch(agniScope)
            val clearedLatch = CountDownLatch(1)
            val writeResult = AtomicBoolean(true)
            val future = executor.submit {
                assertTrue(clearedLatch.await(5, TimeUnit.SECONDS))
                val snapWrote = store.saveSnapshot(agniScope, state, expectedEpoch = accountEpoch)
                val ncWrote = store.recordCachedNotecard(agniScope, notecard, expectedEpoch = accountEpoch)
                writeResult.set(snapWrote || ncWrote)
            }
            store.clearAccount(agniScope)
            clearedLatch.countDown()
            future.get(5, TimeUnit.SECONDS)
            assertFalse(writeResult.get())
            assertFalse(store.hasOfflineData(agniScope))

            // 2. clearGrid invalidates captured epoch for accounts on that grid
            val gridEpoch = store.currentWriteEpoch(agniScope)
            store.clearGrid("agni")
            assertFalse(store.saveSnapshot(agniScope, state, expectedEpoch = gridEpoch))
            assertFalse(store.recordCachedNotecard(agniScope, notecard, expectedEpoch = gridEpoch))
            assertFalse(store.hasOfflineData(agniScope))

            // 3. clearAllGrids invalidates captured epoch across all grids
            val globalEpoch = store.currentWriteEpoch(osgridScope)
            store.clearAllGrids()
            assertFalse(store.saveSnapshot(osgridScope, state, expectedEpoch = globalEpoch))
            assertFalse(store.recordCachedNotecard(osgridScope, notecard, expectedEpoch = globalEpoch))
            assertFalse(store.hasOfflineData(osgridScope))

            // 4. Fresh epoch captured after clear succeeds normally
            val freshEpoch = store.currentWriteEpoch(osgridScope)
            assertTrue(store.saveSnapshot(osgridScope, state, expectedEpoch = freshEpoch))
            assertTrue(store.hasOfflineData(osgridScope))
        } finally {
            executor.shutdownNow()
            val _ = rootDir.deleteRecursively()
        }
    }

    @Test
    fun wireFormatOmitsDefaultsIgnoresUnknownKeysAndFailsClosedOnWrongTypes() {
        val rootDir = Files.createTempDirectory("inv-snap-wire").toFile()
        try {
            val store = OfflineInventorySnapshotStore(rootDir)
            val scope = canonicalScope("agni", "7f")
            val rootId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val state = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "Root", -1, 1),
                ),
                items = mapOf(
                    rootId to listOf(
                        InventoryItem(
                            id = itemId,
                            parentId = rootId,
                            name = "Plain Item",
                            assetType = 7,
                            invType = 0,
                            description = "",
                            assetId = null,
                            creationDate = 0,
                        ),
                    ),
                ),
                loaded = setOf(rootId),
            )
            assertTrue(store.saveSnapshot(scope, state, savedAtMs = 42_000L))
            val snapFile = rootDir.walkTopDown().first { it.name == "snapshot.json" }
            val snapObj = Json.parseToJsonElement(snapFile.readText(Charsets.UTF_8)).jsonObject
            // encodeDefaults = false: default version/truncated/folder/item fields are omitted.
            assertFalse("version" in snapObj)
            assertFalse("truncated" in snapObj)
            val folderObj = snapObj["folders"]!!.jsonArray.single().jsonObject
            assertFalse("parentId" in folderObj)
            assertFalse("typeDefault" in folderObj)
            val itemObj = snapObj["items"]!!.jsonArray.single().jsonObject
            assertFalse("invType" in itemObj)
            assertFalse("description" in itemObj)
            assertFalse("assetId" in itemObj)
            assertFalse("creationDate" in itemObj)

            // Unknown keys are ignored during decoding.
            snapFile.writeText(
                """{"savedAtMs":42000,"extraField":"ignored","folders":[{"id":"$rootId","name":"Root","unknown":123}]}""",
                Charsets.UTF_8,
            )
            val decodedWithUnknown = store.loadSnapshot(scope)
            assertNotNull(decodedWithUnknown)
            assertEquals(42_000L, decodedWithUnknown!!.savedAtMs)
            assertEquals(1, decodedWithUnknown.folders.size)

            // Wrong primitive types fail closed.
            snapFile.writeText("""{"savedAtMs":"not-a-long"}""", Charsets.UTF_8)
            assertNull(store.loadSnapshot(scope))

            // Notecard index omits default version/itemId/folderPath and fails closed on wrong types.
            assertTrue(
                store.recordCachedNotecard(
                    scope,
                    CachedNotecardIndexEntry(
                        itemId = null,
                        assetId = "asset-1",
                        title = "Note",
                        folderPath = "",
                        lastReadAtMs = 99_000L,
                    ),
                ),
            )
            val ncFile = rootDir.walkTopDown().first { it.name == "notecards.json" }
            val ncObj = Json.parseToJsonElement(ncFile.readText(Charsets.UTF_8)).jsonObject
            assertFalse("version" in ncObj)
            val entryObj = ncObj["entries"]!!.jsonArray.single().jsonObject
            assertFalse("itemId" in entryObj)
            assertFalse("folderPath" in entryObj)

            ncFile.writeText("""{"updatedAtMs":99000,"entries":[{"assetId":123,"title":"Note","lastReadAtMs":99000}]}""", Charsets.UTF_8)
            assertTrue(store.loadCachedNotecards(scope).isEmpty())
        } finally {
            val _ = rootDir.deleteRecursively()
        }
    }
}
