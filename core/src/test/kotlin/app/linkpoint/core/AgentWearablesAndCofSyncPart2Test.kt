package app.linkpoint.core

import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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

class AgentWearablesAndCofSyncPart2Test : AgentWearablesAndCofSyncTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
