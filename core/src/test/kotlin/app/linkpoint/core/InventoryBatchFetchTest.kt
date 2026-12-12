package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryBatchFetchTest {

    private suspend fun awaitCapabilities(session: ViewerSession) {
        val deadline = System.currentTimeMillis() + 5_000L
        while ("FetchInventoryDescendents2" !in session.capabilities.value && System.currentTimeMillis() < deadline) {
            delay(20)
        }
        assertTrue("FetchInventoryDescendents2 capability must be ready", "FetchInventoryDescendents2" in session.capabilities.value)
    }

    @Test
    fun `50-folder depth-3 RLV tree hydrates in 5 or fewer POST requests instead of 50`(): Unit = runBlocking {
        // Build a 50-folder #RLV tree of depth 3:
        // Depth 0: #RLV (1)
        // Depth 1: 4 top categories (4)
        // Depth 2: 3 subcategories per top category (12)
        // Depth 3: 33 leaf folders across the 12 subcategories (33)
        // Total: 1 + 4 + 12 + 33 = 50 folders.
        val rlvRootId = UUID(0, 5000)
        val cofId = UUID(0, 5999)
        val allTreeIds = LinkedHashSet<UUID>()
        val extraFolders = ArrayList<MockGrid.MockInventoryFolderSpec>()
        extraFolders += MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT)
        extraFolders += MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1)
        allTreeIds += rlvRootId

        var nextId = 5001L
        val depth1Ids = (1..4).map { idx ->
            val id = UUID(0, nextId++)
            allTreeIds += id
            extraFolders += MockGrid.MockInventoryFolderSpec(id, rlvRootId, "Cat$idx", typeDefault = -1)
            id
        }
        val depth2Ids = depth1Ids.flatMapIndexed { cIdx, parentId ->
            (1..3).map { sIdx ->
                val id = UUID(0, nextId++)
                allTreeIds += id
                extraFolders += MockGrid.MockInventoryFolderSpec(id, parentId, "Sub${cIdx + 1}_$sIdx", typeDefault = -1)
                id
            }
        }
        val extraItems = HashMap<UUID, List<MockGrid.MockInventoryItemSpec>>()
        for (leafIdx in 0 until 33) {
            val parentId = depth2Ids[leafIdx % depth2Ids.size]
            val id = UUID(0, nextId++)
            allTreeIds += id
            extraFolders += MockGrid.MockInventoryFolderSpec(id, parentId, "Leaf$leafIdx", typeDefault = -1)
            extraItems[id] = listOf(
                MockGrid.MockInventoryItemSpec(UUID(0, 8000L + leafIdx), id, "Item$leafIdx", assetType = 6, invType = 6),
            )
        }
        assertEquals(50, allTreeIds.size)

        val grid = MockGrid().apply {
            extraSkeletonFolders += extraFolders
            extraFolderItems.putAll(extraItems)
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "rlv-bfs-50"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                awaitCapabilities(session)
                session.setRlvaEnabled(true)
                // Preload COF so the measurement isolates the 50-folder #RLV subtree hydration.
                session.fetchInventoryFolder(cofId)
                grid.inventoryFetchBatchRequests.clear()

                val relayId = UUID(0, 9901)
                grid.sendOwnerSay(relayId, "Relay", "@getinvworn=150")

                val deadline = System.currentTimeMillis() + 5_000L
                while (grid.chatMessagesWithChannel.none { it.first == 150 } && System.currentTimeMillis() < deadline) {
                    delay(20)
                }
                assertTrue("Expected @getinvworn reply on channel 150", grid.chatMessagesWithChannel.any { it.first == 150 })

                val postCount = grid.inventoryFetchBatchRequests.size
                assertTrue(
                    "Expected 50-folder depth-3 #RLV hydration in <= 5 POSTs, got $postCount (batches=${grid.inventoryFetchBatchRequests.map { it.size }})",
                    postCount in 1..5,
                )
                assertTrue(
                    "Every batch must respect INVENTORY_FETCH_BATCH_SIZE (${ViewerSession.INVENTORY_FETCH_BATCH_SIZE})",
                    grid.inventoryFetchBatchRequests.all { it.size <= ViewerSession.INVENTORY_FETCH_BATCH_SIZE },
                )
                val loaded = session.inventory.value.loaded
                assertTrue("All 50 #RLV tree folders must be loaded", allTreeIds.all { it in loaded })

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `single-folder server response triggers automatic per-folder fallback without throwing`(): Unit = runBlocking {
        val f1 = UUID(0, 6101)
        val f2 = UUID(0, 6102)
        val f3 = UUID(0, 6103)
        val f4 = UUID(0, 6104)
        val grid = MockGrid().apply {
            // Simulate an older OpenSim simulator that only returns the first folder per POST.
            maxInventoryFoldersPerResponse = 1
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(f1, MockGrid.INV_ROOT, "One"),
                MockGrid.MockInventoryFolderSpec(f2, MockGrid.INV_ROOT, "Two"),
                MockGrid.MockInventoryFolderSpec(f3, MockGrid.INV_ROOT, "Three"),
                MockGrid.MockInventoryFolderSpec(f4, MockGrid.INV_ROOT, "Four"),
            )
            extraFolderItems[f1] = listOf(MockGrid.MockInventoryItemSpec(UUID(0, 6201), f1, "Item1", 7))
            extraFolderItems[f2] = listOf(MockGrid.MockInventoryItemSpec(UUID(0, 6202), f2, "Item2", 7))
            extraFolderItems[f3] = listOf(MockGrid.MockInventoryItemSpec(UUID(0, 6203), f3, "Item3", 7))
            extraFolderItems[f4] = listOf(MockGrid.MockInventoryItemSpec(UUID(0, 6204), f4, "Item4", 7))
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "single-folder-fallback"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                awaitCapabilities(session)
                grid.inventoryFetchBatchRequests.clear()

                // Pass a duplicate ID as well to verify deduplication.
                session.fetchInventoryFolders(listOf(f1, f2, f1, f3, f4))

                val inv = session.inventory.value
                assertTrue(listOf(f1, f2, f3, f4).all { it in inv.loaded })
                assertEquals(listOf("Item1"), inv.items[f1].orEmpty().map { it.name })
                assertEquals(listOf("Item2"), inv.items[f2].orEmpty().map { it.name })
                assertEquals(listOf("Item3"), inv.items[f3].orEmpty().map { it.name })
                assertEquals(listOf("Item4"), inv.items[f4].orEmpty().map { it.name })

                // First POST asks for all 4 deduplicated folders; f1 succeeds and only f2, f3, f4 retry individually.
                assertEquals(4, grid.inventoryFetchBatchRequests.size)
                assertEquals(listOf(f1, f2, f3, f4), grid.inventoryFetchBatchRequests[0])
                assertEquals(listOf(f2), grid.inventoryFetchBatchRequests[1])
                assertEquals(listOf(f3), grid.inventoryFetchBatchRequests[2])
                assertEquals(listOf(f4), grid.inventoryFetchBatchRequests[3])

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearOutfitFolder batches unloaded outfit and COF into 1 POST request`(): Unit = runBlocking {
        val cofId = UUID(0, 6301)
        val myOutfitsId = UUID(0, 6302)
        val outfitId = UUID(0, 6303)
        val shirtId = UUID(0, 6304)

        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(cofId, MockGrid.INV_ROOT, "Current Outfit", typeDefault = ViewerSession.FT_CURRENT_OUTFIT),
                MockGrid.MockInventoryFolderSpec(myOutfitsId, MockGrid.INV_ROOT, "My Outfits", typeDefault = 48),
                MockGrid.MockInventoryFolderSpec(outfitId, myOutfitsId, "Formal", typeDefault = 47),
            )
            extraFolderItems[outfitId] = listOf(
                MockGrid.MockInventoryItemSpec(shirtId, outfitId, "Dress Shirt", assetType = 5, invType = 18, flags = 4),
            )
        }

        grid.start().use {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "wear-outfit-batch"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                awaitCapabilities(session)
                val wearablesDeadline = System.currentTimeMillis() + 3_000L
                while (Msg.AgentWearablesRequest !in grid.packetsReceived && System.currentTimeMillis() < wearablesDeadline) {
                    delay(15)
                }
                delay(50)
                grid.inventoryFetchBatchRequests.clear()

                assertTrue(session.wearOutfitFolder(outfitId, replace = true))

                assertEquals(
                    "wearOutfitFolder with unloaded outfit + COF must issue 1 batched POST",
                    1,
                    grid.inventoryFetchBatchRequests.size,
                )
                assertEquals(listOf(outfitId, cofId), grid.inventoryFetchBatchRequests.single())
                assertTrue(outfitId in session.inventory.value.loaded)
                assertTrue(cofId in session.inventory.value.loaded)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `LocalGridServer returns all requested folders in a single multi-folder POST`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-local-inv-batch").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val login = LoginClient.login(
                http,
                LoginRequest(Grid("local", "Local Region", server.endpoint.loginUrl), "Batch Resident", "local", deviceId = "local-batch-test"),
            )
            val postCounts = CopyOnWriteArrayList<Int>()
            val countingHttp = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    http.get(url, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    if (url.contains("/inv")) {
                        val req = Llsd.parseXml(body) as? Map<*, *>
                        val count = (req?.get("folders") as? List<*>)?.size ?: 0
                        postCounts += count
                    }
                    return http.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                }
            }

            val session = ViewerSession(countingHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(login)
            awaitCapabilities(session)

            val objectsId = session.inventory.value.folders.values.first { it.name == "Objects" }.id
            val notecardsId = session.inventory.value.folders.values.first { it.name == "Notecards" }.id
            val texturesId = session.inventory.value.folders.values.first { it.name == "Textures" }.id

            session.fetchInventoryFolders(listOf(objectsId, notecardsId, texturesId))

            assertEquals("Expected 1 batched POST to LocalGridServer", listOf(3), postCounts)
            val inv = session.inventory.value
            assertTrue(objectsId in inv.loaded)
            assertTrue(notecardsId in inv.loaded)
            assertTrue(texturesId in inv.loaded)
            assertEquals(listOf("Starter cube"), inv.items[objectsId].orEmpty().map { it.name })
            assertEquals(listOf("Welcome"), inv.items[notecardsId].orEmpty().map { it.name })
            assertEquals(listOf("Local texture"), inv.items[texturesId].orEmpty().map { it.name })

            session.logout()
        } finally {
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `malformed item in one folder does not discard valid folders in the same batch`(): Unit = runBlocking {
        val folderA = UUID(0, 6401)
        val folderB = UUID(0, 6402)
        val goodItemA = UUID(0, 6411)
        val goodItemB = UUID(0, 6412)
        val grid = MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(folderA, MockGrid.INV_ROOT, "FolderA"),
                MockGrid.MockInventoryFolderSpec(folderB, MockGrid.INV_ROOT, "FolderB"),
            )
        }
        grid.start().use {
            val baseHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    baseHttp,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "batch-malformed"),
                )
                val interceptHttp = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                        baseHttp.get(url, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        if (url.endsWith("/inv")) {
                            val response = mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to folderA,
                                        "categories" to emptyList<Any>(),
                                        "items" to listOf(
                                            mapOf("parent_id" to folderA, "name" to "Corrupt Missing ID", "type" to 7),
                                            mapOf("item_id" to goodItemA, "parent_id" to folderA, "name" to "Valid A", "type" to 7),
                                        ),
                                    ),
                                    mapOf(
                                        "folder_id" to folderB,
                                        "categories" to emptyList<Any>(),
                                        "items" to listOf(
                                            mapOf("item_id" to goodItemB, "parent_id" to folderB, "name" to "Valid B", "type" to 6),
                                        ),
                                    ),
                                ),
                            )
                            return HttpResponse(200, Llsd.toXml(response).toByteArray())
                        }
                        return baseHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(interceptHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                awaitCapabilities(session)

                session.fetchInventoryFolders(listOf(folderA, folderB))

                val inv = session.inventory.value
                assertTrue(folderA in inv.loaded)
                assertTrue(folderB in inv.loaded)
                assertEquals(listOf("Valid A"), inv.items[folderA].orEmpty().map { it.name })
                assertEquals(listOf("Valid B"), inv.items[folderB].orEmpty().map { it.name })

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
