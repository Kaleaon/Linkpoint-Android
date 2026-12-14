package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class InventoryBoundedCrawlAndEvictionTest {

    private fun buildConnectedSession(
        sim: FakeSim,
        scope: CoroutineScope,
        rootId: UUID,
        skeleton: List<InventoryFolder>,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        inventoryMaxLoadedItems: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxLoadedItems,
        inventoryMaxLoadedFolders: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxLoadedFolders,
        maxKnownInventoryIds: Int = DeviceTierDefaults.forTier(deviceTier).inventoryMaxKnownIds,
        onFetchBatch: (List<UUID>) -> Map<String, Any?>,
    ): ViewerSession {
        val seedUrl = "http://127.0.0.1/seed"
        val fetchCapUrl = "http://127.0.0.1/cap/FetchInventoryDescendents2"
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == seedUrl) {
                    val caps = mapOf("FetchInventoryDescendents2" to fetchCapUrl)
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }
                if (url == fetchCapUrl) {
                    val req = Llsd.parseXml(body) as? Map<*, *>
                    val reqFolders = (req?.get("folders") as? List<*>)
                        .orEmpty()
                        .mapNotNull { entry ->
                            val m = entry as? Map<*, *> ?: return@mapNotNull null
                            when (val raw = m["folder_id"]) {
                                is UUID -> raw
                                is String -> runCatching { UUID.fromString(raw) }.getOrNull()
                                else -> null
                            }
                        }
                    val resp = onFetchBatch(reqFolders)
                    return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val login = LoginResult(
            agentId = sim.agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = "",
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = sim.socket.localPort,
            seedCapability = seedUrl,
            firstName = "Bounded",
            lastName = "Tester",
            regionX = 256000,
            regionY = 256256,
            message = "",
            buddies = emptyList(),
            inventoryRootId = rootId.toString(),
            inventorySkeleton = skeleton,
            mfaHash = null,
            raw = emptyMap(),
        )
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            deviceTier = deviceTier,
            inventoryMaxLoadedItems = inventoryMaxLoadedItems,
            inventoryMaxLoadedFolders = inventoryMaxLoadedFolders,
            maxKnownInventoryIds = maxKnownInventoryIds,
        )
        runBlocking {
            session.connect(login)
            val _ = session.capabilities.awaitState(timeoutMs = 5_000L, what = "FetchInventoryDescendents2 cap") {
                "FetchInventoryDescendents2" in it
            }
        }
        return session
    }

    private fun llsdFolderRecord(
        folderId: UUID,
        items: List<Map<String, Any?>> = emptyList(),
        children: List<InventoryFolder> = emptyList(),
    ): Map<String, Any?> {
        val categories = children.map { child ->
            mapOf(
                "category_id" to child.id,
                "parent_id" to folderId,
                "name" to child.name,
                "type_default" to child.typeDefault,
                "version" to child.version,
                "descendents" to -1,
            )
        }
        return mapOf(
            "folder_id" to folderId,
            "version" to 1,
            "descendents" to (categories.size + items.size),
            "categories" to categories,
            "items" to items,
        )
    }

    private fun llsdItemRecord(
        id: UUID,
        parentId: UUID,
        name: String,
        assetType: Int = 6,
        invType: Int = 6,
        assetId: UUID = UUID.randomUUID(),
        flags: Int = 0,
    ): Map<String, Any?> = mapOf(
        "item_id" to id,
        "parent_id" to parentId,
        "name" to name,
        "type" to assetType,
        "inv_type" to invType,
        "desc" to "",
        "asset_id" to assetId,
        "flags" to flags,
    )

    private fun isItemByIdInitialized(state: InventoryState): Boolean {
        val delegateField = InventoryState::class.java.getDeclaredField("itemById\$delegate")
        delegateField.isAccessible = true
        val lazy = delegateField.get(state) as Lazy<*>
        return lazy.isInitialized()
    }

    @Suppress("UNCHECKED_CAST")
    private fun itemParentIndexOf(session: ViewerSession): HashMap<UUID, UUID> {
        val field = ViewerSession::class.java.getDeclaredField("itemParentIndex")
        field.isAccessible = true
        return field.get(session) as HashMap<UUID, UUID>
    }

    @Suppress("UNCHECKED_CAST")
    private fun knownInventoryIdsOf(session: ViewerSession): LinkedHashSet<UUID> {
        val field = ViewerSession::class.java.getDeclaredField("knownInventoryIds")
        field.isAccessible = true
        return field.get(session) as LinkedHashSet<UUID>
    }

    @Test
    fun `CONSTRAINED startInventoryCrawl fetches only essential system folders and loads others on demand`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val receivedId = UUID(0, 50)
        val cofId = UUID(0, 46)
        val favId = UUID(0, 23)
        val landmarksId = UUID(0, 3)
        val trashId = UUID(0, 14)
        val userFolderA = UUID(0, 101)
        val userFolderB = UUID(0, 102)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 50, version = 1),
            InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            InventoryFolder(favId, rootId, "Favorites", typeDefault = 23, version = 1),
            InventoryFolder(landmarksId, rootId, "Landmarks", typeDefault = 3, version = 1),
            InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1),
            InventoryFolder(userFolderA, rootId, "Outfits Archive", typeDefault = -1, version = 1),
            InventoryFolder(userFolderB, rootId, "Textures Archive", typeDefault = -1, version = 1),
        )

        val fetchedIds = CopyOnWriteArrayList<UUID>()

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                ) { requestedIds ->
                    fetchedIds.addAll(requestedIds)
                    mapOf("folders" to requestedIds.map { fid -> llsdFolderRecord(fid) })
                }

                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                val deadline = System.currentTimeMillis() + 5_000L
                while (
                    (session.inventoryCrawlProgress.value.isCrawling || fetchedIds.size < 4) &&
                    System.currentTimeMillis() < deadline
                ) {
                    delay(10)
                }
                delay(50)

                val essentialSet = setOf(receivedId, cofId, favId, landmarksId)
                assertEquals(essentialSet, fetchedIds.toSet())
                assertFalse("Unrelated folder A must not be auto-crawled on CONSTRAINED", userFolderA in session.inventory.value.loaded)
                assertFalse("Unrelated folder B must not be auto-crawled on CONSTRAINED", userFolderB in session.inventory.value.loaded)
                assertFalse("Trash must not be auto-crawled on CONSTRAINED", trashId in session.inventory.value.loaded)

                // Opening an unrelated folder on demand loads it cleanly.
                session.fetchInventoryFolder(userFolderA)
                assertTrue(userFolderA in session.inventory.value.loaded)
                assertFalse(userFolderB in session.inventory.value.loaded)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `startInventoryCrawl stops when tier item ceiling is reached`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val folders = ArrayList<InventoryFolder>()
        folders.add(InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1))
        for (i in 1..20) {
            folders.add(InventoryFolder(UUID(1, i.toLong()), rootId, "Folder_%02d".format(i), typeDefault = -1, version = 1))
        }

        val fetchedCount = AtomicInteger(0)

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // 5 items per folder, ceiling = 20 items -> crawl must stop after ~4 folders instead of all 21.
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = folders,
                    deviceTier = DeviceTier.STANDARD,
                    inventoryMaxLoadedItems = 20,
                    inventoryMaxLoadedFolders = 50,
                ) { requestedIds ->
                    val _ = fetchedCount.addAndGet(requestedIds.size)
                    val records = requestedIds.map { fid ->
                        val items = (1..5).map { idx ->
                            llsdItemRecord(
                                id = UUID(fid.leastSignificantBits, idx.toLong()),
                                parentId = fid,
                                name = "Item_${fid.leastSignificantBits}_$idx",
                            )
                        }
                        llsdFolderRecord(fid, items)
                    }
                    mapOf("folders" to records)
                }

                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                val deadline = System.currentTimeMillis() + 5_000L
                while (
                    (fetchedCount.get() < 4 || session.inventoryCrawlProgress.value.isCrawling) &&
                    System.currentTimeMillis() < deadline
                ) {
                    delay(10)
                }
                delay(50)

                assertFalse(session.inventoryCrawlProgress.value.isCrawling)
                assertTrue("Expected crawl to stop well before all 21 folders, fetched ${fetchedCount.get()}", fetchedCount.get() <= 6)
                assertTrue(
                    "Loaded item count must stay within ceiling (<= 20), was ${session.inventory.value.totalLoadedItemCount()}",
                    session.inventory.value.totalLoadedItemCount() <= 20,
                )
                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `LRU eviction evicts cold non-pinned folders, protects pinned and active path, and re-fetches transparently`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val cofId = UUID(0, 46)
        val receivedId = UUID(0, 50)
        val favId = UUID(0, 23)
        val landmarksId = UUID(0, 3)
        val cold1 = UUID(1, 1)
        val cold2 = UUID(1, 2)
        val activeFolder = UUID(1, 3)
        val cold3 = UUID(1, 4)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            InventoryFolder(receivedId, rootId, "Received Items", typeDefault = 50, version = 1),
            InventoryFolder(favId, rootId, "Favorites", typeDefault = 23, version = 1),
            InventoryFolder(landmarksId, rootId, "Landmarks", typeDefault = 3, version = 1),
            InventoryFolder(cold1, rootId, "Cold 1", typeDefault = -1, version = 1),
            InventoryFolder(cold2, rootId, "Cold 2", typeDefault = -1, version = 1),
            InventoryFolder(activeFolder, rootId, "Active Folder", typeDefault = -1, version = 1),
            InventoryFolder(cold3, rootId, "Cold 3", typeDefault = -1, version = 1),
        )

        val fetchCounts = HashMap<UUID, AtomicInteger>()
        skeleton.forEach { fetchCounts[it.id] = AtomicInteger(0) }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // Allow 20 items across at most 6 loaded folders; 4 essential + activeFolder = 5 pinned folders.
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 25,
                    inventoryMaxLoadedFolders = 6,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val _ = fetchCounts[fid]?.incrementAndGet()
                        val items = (1..3).map { idx ->
                            llsdItemRecord(
                                id = UUID(fid.leastSignificantBits + 1000L, idx.toLong()),
                                parentId = fid,
                                name = "Item_${fid.leastSignificantBits}_$idx",
                            )
                        }
                        llsdFolderRecord(fid, items)
                    }
                    mapOf("folders" to records)
                }

                // Load all 4 essential folders first.
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(receivedId)
                session.fetchInventoryFolder(favId)
                session.fetchInventoryFolder(landmarksId)

                // Pin activeFolder as the currently browsed folder and load it.
                session.setActiveInventoryPath(listOf(rootId, activeFolder))
                session.fetchInventoryFolder(activeFolder)

                // Load cold1 (6 loaded folders = at cap), then cold2 (exceeds cap -> evicts cold1).
                session.fetchInventoryFolder(cold1)
                assertTrue(cold1 in session.inventory.value.loaded)

                session.fetchInventoryFolder(cold2)
                val afterCold2 = session.inventory.value
                assertFalse("Oldest non-pinned folder cold1 should be evicted", cold1 in afterCold2.loaded)
                assertFalse("Evicted folder cold1 items should be removed", cold1 in afterCold2.items)
                assertTrue("Evicted folder skeleton must remain intact", cold1 in afterCold2.folders)
                assertTrue("Active folder must remain pinned", activeFolder in afterCold2.loaded)
                assertTrue("COF must remain pinned", cofId in afterCold2.loaded)
                assertTrue("Received Items must remain pinned", receivedId in afterCold2.loaded)
                assertTrue("Favorites must remain pinned", favId in afterCold2.loaded)
                assertTrue("Landmarks must remain pinned", landmarksId in afterCold2.loaded)
                assertTrue("Newest folder cold2 must remain loaded", cold2 in afterCold2.loaded)

                // Evicted folder items must also be removed from itemParentIndex.
                val cold1ItemId = UUID(cold1.leastSignificantBits + 1000L, 1L)
                assertFalse("Evicted item must be removed from itemParentIndex", cold1ItemId in itemParentIndexOf(session))

                // Reopening evicted cold1 transparently re-fetches its contents and evicts cold2.
                session.fetchInventoryFolder(cold1)
                assertEquals(2, fetchCounts[cold1]?.get())
                assertTrue(cold1 in session.inventory.value.loaded)
                assertEquals(3, session.inventory.value.items[cold1].orEmpty().size)
                assertFalse("cold2 should be evicted when cold1 is reopened", cold2 in session.inventory.value.loaded)

                // Memory trim (aggressive) evicts cold1 while preserving essential folders and active path.
                val evictedByTrim = session.trimInventoryMemory(aggressive = true)
                assertTrue("Aggressive trim should evict remaining cold folder", evictedByTrim >= 1)
                assertFalse(cold1 in session.inventory.value.loaded)
                assertTrue(activeFolder in session.inventory.value.loaded)
                assertTrue(cofId in session.inventory.value.loaded)
                assertTrue(receivedId in session.inventory.value.loaded)
                assertTrue(favId in session.inventory.value.loaded)
                assertTrue(landmarksId in session.inventory.value.loaded)

                // Live inventory mutation into an evicted folder still works cleanly.
                val liveItem = InventoryItem(
                    id = UUID(999, 1),
                    parentId = cold3,
                    name = "Live Delivered Object",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID(999, 2),
                )
                session.mergeLiveInventoryUpdate(folders = emptyList(), items = listOf(liveItem))
                assertEquals(listOf(liveItem.id), session.inventory.value.items[cold3].orEmpty().map { it.id })
                assertEquals(listOf("Live Delivered Object"), session.inventory.value.items[cold3].orEmpty().map { it.name })

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `knownInventoryIds enforces FIFO cap and incremental landmarks avoid itemById rebuild across crawl waves`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val cofId = UUID(0, 46)
        val favId = UUID(0, 23)
        val landmarksId = UUID(0, 3)
        val waveFolders = (1..8).map { i ->
            InventoryFolder(UUID(2, i.toLong()), rootId, "WaveFolder_$i", typeDefault = -1, version = 1)
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(cofId, rootId, "Current Outfit", typeDefault = 46, version = 1),
            InventoryFolder(favId, rootId, "Favorites", typeDefault = 23, version = 1),
            InventoryFolder(landmarksId, rootId, "Landmarks", typeDefault = 3, version = 1),
        ) + waveFolders

        val landmarkAssetId = UUID(500, 1)
        val primaryLandmarkId = UUID(501, 1)
        val favLandmarkLinkId = UUID(502, 1)
        val favOnlyLandmarkId = UUID(503, 1)

        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                    maxKnownInventoryIds = 25,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val items = when (fid) {
                            cofId -> (1..10).map { idx ->
                                llsdItemRecord(
                                    id = UUID(600, idx.toLong()),
                                    parentId = cofId,
                                    name = "Worn Shirt Link $idx",
                                    assetType = ViewerSession.AT_LINK,
                                    invType = 18,
                                    assetId = UUID(601, idx.toLong()),
                                    flags = WearableType.SHIRT.code,
                                )
                            }

                            landmarksId -> listOf(
                                llsdItemRecord(
                                    id = primaryLandmarkId,
                                    parentId = landmarksId,
                                    name = "Alpha Plaza",
                                    assetType = ViewerSession.FT_LANDMARK,
                                    invType = ViewerSession.FT_LANDMARK,
                                    assetId = landmarkAssetId,
                                ),
                            )

                            favId -> listOf(
                                llsdItemRecord(
                                    id = favLandmarkLinkId,
                                    parentId = favId,
                                    name = "Alpha Plaza",
                                    assetType = ViewerSession.AT_LINK,
                                    invType = ViewerSession.FT_LANDMARK,
                                    assetId = primaryLandmarkId,
                                ),
                                llsdItemRecord(
                                    id = favOnlyLandmarkId,
                                    parentId = favId,
                                    name = "Beta Cove",
                                    assetType = ViewerSession.FT_LANDMARK,
                                    invType = ViewerSession.FT_LANDMARK,
                                    assetId = UUID(500, 2),
                                ),
                            )

                            else -> (1..5).map { idx ->
                                llsdItemRecord(
                                    id = UUID(700 + fid.leastSignificantBits, idx.toLong()),
                                    parentId = fid,
                                    name = "Object_${fid.leastSignificantBits}_$idx",
                                )
                            }
                        }
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                // Multi-wave crawl (batchSize = 2 -> 6 waves).
                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                val deadline = System.currentTimeMillis() + 5_000L
                while (
                    (session.inventoryCrawlProgress.value.isCrawling || session.inventory.value.loaded.size < skeleton.size) &&
                    System.currentTimeMillis() < deadline
                ) {
                    delay(10)
                }
                delay(50)

                val inv = session.inventory.value
                assertEquals(skeleton.size, inv.loaded.size)
                assertEquals(listOf("Alpha Plaza", "Beta Cove"), session.favoriteLandmarks.value.map { it.name })
                assertEquals(listOf("Alpha Plaza", "Beta Cove"), session.allLandmarks.value.map { it.name })

                // Critical check: AT_LINK items in Current Outfit and Favorites must NOT have triggered itemById rebuild!
                assertFalse(
                    "InventoryState.itemById must not be initialized during multi-wave crawl with AT_LINK items",
                    isItemByIdInitialized(inv),
                )

                // knownInventoryIds must stay bounded by maxKnownInventoryIds (25) with FIFO eviction.
                val known = knownInventoryIdsOf(session)
                assertTrue("knownInventoryIds size must be <= 25, was ${known.size}", known.size <= 25)
                assertNotNull(known.firstOrNull())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
