package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.activeSubtreePrefetchPinCounts
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.markInventoryFolderStale
import app.linkpoint.core.model.GiftBundleDeliveryPhase
import app.linkpoint.core.model.GiftBundleDeliveryProgress
import app.linkpoint.core.model.GiftBundleDeliveryRequest
import app.linkpoint.core.model.GiftBundleRecipient
import app.linkpoint.core.model.GiftBundleStagingFolderDisposition
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger

class GiftBundleDeliveryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000007")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val sourceFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val noCopyFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000ab")

    private val copyItemAId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val copyItemBId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val noCopyItemId = UUID.fromString("10000000-0000-4000-8000-000000000003")
    private val noCopyFolderItemId = UUID.fromString("10000000-0000-4000-8000-000000000004")

    private val recipientA = GiftBundleRecipient(
        agentId = UUID.fromString("22222222-3333-4444-5555-666666666601"),
        displayName = "Aria Vance",
    )
    private val recipientB = GiftBundleRecipient(
        agentId = UUID.fromString("22222222-3333-4444-5555-666666666602"),
        displayName = "Kaelen Frost",
    )

    private fun skeletonFolders(
        includeTrash: Boolean = true,
        extraFolders: List<InventoryFolder> = emptyList(),
    ) = buildList {
        add(InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1))
        add(InventoryFolder(objectsId, rootId, "Objects", 6, 1))
        add(InventoryFolder(notecardsId, rootId, "Notecards", 7, 1))
        if (includeTrash) {
            add(InventoryFolder(trashId, rootId, "Trash", 14, 1))
        }
        add(InventoryFolder(sourceFolderId, rootId, "Gift Source", -1, 1))
        add(InventoryFolder(noCopyFolderId, rootId, "No-Copy Box", -1, 1))
        addAll(extraFolders)
    }

    private fun buildLogin(
        sim: FakeSim,
        includeTrash: Boolean = true,
        extraFolders: List<InventoryFolder> = emptyList(),
    ) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Gift",
        lastName = "Sender",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeletonFolders(includeTrash = includeTrash, extraFolders = extraFolders),
        mfaHash = null,
        raw = emptyMap(),
    )

    private data class RecordedHttpCall(val method: String, val url: String, val body: String?)

    private fun buildTestHttp(
        calls: MutableList<RecordedHttpCall>,
        uploadedNotecards: MutableList<String> = CopyOnWriteArrayList(),
        extraFolders: List<InventoryFolder> = emptyList(),
        extraFolderItems: Map<UUID, List<Map<String, Any>>> = emptyMap(),
    ): Http {
        val createdFolders = CopyOnWriteArrayList<InventoryFolder>()
        return object : Http {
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
                val bodyStr = body?.toString(Charsets.UTF_8)
                calls += RecordedHttpCall(method, url, bodyStr)
                return when {
                    url == "https://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "https://sim.test/inv",
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "UpdateNotecardAgentInventory" to "https://sim.test/update_notecard",
                            ),
                        ).toByteArray(),
                    )

                    url == "https://sim.test/inv" -> {
                        val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                        val requestedFolderIds = (req["folders"] as List<*>).map { entry ->
                            (entry as Map<*, *>)["folder_id"] as UUID
                        }
                        val allFolders = skeletonFolders(extraFolders = extraFolders) + createdFolders
                        val folderResponses = requestedFolderIds.map { folderId ->
                            val items = extraFolderItems[folderId] ?: when (folderId) {
                                objectsId -> listOf(
                                    mapOf(
                                        "item_id" to copyItemAId,
                                        "parent_id" to objectsId,
                                        "name" to "Mesh Tea Set",
                                        "type" to 6,
                                        "inv_type" to 6,
                                        "desc" to "Copyable tea set",
                                        "asset_id" to UUID.fromString("90000000-0000-4000-8000-000000000001"),
                                        "permissions" to mapOf(
                                            "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                        ),
                                    ),
                                    mapOf(
                                        "item_id" to noCopyItemId,
                                        "parent_id" to objectsId,
                                        "name" to "Rare Key",
                                        "type" to 6,
                                        "inv_type" to 6,
                                        "desc" to "No-copy key",
                                        "asset_id" to UUID.fromString("90000000-0000-4000-8000-000000000003"),
                                        "permissions" to mapOf(
                                            "owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt(),
                                        ),
                                    ),
                                )

                                sourceFolderId -> listOf(
                                    mapOf(
                                        "item_id" to copyItemBId,
                                        "parent_id" to sourceFolderId,
                                        "name" to "Tea Cup",
                                        "type" to 6,
                                        "inv_type" to 6,
                                        "desc" to "",
                                        "asset_id" to UUID.fromString("90000000-0000-4000-8000-000000000002"),
                                        "permissions" to mapOf(
                                            "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                                        ),
                                    ),
                                )

                                noCopyFolderId -> listOf(
                                    mapOf(
                                        "item_id" to noCopyFolderItemId,
                                        "parent_id" to noCopyFolderId,
                                        "name" to "Heirloom Token",
                                        "type" to 6,
                                        "inv_type" to 6,
                                        "desc" to "No-copy heirloom inside folder",
                                        "asset_id" to UUID.fromString("90000000-0000-4000-8000-000000000004"),
                                        "permissions" to mapOf(
                                            "owner_mask" to InventoryPermissions.PERM_TRANSFER.toInt(),
                                        ),
                                    ),
                                )

                                else -> emptyList()
                            }
                            val categories = allFolders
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
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray(),
                        )
                    }

                    url == "https://sim.test/update_notecard" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("uploader" to "https://sim.test/upload_notecard")).toByteArray(),
                    )

                    url == "https://sim.test/upload_notecard" -> {
                        uploadedNotecards += (bodyStr ?: "")
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "state" to "complete",
                                    "new_asset" to UUID.randomUUID(),
                                ),
                            ).toByteArray(),
                        )
                    }

                    url.startsWith("https://sim.test/ais/") -> {
                        val responseBody = if (method == "POST" && url.contains("/category/")) {
                            val createdId = UUID.randomUUID()
                            val parsed = body?.let { runCatching { Llsd.parseXml(it) as? Map<*, *> }.getOrNull() }
                            val cat = (parsed?.get("categories") as? List<*>)?.firstOrNull() as? Map<*, *>
                            val parentId = (cat?.get("parent_id") as? UUID)
                                ?: (cat?.get("parent_id") as? String)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            val name = cat?.get("name") as? String
                            val typeDefault = (cat?.get("type_default") as? Number)?.toInt() ?: -1
                            if (parentId != null && name != null) {
                                createdFolders += InventoryFolder(createdId, parentId, name, typeDefault, 0)
                            }
                            Llsd.toXml(mapOf("category_id" to createdId))
                        } else {
                            Llsd.toXml(emptyMap<String, Any>())
                        }
                        HttpResponse(200, responseBody.toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
        }
    }

    private fun encodeUpdateCreateInventoryItem(
        agentId: UUID,
        itemId: UUID,
        parentFolderId: UUID,
        callbackId: Long,
        name: String,
        assetType: Int,
        invType: Int,
        assetId: UUID,
        transactionId: UUID = Messages.NULL_UUID,
    ): ByteArray = WireWriter()
        .uuid(agentId)
        .bool(true)
        .uuid(transactionId)
        .u8(1)
        .uuid(itemId)
        .uuid(parentFolderId)
        .u32(callbackId)
        .uuid(agentId)
        .uuid(agentId)
        .uuid(Messages.NULL_UUID)
        .u32(0x7FFFFFFFL).u32(0x7FFFFFFFL).u32(0L).u32(0L).u32(0x7FFFFFFFL)
        .bool(false)
        .uuid(assetId)
        .u8(assetType and 0xFF)
        .u8(invType and 0xFF)
        .u32(0L)
        .u8(0)
        .s32(0)
        .str1(name)
        .str1("")
        .s32(1_765_000_000)
        .u32(0x12345678L)
        .toByteArray()

    /**
     * Background responder that auto-acknowledges `CopyInventoryItem` and `CreateInventoryItem`
     * UDP requests on [sim] with `UpdateCreateInventoryItem` replies.
     */
    private fun kotlinx.coroutines.CoroutineScope.launchInventoryMutationResponder(sim: FakeSim) = launch {
        var processedIndex = 0
        val seq = AtomicInteger(1)
        while (isActive) {
            val packets = sim.receivedPackets
            while (processedIndex < packets.size) {
                val (msgId, body) = packets[processedIndex++]
                when (msgId) {
                    Msg.CopyInventoryItem -> {
                        val r = WireReader(body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val count = r.u8()
                        repeat(count) {
                            val callbackId = r.u32()
                            val _ = r.uuid() // OldAgentID
                            val _ = r.uuid() // OldItemID
                            val destFolderId = r.uuid()
                            val newName = r.str1()
                            val mintedId = UUID.randomUUID()
                            sim.inject(
                                Outgoing(
                                    Msg.UpdateCreateInventoryItem,
                                    encodeUpdateCreateInventoryItem(
                                        agentId = sim.agent,
                                        itemId = mintedId,
                                        parentFolderId = destFolderId,
                                        callbackId = callbackId,
                                        name = newName.ifBlank { "Copied Item ${seq.getAndIncrement()}" },
                                        assetType = 6,
                                        invType = 6,
                                        assetId = UUID.randomUUID(),
                                    ),
                                    reliable = true,
                                ),
                            )
                        }
                    }

                    Msg.CreateInventoryItem -> {
                        val r = WireReader(body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val callbackId = r.u32()
                        val folderId = r.uuid()
                        val txId = r.uuid()
                        val _ = r.u32() // NextOwnerMask
                        val assetType = r.u8()
                        val invType = r.u8()
                        val _ = r.u8() // WearableType
                        val name = r.str1()
                        val mintedId = UUID.randomUUID()
                        sim.inject(
                            Outgoing(
                                Msg.UpdateCreateInventoryItem,
                                encodeUpdateCreateInventoryItem(
                                    agentId = sim.agent,
                                    itemId = mintedId,
                                    parentFolderId = folderId,
                                    callbackId = callbackId,
                                    name = name,
                                    assetType = assetType,
                                    invType = invType,
                                    assetId = UUID.randomUUID(),
                                    transactionId = txId,
                                ),
                                reliable = true,
                            ),
                        )
                    }
                }
            }
            delay(10)
        }
    }

    private fun extractInventoryOffers(sim: FakeSim): List<Pair<UUID, Pair<Int, UUID?>>> = sim.receivedPackets.mapNotNull { (msgId, pktBody) ->
        if (msgId != Msg.ImprovedInstantMessage) return@mapNotNull null
        val r = WireReader(pktBody)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.bool() // FromGroup
        val toId = r.uuid()
        val _ = r.u32() // ParentEstateID
        val _ = r.uuid() // RegionID
        val _ = r.vec3() // Position
        val _ = r.u8() // Offline
        val dialog = r.u8()
        if (dialog != ImDialog.INVENTORY_OFFERED) return@mapNotNull null
        val _ = r.uuid() // ID
        val _ = r.u32() // Timestamp
        val _ = r.str1() // FromAgentName
        val _ = r.str2() // Message (folder name)
        val bucket = Messages.parseInventoryOfferBucket(r.bin2())
        toId to (bucket.assetType to bucket.objectId)
    }

    private data class RecordedFolderMove(val packetIndex: Int, val folderId: UUID, val newParentId: UUID)

    private fun extractUdpFolderMoves(sim: FakeSim): List<RecordedFolderMove> = buildList {
        sim.receivedPackets.forEachIndexed { index, (msgId, pktBody) ->
            if (msgId != Msg.MoveInventoryFolder) return@forEachIndexed
            val r = WireReader(pktBody)
            val _ = r.uuid() // AgentID
            val _ = r.uuid() // SessionID
            val _ = r.bool() // Stamp
            val count = r.u8()
            repeat(count) {
                val folderId = r.uuid()
                val newParentId = r.uuid()
                add(RecordedFolderMove(packetIndex = index, folderId = folderId, newParentId = newParentId))
            }
        }
    }

    private fun lastInventoryOfferPacketIndex(sim: FakeSim): Int {
        var lastIndex = -1
        sim.receivedPackets.forEachIndexed { index, (msgId, pktBody) ->
            if (msgId != Msg.ImprovedInstantMessage) return@forEachIndexed
            val r = WireReader(pktBody)
            val _ = r.uuid() // AgentID
            val _ = r.uuid() // SessionID
            val _ = r.bool() // FromGroup
            val _ = r.uuid() // ToAgentID
            val _ = r.u32() // ParentEstateID
            val _ = r.uuid() // RegionID
            val _ = r.vec3() // Position
            val _ = r.u8() // Offline
            val dialog = r.u8()
            if (dialog == ImDialog.INVENTORY_OFFERED) {
                lastIndex = index
            }
        }
        return lastIndex
    }

    private fun aisDeleteCalls(calls: List<RecordedHttpCall>): List<RecordedHttpCall> = calls.filter { it.method == "DELETE" && it.url.startsWith("https://sim.test/ais/") }

    private fun extractCopiedItems(sim: FakeSim): List<Pair<UUID, UUID>> = buildList {
        for ((msgId, pktBody) in sim.receivedPackets) {
            if (msgId != Msg.CopyInventoryItem) continue
            val r = WireReader(pktBody)
            val _ = r.uuid() // AgentID
            val _ = r.uuid() // SessionID
            val count = r.u8()
            repeat(count) {
                val _ = r.u32() // CallbackID
                val _ = r.uuid() // OldAgentID
                val oldItemId = r.uuid()
                val destFolderId = r.uuid()
                val _ = r.str1() // NewName
                add(oldItemId to destFolderId)
            }
        }
    }

    @Test
    fun deliverGiftBundlePackagesCopyableTargetsNotecardDeliversToMultipleRecipientsAndCleansUp(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        val uploadedNotecards = CopyOnWriteArrayList<String>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls, uploadedNotecards),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(objectsId)
                session.fetchInventoryFolder(sourceFolderId)

                val progressEvents = CopyOnWriteArrayList<GiftBundleDeliveryProgress>()
                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Holiday Gift Pack",
                        folderIds = listOf(sourceFolderId),
                        itemIds = listOf(copyItemAId),
                        recipients = listOf(recipientA, recipientB),
                        notecardTitle = "Happy Holidays!",
                        notecardBody = "Enjoy these gifts!",
                        keepLocalCopy = false,
                    ),
                    onProgress = { progressEvents += it },
                )

                assertTrue("Expected full success, got: $result", result.allSucceeded)
                assertEquals(2, result.succeededCount)
                assertEquals(0, result.failedCount)
                assertTrue("Staging folder should be cleaned up when keepLocalCopy=false", result.stagingFolderCleanedUp)
                assertEquals(GiftBundleStagingFolderDisposition.MOVED_TO_TRASH, result.stagingFolderDisposition)
                assertNotNull(result.stagingFolderId)
                val stagingId = result.stagingFolderId!!
                val movedStagingFolder = session.inventory.value.folders[stagingId]
                assertNotNull(
                    "Cleaned-up copyable staging folder must remain tracked in Trash",
                    movedStagingFolder,
                )
                assertEquals(trashId, movedStagingFolder?.parentId)
                assertTrue(session.inventory.value.isFolderInTrash(stagingId))
                assertTrue(
                    "Gift bundle cleanup must never issue AISv3 DELETE requests",
                    aisDeleteCalls(calls).isEmpty(),
                )
                assertNotNull("Original copyable item must remain", session.inventory.value.findItem(copyItemAId))
                assertNotNull("Original source folder must remain", session.inventory.value.folders[sourceFolderId])
                assertEquals("Greeting notecard should be uploaded once", 1, uploadedNotecards.size)
                assertTrue(uploadedNotecards.single().contains("Enjoy these gifts!"))

                val offers = extractInventoryOffers(sim)
                assertEquals(2, offers.size)
                assertEquals(listOf(recipientA.agentId, recipientB.agentId), offers.map { it.first })
                assertTrue(
                    "Each offer must be a folder offer (AT_CATEGORY=8) pointing to the staging folder",
                    offers.all { (_, bucket) -> bucket.first == 8 && bucket.second == stagingId },
                )
                val trashMoves = extractUdpFolderMoves(sim).filter { it.folderId == stagingId && it.newParentId == trashId }
                assertEquals("Expected one UDP MoveInventoryFolder to Trash", 1, trashMoves.size)
                val lastOfferIdx = lastInventoryOfferPacketIndex(sim)
                assertTrue(
                    "UDP move to Trash must be queued strictly after all INVENTORY_OFFERED packets",
                    lastOfferIdx >= 0 && trashMoves.single().packetIndex > lastOfferIdx,
                )
                assertTrue(progressEvents.any { it.phase == GiftBundleDeliveryPhase.ASSEMBLING })
                assertTrue(progressEvents.any { it.phase == GiftBundleDeliveryPhase.DELIVERING })
                assertTrue(progressEvents.any { it.phase == GiftBundleDeliveryPhase.CLEANING_UP })
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleKeepLocalCopyRetainsStagingFolder(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(objectsId)

                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Kept Gift Pack",
                        folderIds = emptyList(),
                        itemIds = listOf(copyItemAId),
                        recipients = listOf(recipientA),
                        keepLocalCopy = true,
                    ),
                )

                assertTrue(result.allSucceeded)
                assertFalse(result.stagingFolderCleanedUp)
                assertEquals(GiftBundleStagingFolderDisposition.RETAINED_LOCAL_COPY, result.stagingFolderDisposition)
                assertNotNull(result.stagingFolderId)
                val stagingFolder = session.inventory.value.folders[result.stagingFolderId]
                assertNotNull(
                    "Staging folder must remain in local inventory when keepLocalCopy=true",
                    stagingFolder,
                )
                assertEquals(rootId, stagingFolder?.parentId)
                assertTrue(aisDeleteCalls(calls).isEmpty())
                assertTrue(extractUdpFolderMoves(sim).none { it.newParentId == trashId })
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleRejectsMultiRecipientForNoCopyAndMovesNoCopyForSingleRecipient(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(objectsId)

                val _ = assertThrows(IllegalArgumentException::class.java) {
                    runBlocking {
                        val _ = session.deliverGiftBundleAsync(
                            request = GiftBundleDeliveryRequest(
                                folderName = "Invalid Multi No-Copy",
                                folderIds = emptyList(),
                                itemIds = listOf(noCopyItemId),
                                recipients = listOf(recipientA, recipientB),
                            ),
                        )
                    }
                }
                assertTrue("No offers should be sent when multi-recipient no-copy validation fails", extractInventoryOffers(sim).isEmpty())

                val singleResult = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Single No-Copy Gift",
                        folderIds = emptyList(),
                        itemIds = listOf(noCopyItemId),
                        recipients = listOf(recipientA),
                        keepLocalCopy = false,
                    ),
                )
                assertTrue("Single-recipient no-copy gift should succeed: $singleResult", singleResult.allSucceeded)
                assertEquals(1, singleResult.succeededCount)
                assertNull("No-copy item must be removed from local inventory after transfer", session.inventory.value.findItem(noCopyItemId))
                assertFalse(
                    "No-copy gift staging folder must not be automatically cleaned up",
                    singleResult.stagingFolderCleanedUp,
                )
                assertEquals(
                    GiftBundleStagingFolderDisposition.RETAINED_NO_COPY_PROTECTION,
                    singleResult.stagingFolderDisposition,
                )
                val stagingFolder = session.inventory.value.folders[singleResult.stagingFolderId]
                assertNotNull("Staging folder must remain intact to protect no-copy delivery", stagingFolder)
                assertEquals(rootId, stagingFolder?.parentId)
                assertFalse(session.inventory.value.isFolderInTrash(singleResult.stagingFolderId!!))
                assertTrue("No AISv3 DELETE should be issued for no-copy gift cleanup", aisDeleteCalls(calls).isEmpty())
                assertTrue(
                    "No UDP move to Trash should be issued for no-copy gift cleanup",
                    extractUdpFolderMoves(sim).none { it.newParentId == trashId },
                )
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleReportsPartialRecipientFailureAndPreservesStagingFolder(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(objectsId)

                // Apply RLVa @share=n right after recipientA is delivered so recipientB fails mid-batch.
                val controllerId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
                var restrictedAfterFirst = false

                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Partial Gift Pack",
                        folderIds = emptyList(),
                        itemIds = listOf(copyItemAId),
                        recipients = listOf(recipientA, recipientB),
                        keepLocalCopy = false,
                    ),
                    onProgress = { progress ->
                        if (!restrictedAfterFirst &&
                            progress.phase == GiftBundleDeliveryPhase.DELIVERING &&
                            progress.completedRecipients == 1
                        ) {
                            restrictedAfterFirst = true
                            session.rlva.enabled = true
                            val _ = session.rlva.processCommand(controllerId, "Collar", "@share=n")
                        }
                    },
                )

                assertFalse(result.allSucceeded)
                assertEquals(1, result.succeededCount)
                assertEquals(1, result.failedCount)
                assertFalse("Staging folder must NOT be deleted when any recipient fails", result.stagingFolderCleanedUp)
                assertEquals(GiftBundleStagingFolderDisposition.RETAINED_ON_FAILURE, result.stagingFolderDisposition)
                assertNotNull(session.inventory.value.folders[result.stagingFolderId])
                assertTrue(aisDeleteCalls(calls).isEmpty())
                val bulkSummary = result.toBulkInventoryResult()
                assertEquals(2, bulkSummary.total)
                assertEquals(1, bulkSummary.succeeded)
                assertEquals(1, bulkSummary.failed)
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleWithNoCopyFolderPreservesStagingFolderWhenKeepLocalCopyIsFalse(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(noCopyFolderId)

                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "No-Copy Folder Gift",
                        folderIds = listOf(noCopyFolderId),
                        itemIds = emptyList(),
                        recipients = listOf(recipientA),
                        keepLocalCopy = false,
                    ),
                )

                assertTrue("Expected delivery success: $result", result.allSucceeded)
                assertFalse(result.stagingFolderCleanedUp)
                assertEquals(GiftBundleStagingFolderDisposition.RETAINED_NO_COPY_PROTECTION, result.stagingFolderDisposition)
                val stagingFolder = session.inventory.value.folders[result.stagingFolderId]
                assertNotNull("Staging folder must remain intact for no-copy folder gifts", stagingFolder)
                assertEquals(rootId, stagingFolder?.parentId)
                assertTrue(aisDeleteCalls(calls).isEmpty())
                assertTrue(extractUdpFolderMoves(sim).none { it.newParentId == trashId })
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundlePreservesStagingFolderSafelyWhenGridHasNoTrashFolder(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim, includeTrash = false))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolder(objectsId)

                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "No Trash Grid Pack",
                        folderIds = emptyList(),
                        itemIds = listOf(copyItemAId),
                        recipients = listOf(recipientA),
                        keepLocalCopy = false,
                    ),
                )

                assertTrue("Delivery must succeed even if grid has no Trash folder: $result", result.allSucceeded)
                assertFalse(result.stagingFolderCleanedUp)
                assertEquals(GiftBundleStagingFolderDisposition.RETAINED_NO_TRASH, result.stagingFolderDisposition)
                assertNotNull("Expected non-fatal cleanup note when Trash is absent", result.cleanupError)
                val stagingFolder = session.inventory.value.folders[result.stagingFolderId]
                assertNotNull("Staging folder must be preserved safely when grid has no Trash", stagingFolder)
                assertEquals(rootId, stagingFolder?.parentId)
                assertTrue(aisDeleteCalls(calls).isEmpty())
                assertTrue(extractUdpFolderMoves(sim).isEmpty())
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleHoldsSubtreePinsThroughAssemblyUnderLowCacheLimitsAndReleasesAfter(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        val nestedSubfolderId = UUID.fromString("00000000-0000-4000-8000-0000000000ac")
        val nestedCopyItemId = UUID.fromString("10000000-0000-4000-8000-000000000005")
        val extraFolders = listOf(
            InventoryFolder(nestedSubfolderId, sourceFolderId, "Nested Accessories", -1, 1),
        )
        val extraFolderItems = mapOf(
            nestedSubfolderId to listOf(
                mapOf(
                    "item_id" to nestedCopyItemId,
                    "parent_id" to nestedSubfolderId,
                    "name" to "Silver Spoon",
                    "type" to 6,
                    "inv_type" to 6,
                    "desc" to "Nested copyable item",
                    "asset_id" to UUID.fromString("90000000-0000-4000-8000-000000000005"),
                    "permissions" to mapOf(
                        "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(),
                    ),
                ),
            ),
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(
                    calls = calls,
                    extraFolders = extraFolders,
                    extraFolderItems = extraFolderItems,
                ),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            // Force immediate eviction pressure once subtree pins are released.
            session.inventoryMaxLoadedFolders = 1
            session.inventoryMaxLoadedItems = 1
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim, extraFolders = extraFolders))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                var pinsHeldDuringAssembly = false
                var pinsReleasedBeforeDelivery = false
                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Nested Cache-Bounded Gift",
                        folderIds = listOf(sourceFolderId),
                        itemIds = emptyList(),
                        recipients = listOf(recipientA),
                        keepLocalCopy = true,
                    ),
                    onProgress = { progress ->
                        when (progress.phase) {
                            GiftBundleDeliveryPhase.ASSEMBLING -> {
                                val pins = session.activeSubtreePrefetchPinCounts
                                pinsHeldDuringAssembly = sourceFolderId in pins && nestedSubfolderId in pins
                            }

                            GiftBundleDeliveryPhase.DELIVERING -> {
                                if (progress.completedRecipients == 0) {
                                    pinsReleasedBeforeDelivery = session.activeSubtreePrefetchPinCounts.isEmpty()
                                }
                            }

                            GiftBundleDeliveryPhase.CLEANING_UP -> Unit
                        }
                    },
                )

                assertTrue("Expected delivery success under tight cache limits: $result", result.allSucceeded)
                assertTrue("Subtree pins must remain held when assembly starts", pinsHeldDuringAssembly)
                assertTrue("Subtree pins must be released before recipient delivery begins", pinsReleasedBeforeDelivery)
                assertTrue(
                    "Subtree pins must be empty after delivery finishes",
                    session.activeSubtreePrefetchPinCounts.isEmpty(),
                )

                val stagingId = result.stagingFolderId!!
                val copiedSourceFolder = session.inventory.value.folders.values.singleOrNull {
                    it.parentId == stagingId && it.name == "Gift Source"
                }
                assertNotNull("Expected copied source folder under staging folder", copiedSourceFolder)
                val copiedNestedFolder = session.inventory.value.folders.values.singleOrNull {
                    it.parentId == copiedSourceFolder!!.id && it.name == "Nested Accessories"
                }
                assertNotNull("Expected copied nested subfolder under copied source folder", copiedNestedFolder)

                val copiedItems = extractCopiedItems(sim)
                assertTrue(
                    "Expected parent folder item to be copied into copied source folder, got: $copiedItems",
                    (copyItemBId to copiedSourceFolder!!.id) in copiedItems,
                )
                assertTrue(
                    "Expected nested folder item to be copied into copied nested subfolder, got: $copiedItems",
                    (nestedCopyItemId to copiedNestedFolder!!.id) in copiedItems,
                )
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun deliverGiftBundleFailsAssemblyWithErrorWhenSourceFolderBecomesUnloaded(): Unit = runBlocking {
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = buildTestHttp(calls),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val responder = scope.launchInventoryMutationResponder(sim)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val result = session.deliverGiftBundleAsync(
                    request = GiftBundleDeliveryRequest(
                        folderName = "Unloaded Source Gift",
                        folderIds = listOf(sourceFolderId),
                        itemIds = emptyList(),
                        recipients = listOf(recipientA),
                        keepLocalCopy = false,
                    ),
                    onProgress = { progress ->
                        if (progress.phase == GiftBundleDeliveryPhase.ASSEMBLING) {
                            // Simulate concurrent invalidation clearing the folder from loaded state.
                            session.markInventoryFolderStale(sourceFolderId)
                        }
                    },
                )

                assertFalse("Gift delivery must fail when source folder is not loaded", result.allSucceeded)
                assertNotNull("Expected assemblyError when source folder is unloaded", result.assemblyError)
                assertTrue(
                    "Expected error message to mention unloaded folder, got: ${result.assemblyError}",
                    result.assemblyError!!.contains("not loaded", ignoreCase = true),
                )
                assertEquals(GiftBundleStagingFolderDisposition.RETAINED_ON_FAILURE, result.stagingFolderDisposition)
                assertTrue("No recipient offers may be sent when assembly fails", extractInventoryOffers(sim).isEmpty())
                val stagingId = result.stagingFolderId
                assertNotNull(stagingId)
                val orphanedSubfolders = session.inventory.value.folders.values.filter { it.parentId == stagingId }
                assertTrue(
                    "Must not create orphaned empty subfolder when source folder is unloaded",
                    orphanedSubfolders.isEmpty(),
                )
                assertTrue(
                    "Subtree pins must be released even when assembly fails",
                    session.activeSubtreePrefetchPinCounts.isEmpty(),
                )
            } finally {
                responder.cancel()
                scope.cancel()
            }
        }
    }
}
