package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

abstract class AgentWearablesAndCofSyncTestBase {
    protected val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    protected val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    protected val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    protected val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    protected val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")

    protected val shapeItemId = UUID.fromString("11111111-0000-4000-8000-000000000001")
    protected val shapeAssetId = UUID.fromString("22222222-0000-4000-8000-000000000001")
    protected val skinItemId = UUID.fromString("11111111-0000-4000-8000-000000000002")
    protected val skinAssetId = UUID.fromString("22222222-0000-4000-8000-000000000002")
    protected val hairItemId = UUID.fromString("11111111-0000-4000-8000-000000000003")
    protected val hairAssetId = UUID.fromString("22222222-0000-4000-8000-000000000003")
    protected val eyesItemId = UUID.fromString("11111111-0000-4000-8000-000000000004")
    protected val eyesAssetId = UUID.fromString("22222222-0000-4000-8000-000000000004")
    protected val shirtItemId = UUID.fromString("11111111-0000-4000-8000-000000000005")
    protected val shirtAssetId = UUID.fromString("22222222-0000-4000-8000-000000000005")
    protected val jacketItemId = UUID.fromString("11111111-0000-4000-8000-000000000006")
    protected val jacketAssetId = UUID.fromString("22222222-0000-4000-8000-000000000006")
    protected val newShapeItemId = UUID.fromString("11111111-0000-4000-8000-000000000007")
    protected val newShapeAssetId = UUID.fromString("22222222-0000-4000-8000-000000000007")
    protected val attachObjItemId = UUID.fromString("11111111-0000-4000-8000-000000000008")
    protected val attachObjAssetId = UUID.fromString("22222222-0000-4000-8000-000000000008")

    protected data class HttpCall(
        val method: String,
        val url: String,
        val body: String?,
    )

