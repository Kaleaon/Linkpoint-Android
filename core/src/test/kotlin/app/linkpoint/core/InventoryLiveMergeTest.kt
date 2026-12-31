package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class InventoryLiveMergeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    private fun makeItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID,
        name: String,
        crc32: Long = 0L,
        assetId: UUID? = UUID.randomUUID(),
        lastOwnerId: UUID = Messages.NULL_UUID,
        thumbnailId: UUID? = null,
        ownerMask: Long = InventoryItem.PERM_ALL,
        baseMask: Long = InventoryItem.PERM_ALL,
        nextOwnerMask: Long = InventoryItem.PERM_ALL,
    ) = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = 6,
        invType = 6,
        description = "",
        assetId = assetId,
        lastOwnerId = lastOwnerId,
        baseMask = baseMask,
        ownerMask = ownerMask,
        nextOwnerMask = nextOwnerMask,
        crc32 = crc32,
        thumbnailId = thumbnailId,
    )

    @Test
    fun crossFolderMovesAndCaseInsensitiveSortAndDeliveryEvent() = runBlocking {
        val scope = liveIoTestScope()
        val session = ViewerSession(noopHttp(), scope)
        try {
            val folderA = UUID.randomUUID()
            val folderB = UUID.randomUUID()
            val folderC = UUID.randomUUID()
            val movedItemId = UUID.randomUUID()

            val deliveries = CopyOnWriteArrayList<InventoryDeliveryEvent>()
            val collectorJob = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                session.inventoryDeliveries.collect { deliveries += it }
            }

            session.mergeLiveInventoryUpdate(
                folders = listOf(
                    InventoryFolder(folderA, Messages.NULL_UUID, "Folder A", -1, 1),
                    InventoryFolder(folderB, Messages.NULL_UUID, "Folder B", -1, 1),
                    InventoryFolder(folderC, Messages.NULL_UUID, "Folder C", -1, 1),
                ),
                items = listOf(
                    makeItem(parentId = folderA, name = "zeta", crc32 = 101L),
                    makeItem(id = movedItemId, parentId = folderA, name = "middle", crc32 = 102L),
                    makeItem(parentId = folderA, name = "Alpha", crc32 = 103L),
                    makeItem(parentId = folderB, name = "delta", crc32 = 201L),
                    makeItem(parentId = folderB, name = "Beta", crc32 = 202L),
                ),
            )

            assertEquals(
                listOf("Alpha", "middle", "zeta"),
                session.inventory.value.items[folderA].orEmpty().map { it.name },
            )
            assertEquals(
                listOf("Beta", "delta"),
                session.inventory.value.items[folderB].orEmpty().map { it.name },
            )

            // Move movedItemId from folderA -> folderB with crc32 = 0L to verify fallback computation.
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(id = movedItemId, parentId = folderB, name = "Charlie", crc32 = 0L),
                ),
            )

            assertEquals(
                listOf("Alpha", "zeta"),
                session.inventory.value.items[folderA].orEmpty().map { it.name },
            )
            val folderBItems = session.inventory.value.items[folderB].orEmpty()
            assertEquals(listOf("Beta", "Charlie", "delta"), folderBItems.map { it.name })
            val movedInB = folderBItems.single { it.id == movedItemId }
            assertEquals(folderB, movedInB.parentId)
            assertNotEquals(0L, movedInB.crc32)

            // Second move: folderB -> folderC verifies itemParentIndex tracked the first move.
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(id = movedItemId, parentId = folderC, name = "Echo", crc32 = 303L),
                ),
            )

            assertFalse(session.inventory.value.items[folderB].orEmpty().any { it.id == movedItemId })
            assertEquals(
                listOf("Beta", "delta"),
                session.inventory.value.items[folderB].orEmpty().map { it.name },
            )
            val folderCItems = session.inventory.value.items[folderC].orEmpty()
            assertEquals(listOf("Echo"), folderCItems.map { it.name })
            assertEquals(303L, folderCItems.single().crc32)

            collectorJob.cancel()
            assertEquals(3, deliveries.size)
            assertTrue(folderB in deliveries[1].folderIds)
            assertTrue(folderC in deliveries[2].folderIds)
            assertEquals(1, deliveries[2].items.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun duplicateReplacementAndMultiHopWithinSingleBatch() {
        val scope = liveIoTestScope()
        val session = ViewerSession(noopHttp(), scope)
        try {
            val folderA = UUID.randomUUID()
            val folderB = UUID.randomUUID()
            val folderC = UUID.randomUUID()
            val itemReplace = UUID.randomUUID()
            val itemHop = UUID.randomUUID()

            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(id = itemReplace, parentId = folderA, name = "Original", crc32 = 1L),
                    makeItem(id = itemHop, parentId = folderA, name = "Hopper", crc32 = 2L),
                    makeItem(parentId = folderA, name = "banana", crc32 = 3L),
                ),
            )

            // Single batch:
            // - replaces itemReplace twice in folderA
            // - moves itemHop folderA -> folderB -> folderC
            // - adds mixed-case items to folderB
            // - includes null-UUID records that must be ignored
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(id = Messages.NULL_UUID, parentId = folderA, name = "IgnoredNullId", crc32 = 1L),
                    makeItem(id = UUID.randomUUID(), parentId = Messages.NULL_UUID, name = "IgnoredNullParent", crc32 = 1L),
                    makeItem(id = itemReplace, parentId = folderA, name = "Intermediate", crc32 = 10L),
                    makeItem(id = itemReplace, parentId = folderA, name = "Apricot", crc32 = 20L),
                    makeItem(id = itemHop, parentId = folderB, name = "HopMid", crc32 = 30L),
                    makeItem(id = itemHop, parentId = folderC, name = "HopEnd", crc32 = 40L),
                    makeItem(parentId = folderB, name = "zebra", crc32 = 50L),
                    makeItem(parentId = folderB, name = "Apple", crc32 = 51L),
                    makeItem(parentId = folderB, name = "cherry", crc32 = 52L),
                ),
            )

            val itemsA = session.inventory.value.items[folderA].orEmpty()
            val itemsB = session.inventory.value.items[folderB].orEmpty()
            val itemsC = session.inventory.value.items[folderC].orEmpty()

            assertEquals(listOf("Apricot", "banana"), itemsA.map { it.name })
            assertEquals(20L, itemsA.single { it.id == itemReplace }.crc32)
            assertEquals(listOf("Apple", "cherry", "zebra"), itemsB.map { it.name })
            assertFalse(itemsB.any { it.id == itemHop })
            assertEquals(listOf("HopEnd"), itemsC.map { it.name })
            assertEquals(40L, itemsC.single().crc32)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun bulkUpdateInventory100ItemBatchAgainst20kInventoryIsAccurateAndTouchesOnlyAffectedFolders() {
        val scope = liveIoTestScope()
        val session = ViewerSession(noopHttp(), scope)
        try {
            val folderCount = 200
            val itemsPerFolder = 100 // 20,000 total items
            val folderIds = List(folderCount) { UUID.randomUUID() }
            val initialItems = ArrayList<InventoryItem>(folderCount * itemsPerFolder)
            for (fIdx in 0 until folderCount) {
                val fid = folderIds[fIdx]
                for (iIdx in 0 until itemsPerFolder) {
                    initialItems.add(
                        makeItem(
                            parentId = fid,
                            name = "Item_${fIdx}_${iIdx.toString().padStart(3, '0')}",
                            crc32 = (fIdx * 1000L + iIdx + 1L),
                        ),
                    )
                }
            }
            session.mergeLiveInventoryUpdate(folders = emptyList(), items = initialItems)
            assertEquals(folderCount * itemsPerFolder, session.inventory.value.items.values.sumOf { it.size })

            // Prepare a 100-item BulkUpdateInventory batch: 30 cross-folder moves into 3 target folders,
            // 30 same-folder updates in 3 folders, and 40 new items delivered into 2 folders.
            fun buildBatch(round: Int): List<InventoryItem> {
                val batch = ArrayList<InventoryItem>(100)
                val targetMoveFolders = listOf(
                    folderIds[(round + 1) % folderCount],
                    folderIds[(round + 2) % folderCount],
                    folderIds[(round + 3) % folderCount],
                )
                for (i in 0 until 30) {
                    val srcItem = initialItems[i * itemsPerFolder + (round % 10)]
                    val dstFolder = targetMoveFolders[i % targetMoveFolders.size]
                    batch.add(srcItem.copy(parentId = dstFolder, name = "moved_${round}_$i", crc32 = 9000L + i))
                }
                for (i in 0 until 30) {
                    val srcItem = initialItems[(30 + (i % 3)) * itemsPerFolder + (i / 3)]
                    batch.add(srcItem.copy(name = "updated_${round}_$i", crc32 = 8000L + i))
                }
                val deliveryFolderA = folderIds[(60 + round) % folderCount]
                val deliveryFolderB = folderIds[(61 + round) % folderCount]
                for (i in 0 until 40) {
                    val dstFolder = if (i < 20) deliveryFolderA else deliveryFolderB
                    batch.add(makeItem(parentId = dstFolder, name = "new_${round}_$i", crc32 = 7000L + i))
                }
                return batch
            }

            // 75 successive 100-item batches (the former warmup + timed rounds, now
            // untimed). The last batch must leave every untouched folder's item list
            // instance-identical: only the move source/destination, same-folder update,
            // and delivery folders are copied and re-sorted, never the other ~190 folders
            // holding ~19k items. That bounded-work property is what the former median
            // nanoTime sample approximated, and it is exact on every runner.
            for (r in 0 until 74) {
                session.mergeLiveInventoryUpdate(folders = emptyList(), items = buildBatch(r))
            }
            val listsBeforeLastBatch = session.inventory.value.items.toMap()
            session.mergeLiveInventoryUpdate(folders = emptyList(), items = buildBatch(74))
            val listsAfterLastBatch = session.inventory.value.items
            val untouchedFolders = folderIds.count { fid ->
                listsAfterLastBatch[fid] === listsBeforeLastBatch[fid]
            }
            assertTrue(
                "100-item batch must not copy/re-sort untouched folders: " +
                    "$untouchedFolders of $folderCount folder lists untouched",
                untouchedFolders >= folderCount - 12,
            )

            // Each batch adds exactly 40 new items; moves and updates are net-zero.
            assertEquals(
                folderCount * itemsPerFolder + 75 * 40,
                session.inventory.value.items.values.sumOf { it.size },
            )

            // Verify every folder remains case-insensitively sorted and has no duplicate item IDs.
            for ((_, list) in session.inventory.value.items) {
                val names = list.map { it.name.lowercase() }
                assertEquals(names.sorted(), names)
                assertEquals(list.size, list.map { it.id }.toSet().size)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mergeLiveInventoryUpdatePreservesFolderAndItemMetadataAndComputesCrc32WithRestoredLastOwner() {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(noopHttp(), scope)
        try {
            val rootId = UUID.randomUUID()
            val folderA = UUID.randomUUID()
            val folderB = UUID.randomUUID()
            val folderThumbA = UUID.randomUUID()
            val folderThumbNew = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val assetId = UUID.randomUUID()
            val itemThumb = UUID.randomUUID()
            val itemThumbNew = UUID.randomUUID()
            val lastOwner = UUID.randomUUID()
            val newLastOwner = UUID.randomUUID()

            val seededItem = makeItem(
                id = itemId,
                parentId = folderA,
                name = "Synced Jacket",
                assetId = assetId,
                lastOwnerId = lastOwner,
                thumbnailId = itemThumb,
            ).withRecomputedCrc32()

            session.mergeLiveInventoryUpdate(
                folders = listOf(
                    InventoryFolder(folderA, rootId, "Outfits", 47, 1, thumbnailId = folderThumbA),
                    InventoryFolder(folderB, rootId, "Archive", -1, 1),
                ),
                items = listOf(seededItem),
            )

            // 1. Live UDP update with omitted folder thumbnailId, omitted item thumbnailId/lastOwnerId,
            //    and crc32 == 0L must preserve cached metadata and compute crc32 with preserved lastOwnerId.
            val udpSameFolderItem = makeItem(
                id = itemId,
                parentId = folderA,
                name = "Synced Jacket Renamed",
                assetId = assetId,
                lastOwnerId = Messages.NULL_UUID,
                thumbnailId = null,
                crc32 = 0L,
            )
            session.mergeLiveInventoryUpdate(
                folders = listOf(
                    InventoryFolder(folderA, rootId, "Outfits", 47, 2, thumbnailId = null),
                ),
                items = listOf(udpSameFolderItem),
            )

            assertEquals(folderThumbA, session.inventory.value.folders[folderA]?.thumbnailId)
            val afterSameFolder = session.inventory.value.items[folderA].orEmpty().single { it.id == itemId }
            assertEquals(itemThumb, afterSameFolder.thumbnailId)
            assertEquals(lastOwner, afterSameFolder.lastOwnerId)
            assertEquals(
                udpSameFolderItem.copy(lastOwnerId = lastOwner, thumbnailId = itemThumb).computeCrc32(),
                afterSameFolder.crc32,
            )
            assertNotEquals(udpSameFolderItem.computeCrc32(), afterSameFolder.crc32)

            // 2. Cross-folder UDP move with omitted metadata and crc32 == 0L preserves metadata across folders.
            val udpMovedItem = makeItem(
                id = itemId,
                parentId = folderB,
                name = "Moved Jacket",
                assetId = assetId,
                lastOwnerId = Messages.NULL_UUID,
                thumbnailId = null,
                crc32 = 0L,
            )
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(udpMovedItem),
            )

            assertTrue(session.inventory.value.items[folderA].orEmpty().isEmpty())
            val afterMove = session.inventory.value.items[folderB].orEmpty().single { it.id == itemId }
            assertEquals(itemThumb, afterMove.thumbnailId)
            assertEquals(lastOwner, afterMove.lastOwnerId)
            assertEquals(
                udpMovedItem.copy(lastOwnerId = lastOwner, thumbnailId = itemThumb).computeCrc32(),
                afterMove.crc32,
            )

            // 3. Explicit non-null thumbnailId and non-null-UUID lastOwnerId must not be overwritten by stale cache.
            session.mergeLiveInventoryUpdate(
                folders = listOf(
                    InventoryFolder(folderA, rootId, "Outfits", 47, 3, thumbnailId = folderThumbNew),
                ),
                items = listOf(
                    makeItem(
                        id = itemId,
                        parentId = folderB,
                        name = "Updated Metadata Jacket",
                        assetId = assetId,
                        lastOwnerId = newLastOwner,
                        thumbnailId = itemThumbNew,
                        crc32 = 0L,
                    ),
                ),
            )

            assertEquals(folderThumbNew, session.inventory.value.folders[folderA]?.thumbnailId)
            val afterExplicitUpdate = session.inventory.value.items[folderB].orEmpty().single { it.id == itemId }
            assertEquals(itemThumbNew, afterExplicitUpdate.thumbnailId)
            assertEquals(newLastOwner, afterExplicitUpdate.lastOwnerId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mergeLiveInventoryUpdateDeduplicatesInPlaceWhenItemParentIndexIsMissingOrStale() {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(noopHttp(), scope)
        try {
            val folderA = UUID.randomUUID()
            val staleFolder = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val assetId = UUID.randomUUID()
            val thumbId = UUID.randomUUID()
            val lastOwnerId = UUID.randomUUID()

            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(
                        id = itemId,
                        parentId = folderA,
                        name = "Existing Item",
                        assetId = assetId,
                        lastOwnerId = lastOwnerId,
                        thumbnailId = thumbId,
                    ).withRecomputedCrc32(),
                ),
            )

            // Simulate missing itemParentIndex entry while item is still in st.items[folderA].
            val _ = session.itemParentIndex.remove(itemId)
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(
                        id = itemId,
                        parentId = folderA,
                        name = "Updated Without Index",
                        assetId = assetId,
                        lastOwnerId = Messages.NULL_UUID,
                        thumbnailId = null,
                        crc32 = 0L,
                    ),
                ),
            )

            val afterMissingIndex = session.inventory.value.items[folderA].orEmpty()
            assertEquals(1, afterMissingIndex.size)
            assertEquals("Updated Without Index", afterMissingIndex.single().name)
            assertEquals(thumbId, afterMissingIndex.single().thumbnailId)
            assertEquals(lastOwnerId, afterMissingIndex.single().lastOwnerId)

            // Simulate stale itemParentIndex pointing at a different folder while item is in st.items[folderA].
            session.itemParentIndex[itemId] = staleFolder
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(
                        id = itemId,
                        parentId = folderA,
                        name = "Updated With Stale Index",
                        assetId = assetId,
                        lastOwnerId = Messages.NULL_UUID,
                        thumbnailId = null,
                        crc32 = 0L,
                    ),
                ),
            )

            val afterStaleIndex = session.inventory.value.items[folderA].orEmpty()
            assertEquals(1, afterStaleIndex.size)
            assertEquals("Updated With Stale Index", afterStaleIndex.single().name)
            assertEquals(thumbId, afterStaleIndex.single().thumbnailId)
            assertEquals(lastOwnerId, afterStaleIndex.single().lastOwnerId)
            assertEquals(folderA, session.itemParentIndex[itemId])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateInventoryItemPropertiesAfterLiveUdpUpdateKeepsMatchingCrc32(): Unit = runBlocking {
        val folderId = UUID(0, 9101)
        val itemId = UUID(0, 9102)
        val assetId = UUID(0, 9103)
        val lastOwnerId = UUID(0, 9104)
        val thumbId = UUID(0, 9105)

        val grid = MockGrid().apply {
            extraSkeletonFolders += MockGrid.MockInventoryFolderSpec(folderId, MockGrid.INV_ROOT, "PropsFolder")
        }
        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "udp-crc-props"),
                )
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.capabilities.awaitState(timeoutMs = 5_000L, what = "session capabilities") {
                    "FetchInventoryDescendents2" in it
                }

                val initialItem = makeItem(
                    id = itemId,
                    parentId = folderId,
                    name = "Jacket",
                    assetId = assetId,
                    lastOwnerId = lastOwnerId,
                    thumbnailId = thumbId,
                ).withRecomputedCrc32()
                val expectedCrcBeforeUdp = initialItem.crc32

                session.applyFetchedInventoryBatchForTest(
                    folderUpdates = emptyList(),
                    newItems = mapOf(folderId to listOf(initialItem)),
                )

                // Simulate a live UDP update that omits thumbnailId and lastOwnerId.
                session.mergeLiveInventoryUpdate(
                    folders = emptyList(),
                    items = listOf(
                        makeItem(
                            id = itemId,
                            parentId = folderId,
                            name = "Jacket",
                            assetId = assetId,
                            lastOwnerId = Messages.NULL_UUID,
                            thumbnailId = null,
                            crc32 = 0L,
                        ),
                    ),
                )

                // Editing a non-ownership field (description) must recompute the exact same CRC32.
                val updated = session.updateInventoryItemPropertiesAsync(
                    itemId = itemId,
                    update = InventoryItemPropertiesUpdate(description = "Fresh description"),
                )
                assertEquals("Fresh description", updated.description)
                assertEquals(lastOwnerId, updated.lastOwnerId)
                assertEquals(thumbId, updated.thumbnailId)
                assertEquals(expectedCrcBeforeUdp, updated.crc32)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun largeFolderBatchReplaceMultiHopDuplicatesAndUntouchedIdentity() {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(noopHttp(), scope)
        try {
            val hotFolder = UUID.randomUUID()
            val sourceOnlyFolder = UUID.randomUUID()
            val midFolder = UUID.randomUUID()
            val targetFolder = UUID.randomUUID()
            val untouchedFolder = UUID.randomUUID()
            val preservedThumb = UUID.randomUUID()
            val preservedLastOwner = UUID.randomUUID()

            val hotItems = (0 until 2_500).map { idx ->
                makeItem(
                    parentId = hotFolder,
                    name = "Hot_${idx.toString().padStart(4, '0')}",
                    lastOwnerId = preservedLastOwner,
                    thumbnailId = preservedThumb,
                    crc32 = 10_000L + idx,
                )
            }
            val sourceOnlyItems = (0 until 100).map { idx ->
                makeItem(
                    parentId = sourceOnlyFolder,
                    name = "Src_${idx.toString().padStart(3, '0')}",
                    crc32 = 20_000L + idx,
                )
            }
            val midItems = (0 until 100).map { idx ->
                makeItem(
                    parentId = midFolder,
                    name = "Mid_${idx.toString().padStart(3, '0')}",
                    lastOwnerId = preservedLastOwner,
                    thumbnailId = preservedThumb,
                    crc32 = 30_000L + idx,
                )
            }
            val targetItems = (0 until 100).map { idx ->
                makeItem(
                    parentId = targetFolder,
                    name = "Tgt_${idx.toString().padStart(3, '0')}",
                    crc32 = 40_000L + idx,
                )
            }
            val untouchedItems = (0 until 500).map { idx ->
                makeItem(
                    parentId = untouchedFolder,
                    name = "Untouched_${idx.toString().padStart(3, '0')}",
                    crc32 = 50_000L + idx,
                )
            }

            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = hotItems + sourceOnlyItems + midItems + targetItems + untouchedItems,
            )

            // No-op batch with only NULL_UUID records must not copy st.items.
            val itemsMapBeforeNoOp = session.inventory.value.items
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = listOf(
                    makeItem(id = Messages.NULL_UUID, parentId = hotFolder, name = "SkipId", crc32 = 1L),
                    makeItem(id = UUID.randomUUID(), parentId = Messages.NULL_UUID, name = "SkipParent", crc32 = 1L),
                ),
            )
            assertTrue("No-op batch must keep st.items reference", session.inventory.value.items === itemsMapBeforeNoOp)

            val untouchedListBefore = session.inventory.value.items[untouchedFolder]
            val replaceIds = hotItems.take(300).map { it.id }.toSet()
            val updatedHotItems = hotItems.subList(300, 600).mapIndexed { idx, item ->
                makeItem(
                    id = item.id,
                    parentId = hotFolder,
                    name = "hot_updated_${idx.toString().padStart(3, '0')}",
                    assetId = item.assetId,
                    lastOwnerId = Messages.NULL_UUID,
                    thumbnailId = null,
                    crc32 = 0L,
                )
            }
            val movedFromSourceOnly = sourceOnlyItems.take(40).mapIndexed { idx, item ->
                item.copy(parentId = targetFolder, name = "moved_src_${idx.toString().padStart(2, '0')}", crc32 = 60_000L + idx)
            }
            val multiHopItem = midItems[0]
            val dupItem = hotItems[600]
            val newHotItems = (0 until 300).map { idx ->
                makeItem(parentId = hotFolder, name = "NewHot_${idx.toString().padStart(3, '0')}", crc32 = 70_000L + idx)
            }

            val batch = buildList {
                add(makeItem(id = Messages.NULL_UUID, parentId = hotFolder, name = "Ignored", crc32 = 1L))
                addAll(updatedHotItems)
                addAll(movedFromSourceOnly)
                // Multi-hop: midFolder -> hotFolder -> targetFolder with omitted metadata
                add(
                    makeItem(
                        id = multiHopItem.id,
                        parentId = hotFolder,
                        name = "HopMid",
                        assetId = multiHopItem.assetId,
                        lastOwnerId = Messages.NULL_UUID,
                        thumbnailId = null,
                        crc32 = 0L,
                    ),
                )
                add(
                    makeItem(
                        id = multiHopItem.id,
                        parentId = targetFolder,
                        name = "HopFinal",
                        assetId = multiHopItem.assetId,
                        lastOwnerId = Messages.NULL_UUID,
                        thumbnailId = null,
                        crc32 = 0L,
                    ),
                )
                // Duplicate updates to same item in one batch
                add(dupItem.copy(name = "DupFirst", crc32 = 80_001L))
                add(dupItem.copy(name = "DupSecond", crc32 = 80_002L))
                addAll(newHotItems)
            }

            val startNs = System.nanoTime()
            session.mergeLiveInventoryUpdate(
                folders = emptyList(),
                items = batch,
                replaceItemIds = replaceIds,
            )
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            println("InventoryLiveMergeTest.largeFolderBatch elapsedMs=$elapsedMs")

            val finalItems = session.inventory.value.items
            assertTrue("Untouched folder list must keep identity", finalItems[untouchedFolder] === untouchedListBefore)

            val hotFinal = finalItems[hotFolder].orEmpty()
            // 2500 - 300 replaced + 300 new = 2500
            assertEquals(2_500, hotFinal.size)
            assertTrue(hotFinal.none { it.id in replaceIds })
            val updatedSample = hotFinal.single { it.id == updatedHotItems[0].id }
            assertEquals(preservedThumb, updatedSample.thumbnailId)
            assertEquals(preservedLastOwner, updatedSample.lastOwnerId)
            assertNotEquals(0L, updatedSample.crc32)
            assertEquals("DupSecond", hotFinal.single { it.id == dupItem.id }.name)
            assertEquals(80_002L, hotFinal.single { it.id == dupItem.id }.crc32)

            val srcFinal = finalItems[sourceOnlyFolder].orEmpty()
            assertEquals(60, srcFinal.size)
            assertEquals(srcFinal.map { it.name.lowercase() }.sorted(), srcFinal.map { it.name.lowercase() })

            assertFalse(finalItems[midFolder].orEmpty().any { it.id == multiHopItem.id })
            assertFalse(hotFinal.any { it.id == multiHopItem.id })
            val hopFinal = finalItems[targetFolder].orEmpty().single { it.id == multiHopItem.id }
            assertEquals("HopFinal", hopFinal.name)
            assertEquals(preservedThumb, hopFinal.thumbnailId)
            assertEquals(preservedLastOwner, hopFinal.lastOwnerId)
            assertNotEquals(0L, hopFinal.crc32)

            for ((_, list) in finalItems) {
                val names = list.map { it.name.lowercase() }
                assertEquals(names.sorted(), names)
                assertEquals(list.size, list.map { it.id }.toSet().size)
            }
        } finally {
            scope.cancel()
        }
    }
}
