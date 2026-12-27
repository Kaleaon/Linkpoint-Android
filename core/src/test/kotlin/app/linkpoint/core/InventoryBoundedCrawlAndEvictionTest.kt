package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class InventoryBoundedCrawlAndEvictionTest {

    private suspend fun buildConnectedSession(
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
        session.connect(login)
        val _ = session.capabilities.awaitState(timeoutMs = 5_000L, what = "FetchInventoryDescendents2 cap") {
            "FetchInventoryDescendents2" in it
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

    private fun isItemByIdInitialized(state: InventoryState): Boolean = state.isItemByIdInitialized()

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

        // StateFlow so the crawl wait below wakes on each recorded fetch batch
        // instead of polling the list; assertions read .value unchanged.
        val fetchedIds = MutableStateFlow<List<UUID>>(emptyList())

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
                    fetchedIds.update { it + requestedIds }
                    mapOf("folders" to requestedIds.map { fid -> llsdFolderRecord(fid) })
                }

                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                // State-driven terminal wait, same 5_000ms guard the deadline poll
                // used: fetched>=4 cannot hold before the crawl starts, and
                // isCrawling=false after that is only published when the crawl job
                // breaks/finishes, so no extra fetch can land after this returns.
                // That replaces the old delay(50) negative window, which could both
                // false-pass (extra fetch not yet scheduled) and flake under load.
                try {
                    val _ = combine(session.inventoryCrawlProgress, fetchedIds) { progress, fetched ->
                        progress to fetched
                    }.awaitFirst(timeoutMs = 5_000L, what = "CONSTRAINED essential-only crawl to finish") { (progress, fetched) ->
                        !progress.isCrawling && fetched.size >= 4
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "CONSTRAINED essential-only crawl did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, fetched=${fetchedIds.value})",
                        e,
                    )
                }

                val essentialSet = setOf(receivedId, cofId, favId, landmarksId)
                assertEquals(essentialSet, fetchedIds.value.toSet())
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

        // StateFlow so the crawl wait below wakes on each recorded fetch batch.
        val fetchedCount = MutableStateFlow(0)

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
                    fetchedCount.update { it + requestedIds.size }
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
                // Same terminal-state wait as the CONSTRAINED test above: fetched>=4
                // proves the crawl started, isCrawling=false after that is terminal,
                // so the ceiling assertions see the final fetched count with no
                // delay(50) negative window.
                try {
                    val _ = combine(session.inventoryCrawlProgress, fetchedCount) { progress, fetched ->
                        progress to fetched
                    }.awaitFirst(timeoutMs = 5_000L, what = "ceiling-limited crawl to finish") { (progress, fetched) ->
                        !progress.isCrawling && fetched >= 4
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "ceiling-limited crawl did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, fetched=${fetchedCount.value})",
                        e,
                    )
                }

                assertFalse(session.inventoryCrawlProgress.value.isCrawling)
                assertTrue("Expected crawl to stop well before all 21 folders, fetched ${fetchedCount.value}", fetchedCount.value <= 6)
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
                // Terminal-state wait on the two StateFlows the poll read, same
                // 5_000ms guard: loaded==skeleton.size cannot hold before the crawl
                // runs, and isCrawling=false after that is terminal, so landmark /
                // itemById / known-ids assertions see settled state with no
                // delay(50) negative window.
                try {
                    val _ = combine(session.inventoryCrawlProgress, session.inventory) { progress, inventory ->
                        progress to inventory
                    }.awaitFirst(timeoutMs = 5_000L, what = "multi-wave crawl to finish") { (progress, inventory) ->
                        !progress.isCrawling && inventory.loaded.size >= skeleton.size
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "multi-wave crawl did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, " +
                            "loaded=${session.inventory.value.loaded.size}/${skeleton.size})",
                        e,
                    )
                }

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

    @Test
    fun `fetchInventorySubtreesAsync pins 200-folder subtree under 128-folder constrained cap without re-fetching and restores LRU bounds`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val shareRootId = UUID(10, 0)
        val subtreeFolders = ArrayList<InventoryFolder>(200)
        subtreeFolders.add(InventoryFolder(shareRootId, rootId, "Large Outfit Archive", typeDefault = -1, version = 1))
        for (i in 1..199) {
            subtreeFolders.add(InventoryFolder(UUID(10, i.toLong()), shareRootId, "Subfolder_%03d".format(i), typeDefault = -1, version = 1))
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
        ) + subtreeFolders
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val fetchCounts = ConcurrentHashMap<UUID, AtomicInteger>()
        val sawActivePinsDuringFetch = AtomicBoolean(false)
        lateinit var session: ViewerSession

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // Constrained tier: 128 folders / 5,000 items. Subtree has 200 folders * 30 items = 6,000 items.
                session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                ) { requestedIds ->
                    if (session.activeSubtreePrefetchPinCountForTest() >= 200) {
                        sawActivePinsDuringFetch.set(true)
                    }
                    val records = requestedIds.map { fid ->
                        val _ = fetchCounts.computeIfAbsent(fid) { AtomicInteger(0) }.incrementAndGet()
                        val items = (1..30).map { idx ->
                            llsdItemRecord(
                                id = UUID(10_000L + fid.leastSignificantBits, idx.toLong()),
                                parentId = fid,
                                name = "Item_${fid.leastSignificantBits}_$idx",
                            )
                        }
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                session.fetchInventorySubtreesAsync(listOf(shareRootId))

                assertTrue("Expected all 200 subtree folders to be pinned during prefetch", sawActivePinsDuringFetch.get())
                assertEquals(200, fetchCounts.size)
                for (folder in subtreeFolders) {
                    assertEquals(
                        "Folder ${folder.name} must be fetched exactly once without re-fetching",
                        1,
                        fetchCounts[folder.id]?.get() ?: 0,
                    )
                }
                assertEquals(
                    "Temporary prefetch pins must be cleared on exit",
                    0,
                    session.activeSubtreePrefetchPinCountForTest(),
                )
                val finalState = session.inventory.value
                assertTrue(
                    "Loaded folder count (${finalState.loaded.size}) must return within CONSTRAINED cap (${DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS})",
                    finalState.loaded.size <= DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS,
                )
                assertTrue(
                    "Loaded item count (${finalState.totalLoadedItemCount()}) must return within CONSTRAINED cap (${DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS})",
                    finalState.totalLoadedItemCount() <= DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `shareInventoryFolderAsync completes 200-folder share under 128-folder constrained cap and restores LRU bounds`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val shareRootId = UUID(20, 0)
        val recipientId = UUID(99, 1)
        val subtreeFolders = ArrayList<InventoryFolder>(200)
        subtreeFolders.add(InventoryFolder(shareRootId, rootId, "Shared Mega Outfit", typeDefault = -1, version = 1))
        for (i in 1..199) {
            subtreeFolders.add(InventoryFolder(UUID(20, i.toLong()), shareRootId, "Part_%03d".format(i), typeDefault = -1, version = 1))
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
        ) + subtreeFolders
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val fetchCounts = ConcurrentHashMap<UUID, AtomicInteger>()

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
                    val records = requestedIds.map { fid ->
                        val _ = fetchCounts.computeIfAbsent(fid) { AtomicInteger(0) }.incrementAndGet()
                        val items = listOf(
                            mapOf(
                                "item_id" to UUID(20_000L + fid.leastSignificantBits, 1L),
                                "parent_id" to fid,
                                "name" to "Shareable_${fid.leastSignificantBits}",
                                "type" to 6,
                                "inv_type" to 6,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "flags" to 0,
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        )
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                val offerSessionId = session.shareInventoryFolderAsync(shareRootId, recipientId, "Recipient")
                assertNotNull(offerSessionId)

                assertEquals(200, fetchCounts.size)
                for (folder in subtreeFolders) {
                    assertEquals(
                        "Folder ${folder.name} must be fetched exactly once during share",
                        1,
                        fetchCounts[folder.id]?.get() ?: 0,
                    )
                }
                assertEquals(0, session.activeSubtreePrefetchPinCountForTest())
                assertTrue(
                    "Loaded folder count (${session.inventory.value.loaded.size}) must return within CONSTRAINED cap (${DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS})",
                    session.inventory.value.loaded.size <= DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `fetchInventorySubtreesAsync clears temporary pins and restores cache bounds when a subfolder fetch fails`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val shareRootId = UUID(30, 0)
        val failingFolderId = UUID(30, 25)
        val subtreeFolders = ArrayList<InventoryFolder>(30)
        subtreeFolders.add(InventoryFolder(shareRootId, rootId, "Partial Fail Root", typeDefault = -1, version = 1))
        for (i in 1..29) {
            subtreeFolders.add(InventoryFolder(UUID(30, i.toLong()), shareRootId, "Child_%02d".format(i), typeDefault = -1, version = 1))
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
        ) + subtreeFolders
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 30,
                    inventoryMaxLoadedFolders = 10,
                ) { requestedIds ->
                    val goodIds = requestedIds.filter { it != failingFolderId }
                    val badFolders = requestedIds
                        .filter { it == failingFolderId }
                        .map { mapOf("folder_id" to it, "error" to "simulated failure") }
                    val records = goodIds.map { fid ->
                        val items = (1..3).map { idx ->
                            llsdItemRecord(
                                id = UUID(30_000L + fid.leastSignificantBits, idx.toLong()),
                                parentId = fid,
                                name = "Item_${fid.leastSignificantBits}_$idx",
                            )
                        }
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records, "bad_folders" to badFolders)
                }

                try {
                    session.fetchInventorySubtreesAsync(listOf(shareRootId))
                    fail("Expected IOException when a subfolder fails to fetch")
                } catch (_: IOException) {
                    // Expected clean failure.
                }

                assertEquals(
                    "Temporary prefetch pins must be cleared on failure",
                    0,
                    session.activeSubtreePrefetchPinCountForTest(),
                )
                assertTrue(
                    "Loaded folder count (${session.inventory.value.loaded.size}) must return within cap (10)",
                    session.inventory.value.loaded.size <= 10,
                )
                assertTrue(
                    "Loaded item count (${session.inventory.value.totalLoadedItemCount()}) must return within cap (30)",
                    session.inventory.value.totalLoadedItemCount() <= 30,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `fetchInventorySubtreesAsync fails cleanly without re-fetching on simulated eviction during chunked fetch`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val topId = UUID(40, 1)
        val childId = UUID(40, 2)
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(topId, rootId, "Top", typeDefault = -1, version = 1),
        )
        val fetchCounts = ConcurrentHashMap<UUID, AtomicInteger>()
        lateinit var session: ViewerSession

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 20,
                    inventoryMaxLoadedFolders = 4,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val _ = fetchCounts.computeIfAbsent(fid) { AtomicInteger(0) }.incrementAndGet()
                        when (fid) {
                            topId -> llsdFolderRecord(
                                fid,
                                children = listOf(InventoryFolder(childId, topId, "Discovered Child", typeDefault = -1, version = 1)),
                            )

                            childId -> {
                                // Simulate an external/forced eviction of already-visited topId mid-prefetch.
                                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply {
                                    isAccessible = true
                                }

                                @Suppress("UNCHECKED_CAST")
                                val invFlow = invField.get(session) as MutableStateFlow<InventoryState>
                                val current = invFlow.value
                                invFlow.value = current.copy(loaded = current.loaded - topId)
                                llsdFolderRecord(fid)
                            }

                            else -> llsdFolderRecord(fid)
                        }
                    }
                    mapOf("folders" to records)
                }

                try {
                    session.fetchInventorySubtreesAsync(listOf(topId))
                    fail("Expected IOException when previously visited folder is evicted mid-prefetch")
                } catch (e: IOException) {
                    assertTrue(
                        "Error message should report stalled prefetch, was: ${e.message}",
                        e.message.orEmpty().contains("stalled", ignoreCase = true),
                    )
                }

                assertEquals("topId must never be re-fetched after being visited", 1, fetchCounts[topId]?.get() ?: 0)
                assertEquals("childId must be fetched once", 1, fetchCounts[childId]?.get() ?: 0)
                assertEquals(0, session.activeSubtreePrefetchPinCountForTest())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `fetchInventorySubtreesAsync enforces deterministic iteration upper bound on unbounded dynamic depth`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val chainStartId = UUID(50, 0)
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(chainStartId, rootId, "Infinite Chain", typeDefault = -1, version = 1),
        )
        val totalFetched = AtomicInteger(0)

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 50,
                    inventoryMaxLoadedFolders = 10,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val _ = totalFetched.incrementAndGet()
                        val nextDepth = fid.leastSignificantBits + 1L
                        val nextChild = InventoryFolder(
                            id = UUID(50, nextDepth),
                            parentId = fid,
                            name = "Level_$nextDepth",
                            typeDefault = -1,
                            version = 1,
                        )
                        llsdFolderRecord(fid, children = listOf(nextChild))
                    }
                    mapOf("folders" to records)
                }

                try {
                    session.fetchInventorySubtreesAsync(listOf(chainStartId))
                    fail("Expected IOException when subtree depth exceeds MAX_SUBTREE_PREFETCH_ITERATIONS")
                } catch (e: IOException) {
                    assertTrue(
                        "Error message should report iteration bound, was: ${e.message}",
                        e.message.orEmpty().contains("${ViewerSession.MAX_SUBTREE_PREFETCH_ITERATIONS}"),
                    )
                }

                assertEquals(ViewerSession.MAX_SUBTREE_PREFETCH_ITERATIONS, totalFetched.get())
                assertEquals(0, session.activeSubtreePrefetchPinCountForTest())
                assertTrue(
                    "Loaded folder count (${session.inventory.value.loaded.size}) must return within cap (10)",
                    session.inventory.value.loaded.size <= 10,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `concurrent overlapping fetchInventorySubtreesAsync calls preserve pins until both finish and restore bounds`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val branchA = UUID(60, 0)
        val branchB = UUID(61, 0)
        val folders = ArrayList<InventoryFolder>()
        folders.add(InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1))
        folders.add(InventoryFolder(branchA, rootId, "Branch A", typeDefault = -1, version = 1))
        folders.add(InventoryFolder(branchB, rootId, "Branch B", typeDefault = -1, version = 1))
        for (i in 1..20) {
            folders.add(InventoryFolder(UUID(60, i.toLong()), branchA, "A_$i", typeDefault = -1, version = 1))
            folders.add(InventoryFolder(UUID(61, i.toLong()), branchB, "B_$i", typeDefault = -1, version = 1))
        }
        val childrenByParent = folders.filter { it.parentId != null }.groupBy { it.parentId!! }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = folders,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 100,
                    inventoryMaxLoadedFolders = 12,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        llsdFolderRecord(fid, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                val job1 = async { session.fetchInventorySubtreesAsync(listOf(branchA, branchB)) }
                val job2 = async { session.fetchInventorySubtreesAsync(listOf(branchB)) }
                val _ = awaitAll(job1, job2)

                assertEquals(0, session.activeSubtreePrefetchPinCountForTest())
                assertTrue(
                    "Loaded folder count (${session.inventory.value.loaded.size}) must return within cap (12)",
                    session.inventory.value.loaded.size <= 12,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `fetchAndPinInventorySubtreesAsync keeps 200-folder subtree loaded under 128-folder cap until closed and restores LRU bounds`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val bulkRootId = UUID(70, 0)
        val subtreeFolders = ArrayList<InventoryFolder>(200)
        subtreeFolders.add(InventoryFolder(bulkRootId, rootId, "Large Bulk Perms Archive", typeDefault = -1, version = 1))
        for (i in 1..199) {
            subtreeFolders.add(InventoryFolder(UUID(70, i.toLong()), bulkRootId, "Sub_%03d".format(i), typeDefault = -1, version = 1))
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
        ) + subtreeFolders
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val fetchCounts = ConcurrentHashMap<UUID, AtomicInteger>()

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                // Constrained tier: 128 folders / 5,000 items. Subtree has 200 folders * 30 items = 6,000 items.
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val _ = fetchCounts.computeIfAbsent(fid) { AtomicInteger(0) }.incrementAndGet()
                        val items = (1..30).map { idx ->
                            llsdItemRecord(
                                id = UUID(70_000L + fid.leastSignificantBits, idx.toLong()),
                                parentId = fid,
                                name = "Item_${fid.leastSignificantBits}_$idx",
                            )
                        }
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                val pinHandle = session.fetchAndPinInventorySubtreesAsync(listOf(bulkRootId))

                // While handle is open, all 200 folders remain pinned and loaded above the 128-folder cap.
                assertEquals(200, fetchCounts.size)
                assertTrue(
                    "All 200 subtree folders must remain pinned while handle is open",
                    session.activeSubtreePrefetchPinCountForTest() >= 200,
                )
                val pinnedState = session.inventory.value
                assertTrue(
                    "All 200 folders must remain loaded while pinned, loaded=${pinnedState.loaded.size}",
                    subtreeFolders.all { it.id in pinnedState.loaded },
                )

                // Closing releases pins and restores LRU bounds; repeated close is idempotent.
                pinHandle.close()
                pinHandle.close()

                assertEquals(
                    "Temporary prefetch pins must be cleared after close()",
                    0,
                    session.activeSubtreePrefetchPinCountForTest(),
                )
                val finalState = session.inventory.value
                assertTrue(
                    "Loaded folder count (${finalState.loaded.size}) must return within CONSTRAINED cap (${DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS})",
                    finalState.loaded.size <= DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS,
                )
                assertTrue(
                    "Loaded item count (${finalState.totalLoadedItemCount()}) must return within CONSTRAINED cap (${DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS})",
                    finalState.totalLoadedItemCount() <= DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `fetchAndPinInventorySubtreesAsync releases pins immediately when traversal fails`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val bulkRootId = UUID(71, 0)
        val failingFolderId = UUID(71, 15)
        val subtreeFolders = ArrayList<InventoryFolder>(20)
        subtreeFolders.add(InventoryFolder(bulkRootId, rootId, "Failing Pin Root", typeDefault = -1, version = 1))
        for (i in 1..19) {
            subtreeFolders.add(InventoryFolder(UUID(71, i.toLong()), bulkRootId, "Child_%02d".format(i), typeDefault = -1, version = 1))
        }
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
        ) + subtreeFolders
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 30,
                    inventoryMaxLoadedFolders = 8,
                ) { requestedIds ->
                    val goodIds = requestedIds.filter { it != failingFolderId }
                    val badFolders = requestedIds
                        .filter { it == failingFolderId }
                        .map { mapOf("folder_id" to it, "error" to "simulated failure") }
                    val records = goodIds.map { fid ->
                        llsdFolderRecord(fid, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records, "bad_folders" to badFolders)
                }

                try {
                    val _ = session.fetchAndPinInventorySubtreesAsync(listOf(bulkRootId))
                    fail("Expected IOException when a subfolder fails to fetch")
                } catch (_: IOException) {
                    // Expected clean failure.
                }

                assertEquals(
                    "Temporary prefetch pins must be cleared immediately on failure",
                    0,
                    session.activeSubtreePrefetchPinCountForTest(),
                )
                assertTrue(
                    "Loaded folder count (${session.inventory.value.loaded.size}) must return within cap (8)",
                    session.inventory.value.loaded.size <= 8,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `startInventoryCrawl detects folder added concurrently during in-flight wave and fetches it before exiting`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val folderA = UUID(70, 1)
        val folderB = UUID(70, 2)
        val deliveredFolderId = UUID(70, 99)
        val deliveredItemId = UUID(70, 199)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(folderA, rootId, "Alpha Folder", typeDefault = -1, version = 1),
            InventoryFolder(folderB, rootId, "Beta Folder", typeDefault = -1, version = 1),
        )
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val injected = AtomicBoolean(false)
        val fetchedIds = MutableStateFlow<List<UUID>>(emptyList())
        lateinit var session: ViewerSession

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                ) { requestedIds ->
                    // Inject a concurrent delivered folder while the first in-flight crawl wave (folderA) is suspended.
                    if (folderA in requestedIds && injected.compareAndSet(false, true)) {
                        session.mergeLiveInventoryUpdate(
                            folders = listOf(
                                InventoryFolder(
                                    id = deliveredFolderId,
                                    parentId = rootId,
                                    name = "Marketplace Delivery",
                                    typeDefault = -1,
                                    version = 1,
                                ),
                            ),
                            items = emptyList(),
                        )
                    }
                    fetchedIds.update { it + requestedIds }
                    val records = requestedIds.map { fid ->
                        val items = if (fid == deliveredFolderId) {
                            listOf(
                                llsdItemRecord(
                                    id = deliveredItemId,
                                    parentId = deliveredFolderId,
                                    name = "Delivered Jacket",
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        llsdFolderRecord(fid, items = items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                // Load rootId first so subsequent crawl waves only fetch folderA and folderB,
                // ensuring deliveredFolderId is only introduced via concurrent updateInventoryState.
                session.fetchInventoryFolder(rootId)
                assertTrue(rootId in session.inventory.value.loaded)
                fetchedIds.value = emptyList()

                session.startInventoryCrawl(batchSize = 1, maxConcurrentBatches = 1, batchDelayMs = 0L)
                try {
                    val _ = combine(session.inventoryCrawlProgress, fetchedIds) { progress, fetched ->
                        progress to fetched
                    }.awaitFirst(timeoutMs = 5_000L, what = "crawl with concurrent mid-wave delivery to finish") { (progress, fetched) ->
                        !progress.isCrawling && fetched.size >= 3
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "crawl with concurrent mid-wave delivery did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, fetched=${fetchedIds.value})",
                        e,
                    )
                }

                val inv = session.inventory.value
                assertTrue("Concurrently added folder must be loaded before crawl exits", deliveredFolderId in inv.loaded)
                assertEquals(
                    listOf("Delivered Jacket"),
                    inv.items[deliveredFolderId].orEmpty().map { it.name },
                )
                assertTrue(
                    "Expected queue rebuild after concurrent skeleton version bump, was ${session.inventoryCrawlQueueRebuildCountForTest()}",
                    session.inventoryCrawlQueueRebuildCountForTest() >= 2,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `startInventoryCrawl detects folder added concurrently during final wave instead of exiting early`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val onlyFolder = UUID(71, 1)
        val finalWaveFolderId = UUID(71, 99)
        val finalWaveItemId = UUID(71, 199)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(onlyFolder, rootId, "Only Folder", typeDefault = -1, version = 1),
        )
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val injected = AtomicBoolean(false)
        val fetchedIds = MutableStateFlow<List<UUID>>(emptyList())
        lateinit var session: ViewerSession

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                ) { requestedIds ->
                    // onlyFolder is the sole folder in the final crawl wave; inject a new folder while it is in flight.
                    if (onlyFolder in requestedIds && injected.compareAndSet(false, true)) {
                        session.mergeLiveInventoryUpdate(
                            folders = listOf(
                                InventoryFolder(
                                    id = finalWaveFolderId,
                                    parentId = rootId,
                                    name = "Final Wave Delivery",
                                    typeDefault = -1,
                                    version = 1,
                                ),
                            ),
                            items = emptyList(),
                        )
                    }
                    fetchedIds.update { it + requestedIds }
                    val records = requestedIds.map { fid ->
                        val items = if (fid == finalWaveFolderId) {
                            listOf(
                                llsdItemRecord(
                                    id = finalWaveItemId,
                                    parentId = finalWaveFolderId,
                                    name = "Final Wave Item",
                                ),
                            )
                        } else {
                            emptyList()
                        }
                        llsdFolderRecord(fid, items = items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                // Load rootId first so onlyFolder is the sole folder queued for the crawl's final wave.
                session.fetchInventoryFolder(rootId)
                assertTrue(rootId in session.inventory.value.loaded)
                fetchedIds.value = emptyList()

                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                try {
                    val _ = combine(session.inventoryCrawlProgress, fetchedIds) { progress, fetched ->
                        progress to fetched
                    }.awaitFirst(timeoutMs = 5_000L, what = "crawl with concurrent final-wave delivery to finish") { (progress, fetched) ->
                        !progress.isCrawling && fetched.size >= 2
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "crawl with concurrent final-wave delivery did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, fetched=${fetchedIds.value})",
                        e,
                    )
                }

                val inv = session.inventory.value
                assertTrue("Folder added during final wave must be fetched instead of exiting early", finalWaveFolderId in inv.loaded)
                assertEquals(
                    listOf("Final Wave Item"),
                    inv.items[finalWaveFolderId].orEmpty().map { it.name },
                )
                assertTrue(
                    "Expected queue rebuild after final-wave concurrent mutation, was ${session.inventoryCrawlQueueRebuildCountForTest()}",
                    session.inventoryCrawlQueueRebuildCountForTest() >= 2,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `startInventoryCrawl preserves incremental enqueue without queue rebuilds when no concurrent mutations occur`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val folderA = UUID(72, 1)
        val folderB = UUID(72, 2)
        val discoveredChild = UUID(72, 3)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(folderA, rootId, "Folder A", typeDefault = -1, version = 1),
            InventoryFolder(folderB, rootId, "Folder B", typeDefault = -1, version = 1),
        )
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val fetchedIds = MutableStateFlow<List<UUID>>(emptyList())

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                ) { requestedIds ->
                    fetchedIds.update { it + requestedIds }
                    val records = requestedIds.map { fid ->
                        val discovered = if (fid == folderA) {
                            listOf(InventoryFolder(discoveredChild, folderA, "Discovered Child", typeDefault = -1, version = 1))
                        } else {
                            emptyList()
                        }
                        llsdFolderRecord(fid, children = childrenByParent[fid].orEmpty() + discovered)
                    }
                    mapOf("folders" to records)
                }

                session.startInventoryCrawl(batchSize = 2, maxConcurrentBatches = 1, batchDelayMs = 0L)
                try {
                    val _ = combine(session.inventoryCrawlProgress, session.inventory) { progress, inventory ->
                        progress to inventory
                    }.awaitFirst(timeoutMs = 5_000L, what = "clean multi-wave crawl to finish") { (progress, inventory) ->
                        !progress.isCrawling && inventory.loaded.size >= 4
                    }
                } catch (e: AssertionError) {
                    throw AssertionError(
                        "clean multi-wave crawl did not finish " +
                            "(progress=${session.inventoryCrawlProgress.value}, loaded=${session.inventory.value.loaded.size})",
                        e,
                    )
                }

                assertTrue(discoveredChild in session.inventory.value.loaded)
                assertEquals(
                    "Only the initial queue build should run when no concurrent external mutations occur",
                    1,
                    session.inventoryCrawlQueueRebuildCountForTest(),
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `fetching destination folder strips externally moved item from prior loaded folder and keeps InventoryItemIndex consistent across LRU eviction`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val priorFolder = UUID(81, 1)
        val destFolder = UUID(81, 2)
        val otherFolder = UUID(81, 3)
        val movedItemId = UUID(810, 1)
        val otherItemId = UUID(810, 2)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(priorFolder, rootId, "Prior Folder", typeDefault = -1, version = 1),
            InventoryFolder(destFolder, rootId, "Destination Folder", typeDefault = -1, version = 1),
            InventoryFolder(otherFolder, rootId, "Other Folder", typeDefault = -1, version = 1),
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 20,
                    inventoryMaxLoadedFolders = 2,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val items = when (fid) {
                            priorFolder -> listOf(
                                llsdItemRecord(id = movedItemId, parentId = priorFolder, name = "Moved Object"),
                            )

                            destFolder -> listOf(
                                llsdItemRecord(id = movedItemId, parentId = destFolder, name = "Moved Object"),
                            )

                            otherFolder -> listOf(
                                llsdItemRecord(id = otherItemId, parentId = otherFolder, name = "Other Object"),
                            )

                            else -> emptyList()
                        }
                        llsdFolderRecord(fid, items)
                    }
                    mapOf("folders" to records)
                }

                // Pin priorFolder so LRU eviction drops destFolder when otherFolder is fetched.
                session.setActiveInventoryPath(listOf(rootId, priorFolder))
                session.fetchInventoryFolder(priorFolder)
                val afterPrior = session.inventory.value
                assertTrue(priorFolder in afterPrior.loaded)
                assertEquals(listOf(movedItemId), afterPrior.items[priorFolder].orEmpty().map { it.id })
                // Materialize InventoryItemIndex before the external move so delta updates are exercised.
                assertEquals(priorFolder, afterPrior.findItem(movedItemId)?.parentId)
                assertEquals(priorFolder, itemParentIndexOf(session)[movedItemId])

                // Fetch destFolder containing the externally moved item.
                session.fetchInventoryFolder(destFolder)
                val afterMove = session.inventory.value
                assertTrue("Prior folder must stay loaded when its last item moves out", priorFolder in afterMove.loaded)
                assertEquals("Moved item must be stripped from prior folder", emptyList<UUID>(), afterMove.items[priorFolder].orEmpty().map { it.id })
                assertEquals(listOf(movedItemId), afterMove.items[destFolder].orEmpty().map { it.id })
                assertEquals(destFolder, afterMove.findItem(movedItemId)?.parentId)
                assertEquals(destFolder, itemParentIndexOf(session)[movedItemId])

                // Fetch otherFolder to exceed the 2-folder cap and evict destFolder.
                session.fetchInventoryFolder(otherFolder)
                val afterEvict = session.inventory.value
                assertFalse("destFolder should be evicted by LRU", destFolder in afterEvict.loaded)
                assertFalse("destFolder items should be removed on eviction", destFolder in afterEvict.items)
                assertTrue("Pinned priorFolder must remain loaded", priorFolder in afterEvict.loaded)
                assertEquals("No ghost copy may remain in priorFolder after eviction", emptyList<UUID>(), afterEvict.items[priorFolder].orEmpty().map { it.id })
                assertNull("InventoryItemIndex must not return evicted moved item", afterEvict.findItem(movedItemId))
                assertFalse("itemParentIndex must not contain evicted moved item", movedItemId in itemParentIndexOf(session))
                assertEquals(otherFolder, afterEvict.findItem(otherItemId)?.parentId)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `stripping moved item from prior folder preserves LRU eviction order`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val priorFolder = UUID(82, 1)
        val middleFolder = UUID(82, 2)
        val destFolder = UUID(82, 3)
        val triggerFolder = UUID(82, 4)
        val movedItemId = UUID(820, 1)
        val keptItemId = UUID(820, 2)
        val middleItemId = UUID(820, 3)
        val triggerItemId = UUID(820, 4)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(priorFolder, rootId, "Prior Cold", typeDefault = -1, version = 1),
            InventoryFolder(middleFolder, rootId, "Middle Cold", typeDefault = -1, version = 1),
            InventoryFolder(destFolder, rootId, "Dest Cold", typeDefault = -1, version = 1),
            InventoryFolder(triggerFolder, rootId, "Trigger Cold", typeDefault = -1, version = 1),
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.CONSTRAINED,
                    inventoryMaxLoadedItems = 20,
                    inventoryMaxLoadedFolders = 3,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val items = when (fid) {
                            priorFolder -> listOf(
                                llsdItemRecord(id = movedItemId, parentId = priorFolder, name = "Moved Item"),
                                llsdItemRecord(id = keptItemId, parentId = priorFolder, name = "Kept Item"),
                            )

                            middleFolder -> listOf(
                                llsdItemRecord(id = middleItemId, parentId = middleFolder, name = "Middle Item"),
                            )

                            destFolder -> listOf(
                                llsdItemRecord(id = movedItemId, parentId = destFolder, name = "Moved Item"),
                            )

                            triggerFolder -> listOf(
                                llsdItemRecord(id = triggerItemId, parentId = triggerFolder, name = "Trigger Item"),
                            )

                            else -> emptyList()
                        }
                        llsdFolderRecord(fid, items)
                    }
                    mapOf("folders" to records)
                }

                // Load priorFolder (oldest), then middleFolder, then destFolder (which strips movedItemId from priorFolder).
                session.fetchInventoryFolder(priorFolder)
                session.fetchInventoryFolder(middleFolder)
                session.fetchInventoryFolder(destFolder)

                val afterStrip = session.inventory.value
                assertEquals(listOf(keptItemId), afterStrip.items[priorFolder].orEmpty().map { it.id })
                assertEquals(listOf(movedItemId), afterStrip.items[destFolder].orEmpty().map { it.id })
                assertEquals(keptItemId, afterStrip.findItem(keptItemId)?.id)
                assertEquals(destFolder, afterStrip.findItem(movedItemId)?.parentId)

                // Fetching triggerFolder exceeds the 3-folder cap. Because stripping must not bump priorFolder
                // in LRU order, priorFolder (not middleFolder) must be evicted.
                session.fetchInventoryFolder(triggerFolder)
                val afterEvict = session.inventory.value
                assertFalse("priorFolder should remain oldest in LRU and be evicted first", priorFolder in afterEvict.loaded)
                assertTrue("middleFolder should remain loaded", middleFolder in afterEvict.loaded)
                assertTrue("destFolder should remain loaded", destFolder in afterEvict.loaded)
                assertTrue("triggerFolder should remain loaded", triggerFolder in afterEvict.loaded)
                assertNull(afterEvict.findItem(keptItemId))
                assertFalse(keptItemId in itemParentIndexOf(session))
                assertEquals(destFolder, afterEvict.findItem(movedItemId)?.parentId)
                assertEquals(destFolder, itemParentIndexOf(session)[movedItemId])

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `same-batch duplicate item across two fetched folders retains item only in winning folder`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val folderA = UUID(83, 1)
        val folderB = UUID(83, 2)
        val dupItemId = UUID(830, 1)
        val folderAOnlyId = UUID(830, 2)
        val folderBOnlyId = UUID(830, 3)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(folderA, rootId, "Folder A", typeDefault = -1, version = 1),
            InventoryFolder(folderB, rootId, "Folder B", typeDefault = -1, version = 1),
        )
        val childrenByParent = skeleton.filter { it.parentId != null }.groupBy { it.parentId!! }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        val items = when (fid) {
                            folderA -> listOf(
                                llsdItemRecord(id = dupItemId, parentId = folderA, name = "Duplicate Item"),
                                llsdItemRecord(id = folderAOnlyId, parentId = folderA, name = "Folder A Item"),
                            )

                            folderB -> listOf(
                                llsdItemRecord(id = dupItemId, parentId = folderB, name = "Duplicate Item"),
                                llsdItemRecord(id = folderBOnlyId, parentId = folderB, name = "Folder B Item"),
                            )

                            else -> emptyList()
                        }
                        llsdFolderRecord(fid, items, children = childrenByParent[fid].orEmpty())
                    }
                    mapOf("folders" to records)
                }

                // Load root first so folderA and folderB are fetched together in one batch.
                session.fetchInventoryFolder(rootId)
                session.startInventoryCrawl(batchSize = 4, maxConcurrentBatches = 1, batchDelayMs = 0L)
                val _ = combine(session.inventoryCrawlProgress, session.inventory) { progress, inventory ->
                    progress to inventory
                }.awaitFirst(timeoutMs = 5_000L, what = "same-batch duplicate crawl to finish") { (progress, inventory) ->
                    !progress.isCrawling && folderA in inventory.loaded && folderB in inventory.loaded
                }

                val inv = session.inventory.value
                val winningFolder = itemParentIndexOf(session)[dupItemId]
                assertTrue(
                    "Duplicate item must be indexed under one of the two fetched folders, was $winningFolder",
                    winningFolder == folderA || winningFolder == folderB,
                )
                val losingFolder = if (winningFolder == folderA) folderB else folderA
                val winningOwnItem = if (winningFolder == folderA) folderAOnlyId else folderBOnlyId
                val losingOwnItem = if (losingFolder == folderA) folderAOnlyId else folderBOnlyId
                assertEquals(
                    "Duplicate item must be stripped from the losing folder in the same batch",
                    listOf(losingOwnItem),
                    inv.items[losingFolder].orEmpty().map { it.id },
                )
                assertEquals(
                    "Winning folder must retain the duplicate item alongside its own item",
                    setOf(dupItemId, winningOwnItem),
                    inv.items[winningFolder].orEmpty().map { it.id }.toSet(),
                )
                assertEquals(winningFolder, inv.findItem(dupItemId)?.parentId)
                val totalOccurrences = inv.items.values.sumOf { list -> list.count { it.id == dupItemId } }
                assertEquals("Duplicate item must appear in exactly one folder", 1, totalOccurrences)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `per-pane active inventory paths protect all visible panes during eviction and trim until each pane clears`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val sharedAncestor = UUID(84, 1)
        val folderA = UUID(84, 2)
        val folderB = UUID(84, 3)
        val cold1 = UUID(84, 4)
        val cold2 = UUID(84, 5)

        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(sharedAncestor, rootId, "Shared Ancestor", typeDefault = -1, version = 1),
            InventoryFolder(folderA, sharedAncestor, "Pane A Folder", typeDefault = -1, version = 1),
            InventoryFolder(folderB, sharedAncestor, "Pane B Folder", typeDefault = -1, version = 1),
            InventoryFolder(cold1, rootId, "Cold 1", typeDefault = -1, version = 1),
            InventoryFolder(cold2, rootId, "Cold 2", typeDefault = -1, version = 1),
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                    inventoryMaxLoadedFolders = 4,
                    inventoryMaxLoadedItems = 200,
                ) { requestedIds ->
                    val records = requestedIds.map { fid ->
                        llsdFolderRecord(
                            fid,
                            listOf(
                                llsdItemRecord(
                                    id = UUID(fid.mostSignificantBits + 1000L, fid.leastSignificantBits),
                                    parentId = fid,
                                    name = "Item_${fid.leastSignificantBits}",
                                ),
                            ),
                        )
                    }
                    mapOf("folders" to records)
                }

                // Pin paneA (including NULL_UUID which must be ignored) and paneB sharing rootId + sharedAncestor.
                session.setActiveInventoryPath("paneA", listOf(rootId, sharedAncestor, folderA, app.linkpoint.core.net.Messages.NULL_UUID))
                session.setActiveInventoryPath("paneB", listOf(rootId, sharedAncestor, folderB))
                assertEquals(setOf(rootId, sharedAncestor, folderA, folderB), session.activeInventoryPath.toSet())
                assertFalse(app.linkpoint.core.net.Messages.NULL_UUID in session.activeInventoryPath)

                // Load sharedAncestor, folderA, folderB, and cold1 (4 loaded = cap), then cold2 (triggers evictColdFoldersLocked).
                session.fetchInventoryFolder(sharedAncestor)
                session.fetchInventoryFolder(folderA)
                session.fetchInventoryFolder(folderB)
                session.fetchInventoryFolder(cold1)
                session.fetchInventoryFolder(cold2)

                val afterEvict = session.inventory.value
                assertFalse("Cold folder should be evicted at folder cap", cold1 in afterEvict.loaded)
                assertTrue("Shared ancestor must remain loaded", sharedAncestor in afterEvict.loaded)
                assertTrue("Pane A folder must remain loaded", folderA in afterEvict.loaded)
                assertTrue("Pane B folder must remain loaded", folderB in afterEvict.loaded)

                // Aggressive memory trim evicts cold2 while keeping both panes' paths pinned.
                val evictedWhileBothOpen = session.trimInventoryMemory(aggressive = true)
                assertTrue("Aggressive trim should evict unpinned cold2", evictedWhileBothOpen >= 1)
                val afterFirstTrim = session.inventory.value
                assertFalse(cold2 in afterFirstTrim.loaded)
                assertTrue(sharedAncestor in afterFirstTrim.loaded)
                assertTrue(folderA in afterFirstTrim.loaded)
                assertTrue(folderB in afterFirstTrim.loaded)

                // Closing paneB removes only folderB; sharedAncestor and folderA stay pinned and lastOpenedFolderId is preserved.
                session.clearActiveInventoryPath("paneB")
                assertEquals(setOf(rootId, sharedAncestor, folderA), session.activeInventoryPath.toSet())
                assertNotNull("lastOpenedFolderId must remain set while another pane is pinned", session.lastOpenedFolderId)

                val evictedAfterPaneBClose = session.trimInventoryMemory(aggressive = true)
                assertTrue("Closing paneB should allow folderB to be evicted", evictedAfterPaneBClose >= 1)
                val afterPaneBTrim = session.inventory.value
                assertFalse("Closed paneB folder must be evicted", folderB in afterPaneBTrim.loaded)
                assertTrue("Shared ancestor must stay pinned for paneA", sharedAncestor in afterPaneBTrim.loaded)
                assertTrue("Surviving paneA folder must stay pinned", folderA in afterPaneBTrim.loaded)

                // Closing the last pane clears activeInventoryPath and lastOpenedFolderId, allowing full eviction.
                session.clearActiveInventoryPath("paneA")
                assertTrue(session.activeInventoryPath.isEmpty())
                assertTrue(session.activeInventoryPathsByPane.isEmpty())
                assertNull("lastOpenedFolderId must clear once all panes close", session.lastOpenedFolderId)

                val evictedAfterAllClose = session.trimInventoryMemory(aggressive = true)
                assertTrue("Closing last pane should allow remaining folders to evict", evictedAfterAllClose >= 2)
                val afterFinalTrim = session.inventory.value
                assertFalse(folderA in afterFinalTrim.loaded)
                assertFalse(sharedAncestor in afterFinalTrim.loaded)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `legacy empty setActiveInventoryPath and session logout clear all per-pane pins`(): Unit = runBlocking {
        val rootId = UUID(0, 1)
        val folderA = UUID(85, 1)
        val folderB = UUID(85, 2)
        val skeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", typeDefault = 8, version = 1),
            InventoryFolder(folderA, rootId, "Folder A", typeDefault = -1, version = 1),
            InventoryFolder(folderB, rootId, "Folder B", typeDefault = -1, version = 1),
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
            try {
                val session = buildConnectedSession(
                    sim = sim,
                    scope = scope,
                    rootId = rootId,
                    skeleton = skeleton,
                    deviceTier = DeviceTier.STANDARD,
                ) { requestedIds ->
                    mapOf("folders" to requestedIds.map { fid -> llsdFolderRecord(fid, emptyList()) })
                }

                session.fetchInventoryFolder(folderA)
                session.setActiveInventoryPath("paneA", listOf(rootId, folderA))
                session.setActiveInventoryPath("paneB", listOf(rootId, folderB))
                assertEquals(2, session.activeInventoryPathsByPane.size)
                assertEquals(setOf(rootId, folderA, folderB), session.activeInventoryPath.toSet())

                // Single-argument overload with emptyList clears all panes and lastOpenedFolderId.
                session.setActiveInventoryPath(emptyList())
                assertTrue(session.activeInventoryPathsByPane.isEmpty())
                assertTrue(session.activeInventoryPath.isEmpty())
                assertNull(session.lastOpenedFolderId)

                // Disconnecting / resetting the session also clears both the per-pane map and union set.
                session.setActiveInventoryPath("paneA", listOf(rootId, folderA))
                session.setActiveInventoryPath("paneB", listOf(rootId, folderB))
                session.logout()
                assertTrue(session.activeInventoryPathsByPane.isEmpty())
                assertTrue(session.activeInventoryPath.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }
}
