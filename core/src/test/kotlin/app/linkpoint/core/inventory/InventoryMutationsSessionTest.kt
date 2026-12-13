package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class InventoryMutationsSessionTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val userFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val childFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")

    private val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000001")
    private val notecardItemId = UUID.fromString("10000000-0000-4000-8000-000000000002")
    private val notecardAssetId = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val wornItemId = UUID.fromString("10000000-0000-4000-8000-000000000003")

    private data class RecordedHttpCall(
        val method: String,
        val url: String,
        val body: String?,
        val contentType: String?,
        val headers: Map<String, String>,
    )

    private fun skeletonFolders() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(texturesId, rootId, "Textures", 0, 1),
        InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
        InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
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

    private suspend fun <T> eventuallySuspend(timeoutMs: Long = 5000, check: suspend () -> T?): T {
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
        aisCreatedFolderId: UUID = UUID.fromString("00000000-0000-4000-8000-0000000000cc"),
        hiddenInventoryFolders: () -> Set<UUID> = { emptySet() },
    ): Http = object : Http {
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
            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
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
                                "type" to "landmark",
                                "desc" to "Main plaza landing point",
                                "shadow_id" to shadowId(landmarkAssetId),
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

                        currentOutfitId -> listOf(
                            mapOf(
                                "item_id" to wornItemId,
                                "parent_id" to currentOutfitId,
                                "name" to "Worn Shirt",
                                "type" to 5,
                                "inv_type" to 18,
                                "desc" to "",
                                "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000003"),
                            ),
                        )

                        else -> emptyList()
                    }
                    val categories = skeletonFolders()
                        .filter { it.parentId == folderId && it.id !in hiddenInventoryFolders() }
                        .map {
                            mapOf(
                                "category_id" to it.id,
                                "parent_id" to folderId,
                                "name" to it.name,
                                // The simulator may omit the system type from a legacy fetch response.
                                "type_default" to -1,
                                "version" to 1,
                            )
                        }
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
                        val parentFromPath = url.substringAfter("/category/").substringBefore("?")
                        val reqText = body?.toString(Charsets.UTF_8).orEmpty()
                        val respXml = if (reqText.contains("<key>links</key>") || reqText.contains("\"links\"")) {
                            val newLinkId = UUID.randomUUID()
                            Llsd.toXml(
                                mapOf(
                                    "category_id" to UUID.fromString(parentFromPath),
                                    "_embedded" to mapOf(
                                        "links" to mapOf(
                                            newLinkId.toString() to mapOf(
                                                "item_id" to newLinkId,
                                            ),
                                        ),
                                    ),
                                ),
                            )
                        } else {
                            Llsd.toXml(
                                mapOf(
                                    "category_id" to UUID.fromString(parentFromPath),
                                    "_embedded" to mapOf(
                                        "categories" to mapOf(
                                            aisCreatedFolderId.toString() to mapOf(
                                                "category_id" to aisCreatedFolderId,
                                                "name" to "AIS Created",
                                            ),
                                        ),
                                    ),
                                ),
                            )
                        }
                        HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                    } else {
                        HttpResponse(200, Llsd.toXml(mapOf("status" to "ok")).toByteArray(Charsets.UTF_8))
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    private fun shadowId(assetId: UUID): UUID {
        val key = UUID.fromString("3c115e51-04f4-523c-9fa6-98aff1034730")
        return UUID(assetId.mostSignificantBits xor key.mostSignificantBits, assetId.leastSignificantBits xor key.leastSignificantBits)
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
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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
                val landmark = session.inventory.value.items[landmarksId]!!.single()
                assertEquals(3, landmark.assetType)
                assertEquals(3, landmark.invType)
                assertEquals(landmarkAssetId, landmark.assetId)

                // 1. Create folder via AISv3 POST
                val createdId = session.createInventoryFolderAsync(userFolderId, "AIS Subfolder")
                assertEquals(UUID.fromString("00000000-0000-4000-8000-0000000000cc"), createdId)
                assertEquals("AIS Subfolder", session.inventory.value.folders[createdId]?.name)
                assertEquals(userFolderId, session.inventory.value.folders[createdId]?.parentId)
                assertEquals(-1, session.inventory.value.folders[createdId]?.typeDefault)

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

                // Verify AISv3 HTTP endpoints were called with LLSD-XML and zero UDP inventory mutation packets were sent
                val aisCalls = calls.filter { it.url.startsWith("http://sim.test/ais/") }
                val createCall = aisCalls.single { it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$userFolderId?tid=") }
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, createCall.contentType)
                UUID.fromString(createCall.url.substringAfter("?tid="))
                val createMap = Llsd.parseXml(createCall.body!!).asLlsdMap()!!
                assertEquals("AIS Subfolder", createMap["categories"].asLlsdList()!!.single().asLlsdMap()!!["name"])

                val categoryPatches = aisCalls.filter { it.method == "PATCH" && it.url.endsWith("/category/$createdId") }
                assertEquals(2, categoryPatches.size)
                assertTrue(categoryPatches.all { it.contentType == AisClient.CONTENT_TYPE_LLSD_XML })
                assertTrue(categoryPatches.any { Llsd.parseXml(it.body!!).asLlsdMap()!!["name"] == "AIS Renamed Folder" })
                assertTrue(categoryPatches.any { Llsd.parseXml(it.body!!).asLlsdMap()!!["parent_id"] == trashId })

                val itemPatches = aisCalls.filter { it.method == "PATCH" && it.url.endsWith("/item/$notecardItemId") }
                assertEquals(2, itemPatches.size)
                assertTrue(itemPatches.all { it.contentType == AisClient.CONTENT_TYPE_LLSD_XML })
                assertTrue(itemPatches.any { Llsd.parseXml(it.body!!).asLlsdMap()!!["name"] == "Updated Welcome Guide" })
                assertTrue(itemPatches.any { Llsd.parseXml(it.body!!).asLlsdMap()!!["parent_id"] == createdId })

                assertTrue("AISv3 mutations must not send WebDAV MOVE", aisCalls.none { it.method == "MOVE" })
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
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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

                // Permanent delete of a trashed folder purges its contents before removing it.
                session.removeInventoryFolderAsync(newFolderId)
                assertNull(session.inventory.value.folders[newFolderId])
                eventually { sim.received.firstOrNull { it == Msg.RemoveInventoryFolder } }
                val purgeIndex = sim.received.indexOf(Msg.PurgeInventoryDescendents)
                val removeIndex = sim.received.indexOf(Msg.RemoveInventoryFolder)
                assertTrue(purgeIndex >= 0 && removeIndex > purgeIndex)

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
    fun refreshingFolderRemovesStaleSubtreesAndTheirCachedContents(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var hiddenFolders = emptySet<UUID>()
                val http = buildTestHttp(
                    includeAis = false,
                    calls = CopyOnWriteArrayList(),
                    hiddenInventoryFolders = { hiddenFolders },
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }

                session.fetchInventoryFolder(rootId)
                session.fetchInventoryFolder(userFolderId)
                session.fetchInventoryFolder(childFolderId)
                assertTrue(childFolderId in session.inventory.value.loaded)

                hiddenFolders = setOf(userFolderId)
                session.fetchInventoryFolder(rootId)

                val updated = session.inventory.value
                assertNull(updated.folders[userFolderId])
                assertNull(updated.folders[childFolderId])
                assertFalse(userFolderId in updated.loaded)
                assertFalse(childFolderId in updated.loaded)
                assertFalse(childFolderId in updated.items)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveOutfitUsesTheServerAssignedFolderId(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000dd")
                val http = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val savedId = session.saveCurrentOutfitAs("Saved Outfit")

                assertEquals(serverFolderId, savedId)
                val savedFolder = session.inventory.value.folders[savedId]
                assertNotNull(savedFolder)
                assertEquals(myOutfitsId, savedFolder?.parentId)
                assertEquals(47, savedFolder?.typeDefault)
                assertFalse("Saved outfit folder (typeDefault == 47) must be mutable", savedFolder!!.isProtectedDefault)
                assertNull(session.inventory.value.items[savedId])
                assertFalse(savedId in session.inventory.value.loaded)

                val folderPost = calls.firstOrNull {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$myOutfitsId?tid=")
                }
                assertNotNull("Expected AISv3 folder creation POST", folderPost)
                val folderPostPayload = Llsd.parseXml(folderPost!!.body.orEmpty().toByteArray()).asLlsdMap()
                val createdCategory = folderPostPayload?.get("categories").asLlsdList()?.singleOrNull().asLlsdMap()
                assertEquals(47, createdCategory?.get("folder_type"))
                assertEquals(47, createdCategory?.get("type_default"))

                val itemLinkPosts = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")
                }
                assertEquals(1, itemLinkPosts.size)
                val itemLinkEntry = Llsd.parseXml(itemLinkPosts.single().body.orEmpty().toByteArray())
                    .asLlsdMap()?.get("links").asLlsdList()?.singleOrNull().asLlsdMap()
                assertEquals(wornItemId, itemLinkEntry?.get("linked_id"))

                val cofLinkPosts = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=")
                }
                assertEquals(1, cofLinkPosts.size)
                val cofLinkEntry = Llsd.parseXml(cofLinkPosts.single().body.orEmpty().toByteArray())
                    .asLlsdMap()?.get("links").asLlsdList()?.singleOrNull().asLlsdMap()
                assertEquals(serverFolderId, cofLinkEntry?.get("linked_id"))
                assertEquals(25, cofLinkEntry?.get("type"))

                val cofFolderLinks = session.inventory.value.items[currentOutfitId].orEmpty()
                    .filter { it.assetType == 25 }
                assertEquals(1, cofFolderLinks.size)
                assertEquals(serverFolderId, cofFolderLinks.single().assetId)
                assertEquals("Saved Outfit", cofFolderLinks.single().name)

                assertTrue(
                    "AISv3 outfit save must not send raw UDP LinkInventoryItem packets",
                    Msg.LinkInventoryItem !in sim.received,
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveOutfitFallsBackToUdpWhenAisV3Returns405Or501WithoutDuplicateLinks(): Unit = runBlocking {
        for (status in listOf(405, 501)) {
            FakeSim().use { sim ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                    val http = buildTestHttp(
                        includeAis = true,
                        aisWebDavStatusOverride = status,
                        calls = calls,
                    )
                    val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                    session.connect(buildLogin(sim, "http://sim.test/seed"))
                    eventually { session.capabilities.value["InventoryAPIv3"] }

                    val savedId = session.saveCurrentOutfitAs("Fallback Outfit $status")
                    assertNotNull(savedId)
                    assertEquals(47, session.inventory.value.folders[savedId]?.typeDefault)

                    val linkPackets = eventually {
                        sim.packets.filter { it.first == Msg.LinkInventoryItem }
                            .takeIf { it.size >= 2 }
                    }
                    assertEquals(
                        "HTTP $status fallback must emit exactly 1 item link + 1 COF base folder link",
                        2,
                        linkPackets.size,
                    )
                    val decoded = linkPackets.map { (_, body) ->
                        val r = WireReader(body)
                        r.uuid() // agentId
                        r.uuid() // sessionId
                        r.u32() // callbackId
                        val folderId = r.uuid()
                        r.uuid() // transactionId
                        val oldItemId = r.uuid()
                        val assetType = r.s8()
                        Triple(folderId, oldItemId, assetType)
                    }
                    assertTrue(Triple(savedId!!, wornItemId, 24) in decoded)
                    assertTrue(Triple(currentOutfitId, savedId, 25) in decoded)
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun saveOutfitWithoutCurrentOutfitFolderSavesWornWearablesSafely(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000ee")
                val http = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val loginWithoutCof = buildLogin(sim, "http://sim.test/seed").copy(
                    inventorySkeleton = skeletonFolders().filterNot { it.id == currentOutfitId },
                )
                session.connect(loginWithoutCof)
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val wornShapeId = UUID.fromString("10000000-0000-4000-8000-000000000055")
                val wornShapeAssetId = UUID.fromString("20000000-0000-4000-8000-000000000055")
                val w = WireWriter()
                w.uuid(sim.agent).uuid(UUID.randomUUID()).u32(1L).u8(1)
                w.uuid(wornShapeId).uuid(wornShapeAssetId).u8(WearableType.SHAPE.code)
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), reliable = true))
                eventually { session.wornWearables.value[WearableType.SHAPE] }

                val savedId = session.saveCurrentOutfitAs("No COF Outfit")

                assertEquals(serverFolderId, savedId)
                assertEquals(47, session.inventory.value.folders[savedId]?.typeDefault)
                val itemLinkPosts = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")
                }
                assertEquals(1, itemLinkPosts.size)
                val itemLinkEntry = Llsd.parseXml(itemLinkPosts.single().body.orEmpty().toByteArray())
                    .asLlsdMap()?.get("links").asLlsdList()?.singleOrNull().asLlsdMap()
                assertEquals(wornShapeId, itemLinkEntry?.get("linked_id"))
                assertTrue(
                    "Missing COF must not attempt a COF base-outfit link update",
                    calls.none { it.url.contains("/category/$currentOutfitId") },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun outfitFoldersAreMutableWhileSystemOutfitFoldersStayProtected(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
                val http = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = outfitFolderId,
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val createdId = session.createInventoryFolderAsync(myOutfitsId, "Evening Wear", folderType = 47)
                assertEquals(outfitFolderId, createdId)
                assertEquals(47, session.inventory.value.folders[createdId]?.typeDefault)

                // Outfit folder (typeDefault == 47) supports rename, move, trash, and permanent delete
                session.renameInventoryFolderAsync(createdId, "Formal Evening")
                assertEquals("Formal Evening", session.inventory.value.folders[createdId]?.name)

                session.moveInventoryFolderAsync(createdId, userFolderId)
                assertEquals(userFolderId, session.inventory.value.folders[createdId]?.parentId)

                session.trashInventoryFolderAsync(createdId)
                assertEquals(trashId, session.inventory.value.folders[createdId]?.parentId)

                session.removeInventoryFolderAsync(createdId)
                assertNull(session.inventory.value.folders[createdId])

                // System outfit folders (Current Outfit = 46, My Outfits = 48) remain protected
                for (sysId in listOf(currentOutfitId, myOutfitsId)) {
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.renameInventoryFolderAsync(sysId, "Renamed System") }
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.moveInventoryFolderAsync(sysId, userFolderId) }
                    }
                    assertThrows(IllegalArgumentException::class.java) {
                        runBlocking { session.removeInventoryFolderAsync(sysId) }
                    }
                }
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
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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
    fun aisV3Http400And415AutomaticallyFallBackToUdpPackets(): Unit = runBlocking {
        for (status in listOf(400, 415)) {
            FakeSim().use { sim ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                    val http = buildTestHttp(includeAis = true, aisWebDavStatusOverride = status, calls = calls)
                    val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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
    }

    @Test
    fun protectedSystemFoldersAndCyclicMovesAreBlocked(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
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

    @Test
    fun copyInventoryItemWireCodecEncodesLow269Fields() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val destFolderId = UUID.randomUUID()

        val packet = Messages.copyInventoryItem(
            agentId = agentId,
            sessionId = sessionId,
            oldItemId = itemId,
            newFolderId = destFolderId,
            newName = "Jacket Copy",
            callbackId = 7L,
        )

        assertEquals(Msg.CopyInventoryItem, packet.id)
        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(1, r.u8())
        assertEquals(7L, r.u32())
        assertEquals(agentId, r.uuid())
        assertEquals(itemId, r.uuid())
        assertEquals(destFolderId, r.uuid())
        assertEquals("Jacket Copy", r.str1())
    }

    @Test
    fun copyInventoryItemUsesAisV3HttpCopyAndFallsBackToUdpCopyInventoryItem(): Unit = runBlocking {
        // 1. AISv3 path: HTTP COPY on /item/{id} with Destination header, keeps original and adds copy to target folder
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverCopiedId = UUID.fromString("10000000-0000-4000-8000-000000000099")
                val baseHttp = buildTestHttp(includeAis = true, calls = calls)
                val http = object : Http by baseHttp {
                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        if (method == "COPY" && url == "http://sim.test/ais/item/$notecardItemId") {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            return HttpResponse(
                                200,
                                """{"_embedded":{"items":[{"item_id":"$serverCopiedId","name":"Welcome Guide"}]}}"""
                                    .toByteArray(Charsets.UTF_8),
                            )
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.fetchInventoryFolder(notecardsId)
                val copiedId = session.copyInventoryItemAsync(notecardItemId, userFolderId)

                assertEquals(serverCopiedId, copiedId)
                assertTrue(
                    "Original item must remain in its source folder after copy",
                    session.inventory.value.items[notecardsId].orEmpty().any { it.id == notecardItemId },
                )
                assertTrue(
                    "Copied item must be added to the target folder",
                    session.inventory.value.items[userFolderId].orEmpty().any { it.id == serverCopiedId && it.name == "Welcome Guide" },
                )
                val copyCall = calls.firstOrNull { it.method == "COPY" && it.url.endsWith("/item/$notecardItemId") }
                assertNotNull("Expected AISv3 HTTP COPY call", copyCall)
                assertEquals("http://sim.test/ais/category/$userFolderId", copyCall!!.headers["Destination"])
                assertTrue("AISv3 copy must not send UDP CopyInventoryItem", Msg.CopyInventoryItem !in sim.received)
            } finally {
                scope.cancel()
            }
        }

        // 2. UDP fallback path when AISv3 returns 405 Method Not Allowed
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, aisWebDavStatusOverride = 405, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.fetchInventoryFolder(notecardsId)
                val copiedId = session.copyInventoryItemAsync(notecardItemId, userFolderId)

                assertNotEquals("Copied item must have a distinct UUID from original", notecardItemId, copiedId)
                assertTrue(session.inventory.value.items[notecardsId].orEmpty().any { it.id == notecardItemId })
                assertTrue(session.inventory.value.items[userFolderId].orEmpty().any { it.id == copiedId && it.name == "Welcome Guide" })
                eventually { sim.received.firstOrNull { it == Msg.CopyInventoryItem } }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun createInventoryFolderSucceedsWithoutThrowingWhenInventoryApiV3IsActive(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000ee")
                val http = buildTestHttp(includeAis = true, calls = calls, aisCreatedFolderId = serverFolderId)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                // Must not throw IllegalStateException when InventoryAPIv3 is advertised.
                val pendingId = session.createInventoryFolder(userFolderId, "Sync Created")
                assertNotNull(pendingId)
                eventually { session.inventory.value.folders[serverFolderId] }
                assertEquals("Sync Created", session.inventory.value.folders[serverFolderId]?.name)
                assertEquals(userFolderId, session.inventory.value.folders[serverFolderId]?.parentId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderBatchesAisLinksParallelizesFetchesAndDeletesWithoutDuplicates(): Unit = runBlocking {
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000090")
        val oldBaseOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000089")
        val oldFolderLinkId = UUID.fromString("30000000-0000-4000-8000-000000000099")
        val staleAttachmentCount = 8
        val staleClothingCount = 6
        val staleAttachmentLinkIds = (1..staleAttachmentCount).map { UUID.fromString("30000000-0000-4000-8000-0000000001%02x".format(it)) }
        val staleAttachmentTargetIds = (1..staleAttachmentCount).map { UUID.fromString("40000000-0000-4000-8000-0000000001%02x".format(it)) }
        val staleClothingLinkIds = (1..staleClothingCount).map { UUID.fromString("30000000-0000-4000-8000-0000000002%02x".format(it)) }
        val staleClothingTargetIds = (1..staleClothingCount).map { UUID.fromString("40000000-0000-4000-8000-0000000002%02x".format(it)) }
        val newItemCount = 35
        val newItemIds = (1..newItemCount).map { UUID.fromString("50000000-0000-4000-8000-0000000003%02x".format(it)) }
        val newTargetIds = (1..newItemCount).map { UUID.fromString("60000000-0000-4000-8000-0000000003%02x".format(it)) }

        val foldersWithOutfit = skeletonFolders() + InventoryFolder(outfitFolderId, myOutfitsId, "Cyberpunk 35", -1, 1)

        val activeDeletes = java.util.concurrent.atomic.AtomicInteger(0)
        val peakDeletes = java.util.concurrent.atomic.AtomicInteger(0)
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()

        val http = object : Http {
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
                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                return when {
                    url == "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "http://sim.test/inv",
                                "InventoryAPIv3" to "http://sim.test/ais",
                            ),
                        ).toByteArray(),
                    )

                    url == "http://sim.test/inv" -> {
                        val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                        val requestedIds = (req["folders"] as List<*>).map { entry ->
                            (entry as Map<*, *>)["folder_id"] as UUID
                        }
                        val folderResponses = requestedIds.map { folderId ->
                            val items = when (folderId) {
                                currentOutfitId -> buildList {
                                    add(
                                        mapOf(
                                            "item_id" to oldFolderLinkId,
                                            "parent_id" to currentOutfitId,
                                            "name" to "Old Outfit",
                                            "type" to 25,
                                            "inv_type" to 8,
                                            "asset_id" to oldBaseOutfitId,
                                        ),
                                    )
                                    for (i in 0 until staleAttachmentCount) {
                                        add(
                                            mapOf(
                                                "item_id" to staleAttachmentLinkIds[i],
                                                "parent_id" to currentOutfitId,
                                                "name" to "Old Attachment $i",
                                                "type" to 24,
                                                "inv_type" to 6,
                                                "flags" to 0,
                                                "asset_id" to staleAttachmentTargetIds[i],
                                            ),
                                        )
                                    }
                                    for (i in 0 until staleClothingCount) {
                                        add(
                                            mapOf(
                                                "item_id" to staleClothingLinkIds[i],
                                                "parent_id" to currentOutfitId,
                                                "name" to "Old Clothing $i",
                                                "type" to 24,
                                                "inv_type" to 18,
                                                "flags" to (4 + i), // Shirt, Pants, Shoes, Socks, Jacket, Gloves
                                                "asset_id" to staleClothingTargetIds[i],
                                            ),
                                        )
                                    }
                                }

                                outfitFolderId -> (0 until newItemCount).map { i ->
                                    mapOf(
                                        "item_id" to newItemIds[i],
                                        "parent_id" to outfitFolderId,
                                        "name" to "New Attachment $i",
                                        "type" to 24,
                                        "inv_type" to 6,
                                        "flags" to 0,
                                        "asset_id" to newTargetIds[i],
                                    )
                                }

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
                        val resp = mapOf("folders" to folderResponses)
                        HttpResponse(200, Llsd.toXml(resp).toByteArray())
                    }

                    method == "DELETE" && url.startsWith("http://sim.test/ais/item/") -> {
                        val now = activeDeletes.incrementAndGet()
                        peakDeletes.accumulateAndGet(now) { prev, next -> maxOf(prev, next) }
                        delay(30)
                        activeDeletes.decrementAndGet()
                        HttpResponse(200, """{"status":"ok"}""".toByteArray())
                    }

                    method == "POST" && url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=") -> {
                        val linksList = Llsd.parseXml(body!!).asLlsdMap()!!["links"].asLlsdList()!!
                        val embeddedLinks = LinkedHashMap<String, Any>()
                        linksList.forEachIndexed { idx, elem ->
                            val target = elem.asLlsdMap()!!["linked_id"]
                            val createdId = UUID.fromString("70000000-0000-4000-8000-00000000%04x".format(idx + 1))
                            embeddedLinks[createdId.toString()] = mapOf(
                                "item_id" to createdId,
                                "linked_id" to target,
                            )
                        }
                        val respXml = Llsd.toXml(
                            mapOf(
                                "category_id" to currentOutfitId,
                                "_embedded" to mapOf("links" to embeddedLinks),
                            ),
                        )
                        HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed").copy(inventorySkeleton = foldersWithOutfit))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                // Neither outfitFolderId nor currentOutfitId is loaded yet -> must batch into 1 POST
                assertTrue(session.wearOutfitFolder(outfitFolderId, replace = true))
                // Give any stray background coroutines (if any existed) time to run so duplicate deletes would be caught
                delay(100)

                val invCalls = calls.filter { it.url == "http://sim.test/inv" }
                assertEquals("Unloaded outfit and COF folders must batch into 1 POST", 1, invCalls.size)

                val deleteCalls = calls.filter { it.method == "DELETE" && it.url.startsWith("http://sim.test/ais/item/") }
                val expectedDeleteCount = 1 + staleAttachmentCount + staleClothingCount // 15
                assertEquals(
                    "Expected exactly $expectedDeleteCount DELETE calls with zero duplicates from detachInventoryItem",
                    expectedDeleteCount,
                    deleteCalls.size,
                )
                assertEquals(
                    "Every stale link ID must be deleted at most once",
                    expectedDeleteCount,
                    deleteCalls.map { it.url }.toSet().size,
                )
                assertTrue("Expected concurrent AIS deletes (peak=${peakDeletes.get()})", peakDeletes.get() > 1)
                assertTrue("Expected bounded delete concurrency <= 6 (peak=${peakDeletes.get()})", peakDeletes.get() <= 6)

                val postLinkCalls = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=")
                }
                assertEquals(
                    "All 35 new item links plus AT_LINK_FOLDER must be batched into 1 POST /category/{cofId}",
                    1,
                    postLinkCalls.size,
                )
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, postLinkCalls.single().contentType)
                val postedLinks = Llsd.parseXml(postLinkCalls.single().body!!).asLlsdMap()!!["links"].asLlsdList()!!
                assertEquals(newItemCount + 1, postedLinks.size)

                val cofItems = session.inventory.value.items[currentOutfitId].orEmpty()
                assertEquals(newItemCount + 1, cofItems.size)
                assertTrue(cofItems.any { it.assetType == 25 && it.assetId == outfitFolderId })
                assertTrue(
                    "AISv3 outfit replacement must not send UDP LinkInventoryItem or RemoveInventoryItem",
                    sim.received.none { it == Msg.LinkInventoryItem || it == Msg.RemoveInventoryItem },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun customOutfitFoldersAreMutableWhileSystemFoldersRemainProtected(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val login = buildLogin(sim, "http://sim.test/seed").copy(
                    inventorySkeleton = skeletonFolders() + InventoryFolder(
                        id = outfitFolderId,
                        parentId = myOutfitsId,
                        name = "Winter Casual",
                        typeDefault = 47,
                        version = 1,
                    ),
                )
                session.connect(login)
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val state = session.inventory.value
                assertFalse("User outfit folder (typeDefault=47) must be mutable", state.isProtectedFolder(outfitFolderId))
                assertTrue("Current Outfit (46) must stay protected", state.isProtectedFolder(currentOutfitId))
                assertTrue("My Outfits (48) must stay protected", state.isProtectedFolder(myOutfitsId))

                session.renameInventoryFolderAsync(outfitFolderId, "Winter Formal")
                assertEquals("Winter Formal", session.inventory.value.folders[outfitFolderId]?.name)

                session.moveInventoryFolderAsync(outfitFolderId, userFolderId)
                assertEquals(userFolderId, session.inventory.value.folders[outfitFolderId]?.parentId)

                session.removeInventoryFolderAsync(outfitFolderId)
                assertNull(session.inventory.value.folders[outfitFolderId])
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cachedInventoryRepositoryTripsCircuitBreakerOnAisError(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, aisWebDavStatusOverride = 500, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                // First mutation attempts AISv3, gets 500, falls back to UDP, and trips circuit breaker.
                session.moveInventoryFolderAsync(childFolderId, rootId)
                eventually { sim.received.firstOrNull { it == Msg.MoveInventoryFolder } }
                val aisCountAfterFirst = calls.count { it.url.startsWith("http://sim.test/ais/") }
                assertEquals(1, aisCountAfterFirst)

                // Second mutation must go straight to UDP without retrying the broken AISv3 endpoint.
                session.renameInventoryFolderAsync(childFolderId, "UDP Direct Rename")
                eventually { sim.received.firstOrNull { it == Msg.UpdateInventoryFolder } }
                val aisCountAfterSecond = calls.count { it.url.startsWith("http://sim.test/ais/") }
                assertEquals(
                    "Cached repository must not retry AISv3 in the same region after tripping",
                    1,
                    aisCountAfterSecond,
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchInventoryFolderFallsBackToUdpWhenCapMissingOrHttpFails(): Unit = runBlocking {
        // 1. FetchInventoryDescendents2 capability is absent -> falls back to UDP FetchInventoryDescendents
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val http = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
                    override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = if (url == "http://sim.test/seed") {
                        HttpResponse(200, Llsd.toXml(emptyMap<String, String>()).toByteArray())
                    } else {
                        HttpResponse(404, ByteArray(0))
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                delay(150)

                val udpChildFolder = InventoryFolder(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000123"),
                    parentId = userFolderId,
                    name = "UDP Subfolder",
                    typeDefault = -1,
                    version = 1,
                )
                val udpItem = InventoryItem(
                    id = UUID.fromString("10000000-0000-4000-8000-000000000123"),
                    parentId = userFolderId,
                    name = "UDP Notecard",
                    assetType = 7,
                    invType = 7,
                    description = "Fetched over UDP",
                    assetId = UUID.fromString("20000000-0000-4000-8000-000000000123"),
                )
                val responder = scope.launch {
                    eventually { sim.received.firstOrNull { it == Msg.FetchInventoryDescendents } }
                    sim.inject(
                        Messages.inventoryDescendents(
                            folderId = userFolderId,
                            ownerId = sim.agent,
                            version = 2,
                            descendents = 2,
                            folders = listOf(udpChildFolder),
                            items = listOf(udpItem),
                        ),
                    )
                }

                session.fetchInventoryFolder(userFolderId)
                responder.join()
                assertTrue(userFolderId in session.inventory.value.loaded)
                assertEquals("UDP Subfolder", session.inventory.value.folders[udpChildFolder.id]?.name)
                assertEquals(listOf("UDP Notecard"), session.inventory.value.items[userFolderId].orEmpty().map { it.name })
            } finally {
                scope.cancel()
            }
        }

        // 2. FetchInventoryDescendents2 returns HTTP 500 -> falls back to UDP FetchInventoryDescendents
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val http = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(500, ByteArray(0))
                    override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when (url) {
                        "http://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to "http://sim.test/inv")).toByteArray(),
                        )

                        "http://sim.test/inv" -> HttpResponse(500, "Internal Server Error".toByteArray())

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }

                val udpItem = InventoryItem(
                    id = UUID.fromString("10000000-0000-4000-8000-000000000456"),
                    parentId = notecardsId,
                    name = "Fallback Note",
                    assetType = 7,
                    invType = 7,
                    description = "From UDP fallback",
                    assetId = UUID.fromString("20000000-0000-4000-8000-000000000456"),
                )
                val responder = scope.launch {
                    eventually { sim.received.firstOrNull { it == Msg.FetchInventoryDescendents } }
                    sim.inject(
                        Messages.inventoryDescendents(
                            folderId = notecardsId,
                            ownerId = sim.agent,
                            version = 3,
                            descendents = 1,
                            folders = emptyList(),
                            items = listOf(udpItem),
                        ),
                    )
                }

                session.fetchInventoryFolder(notecardsId)
                responder.join()
                assertEquals(listOf("Fallback Note"), session.inventory.value.items[notecardsId].orEmpty().map { it.name })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsBatchesCofLinksIntoSingleAisPost(): Unit = runBlocking {
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000091")
        val itemIds = (1..5).map { UUID.fromString("50000000-0000-4000-8000-0000000004%02x".format(it)) }
        val folders = skeletonFolders() + InventoryFolder(shoppingFolderId, rootId, "New Gear", -1, 1)
        val calls = CopyOnWriteArrayList<RecordedHttpCall>()
        val baseHttp = buildTestHttp(includeAis = true, calls = calls)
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
                if (url == "http://sim.test/inv") {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                    if (folderId == shoppingFolderId) {
                        calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                        val items = itemIds.mapIndexed { idx, id ->
                            mapOf(
                                "item_id" to id,
                                "parent_id" to shoppingFolderId,
                                "name" to "Gear $idx",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.fromString("60000000-0000-4000-8000-0000000004%02x".format(idx + 1)),
                            )
                        }
                        val resp = mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to shoppingFolderId,
                                    "owner_id" to UUID(0, 1),
                                    "version" to 1,
                                    "descendents" to items.size,
                                    "categories" to emptyList<Any>(),
                                    "items" to items,
                                ),
                            ),
                        )
                        return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                    }
                }
                if (method == "POST" && url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=")) {
                    calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                    return HttpResponse(201, Llsd.toXml(mapOf("_embedded" to mapOf("links" to emptyMap<String, Any>()))).toByteArray(Charsets.UTF_8))
                }
                return baseHttp.request(method, url, body, contentType, headers, timeoutMs)
            }
        }

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed").copy(inventorySkeleton = folders))
                eventually { session.capabilities.value["InventoryAPIv3"] }
                session.fetchInventoryFolder(shoppingFolderId)
                session.fetchInventoryFolder(currentOutfitId)

                val count = session.wearFolderOutfitItems(shoppingFolderId)
                assertEquals(5, count)

                val postCall = eventually {
                    calls.firstOrNull { it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=") }
                }
                delay(50)
                val allPosts = calls.filter { it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=") }
                assertEquals("wearFolderOutfitItems must batch all 5 COF links into 1 POST", 1, allPosts.size)
                assertEquals(AisClient.CONTENT_TYPE_LLSD_XML, postCall.contentType)
                val postedLinks = Llsd.parseXml(postCall.body!!).asLlsdMap()!!["links"].asLlsdList()!!
                assertEquals(5, postedLinks.size)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun createInventoryLinkUsesAisV3AndFallsBackToUdpAndRejectsLinks(): Unit = runBlocking {
        // 1. AISv3 path
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverLinkId = UUID.fromString("10000000-0000-4000-8000-000000000077")
                val baseHttp = buildTestHttp(includeAis = true, calls = calls)
                val http = object : Http by baseHttp {
                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        if (method == "POST" && url.startsWith("http://sim.test/ais/category/$userFolderId?tid=")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            return HttpResponse(
                                201,
                                """{"_embedded":{"links":[{"item_id":"$serverLinkId","target_id":"$notecardItemId"}]}}"""
                                    .toByteArray(Charsets.UTF_8),
                            )
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.fetchInventoryFolder(notecardsId)
                val linkId = session.createInventoryLinkAsync(notecardItemId, userFolderId)
                assertEquals(serverLinkId, linkId)
                val createdLink = session.inventory.value.items[userFolderId].orEmpty().firstOrNull { it.id == serverLinkId }
                assertNotNull("Expected link item in destination folder", createdLink)
                assertEquals(24, createdLink!!.assetType)
                assertEquals(notecardItemId, createdLink.assetId)
                assertEquals("Welcome Guide", createdLink.name)
                assertTrue("AISv3 link creation must not send UDP LinkInventoryItem", Msg.LinkInventoryItem !in sim.received)

                // Linking to an existing link must be rejected
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { session.createInventoryLinkAsync(serverLinkId, rootId) }
                }
            } finally {
                scope.cancel()
            }
        }

        // 2. UDP fallback path when AISv3 returns 405
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, aisWebDavStatusOverride = 405, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.fetchInventoryFolder(notecardsId)
                val linkId = session.createInventoryLinkAsync(notecardItemId, userFolderId)
                assertNotEquals("Link item must have a distinct UUID from source item", notecardItemId, linkId)
                val createdLink = session.inventory.value.items[userFolderId].orEmpty().firstOrNull { it.id == linkId }
                assertNotNull(createdLink)
                assertEquals(24, createdLink!!.assetType)
                assertEquals(notecardItemId, createdLink.assetId)
                eventually { sim.received.firstOrNull { it == Msg.LinkInventoryItem } }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun localGridServerPersistsUdpInventoryMutationsInLocalFolderTree(): Unit = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("linkpoint-local-inv-mutations").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            app.linkpoint.core.sim.LocalGridServer(
                storageFile = dir.resolve("residents.properties"),
                advertisedHost = "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
            ).use { server ->
                server.start()
                val http = app.linkpoint.core.net.UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val grid = app.linkpoint.core.login.Grid("local", "Local Region", server.endpoint.loginUrl)
                val login = app.linkpoint.core.login.LoginClient.login(
                    http,
                    app.linkpoint.core.login.LoginRequest(grid, "Ada Resident", "local", deviceId = "test-device"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }

                val localRoot = session.inventory.value.rootId!!
                val notecardsFolder = session.inventory.value.folders.values.first { it.name == "Notecards" }
                session.fetchInventoryFolder(localRoot)
                session.fetchInventoryFolder(notecardsFolder.id)
                val starterNote = session.inventory.value.items[notecardsFolder.id]!!.first { it.name == "Welcome" }

                // Create, rename, move item into new folder, then re-fetch from LocalGridServer to confirm persistence.
                val createdFolderId = session.createInventoryFolderAsync(localRoot, "Local Projects")
                session.renameInventoryFolderAsync(createdFolderId, "Local Archive")
                session.moveInventoryItemAsync(starterNote.id, createdFolderId, "Archived Welcome")

                // Allow reliable UDP packets to be processed by LocalGridServer before re-fetching.
                eventuallySuspend {
                    session.fetchInventoryFolder(localRoot)
                    session.inventory.value.folders[createdFolderId]?.takeIf { it.name == "Local Archive" }
                }
                eventuallySuspend {
                    session.fetchInventoryFolder(createdFolderId)
                    session.inventory.value.items[createdFolderId].orEmpty()
                        .firstOrNull { it.id == starterNote.id && it.name == "Archived Welcome" }
                }

                // Delete folder and confirm LocalGridServer removed it from root children.
                session.removeInventoryFolderAsync(createdFolderId)
                eventuallySuspend {
                    session.fetchInventoryFolder(localRoot)
                    if (session.inventory.value.folders[createdFolderId] == null) true else null
                }
                session.logout()
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun wearOutfitFolderFallsBackToSequentialUdpWhenAisIsAbsentOrReturns405(): Unit = runBlocking {
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000092")
        val staleLinkId = UUID.fromString("30000000-0000-4000-8000-000000000501")
        val staleTargetId = UUID.fromString("40000000-0000-4000-8000-000000000501")
        val newItemIds = (1..3).map { UUID.fromString("50000000-0000-4000-8000-0000000005%02x".format(it)) }
        val newTargetIds = (1..3).map { UUID.fromString("60000000-0000-4000-8000-0000000005%02x".format(it)) }
        val folders = skeletonFolders() + InventoryFolder(outfitFolderId, myOutfitsId, "UDP Outfit", -1, 1)

        suspend fun runCase(includeAis: Boolean, aisStatusOverride: Int?): List<UUID> {
            FakeSim().use { sim ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                    val baseHttp = buildTestHttp(
                        includeAis = includeAis,
                        aisWebDavStatusOverride = aisStatusOverride,
                        calls = calls,
                    )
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
                            if (url == "http://sim.test/inv") {
                                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                                if (folderId == currentOutfitId || folderId == outfitFolderId) {
                                    calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                                    val items = if (folderId == currentOutfitId) {
                                        listOf(
                                            mapOf(
                                                "item_id" to staleLinkId,
                                                "parent_id" to currentOutfitId,
                                                "name" to "Old HUD",
                                                "type" to 24,
                                                "inv_type" to 6,
                                                "flags" to 0,
                                                "asset_id" to staleTargetId,
                                            ),
                                        )
                                    } else {
                                        newItemIds.mapIndexed { idx, id ->
                                            mapOf(
                                                "item_id" to id,
                                                "parent_id" to outfitFolderId,
                                                "name" to "New Attachment $idx",
                                                "type" to 24,
                                                "inv_type" to 6,
                                                "flags" to 0,
                                                "asset_id" to newTargetIds[idx],
                                            )
                                        }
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
                                    return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                                }
                            }
                            return baseHttp.request(method, url, body, contentType, headers, timeoutMs)
                        }
                    }
                    val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                    session.connect(buildLogin(sim, "http://sim.test/seed").copy(inventorySkeleton = folders))
                    eventually { session.capabilities.value["FetchInventoryDescendents2"] }

                    assertTrue(session.wearOutfitFolder(outfitFolderId, replace = true))
                    eventually {
                        sim.received.count { it == Msg.RemoveInventoryItem }.takeIf { it >= 1 }
                    }
                    eventually {
                        sim.received.count { it == Msg.LinkInventoryItem }.takeIf { it >= newItemIds.size + 1 }
                    }
                    assertEquals(1, sim.received.count { it == Msg.RemoveInventoryItem })
                    assertEquals(newItemIds.size + 1, sim.received.count { it == Msg.LinkInventoryItem })
                    return session.inventory.value.items[currentOutfitId].orEmpty().mapNotNull { it.assetId }
                } finally {
                    scope.cancel()
                }
            }
        }

        val expectedTargets = newTargetIds + outfitFolderId
        assertEquals(expectedTargets, runCase(includeAis = false, aisStatusOverride = null))
        assertEquals(expectedTargets, runCase(includeAis = true, aisStatusOverride = 405))
        assertEquals(expectedTargets, runCase(includeAis = true, aisStatusOverride = 501))
    }

    @Test
    fun restoreFromTrashMovesItemsToDefaultFolderAndFoldersToRootOrMyOutfits(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val http = buildTestHttp(includeAis = true, calls = calls)
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val login = buildLogin(sim, "http://sim.test/seed").copy(
                    inventorySkeleton = skeletonFolders() + InventoryFolder(
                        id = outfitFolderId,
                        parentId = myOutfitsId,
                        name = "Summer Look",
                        typeDefault = 47,
                        version = 1,
                    ),
                )
                session.connect(login)
                eventually { session.capabilities.value["InventoryAPIv3"] }

                session.fetchInventoryFolder(notecardsId)

                // Restoring a non-trashed item must fail
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking { session.restoreFromTrashAsync(notecardItemId) }
                }

                // Trash and restore notecard -> returns to Notecards (typeDefault == 7)
                session.trashInventoryItemAsync(notecardItemId)
                assertTrue(session.inventory.value.isItemInTrash(session.inventory.value.findItem(notecardItemId)!!))
                val restoredItemDest = session.restoreFromTrashAsync(notecardItemId)
                assertEquals(notecardsId, restoredItemDest)
                assertEquals(notecardsId, session.inventory.value.findItem(notecardItemId)?.parentId)
                assertFalse(session.inventory.value.isItemInTrash(session.inventory.value.findItem(notecardItemId)!!))

                // Trash and restore custom outfit folder -> returns to My Outfits (typeDefault == 48)
                session.trashInventoryFolderAsync(outfitFolderId)
                assertTrue(session.inventory.value.isFolderInTrash(outfitFolderId))
                val restoredOutfitDest = session.restoreFolderFromTrashAsync(outfitFolderId)
                assertEquals(myOutfitsId, restoredOutfitDest)
                assertEquals(myOutfitsId, session.inventory.value.folders[outfitFolderId]?.parentId)

                // Trash and restore regular folder -> returns to rootId
                session.trashInventoryFolderAsync(userFolderId)
                assertTrue(session.inventory.value.isFolderInTrash(userFolderId))
                val restoredFolderDest = session.restoreFolderFromTrashAsync(userFolderId)
                assertEquals(rootId, restoredFolderDest)
                assertEquals(rootId, session.inventory.value.folders[userFolderId]?.parentId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultBatches35WornItemsInSingleAisPostAndUpdatesCof(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f1")
                val wornItemIds = (1..35).map { UUID.fromString("30000000-0000-4000-8000-0000000000%02x".format(it)) }
                val cofLinkIds = (1..35).map { UUID.fromString("31000000-0000-4000-8000-0000000000%02x".format(it)) }
                val baseHttp = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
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
                        if (url == "http://sim.test/inv") {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                            val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                            if (folderId == currentOutfitId) {
                                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                                val items = wornItemIds.mapIndexed { idx, targetId ->
                                    mapOf(
                                        "item_id" to cofLinkIds[idx],
                                        "parent_id" to currentOutfitId,
                                        "name" to "Worn Item $idx",
                                        "type" to 24,
                                        "inv_type" to 6,
                                        "flags" to 0,
                                        "asset_id" to targetId,
                                    )
                                }
                                val resp = mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to currentOutfitId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to items.size,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                )
                                return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                            }
                        }
                        if (method == "POST" && url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            val parsed = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap()
                            val reqLinks = parsed?.get("links").asLlsdList().orEmpty()
                            val embeddedLinks = LinkedHashMap<String, Any>()
                            for (entry in reqLinks) {
                                val linkedId = entry.asLlsdMap()?.get("linked_id") ?: continue
                                val newLinkId = UUID.randomUUID()
                                embeddedLinks[newLinkId.toString()] = mapOf(
                                    "item_id" to newLinkId,
                                    "linked_id" to linkedId,
                                )
                            }
                            val respXml = Llsd.toXml(
                                mapOf(
                                    "category_id" to serverFolderId,
                                    "_embedded" to mapOf("links" to embeddedLinks),
                                ),
                            )
                            return HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val result = session.saveCurrentOutfitResult("Batched 35")

                assertTrue("Expected SaveOutfitResult.Success, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(serverFolderId, success.folderId)
                assertEquals("Batched 35", success.outfitName)
                assertEquals(35, success.linkedItemCount)
                assertEquals(0, success.unconfirmedItemCount)
                assertTrue(success.cofUpdated)

                val itemLinkPosts = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")
                }
                assertEquals("35 worn items must be sent in a single AISv3 batch POST", 1, itemLinkPosts.size)
                val sentLinks = Llsd.parseXml(itemLinkPosts.single().body.orEmpty().toByteArray())
                    .asLlsdMap()?.get("links").asLlsdList().orEmpty()
                assertEquals(35, sentLinks.size)

                val cofLinkPosts = calls.filter {
                    it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=")
                }
                assertEquals("Expected 1 COF base outfit update POST", 1, cofLinkPosts.size)
                val cofFolderLinks = session.inventory.value.items[currentOutfitId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(1, cofFolderLinks.size)
                assertEquals(serverFolderId, cofFolderLinks.single().assetId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultRollsBackEmptyFolderOnTotalFailureAndPreservesCofBaseOutfit(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f2")
                val priorOutfitId = UUID.fromString("00000000-0000-4000-8000-0000000000e2")
                val priorBaseLinkId = UUID.fromString("32000000-0000-4000-8000-0000000000e2")
                val baseHttp = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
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
                        if (url == "http://sim.test/inv") {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                            val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                            if (folderId == currentOutfitId) {
                                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                                val items = listOf(
                                    mapOf(
                                        "item_id" to wornItemId,
                                        "parent_id" to currentOutfitId,
                                        "name" to "Worn Shirt",
                                        "type" to 5,
                                        "inv_type" to 18,
                                        "flags" to 0,
                                        "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000003"),
                                    ),
                                    mapOf(
                                        "item_id" to priorBaseLinkId,
                                        "parent_id" to currentOutfitId,
                                        "name" to "Prior Outfit",
                                        "type" to ViewerSession.AT_LINK_FOLDER,
                                        "inv_type" to 8,
                                        "flags" to 0,
                                        "asset_id" to priorOutfitId,
                                    ),
                                )
                                val resp = mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to currentOutfitId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to items.size,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                )
                                return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                            }
                        }
                        if (method == "POST" && url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            return HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val result = session.saveCurrentOutfitResult("Broken Save")

                assertTrue("Expected SaveOutfitResult.Failed, got $result", result is SaveOutfitResult.Failed)
                val failed = result as SaveOutfitResult.Failed
                assertTrue("Expected rollback to succeed", failed.rolledBack)
                assertTrue(failed.reason.contains("403"))

                // Empty folder must be purged and deleted from server and local inventory.
                assertNull("Rolled-back folder must not remain in local inventory", session.inventory.value.folders[serverFolderId])
                assertTrue(
                    "Expected AISv3 DELETE on rolled-back folder",
                    calls.any { it.method == "DELETE" && it.url == "http://sim.test/ais/category/$serverFolderId" },
                )

                // Existing COF AT_LINK_FOLDER must be preserved and no new COF link POST sent.
                assertTrue(
                    "COF must not be updated when outfit save fails",
                    calls.none { it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=") },
                )
                val cofFolderLinks = session.inventory.value.items[currentOutfitId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(1, cofFolderLinks.size)
                assertEquals(priorOutfitId, cofFolderLinks.single().assetId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultDoesNotThrowWhenRollbackAlsoFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f3")
                val baseHttp = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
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
                        if (url.startsWith("http://sim.test/ais/category/$serverFolderId")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            return HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val result = session.saveCurrentOutfitResult("Rollback Fails")

                assertTrue("Expected SaveOutfitResult.Failed, got $result", result is SaveOutfitResult.Failed)
                val failed = result as SaveOutfitResult.Failed
                assertFalse("Rollback failure must set rolledBack=false without throwing", failed.rolledBack)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultReportsPartialFailureWithoutUpdatingCofBaseOutfit(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f4")
                val wornItemIds = (1..5).map { UUID.fromString("33000000-0000-4000-8000-0000000000%02x".format(it)) }
                val cofLinkIds = (1..5).map { UUID.fromString("34000000-0000-4000-8000-0000000000%02x".format(it)) }
                val baseHttp = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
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
                        if (url == "http://sim.test/inv") {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                            val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                            if (folderId == currentOutfitId) {
                                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                                val items = wornItemIds.mapIndexed { idx, targetId ->
                                    mapOf(
                                        "item_id" to cofLinkIds[idx],
                                        "parent_id" to currentOutfitId,
                                        "name" to "Item $idx",
                                        "type" to 24,
                                        "inv_type" to 6,
                                        "flags" to 0,
                                        "asset_id" to targetId,
                                    )
                                }
                                val resp = mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to currentOutfitId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to items.size,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                )
                                return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                            }
                        }
                        if (method == "POST" && url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            // Confirm only 3 of the 5 links.
                            val embeddedLinks = LinkedHashMap<String, Any>()
                            for (targetId in wornItemIds.take(3)) {
                                val newLinkId = UUID.randomUUID()
                                embeddedLinks[newLinkId.toString()] = mapOf(
                                    "item_id" to newLinkId,
                                    "linked_id" to targetId,
                                )
                            }
                            val respXml = Llsd.toXml(
                                mapOf(
                                    "category_id" to serverFolderId,
                                    "_embedded" to mapOf("links" to embeddedLinks),
                                ),
                            )
                            return HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val result = session.saveCurrentOutfitResult("Partial Look")

                assertTrue("Expected SaveOutfitResult.PartialFailure, got $result", result is SaveOutfitResult.PartialFailure)
                val partial = result as SaveOutfitResult.PartialFailure
                assertEquals(serverFolderId, partial.folderId)
                assertEquals("Partial Look", partial.outfitName)
                assertEquals(3, partial.linkedItemCount)
                assertEquals(2, partial.failedItemCount)
                assertNotNull("Partial folder must remain so user can inspect or delete it", session.inventory.value.folders[serverFolderId])
                assertTrue(
                    "COF base outfit must not be updated on partial failure",
                    calls.none { it.method == "POST" && it.url.startsWith("http://sim.test/ais/category/$currentOutfitId?tid=") },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultAcceptsEmptyBody2xxAisResponseWithoutFalseFailure(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val serverFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f5")
                val baseHttp = buildTestHttp(
                    includeAis = true,
                    calls = calls,
                    aisCreatedFolderId = serverFolderId,
                )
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
                        if (method == "POST" && url.startsWith("http://sim.test/ais/category/$serverFolderId?tid=")) {
                            calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                            return HttpResponse(201, ByteArray(0))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(buildLogin(sim, "http://sim.test/seed"))
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val result = session.saveCurrentOutfitResult("Empty 2xx Outfit")

                assertTrue("Empty-body 2xx AISv3 response must succeed, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(1, success.linkedItemCount)
                assertEquals(1, success.unconfirmedItemCount)
                assertFalse("Saved folder must be marked unloaded so next open refreshes links", serverFolderId in session.inventory.value.loaded)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun deleteInventoryFolderResultRemovesMatchingCofBaseOutfitLink(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val calls = CopyOnWriteArrayList<RecordedHttpCall>()
                val activeOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f6")
                val activeOutfitCofLinkId = UUID.fromString("35000000-0000-4000-8000-0000000000f6")
                val baseHttp = buildTestHttp(includeAis = true, calls = calls)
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
                        if (url == "http://sim.test/inv") {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                            val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                            if (folderId == currentOutfitId) {
                                calls += RecordedHttpCall(method, url, body?.toString(Charsets.UTF_8), contentType, headers)
                                val items = listOf(
                                    mapOf(
                                        "item_id" to wornItemId,
                                        "parent_id" to currentOutfitId,
                                        "name" to "Worn Shirt",
                                        "type" to 5,
                                        "inv_type" to 18,
                                        "flags" to 0,
                                        "asset_id" to UUID.fromString("20000000-0000-4000-8000-000000000003"),
                                    ),
                                    mapOf(
                                        "item_id" to activeOutfitCofLinkId,
                                        "parent_id" to currentOutfitId,
                                        "name" to "Active Outfit",
                                        "type" to ViewerSession.AT_LINK_FOLDER,
                                        "inv_type" to 8,
                                        "flags" to 0,
                                        "asset_id" to activeOutfitFolderId,
                                    ),
                                )
                                val resp = mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to currentOutfitId,
                                            "owner_id" to UUID(0, 1),
                                            "version" to 1,
                                            "descendents" to items.size,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                )
                                return HttpResponse(200, Llsd.toXml(resp).toByteArray())
                            }
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val login = buildLogin(sim, "http://sim.test/seed").copy(
                    inventorySkeleton = skeletonFolders() + InventoryFolder(
                        id = activeOutfitFolderId,
                        parentId = myOutfitsId,
                        name = "Active Outfit",
                        typeDefault = 47,
                        version = 1,
                    ),
                )
                session.connect(login)
                eventually { session.capabilities.value["InventoryAPIv3"] }

                val deleteResult = session.deleteInventoryFolderResult(activeOutfitFolderId)

                assertTrue("Expected OutfitActionResult.Success, got $deleteResult", deleteResult is OutfitActionResult.Success)
                assertNull(session.inventory.value.folders[activeOutfitFolderId])
                assertTrue(
                    "Expected AISv3 DELETE for COF AT_LINK_FOLDER item",
                    calls.any { it.method == "DELETE" && it.url == "http://sim.test/ais/item/$activeOutfitCofLinkId" },
                )
                val remainingCofFolderLinks = session.inventory.value.items[currentOutfitId].orEmpty()
                    .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertTrue("Matching AT_LINK_FOLDER link must be removed from local COF state", remainingCofFolderLinks.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }
}
