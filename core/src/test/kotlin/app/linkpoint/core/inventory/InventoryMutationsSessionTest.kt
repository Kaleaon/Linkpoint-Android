package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InventoryMutationsSessionTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val userFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val childFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")

    private val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000001")
    private val notecardItemId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val notecardAssetId = UUID.fromString("20000000-0000-4000-8000-000000000002")

    private data class RecordedHttpCall(
        val method: String,
        val url: String,
        val body: String?,
        val headers: Map<String, String>,
    )

    private fun skeletonFolders() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(texturesId, rootId, "Textures", 0, 1),
        InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
        InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(userFolderId, rootId, "Projects", -1, 1),
        InventoryFolder(childFolderId, userFolderId, "Drafts", -1, 1),
    )

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeletonFolders(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private suspend fun <T> eventually(timeoutMs: Long = 5000, check: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            check()?.let { return it }
            delay(20)
        }
        throw AssertionError("Timed out waiting for condition")
    }

    private fun buildTestHttp(
        includeAis: Boolean,
        aisWebDavStatusOverride: Int? = null,
        calls: MutableList<RecordedHttpCall>,
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse =
            request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int): HttpResponse =
            request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
        ): HttpResponse {
            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), headers)
            return when {
                url == "http://sim.test/seed" -> {
                    val caps = LinkedHashMap<String, String>().apply {
                        put("FetchInventoryDescendents2", "http://sim.test/inv")
                        put("ViewerAsset", "http://sim.test/asset")
                        if (includeAis) put("InventoryAPIv3", "http://sim.test/ais")
                    }
                    HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }
                url == "http://sim.test/inv" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    val items = when (folderId) {
                        landmarksId -> listOf(
                            mapOf(
                                "item_id" to landmarkItemId,
                                "parent_id" to landmarksId,
                                "name" to "Sandbox Plaza",
                                "type" to 3,
                                "inv_type" to 3,
                                "desc" to "Main plaza landing point",
                                "asset_id" to landmarkAssetId,
                            ),
                        )
                        notecardsId -> listOf(
                            mapOf(
                                "item_id" to notecardItemId,
                                "parent_id" to notecardsId,
                                "name" to "Welcome Guide",
                                "type" to 7,
                                "inv_type" to 7,
                                "desc" to "UTF-8 guide",
                                "asset_id" to notecardAssetId,
                            ),
                        )
                        else -> emptyList()
                    }
                    // Intentionally return categories with type_default = -1 for root to verify skeleton preservation!
                    val categories = if (folderId == rootId) {
                        skeletonFolders().filter { it.parentId == rootId }.map {
                            mapOf(
                                "category_id" to it.id,
                                "parent_id" to rootId,
                                "name" to it.name,
                                "type_default" to -1,
                                "version" to 1,
                            )
                        }
                    } else emptyList()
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
                url.startsWith("http://sim.test/asset?notecard_id=") -> {
                    val payload = NotecardParser.encodeLindenNotecard("Hello from Second Life!\nUTF-8 symbols: Ω ≈ √ 🚀")
                    HttpResponse(200, payload)
                }
                url.startsWith("http://sim.test/ais/") -> {
                    if (aisWebDavStatusOverride != null) {
                        HttpResponse(aisWebDavStatusOverride, "Unsupported".toByteArray())
                    } else if (method == "POST") {
                        val serverAssigned = UUID.fromString("00000000-0000-4000-8000-0000000000cc")
                        HttpResponse(
                            201,
                            """{"_embedded":{"categories":[{"category_id":"$serverAssigned","name":"AIS Created"}]}}"""
                                .toByteArray(Charsets.UTF_8),
                        )
                    } else {
                        HttpResponse(200, """{"status":"ok"}""".toByteArray(Charsets.UTF_8))
                    }
                }
                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    @Test
    fun capsWantedRequestsInventoryApiV3() {
        assertTrue("Caps.WANTED must request InventoryAPIv3", "InventoryAPIv3" in Caps.WANTED)
    }

    @Test
    fun aisV3MutationsPersistOverHttpAndRefreshInventoryStateWithoutUdpPackets(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                // Fetch root, landmarks, and notecards
                session.fetchInventoryFolder(rootId)
                session.fetchInventoryFolder(landmarksId)
                session.fetchInventoryFolder(notecardsId)

                // Verify skeleton system folder typeDefault was preserved despite fetch returning -1
                assertEquals(14, session.inventory.value.folders[trashId]?.typeDefault)
                assertEquals(0, session.inventory.value.folders[texturesId]?.typeDefault)

                // Cross-folder search across loaded folders & items
                assertEquals(listOf("Drafts"), session.inventory.value.searchFolders("draft").map { it.name })
                assertEquals(listOf("Sandbox Plaza"), session.inventory.value.searchItems("plaza").map { it.name })
                assertEquals(listOf("Welcome Guide"), session.inventory.value.searchItems("UTF-8").map { it.name })

                // 1. Create folder via AISv3 POST
                val createdId = session.createInventoryFolderAsync(userFolderId, "AIS Subfolder")
                assertEquals(UUID.fromString("00000000-0000-4000-8000-0000000000cc"), createdId)
                assertEquals("AIS Subfolder", session.inventory.value.folders[createdId]?.name)
                assertEquals(userFolderId, session.inventory.value.folders[createdId]?.parentId)

                // 2. Rename folder & item via AISv3 PATCH
                session.renameInventoryFolderAsync(createdId, "AIS Renamed Folder")
                assertEquals("AIS Renamed Folder", session.inventory.value.folders[createdId]?.name)

                session.renameInventoryItemAsync(notecardItemId, "Updated Welcome Guide")
                assertEquals(
                    "Updated Welcome Guide",
                    session.inventory.value.items[notecardsId]?.single()?.name,
                )

                // 3. Move item to user folder via AISv3 MOVE
                session.moveInventoryItemAsync(notecardItemId, createdId)
                assertTrue(session.inventory.value.items[notecardsId].orEmpty().isEmpty())
                assertEquals(
                    listOf(notecardItemId),
                    session.inventory.value.items[createdId].orEmpty().map { it.id },
                )

                // 4. Move item & folder to Trash first, then purge Trash via AISv3 DELETE .../children
                session.trashInventoryItemAsync(landmarkItemId)
                assertTrue(session.inventory.value.isItemInTrash(session.inventory.value.items[trashId]!!.single()))

                session.trashInventoryFolderAsync(createdId)
                assertTrue(session.inventory.value.isFolderInTrash(createdId))

                session.purgeInventoryFolderAsync(trashId)
                assertNull("Purging Trash must remove trashed subfolders", session.inventory.value.folders[createdId])
                assertTrue("Purging Trash must clear Trash items", session.inventory.value.items[trashId].orEmpty().isEmpty())
                assertNotNull("Trash system folder itself must remain", session.inventory.value.folders[trashId])

                // Verify AISv3 HTTP endpoints were called and zero UDP inventory mutation packets were sent
                val aisCalls = calls.filter { it.url.startsWith("http://sim.test/ais/") }
                assertTrue(aisCalls.any { it.method == "POST" && it.url.endsWith("/category/$userFolderId") })
                assertTrue(aisCalls.any { it.method == "PATCH" && it.url.endsWith("/category/$createdId") })
                assertTrue(aisCalls.any { it.method == "PATCH" && it.url.endsWith("/item/$notecardItemId") })
                assertTrue(aisCalls.any { it.method == "MOVE" && it.url.endsWith("/item/$notecardItemId") })
                assertTrue(aisCalls.any { it.method == "MOVE" && it.url.endsWith("/category/$createdId") })
                assertTrue(aisCalls.any { it.method == "DELETE" && it.url.endsWith("/category/$trashId/children") })

                val udpMutationIds = setOf(
                    Msg.CreateInventoryFolder,
                    Msg.UpdateInventoryFolder,
                    Msg.MoveInventoryFolder,
                    Msg.RemoveInventoryFolder,
                    Msg.MoveInventoryItem,
                    Msg.RemoveInventoryItem,
                    Msg.PurgeInventoryDescendents,
                )
                assertTrue(
                    "AISv3 session should not send UDP mutation packets when AISv3 succeeds",
                    sim.received.none { it in udpMutationIds },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun openSimWithoutAisV3FallsBackToRealUdpPacketsAndUpdatesState(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = false, calls = calls)
                val session = ViewerSession(http, scope)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }
                assertNull(session.capabilities.value["InventoryAPIv3"])

                session.fetchInventoryFolder(landmarksId)
                session.fetchInventoryFolder(notecardsId)

                // Create folder -> CreateInventoryFolder UDP
                val newFolderId = session.createInventoryFolderAsync(rootId, "OpenSim Gear")
                assertEquals("OpenSim Gear", session.inventory.value.folders[newFolderId]?.name)
                eventually { sim.received.firstOrNull { it == Msg.CreateInventoryFolder } }

                // Rename folder -> UpdateInventoryFolder UDP
                session.renameInventoryFolderAsync(newFolderId, "OpenSim Outfits")
                assertEquals("OpenSim Outfits", session.inventory.value.folders[newFolderId]?.name)
                eventually { sim.received.firstOrNull { it == Msg.UpdateInventoryFolder } }

                // Rename item -> MoveInventoryItem UDP (in-place)
                session.renameInventoryItemAsync(notecardItemId, "OpenSim Notes")
                assertEquals("OpenSim Notes", session.inventory.value.items[notecardsId]?.single()?.name)
                eventually { sim.received.firstOrNull { it == Msg.MoveInventoryItem } }

                // Move folder to Trash -> MoveInventoryFolder UDP
                session.trashInventoryFolderAsync(newFolderId)
                assertEquals(trashId, session.inventory.value.folders[newFolderId]?.parentId)
                eventually { sim.received.firstOrNull { it == Msg.MoveInventoryFolder } }

                // Permanent delete of trashed folder & item -> RemoveInventoryFolder & RemoveInventoryItem UDP
                session.removeInventoryFolderAsync(newFolderId)
                assertNull(session.inventory.value.folders[newFolderId])
                eventually { sim.received.firstOrNull { it == Msg.RemoveInventoryFolder } }

                session.trashInventoryItemAsync(notecardItemId)
                session.removeInventoryItemAsync(notecardItemId)
                assertTrue(session.inventory.value.items[trashId].orEmpty().isEmpty())
                eventually { sim.received.firstOrNull { it == Msg.RemoveInventoryItem } }

                // Empty Trash -> PurgeInventoryDescendents UDP
                session.purgeInventoryFolderAsync(trashId)
                eventually { sim.received.firstOrNull { it == Msg.PurgeInventoryDescendents } }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun aisV3Http405AutomaticallyFallsBackToUdpPackets(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, aisWebDavStatusOverride = 405, calls = calls)
                val session = ViewerSession(http, scope)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.moveInventoryFolderAsync(childFolderId, rootId)
                assertEquals(rootId, session.inventory.value.folders[childFolderId]?.parentId)
                eventually { sim.received.firstOrNull { it == Msg.MoveInventoryFolder } }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun protectedSystemFoldersAndCyclicMovesAreBlocked(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val protectedIds = listOf(rootId, trashId, texturesId, notecardsId, landmarksId)
                for (pid in protectedIds) {
                    val originalName = session.inventory.value.folders[pid]!!.name
                    val originalParent = session.inventory.value.folders[pid]!!.parentId
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.renameInventoryFolderAsync(pid, "Hacked") }
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.moveInventoryFolderAsync(pid, userFolderId) }
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.removeInventoryFolderAsync(pid) }
                    }
                    if (pid != trashId) {
                        assertThrows(IllegalArgumentException::class.java) {
                            runBlocking { session.purgeInventoryFolderAsync(pid) }
                        }
                    }
                    assertEquals(originalName, session.inventory.value.folders[pid]?.name)
                    assertEquals(originalParent, session.inventory.value.folders[pid]?.parentId)
                }

                // Moving a folder into itself or into its own child must be rejected
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { session.moveInventoryFolderAsync(userFolderId, userFolderId) }
                }
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { session.moveInventoryFolderAsync(userFolderId, childFolderId) }
                }
                assertEquals(rootId, session.inventory.value.folders[userFolderId]?.parentId)
                assertTrue("Blocked operations must not send AISv3 calls", calls.none { it.url.startsWith("http://sim.test/ais/") })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun landmarkTeleportAndNotecardAssetReaderWorkEndToEnd(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["ViewerAsset"] }

                session.fetchInventoryFolder(landmarksId)
                session.fetchInventoryFolder(notecardsId)

                // 1. Notecard fetch & UTF-8 body extraction
                val notecard = session.inventory.value.items[notecardsId]!!.single()
                val text = session.fetchNotecardText(notecard)
                assertEquals("Hello from Second Life!\nUTF-8 symbols: Ω ≈ √ 🚀", text)
                assertTrue(calls.any { it.url == "http://sim.test/asset?notecard_id=$notecardAssetId" })

                // 2. Confirmed landmark teleport initiates teleport session & sends TeleportLandmarkRequest
                val landmark = session.inventory.value.items[landmarksId]!!.single()
                session.teleportToLandmark(landmark.assetId!!, landmark.name)
                val tpState = session.teleportSession.value
                assertNotNull("Teleport progress overlay state must activate", tpState)
                assertEquals("Sandbox Plaza", tpState!!.destination)
                assertEquals(TeleportPhase.INITIATING, tpState.phase)
                val sentAsset = eventually { sim.landmarkRequests.firstOrNull() }
                assertEquals(landmarkAssetId, sentAsset)

                // 3. RLVa @tplm=n restriction blocks landmark teleport with error notice
                session.cancelTeleportSession()
                session.setRlvaEnabled(true)
                session.rlva.processCommand(UUID.randomUUID(), "Collar", "@tplm=n")
                val noticeDeferred = kotlinx.coroutines.CompletableDeferred<ViewerNotice>()
                val collectorJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    noticeDeferred.complete(session.notices.first { it is ViewerNotice.Error })
                }
                session.teleportToLandmark(landmarkAssetId, "Blocked Plaza")
                val seenNotice = kotlinx.coroutines.withTimeout(3_000) { noticeDeferred.await() }
                collectorJob.cancel()
                assertTrue(seenNotice is ViewerNotice.Error)
                assertNull(session.teleportSession.value)
            } finally {
                scope.cancel()
            }
        }
    }
}
