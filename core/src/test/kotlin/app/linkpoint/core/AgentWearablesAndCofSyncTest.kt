package app.linkpoint.core

import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class AgentWearablesAndCofSyncTest {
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

    private fun decodeAgentIsNowWearing(body: ByteArray): Map<Int, UUID> {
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

    @Test
    fun inboundAgentWearablesUpdatePopulatesWornWearablesAndIgnoresNullSlots() = runBlocking {
        FakeSim().use { sim ->
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(buildHttp(includeAis = true, calls = calls), scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim))
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)

                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 7L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.PANTS, Messages.NULL_UUID, Messages.NULL_UUID),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId),
                        ),
                    ),
                )

                val _ = session.wornWearables.awaitState(what = "3 worn wearables") { it.size == 3 }
                val worn = session.wornWearables.value
                assertEquals(shapeItemId, worn[WearableType.SHAPE]?.single()?.itemId)
                assertEquals(skinItemId, worn[WearableType.SKIN]?.single()?.itemId)
                assertEquals(shirtItemId, worn[WearableType.SHIRT]?.single()?.itemId)
                assertNull(worn[WearableType.PANTS])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun installDefaultShapeResponder(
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

    @Test
    fun wearItemAndRemoveWearableSendAgentWearablesUpdateSyncCofAisv3AndProtectBodyParts(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(buildHttp(includeAis = true, calls = calls, signal = httpSignal), scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Seed base mandatory body parts from simulator
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 5L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "4 worn wearables") { it.size == 4 }

                // Guardrail: mandatory base body parts cannot be removed without replacement
                assertFalse(session.takeOffWearableResult(WearableType.SHAPE).isSuccess)
                assertFalse(session.takeOffWearableResult(WearableType.SKIN).isSuccess)
                assertFalse(session.takeOffWearableResult(WearableType.HAIR).isSuccess)
                assertFalse(session.takeOffWearableResult(WearableType.EYES).isSuccess)
                assertEquals(4, session.wornWearables.value.size)

                // Equip a jacket via attachInventoryItem -> must route to wearItem (AgentIsNowWearing, NOT RezSingleAttachmentFromInv or outbound AgentWearablesUpdate)
                val jacket = InventoryItem(
                    id = jacketItemId,
                    parentId = clothingFolderId,
                    name = "Leather Jacket",
                    assetType = 5,
                    invType = 18,
                    description = "Biker jacket",
                    assetId = jacketAssetId,
                    flags = WearableType.JACKET.code,
                )
                assertTrue(session.attachInventoryItem(jacket))
                assertEquals(jacketItemId, session.wornWearables.value[WearableType.JACKET]?.single()?.itemId)

                val wearingSlots =
                    sim.awaitState(what = "AgentIsNowWearing packet") {
                        sim.receivedPackets.lastOrNull { it.first == Msg.AgentIsNowWearing }
                            ?.let { decodeAgentIsNowWearing(it.second) }
                    }
                assertEquals(WearableType.entries.size, wearingSlots.size)
                assertEquals(jacketItemId, wearingSlots[WearableType.JACKET.code])
                assertEquals(shapeItemId, wearingSlots[WearableType.SHAPE.code])
                assertEquals(Messages.NULL_UUID, wearingSlots[WearableType.SHIRT.code])
                assertFalse(
                    "Client must never send simulator-only AgentWearablesUpdate",
                    sim.received.any { it == Msg.AgentWearablesUpdate },
                )
                assertFalse(
                    "Clothing must never be sent via RezSingleAttachmentFromInv",
                    sim.received.any { it == Msg.RezSingleAttachmentFromInv },
                )
                val _ = sim.awaitPacket(Msg.AgentSetAppearance)
                val _ =
                    httpSignal.awaitValue(what = "AIS POST COF link") {
                        calls.firstOrNull {
                            it.method == "POST" &&
                                it.url.startsWith("https://sim.test/ais/category/$cofId?tid=") &&
                                it.body?.contains(jacketItemId.toString()) == true
                        }
                    }

                // Remove the jacket -> updates wornWearables, sends AgentIsNowWearing with NULL_UUID for jacket slot, deletes COF link
                val beforeUpdateCount = sim.receivedPackets.count { it.first == Msg.AgentIsNowWearing }
                assertTrue(session.takeOffWearableResult(WearableType.JACKET).isSuccess)
                assertNull(session.wornWearables.value[WearableType.JACKET])
                val afterRemoveSlots =
                    sim.awaitState(what = "AgentIsNowWearing after remove") {
                        sim.receivedPackets.filter { it.first == Msg.AgentIsNowWearing }
                            .takeIf { it.size > beforeUpdateCount }
                            ?.last()
                            ?.let { decodeAgentIsNowWearing(it.second) }
                    }
                assertEquals(WearableType.entries.size, afterRemoveSlots.size)
                assertEquals(Messages.NULL_UUID, afterRemoveSlots[WearableType.JACKET.code])
                assertFalse(sim.received.any { it == Msg.AgentWearablesUpdate })
                val _ =
                    httpSignal.awaitValue(what = "AIS DELETE COF link") {
                        calls.firstOrNull { it.method == "DELETE" && it.url.startsWith("https://sim.test/ais/item/") }
                    }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderEquipsWearablesAndAttachmentsSyncsCofAndPreservesUnreplacedBodyParts() = runBlocking {
        FakeSim().use { sim ->
            // A replacement shape requires its own wearable asset; startup may or may not
            // have populated persisted params before the outfit mutation.
            val replacementShapeRequest = CompletableDeferred<Int>()
            installDefaultShapeResponder(sim, shapeAssetId, newShapeAssetId) { requested ->
                if (requested == newShapeAssetId) {
                    val _ = replacementShapeRequest.complete(sim.receivedPackets.size)
                }
            }
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = false,
                    calls = calls,
                    cofItemsProvider = { fetchCount ->
                        if (fetchCount == 1) {
                            listOf(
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
                        } else {
                            listOf(
                                mapOf(
                                    "item_id" to UUID.fromString("33333333-0000-4000-8000-000000000010"),
                                    "parent_id" to cofId,
                                    "name" to "Cyberpunk Streetwear",
                                    "type" to 25,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "desc" to "",
                                    "linked_id" to outfitFolderId,
                                ),
                                mapOf(
                                    "item_id" to UUID.fromString("33333333-0000-4000-8000-000000000011"),
                                    "parent_id" to cofId,
                                    "name" to "Neon Jacket",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.JACKET.code,
                                    "desc" to "",
                                    "linked_id" to jacketItemId,
                                ),
                                mapOf(
                                    "item_id" to UUID.fromString("33333333-0000-4000-8000-000000000012"),
                                    "parent_id" to cofId,
                                    "name" to "Tall Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHAPE.code,
                                    "desc" to "",
                                    "linked_id" to newShapeItemId,
                                ),
                                mapOf(
                                    "item_id" to UUID.fromString("33333333-0000-4000-8000-000000000013"),
                                    "parent_id" to cofId,
                                    "name" to "Cyber Visor",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "desc" to "",
                                    "linked_id" to attachObjItemId,
                                ),
                            )
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                // Seed initial wearables: 4 mandatory body parts + an old shirt
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 worn wearables") { it.size == 5 }

                assertTrue(session.wearOutfitFolder(outfitFolderId, replace = true))

                val worn = session.wornWearables.value
                // Old shirt replaced/removed; new jacket worn; shape replaced; skin/hair/eyes preserved!
                assertNull("Old shirt should be removed on replace=true", worn[WearableType.SHIRT])
                assertEquals(jacketItemId, worn[WearableType.JACKET]?.single()?.itemId)
                assertEquals(newShapeItemId, worn[WearableType.SHAPE]?.single()?.itemId)
                assertEquals(skinItemId, worn[WearableType.SKIN]?.single()?.itemId)
                assertEquals(hairItemId, worn[WearableType.HAIR]?.single()?.itemId)
                assertEquals(eyesItemId, worn[WearableType.EYES]?.single()?.itemId)

                // Verify AgentIsNowWearing carried all wearable slots (with NULL_UUID for removed shirt),
                // RezSingleAttachmentFromInv was sent ONLY for the 3D object,
                // UDP LinkInventoryItem fallback was used for COF links, and AgentSetAppearance was sent.
                val wearingSlots =
                    sim.awaitState(what = "AgentIsNowWearing after wearOutfitFolder") {
                        sim.receivedPackets.lastOrNull { it.first == Msg.AgentIsNowWearing }
                            ?.let { decodeAgentIsNowWearing(it.second) }
                    }
                assertEquals(WearableType.entries.size, wearingSlots.size)
                assertEquals(jacketItemId, wearingSlots[WearableType.JACKET.code])
                assertEquals(newShapeItemId, wearingSlots[WearableType.SHAPE.code])
                assertEquals(Messages.NULL_UUID, wearingSlots[WearableType.SHIRT.code])
                assertFalse(
                    "Client must never send simulator-only AgentWearablesUpdate",
                    sim.received.any { it == Msg.AgentWearablesUpdate },
                )

                val _ = sim.awaitPacket(Msg.LinkInventoryItem)
                val afterShapeRequest = kotlinx.coroutines.withTimeout(10_000L) { replacementShapeRequest.await() }
                val _ = sim.awaitState(what = "AgentSetAppearance after replacement shape fetch") {
                    sim.receivedPackets.drop(afterShapeRequest).firstOrNull { it.first == Msg.AgentSetAppearance }
                }
                assertEquals(
                    "Only the 3D object attachment should use RezMultipleAttachmentsFromInv",
                    1,
                    sim.received.count { it == Msg.RezMultipleAttachmentsFromInv },
                )

                val cofItems =
                    session.inventory.awaitStateValue(what = "COF links populated") { inv ->
                        inv.items[cofId].orEmpty().takeIf { items ->
                            items.any { it.assetType == 25 && it.assetId == outfitFolderId }
                        }
                    }
                assertTrue("COF should contain AT_LINK_FOLDER (25) for the outfit folder", cofItems.any { it.assetType == 25 && it.assetId == outfitFolderId && it.id != outfitFolderId })
                assertTrue("COF should contain AT_LINK (24) for the new jacket", cofItems.any { it.assetType == 24 && it.assetId == jacketItemId && it.id != jacketItemId })
                assertTrue("COF should contain AT_LINK (24) for the attachment", cofItems.any { it.assetType == 24 && it.assetId == attachObjItemId && it.id != attachObjItemId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaAddOutfitAndRemOutfitRestrictionsBlockWearableMutationsAndCofSync() = runBlocking {
        FakeSim().use { sim ->
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(buildHttp(includeAis = true, calls = calls), scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId)),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "1 worn wearable") { it.size == 1 }

                val jacket = InventoryItem(
                    id = jacketItemId,
                    parentId = clothingFolderId,
                    name = "Locked Jacket",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = jacketAssetId,
                    flags = WearableType.JACKET.code,
                )

                // Restrict @addoutfit:jacket=n
                val controllerObj = UUID.randomUUID()
                session.rlva.enabled = true
                session.rlva.processCommand(controllerObj, "RLV Collar", "@addoutfit:jacket=n")
                assertFalse(session.wearItem(jacket))
                assertNull(session.wornWearables.value[WearableType.JACKET])
                assertFalse(sim.received.any { it == Msg.AgentIsNowWearing })
                assertFalse(sim.received.any { it == Msg.AgentWearablesUpdate })

                // Lift @addoutfit:jacket=y, equip jacket, then lock @remoutfit:jacket=n
                session.rlva.processCommand(controllerObj, "RLV Collar", "@addoutfit:jacket=y")
                assertTrue(session.wearItem(jacket))
                assertNotNull(session.wornWearables.value[WearableType.JACKET])
                val beforeCount =
                    sim.awaitState(what = "AgentIsNowWearing count >= 1") {
                        sim.received.count { it == Msg.AgentIsNowWearing }.takeIf { it >= 1 }
                    }

                session.rlva.processCommand(controllerObj, "RLV Collar", "@remoutfit:jacket=n")
                assertFalse(session.takeOffWearableResult(WearableType.JACKET).isSuccess)
                assertNotNull(session.wornWearables.value[WearableType.JACKET])
                assertEquals(beforeCount, sim.received.count { it == Msg.AgentIsNowWearing })
                assertFalse(sim.received.any { it == Msg.AgentWearablesUpdate })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun stackingSingleWearableOverUntaggedBaseLinkNormalizesCofOrderAndSuppressesMidFlightReconcile(): Unit = runBlocking {
        FakeSim().use { sim ->
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000101")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000102")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000102")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val patchStarted = CompletableDeferred<Unit>()
            val allowPatchFinish = CompletableDeferred<Unit>()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    signal = httpSignal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    onAisPatch = { url, _ ->
                        if (url.endsWith("/item/$baseShirtLinkId")) {
                            val _ = patchStarted.complete(Unit)
                            allowPatchFinish.await()
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Seed initial worn base shirt and load COF containing its untagged link.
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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                val _ = session.inventory.awaitState(what = "COF loaded with untagged base shirt") { inv ->
                    cofId in inv.loaded && inv.items[cofId].orEmpty().any { it.id == baseShirtLinkId }
                }

                // Stack a second shirt on top of the untagged base shirt.
                val topShirt = InventoryItem(
                    id = shirt2ItemId,
                    parentId = clothingFolderId,
                    name = "Top Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = shirt2AssetId,
                    flags = WearableType.SHIRT.code,
                )
                assertTrue(session.wearItem(topShirt, replace = false))
                assertEquals(
                    listOf(shirtItemId, shirt2ItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )

                // Wait until syncWearableLayerOrder starts patching the untagged base link.
                // At this point, COF has baseShirtLinkId ("") and topShirt ("@401") while the
                // pendingLayerOrderMutations token is held. An inbound AgentWearablesUpdate must
                // NOT invert the stack via COF reconciliation.
                patchStarted.await()
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                        ),
                    ),
                )
                // Release the PATCH and wait for both COF links to carry @400 and @401.
                assertEquals(
                    "Mid-flight COF reconciliation must not invert stacked shirts",
                    listOf(shirtItemId, shirt2ItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                val _ = allowPatchFinish.complete(Unit)

                val cofAfter = session.inventory.awaitStateValue(what = "COF shirt links normalized to @400 and @401") { inv ->
                    val descByTarget = inv.items[cofId].orEmpty().associate { it.assetId to it.description }
                    descByTarget.takeIf { it[shirtItemId] == "@400" && it[shirt2ItemId] == "@401" }
                }
                assertEquals("@400", cofAfter[shirtItemId])
                assertEquals("@401", cofAfter[shirt2ItemId])
                assertTrue(
                    "Base shirt COF link should have been patched to @400 via AIS PATCH",
                    calls.any {
                        it.method == "PATCH" &&
                            it.url == "https://sim.test/ais/item/$baseShirtLinkId" &&
                            it.body?.contains("@400") == true
                    },
                )

                // After completion, the guard token is released so reconciliation resumes and
                // restores bottom-to-top order from COF even if the simulator reports layers reversed.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 3L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val reconciledOrder = session.wornWearables.awaitStateValue(what = "reconciled shirt order") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId }?.takeIf { it == listOf(shirtItemId, shirt2ItemId) }
                }
                assertEquals(listOf(shirtItemId, shirt2ItemId), reconciledOrder)
            } finally {
                val _ = allowPatchFinish.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun partialOutfitRemovalCompactsRemainingCofLayerIndicesSoSubsequentStackDoesNotCollide(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000199")
            val shirt1LinkId = UUID.fromString("33333333-0000-4000-8000-000000000201")
            val shirt2LinkId = UUID.fromString("33333333-0000-4000-8000-000000000202")
            val shirt3LinkId = UUID.fromString("33333333-0000-4000-8000-000000000203")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000202")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000202")
            val shirt3ItemId = UUID.fromString("11111111-0000-4000-8000-000000000203")
            val shirt3AssetId = UUID.fromString("22222222-0000-4000-8000-000000000203")
            val shirt4ItemId = UUID.fromString("11111111-0000-4000-8000-000000000204")
            val shirt4AssetId = UUID.fromString("22222222-0000-4000-8000-000000000204")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val scope = liveIoTestScope()
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Base Layer Outfit", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    signal = httpSignal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to shirt1LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 0",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@400",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to shirt2LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 1",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@401",
                                "linked_id" to shirt2ItemId,
                            ),
                            mapOf(
                                "item_id" to shirt3LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 2",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@402",
                                "linked_id" to shirt3ItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to UUID.fromString("44444444-0000-4000-8000-000000000201"),
                                    "parent_id" to removeFolderId,
                                    "name" to "Shirt Layer 0",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "@400",
                                    "linked_id" to shirtItemId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Shirt Layer 0"),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Shirt Layer 1"),
                            WornWearable(WearableType.SHIRT, shirt3ItemId, shirt3AssetId, "Shirt Layer 2"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "3 stacked shirts worn") { worn ->
                    worn[WearableType.SHIRT]?.size == 3
                }

                // Remove the outfit folder owning layer 0 (shirtItemId).
                assertTrue(session.removeOutfitFolder(removeFolderId))
                assertEquals(
                    listOf(shirt2ItemId, shirt3ItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )

                val cofAfterRemove = session.inventory.value.items[cofId].orEmpty().associate { it.assetId to it.description }
                assertNull("Removed shirt link must be deleted from COF", cofAfterRemove[shirtItemId])
                assertEquals("@400", cofAfterRemove[shirt2ItemId])
                assertEquals("@401", cofAfterRemove[shirt3ItemId])
                assertTrue(
                    calls.any {
                        it.method == "PATCH" &&
                            it.url == "https://sim.test/ais/item/$shirt2LinkId" &&
                            it.body?.contains("@400") == true
                    },
                )
                assertTrue(
                    calls.any {
                        it.method == "PATCH" &&
                            it.url == "https://sim.test/ais/item/$shirt3LinkId" &&
                            it.body?.contains("@401") == true
                    },
                )

                // Stacking a fourth shirt must assign @402 with no index collision.
                val shirt4 = InventoryItem(
                    id = shirt4ItemId,
                    parentId = clothingFolderId,
                    name = "Shirt Layer 4",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = shirt4AssetId,
                    flags = WearableType.SHIRT.code,
                )
                assertTrue(session.wearItem(shirt4, replace = false))
                val cofAfterStack = session.inventory.awaitStateValue(what = "COF links compacted to @400, @401, @402") { inv ->
                    val descByTarget = inv.items[cofId].orEmpty().associate { it.assetId to it.description }
                    descByTarget.takeIf {
                        it[shirt2ItemId] == "@400" &&
                            it[shirt3ItemId] == "@401" &&
                            it[shirt4ItemId] == "@402"
                    }
                }
                assertEquals("@400", cofAfterStack[shirt2ItemId])
                assertEquals("@401", cofAfterStack[shirt3ItemId])
                assertEquals("@402", cofAfterStack[shirt4ItemId])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaSharedFolderDetachCompactsRemainingCofLayerIndices(): Unit = runBlocking {
        val mockCofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val layerZeroFolderId = UUID.randomUUID()
        val shirt1Id = UUID.randomUUID()
        val shirt1Asset = UUID.randomUUID()
        val shirt2Id = UUID.randomUUID()
        val shirt2Asset = UUID.randomUUID()
        val shirt3Id = UUID.randomUUID()
        val shirt3Asset = UUID.randomUUID()
        val shirt1CofLinkId = UUID.randomUUID()
        val shirt2CofLinkId = UUID.randomUUID()
        val shirt3CofLinkId = UUID.randomUUID()
        val layerZeroLinkId = UUID.randomUUID()

        val grid = MockGrid().apply {
            suppressAgentWearablesUpdate = true
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(mockCofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = 46),
                MockGrid.MockInventoryFolderSpec(clothingId, MockGrid.INV_ROOT, "Clothing", typeDefault = 5),
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(outfitsId, rlvRootId, "Outfits", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(layerZeroFolderId, outfitsId, "LayerZero", typeDefault = -1),
            )
            extraFolderItems[clothingId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirt1Id,
                    parentId = clothingId,
                    name = "Base Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirt1Asset,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = shirt2Id,
                    parentId = clothingId,
                    name = "Mid Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirt2Asset,
                    flags = WearableType.SHIRT.code,
                ),
                MockGrid.MockInventoryItemSpec(
                    id = shirt3Id,
                    parentId = clothingId,
                    name = "Top Shirt",
                    assetType = 5,
                    invType = 18,
                    assetId = shirt3Asset,
                    flags = WearableType.SHIRT.code,
                ),
            )
            extraFolderItems[mockCofId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = shirt1CofLinkId,
                    parentId = mockCofId,
                    name = "Base Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirt1Id,
                    flags = WearableType.SHIRT.code,
                    desc = "@400",
                ),
                MockGrid.MockInventoryItemSpec(
                    id = shirt2CofLinkId,
                    parentId = mockCofId,
                    name = "Mid Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirt2Id,
                    flags = WearableType.SHIRT.code,
                    desc = "@401",
                ),
                MockGrid.MockInventoryItemSpec(
                    id = shirt3CofLinkId,
                    parentId = mockCofId,
                    name = "Top Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirt3Id,
                    flags = WearableType.SHIRT.code,
                    desc = "@402",
                ),
            )
            extraFolderItems[layerZeroFolderId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = layerZeroLinkId,
                    parentId = layerZeroFolderId,
                    name = "Base Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirt1Id,
                    flags = WearableType.SHIRT.code,
                ),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-detach-order-test"),
                )
                val session = createTestViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                grid.sendAgentWearablesUpdate(
                    listOf(
                        WornWearable(WearableType.SHIRT, shirt1Id, shirt1Asset, "Base Shirt"),
                        WornWearable(WearableType.SHIRT, shirt2Id, shirt2Asset, "Mid Shirt"),
                        WornWearable(WearableType.SHIRT, shirt3Id, shirt3Asset, "Top Shirt"),
                    ),
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "3 initial shirts synced") {
                    session.wornWearables.value[WearableType.SHIRT]?.takeIf { it.size == 3 }
                }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                grid.sendOwnerSay(
                    relayId,
                    "Relay",
                    "@detach:Outfits/LayerZero=force,getinvworn:Outfits=119",
                )
                val _ = grid.awaitState(timeoutMs = 5_000L, what = "reply on channel 119") { g ->
                    g.chatMessagesWithChannel.firstOrNull { it.first == 119 }?.second
                }

                assertEquals(
                    listOf(shirt2Id, shirt3Id),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )

                val localDescByTarget = session.inventory.value.items[mockCofId].orEmpty().associate { it.assetId to it.description }
                assertNull("Detached shirt link must be removed from local COF", localDescByTarget[shirt1Id])
                assertEquals("@400", localDescByTarget[shirt2Id])
                assertEquals("@401", localDescByTarget[shirt3Id])

                val serverDescByTarget = grid.extraFolderItems[mockCofId].orEmpty().associate { it.assetId to it.desc }
                assertNull("Detached shirt link must be removed from server COF", serverDescByTarget[shirt1Id])
                assertEquals("@400", serverDescByTarget[shirt2Id])
                assertEquals("@401", serverDescByTarget[shirt3Id])

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun reversedAgentWearablesUpdateDuringRunGuardedMutationReconcilesWhenGuardDrains(): Unit = runBlocking {
        FakeSim().use { sim ->
            val stackOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000198")
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000301")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000302")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000302")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val patchStarted = CompletableDeferred<Unit>()
            val allowPatchFinish = CompletableDeferred<Unit>()
            val scope = liveIoTestScope()
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(stackOutfitFolderId, myOutfitsId, "Stack Outfit", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    signal = httpSignal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == stackOutfitFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to shirt2ItemId,
                                    "parent_id" to stackOutfitFolderId,
                                    "name" to "Top Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt2AssetId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    onAisPatch = { url, _ ->
                        if (url.endsWith("/item/$baseShirtLinkId")) {
                            val _ = patchStarted.complete(Unit)
                            allowPatchFinish.await()
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(stackOutfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and stack outfit loaded") { inv ->
                    cofId in inv.loaded && stackOutfitFolderId in inv.loaded
                }

                // wearOutfitFolder(..., replace = false) runs through runGuardedWearableLayerOrderMutation.
                val wearDeferred = scope.async { session.wearOutfitFolder(stackOutfitFolderId, replace = false) }
                patchStarted.await()

                // Deliver a reversed AgentWearablesUpdate while the guard token is held.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "raw reversed shirt order while guard held") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirt2ItemId, shirtItemId)
                }

                // Release the PATCH so runGuardedWearableLayerOrderMutation finishes and drains its guard token.
                val _ = allowPatchFinish.complete(Unit)
                assertTrue(wearDeferred.await())

                // Without any additional AgentWearablesUpdate, COF reconciliation must restore bottom-to-top order.
                assertEquals(
                    listOf(shirtItemId, shirt2ItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
            } finally {
                val _ = allowPatchFinish.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun reversedAgentWearablesUpdateDuringSaveWearableAsCopyReconcilesWhenGuardDrains(): Unit = runBlocking {
        FakeSim().use { sim ->
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000401")
            val shirt2LinkId = UUID.fromString("33333333-0000-4000-8000-000000000402")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000402")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000402")
            val copiedShirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000403")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val preSyncPatchStarted = CompletableDeferred<Unit>()
            val allowPreSyncPatchFinish = CompletableDeferred<Unit>()
            val postSyncPatchStarted = CompletableDeferred<Unit>()
            val allowPostSyncPatchFinish = CompletableDeferred<Unit>()
            val scope = liveIoTestScope()
            val login = buildLogin(sim).copy(secureSessionId = UUID.randomUUID().toString())
            val secureId = UUID.fromString(login.secureSessionId)
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    signal = httpSignal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to shirt2LinkId,
                                "parent_id" to cofId,
                                "name" to "Top Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirt2ItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == clothingFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to shirtItemId,
                                    "parent_id" to clothingFolderId,
                                    "name" to "Base Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirtAssetId,
                                ),
                                mapOf(
                                    "item_id" to shirt2ItemId,
                                    "parent_id" to clothingFolderId,
                                    "name" to "Top Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt2AssetId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    onAisPatch = { url, body ->
                        if (url.endsWith("/item/$baseShirtLinkId")) {
                            if (body?.contains("@400") == true) {
                                val _ = preSyncPatchStarted.complete(Unit)
                                allowPreSyncPatchFinish.await()
                            } else if (body?.contains("@401") == true) {
                                val _ = postSyncPatchStarted.complete(Unit)
                                allowPostSyncPatchFinish.await()
                            }
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "2 initial worn shirts") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirtItemId, shirt2ItemId)
                }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(clothingFolderId)
                val _ = session.inventory.awaitState(what = "COF and clothing loaded") { inv ->
                    cofId in inv.loaded && clothingFolderId in inv.loaded
                }

                val copyResponder = scope.launch {
                    val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                    val created = parseCreateInventoryItem(createBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = created.transactionId,
                            callbackId = created.callbackId,
                            item = InventoryItem(
                                id = copiedShirt2ItemId,
                                parentId = created.folderId,
                                name = created.name,
                                assetType = created.assetType,
                                invType = created.invType,
                                description = created.description,
                                assetId = null,
                                flags = created.wearableType,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                                nextOwnerMask = created.nextOwnerMask,
                            ),
                        ),
                    )
                    val reqBody = sim.awaitPacket(Msg.AssetUploadRequest)
                    val rr = WireReader(reqBody)
                    val txId = rr.uuid()
                    val assetType = rr.u8()
                    val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                    sim.inject(
                        Outgoing(
                            Msg.AssetUploadComplete,
                            WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(),
                            true,
                        ),
                    )
                    val updBody = sim.awaitPacket(Msg.UpdateInventoryItem)
                    val upd = parseUpdateInventoryItem(updBody)
                    sim.inject(
                        encodeUpdateCreateInventoryItem(
                            agentId = sim.agent,
                            transactionId = upd.headerTransactionId,
                            callbackId = upd.callbackId,
                            item = InventoryItem(
                                id = upd.itemId,
                                parentId = upd.parentId,
                                name = upd.name,
                                assetType = upd.assetType,
                                invType = upd.invType,
                                description = upd.description,
                                assetId = expectedAsset,
                                flags = upd.flags,
                                creatorId = sim.agent,
                                ownerId = sim.agent,
                                baseMask = InventoryItem.PERM_ALL,
                                ownerMask = InventoryItem.PERM_ALL,
                            ),
                        ),
                    )
                }

                val saveDeferred = scope.async {
                    session.saveWearableAsCopy(
                        wearableType = WearableType.SHIRT,
                        wearable = LLWearable.createDefault(WearableType.SHIRT, "Top Shirt"),
                        newName = "Top Shirt Copy",
                        itemId = shirt2ItemId,
                    )
                }

                // Pause inside syncWearableCofLinks and inject a concurrent reorder so saveWearableAsCopy
                // enters its post-sync syncWearableLayerOrder block for [copiedShirt2ItemId, shirtItemId].
                preSyncPatchStarted.await()
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "concurrent reorder during syncWearableCofLinks") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirt2ItemId, shirtItemId)
                }
                val _ = allowPreSyncPatchFinish.complete(Unit)

                // Now paused inside saveWearableAsCopy's post-sync syncWearableLayerOrder while its guard token is held.
                // Deliver a reversed AgentWearablesUpdate ([shirtItemId, copiedShirt2ItemId]).
                postSyncPatchStarted.await()
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 3L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                            WornWearable(WearableType.SHIRT, copiedShirt2ItemId, shirt2AssetId, "Top Shirt Copy"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "raw reversed shirt order while saveWearableAsCopy guard held") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirtItemId, copiedShirt2ItemId)
                }

                // Release the post-sync PATCH so saveWearableAsCopy drains its guard token.
                val _ = allowPostSyncPatchFinish.complete(Unit)
                val savedCopy = saveDeferred.await()
                copyResponder.join()
                assertEquals(copiedShirt2ItemId, savedCopy.itemId)

                // Without any additional AgentWearablesUpdate, COF reconciliation must restore [copiedShirt2ItemId, shirtItemId].
                assertEquals(
                    listOf(copiedShirt2ItemId, shirtItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
            } finally {
                val _ = allowPreSyncPatchFinish.complete(Unit)
                val _ = allowPostSyncPatchFinish.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun overlappingGuardTokensSuppressReconcileUntilFinalTokenDrains(): Unit = runBlocking {
        FakeSim().use { sim ->
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000501")
            val basePantsLinkId = UUID.fromString("33333333-0000-4000-8000-000000000502")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000502")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000502")
            val pants1ItemId = UUID.fromString("11111111-0000-4000-8000-000000000503")
            val pants1AssetId = UUID.fromString("22222222-0000-4000-8000-000000000503")
            val pants2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000504")
            val pants2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000504")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val httpSignal = TestSignal()
            val shirtPatchStarted = CompletableDeferred<Unit>()
            val allowShirtPatchFinish = CompletableDeferred<Unit>()
            val pantsPatchStarted = CompletableDeferred<Unit>()
            val allowPantsPatchFinish = CompletableDeferred<Unit>()
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    signal = httpSignal,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to basePantsLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Pants",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.PANTS.code,
                                "desc" to "",
                                "linked_id" to pants1ItemId,
                            ),
                        )
                    },
                    onAisPatch = { url, _ ->
                        when {
                            url.endsWith("/item/$baseShirtLinkId") -> {
                                val _ = shirtPatchStarted.complete(Unit)
                                allowShirtPatchFinish.await()
                            }

                            url.endsWith("/item/$basePantsLinkId") -> {
                                val _ = pantsPatchStarted.complete(Unit)
                                allowPantsPatchFinish.await()
                            }
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                            WornWearable(WearableType.PANTS, pants1ItemId, pants1AssetId, "Base Pants"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "6 initial wearables") { it.size == 6 }
                session.fetchInventoryFolder(cofId)
                val _ = session.inventory.awaitState(what = "COF loaded with base shirt and pants") { inv ->
                    cofId in inv.loaded && inv.items[cofId].orEmpty().size == 2
                }

                val topShirt = InventoryItem(
                    id = shirt2ItemId,
                    parentId = clothingFolderId,
                    name = "Top Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = shirt2AssetId,
                    flags = WearableType.SHIRT.code,
                )
                val topPants = InventoryItem(
                    id = pants2ItemId,
                    parentId = clothingFolderId,
                    name = "Top Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = pants2AssetId,
                    flags = WearableType.PANTS.code,
                )

                // Start mutation 1 (shirt stack) and wait until its guard token is held in-flight.
                assertTrue(session.wearItem(topShirt, replace = false))
                shirtPatchStarted.await()

                // Enqueue mutation 2 (pants stack) while mutation 1 is still active so two guard tokens overlap.
                assertTrue(session.wearItem(topPants, replace = false))

                // Deliver a reversed AgentWearablesUpdate for both slots while both guard tokens are held.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            WornWearable(WearableType.SHAPE, shapeItemId, shapeAssetId),
                            WornWearable(WearableType.SKIN, skinItemId, skinAssetId),
                            WornWearable(WearableType.HAIR, hairItemId, hairAssetId),
                            WornWearable(WearableType.EYES, eyesItemId, eyesAssetId),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Top Shirt"),
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                            WornWearable(WearableType.PANTS, pants2ItemId, pants2AssetId, "Top Pants"),
                            WornWearable(WearableType.PANTS, pants1ItemId, pants1AssetId, "Base Pants"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "raw reversed shirt and pants while overlapping guards held") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirt2ItemId, shirtItemId) &&
                        worn[WearableType.PANTS]?.map { it.itemId } == listOf(pants2ItemId, pants1ItemId)
                }

                // Release mutation 1's PATCH; mutation 1 finishes and releases token 1, then mutation 2 begins.
                val _ = allowShirtPatchFinish.complete(Unit)
                pantsPatchStarted.await()

                // Token 2 is still held, so COF reconciliation must remain suppressed even though shirt COF is normalized.
                assertEquals(
                    "Reconciliation must stay suppressed while overlapping guard token 2 is still held",
                    listOf(shirt2ItemId, shirtItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )

                // Release mutation 2's PATCH so the final guard token drains.
                val _ = allowPantsPatchFinish.complete(Unit)

                // Without any additional AgentWearablesUpdate, both slots must reconcile to COF order.
                val _ = session.wornWearables.awaitState(what = "both shirt and pants reconciled after final guard drains") { worn ->
                    worn[WearableType.SHIRT]?.map { it.itemId } == listOf(shirtItemId, shirt2ItemId) &&
                        worn[WearableType.PANTS]?.map { it.itemId } == listOf(pants1ItemId, pants2ItemId)
                }
            } finally {
                val _ = allowShirtPatchFinish.complete(Unit)
                val _ = allowPantsPatchFinish.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultFailsWhenCofLoadFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val existingAttachmentItemId = UUID.fromString("11111111-0000-4000-8000-000000000108")
            val existingGestureItemId = UUID.fromString("11111111-0000-4000-8000-000000000109")
            val existingGestureAssetId = UUID.fromString("22222222-0000-4000-8000-000000000109")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    failCofFetch = true,
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val notices = session.notices.recordIn(scope)
                session.connect(
                    buildLogin(sim).copy(
                        activeGestures = listOf(existingGestureItemId to existingGestureAssetId),
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                val _ = sim.awaitPacket(Msg.AgentSetAppearance)
                val _ = session.activeGestures.awaitState(what = "initial active gesture") { list ->
                    list.any { it.itemId == existingGestureItemId }
                }
                val selfLocalId = 8101L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 8102L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = existingAttachmentItemId,
                    ),
                )
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "outfit folder loaded") { inv ->
                    outfitFolderId in inv.loaded
                }

                val wearablesBefore = session.wornWearables.value
                val gesturesBefore = session.activeGestures.value.map { it.itemId }
                val packetsBefore = sim.received.size

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Failed result when COF load fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(result.noticeAlreadyEmitted)
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Cyberpunk Streetwear"))
                val errNotice = notices.awaitStateValue(what = "COF load failure notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE)
                    }
                }
                assertEquals(reason, errNotice.text)
                assertFalse(
                    "Must not log success system message on COF load failure",
                    session.chat.value.any { it.text.contains("Applied outfit") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
                assertEquals("Worn wearables must remain unchanged on COF load failure", wearablesBefore, session.wornWearables.value)
                assertEquals(
                    "Active gestures must remain unchanged on COF load failure",
                    gesturesBefore,
                    session.activeGestures.value.map { it.itemId },
                )
                assertEquals(
                    "Live scene attachments must remain unchanged on COF load failure",
                    listOf(existingAttachmentItemId),
                    session.scene.bodyAttachmentsOf(selfLocalId).mapNotNull { it.attachItemId },
                )
                val newPackets = sim.received.drop(packetsBefore)
                assertTrue("Must not send AgentSetAppearance on COF load failure", Msg.AgentSetAppearance !in newPackets)
                assertTrue("Must not send AgentIsNowWearing on COF load failure", Msg.AgentIsNowWearing !in newPackets)
                assertTrue("Must not send ObjectDetach on COF load failure", Msg.ObjectDetach !in newPackets)
                assertTrue("Must not send RezMultipleAttachmentsFromInv on COF load failure", Msg.RezMultipleAttachmentsFromInv !in newPackets)
                assertTrue("Must not send RemoveInventoryItem on COF load failure", Msg.RemoveInventoryItem !in newPackets)
                assertTrue("Must not send ActivateGestures on COF load failure", Msg.ActivateGestures !in newPackets)
                assertTrue("Must not send DeactivateGestures on COF load failure", Msg.DeactivateGestures !in newPackets)
                assertFalse(session.wearOutfitFolder(outfitFolderId, replace = true))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderResultFailsClosedWhenCofLoadFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000709")
            val shirtLinkId = UUID.fromString("44444444-0000-4000-8000-000000000709")
            val existingAttachmentItemId = UUID.fromString("11111111-0000-4000-8000-000000000709")
            val existingGestureItemId = UUID.fromString("11111111-0000-4000-8000-000000000710")
            val existingGestureAssetId = UUID.fromString("22222222-0000-4000-8000-000000000710")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Fail Closed Remove Outfit", -1, 1),
                activeGestures = listOf(existingGestureItemId to existingGestureAssetId),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    failCofFetch = true,
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to shirtLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Base Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "linked_id" to shirtItemId,
                                ),
                                mapOf(
                                    "item_id" to existingAttachmentItemId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Wristband",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "desc" to "",
                                    "asset_id" to UUID.fromString("22222222-0000-4000-8000-000000000709"),
                                ),
                                mapOf(
                                    "item_id" to existingGestureItemId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Wave",
                                    "type" to ViewerSession.AT_GESTURE,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "desc" to "",
                                    "asset_id" to existingGestureAssetId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                val _ = session.activeGestures.awaitState(what = "initial active gesture") { list ->
                    list.any { it.itemId == existingGestureItemId }
                }
                val selfLocalId = 8201L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 8202L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = existingAttachmentItemId,
                    ),
                )
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "remove folder loaded") { inv ->
                    removeFolderId in inv.loaded
                }

                val wearablesBefore = session.wornWearables.value
                val gesturesBefore = session.activeGestures.value.map { it.itemId }
                val packetsBefore = sim.received.size

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Failed result when COF load fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(result.noticeAlreadyEmitted)
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name folder, got: $reason", reason.contains("Fail Closed Remove Outfit"))
                val errNotice = notices.awaitStateValue(what = "COF load failure notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE)
                    }
                }
                assertEquals(reason, errNotice.text)
                assertEquals("Worn wearables must remain unchanged", wearablesBefore, session.wornWearables.value)
                assertEquals("Active gestures must remain unchanged", gesturesBefore, session.activeGestures.value.map { it.itemId })
                assertEquals(
                    "Live scene attachments must remain unchanged",
                    listOf(existingAttachmentItemId),
                    session.scene.bodyAttachmentsOf(selfLocalId).mapNotNull { it.attachItemId },
                )
                val newPackets = sim.received.drop(packetsBefore)
                assertTrue("Must not send AgentIsNowWearing", Msg.AgentIsNowWearing !in newPackets)
                assertTrue("Must not send AgentSetAppearance", Msg.AgentSetAppearance !in newPackets)
                assertTrue("Must not send ObjectDetach", Msg.ObjectDetach !in newPackets)
                assertTrue("Must not send DeactivateGestures", Msg.DeactivateGestures !in newPackets)
                assertTrue("Must not send RemoveInventoryItem", Msg.RemoveInventoryItem !in newPackets)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultFailsWhenStaleLinkRemovalFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    aisDeleteResponse = { HttpResponse(403, ByteArray(0)) },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && outfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Failed result when stale link removal fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(calls.any { it.method == "DELETE" && it.url.contains("/ais/item/") })
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Cyberpunk Streetwear"))
                assertFalse(
                    "Must not log success system message on stale link removal failure",
                    session.chat.value.any { it.text.contains("Applied outfit") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultFailsWhenLinkAdditionFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            installDefaultShapeResponder(sim, shapeAssetId)
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    aisPostResponse = { _, _ -> HttpResponse(403, ByteArray(0)) },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && outfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Failed result when link addition fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(calls.any { it.method == "POST" && it.url.contains("/ais/category/") })
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Cyberpunk Streetwear"))
                assertFalse(
                    "Must not log success system message on link addition failure",
                    session.chat.value.any { it.text.contains("Applied outfit") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultFailsWhenLayerOrderSyncFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val stackOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000601")
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000601")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000602")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000602")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(stackOutfitFolderId, myOutfitsId, "Layered Shirts", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == stackOutfitFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to shirt2ItemId,
                                    "parent_id" to stackOutfitFolderId,
                                    "name" to "Top Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt2AssetId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    aisPatchResponse = { _, _ -> HttpResponse(403, ByteArray(0)) },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(stackOutfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and stack outfit loaded") { inv ->
                    cofId in inv.loaded && stackOutfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(stackOutfitFolderId, replace = false)
                assertTrue("Expected Failed result when layer order sync fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(calls.any { it.method == "PATCH" && it.url.endsWith("/item/$baseShirtLinkId") })
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Layered Shirts"))
                assertFalse(
                    "Must not log success system message on layer order sync failure",
                    session.chat.value.any { it.text.contains("Applied outfit") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun additiveWearOutfitSyncsPostMutationStackableLayerOrderToCof(): Unit = runBlocking {
        FakeSim().use { sim ->
            val stackOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000602")
            val baseShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000602")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000603")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000603")
            val shirt3ItemId = UUID.fromString("11111111-0000-4000-8000-000000000604")
            val shirt3AssetId = UUID.fromString("22222222-0000-4000-8000-000000000604")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val patchedDescriptionsByUrl = CopyOnWriteArrayList<Pair<String, String>>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(stackOutfitFolderId, myOutfitsId, "Double Shirt Addon", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == stackOutfitFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to shirt2ItemId,
                                    "parent_id" to stackOutfitFolderId,
                                    "name" to "Mid Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt2AssetId,
                                ),
                                mapOf(
                                    "item_id" to shirt3ItemId,
                                    "parent_id" to stackOutfitFolderId,
                                    "name" to "Top Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "",
                                    "asset_id" to shirt3AssetId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    onAisPatch = { url, body ->
                        if (body != null) {
                            val parsed = Llsd.parseXml(body.toByteArray()) as? Map<*, *>
                            val desc = parsed?.get("desc") as? String
                            if (desc != null) {
                                patchedDescriptionsByUrl += (url to desc)
                            }
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(stackOutfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and stack outfit loaded") { inv ->
                    cofId in inv.loaded && stackOutfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(stackOutfitFolderId, replace = false)
                assertTrue("Expected Success result for additive layered wear, got $result", result is OutfitActionResult.Success)
                assertEquals(
                    listOf(shirtItemId, shirt2ItemId, shirt3ItemId),
                    session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId },
                )
                assertTrue(
                    "Expected base shirt COF link to be patched with layer order @400, saw $patchedDescriptionsByUrl",
                    patchedDescriptionsByUrl.any { (url, desc) -> url.endsWith("/item/$baseShirtLinkId") && desc == "@400" },
                )
                val cofShirtDescsByTarget = session.inventory.value.items[cofId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK }
                    .associate { it.assetId to it.description }
                assertEquals("@400", cofShirtDescsByTarget[shirtItemId])
                assertEquals("@401", cofShirtDescsByTarget[shirt2ItemId])
                assertEquals("@402", cofShirtDescsByTarget[shirt3ItemId])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderResultFailsWhenItemLinkDeletionFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000701")
            val shirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000701")
            val baseOutfitLinkId = UUID.fromString("33333333-0000-4000-8000-000000000702")
            val folderItemLinkId = UUID.fromString("44444444-0000-4000-8000-000000000701")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Evening Wear", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseOutfitLinkId,
                                "parent_id" to cofId,
                                "name" to "Evening Wear",
                                "type" to 25,
                                "inv_type" to 8,
                                "flags" to 0,
                                "desc" to "",
                                "linked_id" to removeFolderId,
                            ),
                            mapOf(
                                "item_id" to shirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to folderItemLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Base Shirt",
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
                        if (url.endsWith("/item/$shirtLinkId")) {
                            HttpResponse(403, ByteArray(0))
                        } else {
                            HttpResponse(200, ByteArray(0))
                        }
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && removeFolderId in inv.loaded
                }

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Failed result when COF item link deletion fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(result.noticeAlreadyEmitted)
                assertTrue(calls.any { it.method == "DELETE" && it.url.endsWith("/item/$shirtLinkId") })
                assertTrue(
                    "Base-outfit AT_LINK_FOLDER unlink should still execute even when item link deletion fails",
                    calls.any { it.method == "DELETE" && it.url.endsWith("/item/$baseOutfitLinkId") },
                )
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Evening Wear"))
                assertFalse(
                    "Must not log success system message on COF item link deletion failure",
                    session.chat.value.any { it.text.startsWith("Removed ") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderResultFailsWhenBaseOutfitUnlinkFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000703")
            val shirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000703")
            val baseOutfitLinkId = UUID.fromString("33333333-0000-4000-8000-000000000704")
            val folderItemLinkId = UUID.fromString("44444444-0000-4000-8000-000000000703")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Base Outfit Folder", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to baseOutfitLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Outfit Folder",
                                "type" to 25,
                                "inv_type" to 8,
                                "flags" to 0,
                                "desc" to "",
                                "linked_id" to removeFolderId,
                            ),
                            mapOf(
                                "item_id" to shirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Base Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to folderItemLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Base Shirt",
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && removeFolderId in inv.loaded
                }

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Failed result when base-outfit AT_LINK_FOLDER unlink fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(result.noticeAlreadyEmitted)
                assertTrue(calls.any { it.method == "DELETE" && it.url.endsWith("/item/$shirtLinkId") })
                assertTrue(calls.any { it.method == "DELETE" && it.url.endsWith("/item/$baseOutfitLinkId") })
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Base Outfit Folder"))
                assertFalse(
                    "Must not log success system message on base-outfit unlink failure",
                    session.chat.value.any { it.text.startsWith("Removed ") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderResultFailsWhenLayerOrderSyncFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000705")
            val shirt1LinkId = UUID.fromString("33333333-0000-4000-8000-000000000705")
            val shirt2LinkId = UUID.fromString("33333333-0000-4000-8000-000000000706")
            val shirt3LinkId = UUID.fromString("33333333-0000-4000-8000-000000000707")
            val shirt2ItemId = UUID.fromString("11111111-0000-4000-8000-000000000706")
            val shirt2AssetId = UUID.fromString("22222222-0000-4000-8000-000000000706")
            val shirt3ItemId = UUID.fromString("11111111-0000-4000-8000-000000000707")
            val shirt3AssetId = UUID.fromString("22222222-0000-4000-8000-000000000707")
            val folderItemLinkId = UUID.fromString("44444444-0000-4000-8000-000000000705")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(removeFolderId, myOutfitsId, "Layered Base Outfit", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to shirt1LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 0",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@400",
                                "linked_id" to shirtItemId,
                            ),
                            mapOf(
                                "item_id" to shirt2LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 1",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@401",
                                "linked_id" to shirt2ItemId,
                            ),
                            mapOf(
                                "item_id" to shirt3LinkId,
                                "parent_id" to cofId,
                                "name" to "Shirt Layer 2",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "@402",
                                "linked_id" to shirt3ItemId,
                            ),
                        )
                    },
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to folderItemLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Shirt Layer 0",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "desc" to "@400",
                                    "linked_id" to shirtItemId,
                                ),
                            )
                        } else {
                            null
                        }
                    },
                    aisPatchResponse = { _, _ -> HttpResponse(403, ByteArray(0)) },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Shirt Layer 0"),
                            WornWearable(WearableType.SHIRT, shirt2ItemId, shirt2AssetId, "Shirt Layer 1"),
                            WornWearable(WearableType.SHIRT, shirt3ItemId, shirt3AssetId, "Shirt Layer 2"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "3 stacked shirts worn") { worn ->
                    worn[WearableType.SHIRT]?.size == 3
                }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && removeFolderId in inv.loaded
                }

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Failed result when layer order sync fails, got $result", result is OutfitActionResult.Failed)
                assertFalse(result.isSuccess)
                assertTrue(result.noticeAlreadyEmitted)
                assertTrue(calls.any { it.method == "DELETE" && it.url.endsWith("/item/$shirt1LinkId") })
                assertTrue(calls.any { it.method == "PATCH" && it.url.contains("/item/") })
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to name outfit folder, got: $reason", reason.contains("Layered Base Outfit"))
                assertFalse(
                    "Must not log success system message on layer order sync failure",
                    session.chat.value.any { it.text.startsWith("Removed ") },
                )
                assertTrue(
                    "Expected failure system message to be logged",
                    session.chat.value.any { it.text == reason },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeOutfitFolderResultSucceedsWhenCofSyncIsSkipped(): Unit = runBlocking {
        FakeSim().use { sim ->
            val removeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000708")
            val folderItemLinkId = UUID.fromString("44444444-0000-4000-8000-000000000708")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton().filterNot { it.id == cofId } + InventoryFolder(removeFolderId, myOutfitsId, "No COF Outfit", -1, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    extraFolderItemsProvider = { folderId ->
                        if (folderId == removeFolderId) {
                            listOf(
                                mapOf(
                                    "item_id" to folderItemLinkId,
                                    "parent_id" to removeFolderId,
                                    "name" to "Base Shirt",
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
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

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
                            WornWearable(WearableType.SHIRT, shirtItemId, shirtAssetId, "Base Shirt"),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(removeFolderId)
                val _ = session.inventory.awaitState(what = "outfit folder loaded") { inv ->
                    removeFolderId in inv.loaded
                }

                val result = session.removeOutfitFolderResult(removeFolderId)
                assertTrue("Expected Success result when COF sync is skipped, got $result", result is OutfitActionResult.Success)
                assertTrue(result.isSuccess)
                val success = result as OutfitActionResult.Success
                assertEquals(1, success.itemCount)
                assertTrue("Expected detail to name outfit folder, got: ${success.detail}", success.detail?.contains("No COF Outfit") == true)
                assertTrue("Must not issue AIS DELETE when COF sync is skipped", calls.none { it.method == "DELETE" })
                assertTrue(
                    "Expected success system message to be logged",
                    session.chat.value.any { it.text == success.detail },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun newBaseOutfitCoordinatorHarness(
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

    private data class BaseOutfitCoordinatorHarness(
        val coordinator: CofSyncCoordinator,
        val invFlow: MutableStateFlow<InventoryState>,
        val createdRequests: CopyOnWriteArrayList<Pair<Int, String>>,
        val deletedIds: CopyOnWriteArrayList<String>,
        val events: CopyOnWriteArrayList<String>,
        val failures: CopyOnWriteArrayList<String>,
    )

    @Test
    fun syncAddItemsCreatesReplacementBaseOutfitLinkBeforeDeferredStaleDeleteFails(): Unit = runBlocking {
        val oldOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val newOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000802")
        val oldFolderLinkId = UUID.fromString("33333333-0000-4000-8000-000000000801")
        val oldOutfitFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
        val newOutfitFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
        val oldFolderLink = InventoryItem(
            id = oldFolderLinkId,
            parentId = cofId,
            name = oldOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )
        val newJacket = InventoryItem(
            id = jacketItemId,
            parentId = clothingFolderId,
            name = "Neon Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = jacketAssetId,
            flags = WearableType.JACKET.code,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(oldFolderLink),
            extraFolders = mapOf(
                oldOutfitId to oldOutfitFolder,
                newOutfitId to newOutfitFolder,
            ),
            extraItems = mapOf(clothingFolderId to listOf(newJacket)),
            failDelete = AtomicBoolean(true),
        )

        val outcome = harness.coordinator.syncAddItems(
            itemsToLink = listOf(newJacket),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newOutfitFolder),
        )

        assertFalse("syncAddItems must return false when deferred stale AT_LINK_FOLDER delete fails", outcome.succeeded)
        assertTrue("syncAddItems must report serverStateChanged when new links were created before deferred delete failed", outcome.serverStateChanged)
        assertEquals(
            "Must create both AT_LINK and replacement AT_LINK_FOLDER before deleting stale AT_LINK_FOLDER",
            listOf(
                ViewerSession.AT_LINK to jacketItemId.toString(),
                ViewerSession.AT_LINK_FOLDER to newOutfitId.toString(),
            ),
            harness.createdRequests.toList(),
        )
        assertEquals(listOf(oldFolderLinkId.toString()), harness.deletedIds.toList())
        assertEquals(
            "Replacement AT_LINK_FOLDER creation must precede stale AT_LINK_FOLDER deletion",
            listOf(
                "create:${ViewerSession.AT_LINK}:$jacketItemId",
                "create:${ViewerSession.AT_LINK_FOLDER}:$newOutfitId",
                "delete:$oldFolderLinkId",
            ),
            harness.events.toList(),
        )
        val folderLinks = harness.invFlow.value.items[cofId].orEmpty()
            .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
        assertEquals(
            "COF temporarily holds both old and new folder links when deferred delete fails",
            setOf(oldOutfitId, newOutfitId),
            folderLinks.mapNotNull { it.assetId }.toSet(),
        )
        assertTrue(
            "AT_LINK item must still be added to local COF",
            harness.invFlow.value.items[cofId].orEmpty().any { it.assetType == ViewerSession.AT_LINK && it.assetId == jacketItemId },
        )
        assertFalse("COF must remain marked stale after failed delete", cofId in harness.invFlow.value.loaded)
        assertTrue("Delete failure must report via onSyncFailure", harness.failures.isNotEmpty())
    }

    @Test
    fun syncAddItemsReplaceWithSameActiveBaseOutfitIsNoOp(): Unit = runBlocking {
        val activeOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000803")
        val existingLinkId = UUID.fromString("33333333-0000-4000-8000-000000000803")
        val activeOutfitFolder = InventoryFolder(activeOutfitId, myOutfitsId, "Active Outfit", 47, 1)
        val existingFolderLink = InventoryItem(
            id = existingLinkId,
            parentId = cofId,
            name = activeOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = activeOutfitId,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(existingFolderLink),
            extraFolders = mapOf(activeOutfitId to activeOutfitFolder),
        )
        var mutatedCount = 0

        val ok = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(activeOutfitFolder),
            onCofMutated = { mutatedCount++ },
        ).succeeded

        assertTrue(ok)
        assertTrue("Same-target Replace must not delete existing matching AT_LINK_FOLDER", harness.deletedIds.isEmpty())
        assertTrue("Same-target Replace must not create a duplicate AT_LINK_FOLDER", harness.createdRequests.isEmpty())
        assertEquals(0, mutatedCount)
        assertEquals(
            listOf(existingLinkId),
            harness.invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.id },
        )
    }

    @Test
    fun syncAddItemsPrunesDuplicateMatchingAndStaleBaseOutfitLinksToOne(): Unit = runBlocking {
        val staleOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000804")
        val targetOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000805")
        val staleLinkId = UUID.fromString("33333333-0000-4000-8000-000000000804")
        val firstMatchLinkId = UUID.fromString("33333333-0000-4000-8000-000000000805")
        val secondMatchLinkId = UUID.fromString("33333333-0000-4000-8000-000000000806")
        val staleOutfitFolder = InventoryFolder(staleOutfitId, myOutfitsId, "Stale Outfit", 47, 1)
        val targetOutfitFolder = InventoryFolder(targetOutfitId, myOutfitsId, "Target Outfit", 47, 1)
        val staleLink = InventoryItem(
            id = staleLinkId,
            parentId = cofId,
            name = staleOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = staleOutfitId,
        )
        val firstMatchLink = InventoryItem(
            id = firstMatchLinkId,
            parentId = cofId,
            name = targetOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = targetOutfitId,
        )
        val secondMatchLink = InventoryItem(
            id = secondMatchLinkId,
            parentId = cofId,
            name = targetOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = targetOutfitId,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(staleLink, firstMatchLink, secondMatchLink),
            extraFolders = mapOf(
                staleOutfitId to staleOutfitFolder,
                targetOutfitId to targetOutfitFolder,
            ),
        )
        var mutatedCount = 0

        val ok = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(targetOutfitFolder),
            onCofMutated = { mutatedCount++ },
        ).succeeded

        assertTrue(ok)
        assertEquals(
            setOf(staleLinkId.toString(), secondMatchLinkId.toString()),
            harness.deletedIds.toSet(),
        )
        assertTrue("Must not create a new AT_LINK_FOLDER when a matching link is preserved", harness.createdRequests.isEmpty())
        assertEquals(1, mutatedCount)
        assertEquals(
            listOf(firstMatchLinkId),
            harness.invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.id },
        )
        assertEquals(targetOutfitId, harness.invFlow.value.activeBaseOutfitFolderId(cofId))
    }

    @Test
    fun syncAddItemsBaseOutfitClearDeletesAllFolderLinks(): Unit = runBlocking {
        val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000807")
        val outfitBId = UUID.fromString("00000000-0000-4000-8000-000000000808")
        val linkAId = UUID.fromString("33333333-0000-4000-8000-000000000807")
        val linkBId = UUID.fromString("33333333-0000-4000-8000-000000000808")
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Outfit A", 47, 1)
        val outfitB = InventoryFolder(outfitBId, myOutfitsId, "Outfit B", 47, 1)
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(
                InventoryItem(
                    id = linkAId,
                    parentId = cofId,
                    name = outfitA.name,
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    description = "",
                    assetId = outfitAId,
                ),
                InventoryItem(
                    id = linkBId,
                    parentId = cofId,
                    name = outfitB.name,
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    description = "",
                    assetId = outfitBId,
                ),
            ),
            extraFolders = mapOf(outfitAId to outfitA, outfitBId to outfitB),
        )

        val ok = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Clear,
        ).succeeded

        assertTrue(ok)
        assertEquals(setOf(linkAId.toString(), linkBId.toString()), harness.deletedIds.toSet())
        assertTrue(harness.createdRequests.isEmpty())
        assertTrue(harness.invFlow.value.items[cofId].orEmpty().none { it.assetType == ViewerSession.AT_LINK_FOLDER })
        assertNull(harness.invFlow.value.activeBaseOutfitFolderId(cofId))
    }

    @Test
    fun syncAddItemsPreservesOldBaseOutfitLinkWhenReplacementCreationFails(): Unit = runBlocking {
        val oldOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000809")
        val newOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000810")
        val oldFolderLinkId = UUID.fromString("33333333-0000-4000-8000-000000000809")
        val oldOutfitFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
        val newOutfitFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
        val oldFolderLink = InventoryItem(
            id = oldFolderLinkId,
            parentId = cofId,
            name = oldOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(oldFolderLink),
            extraFolders = mapOf(
                oldOutfitId to oldOutfitFolder,
                newOutfitId to newOutfitFolder,
            ),
            createLinksHandler = { _, _ -> throw AisHttpException(500, "AIS create links failed") },
        )

        val outcome = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newOutfitFolder),
        )

        assertFalse("syncAddItems must return false when replacement AT_LINK_FOLDER creation fails", outcome.succeeded)
        assertFalse("syncAddItems must report serverStateChanged = false when replacement creation fails with zero writes", outcome.serverStateChanged)
        assertTrue(
            "Old AT_LINK_FOLDER must not be deleted when replacement creation fails",
            harness.deletedIds.isEmpty(),
        )
        assertEquals(
            listOf(oldFolderLinkId),
            harness.invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.id },
        )
        assertEquals(oldOutfitId, harness.invFlow.value.activeBaseOutfitFolderId(cofId))
        assertFalse("COF must be marked stale after creation failure", cofId in harness.invFlow.value.loaded)
        assertTrue("Creation failure must report via onSyncFailure", harness.failures.isNotEmpty())
    }

    @Test
    fun syncAddItemsDeletesOldBaseOutfitLinkAfterRefreshConfirmsReplacement(): Unit = runBlocking {
        val oldOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000811")
        val newOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000812")
        val oldFolderLinkId = UUID.fromString("33333333-0000-4000-8000-000000000811")
        val newFolderLinkId = UUID.fromString("33333333-0000-4000-8000-000000000812")
        val oldOutfitFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
        val newOutfitFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
        val oldFolderLink = InventoryItem(
            id = oldFolderLinkId,
            parentId = cofId,
            name = oldOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )
        val newFolderLink = InventoryItem(
            id = newFolderLinkId,
            parentId = cofId,
            name = newOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = newOutfitId,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(oldFolderLink),
            extraFolders = mapOf(
                oldOutfitId to oldOutfitFolder,
                newOutfitId to newOutfitFolder,
            ),
            createLinksHandler = { _, links -> List(links.size) { "" } },
            refreshFolderHandler = { invFlow, folderId ->
                invFlow.value = invFlow.value.copy(
                    items = invFlow.value.items + (folderId to listOf(oldFolderLink, newFolderLink)),
                )
            },
        )

        val ok = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newOutfitFolder),
        ).succeeded

        assertTrue("syncAddItems must succeed when refresh confirms replacement AT_LINK_FOLDER", ok)
        assertEquals(
            listOf(
                "create:${ViewerSession.AT_LINK_FOLDER}:$newOutfitId",
                "refresh:$cofId",
                "delete:$oldFolderLinkId",
            ),
            harness.events.toList(),
        )
        assertEquals(listOf(oldFolderLinkId.toString()), harness.deletedIds.toList())
        assertEquals(
            listOf(newFolderLinkId),
            harness.invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.id },
        )
        assertEquals(newOutfitId, harness.invFlow.value.activeBaseOutfitFolderId(cofId))
    }

    @Test
    fun syncAddItemsPreservesOldBaseOutfitLinkWhenRefreshDoesNotConfirmReplacement(): Unit = runBlocking {
        val oldOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000813")
        val newOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000814")
        val oldFolderLinkId = UUID.fromString("33333333-0000-4000-8000-000000000813")
        val oldOutfitFolder = InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1)
        val newOutfitFolder = InventoryFolder(newOutfitId, myOutfitsId, "New Outfit", 47, 1)
        val oldFolderLink = InventoryItem(
            id = oldFolderLinkId,
            parentId = cofId,
            name = oldOutfitFolder.name,
            assetType = ViewerSession.AT_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = oldOutfitId,
        )
        val harness = newBaseOutfitCoordinatorHarness(
            initialCofItems = listOf(oldFolderLink),
            extraFolders = mapOf(
                oldOutfitId to oldOutfitFolder,
                newOutfitId to newOutfitFolder,
            ),
            createLinksHandler = { _, links -> List(links.size) { "" } },
            refreshFolderHandler = { invFlow, folderId ->
                invFlow.value = invFlow.value.copy(
                    items = invFlow.value.items + (folderId to listOf(oldFolderLink)),
                )
            },
        )

        val ok = harness.coordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(newOutfitFolder),
        ).succeeded

        assertFalse("syncAddItems must return false when refresh does not confirm replacement AT_LINK_FOLDER", ok)
        assertTrue("Old AT_LINK_FOLDER must not be deleted when refresh fails to confirm replacement", harness.deletedIds.isEmpty())
        assertEquals(
            listOf(oldFolderLinkId),
            harness.invFlow.value.items[cofId].orEmpty()
                .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                .map { it.id },
        )
        assertEquals(oldOutfitId, harness.invFlow.value.activeBaseOutfitFolderId(cofId))
        assertFalse("COF must be marked stale after unconfirmed refresh", cofId in harness.invFlow.value.loaded)
        assertTrue("Unconfirmed refresh must report via onSyncFailure", harness.failures.isNotEmpty())
    }

    @Test
    fun wearOutfitReplaceRewearPreservesMatchingBaseOutfitLinkWithoutChurn(): Unit = runBlocking {
        FakeSim().use { sim ->
            val existingBaseLinkId = UUID.fromString("33333333-0000-4000-8000-000000000815")
            val existingShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000816")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to existingBaseLinkId,
                                "parent_id" to cofId,
                                "name" to "Cyberpunk",
                                "type" to ViewerSession.AT_LINK_FOLDER,
                                "inv_type" to 8,
                                "flags" to 0,
                                "desc" to "",
                                "linked_id" to outfitFolderId,
                            ),
                            mapOf(
                                "item_id" to existingShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shirt",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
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
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && outfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected re-wear to succeed, got $result", result.isSuccess)
                assertTrue(
                    "Re-wearing active outfit must not DELETE its existing AT_LINK_FOLDER",
                    calls.none { it.method == "DELETE" && it.url.endsWith("/item/$existingBaseLinkId") },
                )
                val postedFolderLinks = calls
                    .filter { it.method == "POST" && it.url.startsWith("https://sim.test/ais/category/$cofId") }
                    .flatMap { call ->
                        val parsed = call.body?.let { runCatching { Llsd.parseXml(it.toByteArray()) as? Map<*, *> }.getOrNull() }
                        (parsed?.get("links") as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
                    }
                    .filter { (it["type"] as? Number)?.toInt() == ViewerSession.AT_LINK_FOLDER }
                assertTrue(
                    "Re-wearing active outfit must not POST a replacement AT_LINK_FOLDER",
                    postedFolderLinks.isEmpty(),
                )
                val cofFolderLinks = session.inventory.value.items[cofId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(listOf(existingBaseLinkId), cofFolderLinks.map { it.id })
                assertEquals(outfitFolderId, session.inventory.value.activeBaseOutfitFolderId(cofId))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitReplacePreservesOldBaseOutfitLinkWhenReplacementPostFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val oldOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000817")
            val oldBaseLinkId = UUID.fromString("33333333-0000-4000-8000-000000000817")
            val existingShirtLinkId = UUID.fromString("33333333-0000-4000-8000-000000000818")
            val calls = CopyOnWriteArrayList<HttpCall>()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val login = buildLogin(sim).copy(
                inventorySkeleton = skeleton() + InventoryFolder(oldOutfitId, myOutfitsId, "Old Outfit", 47, 1),
            )
            val session = createTestViewerSession(
                buildHttp(
                    includeAis = true,
                    calls = calls,
                    cofItemsProvider = {
                        listOf(
                            mapOf(
                                "item_id" to oldBaseLinkId,
                                "parent_id" to cofId,
                                "name" to "Old Outfit",
                                "type" to ViewerSession.AT_LINK_FOLDER,
                                "inv_type" to 8,
                                "flags" to 0,
                                "desc" to "",
                                "linked_id" to oldOutfitId,
                            ),
                            mapOf(
                                "item_id" to existingShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shirt",
                                "type" to ViewerSession.AT_LINK,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "desc" to "",
                                "linked_id" to shirtItemId,
                            ),
                        )
                    },
                    aisPostResponse = { _, _ -> HttpResponse(403, ByteArray(0)) },
                ),
                scope,
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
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
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "5 initial wearables") { it.size == 5 }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(outfitFolderId)
                val _ = session.inventory.awaitState(what = "COF and outfit folder loaded") { inv ->
                    cofId in inv.loaded && outfitFolderId in inv.loaded
                }

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Failed result when AIS POST fails, got $result", result is OutfitActionResult.Failed)
                assertTrue(
                    "Old AT_LINK_FOLDER must not be deleted when replacement POST fails",
                    calls.none { it.method == "DELETE" && it.url.endsWith("/item/$oldBaseLinkId") },
                )
                val cofFolderLinks = session.inventory.value.items[cofId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(listOf(oldBaseLinkId), cofFolderLinks.map { it.id })
                assertEquals(oldOutfitId, session.inventory.value.activeBaseOutfitFolderId(cofId))
            } finally {
                session.logout()
                scope.cancel()
            }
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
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
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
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
                kotlinx.coroutines.delay(500L)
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
