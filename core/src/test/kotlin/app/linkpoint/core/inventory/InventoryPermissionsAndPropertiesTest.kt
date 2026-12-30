package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AvatarTextureSlots
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class InventoryPermissionsAndPropertiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
    private val userFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val itemId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val noTransferItemId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val recipientId = UUID.fromString("20000000-0000-4000-8000-000000000099")

    @Test
    fun inventoryItemPermissionBitmaskHelpersDecodeOwnerBaseNextOwnerGroupAndEveryone() {
        val copyModOnly = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY
        val transOnly = InventoryPermissions.PERM_TRANSFER
        val item = InventoryItem(
            id = itemId,
            parentId = userFolderId,
            name = "Mesh Jacket - Onyx",
            assetType = 5,
            invType = 18,
            description = "Tailored jacket",
            assetId = UUID.randomUUID(),
            baseMask = copyModOnly or InventoryPermissions.PERM_TRANSFER,
            ownerMask = copyModOnly,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = 0L,
            nextOwnerMask = transOnly,
        )

        assertTrue(item.canOwnerCopy)
        assertTrue(item.canOwnerModify)
        assertFalse(item.canOwnerTransfer)
        assertTrue(item.canBaseCopy)
        assertTrue(item.canBaseModify)
        assertTrue(item.canBaseTransfer)
        assertFalse(item.canNextOwnerCopy)
        assertFalse(item.canNextOwnerModify)
        assertTrue(item.canNextOwnerTransfer)
        assertTrue(item.canGroupCopy)
        assertFalse(item.canGroupModify)
        assertFalse(item.canGroupTransfer)
        assertFalse(item.canEveryoneCopy)
        assertEquals(copyModOnly, item.effectiveAllowedMask())
        assertEquals("Copy · Mod · No Trans", item.permissionSummary())
    }

    @Test
    fun encodeInventoryOfferBucketEncodesSingleItemAndCategoryFolder() {
        val itemBucket = Messages.encodeInventoryOfferBucket(assetType = 3, objectId = itemId)
        val parsedItem = Messages.parseInventoryOfferBucket(itemBucket)
        assertEquals(17, itemBucket.size)
        assertEquals(3, parsedItem.assetType)
        assertEquals(itemId, parsedItem.objectId)

        val folderBucket = Messages.encodeInventoryOfferBucket(assetType = 8, objectId = userFolderId)
        val parsedFolder = Messages.parseInventoryOfferBucket(folderBucket)
        assertEquals(17, folderBucket.size)
        assertEquals(8, parsedFolder.assetType)
        assertEquals(userFolderId, parsedFolder.objectId)
    }

    @Test
    fun updateInventoryItemEncodesWirePacketWithCrc() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val item = InventoryItem(
            id = itemId,
            parentId = userFolderId,
            name = "Club Landmark",
            assetType = 3,
            invType = 3,
            description = "Updated description",
            assetId = UUID.randomUUID(),
            creatorId = agentId,
            ownerId = agentId,
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = 0L,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            saleType = InventorySaleType.COPY,
            salePrice = 250,
            creationDate = 1700000000,
        )

        val packet = Messages.updateInventoryItem(agentId, sessionId, item)
        assertEquals(Msg.UpdateInventoryItem, packet.id)
        assertTrue(packet.reliable)

        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(Messages.NULL_UUID, r.uuid()) // AgentData.TransactionID
        assertEquals(1, r.u8()) // InventoryData block count
        assertEquals(item.id, r.uuid())
        assertEquals(item.parentId, r.uuid())
        assertEquals(0L, r.u32()) // CallbackID
        assertEquals(item.creatorId, r.uuid())
        assertEquals(item.ownerId, r.uuid())
        assertEquals(item.groupId, r.uuid())
        assertEquals(item.baseMask, r.u32())
        assertEquals(item.ownerMask, r.u32())
        assertEquals(item.groupMask, r.u32())
        assertEquals(item.everyoneMask, r.u32())
        assertEquals(item.nextOwnerMask, r.u32())
        assertEquals(item.groupOwned, r.bool())
        assertEquals(Messages.NULL_UUID, r.uuid()) // InventoryData.TransactionID
        assertEquals(item.assetType, r.s8())
        assertEquals(item.invType, r.s8())
        assertEquals(item.flags.toLong() and 0xFFFFFFFFL, r.u32())
        assertEquals(item.saleType, r.u8())
        assertEquals(item.salePrice, r.s32())
        assertEquals(item.name, r.str1())
        assertEquals(item.description, r.str1())
        assertEquals(item.creationDate, r.s32())
        assertEquals(item.computeCrc32(), r.u32())
    }

    @Test
    fun aisClientPatchItemPropertiesAndRepositoryFallbackToUdp() = runBlocking {
        val calls = mutableListOf<Triple<String, String, Pair<String?, Map<String, String>>>>()
        val transport = FakeAisTransport { method, url, body, headers ->
            calls += Triple(method, url, body to headers)
            AisHttpResponse(200, """{"item_id":"$itemId"}""")
        }
        val aisClient = AisClient(transport, "https://grid.example/ais")
        val groupUuid = UUID.fromString("30000000-0000-4000-8000-000000000077")
        val update = InventoryItemPropertiesUpdate(
            description = "New vendor notes",
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = 0L,
            saleType = InventorySaleType.COPY,
            salePrice = 150,
            groupId = groupUuid,
            groupOwned = false,
        )
        val updatedItem = InventoryItem(
            id = itemId,
            parentId = userFolderId,
            name = "Demo Box",
            assetType = 6,
            invType = 6,
            description = "New vendor notes",
            assetId = null,
            groupId = groupUuid,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = 0L,
            saleType = InventorySaleType.COPY,
            salePrice = 150,
        )

        val udpPackets = mutableListOf<InventoryItem>()
        val udpSource = UdpInventoryDataSource(
            packetSender = object : UdpInventoryPacketSender {
                override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
                override fun removeFolder(folderId: UUID) = Unit
                override fun purgeFolder(folderId: UUID) = Unit
                override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
                override fun updateItem(item: InventoryItem) {
                    udpPackets += item
                }
                override fun removeItem(itemId: UUID) = Unit
            },
        )

        val primaryRepo = InventoryRepository(aisClient, udpSource)
        assertEquals(itemId.toString(), primaryRepo.updateItemProperties(updatedItem, update))
        assertEquals(1, calls.size)
        assertEquals("PATCH", calls[0].first)
        assertEquals("https://grid.example/ais/item/$itemId", calls[0].second)
        assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, calls[0].third.second["Content-Type"])
        val body = calls[0].third.first!!
        assertTrue(body.contains("<key>group_id</key><uuid>$groupUuid</uuid>"))
        val parsed = Llsd.parseXml(body).asLlsdMap()!!
        assertEquals("New vendor notes", parsed["desc"])
        val permissions = parsed["permissions"].asLlsdMap()!!
        assertEquals((InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER).toInt(), permissions["next_owner_mask"])
        assertEquals(InventoryPermissions.PERM_COPY.toInt(), permissions["group_mask"])
        assertEquals(0, permissions["everyone_mask"])
        assertEquals(groupUuid, permissions["group_id"])
        assertEquals(false, permissions["is_owner_group"])
        val saleInfo = parsed["sale_info"].asLlsdMap()!!
        assertEquals(InventorySaleType.COPY, saleInfo["sale_type"])
        assertEquals(150, saleInfo["sale_price"])
        assertTrue(udpPackets.isEmpty())

        // Fallback to UDP when AISv3 returns 405 without disabling AISv3 for later calls
        val fallbackAis = AisClient(
            FakeAisTransport { _, _, _, _ -> AisHttpResponse(405, "Method Not Allowed") },
            "https://grid.example/ais",
        )
        val fallbackRepo = InventoryRepository(fallbackAis, udpSource)
        assertEquals(itemId.toString(), fallbackRepo.updateItemProperties(updatedItem, update))
        assertFalse(fallbackRepo.isAisDisabled)
        assertEquals(1, udpPackets.size)
        assertEquals(itemId, udpPackets[0].id)
        assertTrue(udpSource.operationLog.any { it.contains("UDP:UpdateInventoryItem") })
    }

    @Test
    fun viewerSessionSharesTransferableItemAndBlocksNonTransferableAndProtectedFolders() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val noCopyItemId = UUID.fromString("00000000-0000-4000-8000-0000000000a1")
        val trashedItemId = UUID.fromString("00000000-0000-4000-8000-0000000000a2")
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://fake.grid/fetch")).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to itemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Gift Landmark",
                                            "type" to 3,
                                            "inv_type" to 3,
                                            "desc" to "Transferable",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
                                                "next_owner_mask" to InventoryPermissions.PERM_TRANSFER,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to noTransferItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Personal Jacket",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "desc" to "No transfer",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_COPY,
                                                "owner_mask" to InventoryPermissions.PERM_COPY,
                                                "next_owner_mask" to 0L,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to noCopyItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Rare Token",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "No copy",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_TRANSFER,
                                                "owner_mask" to InventoryPermissions.PERM_TRANSFER,
                                                "next_owner_mask" to InventoryPermissions.PERM_TRANSFER,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to trashFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to trashedItemId,
                                            "parent_id" to trashFolderId,
                                            "name" to "Trashed Gift",
                                            "type" to 3,
                                            "inv_type" to 3,
                                            "desc" to "In trash",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
                                                "next_owner_mask" to InventoryPermissions.PERM_TRANSFER,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                InventoryFolder(userFolderId, rootId, "Gifts", -1, 1),
                InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Alice",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                it["FetchInventoryDescendents2"] != null
            }
            session.fetchInventoryFolder(userFolderId)

            // Share transferable item
            val offerSessionId = session.shareInventoryItem(itemId, recipientId, "Bob Resident")
            assertTrue("Offer session ID must be a fresh UUID", offerSessionId != itemId && offerSessionId != Messages.NULL_UUID)
            val offerBody = sim.awaitState(what = "ImprovedInstantMessage inventory offer") {
                sim.packets.firstOrNull { (msgId, pktBody) ->
                    if (msgId != Msg.ImprovedInstantMessage) return@firstOrNull false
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
                    val imSession = r.uuid()
                    toId == recipientId && dialog == ImDialog.INVENTORY_OFFERED && imSession == offerSessionId
                }?.second
            }
            val r = WireReader(offerBody)
            r.uuid()
            r.uuid()
            r.bool()
            r.uuid()
            r.u32()
            r.uuid()
            r.vec3()
            r.u8()
            r.u8()
            assertEquals(offerSessionId, r.uuid())
            r.u32()
            r.str1() // fromName
            assertEquals("Gift Landmark", r.str2())
            val parsedBucket = Messages.parseInventoryOfferBucket(r.bin2())
            assertEquals(3, parsedBucket.assetType)
            assertEquals(itemId, parsedBucket.objectId)
            assertTrue("Copyable item stays in local inventory", session.inventory.value.findItem(itemId) != null)

            // No-copy transferable item is removed locally after sending
            val noCopyOfferId = session.shareInventoryItem(noCopyItemId, recipientId, "Bob Resident")
            assertTrue("No-copy offer must use a distinct transaction UUID", noCopyOfferId != offerSessionId && noCopyOfferId != noCopyItemId)
            assertTrue("No-copy item must be removed locally", session.inventory.value.findItem(noCopyItemId) == null)

            // Non-transferable item must be blocked
            try {
                session.shareInventoryItem(noTransferItemId, recipientId, "Bob Resident")
                fail("Non-transferable item should not be shareable")
            } catch (_: IllegalArgumentException) {
                // Expected
            }

            // Trashed item must be blocked
            try {
                session.shareInventoryItem(trashedItemId, recipientId, "Bob Resident")
                fail("Trashed item should not be shareable")
            } catch (_: IllegalArgumentException) {
                // Expected
            }

            // Self recipient must be blocked
            try {
                session.shareInventoryItem(itemId, sim.agent, "Alice Tester")
                fail("Self recipient should not be shareable")
            } catch (_: IllegalArgumentException) {
                // Expected
            }

            // Protected system folder must be blocked
            try {
                session.shareInventoryFolder(inboxId, recipientId, "Bob Resident")
                fail("Protected system folder should not be shareable")
            } catch (_: IllegalArgumentException) {
                // Expected
            }

            // Update item properties clamps disallowed bits against ownerMask & baseMask
            val updated = session.updateInventoryItemPropertiesAsync(
                noTransferItemId,
                InventoryItemPropertiesUpdate(
                    description = "Updated jacket desc",
                    nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
                    saleType = InventorySaleType.COPY,
                    salePrice = 99,
                ),
            )
            assertEquals("Updated jacket desc", updated.description)
            assertTrue("Copy bit is allowed by ownerMask & baseMask", updated.canNextOwnerCopy)
            assertFalse("Transfer bit must be clamped out when owner lacks PERM_TRANSFER", updated.canNextOwnerTransfer)
            assertEquals(InventorySaleType.COPY, updated.saleType)
            assertEquals(99, updated.salePrice)
            assertEquals(updated, session.inventory.value.findItem(noTransferItemId))

            session.logout()
        } finally {
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun backgroundCrawlerBatchesFoldersRespectsConcurrencyLimitAndStopsOnCancel() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val batchSizes = CopyOnWriteArrayList<Int>()
        try {
            val folderIds = (1..20).map { idx ->
                UUID.fromString("00000000-0000-4000-8000-%012x".format(idx + 100))
            }
            val skeleton = listOf(InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)) +
                folderIds.mapIndexed { idx, id -> InventoryFolder(id, rootId, "Folder $idx", -1, 1) }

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
                    return when {
                        url.endsWith("/seed") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://fake.grid/fetch")).toByteArray(),
                        )

                        url.endsWith("/fetch") -> {
                            val current = inFlight.incrementAndGet()
                            maxInFlight.accumulateAndGet(current, ::maxOf)
                            try {
                                val parsed = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap()
                                val reqFolders = parsed?.get("folders").asLlsdList().orEmpty()
                                batchSizes += reqFolders.size
                                delay(40)
                                val replyFolders = reqFolders.mapNotNull { entry ->
                                    val fid = entry.asLlsdMap()?.get("folder_id") as? UUID ?: return@mapNotNull null
                                    val childCategories = skeleton
                                        .filter { it.parentId == fid }
                                        .map { child ->
                                            mapOf(
                                                "category_id" to child.id,
                                                "parent_id" to fid,
                                                "name" to child.name,
                                                "type_default" to child.typeDefault,
                                                "version" to child.version,
                                            )
                                        }
                                    mapOf(
                                        "folder_id" to fid,
                                        "categories" to childCategories,
                                        "items" to listOf(
                                            mapOf(
                                                "item_id" to UUID.randomUUID(),
                                                "parent_id" to fid,
                                                "name" to "Item in $fid",
                                                "type" to 7,
                                                "inv_type" to 7,
                                                "desc" to "",
                                            ),
                                        ),
                                    )
                                }
                                HttpResponse(200, Llsd.toXml(mapOf("folders" to replyFolders)).toByteArray())
                            } finally {
                                inFlight.decrementAndGet()
                            }
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
            }

            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 43,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Crawl",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                it["FetchInventoryDescendents2"] != null
            }

            session.startInventoryCrawl(batchSize = 8, maxConcurrentBatches = 2, batchDelayMs = 10L)
            val _ = session.inventoryCrawlProgress.awaitState(timeoutMs = 6_000L, what = "inventory crawl complete") { p ->
                !p.isCrawling && p.loadedFolders >= skeleton.size
            }

            assertTrue("All batches must be <= 8 folders", batchSizes.all { it in 1..8 })
            assertTrue("Concurrency must stay capped at <= 2 in-flight batches", maxInFlight.get() <= 2)
            assertEquals(skeleton.size, session.inventory.value.loaded.size)
            assertEquals(skeleton.size, session.inventoryCrawlProgress.value.indexedItems)

            // Stopping crawl is safe and leaves isCrawling = false
            session.stopInventoryCrawl()
            assertFalse(session.inventoryCrawlProgress.value.isCrawling)

            session.logout()
        } finally {
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateInventoryItemPropertiesRejectsLinksTrashCurrentOutfitAndNoCopyNoTransferMask() = runBlocking {
        val sim = FakeSim()
        val scope = liveIoTestScope()
        val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val currentOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val linkItemId = UUID.fromString("10000000-0000-4000-8000-000000000010")
        val linkFolderItemId = UUID.fromString("10000000-0000-4000-8000-000000000011")
        val trashedItemId = UUID.fromString("10000000-0000-4000-8000-000000000012")
        val cofItemId = UUID.fromString("10000000-0000-4000-8000-000000000013")
        val fullPermItemId = UUID.fromString("10000000-0000-4000-8000-000000000014")
        val modOnlyItemId = UUID.fromString("10000000-0000-4000-8000-000000000015")
        val zeroAllowedItemId = UUID.fromString("10000000-0000-4000-8000-000000000016")
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://fake.grid/fetch")).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to linkItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Linked Jacket",
                                            "type" to 24,
                                            "inv_type" to 18,
                                            "asset_id" to fullPermItemId,
                                            "desc" to "Link to jacket",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to linkFolderItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Linked Folder",
                                            "type" to 25,
                                            "inv_type" to 8,
                                            "asset_id" to userFolderId,
                                            "desc" to "Link to folder",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to fullPermItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Full Perm Object",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Original",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to modOnlyItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Modify Only Object",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Mod only",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_MODIFY,
                                                "owner_mask" to InventoryPermissions.PERM_MODIFY,
                                                "next_owner_mask" to InventoryPermissions.PERM_MODIFY,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to zeroAllowedItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Restricted Object",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Zero allowed",
                                            "permissions" to mapOf(
                                                "base_mask" to 0L,
                                                "owner_mask" to 0L,
                                                "next_owner_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to trashFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to trashedItemId,
                                            "parent_id" to trashFolderId,
                                            "name" to "Trashed Object",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "In trash",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to currentOutfitFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to cofItemId,
                                            "parent_id" to currentOutfitFolderId,
                                            "name" to "Worn Entry",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "desc" to "In COF",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(userFolderId, rootId, "Objects", 6, 1),
                InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
                InventoryFolder(currentOutfitFolderId, rootId, "Current Outfit", 46, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 44,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Guard",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                it["FetchInventoryDescendents2"] != null
            }
            session.fetchInventoryFolder(userFolderId)

            // AT_LINK item must be rejected
            try {
                session.updateInventoryItemPropertiesAsync(
                    linkItemId,
                    InventoryItemPropertiesUpdate(description = "Should fail"),
                )
                fail("Inventory link (AT_LINK) must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("link", ignoreCase = true))
            }

            // AT_LINK_FOLDER item must be rejected
            try {
                session.updateInventoryItemPropertiesAsync(
                    linkFolderItemId,
                    InventoryItemPropertiesUpdate(description = "Should fail"),
                )
                fail("Inventory folder link (AT_LINK_FOLDER) must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("link", ignoreCase = true))
            }

            // Trashed item must be rejected
            try {
                session.updateInventoryItemPropertiesAsync(
                    trashedItemId,
                    InventoryItemPropertiesUpdate(description = "Should fail"),
                )
                fail("Trashed item must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("Trash", ignoreCase = true))
            }

            // Current Outfit entry must be rejected
            try {
                session.updateInventoryItemPropertiesAsync(
                    cofItemId,
                    InventoryItemPropertiesUpdate(description = "Should fail"),
                )
                fail("Current Outfit entry must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("Current Outfit", ignoreCase = true))
            }

            // Next-Owner mask clearing both Copy and Transfer must be rejected when allowed permits either
            try {
                session.updateInventoryItemPropertiesAsync(
                    fullPermItemId,
                    InventoryItemPropertiesUpdate(nextOwnerMask = InventoryPermissions.PERM_MODIFY),
                )
                fail("No-Copy + No-Transfer nextOwnerMask must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("Copy or Transfer", ignoreCase = true))
            }

            // Updating description without nextOwnerMask still succeeds
            val descOnly = session.updateInventoryItemPropertiesAsync(
                fullPermItemId,
                InventoryItemPropertiesUpdate(description = "Updated description"),
            )
            assertEquals("Updated description", descOnly.description)

            // Valid Next-Owner mask keeping Transfer (and preserving non-CMT PERM_MOVE) succeeds
            val transferOnly = session.updateInventoryItemPropertiesAsync(
                fullPermItemId,
                InventoryItemPropertiesUpdate(nextOwnerMask = InventoryPermissions.PERM_TRANSFER),
            )
            assertFalse(transferOnly.canNextOwnerCopy)
            assertTrue(transferOnly.canNextOwnerTransfer)
            assertTrue((transferOnly.nextOwnerMask and InventoryPermissions.PERM_MOVE) != 0L)

            // When effectiveAllowedMask permits neither Copy nor Transfer, clearing both is allowed
            val modOnlyUpdated = session.updateInventoryItemPropertiesAsync(
                modOnlyItemId,
                InventoryItemPropertiesUpdate(nextOwnerMask = 0L),
            )
            assertEquals(0L, modOnlyUpdated.nextOwnerMask)

            val zeroAllowedUpdated = session.updateInventoryItemPropertiesAsync(
                zeroAllowedItemId,
                InventoryItemPropertiesUpdate(nextOwnerMask = 0L),
            )
            assertEquals(0L, zeroAllowedUpdated.nextOwnerMask)

            session.logout()
        } finally {
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun updateInventoryPermissionsBulkAsyncSkipsReadOnlyClampsMasksReportsProgressAndRetainsFailedIds(): Unit = runBlocking {
        val sim = FakeSim()
        val executor = java.util.concurrent.Executors.newCachedThreadPool()
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        val trashFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val cofFolderId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val fullPermItemId = UUID.fromString("10000000-0000-4000-8000-000000000110")
        val copyOnlyItemId = UUID.fromString("10000000-0000-4000-8000-000000000111")
        val linkItemId = UUID.fromString("10000000-0000-4000-8000-000000000112")
        val trashedItemId = UUID.fromString("10000000-0000-4000-8000-000000000113")
        val cofItemId = UUID.fromString("10000000-0000-4000-8000-000000000114")
        val missingItemId = UUID.fromString("10000000-0000-4000-8000-000000000115")
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://fake.grid/fetch")).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to fullPermItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Full Perm Coat",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY),
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to copyOnlyItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Copy Only Script",
                                            "type" to 10,
                                            "inv_type" to 10,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY),
                                                "owner_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY),
                                                "next_owner_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY),
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to linkItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Linked Coat",
                                            "type" to 24,
                                            "inv_type" to 18,
                                            "asset_id" to fullPermItemId,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to trashFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to trashedItemId,
                                            "parent_id" to trashFolderId,
                                            "name" to "Trashed Coat",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to cofFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to cofItemId,
                                            "parent_id" to cofFolderId,
                                            "name" to "Worn Coat",
                                            "type" to 5,
                                            "inv_type" to 18,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                                "group_mask" to 0L,
                                                "everyone_mask" to 0L,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(userFolderId, rootId, "Fatpack", -1, 1),
                InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
                InventoryFolder(cofFolderId, rootId, "Current Outfit", 46, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 45,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Bulk",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                it["FetchInventoryDescendents2"] != null
            }
            session.fetchInventoryFolder(userFolderId)

            val progressUpdates = mutableListOf<Pair<Int, Int>>()
            val updatedIds = mutableListOf<UUID>()

            val result = session.updateInventoryPermissionsBulkAsync(
                itemIds = listOf(
                    fullPermItemId,
                    copyOnlyItemId,
                    linkItemId,
                    trashedItemId,
                    cofItemId,
                    missingItemId,
                ),
                nextOwnerMask = InventoryPermissions.PERM_TRANSFER,
                groupMask = InventoryPermissions.PERM_COPY,
                everyoneMask = InventoryPermissions.PERM_COPY,
                onProgress = { done, total -> progressUpdates.add(done to total) },
                onItemUpdated = { id -> updatedIds.add(id) },
            )

            assertEquals(2, result.succeeded)
            assertEquals(1, result.failed)
            assertEquals(setOf(missingItemId), result.failedIds)
            assertEquals(setOf(fullPermItemId, copyOnlyItemId), updatedIds.toSet())
            assertEquals(3, progressUpdates.size)
            assertEquals(3 to 3, progressUpdates.last())

            val invAfter = session.inventory.value
            val updatedFull = invAfter.findItem(fullPermItemId)!!
            assertFalse(updatedFull.canNextOwnerCopy)
            assertTrue(updatedFull.canNextOwnerTransfer)
            assertTrue((updatedFull.nextOwnerMask and InventoryPermissions.PERM_MOVE) != 0L)
            assertTrue((updatedFull.groupMask and InventoryPermissions.PERM_COPY) != 0L)
            assertTrue((updatedFull.everyoneMask and InventoryPermissions.PERM_COPY) != 0L)

            val updatedCopyOnly = invAfter.findItem(copyOnlyItemId)!!
            assertTrue("Copy-only item must keep Copy to satisfy Copy-or-Transfer invariant", updatedCopyOnly.canNextOwnerCopy)
            assertFalse("Copy-only item must not gain Transfer bit", updatedCopyOnly.canNextOwnerTransfer)
            assertTrue((updatedCopyOnly.groupMask and InventoryPermissions.PERM_COPY) != 0L)
            assertTrue((updatedCopyOnly.everyoneMask and InventoryPermissions.PERM_COPY) != 0L)

            // Read-only items must remain completely untouched
            assertEquals(0L, invAfter.findItem(linkItemId)!!.groupMask)
            assertEquals(0L, invAfter.findItem(trashedItemId)!!.groupMask)
            assertEquals(0L, invAfter.findItem(cofItemId)!!.groupMask)

            // Read-only-only batch returns 0 succeeded / 0 failed cleanly
            val readOnlyResult = session.updateInventoryPermissionsBulkAsync(
                itemIds = listOf(linkItemId, trashedItemId, cofItemId),
                nextOwnerMask = InventoryPermissions.PERM_COPY,
            )
            assertEquals(0, readOnlyResult.succeeded)
            assertEquals(0, readOnlyResult.failed)

            session.logout()
        } finally {
            scope.cancel()
            executor.shutdownNow()
            sim.close()
        }
    }

    @Test
    fun updateInventoryPermissionsBulkAsyncPreservesUnshownGroupAndEveryoneModifyTransferBitsWhenScopedToCopy(): Unit = runBlocking {
        val sim = FakeSim()
        val executor = java.util.concurrent.Executors.newCachedThreadPool()
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        val scopedItemId = UUID.fromString("10000000-0000-4000-8000-000000000120")
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://fake.grid/fetch")).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to scopedItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "Shared Builder Kit",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to (InventoryPermissions.PERM_MOVE or InventoryPermissions.PERM_COPY),
                                                "group_mask" to (InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER),
                                                "everyone_mask" to (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(userFolderId, rootId, "Builder Kits", -1, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 46,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Scope",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 capability") {
                it["FetchInventoryDescendents2"] != null
            }
            session.fetchInventoryFolder(userFolderId)

            // Enable Group Copy and disable Everyone Copy while scoping editable bits to PERM_COPY
            val firstResult = session.updateInventoryPermissionsBulkAsync(
                itemIds = listOf(scopedItemId),
                nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
                groupMask = InventoryPermissions.PERM_COPY,
                everyoneMask = 0L,
                groupEditableBits = InventoryPermissions.PERM_COPY,
                everyoneEditableBits = InventoryPermissions.PERM_COPY,
            )
            assertEquals(1, firstResult.succeeded)
            assertEquals(0, firstResult.failed)

            val afterFirst = session.inventory.value.findItem(scopedItemId)!!
            assertTrue("Group Copy must be enabled", afterFirst.canGroupCopy)
            assertTrue("Group Modify must be preserved", afterFirst.canGroupModify)
            assertTrue("Group Transfer must be preserved", afterFirst.canGroupTransfer)
            assertFalse("Everyone Copy must be disabled", afterFirst.canEveryoneCopy)
            assertTrue(
                "Everyone Modify must be preserved",
                (afterFirst.everyoneMask and InventoryPermissions.PERM_MODIFY) != 0L,
            )
            assertTrue(
                "Everyone Transfer must be preserved",
                (afterFirst.everyoneMask and InventoryPermissions.PERM_TRANSFER) != 0L,
            )

            // Now disable Group Copy while keeping Group Modify and Transfer intact
            val secondResult = session.updateInventoryPermissionsBulkAsync(
                itemIds = listOf(scopedItemId),
                groupMask = 0L,
                everyoneMask = InventoryPermissions.PERM_COPY,
                groupEditableBits = InventoryPermissions.PERM_COPY,
                everyoneEditableBits = InventoryPermissions.PERM_COPY,
            )
            assertEquals(1, secondResult.succeeded)
            assertEquals(0, secondResult.failed)

            val afterSecond = session.inventory.value.findItem(scopedItemId)!!
            assertFalse("Group Copy must be disabled", afterSecond.canGroupCopy)
            assertTrue("Group Modify must remain preserved", afterSecond.canGroupModify)
            assertTrue("Group Transfer must remain preserved", afterSecond.canGroupTransfer)
            assertTrue("Everyone Copy must be re-enabled", afterSecond.canEveryoneCopy)
            assertTrue(
                "Everyone Modify must remain preserved",
                (afterSecond.everyoneMask and InventoryPermissions.PERM_MODIFY) != 0L,
            )
            assertTrue(
                "Everyone Transfer must remain preserved",
                (afterSecond.everyoneMask and InventoryPermissions.PERM_TRANSFER) != 0L,
            )

            session.logout()
        } finally {
            scope.cancel()
            executor.shutdownNow()
            sim.close()
        }
    }

    @Test
    fun updateInventoryItemPropertiesAsyncCommitsThumbnailSetAndClearWhenAisSucceeds(): Unit = runBlocking {
        val sim = FakeSim()
        val executor = java.util.concurrent.Executors.newCachedThreadPool()
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        val thumbItemId = UUID.fromString("10000000-0000-4000-8000-000000000201")
        val initialThumbId = UUID.fromString("30000000-0000-4000-8000-000000000201")
        val updatedThumbId = UUID.fromString("30000000-0000-4000-8000-000000000202")
        val patchRequests = CopyOnWriteArrayList<String>()
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "https://fake.grid/fetch",
                                "InventoryAPIv3" to "https://fake.grid/ais",
                            ),
                        ).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to thumbItemId,
                                            "parent_id" to userFolderId,
                                            "name" to "AIS Thumbnail Item",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Initial desc",
                                            "thumbnail" to mapOf("asset_id" to initialThumbId),
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    method == "PATCH" && url == "https://fake.grid/ais/item/$thumbItemId" -> {
                        patchRequests += body?.toString(Charsets.UTF_8).orEmpty()
                        HttpResponse(200, Llsd.toXml(mapOf("item_id" to thumbItemId)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(userFolderId, rootId, "Objects", 6, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 47,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Ais",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 and InventoryAPIv3 capabilities") {
                it["FetchInventoryDescendents2"] != null && it["InventoryAPIv3"] != null
            }
            session.fetchInventoryFolder(userFolderId)
            assertEquals(initialThumbId, session.inventory.value.findItem(thumbItemId)?.thumbnailId)

            val setResult = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(
                    description = "Updated over AIS",
                    thumbnailId = updatedThumbId,
                ),
            )
            assertEquals("Updated over AIS", setResult.description)
            assertEquals(updatedThumbId, setResult.thumbnailId)
            assertEquals(setResult, session.inventory.value.findItem(thumbItemId))

            val clearedByFlag = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(
                    description = "Cleared by flag",
                    clearThumbnail = true,
                ),
            )
            assertEquals("Cleared by flag", clearedByFlag.description)
            assertNull(clearedByFlag.thumbnailId)
            assertEquals(clearedByFlag, session.inventory.value.findItem(thumbItemId))

            val _ = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(thumbnailId = updatedThumbId),
            )
            val clearedByNullUuid = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(
                    description = "Cleared by null UUID",
                    thumbnailId = Messages.NULL_UUID,
                ),
            )
            assertEquals("Cleared by null UUID", clearedByNullUuid.description)
            assertNull(clearedByNullUuid.thumbnailId)
            assertEquals(clearedByNullUuid, session.inventory.value.findItem(thumbItemId))

            val _ = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(thumbnailId = updatedThumbId),
            )
            val clearedByBomSentinel = session.updateInventoryItemPropertiesAsync(
                thumbItemId,
                InventoryItemPropertiesUpdate(
                    description = "Cleared by BoM sentinel",
                    thumbnailId = AvatarTextureSlots.BOM_HEAD,
                ),
            )
            assertEquals("Cleared by BoM sentinel", clearedByBomSentinel.description)
            assertNull(clearedByBomSentinel.thumbnailId)
            assertEquals(clearedByBomSentinel, session.inventory.value.findItem(thumbItemId))
            assertEquals(6, patchRequests.size)

            session.logout()
        } finally {
            scope.cancel()
            executor.shutdownNow()
            sim.close()
        }
    }

    @Test
    fun updateInventoryItemPropertiesAsyncPreservesThumbnailOnUdpFallbackForSetAndClear(): Unit = runBlocking {
        val sim = FakeSim()
        val executor = java.util.concurrent.Executors.newCachedThreadPool()
        val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        val itemWithThumbId = UUID.fromString("10000000-0000-4000-8000-000000000210")
        val itemWithoutThumbId = UUID.fromString("10000000-0000-4000-8000-000000000211")
        val existingThumbId = UUID.fromString("30000000-0000-4000-8000-000000000210")
        val candidateThumbId = UUID.fromString("30000000-0000-4000-8000-000000000211")
        try {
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
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "https://fake.grid/fetch",
                                "InventoryAPIv3" to "https://fake.grid/ais",
                            ),
                        ).toByteArray(),
                    )

                    url.endsWith("/fetch") -> {
                        val reply = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to userFolderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to itemWithThumbId,
                                            "parent_id" to userFolderId,
                                            "name" to "Item With Thumbnail",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Original with thumb",
                                            "thumbnail" to mapOf("asset_id" to existingThumbId),
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to itemWithoutThumbId,
                                            "parent_id" to userFolderId,
                                            "name" to "Item Without Thumbnail",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "desc" to "Original without thumb",
                                            "permissions" to mapOf(
                                                "base_mask" to InventoryPermissions.PERM_ALL,
                                                "owner_mask" to InventoryPermissions.PERM_ALL,
                                                "next_owner_mask" to InventoryPermissions.PERM_ALL,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray())
                    }

                    method == "PATCH" && url.startsWith("https://fake.grid/ais/item/") ->
                        HttpResponse(405, "Method Not Allowed".toByteArray())

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val skeleton = listOf(
                InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                InventoryFolder(userFolderId, rootId, "Objects", 6, 1),
            )
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 48,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://fake.grid/seed",
                firstName = "Udp",
                lastName = "Fallback",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 and InventoryAPIv3 capabilities") {
                it["FetchInventoryDescendents2"] != null && it["InventoryAPIv3"] != null
            }
            session.fetchInventoryFolder(userFolderId)
            assertEquals(existingThumbId, session.inventory.value.findItem(itemWithThumbId)?.thumbnailId)
            assertNull(session.inventory.value.findItem(itemWithoutThumbId)?.thumbnailId)

            // Setting thumbnail on an item without one over UDP fallback commits description but keeps null thumbnail
            val setOnNull = session.updateInventoryItemPropertiesAsync(
                itemWithoutThumbId,
                InventoryItemPropertiesUpdate(
                    description = "Updated description over UDP",
                    thumbnailId = candidateThumbId,
                ),
            )
            assertEquals("Updated description over UDP", setOnNull.description)
            assertNull(setOnNull.thumbnailId)
            assertEquals(setOnNull.computeCrc32(), setOnNull.crc32)
            assertEquals(setOnNull, session.inventory.value.findItem(itemWithoutThumbId))

            val _ = sim.awaitState(what = "UDP UpdateInventoryItem packet") {
                sim.packets.any { (msgId, _) -> msgId == Msg.UpdateInventoryItem }
            }

            // Setting a new thumbnail on an item that already has one over UDP fallback preserves existingThumbId
            val setOnExisting = session.updateInventoryItemPropertiesAsync(
                itemWithThumbId,
                InventoryItemPropertiesUpdate(
                    description = "Description updated on UDP",
                    thumbnailId = candidateThumbId,
                ),
            )
            assertEquals("Description updated on UDP", setOnExisting.description)
            assertEquals(existingThumbId, setOnExisting.thumbnailId)
            assertEquals(setOnExisting.computeCrc32(), setOnExisting.crc32)
            assertEquals(setOnExisting, session.inventory.value.findItem(itemWithThumbId))

            // Clearing via clearThumbnail = true on UDP fallback preserves existingThumbId
            val clearFlagFallback = session.updateInventoryItemPropertiesAsync(
                itemWithThumbId,
                InventoryItemPropertiesUpdate(
                    description = "Clear flag on UDP",
                    clearThumbnail = true,
                ),
            )
            assertEquals("Clear flag on UDP", clearFlagFallback.description)
            assertEquals(existingThumbId, clearFlagFallback.thumbnailId)
            assertEquals(clearFlagFallback, session.inventory.value.findItem(itemWithThumbId))

            // Clearing via Messages.NULL_UUID on UDP fallback preserves existingThumbId
            val clearNullUuidFallback = session.updateInventoryItemPropertiesAsync(
                itemWithThumbId,
                InventoryItemPropertiesUpdate(
                    description = "Clear null UUID on UDP",
                    thumbnailId = Messages.NULL_UUID,
                ),
            )
            assertEquals("Clear null UUID on UDP", clearNullUuidFallback.description)
            assertEquals(existingThumbId, clearNullUuidFallback.thumbnailId)
            assertEquals(clearNullUuidFallback, session.inventory.value.findItem(itemWithThumbId))

            // Clearing via BoM sentinel on UDP fallback preserves existingThumbId
            val clearBomFallback = session.updateInventoryItemPropertiesAsync(
                itemWithThumbId,
                InventoryItemPropertiesUpdate(
                    description = "Clear BoM sentinel on UDP",
                    thumbnailId = AvatarTextureSlots.BOM_HEAD,
                ),
            )
            assertEquals("Clear BoM sentinel on UDP", clearBomFallback.description)
            assertEquals(existingThumbId, clearBomFallback.thumbnailId)
            assertEquals(clearBomFallback, session.inventory.value.findItem(itemWithThumbId))

            session.logout()
        } finally {
            scope.cancel()
            executor.shutdownNow()
            sim.close()
        }
    }
}