    protected fun skeleton() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        InventoryFolder(outfitFolderId, myOutfitsId, "Cyberpunk Streetwear", -1, 1),
    )

    protected fun buildLogin(sim: FakeSim) = LoginResult(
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

    protected fun buildHttp(
        includeAis: Boolean,
        calls: MutableList<HttpCall>,
        signal: TestSignal = TestSignal(),
        cofItemsProvider: ((Int) -> List<Map<String, Any>>)? = null,
        extraFolderItemsProvider: ((UUID) -> List<Map<String, Any>>?)? = null,
        onAisPatch: (suspend (String, String?) -> Unit)? = null,
        failCofFetch: Boolean = false,
        aisPostResponse: ((String, String?) -> HttpResponse)? = null,
        aisPatchResponse: ((String, String?) -> HttpResponse)? = null,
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
                    aisPostResponse?.invoke(url, body?.toString(Charsets.UTF_8)) ?: run {
                        val parsed = body?.let { runCatching { Llsd.parseXml(it) as? Map<*, *> }.getOrNull() }
                        val requestedCount = ((parsed?.get("links") as? List<*>)?.size ?: 1).coerceAtLeast(1)
                        val linksJson = (1..requestedCount).joinToString(",") {
                            """{"item_id":"${UUID.randomUUID()}"}"""
                        }
                        HttpResponse(200, """{"_embedded":{"links":[$linksJson]}}""".toByteArray())
                    }
                }

                url.startsWith("https://sim.test/ais/item/") && method == "PATCH" -> {
                    onAisPatch?.invoke(url, body?.toString(Charsets.UTF_8))
                    aisPatchResponse?.invoke(url, body?.toString(Charsets.UTF_8))
                        ?: HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                }

                url.startsWith("https://sim.test/ais/item/") && method == "DELETE" -> {
                    aisDeleteResponse?.invoke(url) ?: HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    protected fun decodeAgentIsNowWearing(body: ByteArray): Map<Int, UUID> {
        val r = WireReader(body)
        r.uuid() // AgentID
        r.uuid() // SessionID
        val count = r.u8()
        val slots = LinkedHashMap<Int, UUID>(count)
        repeat(count) {
            val itemId = r.uuid()
            val wearableType = r.u8()
            slots[wearableType] = itemId
        }
        return slots
    }

    protected fun simAgentWearablesUpdate(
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

    protected fun installDefaultShapeResponder(
        sim: FakeSim,
        vararg shapeAssets: UUID,
        onShapeRequest: (UUID) -> Unit = {},
    ) {
        val shapePayload = app.linkpoint.core.scene.LLWearable.createDefault(WearableType.SHAPE, "Base Shape").serializeBytes()
        sim.onTransferRequest = { fakeSim, transferId, assetId, assetType ->
            if (assetId in shapeAssets && assetType == 13) {
                onShapeRequest(assetId)
                fakeSim.inject(Messages.transferInfo(transferId, size = shapePayload.size, status = Messages.TRANSFER_STATUS_OK))
                fakeSim.inject(Messages.transferPacket(transferId, packet = 0, status = Messages.TRANSFER_STATUS_DONE, data = shapePayload))
            } else {
                fakeSim.inject(Messages.transferInfo(transferId, status = Messages.TRANSFER_STATUS_UNKNOWN_SOURCE, size = 0))
            }
        }
    }

    protected fun newBaseOutfitCoordinatorHarness(
        initialCofItems: List<InventoryItem>,
        extraFolders: Map<UUID, InventoryFolder>,
        extraItems: Map<UUID, List<InventoryItem>> = emptyMap(),
        failDelete: AtomicBoolean = AtomicBoolean(false),
        createLinksHandler: (suspend (folderId: String, links: List<AisLinkRequest>) -> List<String?>)? = null,
        refreshFolderHandler: (suspend (MutableStateFlow<InventoryState>, UUID) -> Unit)? = null,
    ): BaseOutfitCoordinatorHarness {
        val createdRequests = CopyOnWriteArrayList<Pair<Int, String>>()
        val deletedIds = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<String>()
        val failures = CopyOnWriteArrayList<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun purgeFolder(folderId: String): Boolean = false
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean {
                deletedIds += itemId
                events += "delete:$itemId"
                return !failDelete.get()
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String {
                createdRequests += assetType to targetId
                events += "create:$assetType:$targetId"
                return UUID.randomUUID().toString()
            }
            override suspend fun createLinks(
                folderId: String,
                links: List<AisLinkRequest>,
            ): List<String?> = if (createLinksHandler != null) {
                for (req in links) {
                    createdRequests += req.assetType to req.targetId
                    events += "create:${req.assetType}:${req.targetId}"
                }
                createLinksHandler(folderId, links)
            } else {
                links.map { req ->
                    createLink(folderId, req.targetId, req.assetType, req.invType, req.name, req.description)
                }
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val baseFolders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
            myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        ) + extraFolders
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = baseFolders,
                items = mapOf(cofId to initialCofItems) + extraItems,
                loaded = setOf(rootId, cofId) + extraItems.keys,
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { error("COF already loaded") },
            refreshFolder = { folderId ->
                events += "refresh:$folderId"
                refreshFolderHandler?.invoke(invFlow, folderId) ?: error("COF refresh handler not configured")
            },
            repositoryProvider = { repo },
            onSyncFailure = { msg, _ -> failures += msg },
            canFetchCof = { refreshFolderHandler != null },
        )
        return BaseOutfitCoordinatorHarness(
            coordinator = coordinator,
            invFlow = invFlow,
            createdRequests = createdRequests,
            deletedIds = deletedIds,
            events = events,
            failures = failures,
        )
    }

    protected data class BaseOutfitCoordinatorHarness internal constructor(
        internal val coordinator: CofSyncCoordinator,
        val invFlow: MutableStateFlow<InventoryState>,
        val createdRequests: CopyOnWriteArrayList<Pair<Int, String>>,
        val deletedIds: CopyOnWriteArrayList<String>,
        val events: CopyOnWriteArrayList<String>,
        val failures: CopyOnWriteArrayList<String>,
    )
}
