package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisMutationResult
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.FakeAisTransport
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class CofMutationOutcomeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")

    private val shapeItemId = UUID.fromString("11111111-0000-4000-8000-000000000001")
    private val shapeAssetId = UUID.fromString("22222222-0000-4000-8000-000000000001")
    private val skinItemId = UUID.fromString("11111111-0000-4000-8000-000000000002")
    private val skinAssetId = UUID.fromString("22222222-0000-4000-8000-000000000002")
    private val hairItemId = UUID.fromString("11111111-0000-4000-8000-000000000003")
    private val hairAssetId = UUID.fromString("22222222-0000-4000-8000-000000000003")
    private val eyesItemId = UUID.fromString("11111111-0000-4000-8000-000000000004")
    private val eyesAssetId = UUID.fromString("22222222-0000-4000-8000-000000000004")
    private val shirtItemId = UUID.fromString("11111111-0000-4000-8000-000000000005")
    private val shirtAssetId = UUID.fromString("22222222-0000-4000-8000-000000000005")
    private val jacketItemId = UUID.fromString("11111111-0000-4000-8000-000000000006")
    private val jacketAssetId = UUID.fromString("22222222-0000-4000-8000-000000000006")
    private val newShapeItemId = UUID.fromString("11111111-0000-4000-8000-000000000007")
    private val newShapeAssetId = UUID.fromString("22222222-0000-4000-8000-000000000007")
    private val attachObjItemId = UUID.fromString("11111111-0000-4000-8000-000000000008")
    private val attachObjAssetId = UUID.fromString("22222222-0000-4000-8000-000000000008")

    private data class HttpCall(
        val method: String,
        val url: String,
        val body: String?,
    )

    private fun skeleton() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        InventoryFolder(outfitFolderId, myOutfitsId, "Cyberpunk Streetwear", -1, 1),
    )

    private fun buildLogin(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Wearable",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeleton(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildHttp(
        includeAis: Boolean,
        calls: MutableList<HttpCall>,
        signal: TestSignal = TestSignal(),
        cofItemsProvider: ((Int) -> List<Map<String, Any>>)? = null,
        extraFolderItemsProvider: ((UUID) -> List<Map<String, Any>>?)? = null,
        failCofFetch: Boolean = false,
        aisDeleteResponse: ((String) -> HttpResponse)? = null,
        includeSsa: Boolean = false,
    ): Http = object : Http {
        private var cofFetchCount = 0
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            calls += HttpCall(method, url, body?.toString(Charsets.UTF_8))
            signal.signal()
            return when {
                url == "https://sim.test/seed" -> {
                    val caps = LinkedHashMap<String, String>().apply {
                        put("FetchInventoryDescendents2", "https://sim.test/inv")
                        if (includeAis) put("InventoryAPIv3", "https://sim.test/ais")
                        if (includeSsa) put("UpdateAvatarAppearance", "https://sim.test/appearance")
                    }
                    HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }

                url == "https://sim.test/appearance" -> {
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("success" to true, "cof_version" to 2)).toByteArray(),
                    )
                }

                url == "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    if (failCofFetch && folderId == cofId) {
                        return HttpResponse(500, ByteArray(0))
                    }
                    val items = when (folderId) {
                        outfitFolderId -> listOf(
                            mapOf(
                                "item_id" to jacketItemId,
                                "parent_id" to outfitFolderId,
                                "name" to "Neon Jacket",
                                "type" to 5,
                                "inv_type" to 18,
                                "flags" to WearableType.JACKET.code,
                                "desc" to "",
                                "asset_id" to jacketAssetId,
                            ),
                            mapOf(
                                "item_id" to newShapeItemId,
                                "parent_id" to outfitFolderId,
                                "name" to "Tall Shape",
                                "type" to 13,
                                "inv_type" to 18,
                                "flags" to WearableType.SHAPE.code,
                                "desc" to "",
                                "asset_id" to newShapeAssetId,
                            ),
                            mapOf(
                                "item_id" to attachObjItemId,
                                "parent_id" to outfitFolderId,
                                "name" to "Cyber Visor",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "desc" to "",
                                "asset_id" to attachObjAssetId,
                            ),
                        )

                        cofId -> {
                            cofFetchCount++
                            cofItemsProvider?.invoke(cofFetchCount) ?: listOf(
                                mapOf(
                                    "item_id" to UUID.fromString("33333333-0000-4000-8000-000000000001"),
                                    "parent_id" to cofId,
                                    "name" to "Classic Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "linked_id" to shirtItemId,
                                ),
                            )
                        }

                        else -> extraFolderItemsProvider?.invoke(folderId).orEmpty()
                    }
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "categories" to emptyList<Any>(),
                                "items" to items,
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                url.startsWith("https://sim.test/ais/category/") && method == "POST" -> {
                    val parsed = body?.let { runCatching { Llsd.parseXml(it) as? Map<*, *> }.getOrNull() }
                    val requestedCount = ((parsed?.get("links") as? List<*>)?.size ?: 1).coerceAtLeast(1)
                    val linksJson = (1..requestedCount).joinToString(",") {
                        """{"item_id":"${UUID.randomUUID()}"}"""
                    }
                    HttpResponse(200, """{"_embedded":{"links":[$linksJson]}}""".toByteArray())
                }

                url.startsWith("https://sim.test/ais/item/") && method == "PATCH" -> {
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                }

                url.startsWith("https://sim.test/ais/item/") && method == "DELETE" -> {
                    aisDeleteResponse?.invoke(url) ?: HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    private fun simAgentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<WornWearable>,
    ): Outgoing {
        val w = WireWriter().uuid(agentId).uuid(sessionId).u32(serialNum).u8(wearables.size)
        for (entry in wearables) {
            w.uuid(entry.itemId).uuid(entry.assetId).u8(entry.wearableType.code and 0xFF)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true)
    }

    private fun installDefaultShapeResponder(
        sim: FakeSim,
        vararg shapeAssets: UUID,
    ) {
        val shapePayload = LLWearable.createDefault(WearableType.SHAPE, "Base Shape").serializeBytes()
        sim.onTransferRequest = { fakeSim, transferId, assetId, assetType ->
            if (assetId in shapeAssets && assetType == 13) {
                fakeSim.inject(Messages.transferInfo(transferId, size = shapePayload.size, status = Messages.TRANSFER_STATUS_OK))
                fakeSim.inject(Messages.transferPacket(transferId, packet = 0, status = Messages.TRANSFER_STATUS_DONE, data = shapePayload))
            } else {
                fakeSim.inject(Messages.transferInfo(transferId, status = Messages.TRANSFER_STATUS_UNKNOWN_SOURCE, size = 0))
            }
        }
    }

    @Test
    fun cofMutationOutcomeReportsServerStateChangedOnPartialFailuresAndFalseOnTotalFailure(): Unit = runBlocking {
        // 0) Verify combine helper semantics.
        assertEquals(
            CofMutationOutcome(succeeded = false, serverStateChanged = true),
            CofMutationOutcome.combine(
                CofMutationOutcome(succeeded = true, serverStateChanged = true),
                CofMutationOutcome.NO_OP_FAILURE,
            ),
        )
        assertEquals(
            CofMutationOutcome(succeeded = false, serverStateChanged = true),
            CofMutationOutcome.combine(
                CofMutationOutcome.NO_OP_FAILURE,
                CofMutationOutcome(succeeded = true, serverStateChanged = true),
            ),
        )
        assertEquals(
            CofMutationOutcome.NO_OP_FAILURE,
            CofMutationOutcome.NO_OP_FAILURE.combine(CofMutationOutcome.NO_OP_FAILURE),
        )

        val localRootId = UUID.randomUUID()
        val localCofId = UUID.randomUUID()
        val localMyOutfitsId = UUID.randomUUID()

        // 1) Partial batch delete failure (PartialBatchDeleteException) -> succeeded = false, serverStateChanged = true.
        run {
            val link1 = InventoryItem(UUID.randomUUID(), localCofId, "Link 1", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val link2 = InventoryItem(UUID.randomUUID(), localCofId, "Link 2", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val partialDeleteAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = itemId == link1.id.toString()
                override suspend fun deleteItemWithVersions(
                    itemId: String,
                ): AisMutationResult<Boolean> = if (itemId == link1.id.toString()) {
                    AisMutationResult(true, mapOf(localCofId.toString() to 2), usedAis = true)
                } else {
                    throw AisHttpException(403, "Forbidden")
                }

                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = localRootId,
                    items = mapOf(localCofId to listOf(link1, link2)),
                    loaded = setOf(localCofId),
                ),
            )
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { localCofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(partialDeleteAis, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.removeLinksByIds(localCofId, listOf(link1.id, link2.id))
            assertFalse("Partial batch delete must report succeeded = false", outcome.succeeded)
            assertTrue("Partial batch delete must report serverStateChanged = true", outcome.serverStateChanged)
        }

        // 2) Partial batch create failure (PartialBatchCreateLinksException) -> succeeded = false, serverStateChanged = true.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), localRootId, "Shirt 1", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val item2 = InventoryItem(UUID.randomUUID(), localRootId, "Shirt 2", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val item3 = InventoryItem(UUID.randomUUID(), localRootId, "Shirt 3", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            var chunkCalls = 0
            val partialCreateClient = AisClient(
                transport = FakeAisTransport { _, _, _, _ ->
                    chunkCalls++
                    if (chunkCalls == 1) {
                        AisHttpResponse(
                            201,
                            """{"_embedded":{"links":[{"item_id":"${UUID.randomUUID()}","target_id":"${item1.id}"},{"item_id":"${UUID.randomUUID()}","target_id":"${item2.id}"}]}}""",
                        )
                    } else {
                        AisHttpResponse(403, "Forbidden")
                    }
                },
                capabilityUrl = "https://grid.example/ais",
                maxLinksPerBatch = 2,
            )
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = localRootId,
                    items = mapOf(localRootId to listOf(item1, item2, item3), localCofId to emptyList()),
                    loaded = setOf(localRootId, localCofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { localCofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(partialCreateClient, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1, item2, item3),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Partial batch create must report succeeded = false", outcome.succeeded)
            assertTrue("Partial batch create must report serverStateChanged = true", outcome.serverStateChanged)
            assertEquals("onCofMutated must fire on partial batch create", 1, mutatedCount.get())
        }

        // 3) Failed post-create COF refresh after 2xx unconfirmed create -> succeeded = false, serverStateChanged = true.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), localRootId, "Shirt Refresh", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val unconfirmed2xxAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = true
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<AisLinkRequest>,
                ): AisMutationResult<List<String?>> = throw AisHttpException(200, "unparseable 2xx body")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = localRootId,
                    items = mapOf(localRootId to listOf(item1), localCofId to emptyList()),
                    loaded = setOf(localRootId, localCofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { localCofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                refreshFolder = { throw IOException("COF refresh failed") },
                repositoryProvider = { InventoryRepository(unconfirmed2xxAis, UdpInventoryDataSource()) },
                canFetchCof = { true },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Failed post-create refresh must report succeeded = false", outcome.succeeded)
            assertTrue("2xx unconfirmed create before failed refresh must report serverStateChanged = true", outcome.serverStateChanged)
            assertEquals("onCofMutated must fire on 2xx unconfirmed create before failed refresh", 1, mutatedCount.get())
        }

        // 4) Failed deferred base-outfit cleanup -> succeeded = false, serverStateChanged = true.
        run {
            val oldOutfitId = UUID.randomUUID()
            val newOutfitId = UUID.randomUUID()
            val oldFolderLinkId = UUID.randomUUID()
            val oldFolder = InventoryFolder(oldOutfitId, localMyOutfitsId, "Old Outfit", 47, 1)
            val newFolder = InventoryFolder(newOutfitId, localMyOutfitsId, "New Outfit", 47, 1)
            val oldFolderLink = InventoryItem(oldFolderLinkId, localCofId, oldFolder.name, ViewerSession.AT_LINK_FOLDER, 8, "", assetId = oldOutfitId)
            val deferredCleanupFailAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = false
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<AisLinkRequest>,
                ): AisMutationResult<List<String?>> = AisMutationResult(
                    value = links.map { UUID.randomUUID().toString() },
                    categoryVersions = mapOf(localCofId.toString() to 2),
                    usedAis = true,
                )
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = localRootId,
                    folders = mapOf(
                        localRootId to InventoryFolder(localRootId, null, "My Inventory", 8, 1),
                        localMyOutfitsId to InventoryFolder(localMyOutfitsId, localRootId, "My Outfits", 48, 1),
                        localCofId to InventoryFolder(localCofId, localRootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        oldOutfitId to oldFolder,
                        newOutfitId to newFolder,
                    ),
                    items = mapOf(localCofId to listOf(oldFolderLink)),
                    loaded = setOf(localRootId, localCofId),
                ),
            )
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { localCofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(deferredCleanupFailAis, UdpInventoryDataSource()) },
            )
            val outcome = coordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newFolder),
            )
            assertFalse("Failed deferred base-outfit cleanup must report succeeded = false", outcome.succeeded)
            assertTrue("Failed deferred base-outfit cleanup must report serverStateChanged = true", outcome.serverStateChanged)
        }

        // 5) Total failure with zero server mutations -> succeeded = false, serverStateChanged = false.
        run {
            val item1 = InventoryItem(UUID.randomUUID(), localRootId, "Shirt Fail", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val link1 = InventoryItem(UUID.randomUUID(), localCofId, "Existing Link", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
            val failingAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = false
                override suspend fun deleteItem(itemId: String): Boolean = false
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun createLinksWithVersions(
                    folderId: String,
                    links: List<AisLinkRequest>,
                ): AisMutationResult<List<String?>> = throw AisHttpException(500, "create failed")
            }
            val invFlow = MutableStateFlow(
                InventoryState(
                    rootId = localRootId,
                    items = mapOf(localRootId to listOf(item1), localCofId to listOf(link1)),
                    loaded = setOf(localRootId, localCofId),
                ),
            )
            val mutatedCount = AtomicInteger(0)
            val coordinator = CofSyncCoordinator(
                mutex = Mutex(),
                currentCofId = { localCofId },
                inventoryFlow = invFlow,
                fetchFolder = {},
                repositoryProvider = { InventoryRepository(failingAis, UdpInventoryDataSource()) },
            )
            val addOutcome = coordinator.syncAddItems(
                itemsToLink = listOf(item1),
                onCofMutated = { mutatedCount.incrementAndGet() },
            )
            assertFalse("Total create failure must report succeeded = false", addOutcome.succeeded)
            assertFalse("Total create failure must report serverStateChanged = false", addOutcome.serverStateChanged)
            assertEquals("onCofMutated must not fire on total create failure", 0, mutatedCount.get())

            val removeOutcome = coordinator.removeLinksByIds(localCofId, listOf(link1.id))
            assertFalse("Total delete failure must report succeeded = false", removeOutcome.succeeded)
            assertFalse("Total delete failure must report serverStateChanged = false", removeOutcome.serverStateChanged)
        }
    }

    @Test
    fun wearOutfitFolderPartialCofFailureStillSyncsLayerOrderAndTriggersSsaBake(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val stackedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000901")
            val stalePantsItemId = UUID.fromString("11111111-0000-4000-8000-000000000901")
            val stalePantsAssetId = UUID.fromString("22222222-0000-4000-8000-000000000901")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000902")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000902")
            val keptShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000901")
            val stalePantsLinkId = UUID.fromString("33333333-0000-4000-8000-000000000902")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val signal = TestSignal()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(stackedOutfitId, myOutfitsId, "Stacked Partial Outfit", 47, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    includeSsa = true,
                    calls = calls,
                    signal = signal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to keptShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shirt",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to stalePantsLinkId,
                                "parent_id" to cofId,
                                "name" to "Stale Pants",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.PANTS.code,
                                "desc" to "",
                                "linked_id" to stalePantsItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        when (folderId) {
                            stackedOutfitId -> listOf(
                                mapOf(
                                    "item_id" to shirtItemId,
                                    "parent_id" to stackedOutfitId,
                                    "name" to "Classic Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirtAssetId,
                                ),
                                mapOf(
                                    "item_id" to shirt2ItemId,
                                    "parent_id" to stackedOutfitId,
                                    "name" to "Outer Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt2AssetId,
                                ),
                            )

                            else -> null
                        }
                    },
                    aisDeleteResponse = { url ->
                        if (url.endsWith("/item/$stalePantsLinkId")) {
                            HttpResponse(403, ByteArray(0))
                        } else {
                            HttpResponse(200, ByteArray(0))
                        }
                    },
                ),
                scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "SSA + AIS caps") { caps ->
                    if (caps["InventoryAPIv3"] != null && caps["UpdateAvatarAppearance"] != null) caps else null
                }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Classic Shirt"),
                            WornWearable(WearableType.PANTS, stalePantsItemId, stalePantsAssetId, "Stale Pants"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "6 initial wearables") { it.size == 6 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(stackedOutfitId)
                val _ = session.inventory.awaitState(what = "COF and stacked outfit loaded") { inv ->
                    cofId in inv.loaded && stackedOutfitId in inv.loaded
                }
                calls.clear()

                val result = session.wearOutfitFolderResult(stackedOutfitId, replace = true)
                assertTrue("Expected Failed result when stale link removal fails, got $result", result is OutfitActionResult.Failed)
                assertTrue(
                    "syncStackableLayerOrders must still patch kept shirt link after partial COF failure",
                    calls.any { it.method == "PATCH" && it.url.endsWith("/item/$keptShirtLinkId") },
                )
                signal.awaitCondition(what = "UpdateAvatarAppearance SSA bake after partial COF failure") {
                    calls.any { it.url == "https://sim.test/appearance" }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun revertTryOnSessionPartialCofFailureStillSyncsLayerOrderAndTriggersSsaBake(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val tryOnShirtItemId = UUID.fromString("11111111-0000-4000-8000-000000000911")
            val tryOnShirtAssetId = UUID.fromString("22222222-0000-4000-8000-000000000911")
            val baseShirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000912")
            val baseShirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000912")
            val keptShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000911")
            val tryOnShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000912")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val signal = TestSignal()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    includeSsa = true,
                    calls = calls,
                    signal = signal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to keptShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shirt",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to tryOnShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Demo Shirt",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to tryOnShirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        when (folderId) {
                            clothingFolderId -> listOf(
                                mapOf(
                                    "item_id" to shirtItemId,
                                    "parent_id" to clothingFolderId,
                                    "name" to "Classic Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirtAssetId,
                                ),
                                mapOf(
                                    "item_id" to baseShirt2ItemId,
                                    "parent_id" to clothingFolderId,
                                    "name" to "Baseline Outer Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to baseShirt2AssetId,
                                ),
                            )

                            else -> null
                        }
                    },
                    aisDeleteResponse = { url ->
                        if (url.endsWith("/item/$tryOnShirtLinkId")) {
                            HttpResponse(403, ByteArray(0))
                        } else {
                            HttpResponse(200, ByteArray(0))
                        }
                    },
                ),
                scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "SSA + AIS caps") { caps ->
                    if (caps["InventoryAPIv3"] != null && caps["UpdateAvatarAppearance"] != null) caps else null
                }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Classic Shirt"),
                            WornWearable(WearableType.SHIRT, tryOnShirtItemId, tryOnShirtAssetId, "Demo Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "2 shirts worn") {
                    it[WearableType.SHIRT]?.size == 2
                }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(clothingFolderId)
                val _ = session.inventory.awaitState(what = "COF and clothing loaded") { inv ->
                    cofId in inv.loaded && clothingFolderId in inv.loaded
                }
                calls.clear()

                val baseline = TryOnOutfitSnapshot(
                    capturedAtMs = 1_000L,
                    baseOutfitFolderId = null,
                    cofTargetIds = setOf(shirtItemId, baseShirt2ItemId),
                    wearableOrderDescriptions = emptyMap(),
                    wearablesBySlot = mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId)),
                        WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId)),
                        WearableType.HAIR to listOf(WornWearable(WearableType.HAIR, hairItemId, hairAssetId)),
                        WearableType.EYES to listOf(WornWearable(WearableType.EYES, eyesItemId, eyesAssetId)),
                        WearableType.SHIRT to listOf(
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Classic Shirt"),
                            WornWearable(WearableType.SHIRT, baseShirt2ItemId, baseShirt2AssetId, "Baseline Outer Shirt"),
                        ),
                    ),
                    attachmentsByItemId = emptyMap(),
                )
                val result = session.revertToTryOnSnapshotResult(baseline)
                assertNotNull("Expected failureMessage on partial COF revert failure", result.failureMessage)
                assertFalse("Partial COF revert must not report isFullRevert", result.isFullRevert)
                assertTrue(
                    "syncStackableLayerOrders must still patch kept shirt link after partial try-on revert",
                    calls.any { it.method == "PATCH" && it.url.endsWith("/item/$keptShirtLinkId") },
                )
                signal.awaitCondition(what = "UpdateAvatarAppearance SSA bake after partial try-on revert") {
                    calls.any { it.url == "https://sim.test/appearance" }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderPartialCofFailureStillSyncsLayerOrderAndTriggersSsaBake(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000921")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000922")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000922")
            val shirt1LinkId = UUID.fromString("33333333-0000-4000-8000-000000000921")
            val shirt2LinkId = UUID.fromString("33333333-0000-4000-8000-000000000922")
            val baseOutfitLinkId = UUID.fromString("33333333-0000-4000-8000-000000000923")
            val folderItemLinkId = UUID.fromString("44444444-0000-4000-8000-000000000921")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val signal = TestSignal()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Partial Remove Outfit", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    includeSsa = true,
                    calls = calls,
                    signal = signal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseOutfitLinkId,
                                "parent_id" to cofId,
                                "name" to "Partial Remove Outfit",
                                "type" to 25,
                                "inv_type" to 8,
                                "flags" to 0,
                                "desc" to "",
                                "linked_id" to removeFolderId,
                            ),
                            mapOf(
                                "item_id" to shirt1LinkId,
                                "parent_id" to cofId,
                                "name" to "Inner Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@040",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to shirt2LinkId,
                                "parent_id" to cofId,
                                "name" to "Outer Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@041",
                                "linked_id" to shirt2ItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to folderItemLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Inner Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "linked_id" to shirtItemId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    aisDeleteResponse = { url ->
                        if (url.endsWith("/item/$baseOutfitLinkId")) {
                            HttpResponse(403, ByteArray(0))
                        } else {
                            HttpResponse(200, ByteArray(0))
                        }
                    },
                ),
                scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "SSA + AIS caps") { caps ->
                    if (caps["InventoryAPIv3"] != null && caps["UpdateAvatarAppearance"] != null) caps else null
                }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Inner Shirt"),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Outer Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "2 shirts worn") {
                    it[WearableType.SHIRT]?.size == 2
                }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "COF and remove folder loaded") { inv ->
                    cofId in inv.loaded && removeFolderId in inv.loaded
                }
                calls.clear()

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Failed result when base-outfit unlink fails, got $result", result is OutfitActionResult.Failed)
                assertTrue(
                    "syncStackableLayerOrders must patch surviving shirt link after item link removal succeeded",
                    calls.any { it.method == "PATCH" && it.url.endsWith("/item/$shirt2LinkId") },
                )
                signal.awaitCondition(what = "UpdateAvatarAppearance SSA bake after partial outfit folder removal") {
                    calls.any { it.url == "https://sim.test/appearance" }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun totalCofFailureWithZeroServerMutationsSkipsLayerOrderAndSuppressesSsaBake(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    includeSsa = true,
                    calls = calls,
                    failCofFetch = true,
                ),
                scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "SSA + AIS caps") { caps ->
                    if (caps["InventoryAPIv3"] != null && caps["UpdateAvatarAppearance"] != null) caps else null
                }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "outfit folder loaded") { inv ->
                    outfitFolderId in inv.loaded
                }
                calls.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Failed result when COF load fails, got $result", result is OutfitActionResult.Failed)
                delay(500L)
                assertTrue(
                    "Total COF failure with zero server mutations must skip layer-order PATCH",
                    calls.none { it.method == "PATCH" },
                )
                assertTrue(
                    "Total COF failure with zero server mutations must suppress SSA UpdateAvatarAppearance",
                    calls.none { it.url == "https://sim.test/appearance" },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
