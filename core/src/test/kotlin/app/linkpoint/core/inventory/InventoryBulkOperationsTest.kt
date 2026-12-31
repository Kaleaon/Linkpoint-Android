package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.inventoryRepository
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class InventoryBulkOperationsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val destFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val parentFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val childFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")
    private val siblingFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000cc")
    private val trashedParentId = UUID.fromString("00000000-0000-4000-8000-0000000000dd")
    private val trashedChildId = UUID.fromString("00000000-0000-4000-8000-0000000000ee")

    private val parentCopyItemId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val childNoCopyItemId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val siblingItemId = UUID.fromString("10000000-0000-4000-8000-000000000003")
    private val trashedItemId = UUID.fromString("10000000-0000-4000-8000-000000000004")
    private val trashedChildItemId = UUID.fromString("10000000-0000-4000-8000-000000000005")

    private val recipientId = UUID.fromString("22222222-3333-4444-5555-666666666666")

    private fun skeletonFolders() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(destFolderId, rootId, "Archive", -1, 1),
        InventoryFolder(parentFolderId, rootId, "Projects", -1, 1),
        InventoryFolder(childFolderId, parentFolderId, "Drafts", -1, 1),
        InventoryFolder(siblingFolderId, rootId, "Reference", -1, 1),
        InventoryFolder(trashedParentId, trashId, "Old Projects", -1, 1),
        InventoryFolder(trashedChildId, trashedParentId, "Old Drafts", -1, 1),
    )

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Bulk",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeletonFolders(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private data class RecordedHttpCall(val method: String, val url: String, val body: String?)

    private fun buildTestHttp(calls: MutableList<RecordedHttpCall>): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8))
            return when {
                url == "https://sim.test/seed" -> {
                    val caps = mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/inv",
                        "InventoryAPIv3" to "https://sim.test/ais",
                    )
                    HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }

                url == "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = when (folderId) {
                        parentFolderId -> listOf(
                            mapOf(
                                "item_id" to parentCopyItemId,
                                "parent_id" to parentFolderId,
                                "name" to "Design Doc",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        )

                        childFolderId -> listOf(
                            mapOf(
                                "item_id" to childNoCopyItemId,
                                "parent_id" to childFolderId,
                                "name" to "Unique Key",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt(),
                                ),
                            ),
                        )

                        siblingFolderId -> listOf(
                            mapOf(
                                "item_id" to siblingItemId,
                                "parent_id" to siblingFolderId,
                                "name" to "Loose Note",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        )

                        trashId -> listOf(
                            mapOf(
                                "item_id" to trashedItemId,
                                "parent_id" to trashId,
                                "name" to "Discarded Note",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        )

                        trashedChildId -> listOf(
                            mapOf(
                                "item_id" to trashedChildItemId,
                                "parent_id" to trashedChildId,
                                "name" to "Nested Trash Note",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        )

                        else -> emptyList()
                    }
                    val categories = skeletonFolders()
                        .filter { it.parentId == folderId }
                        .map {
                            mapOf(
                                "category_id" to it.id,
                                "parent_id" to folderId,
                                "name" to it.name,
                                "type_default" to it.typeDefault,
                                "version" to it.version,
                            )
                        }
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to UUID.randomUUID(),
                                "version" to 1,
                                "descendents" to categories.size + items.size,
                                "categories" to categories,
                                "items" to items,
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                url.startsWith("https://sim.test/ais/") -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    @Test
    fun pruneSelectedDescendantsDropsCoveredFoldersAndItemsWhilePreservingSiblingsAndUnknowns() {
        val folders = skeletonFolders().associateBy { it.id }
        val parentItem = InventoryItem(parentCopyItemId, parentFolderId, "Parent Note", 7, 7, "", UUID.randomUUID())
        val childItem = InventoryItem(childNoCopyItemId, childFolderId, "Child Note", 7, 7, "", UUID.randomUUID())
        val siblingItem = InventoryItem(siblingItemId, siblingFolderId, "Sibling Note", 7, 7, "", UUID.randomUUID())
        val unknownFolderId = UUID.fromString("99999999-0000-4000-8000-000000000001")
        val unknownItemId = UUID.fromString("99999999-0000-4000-8000-000000000002")

        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                parentFolderId to listOf(parentItem),
                childFolderId to listOf(childItem),
                siblingFolderId to listOf(siblingItem),
            ),
        )

        val (prunedFolders, prunedItems) = state.pruneSelectedDescendants(
            folderIds = listOf(childFolderId, parentFolderId, parentFolderId, unknownFolderId),
            itemIds = listOf(parentCopyItemId, childNoCopyItemId, siblingItemId, siblingItemId, unknownItemId),
        )

        assertEquals(listOf(parentFolderId, unknownFolderId), prunedFolders)
        assertEquals(listOf(siblingItemId, unknownItemId), prunedItems)
    }

    @Test
    fun pruneSelectedDescendantsIsCycleSafe() {
        val cycleA = UUID.fromString("88888888-0000-4000-8000-000000000001")
        val cycleB = UUID.fromString("88888888-0000-4000-8000-000000000002")
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                cycleA to InventoryFolder(cycleA, cycleB, "A", -1, 1),
                cycleB to InventoryFolder(cycleB, cycleA, "B", -1, 1),
            ),
        )
        val (prunedFolders, prunedItems) = state.pruneSelectedDescendants(listOf(cycleA), emptyList())
        assertEquals(listOf(cycleA), prunedFolders)
        assertTrue(prunedItems.isEmpty())

        val (cyclePairFolders, cyclePairItems) = state.pruneSelectedDescendants(listOf(cycleA, cycleB), emptyList())
        assertEquals(listOf(cycleB), cyclePairFolders)
        assertTrue(cyclePairItems.isEmpty())
    }

    @Test
    fun bulkMoveAndTrashPruneDescendantsAndKeepNestedHierarchyIntact(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)
                session.fetchInventoryFolder(childFolderId)
                calls.clear()

                val progressEvents = mutableListOf<Pair<Int, Int>>()
                val moveResult = session.moveInventoryTargetsBulkAsync(
                    folderIds = listOf(parentFolderId, childFolderId),
                    itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                    destinationFolderId = destFolderId,
                    onProgress = { done, total -> progressEvents += done to total },
                )

                assertTrue("move failed: ${moveResult.errors}", moveResult.allSucceeded)
                assertEquals(1, moveResult.succeeded)
                assertEquals(listOf(1 to 1), progressEvents)
                val aisMoves = calls.filter { it.url.startsWith("https://sim.test/ais/") }
                assertEquals("Only the top-level ancestor folder should be moved", 1, aisMoves.size)
                assertEquals(destFolderId, session.inventory.value.folders[parentFolderId]?.parentId)
                assertEquals(parentFolderId, session.inventory.value.folders[childFolderId]?.parentId)
                assertEquals(childFolderId, session.inventory.value.findItem(childNoCopyItemId)?.parentId)

                calls.clear()
                val trashResult = session.trashInventoryTargetsBulkAsync(
                    folderIds = listOf(parentFolderId, childFolderId),
                    itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                )
                assertTrue(trashResult.allSucceeded)
                assertEquals(1, trashResult.succeeded)
                assertEquals(1, calls.count { it.url.startsWith("https://sim.test/ais/") })
                assertEquals(trashId, session.inventory.value.folders[parentFolderId]?.parentId)
                assertEquals(parentFolderId, session.inventory.value.folders[childFolderId]?.parentId)
                assertEquals(childFolderId, session.inventory.value.findItem(childNoCopyItemId)?.parentId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkRestoreAndPermanentDeletePruneDescendantsAndUpdateLocalState(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(trashId)
                session.fetchInventoryFolder(trashedChildId)
                calls.clear()

                val restoreResult = session.restoreInventoryTargetsBulkAsync(
                    folderIds = listOf(trashedParentId, trashedChildId),
                    itemIds = listOf(trashedChildItemId, trashedItemId),
                )
                assertTrue("restore failed: ${restoreResult.errors}", restoreResult.allSucceeded)
                assertEquals(2, restoreResult.succeeded)
                assertEquals(rootId, session.inventory.value.folders[trashedParentId]?.parentId)
                assertEquals(trashedParentId, session.inventory.value.folders[trashedChildId]?.parentId)
                assertEquals(notecardsId, session.inventory.value.findItem(trashedItemId)?.parentId)
                assertEquals(trashedChildId, session.inventory.value.findItem(trashedChildItemId)?.parentId)

                calls.clear()
                val deleteResult = session.deleteInventoryTargetsPermanentlyBulkAsync(
                    folderIds = listOf(trashedParentId, trashedChildId),
                    itemIds = listOf(trashedChildItemId, trashedItemId),
                )
                assertTrue(deleteResult.allSucceeded)
                assertEquals(2, deleteResult.succeeded)
                assertEquals(2, calls.count { it.method == "DELETE" && it.url.startsWith("https://sim.test/ais/") })
                assertNull(session.inventory.value.folders[trashedParentId])
                assertNull(session.inventory.value.folders[trashedChildId])
                assertNull(session.inventory.value.findItem(trashedChildItemId))
                assertNull(session.inventory.value.findItem(trashedItemId))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkTrashAndPermanentDeleteBatchCofFolderLinkCleanupOnce(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val outfitAId = UUID.fromString("00000000-0000-4000-8000-0000000001a1")
        val outfitBId = UUID.fromString("00000000-0000-4000-8000-0000000001a2")
        val outfitACofLinkId = UUID.fromString("35000000-0000-4000-8000-0000000001a1")
        val outfitBCofLinkId = UUID.fromString("35000000-0000-4000-8000-0000000001a2")

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val baseHttp = buildTestHttp(calls)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                override suspend fun request(
                    method: String,
                    url: String,
                    body: ByteArray?,
                    contentType: String?,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    if (url == "https://sim.test/inv") {
                        val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                        val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                        if (folderId == cofId) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8))
                            val cofItems = listOf(
                                mapOf(
                                    "item_id" to outfitACofLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Outfit A",
                                    "type" to ViewerSession.AT_LINK_FOLDER,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "asset_id" to outfitAId,
                                ),
                                mapOf(
                                    "item_id" to outfitBCofLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Outfit B",
                                    "type" to ViewerSession.AT_LINK_FOLDER,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "asset_id" to outfitBId,
                                ),
                            )
                            val resp = mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to cofId,
                                        "owner_id" to UUID(0, 1),
                                        "version" to 1,
                                        "descendents" to cofItems.size,
                                        "categories" to emptyList<Any>(),
                                        "items" to cofItems,
                                    ),
                                ),
                            )
                            return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                        }
                    }
                    return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                }
            }
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val login = buildLogin(sim, "https://sim.test/seed").copy(
                    inventorySkeleton = skeletonFolders() + listOf(
                        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        InventoryFolder(outfitAId, rootId, "Outfit A", 47, 1),
                        InventoryFolder(outfitBId, rootId, "Outfit B", 47, 1),
                    ),
                )
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(cofId)
                assertEquals(outfitAId, session.activeBaseOutfitFolderId())
                calls.clear()

                // Bulk trash Outfit A + an unrelated sibling folder: reconciles COF once and removes Outfit A's link.
                val trashResult = session.trashInventoryTargetsBulkAsync(
                    folderIds = listOf(outfitAId, siblingFolderId),
                    itemIds = emptyList(),
                )
                assertTrue("bulk trash failed: ${trashResult.errors}", trashResult.allSucceeded)
                assertEquals(2, trashResult.succeeded)
                assertEquals(
                    1,
                    calls.count { it.method == "DELETE" && it.url == "https://sim.test/ais/item/$outfitACofLinkId" },
                )
                assertTrue(session.inventory.value.items[cofId].orEmpty().none { it.id == outfitACofLinkId })
                assertEquals(outfitBId, session.activeBaseOutfitFolderId())

                // Bulk permanent delete Outfit B + destFolderId: reconciles COF once and removes Outfit B's link.
                calls.clear()
                val deleteResult = session.deleteInventoryTargetsPermanentlyBulkAsync(
                    folderIds = listOf(outfitBId, destFolderId),
                    itemIds = emptyList(),
                )
                assertTrue("bulk delete failed: ${deleteResult.errors}", deleteResult.allSucceeded)
                assertEquals(2, deleteResult.succeeded)
                assertEquals(
                    1,
                    calls.count { it.method == "DELETE" && it.url == "https://sim.test/ais/item/$outfitBCofLinkId" },
                )
                assertTrue(session.inventory.value.items[cofId].orEmpty().none { it.id == outfitBCofLinkId })
                assertNull(session.activeBaseOutfitFolderId())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun shareItemAndFolderRejectSelfOrTrashAndRemoveNoCopyItemsLocally(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)
                session.fetchInventoryFolder(childFolderId)
                session.fetchInventoryFolder(trashId)

                // Reject self-recipient and trashed item/folder
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryItem(parentCopyItemId, sim.agent, "Self")
                }
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryItem(trashedItemId, recipientId, "Friend")
                }
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryFolder(parentFolderId, sim.agent, "Self")
                }
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryFolder(trashedParentId, recipientId, "Friend")
                }

                // Bulk share of parent folder + descendants only sends one offer for parentFolderId
                // and removes the no-copy item in childFolderId while keeping the copyable item in parentFolderId.
                assertNotNull(session.inventory.value.findItem(childNoCopyItemId))
                assertNotNull(session.inventory.value.findItem(parentCopyItemId))

                val shareResult = session.shareInventoryTargetsBulkAsync(
                    folderIds = listOf(parentFolderId, childFolderId),
                    itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                    recipientId = recipientId,
                    recipientName = "Friend",
                )
                assertTrue("share failed: ${shareResult.errors}", shareResult.allSucceeded)
                assertEquals(1, shareResult.succeeded)
                assertNull("No-copy descendant must be removed from local inventory", session.inventory.value.findItem(childNoCopyItemId))
                assertNotNull("Copyable descendant must remain in local inventory", session.inventory.value.findItem(parentCopyItemId))

                val offers = sim.awaitState(what = "INVENTORY_OFFERED IM") { s ->
                    val matched = s.packets.filter { (msgId, pktBody) ->
                        if (msgId != Msg.ImprovedInstantMessage) return@filter false
                        val r = WireReader(pktBody)
                        r.uuid()
                        r.uuid() // AgentData
                        r.bool() // fromGroup
                        val toId = r.uuid()
                        r.u32()
                        r.uuid()
                        r.vec3()
                        r.u8()
                        val dialog = r.u8()
                        toId == recipientId && dialog == ImDialog.INVENTORY_OFFERED
                    }
                    if (matched.isNotEmpty()) matched else null
                }
                assertEquals(1, offers.size)
                val r = WireReader(offers.single().second)
                r.uuid()
                r.uuid()
                r.bool()
                r.uuid()
                r.u32()
                r.uuid()
                r.vec3()
                r.u8()
                r.u8()
                r.uuid()
                r.u32()
                r.str1() // fromName
                assertEquals("Projects", r.str2())
                val parsedBucket = Messages.parseInventoryOfferBucket(r.bin2())
                assertEquals(8, parsedBucket.assetType)
                assertEquals(parentFolderId, parsedBucket.objectId)

                // Direct share of a single no-copy item removes it immediately
                session.fetchInventoryFolder(childFolderId, force = true)
                assertNotNull(session.inventory.value.findItem(childNoCopyItemId))
                val _ = session.shareInventoryItem(childNoCopyItemId, recipientId, "Friend")
                assertNull("Shared no-copy item must be removed from local inventory", session.inventory.value.findItem(childNoCopyItemId))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun shareInventoryFolderRejectsLinksAndNonTransferableDescendantsWithoutSendingOffer(): Unit = runBlocking {
        val linkParentId = UUID.fromString("00000000-0000-4000-8000-0000000000f1")
        val linkChildId = UUID.fromString("00000000-0000-4000-8000-0000000000f2")
        val noTransferParentId = UUID.fromString("00000000-0000-4000-8000-0000000000f3")
        val noTransferChildId = UUID.fromString("00000000-0000-4000-8000-0000000000f4")
        val linkItemId = UUID.fromString("10000000-0000-4000-8000-0000000000f1")
        val noTransferNoCopyItemId = UUID.fromString("10000000-0000-4000-8000-0000000000f2")

        val extraFolders = skeletonFolders() + listOf(
            InventoryFolder(linkParentId, rootId, "With Link", -1, 1),
            InventoryFolder(linkChildId, linkParentId, "Link Sub", -1, 1),
            InventoryFolder(noTransferParentId, rootId, "With NoTrans", -1, 1),
            InventoryFolder(noTransferChildId, noTransferParentId, "NoTrans Sub", -1, 1),
        )

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = when (folderId) {
                        linkChildId -> listOf(
                            mapOf(
                                "item_id" to linkItemId,
                                "parent_id" to linkChildId,
                                "name" to "Shortcut",
                                "type" to 24,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to parentCopyItemId,
                                "permissions" to mapOf(
                                    "owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt(),
                                ),
                            ),
                        )

                        noTransferChildId -> listOf(
                            mapOf(
                                "item_id" to noTransferNoCopyItemId,
                                "parent_id" to noTransferChildId,
                                "name" to "Locked Trophy",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to 0,
                                ),
                            ),
                        )

                        else -> emptyList()
                    }
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to UUID.randomUUID(),
                                "version" to 1,
                                "descendents" to items.size,
                                "categories" to emptyList<Map<String, Any>>(),
                                "items" to items,
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = extraFolders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }
                session.fetchInventoryFolder(linkChildId)
                session.fetchInventoryFolder(noTransferChildId)

                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryFolder(linkParentId, recipientId, "Friend")
                }
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    val _ = session.shareInventoryFolder(noTransferParentId, recipientId, "Friend")
                }

                // Wait briefly to ensure no UDP offer packet was sent.
                delay(100)
                val offerCount = sim.packets.count { (msgId, pktBody) ->
                    if (msgId != Msg.ImprovedInstantMessage) return@count false
                    val r = WireReader(pktBody)
                    r.uuid()
                    r.uuid()
                    r.bool()
                    val toId = r.uuid()
                    r.u32()
                    r.uuid()
                    r.vec3()
                    r.u8()
                    val dialog = r.u8()
                    toId == recipientId && dialog == ImDialog.INVENTORY_OFFERED
                }
                assertEquals(0, offerCount)
                assertNotNull(session.inventory.value.findItem(linkItemId))
                assertNotNull(session.inventory.value.findItem(noTransferNoCopyItemId))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun shareInventoryFolderRejectsUnloadedSubtreeWithoutSendingOffer(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }
                // Load only the parent folder, leaving childFolderId unloaded.
                session.fetchInventoryFolder(parentFolderId)
                assertTrue(parentFolderId in session.inventory.value.loaded)
                assertFalse(childFolderId in session.inventory.value.loaded)

                val _ = assertThrows(IllegalStateException::class.java) {
                    val _ = session.shareInventoryFolder(parentFolderId, recipientId, "Friend")
                }

                delay(100)
                val offerCount = countInventoryOffersTo(sim, recipientId)
                assertEquals(0, offerCount)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchInventorySubtreeAsyncIterativelyLoadsNestedAndNewlyDiscoveredSubfolders(): Unit = runBlocking {
        val topId = UUID.fromString("00000000-0000-4000-8000-0000000001a1")
        val midId = UUID.fromString("00000000-0000-4000-8000-0000000001a2")
        val discoveredLeafId = UUID.fromString("00000000-0000-4000-8000-0000000001a3")
        val leafItemId = UUID.fromString("10000000-0000-4000-8000-0000000001a3")
        val fetchedOrder = CopyOnWriteArrayList<UUID>()

        val extraFolders = skeletonFolders() + listOf(
            InventoryFolder(topId, rootId, "Top", -1, 1),
            InventoryFolder(midId, topId, "Middle", -1, 1),
        )

        val http = buildSubtreeHttp(
            knownFolders = extraFolders,
            onFolderRequest = { folderId ->
                fetchedOrder.add(folderId)
                when (folderId) {
                    midId -> Pair(
                        listOf(
                            mapOf(
                                "category_id" to discoveredLeafId,
                                "parent_id" to midId,
                                "name" to "Discovered Leaf",
                                "type_default" to -1,
                                "version" to 1,
                            ),
                        ),
                        emptyList(),
                    )

                    discoveredLeafId -> Pair(
                        emptyList(),
                        listOf(
                            mapOf(
                                "item_id" to leafItemId,
                                "parent_id" to discoveredLeafId,
                                "name" to "Deep Item",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf(
                                    "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                ),
                            ),
                        ),
                    )

                    else -> Pair(emptyList(), emptyList())
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = extraFolders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }

                session.fetchInventorySubtreeAsync(topId)

                val loaded = session.inventory.value.loaded
                assertTrue(topId in loaded)
                assertTrue(midId in loaded)
                assertTrue(discoveredLeafId in loaded)
                assertNotNull(session.inventory.value.findItem(leafItemId))
                assertTrue(fetchedOrder.containsAll(listOf(topId, midId, discoveredLeafId)))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun shareInventoryFolderAsyncLoadsUnloadedSubtreeValidatesAndFailsClosed(): Unit = runBlocking {
        val linkParentId = UUID.fromString("00000000-0000-4000-8000-0000000002a1")
        val linkChildId = UUID.fromString("00000000-0000-4000-8000-0000000002a2")
        val noTransParentId = UUID.fromString("00000000-0000-4000-8000-0000000002b1")
        val noTransChildId = UUID.fromString("00000000-0000-4000-8000-0000000002b2")
        val failingParentId = UUID.fromString("00000000-0000-4000-8000-0000000002c1")
        val failingChildId = UUID.fromString("00000000-0000-4000-8000-0000000002c2")
        val validParentId = UUID.fromString("00000000-0000-4000-8000-0000000002d1")
        val validChildId = UUID.fromString("00000000-0000-4000-8000-0000000002d2")

        val linkItemId = UUID.fromString("10000000-0000-4000-8000-0000000002a2")
        val noTransItemId = UUID.fromString("10000000-0000-4000-8000-0000000002b2")
        val validNoCopyItemId = UUID.fromString("10000000-0000-4000-8000-0000000002d2")

        val extraFolders = skeletonFolders() + listOf(
            InventoryFolder(linkParentId, rootId, "Unloaded Link Parent", -1, 1),
            InventoryFolder(linkChildId, linkParentId, "Unloaded Link Child", -1, 1),
            InventoryFolder(noTransParentId, rootId, "Unloaded NoTrans Parent", -1, 1),
            InventoryFolder(noTransChildId, noTransParentId, "Unloaded NoTrans Child", -1, 1),
            InventoryFolder(failingParentId, rootId, "Failing Parent", -1, 1),
            InventoryFolder(failingChildId, failingParentId, "Failing Child", -1, 1),
            InventoryFolder(validParentId, rootId, "Valid Parent", -1, 1),
            InventoryFolder(validChildId, validParentId, "Valid Child", -1, 1),
        )

        val http = buildSubtreeHttp(
            knownFolders = extraFolders,
            failingFolderIds = setOf(failingChildId),
            onFolderRequest = { folderId ->
                when (folderId) {
                    linkChildId -> Pair(
                        emptyList(),
                        listOf(
                            mapOf(
                                "item_id" to linkItemId,
                                "parent_id" to linkChildId,
                                "name" to "Nested Shortcut",
                                "type" to 24,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to parentCopyItemId,
                                "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt()),
                            ),
                        ),
                    )

                    noTransChildId -> Pair(
                        emptyList(),
                        listOf(
                            mapOf(
                                "item_id" to noTransItemId,
                                "parent_id" to noTransChildId,
                                "name" to "Locked Prize",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_COPY.toInt()),
                            ),
                        ),
                    )

                    validChildId -> Pair(
                        emptyList(),
                        listOf(
                            mapOf(
                                "item_id" to validNoCopyItemId,
                                "parent_id" to validChildId,
                                "name" to "Rare Voucher",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "",
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt()),
                            ),
                        ),
                    )

                    else -> Pair(emptyList(), emptyList())
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = extraFolders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }

                // 1. Unloaded subfolder with link is fetched and blocked.
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    runBlocking {
                        val _ = session.shareInventoryFolderAsync(linkParentId, recipientId, "Friend")
                    }
                }
                // 2. Unloaded subfolder with non-transferable item is fetched and blocked.
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    runBlocking {
                        val _ = session.shareInventoryFolderAsync(noTransParentId, recipientId, "Friend")
                    }
                }
                // 3. Subfolder fetch failure fails closed without sending any offer.
                val _ = assertThrows(Exception::class.java) {
                    runBlocking {
                        val _ = session.shareInventoryFolderAsync(failingParentId, recipientId, "Friend")
                    }
                }

                delay(100)
                assertEquals(0, countInventoryOffersTo(sim, recipientId))

                // 4. Bulk share with one valid unloaded folder and one invalid unloaded folder
                //    sends only the valid folder offer and reports the invalid folder as failed.
                val bulkResult = session.shareInventoryTargetsBulkAsync(
                    folderIds = listOf(validParentId, noTransParentId),
                    itemIds = emptyList(),
                    recipientId = recipientId,
                    recipientName = "Friend",
                )
                assertEquals(1, bulkResult.succeeded)
                assertEquals(1, bulkResult.failed)
                assertTrue(noTransParentId in bulkResult.failedIds)
                assertNull(
                    "No-copy item inside prefetched valid folder must be removed locally after share",
                    session.inventory.value.findItem(validNoCopyItemId),
                )

                val offers = sim.awaitState(what = "single valid INVENTORY_OFFERED IM") { s ->
                    val matched = s.packets.filter { (msgId, pktBody) ->
                        isInventoryOfferTo(msgId, pktBody, recipientId)
                    }
                    if (matched.isNotEmpty()) matched else null
                }
                assertEquals(1, offers.size)
                val r = WireReader(offers.single().second)
                r.uuid()
                r.uuid()
                r.bool()
                r.uuid()
                r.u32()
                r.uuid()
                r.vec3()
                r.u8()
                r.u8()
                r.uuid()
                r.u32()
                r.str1()
                assertEquals("Valid Parent", r.str2())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun shareInventoryFolderAndAsyncThrowIllegalStateOnDisconnectNullCircuitOrLogin(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }
                session.fetchInventorySubtreeAsync(parentFolderId)

                val circuitField = ViewerSession::class.java.getDeclaredField("circuit").apply {
                    isAccessible = true
                }
                val loginField = ViewerSession::class.java.getDeclaredField("login").apply {
                    isAccessible = true
                }
                val originalCircuit = circuitField.get(session)
                val originalLogin = loginField.get(session)

                // Null circuit during disconnect transition must throw IllegalStateException, not NPE.
                circuitField.set(session, null)
                val _ = assertThrows(IllegalStateException::class.java) {
                    val _ = session.shareInventoryFolder(parentFolderId, recipientId, "Friend")
                }
                val _ = assertThrows(IllegalStateException::class.java) {
                    runBlocking {
                        val _ = session.shareInventoryFolderAsync(parentFolderId, recipientId, "Friend")
                    }
                }

                // Restore circuit and null out login to simulate partial teardown.
                circuitField.set(session, originalCircuit)
                loginField.set(session, null)
                val _ = assertThrows(IllegalStateException::class.java) {
                    val _ = session.shareInventoryFolder(parentFolderId, recipientId, "Friend")
                }
                val _ = assertThrows(IllegalStateException::class.java) {
                    runBlocking {
                        val _ = session.shareInventoryFolderAsync(parentFolderId, recipientId, "Friend")
                    }
                }

                // Restore login before cleanup.
                loginField.set(session, originalLogin)
            } finally {
                scope.cancel()
            }
        }
    }

    private fun isInventoryOfferTo(msgId: Int, pktBody: ByteArray, targetRecipientId: UUID): Boolean {
        if (msgId != Msg.ImprovedInstantMessage) return false
        val r = WireReader(pktBody)
        r.uuid()
        r.uuid()
        r.bool()
        val toId = r.uuid()
        r.u32()
        r.uuid()
        r.vec3()
        r.u8()
        val dialog = r.u8()
        return toId == targetRecipientId && dialog == ImDialog.INVENTORY_OFFERED
    }

    private fun countInventoryOffersTo(sim: FakeSim, targetRecipientId: UUID): Int = sim.packets.count { (msgId, pktBody) -> isInventoryOfferTo(msgId, pktBody, targetRecipientId) }

    private fun buildSubtreeHttp(
        knownFolders: List<InventoryFolder> = emptyList(),
        failingFolderIds: Set<UUID> = emptySet(),
        onFolderRequest: (UUID) -> Pair<List<Map<String, Any>>, List<Map<String, Any>>>,
    ): Http = object : Http {
        private val childrenByParent = knownFolders.groupBy { it.parentId }

        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when (url) {
            "https://sim.test/seed" -> HttpResponse(
                200,
                Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
            )

            "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val requested = (req["folders"] as List<*>).map { entry ->
                    (entry as Map<*, *>)["folder_id"] as UUID
                }
                val bad = requested.filter { it in failingFolderIds }
                val good = requested.filter { it !in failingFolderIds }
                val folders = good.map { fid ->
                    val knownChildren = childrenByParent[fid].orEmpty().map { child ->
                        mapOf<String, Any>(
                            "category_id" to child.id,
                            "parent_id" to fid,
                            "name" to child.name,
                            "type_default" to child.typeDefault,
                            "version" to child.version,
                        )
                    }
                    val (extraCategories, items) = onFolderRequest(fid)
                    val categories = knownChildren + extraCategories
                    mapOf(
                        "folder_id" to fid,
                        "owner_id" to UUID.randomUUID(),
                        "version" to 1,
                        "descendents" to (categories.size + items.size),
                        "categories" to categories,
                        "items" to items,
                    )
                }
                val badFolders = bad.map { fid ->
                    mapOf(
                        "folder_id" to fid,
                        "error" to "Simulated inventory service error",
                    )
                }
                val resp = buildMap<String, Any> {
                    put("folders", folders)
                    if (badFolders.isNotEmpty()) {
                        put("bad_folders", badFolders)
                    }
                }
                HttpResponse(200, Llsd.toXml(resp).toByteArray())
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun buildBulkItemsHttp(
        folderItems: Map<UUID, List<UUID>>,
        includeAisCap: Boolean = true,
        onAisRequest: suspend (method: String, url: String) -> HttpResponse = { _, _ ->
            HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
        },
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when {
            url == "https://sim.test/seed" -> {
                val caps = LinkedHashMap<String, String>()
                caps["FetchInventoryDescendents2"] = "https://sim.test/inv"
                if (includeAisCap) {
                    caps["InventoryAPIv3"] = "https://sim.test/ais"
                }
                HttpResponse(200, Llsd.toXml(caps).toByteArray())
            }

            url == "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                val items = folderItems[folderId].orEmpty().mapIndexed { idx, itemId ->
                    mapOf(
                        "item_id" to itemId,
                        "parent_id" to folderId,
                        "name" to "Bulk Item $idx",
                        "type" to 7,
                        "inv_type" to 7,
                        "desc" to "",
                        "asset_id" to UUID.randomUUID(),
                        "permissions" to mapOf(
                            "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                        ),
                    )
                }
                val categories = skeletonFolders()
                    .filter { it.parentId == folderId }
                    .map {
                        mapOf(
                            "category_id" to it.id,
                            "parent_id" to folderId,
                            "name" to it.name,
                            "type_default" to it.typeDefault,
                            "version" to it.version,
                        )
                    }
                val resp = mapOf(
                    "folders" to listOf(
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID.randomUUID(),
                            "version" to 1,
                            "descendents" to categories.size + items.size,
                            "categories" to categories,
                            "items" to items,
                        ),
                    ),
                )
                HttpResponse(200, Llsd.toXml(resp).toByteArray())
            }

            url.startsWith("https://sim.test/ais/") -> onAisRequest(method, url)

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    @Test
    fun bulkAisMutationsRunConcurrentlyWithBoundedConcurrencyAndSpeedup(): Unit = runBlocking {
        val itemCount = 24
        val rttMs = 50L
        val itemIds = List(itemCount) { idx ->
            UUID.fromString("30000000-0000-4000-8000-%012x".format(idx + 1))
        }
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val http = buildBulkItemsHttp(
            folderItems = mapOf(parentFolderId to itemIds),
            includeAisCap = true,
            onAisRequest = { _, _ ->
                val cur = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(cur, ::maxOf)
                try {
                    delay(rttMs)
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)

                // 1. Bulk move: 24 items at 50 ms RTT -> ~4 waves (~200-250 ms) vs 1200 ms sequential
                val moveProgress = mutableListOf<Pair<Int, Int>>()
                val moveStartNs = System.nanoTime()
                val moveResult = session.moveInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                    destinationFolderId = destFolderId,
                    onProgress = { done, total -> moveProgress += done to total },
                )
                val moveElapsedMs = (System.nanoTime() - moveStartNs) / 1_000_000L

                assertTrue("move failed: ${moveResult.errors}", moveResult.allSucceeded)
                assertEquals(itemCount, moveResult.succeeded)
                assertEquals(ViewerSession.AIS_BULK_CONCURRENCY, peakInFlight.get())
                assertEquals((1..itemCount).map { it to itemCount }, moveProgress)
                assertTrue(
                    "Expected concurrent move speedup (< 700 ms for 24x50 ms), got ${moveElapsedMs}ms",
                    moveElapsedMs < 700L,
                )
                for (id in itemIds) {
                    assertEquals(destFolderId, session.inventory.value.findItem(id)?.parentId)
                }

                // 2. Bulk trash: verify bounded concurrency = 6
                peakInFlight.set(0)
                val trashResult = session.trashInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                )
                assertTrue("trash failed: ${trashResult.errors}", trashResult.allSucceeded)
                assertEquals(itemCount, trashResult.succeeded)
                assertEquals(ViewerSession.AIS_BULK_CONCURRENCY, peakInFlight.get())
                for (id in itemIds) {
                    assertEquals(trashId, session.inventory.value.findItem(id)?.parentId)
                }

                // 3. Bulk restore: verify bounded concurrency = 6
                peakInFlight.set(0)
                val restoreResult = session.restoreInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                )
                assertTrue("restore failed: ${restoreResult.errors}", restoreResult.allSucceeded)
                assertEquals(itemCount, restoreResult.succeeded)
                assertEquals(ViewerSession.AIS_BULK_CONCURRENCY, peakInFlight.get())
                for (id in itemIds) {
                    assertEquals(notecardsId, session.inventory.value.findItem(id)?.parentId)
                }

                // 4. Bulk permanent delete: verify bounded concurrency = 6
                peakInFlight.set(0)
                val deleteResult = session.deleteInventoryTargetsPermanentlyBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                )
                assertTrue("delete failed: ${deleteResult.errors}", deleteResult.allSucceeded)
                assertEquals(itemCount, deleteResult.succeeded)
                assertEquals(ViewerSession.AIS_BULK_CONCURRENCY, peakInFlight.get())
                for (id in itemIds) {
                    assertNull(session.inventory.value.findItem(id))
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkMutationsThrottleSequentiallyWhenAisUnavailable(): Unit = runBlocking {
        val itemCount = 5
        val itemIds = List(itemCount) { idx ->
            UUID.fromString("31000000-0000-4000-8000-%012x".format(idx + 1))
        }
        val http = buildBulkItemsHttp(
            folderItems = mapOf(parentFolderId to itemIds),
            includeAisCap = false,
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }
                session.fetchInventoryFolder(parentFolderId)

                val progress = mutableListOf<Pair<Int, Int>>()
                val startNs = System.nanoTime()
                val result = session.moveInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                    destinationFolderId = destFolderId,
                    onProgress = { done, total -> progress += done to total },
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

                assertTrue("UDP bulk move failed: ${result.errors}", result.allSucceeded)
                assertEquals(itemCount, result.succeeded)
                assertEquals((1..itemCount).map { it to itemCount }, progress)
                val expectedMinMs = (itemCount - 1) * ViewerSession.UDP_BULK_THROTTLE_MS - 25L
                assertTrue(
                    "Expected sequential UDP throttling (>= ${expectedMinMs}ms), got ${elapsedMs}ms",
                    elapsedMs >= expectedMinMs,
                )
                val udpMoves = sim.awaitState(what = "MoveInventoryItem UDP packets") { s ->
                    val matched = s.packets.filter { it.first == Msg.MoveInventoryItem }
                    if (matched.size >= itemCount) matched else null
                }
                assertEquals(itemCount, udpMoves.size)
                for (id in itemIds) {
                    assertEquals(destFolderId, session.inventory.value.findItem(id)?.parentId)
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkMutationsSerializeUdpFallbackWhenAisDisablesMidBatch(): Unit = runBlocking {
        val itemCount = 12
        val itemIds = List(itemCount) { idx ->
            UUID.fromString("32000000-0000-4000-8000-%012x".format(idx + 1))
        }
        val aisAttempts = AtomicInteger(0)
        val initialWaveStarted = CompletableDeferred<Unit>()
        val releaseSuccessfulResponses = CompletableDeferred<Unit>()
        val http = buildBulkItemsHttp(
            folderItems = mapOf(parentFolderId to itemIds),
            includeAisCap = true,
            onAisRequest = { _, _ ->
                val attempt = aisAttempts.incrementAndGet()
                if (attempt == ViewerSession.AIS_BULK_CONCURRENCY) {
                    val _ = initialWaveStarted.complete(Unit)
                }
                // Keep the initial wave in flight until all permits are occupied.
                // Successful responses must arrive only after a 410 has opened the breaker.
                withTimeout(5_000L) { initialWaveStarted.await() }
                if (attempt <= 2) {
                    withTimeout(5_000L) { releaseSuccessfulResponses.await() }
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                } else {
                    // HTTP 410 Gone classifies as CAPABILITY_GONE and immediately opens the AIS breaker.
                    HttpResponse(410, "Capability gone".toByteArray())
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)

                val progress = mutableListOf<Pair<Int, Int>>()
                val startNs = System.nanoTime()
                val result = session.moveInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = itemIds,
                    destinationFolderId = destFolderId,
                    onProgress = { done, total ->
                        progress += done to total
                        if (done == 1) {
                            // First completion must be a 410 fallback: the two successes
                            // are still blocked. Verify the real breaker before releasing them.
                            assertTrue(session.inventoryRepository().isAisDisabled)
                            val _ = releaseSuccessfulResponses.complete(Unit)
                        }
                    },
                )
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

                assertTrue("mid-batch fallback failed: ${result.errors}", result.allSucceeded)
                assertEquals(itemCount, result.succeeded)
                assertEquals((1..itemCount).map { it to itemCount }, progress)
                // All initial permits were occupied before the first 410. No further AIS requests may start.
                assertTrue(
                    "Expected AIS attempts to stop after breaker opened, got ${aisAttempts.get()}",
                    aisAttempts.get() == ViewerSession.AIS_BULK_CONCURRENCY,
                )
                // Remaining items (>= 6) must be serialized with UDP_BULK_THROTTLE_MS pacing.
                val remainingPacedCount = itemCount - ViewerSession.AIS_BULK_CONCURRENCY
                val expectedMinMs = (remainingPacedCount - 1) * ViewerSession.UDP_BULK_THROTTLE_MS - 25L
                assertTrue(
                    "Expected mid-batch UDP fallback pacing (>= ${expectedMinMs}ms), got ${elapsedMs}ms",
                    elapsedMs >= expectedMinMs,
                )
                for (id in itemIds) {
                    assertEquals(destFolderId, session.inventory.value.findItem(id)?.parentId)
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkMutationsReportPartialFailuresInInputOrderWhileCompletingSiblings(): Unit = runBlocking {
        val itemIds = List(6) { idx ->
            UUID.fromString("33000000-0000-4000-8000-%012x".format(idx + 1))
        }
        val failingFolderId = parentFolderId
        val failingItemA = itemIds[1]
        val failingItemB = itemIds[4]

        val http = buildBulkItemsHttp(
            folderItems = mapOf(notecardsId to itemIds),
            includeAisCap = true,
            onAisRequest = { _, url ->
                when {
                    url.contains(failingFolderId.toString()) -> {
                        delay(70)
                        HttpResponse(403, "Folder forbidden".toByteArray())
                    }

                    url.contains(failingItemA.toString()) -> {
                        delay(40)
                        HttpResponse(403, "Item A forbidden".toByteArray())
                    }

                    url.contains(failingItemB.toString()) -> {
                        delay(10)
                        HttpResponse(403, "Item B forbidden".toByteArray())
                    }

                    else -> {
                        delay(20)
                        HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                    }
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(notecardsId)

                val progress = mutableListOf<Pair<Int, Int>>()
                val result = session.moveInventoryTargetsBulkAsync(
                    folderIds = listOf(failingFolderId, siblingFolderId),
                    itemIds = itemIds,
                    destinationFolderId = destFolderId,
                    onProgress = { done, total -> progress += done to total },
                )

                assertFalse(result.allSucceeded)
                assertEquals(5, result.succeeded)
                assertEquals(3, result.failed)
                assertEquals(
                    listOf(failingFolderId, failingItemA, failingItemB),
                    result.failedIds.toList(),
                )
                assertEquals(3, result.errors.size)
                assertEquals((1..8).map { it to 8 }, progress)
                assertEquals(destFolderId, session.inventory.value.folders[siblingFolderId]?.parentId)
                assertEquals(rootId, session.inventory.value.folders[failingFolderId]?.parentId)
                for (id in itemIds) {
                    val expectedParent = if (id == failingItemA || id == failingItemB) notecardsId else destFolderId
                    assertEquals(expectedParent, session.inventory.value.findItem(id)?.parentId)
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun bulkMutationsPropagateCancellationAndCancelSiblingTasks(): Unit = runBlocking {
        val itemCount = 18
        val itemIds = List(itemCount) { idx ->
            UUID.fromString("34000000-0000-4000-8000-%012x".format(idx + 1))
        }
        val startedCount = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val reachedConcurrency = CompletableDeferred<Unit>()
        val http = buildBulkItemsHttp(
            folderItems = mapOf(parentFolderId to itemIds),
            includeAisCap = true,
            onAisRequest = { _, _ ->
                val _ = startedCount.incrementAndGet()
                val cur = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(cur, ::maxOf)
                if (cur >= ViewerSession.AIS_BULK_CONCURRENCY) {
                    val _ = reachedConcurrency.complete(Unit)
                }
                try {
                    delay(5_000)
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            },
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim, "https://sim.test/seed"))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)

                val cancelledObserved = AtomicBoolean(false)
                val job = launch(liveIoTestDispatcher()) {
                    try {
                        val _ = session.moveInventoryTargetsBulkAsync(
                            folderIds = emptyList(),
                            itemIds = itemIds,
                            destinationFolderId = destFolderId,
                        )
                    } catch (e: CancellationException) {
                        cancelledObserved.set(true)
                        throw e
                    }
                }

                reachedConcurrency.await()
                job.cancelAndJoin()

                assertTrue("Expected CancellationException to propagate", cancelledObserved.get())
                assertEquals(ViewerSession.AIS_BULK_CONCURRENCY, peakInFlight.get())
                assertEquals(
                    "Expected no queued tasks to start after cancellation",
                    ViewerSession.AIS_BULK_CONCURRENCY,
                    startedCount.get(),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun trashRejectsWornOriginalsAndAncestorFoldersWhileNonTrashOperationsSucceed(): Unit = runBlocking {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val wornWearableId = UUID.fromString("35000000-0000-4000-8000-000000000001")
        val wornAttachId = UUID.fromString("35000000-0000-4000-8000-000000000002")
        val cofTargetId = UUID.fromString("35000000-0000-4000-8000-000000000003")
        val cofLinkId = UUID.fromString("35000000-0000-4000-8000-000000000004")
        val unwornDemoId = UUID.fromString("35000000-0000-4000-8000-000000000005")
        val folders = skeletonFolders() + InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)

        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8))
                return when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray())
                    }

                    url == "https://sim.test/inv" -> {
                        val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                        val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            childFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornWearableId,
                                    "parent_id" to childFolderId,
                                    "name" to "Demo Shirt",
                                    "type" to 5,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf(
                                        "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                    ),
                                ),
                            )

                            parentFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornAttachId,
                                    "parent_id" to parentFolderId,
                                    "name" to "Demo Hair",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf(
                                        "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                    ),
                                ),
                            )

                            siblingFolderId -> listOf(
                                mapOf(
                                    "item_id" to cofTargetId,
                                    "parent_id" to siblingFolderId,
                                    "name" to "Demo Boots",
                                    "type" to 5,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf(
                                        "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                    ),
                                ),
                            )

                            notecardsId -> listOf(
                                mapOf(
                                    "item_id" to unwornDemoId,
                                    "parent_id" to notecardsId,
                                    "name" to "Unworn Demo Hat",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf(
                                        "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                    ),
                                ),
                            )

                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Demo Boots",
                                    "type" to 24,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to cofTargetId,
                                    "permissions" to mapOf(
                                        "owner_mask" to InventoryPermissions.PERM_ALL.toInt(),
                                    ),
                                ),
                            )

                            else -> emptyList()
                        }
                        val categories = folders
                            .filter { it.parentId == folderId }
                            .map {
                                mapOf(
                                    "category_id" to it.id,
                                    "parent_id" to folderId,
                                    "name" to it.name,
                                    "type_default" to it.typeDefault,
                                    "version" to it.version,
                                )
                            }
                        val resp = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to folderId,
                                    "owner_id" to UUID.randomUUID(),
                                    "version" to 1,
                                    "descendents" to categories.size + items.size,
                                    "categories" to categories,
                                    "items" to items,
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(resp).toByteArray())
                    }

                    url.startsWith("https://sim.test/ais/") -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
        }

        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val collector = scope.launch(Dispatchers.Unconfined) {
                session.notices.collect { notices += it }
            }
            try {
                val login = buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = folders)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(parentFolderId)
                session.fetchInventoryFolder(childFolderId)
                session.fetchInventoryFolder(siblingFolderId)
                session.fetchInventoryFolder(notecardsId)
                session.fetchInventoryFolder(cofId)

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(
                                wearableType = WearableType.SHIRT,
                                itemId = wornWearableId,
                                assetId = UUID.randomUUID(),
                            ),
                        ),
                    ),
                )
                session.attachmentStateReconciler.recordAttach(listOf(wornAttachId), attachmentPt = 2)

                // Single-item trash must reject worn wearable, worn attachment, and COF link target.
                for ((id, expectedName) in listOf(
                    wornWearableId to "Demo Shirt",
                    wornAttachId to "Demo Hair",
                    cofTargetId to "Demo Boots",
                )) {
                    val err = runCatching { session.trashInventoryItemAsync(id) }.exceptionOrNull()
                    assertTrue("Expected IllegalArgumentException for worn item $expectedName", err is IllegalArgumentException)
                    assertTrue(
                        "Expected WornItemCannotTrash notice for $expectedName",
                        notices.any {
                            (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.WornItemCannotTrash(expectedName)
                        },
                    )
                }

                // Single-folder trash must reject both direct parent and ancestor folders containing worn items.
                val childErr = runCatching { session.trashInventoryFolderAsync(childFolderId) }.exceptionOrNull()
                assertTrue(childErr is IllegalArgumentException)
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason ==
                            SessionNoticeReason.AncestorContainsWornItem("Drafts", "Demo Shirt")
                    },
                )
                val parentErr = runCatching { session.trashInventoryFolderAsync(parentFolderId) }.exceptionOrNull()
                assertTrue(parentErr is IllegalArgumentException)
                assertTrue(
                    notices.any {
                        val reason = (it as? ViewerNotice.Error)?.typedReason
                        reason is SessionNoticeReason.AncestorContainsWornItem && reason.folderName == "Projects"
                    },
                )

                // Bulk trash rejects worn items directly when no ancestor folder is selected.
                val bulkItems = session.trashInventoryTargetsBulkAsync(
                    folderIds = emptyList(),
                    itemIds = listOf(wornWearableId, wornAttachId, cofTargetId),
                )
                assertEquals(0, bulkItems.succeeded)
                assertEquals(3, bulkItems.failed)
                assertEquals(setOf(wornWearableId, wornAttachId, cofTargetId), bulkItems.failedIds)

                // Bulk trash rejects ancestor folders while trashing the unworn demo item.
                val bulk = session.trashInventoryTargetsBulkAsync(
                    folderIds = listOf(parentFolderId, siblingFolderId),
                    itemIds = listOf(unwornDemoId),
                )
                assertEquals(1, bulk.succeeded)
                assertEquals(2, bulk.failed)
                assertEquals(setOf(parentFolderId, siblingFolderId), bulk.failedIds)
                assertEquals(trashId, session.inventory.value.findItem(unwornDemoId)?.parentId)
                assertEquals(childFolderId, session.inventory.value.findItem(wornWearableId)?.parentId)
                assertEquals(parentFolderId, session.inventory.value.findItem(wornAttachId)?.parentId)
                assertEquals(siblingFolderId, session.inventory.value.findItem(cofTargetId)?.parentId)

                // Non-trash operations on worn originals outside COF must continue to succeed.
                session.renameInventoryItemAsync(wornWearableId, "Demo Shirt Renamed")
                assertEquals("Demo Shirt Renamed", session.inventory.value.findItem(wornWearableId)?.name)

                session.moveInventoryItemAsync(wornWearableId, destFolderId)
                assertEquals(destFolderId, session.inventory.value.findItem(wornWearableId)?.parentId)
            } finally {
                collector.cancel()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun permanentDeletePurgeBulkAndDeleteOutfitGuardsRejectActivelyWornItemsAndAllowOutfitLinks() = runBlocking {
        val rootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val lostAndFoundId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsRootId = UUID.randomUUID()
        val notecardsId = UUID.randomUUID()
        val realWornOutfitId = UUID.randomUUID()
        val linksOnlyOutfitId = UUID.randomUUID()
        val trashWornSubfolderId = UUID.randomUUID()
        val deletableFolderId = UUID.randomUUID()

        val wornWearableInTrashId = UUID.randomUUID()
        val wornAttachmentInLostAndFoundId = UUID.randomUUID()
        val wornCofTargetInOutfitId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val outfitItemLinkId = UUID.randomUUID()
        val outfitFolderLinkId = UUID.randomUUID()
        val unwornItemInTrashId = UUID.randomUUID()

        val folders = listOf(
            InventoryFolder(rootId, UUID(0L, 0L), "My Inventory", 8, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(outfitsRootId, rootId, "My Outfits", 48, 1),
            InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
            InventoryFolder(realWornOutfitId, outfitsRootId, "Real Worn Outfit", 47, 1),
            InventoryFolder(linksOnlyOutfitId, outfitsRootId, "Links Only Outfit", 47, 1),
            InventoryFolder(trashWornSubfolderId, trashId, "Trashed Worn Subfolder", -1, 1),
            InventoryFolder(deletableFolderId, trashId, "Deletable Trashed Folder", -1, 1),
        )

        val aisRequests = CopyOnWriteArrayList<String>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.startsWith("https://sim.test/ais/")) {
                    aisRequests.add("$method $url")
                }
                return when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray())
                    }

                    url == "https://sim.test/inv" -> {
                        val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                        val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            trashWornSubfolderId -> listOf(
                                mapOf(
                                    "item_id" to wornWearableInTrashId,
                                    "parent_id" to trashWornSubfolderId,
                                    "name" to "NoCopy Dress",
                                    "type" to 5,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            lostAndFoundId -> listOf(
                                mapOf(
                                    "item_id" to wornAttachmentInLostAndFoundId,
                                    "parent_id" to lostAndFoundId,
                                    "name" to "Returned HUD",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            realWornOutfitId -> listOf(
                                mapOf(
                                    "item_id" to wornCofTargetInOutfitId,
                                    "parent_id" to realWornOutfitId,
                                    "name" to "Worn Boots",
                                    "type" to 5,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            linksOnlyOutfitId -> listOf(
                                mapOf(
                                    "item_id" to outfitItemLinkId,
                                    "parent_id" to linksOnlyOutfitId,
                                    "name" to "Worn Boots",
                                    "type" to 24,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to wornCofTargetInOutfitId,
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                                mapOf(
                                    "item_id" to outfitFolderLinkId,
                                    "parent_id" to linksOnlyOutfitId,
                                    "name" to "Real Worn Outfit",
                                    "type" to 25,
                                    "inv_type" to 8,
                                    "desc" to "",
                                    "asset_id" to realWornOutfitId,
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Worn Boots",
                                    "type" to 24,
                                    "inv_type" to 5,
                                    "desc" to "",
                                    "asset_id" to wornCofTargetInOutfitId,
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            trashId -> listOf(
                                mapOf(
                                    "item_id" to unwornItemInTrashId,
                                    "parent_id" to trashId,
                                    "name" to "Old Landmark",
                                    "type" to 3,
                                    "inv_type" to 3,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            else -> emptyList()
                        }
                        val categories = folders
                            .filter { it.parentId == folderId }
                            .map {
                                mapOf(
                                    "category_id" to it.id,
                                    "parent_id" to folderId,
                                    "name" to it.name,
                                    "type_default" to it.typeDefault,
                                    "version" to it.version,
                                )
                            }
                        val resp = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to folderId,
                                    "owner_id" to UUID.randomUUID(),
                                    "version" to 1,
                                    "descendents" to categories.size + items.size,
                                    "categories" to categories,
                                    "items" to items,
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(resp).toByteArray())
                    }

                    url.startsWith("https://sim.test/ais/") -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
        }

        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val collector = scope.launch(Dispatchers.Unconfined) {
                session.notices.collect { notices += it }
            }
            try {
                val login = buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = folders)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                for (fid in listOf(
                    trashId,
                    trashWornSubfolderId,
                    deletableFolderId,
                    lostAndFoundId,
                    cofId,
                    outfitsRootId,
                    realWornOutfitId,
                    linksOnlyOutfitId,
                )) {
                    session.fetchInventoryFolder(fid)
                }

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(
                                wearableType = WearableType.SHIRT,
                                itemId = wornWearableInTrashId,
                                assetId = UUID.randomUUID(),
                            ),
                        ),
                    ),
                )
                session.attachmentStateReconciler.recordAttach(listOf(wornAttachmentInLostAndFoundId), attachmentPt = 31)

                // 1. removeInventoryItemAsync rejects worn wearable, attachment, and COF target without grid requests.
                for ((id, expectedName) in listOf(
                    wornWearableInTrashId to "NoCopy Dress",
                    wornAttachmentInLostAndFoundId to "Returned HUD",
                    wornCofTargetInOutfitId to "Worn Boots",
                )) {
                    val err = runCatching { session.removeInventoryItemAsync(id) }.exceptionOrNull()
                    assertTrue("Expected InventoryGuardException for $expectedName", err is InventoryGuardException)
                    assertTrue(err!!.message.orEmpty().contains(expectedName))
                    assertTrue(
                        notices.any {
                            (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.WornItemCannotDelete(expectedName)
                        },
                    )
                }

                // 2. removeInventoryFolderAsync rejects folders with a worn descendant without grid requests.
                val removeFolderErr = runCatching { session.removeInventoryFolderAsync(trashWornSubfolderId) }.exceptionOrNull()
                assertTrue(removeFolderErr is InventoryGuardException)
                assertTrue(removeFolderErr!!.message.orEmpty().contains("NoCopy Dress"))
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.AncestorContainsWornItem(
                            folderName = "Trashed Worn Subfolder",
                            wornItemName = "NoCopy Dress",
                            action = WornItemBlockedAction.DELETE,
                        )
                    },
                )

                // 3. purgeInventoryFolderAsync rejects Empty Trash and Empty Lost and Found when worn descendants exist.
                val purgeTrashErr = runCatching { session.purgeInventoryFolderAsync(trashId) }.exceptionOrNull()
                assertTrue(purgeTrashErr is InventoryGuardException)
                assertTrue(purgeTrashErr!!.message.orEmpty().contains("NoCopy Dress"))
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.AncestorContainsWornItem(
                            folderName = "Trash",
                            wornItemName = "NoCopy Dress",
                            action = WornItemBlockedAction.EMPTY,
                        )
                    },
                )

                val purgeLostErr = runCatching { session.purgeInventoryFolderAsync(lostAndFoundId) }.exceptionOrNull()
                assertTrue(purgeLostErr is InventoryGuardException)
                assertTrue(purgeLostErr!!.message.orEmpty().contains("Returned HUD"))
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.AncestorContainsWornItem(
                            folderName = "Lost And Found",
                            wornItemName = "Returned HUD",
                            action = WornItemBlockedAction.EMPTY,
                        )
                    },
                )

                // System folder protection in purgeInventoryFolderAsync remains intact.
                val purgeSystemErr = runCatching { session.purgeInventoryFolderAsync(notecardsId) }.exceptionOrNull()
                assertTrue(purgeSystemErr is IllegalArgumentException)

                // 4. deleteInventoryFolderResult rejects an outfit folder containing a real worn item.
                val blockedOutfitRes = session.deleteInventoryFolderResult(realWornOutfitId)
                assertTrue("Expected OutfitActionResult.Failed, got $blockedOutfitRes", blockedOutfitRes is OutfitActionResult.Failed)
                val failedMsg = (blockedOutfitRes as OutfitActionResult.Failed).reason
                assertTrue(failedMsg.contains("Worn Boots"))
                assertTrue(
                    notices.any {
                        (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.AncestorContainsWornItem(
                            folderName = "Real Worn Outfit",
                            wornItemName = "Worn Boots",
                            action = WornItemBlockedAction.DELETE,
                        )
                    },
                )

                // Zero AIS delete/purge requests were sent for any blocked target so far.
                assertTrue("Expected no AIS requests for blocked operations, got $aisRequests", aisRequests.isEmpty())

                // 5. deleteInventoryTargetsPermanentlyBulkAsync rejects worn targets and deletes eligible non-worn targets.
                val bulkRes = session.deleteInventoryTargetsPermanentlyBulkAsync(
                    folderIds = listOf(trashWornSubfolderId, deletableFolderId),
                    itemIds = listOf(wornAttachmentInLostAndFoundId, unwornItemInTrashId),
                )
                assertEquals(2, bulkRes.succeeded)
                assertEquals(2, bulkRes.failed)
                assertEquals(setOf(trashWornSubfolderId, wornAttachmentInLostAndFoundId), bulkRes.failedIds)
                assertTrue(bulkRes.errors.any { it.contains("NoCopy Dress") })
                assertTrue(bulkRes.errors.any { it.contains("Returned HUD") })
                assertNotNull(session.inventory.value.folders[trashWornSubfolderId])
                assertNotNull(session.inventory.value.findItem(wornAttachmentInLostAndFoundId))
                assertNull(session.inventory.value.folders[deletableFolderId])
                assertNull(session.inventory.value.findItem(unwornItemInTrashId))

                // 6. deleteInventoryFolderResult succeeds for a saved outfit folder holding only AT_LINK and AT_LINK_FOLDER.
                val linksOnlyRes = session.deleteInventoryFolderResult(linksOnlyOutfitId)
                assertTrue("Expected links-only outfit delete to succeed, got $linksOnlyRes", linksOnlyRes is OutfitActionResult.Success)
                assertNull(session.inventory.value.folders[linksOnlyOutfitId])
                // Real worn item pointed to by those links remains untouched.
                assertNotNull(session.inventory.value.findItem(wornCofTargetInOutfitId))
            } finally {
                collector.cancel()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun shareBlocksActivelyWornNoCopyItemsAndFoldersWhileAllowingWornCopyable(): Unit = runBlocking {
        val recipientId = UUID.fromString("99990000-0000-4000-8000-000000000042")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val unloadedParentId = UUID.fromString("00000000-0000-4000-8000-0000000000f1")
        val unloadedChildId = UUID.fromString("00000000-0000-4000-8000-0000000000f2")
        val copyableFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f3")

        val wornNoCopyWearableId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val wornNoCopyAttachId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val wornNoCopyCofTargetId = UUID.fromString("40000000-0000-4000-8000-000000000003")
        val wornNoCopyUnloadedId = UUID.fromString("40000000-0000-4000-8000-000000000004")
        val wornCopyableItemId = UUID.fromString("40000000-0000-4000-8000-000000000005")
        val unwornShareableItemId = UUID.fromString("40000000-0000-4000-8000-000000000006")
        val cofLinkId = UUID.fromString("40000000-0000-4000-8000-000000000007")

        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(parentFolderId, rootId, "Worn Wardrobe", -1, 1),
            InventoryFolder(childFolderId, parentFolderId, "Inner Worn", -1, 1),
            InventoryFolder(siblingFolderId, rootId, "COF Target Folder", -1, 1),
            InventoryFolder(unloadedParentId, rootId, "Unloaded Outfit", -1, 1),
            InventoryFolder(unloadedChildId, unloadedParentId, "Deep Unloaded", -1, 1),
            InventoryFolder(copyableFolderId, rootId, "Copyable Outfit", -1, 1),
        )

        val noCopyTransferMask = InventoryPermissions.PERM_TRANSFER.toInt()
        val copyTransferMask = (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt()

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch" -> {
                    val req = Llsd.parseXml(body) as Map<*, *>
                    val reqFolders = req["folders"] as List<*>
                    val respFolders = reqFolders.map { raw ->
                        val folderId = (raw as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            childFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornNoCopyWearableId,
                                    "parent_id" to childFolderId,
                                    "name" to "NoCopy Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to noCopyTransferMask),
                                ),
                            )

                            parentFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornNoCopyAttachId,
                                    "parent_id" to parentFolderId,
                                    "name" to "NoCopy Hair",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to noCopyTransferMask),
                                ),
                            )

                            siblingFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornNoCopyCofTargetId,
                                    "parent_id" to siblingFolderId,
                                    "name" to "NoCopy Boots",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to noCopyTransferMask),
                                ),
                            )

                            unloadedChildId -> listOf(
                                mapOf(
                                    "item_id" to wornNoCopyUnloadedId,
                                    "parent_id" to unloadedChildId,
                                    "name" to "Deep NoCopy Cloak",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to noCopyTransferMask),
                                ),
                            )

                            copyableFolderId -> listOf(
                                mapOf(
                                    "item_id" to wornCopyableItemId,
                                    "parent_id" to copyableFolderId,
                                    "name" to "Copyable Jacket",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to copyTransferMask),
                                ),
                            )

                            notecardsId -> listOf(
                                mapOf(
                                    "item_id" to unwornShareableItemId,
                                    "parent_id" to notecardsId,
                                    "name" to "Gift Note",
                                    "type" to 7,
                                    "inv_type" to 7,
                                    "desc" to "",
                                    "asset_id" to UUID.randomUUID(),
                                    "permissions" to mapOf("owner_mask" to copyTransferMask),
                                ),
                            )

                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofLinkId,
                                    "parent_id" to cofId,
                                    "name" to "NoCopy Boots",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "desc" to "",
                                    "asset_id" to wornNoCopyCofTargetId,
                                    "permissions" to mapOf("owner_mask" to InventoryPermissions.PERM_ALL.toInt()),
                                ),
                            )

                            else -> emptyList()
                        }
                        val categories = folders
                            .filter { it.parentId == folderId }
                            .map {
                                mapOf(
                                    "category_id" to it.id,
                                    "parent_id" to folderId,
                                    "name" to it.name,
                                    "type_default" to it.typeDefault,
                                    "version" to it.version,
                                )
                            }
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID.randomUUID(),
                            "version" to 1,
                            "descendents" to categories.size + items.size,
                            "categories" to categories,
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val collector = scope.launch(Dispatchers.Unconfined) {
                session.notices.collect { notices += it }
            }
            try {
                val login = buildLogin(sim, "https://sim.test/seed").copy(inventorySkeleton = folders)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") {
                    it["FetchInventoryDescendents2"]
                }
                session.fetchInventoryFolder(parentFolderId)
                session.fetchInventoryFolder(childFolderId)
                session.fetchInventoryFolder(siblingFolderId)
                session.fetchInventoryFolder(copyableFolderId)
                session.fetchInventoryFolder(notecardsId)
                session.fetchInventoryFolder(cofId)
                // Intentionally leave unloadedParentId and unloadedChildId unloaded for prefetch test.

                session.wornWearablesStore.seedForTest(
                    mapOf(
                        WearableType.SHIRT to listOf(
                            WornWearable(
                                wearableType = WearableType.SHIRT,
                                itemId = wornNoCopyWearableId,
                                assetId = UUID.randomUUID(),
                            ),
                        ),
                        WearableType.JACKET to listOf(
                            WornWearable(
                                wearableType = WearableType.JACKET,
                                itemId = wornCopyableItemId,
                                assetId = UUID.randomUUID(),
                            ),
                        ),
                    ),
                )
                session.attachmentStateReconciler.recordAttach(
                    listOf(wornNoCopyAttachId, wornNoCopyUnloadedId),
                    attachmentPt = 2,
                )

                fun countInventoryOffers(): Int = sim.packets.count { (msgId, pktBody) ->
                    if (msgId != Msg.ImprovedInstantMessage) return@count false
                    val r = WireReader(pktBody)
                    r.uuid()
                    r.uuid()
                    r.bool()
                    val toId = r.uuid()
                    r.u32()
                    r.uuid()
                    r.vec3()
                    r.u8()
                    val dialog = r.u8()
                    toId == recipientId && dialog == ImDialog.INVENTORY_OFFERED
                }

                // 1. shareInventoryItem rejects worn no-copy wearable, attachment, and COF-linked original.
                for ((itemId, expectedName) in listOf(
                    wornNoCopyWearableId to "NoCopy Shirt",
                    wornNoCopyAttachId to "NoCopy Hair",
                    wornNoCopyCofTargetId to "NoCopy Boots",
                )) {
                    val err = runCatching {
                        session.shareInventoryItem(itemId, recipientId, "Bob")
                    }.exceptionOrNull()
                    assertTrue("Expected InventoryGuardException for $expectedName, got $err", err is InventoryGuardException)
                    assertEquals(
                        SessionNoticeReason.WornItemCannotShare(expectedName),
                        (err as InventoryGuardException).noticeReason,
                    )
                    assertTrue(
                        "Expected WornItemCannotShare notice for $expectedName",
                        notices.any {
                            (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.WornItemCannotShare(expectedName)
                        },
                    )
                    assertNotNull("Blocked item $expectedName must remain in inventory", session.inventory.value.findItem(itemId))
                }
                assertEquals(0, countInventoryOffers())

                // 2. shareInventoryFolder rejects loaded folders containing worn no-copy descendants.
                val loadedFolderErr = runCatching {
                    session.shareInventoryFolder(parentFolderId, recipientId, "Bob")
                }.exceptionOrNull()
                assertTrue("Expected InventoryGuardException, got $loadedFolderErr", loadedFolderErr is InventoryGuardException)
                val loadedReason = (loadedFolderErr as InventoryGuardException).noticeReason
                assertTrue(
                    "Expected AncestorContainsWornItem(SHARE), got $loadedReason",
                    loadedReason is SessionNoticeReason.AncestorContainsWornItem &&
                        loadedReason.folderName == "Worn Wardrobe" &&
                        loadedReason.action == WornItemBlockedAction.SHARE,
                )
                assertNotNull(session.inventory.value.findItem(wornNoCopyWearableId))
                assertNotNull(session.inventory.value.findItem(wornNoCopyAttachId))
                assertEquals(0, countInventoryOffers())

                // 3. shareInventoryFolderAsync prefetches unloaded subfolder, detects worn no-copy item, and aborts.
                val unloadedFolderErr = runCatching {
                    session.shareInventoryFolderAsync(unloadedParentId, recipientId, "Bob")
                }.exceptionOrNull()
                assertTrue("Expected InventoryGuardException, got $unloadedFolderErr", unloadedFolderErr is InventoryGuardException)
                assertEquals(
                    SessionNoticeReason.AncestorContainsWornItem(
                        folderName = "Unloaded Outfit",
                        wornItemName = "Deep NoCopy Cloak",
                        action = WornItemBlockedAction.SHARE,
                    ),
                    (unloadedFolderErr as InventoryGuardException).noticeReason,
                )
                assertNotNull(session.inventory.value.findItem(wornNoCopyUnloadedId))
                assertEquals(0, countInventoryOffers())

                suspend fun awaitInventoryOffers(expected: Int): Int = sim.awaitState(what = "INVENTORY_OFFERED count == $expected") { s ->
                    val count = s.packets.count { (msgId, pktBody) ->
                        if (msgId != Msg.ImprovedInstantMessage) return@count false
                        val r = WireReader(pktBody)
                        r.uuid()
                        r.uuid()
                        r.bool()
                        val toId = r.uuid()
                        r.u32()
                        r.uuid()
                        r.vec3()
                        r.u8()
                        val dialog = r.u8()
                        toId == recipientId && dialog == ImDialog.INVENTORY_OFFERED
                    }
                    if (count == expected) count else null
                }

                // 4. Worn copyable + transferable item and folder succeed as before.
                val _ = session.shareInventoryItem(wornCopyableItemId, recipientId, "Bob")
                assertEquals(1, awaitInventoryOffers(1))
                assertNotNull(session.inventory.value.findItem(wornCopyableItemId))

                val _ = session.shareInventoryFolder(copyableFolderId, recipientId, "Bob")
                assertEquals(2, awaitInventoryOffers(2))
                assertNotNull(session.inventory.value.findItem(wornCopyableItemId))

                // 5. shareInventoryTargetsBulkAsync shares eligible targets and records worn no-copy targets as failed.
                val bulkResult = session.shareInventoryTargetsBulkAsync(
                    folderIds = listOf(parentFolderId, copyableFolderId),
                    itemIds = listOf(wornNoCopyCofTargetId, unwornShareableItemId),
                    recipientId = recipientId,
                    recipientName = "Bob",
                )
                assertEquals(2, bulkResult.succeeded)
                assertEquals(2, bulkResult.failed)
                assertEquals(setOf(parentFolderId, wornNoCopyCofTargetId), bulkResult.failedIds)
                assertEquals(2, bulkResult.errors.size)
                assertEquals(4, awaitInventoryOffers(4))
                assertNotNull(session.inventory.value.findItem(wornNoCopyWearableId))
                assertNotNull(session.inventory.value.findItem(wornNoCopyAttachId))
                assertNotNull(session.inventory.value.findItem(wornNoCopyCofTargetId))
            } finally {
                collector.cancel()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun bulkTrashAndMovePopulateSucceededIdsExcludingFailedParentsAndPrunedDescendantsInAisAndUdpPaths() = runBlocking {
        for (useAis in listOf(true, false)) {
            FakeSim().use { sim ->
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val baseHttp = buildTestHttp(calls)
                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        if (!useAis && url == "https://sim.test/seed") {
                            val caps = mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")
                            return HttpResponse(200, Llsd.toXml(caps).toByteArray())
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }

                val scope = liveIoTestScope()
                try {
                    val session = ViewerSession(
                        scope = scope,
                        http = http,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                    session.connect(buildLogin(sim, "https://sim.test/seed"))
                    val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                    if (useAis) {
                        val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                    }
                    session.fetchInventoryFolder(parentFolderId)
                    session.fetchInventoryFolder(childFolderId)
                    session.fetchInventoryFolder(siblingFolderId)

                    // Protect parentFolderId so bulk trash fails on the parent while its selected
                    // descendants (childFolderId, parentCopyItemId, childNoCopyItemId) are pruned.
                    session.setUserProtectedFolderIds(setOf(parentFolderId))

                    // 1. Total failure: failed parent + pruned descendants -> succeeded == 0, succeededIds empty.
                    val allFailed = session.trashInventoryTargetsBulkAsync(
                        folderIds = listOf(parentFolderId, childFolderId),
                        itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                    )
                    assertEquals("useAis=$useAis", 0, allFailed.succeeded)
                    assertEquals("useAis=$useAis", 1, allFailed.failed)
                    assertEquals("useAis=$useAis", emptySet<UUID>(), allFailed.succeededIds)
                    assertEquals("useAis=$useAis", setOf(parentFolderId), allFailed.failedIds)

                    // 2. Partial success: failed parent + pruned descendants + succeeding sibling ->
                    //    succeededIds contains only the sibling, never the pruned descendants.
                    val partial = session.trashInventoryTargetsBulkAsync(
                        folderIds = listOf(parentFolderId, childFolderId, siblingFolderId),
                        itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                    )
                    assertEquals("useAis=$useAis", 1, partial.succeeded)
                    assertEquals("useAis=$useAis", 1, partial.failed)
                    assertEquals("useAis=$useAis", setOf(siblingFolderId), partial.succeededIds)
                    assertEquals("useAis=$useAis", setOf(parentFolderId), partial.failedIds)

                    // 3. Full success with pruned descendants: unprotect parent and bulk move parent + descendants ->
                    //    succeededIds contains only the top-level parent, excluding pruned descendants.
                    session.setUserProtectedFolderIds(emptySet())
                    val fullSuccess = session.moveInventoryTargetsBulkAsync(
                        folderIds = listOf(parentFolderId, childFolderId),
                        itemIds = listOf(parentCopyItemId, childNoCopyItemId),
                        destinationFolderId = destFolderId,
                    )
                    assertEquals("useAis=$useAis", 1, fullSuccess.succeeded)
                    assertEquals("useAis=$useAis", 0, fullSuccess.failed)
                    assertEquals("useAis=$useAis", setOf(parentFolderId), fullSuccess.succeededIds)
                    assertEquals("useAis=$useAis", emptySet<UUID>(), fullSuccess.failedIds)
                } finally {
                    scope.cancel()
                }
            }
        }
    }
}
