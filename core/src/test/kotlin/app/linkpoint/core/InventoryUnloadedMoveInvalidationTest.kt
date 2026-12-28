package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class InventoryUnloadedMoveInvalidationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000007")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")

    private data class ServerItem(
        val id: UUID,
        val parentId: UUID,
        val name: String,
        val assetType: Int = 6,
        val invType: Int = 6,
    )

    private inner class MockInventoryServer(
        private val agentId: UUID,
        private val enableAis: Boolean = true,
    ) {
        val seedUrl = "https://sim.test/seed"
        val fetchCapUrl = "https://sim.test/fetch"
        val aisCapUrl = "https://sim.test/ais"

        val folderItems = ConcurrentHashMap<UUID, CopyOnWriteArrayList<ServerItem>>()
        val folderVersions = ConcurrentHashMap<UUID, AtomicInteger>().apply {
            this[rootId] = AtomicInteger(1)
            this[objectsId] = AtomicInteger(1)
            this[notecardsId] = AtomicInteger(1)
            this[trashId] = AtomicInteger(1)
        }
        val fetchedFolderIds = CopyOnWriteArrayList<UUID>()
        val aisMovedItems = CopyOnWriteArrayList<Pair<UUID, UUID>>()
        val onFolderFetchCompleted = ConcurrentHashMap<UUID, CompletableDeferred<Unit>>()

        fun putServerItem(item: ServerItem) {
            folderItems.computeIfAbsent(item.parentId) { CopyOnWriteArrayList() }.add(item)
        }

        fun moveItemOnServer(itemId: UUID, targetFolderId: UUID, fallbackName: String = "Unloaded Item") {
            var existing: ServerItem? = null
            for (list in folderItems.values) {
                val found = list.firstOrNull { it.id == itemId }
                if (found != null) {
                    val _ = list.remove(found)
                    existing = found
                    break
                }
            }
            val updated = (existing ?: ServerItem(itemId, targetFolderId, fallbackName)).copy(parentId = targetFolderId)
            folderItems.computeIfAbsent(targetFolderId) { CopyOnWriteArrayList() }.add(updated)
        }

        val http: Http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == seedUrl) {
                    val caps = LinkedHashMap<String, Any>()
                    caps["FetchInventoryDescendents2"] = fetchCapUrl
                    if (enableAis) {
                        caps["InventoryAPIv3"] = aisCapUrl
                    }
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }
                if (url == fetchCapUrl && body != null) {
                    val req = Llsd.parseXml(body) as Map<*, *>
                    val requestedFolders = (req["folders"] as? List<*>)?.mapNotNull { entry ->
                        (entry as? Map<*, *>)?.get("folder_id") as? UUID
                    }.orEmpty()
                    val responseFolders = requestedFolders.map { fid ->
                        fetchedFolderIds.add(fid)
                        val items = folderItems[fid].orEmpty().map { item ->
                            mapOf(
                                "item_id" to item.id,
                                "parent_id" to item.parentId,
                                "asset_id" to UUID.randomUUID(),
                                "type" to item.assetType,
                                "inv_type" to item.invType,
                                "name" to item.name,
                                "desc" to "",
                                "created_at" to 1700000000,
                                "permissions" to mapOf(
                                    "base_mask" to 0x7FFFFFFF,
                                    "owner_mask" to 0x7FFFFFFF,
                                    "group_mask" to 0,
                                    "everyone_mask" to 0,
                                    "next_owner_mask" to 0x7FFFFFFF,
                                    "creator_id" to agentId,
                                    "owner_id" to agentId,
                                    "last_owner_id" to agentId,
                                    "group_id" to Messages.NULL_UUID,
                                ),
                            )
                        }
                        onFolderFetchCompleted.remove(fid)?.complete(Unit)
                        mapOf(
                            "folder_id" to fid,
                            "version" to (folderVersions[fid]?.get() ?: 1),
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray())
                }
                if (method == "PATCH" && url.startsWith("$aisCapUrl/item/") && body != null) {
                    val itemId = UUID.fromString(url.substringAfterLast('/'))
                    val payload = Llsd.parseXml(body) as Map<*, *>
                    val targetFolderId = payload["parent_id"] as UUID
                    val newName = (payload["name"] as? String)?.takeIf { it.isNotBlank() }
                    moveItemOnServer(itemId, targetFolderId, fallbackName = newName ?: "Moved Item")
                    val nextVer = folderVersions.computeIfAbsent(targetFolderId) { AtomicInteger(1) }.incrementAndGet()
                    aisMovedItems.add(itemId to targetFolderId)
                    return HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "item_id" to itemId,
                                "version" to nextVer,
                            ),
                        ).toByteArray(),
                    )
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
    }

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 88,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Inv",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private suspend fun connectAndAwaitCaps(
        session: ViewerSession,
        sim: FakeSim,
        server: MockInventoryServer,
        expectAis: Boolean,
    ) {
        session.connect(buildLogin(sim, server.seedUrl))
        val _ = session.region.awaitState(what = "region") { it != null }
        val _ = session.capabilities.awaitState(what = "capabilities") { caps ->
            "FetchInventoryDescendents2" in caps && (!expectAis || "InventoryAPIv3" in caps)
        }
    }

    @Test
    fun unloadedMoveViaAisInvalidatesLoadedDestinationPreservesItemsAndReloadsOnFetchAndBatch() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val existingObjId = UUID.randomUUID()
        val unloadedItem1Id = UUID.randomUUID()
        val unloadedItem2Id = UUID.randomUUID()
        server.putServerItem(ServerItem(existingObjId, objectsId, "Existing Crate"))
        server.putServerItem(ServerItem(unloadedItem1Id, trashId, "Unloaded Box One"))
        server.putServerItem(ServerItem(unloadedItem2Id, trashId, "Unloaded Box Two"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // Load Objects first, then Notecards so Notecards is lastOpenedFolderId (Objects is loaded but inactive).
            session.fetchInventoryFolder(objectsId)
            session.fetchInventoryFolder(notecardsId)
            assertTrue(objectsId in session.inventory.value.loaded)
            assertTrue(notecardsId in session.inventory.value.loaded)
            assertEquals(listOf(existingObjId), session.inventory.value.items[objectsId].orEmpty().map { it.id })
            server.fetchedFolderIds.clear()

            // Move unloaded item 1 into loaded Objects via AISv3.
            session.moveInventoryItemAsync(unloadedItem1Id, objectsId)

            val afterFirstMove = session.inventory.value
            assertFalse("Loaded destination must be invalidated on unloaded AISv3 move", objectsId in afterFirstMove.loaded)
            assertTrue("Unrelated loaded folder must remain loaded", notecardsId in afterFirstMove.loaded)
            assertEquals(
                "Existing destination items must be preserved until reload replaces them",
                listOf(existingObjId),
                afterFirstMove.items[objectsId].orEmpty().map { it.id },
            )
            assertEquals(
                "AISv3 folder version update must remain intact",
                2,
                afterFirstMove.folders[objectsId]?.version,
            )
            assertTrue("Inactive destination should not trigger an immediate background fetch", server.fetchedFolderIds.isEmpty())

            // Routine non-forced folder open reloads fresh contents including the moved item.
            session.fetchInventoryFolder(objectsId, force = false)
            assertEquals(listOf(objectsId), server.fetchedFolderIds.toList())
            assertTrue(objectsId in session.inventory.value.loaded)
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == existingObjId })
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == unloadedItem1Id })

            // Switch active folder away from Objects, then move unloaded item 2 and verify fetchInventoryFoldersBatch reloads it.
            session.fetchInventoryFolder(notecardsId)
            server.fetchedFolderIds.clear()
            session.moveInventoryItemAsync(unloadedItem2Id, objectsId)
            assertFalse(objectsId in session.inventory.value.loaded)

            val batchResult = session.fetchInventoryFoldersBatch(listOf(objectsId))
            assertTrue(objectsId in batchResult.loadedIds)
            assertEquals(listOf(objectsId), server.fetchedFolderIds.toList())
            assertTrue(objectsId in session.inventory.value.loaded)
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == unloadedItem2Id })
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun unloadedMoveViaUdpFallbackInvalidatesLoadedDestinationAndReloadsOnFetch() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = false)
        val existingObjId = UUID.randomUUID()
        val unloadedItemId = UUID.randomUUID()
        server.putServerItem(ServerItem(existingObjId, objectsId, "Existing Crate"))
        server.putServerItem(ServerItem(unloadedItemId, trashId, "UDP Unloaded Widget"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = false)

            session.fetchInventoryFolder(objectsId)
            session.fetchInventoryFolder(notecardsId)
            assertTrue(objectsId in session.inventory.value.loaded)
            assertEquals(1, session.inventory.value.folders[objectsId]?.version)
            server.fetchedFolderIds.clear()

            session.moveInventoryItemAsync(unloadedItemId, objectsId)

            val moveBody = sim.awaitPacket(Msg.MoveInventoryItem)
            val reader = WireReader(moveBody)
            reader.uuid() // agentId
            reader.uuid() // sessionId
            reader.bool() // stamp
            assertEquals(1, reader.u8())
            assertEquals(unloadedItemId, reader.uuid())
            assertEquals(objectsId, reader.uuid())
            // Reflect the UDP move on the mock fetch backend so the subsequent reload sees it.
            server.moveItemOnServer(unloadedItemId, objectsId, fallbackName = "UDP Unloaded Widget")

            val afterMove = session.inventory.value
            assertFalse("Loaded destination must be invalidated on unloaded UDP move", objectsId in afterMove.loaded)
            assertTrue("Unrelated loaded folder must remain loaded", notecardsId in afterMove.loaded)
            assertEquals(listOf(existingObjId), afterMove.items[objectsId].orEmpty().map { it.id })
            assertEquals(
                "UDP onUdpFolderMutated folder version increment must remain intact",
                2,
                afterMove.folders[objectsId]?.version,
            )

            session.fetchInventoryFolder(objectsId, force = false)
            assertEquals(listOf(objectsId), server.fetchedFolderIds.toList())
            assertTrue(objectsId in session.inventory.value.loaded)
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == unloadedItemId })
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun unloadedMoveIntoActiveOpenedFolderSchedulesNonBlockingAutoRefresh() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val existingObjId = UUID.randomUUID()
        val unloadedItemId = UUID.randomUUID()
        server.putServerItem(ServerItem(existingObjId, objectsId, "Existing Crate"))
        server.putServerItem(ServerItem(unloadedItemId, trashId, "Auto Refreshed Item"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // Open Objects last so lastOpenedFolderId == objectsId and objectsId in loaded.
            session.fetchInventoryFolder(objectsId)
            assertTrue(objectsId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            val refreshed = CompletableDeferred<Unit>()
            server.onFolderFetchCompleted[objectsId] = refreshed

            session.moveInventoryItemAsync(unloadedItemId, objectsId)

            withTimeout(5_000L) { refreshed.await() }
            val _ = session.inventory.awaitState(what = "auto-refreshed active folder with moved item") { inv ->
                objectsId in inv.loaded && inv.items[objectsId].orEmpty().any { it.id == unloadedItemId }
            }
            assertEquals(listOf(objectsId), server.fetchedFolderIds.toList())
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == existingObjId })
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun declinedAvatarOfferForUnloadedItemInvalidatesAndRefreshesLoadedActiveTrash() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val existingTrashItemId = UUID.randomUUID()
        val offeredItemId = UUID.randomUUID()
        server.putServerItem(ServerItem(existingTrashItemId, trashId, "Old Trash"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // Load Notecards first, then open Trash so Trash is active & pinned while Notecards can be evicted.
            session.fetchInventoryFolder(notecardsId)
            session.fetchInventoryFolder(trashId)
            session.setActiveInventoryPath(listOf(rootId, trashId))
            assertTrue(trashId in session.inventory.value.loaded)

            // Simulator delivers the offered item into Notecards (recording offer provenance),
            // then Notecards is evicted from RAM while Trash remains active and loaded.
            server.putServerItem(ServerItem(offeredItemId, notecardsId, "Declined Promo Flyer", assetType = 7, invType = 7))
            val bulkBody = WireWriter()
                .uuid(sim.agent)
                .uuid(UUID.randomUUID())
                .u8(0) // 0 folders
                .u8(1) // 1 item
                .uuid(offeredItemId)
                .u32(0L)
                .uuid(notecardsId)
                .uuid(sim.agent)
                .uuid(sim.agent)
                .uuid(Messages.NULL_UUID)
                .u32(0x7FFFFFFFL)
                .u32(0x7FFFFFFFL)
                .u32(0L)
                .u32(0L)
                .u32(0x7FFFFFFFL)
                .bool(false)
                .uuid(UUID.randomUUID())
                .u8(7)
                .u8(7)
                .u32(0L)
                .u8(0)
                .s32(0)
                .str1("Declined Promo Flyer")
                .str1("")
                .s32(1700000000)
                .u32(0L)
                .toByteArray()
            sim.inject(Outgoing(Msg.BulkUpdateInventory, bulkBody, true))
            val _ = session.inventory.awaitState(what = "delivered offered item in Notecards") { inv ->
                inv.findItem(offeredItemId) != null
            }
            val _ = session.trimInventoryMemory(aggressive = true)
            assertEquals("Offered item must be unloaded from RAM before decline", null, session.inventory.value.findItem(offeredItemId))
            assertTrue("Trash must remain loaded", trashId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            val trashRefreshed = CompletableDeferred<Unit>()
            server.onFolderFetchCompleted[trashId] = trashRefreshed

            val giver = UUID.randomUUID()
            val offerId = UUID.randomUUID()
            val offerBody = WireWriter()
                .uuid(giver)
                .uuid(UUID(0, 0))
                .bool(false)
                .uuid(sim.agent)
                .u32(0)
                .uuid(UUID(0, 0))
                .vec3(0f, 0f, 0f)
                .u8(0)
                .u8(ImDialog.INVENTORY_OFFERED)
                .uuid(offerId)
                .u32(1_765_000_000L)
                .str1("Promo Bot")
                .str2("Declined Promo Flyer")
                .bin2(Messages.encodeInventoryOfferBucket(assetType = 7, objectId = offeredItemId))
                .toByteArray()
            sim.inject(Outgoing(Msg.ImprovedInstantMessage, offerBody, true))
            val offer = session.offers.awaitStateValue(what = "incoming inventory offer") { list ->
                list.filterIsInstance<PendingOffer.InventoryOffer>().firstOrNull { it.id == offerId }
            }

            session.declineOffer(offer)

            withTimeout(5_000L) { trashRefreshed.await() }
            val _ = session.inventory.awaitState(what = "Trash reloaded with declined item") { inv ->
                trashId in inv.loaded && inv.items[trashId].orEmpty().any { it.id == offeredItemId }
            }
            assertTrue(session.inventory.value.items[trashId].orEmpty().any { it.id == existingTrashItemId })
            assertEquals(listOf(trashId), server.fetchedFolderIds.toList())
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun undoRestoreOfEvictedItemInvalidatesLoadedDestinationAndReloads() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val existingObjId = UUID.randomUUID()
        val trashedItemId = UUID.randomUUID()
        server.putServerItem(ServerItem(existingObjId, objectsId, "Kept Object"))
        server.putServerItem(ServerItem(trashedItemId, trashId, "Restored Object"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // Load Trash, then open Objects and Notecards and aggressively trim Trash from RAM.
            session.fetchInventoryFolder(trashId)
            assertNotNull(session.inventory.value.findItem(trashedItemId))
            session.fetchInventoryFolder(objectsId)
            session.fetchInventoryFolder(notecardsId)
            session.setActiveInventoryPath(listOf(rootId, objectsId, notecardsId))
            val evicted = session.trimInventoryMemory(aggressive = true)
            assertTrue("Expected Trash to be evicted from RAM", evicted >= 1)
            assertEquals(null, session.inventory.value.findItem(trashedItemId))
            assertTrue(objectsId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            // Undo trash action restores the now-unloaded item back into loaded Objects.
            session.moveInventoryItemAsync(trashedItemId, objectsId)

            assertFalse("Loaded restore destination must be invalidated", objectsId in session.inventory.value.loaded)
            assertEquals(listOf(existingObjId), session.inventory.value.items[objectsId].orEmpty().map { it.id })

            session.fetchInventoryFolder(objectsId, force = false)
            assertEquals(listOf(objectsId), server.fetchedFolderIds.toList())
            assertTrue(session.inventory.value.items[objectsId].orEmpty().any { it.id == trashedItemId })
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun bulkMoveAndBulkTrashOfUnloadedItemsCoalesceActiveDestinationRefreshToSingleFetch() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val bulkMoveIds = List(3) { UUID.randomUUID() }
        val bulkTrashIds = List(3) { UUID.randomUUID() }
        bulkMoveIds.forEachIndexed { idx, id ->
            server.putServerItem(ServerItem(id, notecardsId, "Bulk Move Item $idx"))
        }
        bulkTrashIds.forEachIndexed { idx, id ->
            server.putServerItem(ServerItem(id, notecardsId, "Bulk Trash Item $idx"))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // 1. Bulk move 3 unloaded items into active loaded Objects -> at most 1 reload after batch completes.
            session.fetchInventoryFolder(objectsId)
            assertTrue(objectsId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            val objectsRefreshed = CompletableDeferred<Unit>()
            server.onFolderFetchCompleted[objectsId] = objectsRefreshed

            val moveResult = session.moveInventoryTargetsBulkAsync(
                folderIds = emptyList(),
                itemIds = bulkMoveIds,
                destinationFolderId = objectsId,
            )
            assertEquals(3, moveResult.succeeded)
            assertEquals(0, moveResult.failed)

            withTimeout(5_000L) { objectsRefreshed.await() }
            val _ = session.inventory.awaitState(what = "Objects reloaded with all 3 bulk-moved items") { inv ->
                objectsId in inv.loaded && bulkMoveIds.all { id -> inv.items[objectsId].orEmpty().any { it.id == id } }
            }
            assertEquals(
                "Bulk move of 3 unloaded items must trigger exactly 1 destination folder reload",
                listOf(objectsId),
                server.fetchedFolderIds.toList(),
            )

            // 2. Bulk trash 3 unloaded items into active loaded Trash -> at most 1 reload after batch completes.
            session.fetchInventoryFolder(trashId)
            assertTrue(trashId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            val trashRefreshed = CompletableDeferred<Unit>()
            server.onFolderFetchCompleted[trashId] = trashRefreshed

            val trashResult = session.trashInventoryTargetsBulkAsync(
                folderIds = emptyList(),
                itemIds = bulkTrashIds,
            )
            assertEquals(3, trashResult.succeeded)
            assertEquals(0, trashResult.failed)

            withTimeout(5_000L) { trashRefreshed.await() }
            val _ = session.inventory.awaitState(what = "Trash reloaded with all 3 bulk-trashed items") { inv ->
                trashId in inv.loaded && bulkTrashIds.all { id -> inv.items[trashId].orEmpty().any { it.id == id } }
            }
            assertEquals(
                "Bulk trash of 3 unloaded items must trigger exactly 1 Trash folder reload",
                listOf(trashId),
                server.fetchedFolderIds.toList(),
            )
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun locallyLoadedItemMoveUpdatesInPlaceWithoutInvalidatingLoadedOrFetching() = runBlocking {
        val sim = FakeSim()
        val server = MockInventoryServer(sim.agent, enableAis = true)
        val loadedItemId = UUID.randomUUID()
        val existingObjId = UUID.randomUUID()
        server.putServerItem(ServerItem(loadedItemId, notecardsId, "Loaded Note", assetType = 7, invType = 7))
        server.putServerItem(ServerItem(existingObjId, objectsId, "Existing Crate"))

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http = server.http, scope = scope)
        try {
            connectAndAwaitCaps(session, sim, server, expectAis = true)

            // Load both source and destination; Objects is active (lastOpenedFolderId).
            session.fetchInventoryFolder(notecardsId)
            session.fetchInventoryFolder(objectsId)
            assertTrue(notecardsId in session.inventory.value.loaded)
            assertTrue(objectsId in session.inventory.value.loaded)
            server.fetchedFolderIds.clear()

            session.moveInventoryItemAsync(loadedItemId, objectsId)

            val afterMove = session.inventory.value
            assertTrue("Loaded destination must remain loaded on locally-loaded item move", objectsId in afterMove.loaded)
            assertTrue("Source folder must remain loaded", notecardsId in afterMove.loaded)
            assertFalse(afterMove.items[notecardsId].orEmpty().any { it.id == loadedItemId })
            assertTrue(afterMove.items[objectsId].orEmpty().any { it.id == loadedItemId })
            assertEquals(objectsId, afterMove.findItem(loadedItemId)?.parentId)
            assertTrue("Locally-loaded item move must not trigger a destination fetch", server.fetchedFolderIds.isEmpty())
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }
}
