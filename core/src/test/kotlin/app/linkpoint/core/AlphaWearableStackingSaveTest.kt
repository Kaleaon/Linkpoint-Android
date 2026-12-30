package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class AlphaWearableStackingSaveTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val bodyPartsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000013")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    @Test
    fun saveWearableAsCopyWithReplaceFalseStacksAlphaPreservesCofLinksAndHonorsRlvaAddOnly() = runBlocking {
        val sim = FakeSim()
        val existingAlphaItemId = UUID.fromString("aaaa3333-0000-4000-8000-000000000001")
        val existingAlphaAssetId = UUID.fromString("bbbb3333-0000-4000-8000-000000000001")
        val newAlphaItemId = UUID.fromString("aaaa3333-0000-4000-8000-000000000002")

        val existingAlpha = LLWearable.createDefault(WearableType.ALPHA, "Mesh Body Alpha")
            .withTexture(AvatarTextureSlots.UPPER_ALPHA, UUID.fromString("11111111-0000-4000-8000-000000000001"))
        val newBootAlpha = LLWearable.createDefault(WearableType.ALPHA, "Boots Alpha")
            .withTexture(AvatarTextureSlots.LOWER_ALPHA, UUID.fromString("22222222-0000-4000-8000-000000000002"))

        val clothingItems = listOf(
            mapOf(
                "item_id" to existingAlphaItemId,
                "parent_id" to clothingFolderId,
                "name" to "Mesh Body Alpha",
                "type" to 5,
                "inv_type" to 18,
                "flags" to WearableType.ALPHA.code,
                "desc" to "Existing body alpha",
                "asset_id" to existingAlphaAssetId,
                "permissions" to mapOf(
                    "base_mask" to InventoryItem.PERM_ALL.toInt(),
                    "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                ),
            ),
        )
        val cofItems = listOf(
            mapOf(
                "item_id" to UUID.fromString("cccc3333-0000-4000-8000-000000000001"),
                "parent_id" to cofId,
                "name" to "Mesh Body Alpha",
                "type" to 24,
                "inv_type" to 18,
                "flags" to WearableType.ALPHA.code,
                "asset_id" to existingAlphaItemId,
            ),
        )

        val http = buildMockHttp(
            assets = mapOf("clothing_id=$existingAlphaAssetId" to existingAlpha.serializeBytes()),
            folderItems = mapOf(
                clothingFolderId to clothingItems,
                cofId to cofItems,
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(clothingFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(
                sim,
                listOf(
                    WornWearable(WearableType.ALPHA, existingAlphaItemId, existingAlphaAssetId, "Mesh Body Alpha"),
                ),
            )
            val _ = session.wornWearables.awaitState(what = "existing alpha worn") {
                it[WearableType.ALPHA]?.map { w -> w.itemId } == listOf(existingAlphaItemId)
            }

            // RLVa @addoutfit:alpha=n must still block stacking save.
            session.rlva.enabled = true
            val lockObj = UUID.randomUUID()
            session.rlva.processCommand(lockObj, "RLV Lock", "@addoutfit:alpha=n")
            try {
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.ALPHA,
                    wearable = newBootAlpha,
                    newName = "Boots Alpha",
                    replaceExistingLayer = false,
                )
                fail("Expected @addoutfit:alpha=n to block stacked saveWearableAsCopy")
            } catch (_: IllegalStateException) {
                // Expected.
            }

            // RLVa @remoutfit:alpha=n must NOT block stacking save (replaceExistingLayer = false)
            // because no existing alpha layer is removed.
            session.rlva.processCommand(lockObj, "RLV Lock", "@clear")
            session.rlva.processCommand(lockObj, "RLV Lock", "@remoutfit:alpha=n")

            var derivedAssetId: UUID? = null
            val responder = scope.launch {
                val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                val created = parseCreateInventoryItem(createBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = newAlphaItemId,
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
                derivedAssetId = expectedAsset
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

            val saved = session.saveWearableAsCopy(
                wearableType = WearableType.ALPHA,
                wearable = newBootAlpha,
                newName = "Boots Alpha",
                replaceExistingLayer = false,
            )
            responder.join()

            assertEquals(newAlphaItemId, saved.itemId)
            assertEquals(derivedAssetId, saved.assetId)

            val wornAlphas = session.wornWearables.value[WearableType.ALPHA].orEmpty()
            assertEquals(
                "Both prior alpha and new stacked alpha must remain worn in order",
                listOf(existingAlphaItemId, newAlphaItemId),
                wornAlphas.map { it.itemId },
            )
            assertEquals(existingAlphaAssetId, wornAlphas[0].assetId)
            assertEquals(derivedAssetId, wornAlphas[1].assetId)

            val updatedInv = session.inventory.awaitState(what = "COF links preserve prior alpha and add new alpha") { inv ->
                val cofTargets = inv.items[cofId].orEmpty().mapNotNull { it.assetId }.toSet()
                existingAlphaItemId in cofTargets && newAlphaItemId in cofTargets
            }
            val cofByTarget = updatedInv.items[cofId].orEmpty().associateBy { it.assetId }
            assertTrue(existingAlphaItemId in cofByTarget)
            assertTrue(newAlphaItemId in cofByTarget)
            assertEquals("@1300", cofByTarget[existingAlphaItemId]?.description)
            assertEquals("@1301", cofByTarget[newAlphaItemId]?.description)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun saveWearableAsCopyWithReplaceFalseStillReplacesNonStackableBodyPartSlot() = runBlocking {
        val sim = FakeSim()
        val existingSkinItemId = UUID.fromString("aaaa4444-0000-4000-8000-000000000001")
        val existingSkinAssetId = UUID.fromString("bbbb4444-0000-4000-8000-000000000001")
        val copiedSkinItemId = UUID.fromString("aaaa4444-0000-4000-8000-000000000002")

        val existingSkin = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
        val newSkin = LLWearable.createDefault(WearableType.SKIN, "New Skin")

        val bodyPartItems = listOf(
            mapOf(
                "item_id" to existingSkinItemId,
                "parent_id" to bodyPartsFolderId,
                "name" to "Base Skin",
                "type" to 13,
                "inv_type" to 18,
                "flags" to WearableType.SKIN.code,
                "desc" to "Original skin",
                "asset_id" to existingSkinAssetId,
                "permissions" to mapOf(
                    "base_mask" to InventoryItem.PERM_ALL.toInt(),
                    "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                ),
            ),
        )
        val http = buildMockHttp(
            assets = mapOf("bodypart_id=$existingSkinAssetId" to existingSkin.serializeBytes()),
            folderItems = mapOf(
                bodyPartsFolderId to bodyPartItems,
                cofId to emptyList(),
            ),
        )
        val scope = liveIoTestScope()
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 100L)
        try {
            val login = buildLogin(sim)
            val secureId = UUID.fromString(login.secureSessionId)
            session.connect(login)
            val _ = session.capabilities.awaitStateValue(what = "ViewerAsset cap") { it["ViewerAsset"] }
            session.fetchInventoryFolder(bodyPartsFolderId)
            session.fetchInventoryFolder(cofId)
            sendAgentWearablesUpdate(
                sim,
                listOf(
                    WornWearable(WearableType.SKIN, existingSkinItemId, existingSkinAssetId, "Base Skin"),
                ),
            )
            val _ = session.wornWearables.awaitState(what = "existing skin worn") {
                it[WearableType.SKIN]?.map { w -> w.itemId } == listOf(existingSkinItemId)
            }

            // Non-stackable slot (SKIN) must still check @remoutfit even when replaceExistingLayer = false.
            session.rlva.enabled = true
            val lockObj = UUID.randomUUID()
            session.rlva.processCommand(lockObj, "RLV Lock", "@remoutfit:skin=n")
            try {
                val _ = session.saveWearableAsCopy(
                    wearableType = WearableType.SKIN,
                    wearable = newSkin,
                    newName = "New Skin",
                    replaceExistingLayer = false,
                )
                fail("Expected @remoutfit:skin=n to block non-stackable SKIN even with replaceExistingLayer=false")
            } catch (_: IllegalStateException) {
                // Expected.
            }

            session.rlva.processCommand(lockObj, "RLV Lock", "@clear")
            val responder = scope.launch {
                val createBody = sim.awaitPacket(Msg.CreateInventoryItem)
                val created = parseCreateInventoryItem(createBody)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = copiedSkinItemId,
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

            val saved = session.saveWearableAsCopy(
                wearableType = WearableType.SKIN,
                wearable = newSkin,
                newName = "New Skin",
                replaceExistingLayer = false,
            )
            responder.join()

            assertEquals(copiedSkinItemId, saved.itemId)
            assertEquals(
                listOf(copiedSkinItemId),
                session.wornWearables.value[WearableType.SKIN]?.map { it.itemId },
            )
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    private fun skeleton() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(bodyPartsFolderId, rootId, "Body Parts", 13, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
    )

    private fun buildLogin(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Alpha",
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

    private fun buildMockHttp(
        assets: Map<String, ByteArray>,
        folderItems: Map<UUID, List<Map<String, Any>>>,
    ): Http = object : Http {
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
        ): HttpResponse = when {
            url == "https://sim.test/seed" -> HttpResponse(
                200,
                Llsd.toXml(
                    mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/inv",
                        "ViewerAsset" to "https://sim.test/asset",
                    ),
                ).toByteArray(),
            )

            url.startsWith("https://sim.test/asset?") -> {
                val query = url.substringAfter("?")
                val bytes = assets[query]
                if (bytes != null) HttpResponse(200, bytes) else HttpResponse(404, ByteArray(0))
            }

            url == "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                val items = folderItems[folderId].orEmpty()
                HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to folderId,
                                    "categories" to emptyList<Any>(),
                                    "items" to items,
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun sendAgentWearablesUpdate(sim: FakeSim, wearables: List<WornWearable>, serial: Long = 1L) {
        val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(serial).u8(wearables.size)
        for (entry in wearables) {
            w.uuid(entry.itemId).uuid(entry.assetId).u8(entry.wearableType.code and 0xFF)
        }
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
    }
}
