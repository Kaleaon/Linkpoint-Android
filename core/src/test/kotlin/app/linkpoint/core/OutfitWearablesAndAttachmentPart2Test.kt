package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OutfitWearablesAndAttachmentPart2Test : OutfitWearablesAndAttachmentTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wearOutfitFolderFallsBackToAisV3GetItemWhenFetchInventory2Unavailable(): Unit = runBlocking {
        val shirtTargetId = UUID.fromString("10000000-0000-4000-8000-000000000201")
        val shirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000201")
        val shoesTargetId = UUID.fromString("10000000-0000-4000-8000-000000000202")
        val shoesAssetId = UUID.fromString("20000000-0000-4000-8000-000000000202")
        val shirtLinkId = UUID.fromString("30000000-0000-4000-8000-000000000201")
        val shoesLinkId = UUID.fromString("30000000-0000-4000-8000-000000000202")
        val aisGets = mutableListOf<String>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = when (folderId) {
                        casualOutfitId -> listOf(
                            mapOf(
                                "item_id" to shirtLinkId,
                                "parent_id" to casualOutfitId,
                                "name" to "Linen Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to 0,
                                "asset_id" to shirtTargetId,
                            ),
                            mapOf(
                                "item_id" to shoesLinkId,
                                "parent_id" to casualOutfitId,
                                "name" to "Leather Boots",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to 0,
                                "asset_id" to shoesTargetId,
                            ),
                        )

                        else -> emptyList()
                    }
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to UUID(0, 1),
                                "version" to 1,
                                "descendents" to items.size,
                                "categories" to emptyList<Any>(),
                                "items" to items,
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                method == "GET" && url == "https://sim.test/ais/item/$shirtTargetId" -> {
                    aisGets += url
                    val xml = Llsd.toXml(
                        mapOf(
                            "item_id" to shirtTargetId,
                            "parent_id" to clothingFolderId,
                            "name" to "Linen Shirt",
                            "type" to 5,
                            "inv_type" to 18,
                            "flags" to WearableType.SHIRT.code,
                            "asset_id" to shirtAssetId,
                        ),
                    )
                    HttpResponse(200, xml.toByteArray())
                }

                method == "GET" && url == "https://sim.test/ais/item/$shoesTargetId" -> {
                    aisGets += url
                    val json = """
                        {
                          "item_id": "$shoesTargetId",
                          "parent_id": "$clothingFolderId",
                          "name": "Leather Boots",
                          "type": 5,
                          "inv_type": 18,
                          "flags": ${WearableType.SHOES.code},
                          "asset_id": "$shoesAssetId"
                        }
                    """.trimIndent()
                    HttpResponse(200, json.toByteArray())
                }

                method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                    val parsed = body?.let { runCatching { Llsd.parseXml(it) as? Map<*, *> }.getOrNull() }
                    val count = ((parsed?.get("links") as? List<*>)?.size ?: 1).coerceAtLeast(1)
                    val linksJson = (1..count).joinToString(",") { """{"item_id":"${UUID.randomUUID()}"}""" }
                    HttpResponse(200, """{"_embedded":{"links":[$linksJson]}}""".toByteArray())
                }

                method == "PATCH" && url.startsWith("https://sim.test/ais/item/") -> {
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { "InventoryAPIv3" in it }

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "SHAPE worn") { WearableType.SHAPE in it }

                assertTrue(session.wearOutfitFolder(casualOutfitId, replace = true))

                assertEquals(
                    setOf("https://sim.test/ais/item/$shirtTargetId", "https://sim.test/ais/item/$shoesTargetId"),
                    aisGets.toSet(),
                )
                val worn = session.wornWearables.value
                assertEquals(shapeTargetId, worn[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertEquals(shapeAssetId, worn[WearableType.SHAPE]?.singleOrNull()?.assetId)
                assertEquals(shirtTargetId, worn[WearableType.SHIRT]?.singleOrNull()?.itemId)
                assertEquals(shirtAssetId, worn[WearableType.SHIRT]?.singleOrNull()?.assetId)
                assertEquals(shoesTargetId, worn[WearableType.SHOES]?.singleOrNull()?.itemId)
                assertEquals(shoesAssetId, worn[WearableType.SHOES]?.singleOrNull()?.assetId)
                assertFalse(
                    "Parent folder of AIS-fetched link targets must not be marked loaded",
                    clothingFolderId in session.inventory.value.loaded,
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun brokenZeroFlagLinksNeverOverwriteWornShape(): Unit = runBlocking {
        val deletedTargetId = UUID.fromString("10000000-0000-4000-8000-000000000399")
        val brokenLinkId = UUID.fromString("30000000-0000-4000-8000-000000000399")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = if (folderId == casualOutfitId) {
                        listOf(
                            mapOf(
                                "item_id" to brokenLinkId,
                                "parent_id" to casualOutfitId,
                                "name" to "Deleted Wearable Link",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to 0,
                                "asset_id" to deletedTargetId,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                    val resp = mapOf(
                        "folders" to listOf(
                            mapOf(
                                "folder_id" to folderId,
                                "owner_id" to UUID(0, 1),
                                "version" to 1,
                                "descendents" to items.size,
                                "categories" to emptyList<Any>(),
                                "items" to items,
                            ),
                        ),
                    )
                    HttpResponse(200, Llsd.toXml(resp).toByteArray())
                }

                "https://sim.test/fetch_items" -> HttpResponse(200, Llsd.toXml(mapOf("items" to emptyList<Any>())).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitState(what = "FetchInventory2 cap") { "FetchInventory2" in it }

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "SHAPE worn") { WearableType.SHAPE in it }

                assertFalse(session.wearOutfitFolder(casualOutfitId, replace = true))

                val brokenLink = session.inventory.value.items[casualOutfitId]!!.single()
                assertNull(
                    "Unresolved AT_LINK with flags == 0 must not guess SHAPE when not worn",
                    session.resolveWearableSlot(brokenLink, session.inventory.value),
                )

                val reqBeforeItem = sim.packets.count { it.first == Msg.AgentWearablesRequest }
                session.wearItem(brokenLink)
                val _ = sim.awaitState(what = "AgentWearablesRequest for brokenLink") { f ->
                    f.packets.count { it.first == Msg.AgentWearablesRequest }.takeIf { it > reqBeforeItem }
                }

                val reqBeforeFolder = sim.packets.count { it.first == Msg.AgentWearablesRequest }
                val _ = session.wearFolderOutfitItemsResult(casualOutfitId)
                val _ = sim.awaitState(what = "AgentWearablesRequest for brokenFolder") { f ->
                    f.packets.count { it.first == Msg.AgentWearablesRequest }.takeIf { it > reqBeforeFolder }
                }

                // Active SHAPE must remain intact with its real itemId and assetId (never NULL_UUID).
                val activeShape = session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()
                assertNotNull(activeShape)
                assertEquals(shapeTargetId, activeShape!!.itemId)
                assertEquals(shapeAssetId, activeShape.assetId)

                // Even an unresolved AT_LINK with a non-zero body-part flag (SKIN) must not overwrite an active body part with NULL_UUID.
                val brokenSkinLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = casualOutfitId,
                    name = "Broken Skin Link",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SKIN.code,
                )
                val reqBeforeSkin = sim.packets.count { it.first == Msg.AgentWearablesRequest }
                session.wearItem(brokenSkinLink)
                val _ = sim.awaitState(what = "AgentWearablesRequest for brokenSkinLink") { f ->
                    f.packets.count { it.first == Msg.AgentWearablesRequest }.takeIf { it > reqBeforeSkin }
                }
                assertNull(session.wornWearables.value[WearableType.SKIN])
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplaceRejectsNonWearableFolderWithoutStrippingClothingOrAttachments(): Unit = runBlocking {
        val nonWearableFolderId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val notecardId = UUID.fromString("10000000-0000-4000-8000-000000000501")
        val landmarkId = UUID.fromString("10000000-0000-4000-8000-000000000502")
        val shirtId = UUID.fromString("10000000-0000-4000-8000-000000000503")
        val shirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000503")
        val cofShirtLinkId = UUID.fromString("30000000-0000-4000-8000-000000000503")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                        cofId -> listOf(
                            mapOf(
                                "item_id" to cofShapeLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shape",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to 0,
                                "asset_id" to shapeTargetId,
                            ),
                            mapOf(
                                "item_id" to cofShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Cotton Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "asset_id" to shirtId,
                            ),
                            mapOf(
                                "item_id" to cofOldHudLinkId,
                                "parent_id" to cofId,
                                "name" to "Old AO HUD",
                                "type" to 24,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to oldHudTargetId,
                            ),
                        )

                        nonWearableFolderId -> listOf(
                            mapOf(
                                "item_id" to notecardId,
                                "parent_id" to nonWearableFolderId,
                                "name" to "Readme Notecard",
                                "type" to 7,
                                "inv_type" to 7,
                                "flags" to 0,
                                "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000501"),
                            ),
                            mapOf(
                                "item_id" to landmarkId,
                                "parent_id" to nonWearableFolderId,
                                "name" to "Store Landmark",
                                "type" to 3,
                                "inv_type" to 3,
                                "flags" to 0,
                                "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000502"),
                            ),
                        )

                        else -> emptyList()
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to folderId,
                                        "owner_id" to UUID(0, 1),
                                        "version" to 1,
                                        "descendents" to items.size,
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

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() + InventoryFolder(nonWearableFolderId, myOutfitsId, "Notes Only", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(cofId)

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code),
                            Triple(shirtId, shirtAssetId, WearableType.SHIRT.code),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitStateValue(what = "worn shirt") { it[WearableType.SHIRT] }

                val result = session.wearOutfitFolderResult(nonWearableFolderId, replace = true)
                assertTrue("Non-wearable folder must return Failed, got $result", result is OutfitActionResult.Failed)
                assertEquals(shirtId, session.wornWearables.value[WearableType.SHIRT]?.singleOrNull()?.itemId)
                assertEquals(shapeTargetId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertTrue("Must not send AgentIsNowWearing on failed replace", sim.packets.none { it.first == Msg.AgentIsNowWearing })
                assertTrue("Must not detach attachments on failed replace", sim.packets.none { it.first == Msg.DetachAttachmentIntoInv })
                assertTrue("Must not remove COF links on failed replace", sim.packets.none { it.first == Msg.RemoveInventoryItem })
                assertEquals(3, session.inventory.value.items[cofId].orEmpty().size)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplaceWithOnlyBrokenLinksPreservesWornClothingAndAttachments(): Unit = runBlocking {
        val brokenLinkId = UUID.fromString("30000000-0000-4000-8000-000000000511")
        val missingTargetId = UUID.fromString("10000000-0000-4000-8000-000000000511")
        val shirtId = UUID.fromString("10000000-0000-4000-8000-000000000512")
        val shirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000512")
        val cofShirtLinkId = UUID.fromString("30000000-0000-4000-8000-000000000512")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = when (folderId) {
                        cofId -> listOf(
                            mapOf(
                                "item_id" to cofShapeLinkId,
                                "parent_id" to cofId,
                                "name" to "Classic Shape",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to 0,
                                "asset_id" to shapeTargetId,
                            ),
                            mapOf(
                                "item_id" to cofShirtLinkId,
                                "parent_id" to cofId,
                                "name" to "Existing Shirt",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "asset_id" to shirtId,
                            ),
                            mapOf(
                                "item_id" to cofOldHudLinkId,
                                "parent_id" to cofId,
                                "name" to "Existing HUD",
                                "type" to 24,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to oldHudTargetId,
                            ),
                        )

                        casualOutfitId -> listOf(
                            mapOf(
                                "item_id" to brokenLinkId,
                                "parent_id" to casualOutfitId,
                                "name" to "Broken Jacket Link",
                                "type" to 24,
                                "inv_type" to 18,
                                "flags" to WearableType.JACKET.code,
                                "asset_id" to missingTargetId,
                            ),
                        )

                        else -> emptyList()
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to folderId,
                                        "owner_id" to UUID(0, 1),
                                        "version" to 1,
                                        "descendents" to items.size,
                                        "categories" to emptyList<Any>(),
                                        "items" to items,
                                    ),
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                "https://sim.test/fetch_items" -> HttpResponse(200, Llsd.toXml(mapOf("items" to emptyList<Any>())).toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }
                session.fetchInventoryFolder(cofId)

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(
                            Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code),
                            Triple(shirtId, shirtAssetId, WearableType.SHIRT.code),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitStateValue(what = "worn shirt") { it[WearableType.SHIRT] }

                val reqBefore = sim.packets.count { it.first == Msg.AgentWearablesRequest }
                val result = session.wearOutfitFolderResult(casualOutfitId, replace = true)
                assertTrue("Broken-link-only folder must return Failed, got $result", result is OutfitActionResult.Failed)
                val _ = sim.awaitState(what = "AgentWearablesRequest after broken link replace") { f ->
                    f.packets.count { it.first == Msg.AgentWearablesRequest }.takeIf { it > reqBefore }
                }
                assertEquals(shirtId, session.wornWearables.value[WearableType.SHIRT]?.singleOrNull()?.itemId)
                assertEquals(shapeTargetId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertTrue("Broken-link replace must not send AgentIsNowWearing", sim.packets.none { it.first == Msg.AgentIsNowWearing })
                assertTrue("Broken-link replace must not detach COF attachments", sim.packets.none { it.first == Msg.DetachAttachmentIntoInv })
                assertTrue("Broken-link replace must not delete COF links", sim.packets.none { it.first == Msg.RemoveInventoryItem })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplaceDetachesLiveNonCofAttachmentsFromTrackedIdsBodyAndHud(): Unit = runBlocking {
        val trackedExtraAttachmentId = UUID.fromString("10000000-0000-4000-8000-000000000521")
        val liveBodyAttachmentId = UUID.fromString("10000000-0000-4000-8000-000000000522")
        val liveHudAttachmentId = UUID.fromString("10000000-0000-4000-8000-000000000523")

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(testHttp(sim), scope)
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(cofId)

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") { it[WearableType.SHAPE] }

                // 1) Non-COF attachment tracked via attachedItemIds (e.g. attached directly without COF entry)
                val trackedItem = InventoryItem(
                    id = trackedExtraAttachmentId,
                    parentId = rootId,
                    name = "Loose Bracelet",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.fromString("20000000-0000-4000-8000-000000000521"),
                )
                assertTrue(session.attachInventoryItem(trackedItem, attachmentPt = 0, add = true))

                // 2) Live scene body attachment + HUD attachment + incoming carried-over attachment outside COF
                val selfLocalId = 7001L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 7002L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1, // Chest (body attachment)
                        attachItemId = liveBodyAttachmentId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 7003L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 35, // HUD Center
                        attachItemId = liveHudAttachmentId,
                    ),
                )
                // Also attach the incoming ring in the live scene; it must NOT be detached on replace.
                session.scene.putForTest(
                    SimObject(
                        localId = 7004L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 6, // Right Hand
                        attachItemId = newRingTargetId,
                    ),
                )

                val result = session.wearOutfitFolderResult(casualOutfitId, replace = true)
                assertTrue("Valid outfit replace must succeed, got $result", result is OutfitActionResult.Success)

                val expectedDetached = setOf(
                    oldHudTargetId,
                    trackedExtraAttachmentId,
                    liveBodyAttachmentId,
                    liveHudAttachmentId,
                )
                val detachedIds = sim.awaitState(what = "all expected attachments detached") { f ->
                    f.packets
                        .filter { it.first == Msg.DetachAttachmentIntoInv }
                        .map { WireReader(it.second).also { r -> r.uuid() }.uuid() }
                        .takeIf { it.toSet().containsAll(expectedDetached) }
                }
                assertEquals(expectedDetached, detachedIds.toSet())
                assertEquals("Each detached attachment must be sent once", expectedDetached.size, detachedIds.size)
                assertFalse("Incoming outfit attachment must not be detached", newRingTargetId in detachedIds)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultGuardsUnsyncedWearablesButStillAllowsAttachmentOnlyFolders(): Unit = runBlocking {
        val unpackWearableFolderId = UUID.fromString("00000000-0000-4000-8000-000000000531")
        val unpackAttachFolderId = UUID.fromString("00000000-0000-4000-8000-000000000532")
        val shirtId = UUID.fromString("10000000-0000-4000-8000-000000000531")
        val shirtAssetId = UUID.fromString("20000000-0000-4000-8000-000000000531")
        val hatId = UUID.fromString("10000000-0000-4000-8000-000000000532")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                        unpackWearableFolderId -> listOf(
                            mapOf(
                                "item_id" to shirtId,
                                "parent_id" to unpackWearableFolderId,
                                "name" to "Unpacked Shirt",
                                "type" to 5,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "asset_id" to shirtAssetId,
                            ),
                        )

                        unpackAttachFolderId -> listOf(
                            mapOf(
                                "item_id" to hatId,
                                "parent_id" to unpackAttachFolderId,
                                "name" to "Unpacked Mesh Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000532"),
                            ),
                        )

                        else -> emptyList()
                    }
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to folderId,
                                        "owner_id" to UUID(0, 1),
                                        "version" to 1,
                                        "descendents" to items.size,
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

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(unpackWearableFolderId, rootId, "Unpacked Shirt Box", -1, 1) +
                    InventoryFolder(unpackAttachFolderId, rootId, "Unpacked Hat Box", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                // Wait for initial login AgentWearablesRequest, but do NOT inject AgentWearablesUpdate.
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)
                session.fetchInventoryFolder(unpackWearableFolderId)
                session.fetchInventoryFolder(unpackAttachFolderId)

                val reqCountBefore = sim.packets.count { it.first == Msg.AgentWearablesRequest }
                val linkCountBefore = sim.packets.count { it.first == Msg.LinkInventoryItem }
                val wearableRes = session.wearFolderOutfitItemsResult(unpackWearableFolderId)
                assertTrue("Unsynced wearable folder must fail before sync, got $wearableRes", wearableRes is OutfitActionResult.Failed)
                val _ = sim.awaitState(what = "AgentWearablesRequest after unsynced folder") { f ->
                    f.packets.count { it.first == Msg.AgentWearablesRequest }.takeIf { it > reqCountBefore }
                }
                val _ = notices.awaitStateValue(what = "error notice for unsynced wearables") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull()
                }
                assertTrue("_wornWearables must remain untouched before sync", session.wornWearables.value.isEmpty())
                assertTrue("Must not send AgentIsNowWearing before sync", sim.packets.none { it.first == Msg.AgentIsNowWearing })
                assertEquals(
                    "Must not enqueue COF links for skipped unsynced wearables",
                    linkCountBefore,
                    sim.packets.count { it.first == Msg.LinkInventoryItem },
                )

                // Attachment-only folder must still work before wearable sync completes.
                val attachRes = session.wearFolderOutfitItemsResult(unpackAttachFolderId)
                assertTrue("Expected Success wearing attachment-only folder, got $attachRes", attachRes is OutfitActionResult.Success)
                assertEquals(1, (attachRes as OutfitActionResult.Success).itemCount)
                val _ = sim.awaitPacket(Msg.RezMultipleAttachmentsFromInv)
                assertTrue(hatId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun attachmentOnlyOutfitReplaceBeforeWearablesSyncFailsRequestsWearablesAndPreservesShapeLink(): Unit = runBlocking {
        val attachmentOnlyFolderId = UUID.fromString("00000000-0000-4000-8000-000000000621")
        val meshHudId = UUID.fromString("10000000-0000-4000-8000-000000000621")
        val meshHudAssetId = UUID.fromString("20000000-0000-4000-8000-000000000621")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    val folderReqs = req["folders"] as List<*>
                    val responseFolders = folderReqs.map { entry ->
                        val folderId = (entry as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofShapeLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Classic Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to shapeTargetId,
                                ),
                            )

                            attachmentOnlyFolderId -> listOf(
                                mapOf(
                                    "item_id" to meshHudId,
                                    "parent_id" to attachmentOnlyFolderId,
                                    "name" to "Mesh HUD",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to meshHudAssetId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(attachmentOnlyFolderId, myOutfitsId, "Attachment Only Outfit", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(cofId)

                val result = session.wearOutfitFolderResult(attachmentOnlyFolderId, replace = true)
                assertTrue("Attachment-only replace before AgentWearablesUpdate must fail, got $result", result is OutfitActionResult.Failed)
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)
                assertTrue(
                    "Must not send RemoveInventoryItem for COF SHAPE link before wearable sync",
                    sim.packets.none { it.first == Msg.RemoveInventoryItem },
                )
                assertTrue(
                    "COF SHAPE link must remain in local inventory",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofShapeLinkId },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun attachmentOnlyOutfitReplaceAfterWearablesSyncPreservesUnloadedZeroFlagShapeLink(): Unit = runBlocking {
        val attachmentOnlyFolderId = UUID.fromString("00000000-0000-4000-8000-000000000622")
        val meshHudId = UUID.fromString("10000000-0000-4000-8000-000000000622")
        val meshHudAssetId = UUID.fromString("20000000-0000-4000-8000-000000000622")
        val staleShirtLinkId = UUID.fromString("30000000-0000-4000-8000-000000000622")
        val staleShirtTargetId = UUID.fromString("10000000-0000-4000-8000-000000000623")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    val folderReqs = req["folders"] as List<*>
                    val responseFolders = folderReqs.map { entry ->
                        val folderId = (entry as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofShapeLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Classic Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to shapeTargetId,
                                ),
                                mapOf(
                                    "item_id" to staleShirtLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Old Zero-Flag Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to staleShirtTargetId,
                                ),
                            )

                            attachmentOnlyFolderId -> listOf(
                                mapOf(
                                    "item_id" to meshHudId,
                                    "parent_id" to attachmentOnlyFolderId,
                                    "name" to "Mesh HUD",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to meshHudAssetId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(attachmentOnlyFolderId, myOutfitsId, "Attachment Only Outfit", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(cofId)

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") { it[WearableType.SHAPE] }

                val result = session.wearOutfitFolderResult(attachmentOnlyFolderId, replace = true)
                assertTrue("Attachment-only replace after sync must succeed, got $result", result.isSuccess)
                val removedIds = sim.awaitState(what = "RemoveInventoryItem for stale zero-flag shirt") { f ->
                    val ids = f.packets
                        .filter { it.first == Msg.RemoveInventoryItem }
                        .flatMap { decodeRemoveInventoryItem(it.second) }
                        .toSet()
                    ids.takeIf { staleShirtLinkId in it }
                }
                assertTrue("Stale zero-flag shirt COF link must be removed", staleShirtLinkId in removedIds)
                assertFalse("Unloaded zero-flag SHAPE COF link must be preserved", cofShapeLinkId in removedIds)
                assertTrue(
                    "SHAPE COF link must remain in local inventory",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofShapeLinkId },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplaceRetriesCofSeparatelyWhenCombinedFetchFails(): Unit = runBlocking {
        val staleShirtLinkId = UUID.fromString("30000000-0000-4000-8000-000000000624")
        val staleShirtTargetId = UUID.fromString("10000000-0000-4000-8000-000000000624")
        val newJacketId = UUID.fromString("10000000-0000-4000-8000-000000000625")
        val newJacketAssetId = UUID.fromString("20000000-0000-4000-8000-000000000625")
        val fetchRequests = java.util.concurrent.CopyOnWriteArrayList<List<UUID>>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    val requestedIds = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    fetchRequests += requestedIds
                    if (requestedIds.size > 1) {
                        HttpResponse(500, "combined fetch failed".toByteArray())
                    } else {
                        val folderId = requestedIds.single()
                        val items = when (folderId) {
                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofShapeLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Classic Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to shapeTargetId,
                                ),
                                mapOf(
                                    "item_id" to staleShirtLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Stale Shirt",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SHIRT.code,
                                    "asset_id" to staleShirtTargetId,
                                ),
                            )

                            casualOutfitId -> listOf(
                                mapOf(
                                    "item_id" to newJacketId,
                                    "parent_id" to casualOutfitId,
                                    "name" to "New Jacket",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.JACKET.code,
                                    "asset_id" to newJacketAssetId,
                                ),
                            )

                            else -> emptyList()
                        }
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to folderId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to items.size,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                ),
                            ).toByteArray(),
                        )
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                val _ = session.wornWearables.awaitStateValue(what = "worn shape") { it[WearableType.SHAPE] }

                // Both casualOutfitId and cofId are unloaded initially.
                assertFalse(casualOutfitId in session.inventory.value.loaded)
                assertFalse(cofId in session.inventory.value.loaded)

                val result = session.wearOutfitFolderResult(casualOutfitId, replace = true)
                assertTrue("Outfit replace must succeed after separate fallback fetches, got $result", result.isSuccess)
                assertTrue("Combined fetch must be attempted first", fetchRequests.any { it == listOf(casualOutfitId, cofId) })
                assertTrue("Outfit folder must be retried separately", fetchRequests.any { it == listOf(casualOutfitId) })
                assertTrue("COF must be retried separately", fetchRequests.any { it == listOf(cofId) })
                assertTrue("COF must be loaded after fallback", cofId in session.inventory.value.loaded)

                val removedIds = sim.awaitState(what = "RemoveInventoryItem for stale shirt after fallback COF load") { f ->
                    val ids = f.packets
                        .filter { it.first == Msg.RemoveInventoryItem }
                        .flatMap { decodeRemoveInventoryItem(it.second) }
                        .toSet()
                    ids.takeIf { staleShirtLinkId in it }
                }
                assertTrue("Stale shirt link must be removed once COF loads via fallback", staleShirtLinkId in removedIds)
                assertFalse("SHAPE link must be preserved", cofShapeLinkId in removedIds)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderReplaceSkipsDestructiveRemovalAndReportsErrorWhenCofRetryFails(): Unit = runBlocking {
        val newJacketId = UUID.fromString("10000000-0000-4000-8000-000000000626")
        val newJacketAssetId = UUID.fromString("20000000-0000-4000-8000-000000000626")
        val existingAttachmentId = UUID.fromString("10000000-0000-4000-8000-000000000627")
        val existingGestureId = UUID.fromString("10000000-0000-4000-8000-000000000628")
        val existingGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000628")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    val requestedIds = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    if (cofId in requestedIds) {
                        HttpResponse(500, "COF unavailable".toByteArray())
                    } else {
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to casualOutfitId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to 1,
                                            "categories" to emptyList<Any>(),
                                            "items" to listOf(
                                                mapOf(
                                                    "item_id" to newJacketId,
                                                    "parent_id" to casualOutfitId,
                                                    "name" to "New Jacket",
                                                    "type" to 5,
                                                    "inv_type" to 18,
                                                    "flags" to WearableType.JACKET.code,
                                                    "asset_id" to newJacketAssetId,
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ).toByteArray(),
                        )
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(
                    buildLogin(sim).copy(
                        activeGestures = listOf(existingGestureId to existingGestureAssetId),
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code),
                            Triple(tattooTargetId, tattooAssetId, WearableType.TATTOO.code),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "initial worn shape and tattoo") { worn ->
                    WearableType.SHAPE in worn && WearableType.TATTOO in worn
                }
                val _ = session.activeGestures.awaitState(what = "initial active gesture") { list ->
                    list.any { it.itemId == existingGestureId }
                }
                val selfLocalId = 7626L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 7627L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = existingAttachmentId,
                    ),
                )

                val wearablesBefore = session.wornWearables.value
                val gesturesBefore = session.activeGestures.value.map { it.itemId }
                val packetsBefore = sim.packets.size

                val result = session.wearOutfitFolderResult(casualOutfitId, replace = true)
                assertTrue("Expected Failed result when COF retry fails, got $result", result is OutfitActionResult.Failed)
                assertTrue(result.noticeAlreadyEmitted)
                val err = notices.awaitStateValue(what = "COF load sync error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE)
                    }
                }
                assertTrue(err.text.contains("Current Outfit Folder"))
                assertEquals("Worn wearables must remain unchanged when COF retry fails", wearablesBefore, session.wornWearables.value)
                assertEquals("Active gestures must remain unchanged when COF retry fails", gesturesBefore, session.activeGestures.value.map { it.itemId })
                assertEquals(
                    "Live scene attachments must remain unchanged when COF retry fails",
                    listOf(existingAttachmentId),
                    session.scene.bodyAttachmentsOf(selfLocalId).mapNotNull { it.attachItemId },
                )
                val newPackets = sim.packets.drop(packetsBefore)
                assertTrue(
                    "Must skip destructive link removal when COF fails to load",
                    newPackets.none { it.first == Msg.RemoveInventoryItem },
                )
                assertTrue(
                    "Must not send AgentSetAppearance when COF fails to load",
                    newPackets.none { it.first == Msg.AgentSetAppearance },
                )
                assertTrue(
                    "Must not send AgentIsNowWearing when COF fails to load",
                    newPackets.none { it.first == Msg.AgentIsNowWearing },
                )
                assertTrue(
                    "Must not send ObjectDetach when COF fails to load",
                    newPackets.none { it.first == Msg.ObjectDetach },
                )
                assertTrue(
                    "Must not send RezMultipleAttachmentsFromInv when COF fails to load",
                    newPackets.none { it.first == Msg.RezMultipleAttachmentsFromInv },
                )
                assertTrue(
                    "Must not send ActivateGestures when COF fails to load",
                    newPackets.none { it.first == Msg.ActivateGestures },
                )
                assertTrue(
                    "Must not send DeactivateGestures when COF fails to load",
                    newPackets.none { it.first == Msg.DeactivateGestures },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultLoadsNestedSubfoldersLinksAndSyncsGesturesToCof(): Unit = runBlocking {
        val nestedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        val clothesSubId = UUID.fromString("00000000-0000-4000-8000-000000000602")
        val gesturesSubId = UUID.fromString("00000000-0000-4000-8000-000000000603")
        val sharedAccFolderId = UUID.fromString("00000000-0000-4000-8000-000000000604")

        val jacketId = UUID.fromString("10000000-0000-4000-8000-000000000601")
        val jacketAssetId = UUID.fromString("20000000-0000-4000-8000-000000000601")
        val braceletId = UUID.fromString("10000000-0000-4000-8000-000000000602")
        val braceletAssetId = UUID.fromString("20000000-0000-4000-8000-000000000602")
        val waveGestureId = UUID.fromString("10000000-0000-4000-8000-000000000603")
        val waveGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000603")
        val sharedLinkId = UUID.fromString("30000000-0000-4000-8000-000000000604")
        val cycleLinkId = UUID.fromString("30000000-0000-4000-8000-000000000605")

        val gestureAssetPayload = "2\n0\n0\n/wave\nWaves hello!\n1\n2\nHello everyone!\n0\n".toByteArray(Charsets.UTF_8)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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

                url == "https://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val (cats, items) = when (fid) {
                            nestedOutfitId -> listOf(
                                mapOf("folder_id" to clothesSubId, "parent_id" to nestedOutfitId, "name" to "Clothes", "type_default" to -1, "version" to 1),
                                mapOf("folder_id" to gesturesSubId, "parent_id" to nestedOutfitId, "name" to "Gestures", "type_default" to -1, "version" to 1),
                            ) to listOf(
                                mapOf(
                                    "item_id" to sharedLinkId,
                                    "parent_id" to nestedOutfitId,
                                    "name" to "Shared Accessories Link",
                                    "type" to 25,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "asset_id" to sharedAccFolderId,
                                ),
                            )

                            clothesSubId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to jacketId,
                                    "parent_id" to clothesSubId,
                                    "name" to "Leather Jacket",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.JACKET.code,
                                    "asset_id" to jacketAssetId,
                                ),
                            )

                            gesturesSubId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to waveGestureId,
                                    "parent_id" to gesturesSubId,
                                    "name" to "Outfit Wave",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to waveGestureAssetId,
                                ),
                            )

                            sharedAccFolderId -> emptyList<Map<String, Any>>() to listOf(
                                mapOf(
                                    "item_id" to braceletId,
                                    "parent_id" to sharedAccFolderId,
                                    "name" to "Silver Bracelet",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to braceletAssetId,
                                ),
                                mapOf(
                                    "item_id" to cycleLinkId,
                                    "parent_id" to sharedAccFolderId,
                                    "name" to "Back To Outfit Cycle",
                                    "type" to 25,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "asset_id" to nestedOutfitId,
                                ),
                            )

                            else -> emptyList<Map<String, Any>>() to emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to cats.size + items.size,
                            "categories" to cats,
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                url.startsWith("https://sim.test/asset") && "gesture_id=$waveGestureAssetId" in url ->
                    HttpResponse(200, gestureAssetPayload)

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(nestedOutfitId, myOutfitsId, "Marketplace Box", -1, 1) +
                    InventoryFolder(sharedAccFolderId, rootId, "Shared Accessories", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                syncEmptyInitialWearables(sim, session)

                val result = session.wearOutfitFolderResult(nestedOutfitId, replace = true)
                assertTrue("Nested outfit wear must succeed, got $result", result is OutfitActionResult.Success)
                assertEquals(3, (result as OutfitActionResult.Success).itemCount)

                // Wearable and attachment equipped
                assertTrue(session.wornWearables.value[WearableType.JACKET]?.any { it.itemId == jacketId } == true)
                assertTrue(braceletId in session.wornAttachmentIds.value)

                // Batched ActivateGestures packet sent with waveGestureId -> waveGestureAssetId
                val activatePayload = sim.awaitPacket(Msg.ActivateGestures)
                val ar = WireReader(activatePayload)
                ar.uuid() // agentId
                ar.uuid() // sessionId
                ar.u32() // flags
                val count = ar.u8()
                assertEquals(1, count)
                assertEquals(waveGestureId, ar.uuid())
                assertEquals(waveGestureAssetId, ar.uuid())

                // Active gesture recorded and asset loaded asynchronously
                val loadedGesture = session.activeGestures.awaitStateValue(what = "loaded wave gesture") { list ->
                    list.firstOrNull { it.itemId == waveGestureId && it.loaded }
                }
                assertEquals("/wave", loadedGesture.trigger)

                // COF received an AT_LINK (assetType=24, invType=20) targeting waveGestureId
                val gestureCofLink = sim.awaitState(what = "COF gesture link packet") { f ->
                    f.packets
                        .filter { it.first == Msg.LinkInventoryItem }
                        .mapNotNull { (_, payload) ->
                            val r = WireReader(payload)
                            r.uuid() // agentId
                            r.uuid() // sessionId
                            r.u32() // callbackId
                            val folder = r.uuid()
                            r.uuid() // transactionId
                            val target = r.uuid()
                            val aType = r.s8()
                            val invType = r.s8()
                            if (folder == cofId && target == waveGestureId) Triple(target, aType, invType) else null
                        }
                        .firstOrNull()
                }
                assertEquals(ViewerSession.AT_LINK, gestureCofLink.second)
                assertEquals(20, gestureCofLink.third)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultReplaceDeactivatesStaleCofGesturesPreservingCarriedOverAndNonCof(): Unit = runBlocking {
        val nextOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000611")
        val staleGestureId = UUID.fromString("10000000-0000-4000-8000-000000000611")
        val staleGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000611")
        val carriedGestureId = UUID.fromString("10000000-0000-4000-8000-000000000612")
        val carriedGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000612")
        val newGestureId = UUID.fromString("10000000-0000-4000-8000-000000000613")
        val newGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000613")
        val personalGestureId = UUID.fromString("10000000-0000-4000-8000-000000000614")
        val personalGestureAssetId = UUID.fromString("20000000-0000-4000-8000-000000000614")

        val cofStaleGestureLinkId = UUID.fromString("30000000-0000-4000-8000-000000000611")
        val cofCarriedGestureLinkId = UUID.fromString("30000000-0000-4000-8000-000000000612")
        val outfitCarriedLinkId = UUID.fromString("30000000-0000-4000-8000-000000000613")
        val outfitNewLinkId = UUID.fromString("30000000-0000-4000-8000-000000000614")
        val gesturesLibraryId = UUID.fromString("00000000-0000-4000-8000-000000000615")

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                    val requestedFolders = (req["folders"] as List<*>).map { (it as Map<*, *>)["folder_id"] as UUID }
                    val folderResponses = requestedFolders.map { fid ->
                        val items = when (fid) {
                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofStaleGestureLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Old Outfit Dance",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to staleGestureId,
                                ),
                                mapOf(
                                    "item_id" to cofCarriedGestureLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Carried Bow",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to carriedGestureId,
                                ),
                            )

                            gesturesLibraryId -> listOf(
                                mapOf(
                                    "item_id" to staleGestureId,
                                    "parent_id" to gesturesLibraryId,
                                    "name" to "Old Outfit Dance",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to staleGestureAssetId,
                                ),
                                mapOf(
                                    "item_id" to carriedGestureId,
                                    "parent_id" to gesturesLibraryId,
                                    "name" to "Carried Bow",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to carriedGestureAssetId,
                                ),
                                mapOf(
                                    "item_id" to newGestureId,
                                    "parent_id" to gesturesLibraryId,
                                    "name" to "New Cheer",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to newGestureAssetId,
                                ),
                                mapOf(
                                    "item_id" to personalGestureId,
                                    "parent_id" to gesturesLibraryId,
                                    "name" to "Personal Laugh",
                                    "type" to 21,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to personalGestureAssetId,
                                ),
                            )

                            nextOutfitId -> listOf(
                                mapOf(
                                    "item_id" to outfitCarriedLinkId,
                                    "parent_id" to nextOutfitId,
                                    "name" to "Carried Bow",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to carriedGestureId,
                                ),
                                mapOf(
                                    "item_id" to outfitNewLinkId,
                                    "parent_id" to nextOutfitId,
                                    "name" to "New Cheer",
                                    "type" to 24,
                                    "inv_type" to 20,
                                    "flags" to 0,
                                    "asset_id" to newGestureId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Any>(),
                            "items" to items,
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to folderResponses)).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(nextOutfitId, myOutfitsId, "Gesture Outfit", -1, 1) +
                    InventoryFolder(gesturesLibraryId, rootId, "Gestures", 21, 1)
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        activeGestures = listOf(
                            staleGestureId to staleGestureAssetId,
                            carriedGestureId to carriedGestureAssetId,
                            personalGestureId to personalGestureAssetId,
                        ),
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                syncEmptyInitialWearables(sim, session)
                session.fetchInventoryFolder(gesturesLibraryId)

                val result = session.wearOutfitFolderResult(nextOutfitId, replace = true)
                assertTrue("Gesture-only outfit replacement must succeed, got $result", result is OutfitActionResult.Success)

                // Stale COF gesture and unlinked active gesture are both deactivated via DeactivateGestures; carried-over stays untouched
                val deactivatePayload = sim.awaitPacket(Msg.DeactivateGestures)
                val dr = WireReader(deactivatePayload)
                dr.uuid() // agentId
                dr.uuid() // sessionId
                dr.u32() // flags
                val deactivatedCount = dr.u8()
                assertEquals(2, deactivatedCount)
                val deactivatedIds = (0 until deactivatedCount).map {
                    val id = dr.uuid()
                    dr.u32() // gestureFlags
                    id
                }.toSet()
                assertEquals(setOf(staleGestureId, personalGestureId), deactivatedIds)

                // Active gestures state updated properly
                val activeIds = session.activeGestures.value.map { it.itemId }.toSet()
                assertFalse("Stale COF gesture must be removed", staleGestureId in activeIds)
                assertFalse("Unlinked active gesture must be deactivated on outfit replace", personalGestureId in activeIds)
                assertTrue("Carried-over COF gesture must stay active", carriedGestureId in activeIds)
                assertTrue("New outfit gesture must be active", newGestureId in activeIds)

                // Stale COF link deleted
                val deletedLinkId = sim.awaitState(what = "RemoveInventoryItem for stale COF gesture link") { f ->
                    f.packets
                        .filter { it.first == Msg.RemoveInventoryItem }
                        .flatMap { decodeRemoveInventoryItem(it.second) }
                        .firstOrNull { it == cofStaleGestureLinkId }
                }
                assertEquals(cofStaleGestureLinkId, deletedLinkId)
            } finally {
                scope.cancel()
            }
        }
    }
}
