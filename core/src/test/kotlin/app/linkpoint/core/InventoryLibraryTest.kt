package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.sim.LocalGridServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class InventoryLibraryTest {

    private fun baseLoginMap(agentId: UUID, rootId: UUID): MutableMap<String, Any?> = linkedMapOf(
        "login" to "true",
        "agent_id" to agentId.toString(),
        "session_id" to UUID.randomUUID().toString(),
        "secure_session_id" to UUID.randomUUID().toString(),
        "first_name" to "Ada",
        "last_name" to "Resident",
        "sim_ip" to "127.0.0.1",
        "sim_port" to 19001,
        "circuit_code" to 42,
        "region_x" to 256000,
        "region_y" to 256000,
        "inventory-root" to listOf(mapOf("folder_id" to rootId.toString())),
        "inventory-skeleton" to listOf(
            mapOf(
                "folder_id" to rootId.toString(),
                "parent_id" to UUID(0, 0).toString(),
                "name" to "My Inventory",
                "type_default" to 8,
                "version" to 1,
            ),
        ),
    )

    @Test
    fun loginParseResultPopulatesLibraryRootOwnerAndSkeletonForStandardListAndOpenSimString() {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val libSubId = UUID.randomUUID()

        val standardMap = baseLoginMap(agentId, rootId).apply {
            put("inventory-lib-root", listOf(mapOf("folder_id" to libRootId.toString())))
            put("inventory-lib-owner", listOf(mapOf("agent_id" to libOwnerId.toString())))
            put(
                "inventory-skel-lib",
                listOf(
                    mapOf(
                        "folder_id" to libRootId.toString(),
                        "parent_id" to UUID(0, 0).toString(),
                        "name" to "Library",
                        "type_default" to 8,
                        "version" to 1,
                    ),
                    mapOf(
                        "folder_id" to libSubId.toString(),
                        "parent_id" to libRootId.toString(),
                        "name" to "Clothing",
                        "type_default" to 5,
                        "version" to 1,
                    ),
                ),
            )
        }
        val standard = LoginClient.parseResult(standardMap)
        assertEquals(libRootId.toString(), standard.libraryRootId)
        assertEquals(libOwnerId.toString(), standard.libraryOwnerId)
        assertEquals(2, standard.librarySkeleton.size)
        assertEquals("Library", standard.librarySkeleton.first().name)
        assertEquals(libRootId, standard.librarySkeleton.last().parentId)

        // OpenSim compatibility: inventory-lib-owner sent as a plain string UUID.
        val openSimMap = baseLoginMap(agentId, rootId).apply {
            put("inventory-lib-root", libRootId.toString())
            put("inventory-lib-owner", libOwnerId.toString())
            put(
                "inventory-skel-lib",
                listOf(
                    mapOf(
                        "folder_id" to libRootId.toString(),
                        "parent_id" to UUID(0, 0).toString(),
                        "name" to "Library",
                        "type_default" to 8,
                        "version" to 1,
                    ),
                ),
            )
        }
        val openSim = LoginClient.parseResult(openSimMap)
        assertEquals(libRootId.toString(), openSim.libraryRootId)
        assertEquals(libOwnerId.toString(), openSim.libraryOwnerId)
        assertEquals(1, openSim.librarySkeleton.size)
    }

    @Test
    fun loginParseResultLeavesLibraryNullAndEmptyWhenAbsent() {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val parsed = LoginClient.parseResult(baseLoginMap(agentId, rootId))

        assertEquals(rootId.toString(), parsed.inventoryRootId)
        assertNull(parsed.libraryRootId)
        assertNull(parsed.libraryOwnerId)
        assertTrue(parsed.librarySkeleton.isEmpty())
    }

    @Test
    fun capsWantedIncludesLibraryFetchCaps() {
        assertTrue("FetchLib2" in Caps.WANTED)
        assertTrue("FetchLibDescendents2" in Caps.WANTED)
    }

    @Test
    fun inventoryStateIsolatesLibraryFromPersonalQueriesCountsAndDestinations() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000000105")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val personalItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
            parentId = objectsId,
            name = "Starter Crate",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
            creationDate = 1_700_000_000,
        )
        val libraryItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
            parentId = libClothingId,
            name = "Starter Jacket",
            assetType = 5,
            invType = 5,
            description = "",
            assetId = null,
            creationDate = 1_700_000_100,
            ownerId = libOwnerId,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                objectsId to listOf(personalItem),
                libClothingId to listOf(libraryItem),
            ),
            loaded = setOf(rootId, objectsId, libClothingId),
        )

        assertTrue(state.isLibraryFolder(libRootId))
        assertTrue(state.isLibraryFolder(libClothingId))
        assertFalse(state.isLibraryFolder(rootId))
        assertFalse(state.isLibraryFolder(objectsId))

        assertTrue(state.isLibraryItem(libraryItem))
        assertFalse(state.isLibraryItem(personalItem))

        assertTrue(state.isProtectedFolder(libRootId))
        assertTrue(state.isProtectedFolder(libClothingId))
        assertNotNull(state.destinationValidationError(libClothingId))
        assertFalse(state.eligibleMoveTargets().any { it.id == libRootId || it.id == libClothingId })

        // Personal queries & counts exclude Library folders and items.
        assertEquals(3, state.personalFolderCount())
        assertEquals(2, state.loadedPersonalFolderCount())
        assertEquals(1, state.unloadedFolderCount)
        assertEquals(listOf(personalItem), state.allLoadedItems())
        assertEquals(listOf(personalItem), state.searchItems("Starter"))
        assertEquals(listOf(personalItem), state.recentItems())
        assertFalse(state.searchFolders("Clothing").any { it.id == libClothingId })

        // Library helpers see Library entries and stop breadcrumbs at libraryRootId.
        assertEquals(listOf(libraryItem), state.allLoadedLibraryItems())
        assertEquals(listOf(libClothingId), state.searchLibraryFolders("Clothing").map { it.id })
        assertEquals(listOf(libRootId, libClothingId), state.folderBreadcrumbFolders(libClothingId).map { it.id })
        assertEquals(listOf(libClothingId), state.navigationPathTo(libClothingId))
    }

    @Test
    fun localGridServerLibraryFetchHttpFallbackUdpCopyCrawlAndWriteGuards() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-library-test").toFile()
        val server = LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).start()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val login = LoginClient.login(
                http,
                LoginRequest(
                    Grid("local", "Local Region", server.endpoint.loginUrl),
                    "Lib Tester",
                    "local",
                    deviceId = "lib-test-device",
                ),
            )
            assertEquals(LocalGridServer.LIBRARY_ROOT_ID.toString(), login.libraryRootId)
            assertEquals(LocalGridServer.LIBRARY_OWNER_ID.toString(), login.libraryOwnerId)
            assertTrue(login.librarySkeleton.size >= 3)

            session.connect(login)
            // State-driven wait on the two StateFlows the poll read, same combined
            // 5_000ms guard: wakes on the CONNECTED / capability emissions instead
            // of delay(25) polling, and labels the last state/caps on timeout.
            try {
                val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                    .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with FetchLibDescendents2 cap") { (state, caps) ->
                        state == ConnectionState.CONNECTED && "FetchLibDescendents2" in caps
                    }
            } catch (e: AssertionError) {
                throw AssertionError(
                    "session did not connect with FetchLibDescendents2 " +
                        "(state=${session.state.value}, caps=${session.capabilities.value.keys})",
                    e,
                )
            }
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            assertTrue("FetchLibDescendents2" in session.capabilities.value)
            assertTrue("FetchLib2" in session.capabilities.value)

            val libRoot = requireNotNull(session.inventory.value.libraryRootId)
            val libSubfolders = session.inventory.value.children(libRoot)
            assertTrue("Expected seeded Library subfolders", libSubfolders.size >= 3)
            val clothingLib = libSubfolders.first { it.name == "Clothing" }
            val notecardsLib = libSubfolders.first { it.name == "Notecards" }
            val texturesLib = libSubfolders.first { it.name == "Textures" }

            // 1. Background crawl must skip Library folders and exclude them from InventoryCrawlProgress.
            session.startInventoryCrawl()
            // totalFolders>0 cannot hold before the crawl publishes progress, and
            // isCrawling=false after that is terminal, so the Library-exclusion
            // assertions below see the finished crawl. Same 4_000ms guard.
            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 4_000L,
                what = "library-excluding crawl to finish",
            ) { it.totalFolders > 0 && !it.isCrawling }
            val crawlProgress = session.inventoryCrawlProgress.value
            assertEquals(session.inventory.value.personalFolderCount(), crawlProgress.totalFolders)
            assertFalse("Library root should not be auto-crawled", libRoot in session.inventory.value.loaded)
            assertFalse("Library subfolder should not be auto-crawled", clothingLib.id in session.inventory.value.loaded)
            session.stopInventoryCrawl()

            // 2. Fetch Library folder over HTTP FetchLibDescendents2.
            session.fetchInventoryFolder(clothingLib.id)
            assertTrue(clothingLib.id in session.inventory.value.loaded)
            val clothingItems = session.inventory.value.items[clothingLib.id].orEmpty()
            assertTrue("Expected Library Clothing items", clothingItems.isNotEmpty())
            val starterItem = clothingItems.first()

            // 3. Fetch Library item via FetchLib2.
            val fetchedItems = session.fetchInventoryItems(listOf(starterItem.id), forceRefresh = true)
            assertEquals(1, fetchedItems.size)
            assertEquals(starterItem.name, fetchedItems.single().name)

            // 4. Write guards reject mutations against Library folders and items.
            val personalObjects = session.inventory.value.children(requireNotNull(session.inventory.value.rootId))
                .first { it.name == "Objects" }
            assertThrowsIllegalArgument { session.createInventoryFolderAsync(clothingLib.id, "Blocked") }
            assertThrowsIllegalArgument { session.renameInventoryFolderAsync(clothingLib.id, "Blocked") }
            assertThrowsIllegalArgument { session.moveInventoryFolderAsync(clothingLib.id, personalObjects.id) }
            assertThrowsIllegalArgument { session.removeInventoryFolderAsync(clothingLib.id) }
            assertThrowsIllegalArgument { session.purgeInventoryFolderAsync(clothingLib.id) }
            assertThrowsIllegalArgument { session.renameInventoryItemAsync(starterItem.id, "Blocked") }
            assertThrowsIllegalArgument { session.moveInventoryItemAsync(starterItem.id, personalObjects.id) }
            assertThrowsIllegalArgument { session.removeInventoryItemAsync(starterItem.id) }
            assertThrowsIllegalArgument {
                session.updateInventoryItemPropertiesAsync(
                    starterItem.id,
                    InventoryItemPropertiesUpdate(description = "Blocked"),
                )
            }
            assertThrowsIllegalArgument { session.createNotecardAsync(clothingLib.id, "Blocked", "text") }
            assertThrowsIllegalArgument { session.createScriptAsync(clothingLib.id, "Blocked Script") }
            assertThrowsIllegalArgument {
                session.createWearableAsync(
                    wearableType = app.linkpoint.core.model.WearableType.SHIRT,
                    folderId = clothingLib.id,
                    name = "Blocked Shirt",
                )
            }

            // 5. Copy Library item into personal folder (sends oldAgentId = libraryOwnerId).
            session.copyInventoryItemAsync(starterItem.id, personalObjects.id)
            // Inventory StateFlow emission is the wakeup; same 3_000ms guard, with
            // the last inventory value in the timeout diagnostic.
            val _ = session.inventory.awaitState(
                timeoutMs = 3_000L,
                what = "copied Library item '${starterItem.name}' in personal Objects",
            ) { it.items[personalObjects.id].orEmpty().any { item -> item.name == starterItem.name } }
            assertTrue(
                "Copied Library item should appear in personal Objects folder",
                session.inventory.value.items[personalObjects.id].orEmpty().any { it.name == starterItem.name },
            )

            // 6. Fetch Library folder over HTTP fallback (FetchInventoryDescendents2) and UDP fallback.
            val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val capsFlow = capsField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>
            val originalCaps = capsFlow.value

            // Remove FetchLibDescendents2 -> falls back to FetchInventoryDescendents2 with libraryOwnerId.
            capsFlow.value = originalCaps - "FetchLibDescendents2"
            session.fetchInventoryFolder(notecardsLib.id)
            assertTrue(notecardsLib.id in session.inventory.value.loaded)
            assertTrue(
                "Expected Library Notecards items via FetchInventoryDescendents2 fallback",
                session.inventory.value.items[notecardsLib.id].orEmpty().isNotEmpty(),
            )

            // Remove both HTTP descendents caps -> falls back to UDP FetchInventoryDescendents with libraryOwnerId.
            capsFlow.value = originalCaps - "FetchLibDescendents2" - "FetchInventoryDescendents2"
            session.fetchInventoryFolder(texturesLib.id)
            assertTrue(texturesLib.id in session.inventory.value.loaded)
            assertTrue(
                "Expected Library Textures items via UDP fallback",
                session.inventory.value.items[texturesLib.id].orEmpty().isNotEmpty(),
            )
        } finally {
            session.logout()
            scope.cancel()
            server.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun fetchLibDescendents2SendsLibraryOwnerIdInLlsdPayload() = runBlocking {
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val itemId = UUID.fromString("20000000-0000-4000-8000-000000000099")
        val fakeHttp = FakeHttp { url, body ->
            when {
                url.endsWith("/fetchlibdesc") -> {
                    val xml = Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to libRootId.toString(),
                                    "owner_id" to libOwnerId.toString(),
                                    "version" to 2,
                                    "descendents" to 1,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to itemId.toString(),
                                            "parent_id" to libRootId.toString(),
                                            "name" to "Library Guide",
                                            "type" to 7,
                                            "inv_type" to 7,
                                            "asset_id" to UUID.randomUUID().toString(),
                                            "desc" to "Read-only guide",
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(fakeHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (stateField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

            val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>).value = InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                libraryOwnerId = libOwnerId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                ),
            )

            val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (capsField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>).value = mapOf(
                "FetchLibDescendents2" to "http://127.0.0.1:19999/fetchlibdesc",
                "FetchInventoryDescendents2" to "http://127.0.0.1:19999/fetchinvdesc",
            )

            session.fetchInventoryFolder(libRootId)

            val req = fakeHttp.requests.single { it.first.endsWith("/fetchlibdesc") }
            assertTrue("Payload must carry libraryOwnerId as owner_id", req.second.contains(libOwnerId.toString()))
            assertEquals(1, session.inventory.value.items[libRootId]?.size)
            assertEquals("Library Guide", session.inventory.value.items[libRootId]?.first()?.name)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun wearOutfitFolderResultCopiesLinkedLibraryWearableAttachmentAndGestureToDefaultFolders() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libSubfolderId = UUID.randomUUID()
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libShirtId = UUID.randomUUID()
        val libPantsId = UUID.randomUUID()
        val libHatId = UUID.randomUUID()
        val libWaveId = UUID.randomUUID()
        val personalSocksId = UUID.randomUUID()

        val copiedShirtId = UUID.randomUUID()
        val copiedPantsId = UUID.randomUUID()
        val copiedHatId = UUID.randomUUID()
        val copiedWaveId = UUID.randomUUID()
        val copiedIdsBySource = mapOf(
            libShirtId.toString() to copiedShirtId,
            libPantsId.toString() to copiedPantsId,
            libHatId.toString() to copiedHatId,
            libWaveId.toString() to copiedWaveId,
        )

        val ais = RecordingLibraryAis(
            onCopyItem = { itemId, _, _ -> copiedIdsBySource.getValue(itemId).toString() },
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = connectLibraryOutfitSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                gesturesId = gesturesId,
                myOutfitsId = myOutfitsId,
                personalOutfitId = personalOutfitId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                libSubfolderId = libSubfolderId,
                libOwnerId = libOwnerId,
                ais = ais,
            )
            try {
                val libShirt = InventoryItem(
                    id = libShirtId,
                    parentId = libOutfitId,
                    name = "Library Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                    ownerId = libOwnerId,
                )
                val libPants = InventoryItem(
                    id = libPantsId,
                    parentId = libSubfolderId,
                    name = "Library Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.PANTS.code,
                    ownerId = libOwnerId,
                )
                val libHat = InventoryItem(
                    id = libHatId,
                    parentId = libOutfitId,
                    name = "Library Hat",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                val libWave = InventoryItem(
                    id = libWaveId,
                    parentId = libOutfitId,
                    name = "Library Wave",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                val personalSocks = InventoryItem(
                    id = personalSocksId,
                    parentId = clothingId,
                    name = "Personal Socks",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SOCKS.code,
                )
                val shirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val hatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Library Hat",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )
                val waveLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Library Wave",
                    assetType = ViewerSession.AT_LINK,
                    invType = 20,
                    description = "",
                    assetId = libWaveId,
                )
                val subfolderLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Library Subfolder",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    description = "",
                    assetId = libSubfolderId,
                )
                val socksLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Personal Socks",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = personalSocksId,
                    flags = WearableType.SOCKS.code,
                )

                setLibraryTestInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to listOf(personalSocks),
                            personalOutfitId to listOf(shirtLink, hatLink, waveLink, subfolderLink, socksLink),
                            libOutfitId to listOf(libShirt, libHat, libWave),
                            libSubfolderId to listOf(libPants),
                        ),
                        loaded = setOf(
                            rootId,
                            cofId,
                            clothingId,
                            objectsId,
                            gesturesId,
                            myOutfitsId,
                            personalOutfitId,
                            libOutfitId,
                            libSubfolderId,
                        ),
                    ),
                )

                val result = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertEquals(5, (result as OutfitActionResult.Success).itemCount)

                // Personal outfit folder must NOT create a duplicate folder under My Outfits.
                assertTrue("Must not create folder under My Outfits for personal outfit", ais.createdFolders.isEmpty())

                // Each Library item copies into its default personal folder; personal items are not copied.
                val copiesBySource = ais.copiedItems.associate { (src, dest, _) -> src to dest }
                assertEquals(
                    mapOf(
                        libShirtId.toString() to clothingId.toString(),
                        libPantsId.toString() to clothingId.toString(),
                        libHatId.toString() to objectsId.toString(),
                        libWaveId.toString() to gesturesId.toString(),
                    ),
                    copiesBySource,
                )
                assertFalse("Personal item must not be copied", personalSocksId.toString() in copiesBySource)

                // Worn wearables and transmitted AgentIsNowWearing contain ONLY personal UUIDs.
                assertEquals(listOf(copiedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertEquals(listOf(copiedPantsId), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })
                assertEquals(listOf(personalSocksId), session.wornWearables.value[WearableType.SOCKS]?.map { it.itemId })

                val transmittedWearableIds = sim.awaitState(what = "AgentIsNowWearing with copied wearables") { f ->
                    f.packets.lastOrNull { it.first == Msg.AgentIsNowWearing }?.let { (_, body) ->
                        val r = WireReader(body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val count = r.u8()
                        List(count) { r.uuid().also { val _ = r.u8() } }
                            .filter { it != Messages.NULL_UUID }
                            .toSet()
                    }
                }
                assertEquals(setOf(copiedShirtId, copiedPantsId, personalSocksId), transmittedWearableIds)
                assertFalse(libShirtId in transmittedWearableIds)
                assertFalse(libPantsId in transmittedWearableIds)

                // Attachments rez ONLY personal copy UUID.
                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for copied hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { (_, body) ->
                            val r = WireReader(body)
                            val _ = r.uuid()
                            val _ = r.uuid()
                            val _ = r.uuid()
                            val _ = r.u8()
                            val _ = r.bool()
                            val count = r.u8()
                            List(count) {
                                val itemId = r.uuid()
                                val _ = r.uuid()
                                val _ = r.u8()
                                val _ = r.u32()
                                val _ = r.u32()
                                val _ = r.u32()
                                val _ = r.u32()
                                val _ = r.str1()
                                val _ = r.str1()
                                itemId
                            }
                        }
                }
                assertEquals(listOf(copiedHatId), rezzedIds)
                assertFalse(libHatId in rezzedIds)

                // Gestures activate ONLY personal copy UUID.
                val activatedGestureIds = sim.awaitState(what = "ActivateGestures for copied gesture") { f ->
                    f.packets.filter { it.first == Msg.ActivateGestures }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { (_, body) ->
                            val r = WireReader(body)
                            val _ = r.uuid()
                            val _ = r.uuid()
                            val _ = r.u32()
                            val count = r.u8()
                            List(count) {
                                val itemId = r.uuid()
                                val _ = r.uuid()
                                val _ = r.u32()
                                itemId
                            }
                        }
                }
                assertEquals(listOf(copiedWaveId), activatedGestureIds)
                assertFalse(libWaveId in activatedGestureIds)

                // COF item links contain ONLY personal UUIDs and base outfit link points to personalOutfitId.
                val linkedItemTargets = ais.createdLinks
                    .filter { it.assetType == ViewerSession.AT_LINK }
                    .map { it.targetId }
                    .toSet()
                assertEquals(
                    setOf(
                        copiedShirtId.toString(),
                        copiedPantsId.toString(),
                        personalSocksId.toString(),
                        copiedHatId.toString(),
                        copiedWaveId.toString(),
                    ),
                    linkedItemTargets,
                )
                val folderLinks = ais.createdLinks.filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(1, folderLinks.size)
                assertEquals(personalOutfitId.toString(), folderLinks.single().targetId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultSkipsNonCopyableAndFailedLibraryLinksWithoutCorruptingBodyParts() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libSubfolderId = UUID.randomUUID()
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val existingShapeId = UUID.randomUUID()
        val existingShapeAssetId = UUID.randomUUID()
        val existingWornShape = WornWearable(WearableType.SHAPE, existingShapeId, existingShapeAssetId, "My Shape")

        val noCopyLibShapeId = UUID.randomUUID()
        val failingLibShirtId = UUID.randomUUID()
        val personalPantsId = UUID.randomUUID()

        val ais = RecordingLibraryAis(
            onCopyItem = { _, _, _ -> throw IOException("Copy rejected by server") },
        )

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = connectLibraryOutfitSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                gesturesId = gesturesId,
                myOutfitsId = myOutfitsId,
                personalOutfitId = personalOutfitId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                libSubfolderId = libSubfolderId,
                libOwnerId = libOwnerId,
                ais = ais,
                initialWearables = mapOf(WearableType.SHAPE to listOf(existingWornShape)),
            )
            try {
                val noCopyLibShape = InventoryItem(
                    id = noCopyLibShapeId,
                    parentId = libOutfitId,
                    name = "No-Copy Library Shape",
                    assetType = 13,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHAPE.code,
                    ownerMask = 0,
                    ownerId = libOwnerId,
                )
                val failingLibShirt = InventoryItem(
                    id = failingLibShirtId,
                    parentId = libOutfitId,
                    name = "Failing Library Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                    ownerId = libOwnerId,
                )
                val personalPants = InventoryItem(
                    id = personalPantsId,
                    parentId = clothingId,
                    name = "Personal Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.PANTS.code,
                )
                val shapeLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "No-Copy Library Shape",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = noCopyLibShapeId,
                    flags = WearableType.SHAPE.code,
                )
                val shirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Failing Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = failingLibShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val pantsLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Personal Pants",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = personalPantsId,
                    flags = WearableType.PANTS.code,
                )

                // Part 1: mixed outfit skips non-copyable + failed Library items, keeps prior Shape, wears personal Pants.
                setLibraryTestInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to listOf(personalPants),
                            personalOutfitId to listOf(shapeLink, shirtLink, pantsLink),
                            libOutfitId to listOf(noCopyLibShape, failingLibShirt),
                        ),
                        loaded = setOf(
                            rootId,
                            cofId,
                            clothingId,
                            objectsId,
                            gesturesId,
                            myOutfitsId,
                            personalOutfitId,
                            libOutfitId,
                        ),
                    ),
                )

                val partialNotice = CompletableDeferred<ViewerNotice.Error>()
                val partialCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
                    val _ = partialNotice.complete(err)
                }
                val partialResult = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                val receivedPartial = withTimeout(5_000L) { partialNotice.await() }
                partialCollector.cancel()

                assertTrue("Expected Success for surviving personal item, got $partialResult", partialResult is OutfitActionResult.Success)
                assertEquals(1, (partialResult as OutfitActionResult.Success).itemCount)
                assertTrue("Expected skipped items notice, got ${receivedPartial.text}", receivedPartial.text.contains("Skipped 2 items"))
                assertEquals(listOf(existingShapeId), session.wornWearables.value[WearableType.SHAPE]?.map { it.itemId })
                assertEquals(listOf(personalPantsId), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })
                assertNull(session.wornWearables.value[WearableType.SHIRT])
                assertEquals(
                    setOf(personalPantsId.toString()),
                    ais.createdLinks.filter { it.assetType == ViewerSession.AT_LINK }.map { it.targetId }.toSet(),
                )

                // Part 2: outfit with ONLY a non-copyable Library item fails cleanly without mutating worn wearables.
                setLibraryTestInventory(
                    session,
                    session.inventory.value.copy(
                        items = session.inventory.value.items + (personalOutfitId to listOf(shapeLink)),
                    ),
                )
                val failNotice = CompletableDeferred<ViewerNotice.Error>()
                val failCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
                    val _ = failNotice.complete(err)
                }
                val failResult = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                val receivedFail = withTimeout(5_000L) { failNotice.await() }
                failCollector.cancel()

                assertTrue("Expected Failed when zero items remain, got $failResult", failResult is OutfitActionResult.Failed)
                assertTrue("Expected copy permission notice, got ${receivedFail.text}", receivedFail.text.contains("copy permission"))
                assertEquals(listOf(existingShapeId), session.wornWearables.value[WearableType.SHAPE]?.map { it.itemId })
                assertEquals(listOf(personalPantsId), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private class RecordingLibraryAis(
        private val onCopyItem: suspend (itemId: String, targetFolderId: String, newName: String) -> String = { _, _, _ ->
            UUID.randomUUID().toString()
        },
    ) : AisOperations {
        val createdFolders = CopyOnWriteArrayList<Triple<String, String, Int>>()
        val copiedItems = CopyOnWriteArrayList<Triple<String, String, String>>()
        val createdLinks = CopyOnWriteArrayList<CreatedLink>()

        data class CreatedLink(
            val folderId: String,
            val targetId: String,
            val assetType: Int,
            val invType: Int,
            val name: String,
            val description: String,
        )

        override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
            val _ = createdFolders.add(Triple(parentId, name, folderType))
            return UUID.randomUUID().toString()
        }
        override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
        override suspend fun deleteFolder(folderId: String): Boolean = true
        override suspend fun purgeFolder(folderId: String): Boolean = true
        override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
        override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
            val _ = copiedItems.add(Triple(itemId, targetFolderId, newName))
            return onCopyItem(itemId, targetFolderId, newName)
        }
        override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
        override suspend fun deleteItem(itemId: String): Boolean = true
        override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        override suspend fun createLink(
            folderId: String,
            targetId: String,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ): String {
            val _ = createdLinks.add(CreatedLink(folderId, targetId, assetType, invType, name, description))
            return UUID.randomUUID().toString()
        }

        override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
            createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setLibraryTestInventory(session: ViewerSession, state: InventoryState) {
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun connectLibraryOutfitSession(
        sim: FakeSim,
        scope: CoroutineScope,
        rootId: UUID,
        cofId: UUID,
        clothingId: UUID,
        objectsId: UUID,
        gesturesId: UUID,
        myOutfitsId: UUID,
        personalOutfitId: UUID,
        libRootId: UUID,
        libOutfitId: UUID,
        libSubfolderId: UUID,
        libOwnerId: UUID,
        ais: RecordingLibraryAis,
        initialWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    ): ViewerSession {
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = if (url.endsWith("/seed")) {
                HttpResponse(200, Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8))
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        val login = LoginResult(
            agentId = sim.agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = "",
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = sim.socket.localPort,
            seedCapability = "https://sim.test/seed",
            firstName = "Ava",
            lastName = "Tester",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = rootId.toString(),
            libraryRootId = libRootId.toString(),
            libraryOwnerId = libOwnerId.toString(),
            mfaHash = null,
            raw = emptyMap(),
            inventorySkeleton = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                InventoryFolder(gesturesId, rootId, "Gestures", 21, 1),
                InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                InventoryFolder(personalOutfitId, myOutfitsId, "Personal Mix", 47, 1),
            ),
            librarySkeleton = listOf(
                InventoryFolder(libRootId, null, "Library", 8, 1),
                InventoryFolder(libOutfitId, libRootId, "Starter Outfit", 5, 1),
                InventoryFolder(libSubfolderId, libRootId, "Library Subfolder", -1, 1),
            ),
        )
        session.connect(login)
        withTimeout(5_000L) {
            session.state.first { it == ConnectionState.CONNECTED }
            session.capabilities.first { "InventoryAPIv3" in it }
        }
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun copyItem(
                itemId: UUID,
                targetFolderId: UUID,
                newName: String,
                oldAgentId: UUID?,
            ): String = ais.copyItem(itemId.toString(), targetFolderId.toString(), newName)
        }
        val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource(packetSender = udpSender))
        ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }.set(session, repo)
        ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }.set(session, "https://sim.test/ais")
        session.wornWearablesStore.seedForTest(initialWearables, syncedFromServer = true)
        return session
    }

    @Test
    fun `startInventoryCrawl with includeLibrary fetches personal via FetchInventoryDescendents2 and Library via FetchLibDescendents2 after Trash`(): Unit = runBlocking {
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val clothingId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val outfitsId = UUID.fromString("10000000-0000-4000-8000-000000000003")
        val outfitAId = UUID.fromString("10000000-0000-4000-8000-000000000004")
        val trashId = UUID.fromString("10000000-0000-4000-8000-000000000005")
        val libRootId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val libClothingId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libStarterItemId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val missingTargetId = UUID.fromString("40000000-0000-4000-8000-000000009999")
        val validLibLinkId = UUID.fromString("40000000-0000-4000-8000-000000000010")
        val brokenLinkId = UUID.fromString("40000000-0000-4000-8000-000000000011")

        val fetchOrder = CopyOnWriteArrayList<Pair<String, UUID>>()
        val sim = FakeSim()
        val agentId = sim.agent
        val personalSkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(outfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(outfitAId, outfitsId, "Daily Outfit", 47, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
        )
        val librarySkeleton = listOf(
            InventoryFolder(libRootId, null, "Library", 8, 1),
            InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
        )
        val childrenByParent = (personalSkeleton + librarySkeleton)
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.endsWith("/seed")) {
                    val caps = mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/cap/fetch-inv",
                        "FetchLibDescendents2" to "https://sim.test/cap/fetch-lib",
                    )
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }
                if (url.endsWith("/cap/fetch-inv") || url.endsWith("/cap/fetch-lib")) {
                    val parsed = Llsd.parseXml(body!!.toString(Charsets.UTF_8)) as Map<*, *>
                    val requestedFolders = (parsed["folders"] as List<*>).map { entry ->
                        val m = entry as Map<*, *>
                        UUID.fromString(m["folder_id"].toString())
                    }
                    for (fid in requestedFolders) {
                        val _ = fetchOrder.add(url to fid)
                    }
                    val responseFolders = requestedFolders.map { fid ->
                        val categories = childrenByParent[fid].orEmpty().map { child ->
                            mapOf(
                                "category_id" to child.id,
                                "parent_id" to fid,
                                "name" to child.name,
                                "type_default" to child.typeDefault,
                                "version" to child.version,
                                "descendents" to -1,
                            )
                        }
                        val items = when (fid) {
                            outfitAId -> listOf(
                                mapOf(
                                    "item_id" to validLibLinkId,
                                    "parent_id" to outfitAId,
                                    "name" to "Starter Jacket Link",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "desc" to "",
                                    "asset_id" to libStarterItemId,
                                ),
                                mapOf(
                                    "item_id" to brokenLinkId,
                                    "parent_id" to outfitAId,
                                    "name" to "Deleted Hat Link",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "desc" to "",
                                    "asset_id" to missingTargetId,
                                ),
                            )

                            libClothingId -> listOf(
                                mapOf(
                                    "item_id" to libStarterItemId,
                                    "parent_id" to libClothingId,
                                    "name" to "Starter Jacket",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "desc" to "",
                                    "asset_id" to UUID.fromString("50000000-0000-4000-8000-000000000001"),
                                    "owner_id" to libOwnerId,
                                ),
                            )

                            else -> emptyList()
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to if (fid == libRootId || fid == libClothingId) libOwnerId else agentId,
                            "version" to 1,
                            "descendents" to categories.size + items.size,
                            "categories" to categories,
                            "items" to items,
                        )
                    }
                    val xml = Llsd.toXml(mapOf("folders" to responseFolders))
                    return HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Ava",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootId.toString(),
                libraryRootId = libRootId.toString(),
                libraryOwnerId = libOwnerId.toString(),
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = personalSkeleton,
                librarySkeleton = librarySkeleton,
            )
            session.connect(login)
            val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with caps") { (state, caps) ->
                    state == ConnectionState.CONNECTED && "FetchLibDescendents2" in caps
                }

            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = false,
                includeLibrary = true,
            )
            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "library-inclusive crawl to finish",
            ) { it.totalFolders == 7 && !it.isCrawling }

            val inv = session.inventory.value
            val progress = session.inventoryCrawlProgress.value
            assertEquals(0, inv.unloadedFolderCount)
            assertEquals(0, inv.unloadedLibraryFolderCount)
            assertEquals(7, progress.totalFolders)
            assertEquals(7, progress.loadedFolders)

            // Personal folders routed to FetchInventoryDescendents2; Library folders routed to FetchLibDescendents2.
            val personalCalls = fetchOrder.filter { (_, fid) -> !inv.isLibraryFolder(fid) }
            val libraryCalls = fetchOrder.filter { (_, fid) -> inv.isLibraryFolder(fid) }
            assertEquals(5, personalCalls.size)
            assertEquals(2, libraryCalls.size)
            assertTrue(personalCalls.all { (url, _) -> url == "https://sim.test/cap/fetch-inv" })
            assertTrue(libraryCalls.all { (url, _) -> url == "https://sim.test/cap/fetch-lib" })

            // Library folders are crawled strictly after personal Trash.
            val trashIdx = fetchOrder.indexOfFirst { (_, fid) -> fid == trashId }
            val firstLibIdx = fetchOrder.indexOfFirst { (_, fid) -> inv.isLibraryFolder(fid) }
            assertTrue("Expected Trash ($trashIdx) before first Library folder ($firstLibIdx)", trashIdx in 0 until firstLibIdx)

            // Broken-link scanner detects deleted target and never flags the valid Library target link.
            val broken = InventoryLinkScanner.findBrokenLinks(
                state = inv,
                scope = BrokenLinkScope.MY_OUTFITS,
                isCrawlComplete = true,
            )
            assertEquals(1, broken.size)
            assertEquals(brokenLinkId, broken.single().linkItem.id)
            assertEquals(BrokenLinkReason.TARGET_MISSING, broken.single().reason)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun `startInventoryCrawl with includeLibrary falls back to FetchInventoryDescendents2 when FetchLibDescendents2 is absent`(): Unit = runBlocking {
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val libRootId = UUID.fromString("20000000-0000-4000-8000-000000000101")
        val libClothingId = UUID.fromString("20000000-0000-4000-8000-000000000102")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val fetchedUrls = CopyOnWriteArrayList<Pair<String, UUID>>()
        val sim = FakeSim()
        val agentId = sim.agent
        val librarySkeleton = listOf(
            InventoryFolder(libRootId, null, "Library", 8, 1),
            InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
        )
        val childrenByParent = librarySkeleton.filter { it.parentId != null }.groupBy { it.parentId!! }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.endsWith("/seed")) {
                    val caps = mapOf("FetchInventoryDescendents2" to "https://sim.test/cap/fetch-inv")
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }
                if (url == "https://sim.test/cap/fetch-inv") {
                    val parsed = Llsd.parseXml(body!!.toString(Charsets.UTF_8)) as Map<*, *>
                    val requestedFolders = (parsed["folders"] as List<*>).map { entry ->
                        UUID.fromString((entry as Map<*, *>)["folder_id"].toString())
                    }
                    for (fid in requestedFolders) {
                        val _ = fetchedUrls.add(url to fid)
                    }
                    val responseFolders = requestedFolders.map { fid ->
                        val categories = childrenByParent[fid].orEmpty().map { child ->
                            mapOf(
                                "category_id" to child.id,
                                "parent_id" to fid,
                                "name" to child.name,
                                "type_default" to child.typeDefault,
                                "version" to child.version,
                                "descendents" to -1,
                            )
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to if (fid == libRootId || fid == libClothingId) libOwnerId else agentId,
                            "version" to 1,
                            "descendents" to categories.size,
                            "categories" to categories,
                            "items" to emptyList<Any>(),
                        )
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Ava",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootId.toString(),
                libraryRootId = libRootId.toString(),
                libraryOwnerId = libOwnerId.toString(),
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = listOf(InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                librarySkeleton = librarySkeleton,
            )
            session.connect(login)
            val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with FetchInventoryDescendents2") { (state, caps) ->
                    state == ConnectionState.CONNECTED && "FetchInventoryDescendents2" in caps
                }

            session.startInventoryCrawl(
                batchSize = 2,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = false,
                includeLibrary = true,
            )
            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "fallback library crawl to finish",
            ) { it.totalFolders == 3 && !it.isCrawling }

            assertEquals(0, session.inventory.value.unloadedFolderCount)
            assertEquals(0, session.inventory.value.unloadedLibraryFolderCount)
            assertEquals(setOf(rootId, libRootId, libClothingId), fetchedUrls.map { it.second }.toSet())
            assertTrue(fetchedUrls.all { it.first == "https://sim.test/cap/fetch-inv" })
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun `startInventoryCrawl escalates active default crawl in place to includeLibrary without cancelling in-flight wave`(): Unit = runBlocking {
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000201")
        val currentOutfitId = UUID.fromString("10000000-0000-4000-8000-000000000202")
        val clothingId = UUID.fromString("10000000-0000-4000-8000-000000000203")
        val trashId = UUID.fromString("10000000-0000-4000-8000-000000000204")
        val libRootId = UUID.fromString("20000000-0000-4000-8000-000000000201")
        val libClothingId = UUID.fromString("20000000-0000-4000-8000-000000000202")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val firstWaveEntered = CompletableDeferred<Unit>()
        val releaseFirstWave = CompletableDeferred<Unit>()
        val fetchOrder = CopyOnWriteArrayList<Pair<String, UUID>>()
        val sim = FakeSim()
        val agentId = sim.agent
        val personalSkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
        )
        val librarySkeleton = listOf(
            InventoryFolder(libRootId, null, "Library", 8, 1),
            InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
        )
        val childrenByParent = (personalSkeleton + librarySkeleton)
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.endsWith("/seed")) {
                    val caps = mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/cap/fetch-inv",
                        "FetchLibDescendents2" to "https://sim.test/cap/fetch-lib",
                    )
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }
                if (url.endsWith("/cap/fetch-inv") || url.endsWith("/cap/fetch-lib")) {
                    val parsed = Llsd.parseXml(body!!.toString(Charsets.UTF_8)) as Map<*, *>
                    val requestedFolders = (parsed["folders"] as List<*>).map { entry ->
                        UUID.fromString((entry as Map<*, *>)["folder_id"].toString())
                    }
                    for (fid in requestedFolders) {
                        val _ = fetchOrder.add(url to fid)
                    }
                    if (currentOutfitId in requestedFolders && firstWaveEntered.complete(Unit)) {
                        releaseFirstWave.await()
                    }
                    val responseFolders = requestedFolders.map { fid ->
                        val categories = childrenByParent[fid].orEmpty().map { child ->
                            mapOf(
                                "category_id" to child.id,
                                "parent_id" to fid,
                                "name" to child.name,
                                "type_default" to child.typeDefault,
                                "version" to child.version,
                                "descendents" to -1,
                            )
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to if (fid == libRootId || fid == libClothingId) libOwnerId else agentId,
                            "version" to 1,
                            "descendents" to categories.size,
                            "categories" to categories,
                            "items" to emptyList<Any>(),
                        )
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Ava",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootId.toString(),
                libraryRootId = libRootId.toString(),
                libraryOwnerId = libOwnerId.toString(),
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = personalSkeleton,
                librarySkeleton = librarySkeleton,
            )
            session.connect(login)
            val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with caps") { (state, caps) ->
                    state == ConnectionState.CONNECTED && "FetchLibDescendents2" in caps
                }

            // Start default pane-mount crawl (essentialOnly = null, includeLibrary = false).
            session.startInventoryCrawl(batchSize = 1, maxConcurrentBatches = 1, batchDelayMs = 0L)
            withTimeout(5_000L) { firstWaveEntered.await() }
            assertTrue(session.inventoryCrawlProgress.value.isCrawling)

            // Escalate active crawl in place (e.g. Wardrobe Hygiene / Link Manager).
            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = false,
                includeLibrary = true,
            )
            val _ = releaseFirstWave.complete(Unit)

            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "escalated library crawl to finish",
            ) { it.totalFolders == 6 && !it.isCrawling }

            val inv = session.inventory.value
            assertEquals(0, inv.unloadedFolderCount)
            assertEquals(0, inv.unloadedLibraryFolderCount)
            assertEquals(6, session.inventoryCrawlProgress.value.loadedFolders)
            assertEquals(
                "In-flight folder must not be cancelled and re-fetched during escalation",
                1,
                fetchOrder.count { (_, fid) -> fid == currentOutfitId },
            )
            val libraryCalls = fetchOrder.filter { (_, fid) -> inv.isLibraryFolder(fid) }
            assertEquals(setOf(libRootId, libClothingId), libraryCalls.map { it.second }.toSet())
            assertTrue(libraryCalls.all { (url, _) -> url == "https://sim.test/cap/fetch-lib" })
            assertTrue(
                "Expected queue rebuild for mid-crawl library escalation, was ${session.inventoryCrawlQueueRebuildCountForTest()}",
                session.inventoryCrawlQueueRebuildCountForTest() >= 2,
            )
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun `startInventoryCrawl escalates active essential-only crawl in place to all personal folders`(): Unit = runBlocking {
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000301")
        val currentOutfitId = UUID.fromString("10000000-0000-4000-8000-000000000302")
        val archiveId = UUID.fromString("10000000-0000-4000-8000-000000000303")
        val libRootId = UUID.fromString("20000000-0000-4000-8000-000000000301")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val firstWaveEntered = CompletableDeferred<Unit>()
        val releaseFirstWave = CompletableDeferred<Unit>()
        val fetchedIds = CopyOnWriteArrayList<UUID>()
        val sim = FakeSim()
        val agentId = sim.agent
        val personalSkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(archiveId, rootId, "Misc Archive", -1, 1),
        )
        val librarySkeleton = listOf(
            InventoryFolder(libRootId, null, "Library", 8, 1),
        )
        val childrenByParent = (personalSkeleton + librarySkeleton)
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.endsWith("/seed")) {
                    val caps = mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/cap/fetch-inv",
                        "FetchLibDescendents2" to "https://sim.test/cap/fetch-lib",
                    )
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }
                if (url.endsWith("/cap/fetch-inv") || url.endsWith("/cap/fetch-lib")) {
                    val parsed = Llsd.parseXml(body!!.toString(Charsets.UTF_8)) as Map<*, *>
                    val requestedFolders = (parsed["folders"] as List<*>).map { entry ->
                        UUID.fromString((entry as Map<*, *>)["folder_id"].toString())
                    }
                    val _ = fetchedIds.addAll(requestedFolders)
                    if (currentOutfitId in requestedFolders && firstWaveEntered.complete(Unit)) {
                        releaseFirstWave.await()
                    }
                    val responseFolders = requestedFolders.map { fid ->
                        val categories = childrenByParent[fid].orEmpty().map { child ->
                            mapOf(
                                "category_id" to child.id,
                                "parent_id" to fid,
                                "name" to child.name,
                                "type_default" to child.typeDefault,
                                "version" to child.version,
                                "descendents" to -1,
                            )
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to if (fid == libRootId) libOwnerId else agentId,
                            "version" to 1,
                            "descendents" to categories.size,
                            "categories" to categories,
                            "items" to emptyList<Any>(),
                        )
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Ava",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootId.toString(),
                libraryRootId = libRootId.toString(),
                libraryOwnerId = libOwnerId.toString(),
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = personalSkeleton,
                librarySkeleton = librarySkeleton,
            )
            session.connect(login)
            val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with caps") { (state, caps) ->
                    state == ConnectionState.CONNECTED && "FetchInventoryDescendents2" in caps
                }

            // Start an essential-only crawl; archiveId is ineligible until escalated.
            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = true,
                includeLibrary = false,
            )
            withTimeout(5_000L) { firstWaveEntered.await() }

            // Escalate to all personal folders (e.g. InventoryScreen unloaded-folder refresh).
            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = false,
                includeLibrary = false,
            )
            val _ = releaseFirstWave.complete(Unit)

            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "escalated personal crawl to finish",
            ) { it.loadedFolders == 3 && !it.isCrawling }

            assertTrue("Non-essential personal folder must be crawled after escalation", archiveId in session.inventory.value.loaded)
            assertFalse("Library folder must remain excluded when includeLibrary was not escalated", libRootId in fetchedIds)
            assertEquals(1, session.inventory.value.unloadedLibraryFolderCount)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    @Test
    fun `startInventoryCrawl does not narrow active wide crawl and resets scope on fresh crawl`(): Unit = runBlocking {
        val rootId = UUID.fromString("10000000-0000-4000-8000-000000000401")
        val currentOutfitId = UUID.fromString("10000000-0000-4000-8000-000000000402")
        val archiveId = UUID.fromString("10000000-0000-4000-8000-000000000403")
        val libRootId = UUID.fromString("20000000-0000-4000-8000-000000000401")
        val libExtraId = UUID.fromString("20000000-0000-4000-8000-000000000402")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val firstWaveEntered = CompletableDeferred<Unit>()
        val releaseFirstWave = CompletableDeferred<Unit>()
        val fetchedIds = CopyOnWriteArrayList<UUID>()
        val sim = FakeSim()
        val agentId = sim.agent
        val personalSkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(archiveId, rootId, "Misc Archive", -1, 1),
        )
        val librarySkeleton = listOf(
            InventoryFolder(libRootId, null, "Library", 8, 1),
        )
        val childrenByParent = (personalSkeleton + librarySkeleton)
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.endsWith("/seed")) {
                    val caps = mapOf(
                        "FetchInventoryDescendents2" to "https://sim.test/cap/fetch-inv",
                        "FetchLibDescendents2" to "https://sim.test/cap/fetch-lib",
                    )
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }
                if (url.endsWith("/cap/fetch-inv") || url.endsWith("/cap/fetch-lib")) {
                    val parsed = Llsd.parseXml(body!!.toString(Charsets.UTF_8)) as Map<*, *>
                    val requestedFolders = (parsed["folders"] as List<*>).map { entry ->
                        UUID.fromString((entry as Map<*, *>)["folder_id"].toString())
                    }
                    val _ = fetchedIds.addAll(requestedFolders)
                    if (currentOutfitId in requestedFolders && firstWaveEntered.complete(Unit)) {
                        releaseFirstWave.await()
                    }
                    val responseFolders = requestedFolders.map { fid ->
                        val categories = childrenByParent[fid].orEmpty().map { child ->
                            mapOf(
                                "category_id" to child.id,
                                "parent_id" to fid,
                                "name" to child.name,
                                "type_default" to child.typeDefault,
                                "version" to child.version,
                                "descendents" to -1,
                            )
                        }
                        mapOf(
                            "folder_id" to fid,
                            "owner_id" to if (fid == libRootId || fid == libExtraId) libOwnerId else agentId,
                            "version" to 1,
                            "descendents" to categories.size,
                            "categories" to categories,
                            "items" to emptyList<Any>(),
                        )
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("folders" to responseFolders)).toByteArray(Charsets.UTF_8))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http, scope)
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Ava",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = rootId.toString(),
                libraryRootId = libRootId.toString(),
                libraryOwnerId = libOwnerId.toString(),
                mfaHash = null,
                raw = emptyMap(),
                inventorySkeleton = personalSkeleton,
                librarySkeleton = librarySkeleton,
            )
            session.connect(login)
            val _ = combine(session.state, session.capabilities) { state, caps -> state to caps }
                .awaitFirst(timeoutMs = 5_000L, what = "CONNECTED with caps") { (state, caps) ->
                    state == ConnectionState.CONNECTED && "FetchLibDescendents2" in caps
                }

            // Start a wide crawl (all personal + Library).
            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = false,
                includeLibrary = true,
            )
            withTimeout(5_000L) { firstWaveEntered.await() }

            // Narrower calls arriving while the wide crawl is active must not narrow scope.
            session.startInventoryCrawl(
                batchSize = 1,
                maxConcurrentBatches = 1,
                batchDelayMs = 0L,
                essentialOnly = true,
                includeLibrary = false,
            )
            session.startInventoryCrawl(batchSize = 1, maxConcurrentBatches = 1, batchDelayMs = 0L)
            val _ = releaseFirstWave.complete(Unit)

            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "wide crawl to finish without narrowing",
            ) { it.totalFolders == 4 && !it.isCrawling }

            assertEquals(0, session.inventory.value.unloadedFolderCount)
            assertEquals(0, session.inventory.value.unloadedLibraryFolderCount)
            assertTrue(archiveId in session.inventory.value.loaded)
            assertTrue(libRootId in session.inventory.value.loaded)
            assertEquals(
                "Non-narrowing calls must not trigger unnecessary queue rebuilds",
                1,
                session.inventoryCrawlQueueRebuildCountForTest(),
            )

            // After completion, a fresh default crawl must reset includeLibrary to false.
            session.mergeLiveInventoryUpdate(
                folders = listOf(InventoryFolder(libExtraId, libRootId, "Library Extra", 5, 1)),
                items = emptyList(),
            )
            session.startInventoryCrawl(batchSize = 1, maxConcurrentBatches = 1, batchDelayMs = 0L)
            val _ = session.inventoryCrawlProgress.awaitState(
                timeoutMs = 5_000L,
                what = "fresh default crawl to finish without Library scope leakage",
            ) { it.totalFolders == 3 && !it.isCrawling }

            assertFalse("Fresh default crawl must not carry over previous includeLibrary=true", libExtraId in fetchedIds)
        } finally {
            session.logout()
            scope.cancel()
            sim.close()
        }
    }

    private suspend fun assertThrowsIllegalArgument(block: suspend () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException for Library write guard")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
