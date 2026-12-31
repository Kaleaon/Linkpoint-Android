package app.linkpoint.core

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkFailureKind
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.computeOutfitLinkDiff
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class OutfitsSearchSaveAndQuickStripTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val activeOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000004")

    private data class RecordedCall(
        val method: String,
        val url: String,
        val body: String?,
    )

    private fun testItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = cofId,
        name: String = "Item",
        assetType: Int = 5,
        invType: Int = 18,
        description: String = "",
        assetId: UUID? = null,
        flags: Int = 0,
    ) = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = description,
        assetId = assetId,
        flags = flags,
    )

    private fun testLogin(
        sim: FakeSim,
        sessionId: UUID = UUID.randomUUID(),
        libraryRootId: String? = null,
        librarySkeleton: List<InventoryFolder> = emptyList(),
    ) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = sessionId.toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
            InventoryFolder(activeOutfitId, myOutfitsId, "Formal Evening", 47, 1),
        ),
        libraryRootId = libraryRootId,
        librarySkeleton = librarySkeleton,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun testHttp(
        calls: CopyOnWriteArrayList<RecordedCall>,
        folderItems: Map<UUID, List<InventoryItem>> = emptyMap(),
        folderItemsProvider: ((UUID) -> List<InventoryItem>)? = null,
        failFetchFolder: ((UUID, Int) -> Boolean)? = null,
        failCreateLink: Boolean = false,
        createLinkStatus: Int? = null,
        idLessCreateLinkResponse: Boolean = false,
        invalidSecondLinkUuid: Boolean = false,
        createdFolderId: UUID = UUID.fromString("00000000-0000-4000-8000-0000000000f0"),
        preserveNullAssetId: Boolean = false,
    ): Http = object : Http {
        private val fetchCountByFolder = java.util.concurrent.ConcurrentHashMap<UUID, Int>()
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val bodyStr = body?.toString(Charsets.UTF_8)
            calls += RecordedCall(method, url, bodyStr)
            return when {
                method == "POST" && url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                        ),
                    ).toByteArray(),
                )

                method == "POST" && url == "https://sim.test/fetch" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                    val requested = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                        (entry as? Map<*, *>)?.get("folder_id") as? UUID
                    }
                    val shouldFail = requested.any { fid ->
                        val count = fetchCountByFolder.merge(fid, 1, Int::plus) ?: 1
                        failFetchFolder?.invoke(fid, count) == true
                    }
                    if (shouldFail) {
                        HttpResponse(503, "Service Unavailable".toByteArray())
                    } else {
                        val respFolders = requested.map { fid ->
                            val resolvedItems = folderItemsProvider?.invoke(fid) ?: folderItems[fid].orEmpty()
                            val items = resolvedItems.map { item ->
                                buildMap<String, Any> {
                                    put("item_id", item.id)
                                    put("parent_id", fid)
                                    put("name", item.name)
                                    put("type", item.assetType)
                                    put("inv_type", item.invType)
                                    if (!preserveNullAssetId || item.assetId != null) {
                                        put("asset_id", item.assetId ?: Messages.NULL_UUID)
                                    }
                                    put("flags", item.flags)
                                    put("desc", item.description)
                                }
                            }
                            mapOf(
                                "folder_id" to fid,
                                "version" to 2,
                                "descendents" to items.size,
                                "categories" to emptyList<Any>(),
                                "items" to items,
                            )
                        }
                        HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                    }
                }

                method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                    when {
                        createLinkStatus != null -> HttpResponse(createLinkStatus, "Error $createLinkStatus".toByteArray())

                        failCreateLink -> HttpResponse(403, "Forbidden".toByteArray())

                        idLessCreateLinkResponse -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("_categories_state" to mapOf(activeOutfitId.toString() to 3))).toByteArray(),
                        )

                        else -> {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                            if (req?.containsKey("categories") == true) {
                                val categories = (req["categories"] as? List<*>).orEmpty()
                                val firstName = (categories.firstOrNull() as? Map<*, *>)?.get("name")?.toString() ?: "New Outfit"
                                HttpResponse(
                                    201,
                                    Llsd.toXml(
                                        mapOf(
                                            "_embedded" to mapOf(
                                                "categories" to mapOf(
                                                    createdFolderId.toString() to mapOf(
                                                        "category_id" to createdFolderId,
                                                        "name" to firstName,
                                                    ),
                                                ),
                                            ),
                                        ),
                                    ).toByteArray(),
                                )
                            } else {
                                val links = (req?.get("links") as? List<*>).orEmpty()
                                val createdLinks = links.mapIndexed { index, entry ->
                                    val m = entry as? Map<*, *>
                                    val itemId: Any = if (invalidSecondLinkUuid && index == 1) {
                                        "not-a-valid-uuid"
                                    } else {
                                        UUID.randomUUID()
                                    }
                                    mapOf(
                                        "item_id" to itemId,
                                        "linked_id" to (m?.get("linked_id") ?: UUID.randomUUID()),
                                        "name" to (m?.get("name") ?: ""),
                                    )
                                }
                                HttpResponse(
                                    200,
                                    Llsd.toXml(
                                        mapOf(
                                            "_embedded" to mapOf("links" to createdLinks),
                                            "_categories_state" to mapOf(activeOutfitId.toString() to 3),
                                        ),
                                    ).toByteArray(),
                                )
                            }
                        }
                    }
                }

                method == "PATCH" && url.startsWith("https://sim.test/ais/category/") -> {
                    val categoryId = url.substringAfterLast('/')
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "category_id" to categoryId,
                                "_categories_state" to mapOf(categoryId to 2),
                            ),
                        ).toByteArray(),
                    )
                }

                method == "PATCH" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = url.substringAfterLast('/')
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "item_id" to itemId,
                                "_categories_state" to mapOf(activeOutfitId.toString() to 5),
                            ),
                        ).toByteArray(),
                    )
                }

                method == "DELETE" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("_categories_state" to mapOf(activeOutfitId.toString() to 4))).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }

    @Test
    fun computeOutfitLinkDiffComputesStaleMissingAndDeduplicates() {
        val keepTarget = UUID.randomUUID()
        val staleTarget = UUID.randomUUID()
        val newTarget = UUID.randomUUID()
        val keepLink1 = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = keepTarget)
        val keepLinkDup = testItem(parentId = activeOutfitId, name = "Shape dup", assetType = 24, assetId = keepTarget)
        val staleLink = testItem(parentId = activeOutfitId, name = "Old Hat", assetType = 24, assetId = staleTarget)
        val folderMarker = testItem(parentId = activeOutfitId, name = "Nested", assetType = 25, assetId = UUID.randomUUID())

        val diff = computeOutfitLinkDiff(
            existingItems = listOf(keepLink1, keepLinkDup, staleLink, folderMarker),
            desiredTargetIds = listOf(keepTarget, newTarget, keepTarget),
        )

        assertEquals(listOf(keepLinkDup.id, staleLink.id), diff.staleLinkIds)
        assertEquals(listOf(newTarget), diff.missingTargetIds)
        assertFalse(diff.isEmpty)

        val identical = computeOutfitLinkDiff(
            existingItems = listOf(keepLink1),
            desiredTargetIds = listOf(keepTarget),
        )
        assertTrue(identical.isEmpty)

        val tat1Target = UUID.randomUUID()
        val tat2Target = UUID.randomUUID()
        val tat1Link = testItem(parentId = activeOutfitId, name = "Tat 1", assetType = 24, description = "@1400", assetId = tat1Target)
        val tat2Link = testItem(parentId = activeOutfitId, name = "Tat 2", assetType = 24, description = "@1401", assetId = tat2Target)
        val reorderedDiff = computeOutfitLinkDiff(
            existingItems = listOf(keepLink1, tat1Link, tat2Link),
            desiredTargetIds = listOf(keepTarget, tat2Target, tat1Target),
            desiredDescriptions = mapOf(
                tat2Target to "@1400",
                tat1Target to "@1401",
            ),
        )
        assertTrue(reorderedDiff.staleLinkIds.isEmpty())
        assertTrue(reorderedDiff.missingTargetIds.isEmpty())
        assertFalse(reorderedDiff.isEmpty)
        assertEquals(
            mapOf(tat1Link.id to "@1401", tat2Link.id to "@1400"),
            reorderedDiff.descriptionUpdates.associate { it.existingItem.id to it.newDescription },
        )
    }

    @Test
    fun computeOutfitLinkDiffNeverEmitsDescriptionUpdatesForNonLinkItems() {
        val realWearable = testItem(
            parentId = activeOutfitId,
            name = "No-Mod Tattoo",
            assetType = 5,
            description = "Creator metadata",
            assetId = UUID.randomUUID(),
        )
        val selfLinkId = UUID.randomUUID()
        val selfLink = InventoryItem(
            id = selfLinkId,
            parentId = activeOutfitId,
            name = "Self Link",
            assetType = 24,
            invType = 18,
            description = "Keep me",
            assetId = selfLinkId,
        )
        val nullTargetLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = activeOutfitId,
            name = "Null Target Link",
            assetType = 24,
            invType = 18,
            description = "Keep me too",
            assetId = null,
        )
        val realLinkTarget = UUID.randomUUID()
        val realLink = testItem(
            parentId = activeOutfitId,
            name = "Linked Tattoo",
            assetType = 24,
            description = "@1400",
            assetId = realLinkTarget,
        )

        val diff = computeOutfitLinkDiff(
            existingItems = listOf(realWearable, selfLink, nullTargetLink, realLink),
            desiredTargetIds = listOf(realWearable.id, selfLink.id, nullTargetLink.id, realLinkTarget),
            desiredDescriptions = mapOf(
                realWearable.id to "@1400",
                selfLink.id to "@1401",
                nullTargetLink.id to "@1402",
                realLinkTarget to "@1403",
            ),
        )

        assertTrue(diff.staleLinkIds.isEmpty())
        assertTrue(diff.missingTargetIds.isEmpty())
        assertEquals(1, diff.descriptionUpdates.size)
        assertEquals(realLink.id, diff.descriptionUpdates.single().existingItem.id)
        assertEquals("@1403", diff.descriptionUpdates.single().newDescription)
    }

    @Test
    fun computeOutfitLinkDiffNeverMarksNonLinkItemsStale() {
        val previewTexture = testItem(parentId = activeOutfitId, name = "Vendor Preview", assetType = 0, invType = 0, assetId = UUID.randomUUID())
        val notecard = testItem(parentId = activeOutfitId, name = "Styling Notes", assetType = 7, invType = 7, assetId = UUID.randomUUID())
        val landmark = testItem(parentId = activeOutfitId, name = "Mainstore LM", assetType = 3, invType = 3, assetId = UUID.randomUUID())
        val unwornWearable = testItem(parentId = activeOutfitId, name = "Spare Skirt", assetType = 5, invType = 18, assetId = UUID.randomUUID())
        val unwornAttachment = testItem(parentId = activeOutfitId, name = "Unworn Ring", assetType = 6, invType = 6, assetId = UUID.randomUUID())
        val wornRealWearable = testItem(parentId = activeOutfitId, name = "Worn Dress", assetType = 5, invType = 18, assetId = UUID.randomUUID())
        val wornRealAttachment = testItem(parentId = activeOutfitId, name = "Worn Hair", assetType = 6, invType = 6, assetId = UUID.randomUUID())

        val keptTarget = UUID.randomUUID()
        val staleTarget = UUID.randomUUID()
        val missingTarget = UUID.randomUUID()
        val keptLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = keptTarget)
        val duplicateKeptLink = testItem(parentId = activeOutfitId, name = "Shape dup", assetType = 24, assetId = keptTarget)
        val staleLink = testItem(parentId = activeOutfitId, name = "Old Boots", assetType = 24, assetId = staleTarget)

        val diff = computeOutfitLinkDiff(
            existingItems = listOf(
                previewTexture,
                notecard,
                landmark,
                unwornWearable,
                unwornAttachment,
                wornRealWearable,
                wornRealAttachment,
                keptLink,
                duplicateKeptLink,
                staleLink,
            ),
            desiredTargetIds = listOf(wornRealWearable.id, wornRealAttachment.id, keptTarget, missingTarget),
        )

        assertEquals(listOf(duplicateKeptLink.id, staleLink.id), diff.staleLinkIds)
        assertEquals(listOf(missingTarget), diff.missingTargetIds)
        assertFalse(diff.isEmpty)

        // Redundant AT_LINK alongside a worn real item: real item is protected regardless of order.
        val redundantLinkToReal = testItem(
            parentId = activeOutfitId,
            name = "Worn Dress link",
            assetType = 24,
            assetId = wornRealWearable.id,
        )
        val realFirstDiff = computeOutfitLinkDiff(
            existingItems = listOf(wornRealWearable, redundantLinkToReal),
            desiredTargetIds = listOf(wornRealWearable.id),
        )
        assertEquals(listOf(redundantLinkToReal.id), realFirstDiff.staleLinkIds)
        assertTrue(realFirstDiff.missingTargetIds.isEmpty())

        val linkFirstDiff = computeOutfitLinkDiff(
            existingItems = listOf(redundantLinkToReal, wornRealWearable),
            desiredTargetIds = listOf(wornRealWearable.id),
        )
        assertTrue(linkFirstDiff.staleLinkIds.isEmpty())
        assertTrue(linkFirstDiff.missingTargetIds.isEmpty())

        // Folder with only worn items and unworn non-link items produces an empty diff.
        val onlyNonLinksDiff = computeOutfitLinkDiff(
            existingItems = listOf(previewTexture, notecard, landmark, unwornWearable, unwornAttachment, wornRealWearable),
            desiredTargetIds = listOf(wornRealWearable.id),
        )
        assertTrue(onlyNonLinksDiff.isEmpty)
    }

    @Test
    fun updateCurrentOutfitInPlacePreservesNonLinkItemsAndDeletesOnlyStaleLinks(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val wornRealDress = testItem(
                    parentId = activeOutfitId,
                    name = "No-Copy Dress",
                    assetType = 5,
                    invType = 18,
                    assetId = UUID.randomUUID(),
                )
                val previewTexture = testItem(
                    parentId = activeOutfitId,
                    name = "Preview Photo",
                    assetType = 0,
                    invType = 0,
                    assetId = UUID.randomUUID(),
                )
                val notecard = testItem(
                    parentId = activeOutfitId,
                    name = "Readme",
                    assetType = 7,
                    invType = 7,
                    assetId = UUID.randomUUID(),
                )
                val unwornAttachment = testItem(
                    parentId = activeOutfitId,
                    name = "No-Copy Bracelet",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID.randomUUID(),
                )
                val staleTarget = UUID.randomUUID()
                val newTarget = UUID.randomUUID()
                val staleLink = testItem(
                    parentId = activeOutfitId,
                    name = "Old Shoes",
                    assetType = 24,
                    invType = 18,
                    assetId = staleTarget,
                )

                val cofDressLink = testItem(parentId = cofId, name = "No-Copy Dress", assetType = 24, assetId = wornRealDress.id)
                val cofNewHatLink = testItem(parentId = cofId, name = "New Hat", assetType = 24, assetId = newTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofDressLink, cofNewHatLink, cofFolderLink),
                        activeOutfitId to listOf(wornRealDress, previewTexture, notecard, unwornAttachment, staleLink),
                    ),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                assertEquals(2, (res as OutfitActionResult.Success).itemCount)

                // Must create only the missing New Hat link and NOT duplicate the worn real dress.
                val createPosts = calls.filter { it.method == "POST" && it.url.contains("/category/$activeOutfitId") }
                assertEquals(1, createPosts.size)
                val createdBody = createPosts.single().body.orEmpty()
                assertTrue(createdBody.contains(newTarget.toString()))
                assertFalse("Must not create duplicate link for worn real item", createdBody.contains(wornRealDress.id.toString()))

                // Must delete ONLY the stale AT_LINK entry and NEVER any non-link item.
                val deletes = calls.filter { it.method == "DELETE" }
                assertEquals(1, deletes.size)
                assertTrue(deletes.single().url.contains(staleLink.id.toString()))
                for (protectedItem in listOf(wornRealDress, previewTexture, notecard, unwornAttachment)) {
                    assertTrue(
                        "Non-link item ${protectedItem.name} must never be deleted",
                        deletes.none { it.url.contains(protectedItem.id.toString()) },
                    )
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun chunkObjectDetachIdsSplitsIntoMax255Chunks() {
        assertEquals(emptyList<List<Long>>(), ViewerSession.chunkObjectDetachIds(emptyList()))
        assertEquals(listOf(listOf(1L)), ViewerSession.chunkObjectDetachIds(listOf(1L)))
        val exact255 = (1L..255L).toList()
        val exactChunks = ViewerSession.chunkObjectDetachIds(exact255)
        assertEquals(1, exactChunks.size)
        assertEquals(255, exactChunks[0].size)

        val ids260 = (1L..260L).toList()
        val chunks260 = ViewerSession.chunkObjectDetachIds(ids260)
        assertEquals(2, chunks260.size)
        assertEquals(255, chunks260[0].size)
        assertEquals(5, chunks260[1].size)
        assertEquals(ids260, chunks260.flatten())
    }

    @Test
    fun activeBaseOutfitFolderIdResolvesCofFolderLink(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val folderLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = activeOutfitId,
                )
                val session = ViewerSession(
                    testHttp(calls, folderItems = mapOf(cofId to listOf(folderLink))),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                assertNull(session.activeBaseOutfitFolderId())
                session.fetchInventoryFolders(listOf(cofId))
                assertEquals(activeOutfitId, session.activeBaseOutfitFolderId())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun activeBaseOutfitFolderIdExcludesTrashedFoldersWhileResolveLinkedFolderIdPreservesThem(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
                val trashedOutfitId = UUID.fromString("00000000-0000-4000-8000-00000000000f")
                val trashedParentId = UUID.fromString("00000000-0000-4000-8000-000000000010")
                val nestedTrashedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000011")
                val directTrashedLink = testItem(
                    parentId = cofId,
                    name = "Trashed Outfit",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = trashedOutfitId,
                )
                val nestedTrashedLink = testItem(
                    parentId = cofId,
                    name = "Nested Trashed Outfit",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = nestedTrashedOutfitId,
                )
                val login = testLogin(sim)
                val customLogin = login.copy(
                    inventorySkeleton = login.inventorySkeleton + listOf(
                        InventoryFolder(trashId, rootId, "Trash", 14, 1),
                        InventoryFolder(trashedOutfitId, trashId, "Trashed Outfit", 47, 1),
                        InventoryFolder(trashedParentId, trashId, "Trashed Parent", -1, 1),
                        InventoryFolder(nestedTrashedOutfitId, trashedParentId, "Nested Trashed Outfit", 47, 1),
                    ),
                )
                val session = ViewerSession(
                    testHttp(calls, folderItems = mapOf(cofId to listOf(directTrashedLink, nestedTrashedLink))),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(customLogin)
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                session.fetchInventoryFolders(listOf(cofId))
                assertNull(session.activeBaseOutfitFolderId())
                assertNull(session.outfitsInventorySnapshot.value.activeBaseOutfitId)
                assertNull(session.outfitsInventorySnapshot.value.activeOutfitTitle)
                // resolveLinkedFolderId must remain Trash-inclusive for Inventory link inspection.
                assertEquals(trashedOutfitId, session.inventory.value.resolveLinkedFolderId(directTrashedLink))
                assertEquals(nestedTrashedOutfitId, session.inventory.value.resolveLinkedFolderId(nestedTrashedLink))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun outfitsInventorySnapshotSkipsTrashedBaseOutfitLinkInFavorOfActiveFolder(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
                val trashedOutfitId = UUID.fromString("00000000-0000-4000-8000-00000000000f")
                val trashedLink = testItem(
                    parentId = cofId,
                    name = "Trashed Outfit",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = trashedOutfitId,
                )
                val activeLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = activeOutfitId,
                )
                val login = testLogin(sim)
                val customLogin = login.copy(
                    inventorySkeleton = login.inventorySkeleton + listOf(
                        InventoryFolder(trashId, rootId, "Trash", 14, 1),
                        InventoryFolder(trashedOutfitId, trashId, "Trashed Outfit", 47, 1),
                    ),
                )
                val session = ViewerSession(
                    testHttp(calls, folderItems = mapOf(cofId to listOf(trashedLink, activeLink))),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(customLogin)
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                session.fetchInventoryFolders(listOf(cofId))
                assertEquals(activeOutfitId, session.activeBaseOutfitFolderId())
                assertEquals(activeOutfitId, session.outfitsInventorySnapshot.value.activeBaseOutfitId)
                assertEquals("Formal Evening", session.outfitsInventorySnapshot.value.activeOutfitTitle)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun outfitsInventorySnapshotClearsActiveBaseOutfitWhenFolderMovesToTrash(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
                val activeLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 8,
                    assetId = activeOutfitId,
                )
                val login = testLogin(sim)
                val customLogin = login.copy(
                    inventorySkeleton = login.inventorySkeleton + listOf(
                        InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    ),
                )
                val session = ViewerSession(
                    testHttp(calls, folderItems = mapOf(cofId to listOf(activeLink))),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(customLogin)
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                session.fetchInventoryFolders(listOf(cofId))
                assertEquals(activeOutfitId, session.outfitsInventorySnapshot.value.activeBaseOutfitId)
                assertEquals("Formal Evening", session.outfitsInventorySnapshot.value.activeOutfitTitle)

                val affectedIds = session.moveInventoryFolderInternal(
                    folderId = activeOutfitId,
                    newParentId = trashId,
                    allowTrash = true,
                    reconcileCofLinks = false,
                )
                assertEquals(setOf(activeOutfitId), affectedIds)
                assertNull(session.activeBaseOutfitFolderId())
                assertNull(session.outfitsInventorySnapshot.value.activeBaseOutfitId)
                assertNull(session.outfitsInventorySnapshot.value.activeOutfitTitle)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceUpdatesDiffWithoutCreatingNewFolder(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofShapeLink, cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingOldShirtLink),
                    ),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val folderCountBefore = session.inventory.value.folders.size
                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                assertEquals(2, (res as OutfitActionResult.Success).itemCount)
                assertEquals(folderCountBefore, session.inventory.value.folders.size)

                // Must NOT create any new folder under My Outfits.
                assertTrue(
                    "Must not POST new category under My Outfits",
                    calls.none { it.method == "POST" && it.url.contains("/category/$myOutfitsId") },
                )
                // Must create only the missing New Jacket link in activeOutfitId.
                val createPosts = calls.filter { it.method == "POST" && it.url.contains("/category/$activeOutfitId") }
                assertEquals(1, createPosts.size)
                val createdBody = createPosts.single().body.orEmpty()
                assertTrue(createdBody.contains(newJacketTarget.toString()))
                assertFalse(createdBody.contains(shapeTarget.toString()))

                // Must delete only the stale Old Shirt link.
                val deletes = calls.filter { it.method == "DELETE" }
                assertEquals(1, deletes.size)
                assertTrue(deletes.single().url.contains(existingOldShirtLink.id.toString()))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlacePatchesReorderedLayerDescriptionsWithoutPostOrDelete(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val tat1Target = UUID.randomUUID()
                val tat2Target = UUID.randomUUID()
                val tat3Target = UUID.randomUUID()

                val shapeAsset = UUID.randomUUID()
                val tat1Asset = UUID.randomUUID()
                val tat2Asset = UUID.randomUUID()
                val tat3Asset = UUID.randomUUID()

                val existingShapeLink = testItem(
                    parentId = activeOutfitId,
                    name = "Shape",
                    assetType = 24,
                    invType = 18,
                    description = "Original shape",
                    assetId = shapeTarget,
                    flags = WearableType.SHAPE.code,
                )
                val existingTat1Link = testItem(
                    parentId = activeOutfitId,
                    name = "Tattoo 1",
                    assetType = 24,
                    invType = 18,
                    description = "@1400",
                    assetId = tat1Target,
                    flags = WearableType.TATTOO.code,
                )
                val existingTat2Link = testItem(
                    parentId = activeOutfitId,
                    name = "Tattoo 2",
                    assetType = 24,
                    invType = 18,
                    description = "@1401",
                    assetId = tat2Target,
                    flags = WearableType.TATTOO.code,
                )
                val existingTat3Link = testItem(
                    parentId = activeOutfitId,
                    name = "Tattoo 3",
                    assetType = 24,
                    invType = 18,
                    description = "@1402",
                    assetId = tat3Target,
                    flags = WearableType.TATTOO.code,
                )

                val cofShapeLink = testItem(
                    parentId = cofId,
                    name = "Shape",
                    assetType = 24,
                    invType = 18,
                    description = "Original shape",
                    assetId = shapeTarget,
                    flags = WearableType.SHAPE.code,
                )
                val cofTat1Link = testItem(
                    parentId = cofId,
                    name = "Tattoo 1",
                    assetType = 24,
                    invType = 18,
                    description = "@1401",
                    assetId = tat1Target,
                    flags = WearableType.TATTOO.code,
                )
                val cofTat2Link = testItem(
                    parentId = cofId,
                    name = "Tattoo 2",
                    assetType = 24,
                    invType = 18,
                    description = "@1400",
                    assetId = tat2Target,
                    flags = WearableType.TATTOO.code,
                )
                val cofTat3Link = testItem(
                    parentId = cofId,
                    name = "Tattoo 3",
                    assetType = 24,
                    invType = 18,
                    description = "@1402",
                    assetId = tat3Target,
                    flags = WearableType.TATTOO.code,
                )
                val cofFolderLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = 25,
                    invType = 8,
                    assetId = activeOutfitId,
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofShapeLink, cofTat1Link, cofTat2Link, cofTat3Link, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingTat1Link, existingTat2Link, existingTat3Link),
                    ),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val sessionId = UUID.randomUUID()
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Server reports reordered tattoos: tat2 (0), tat1 (1), tat3 (2).
                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = listOf(
                                Triple(shapeTarget, shapeAsset, WearableType.SHAPE.code),
                                Triple(tat2Target, tat2Asset, WearableType.TATTOO.code),
                                Triple(tat1Target, tat1Asset, WearableType.TATTOO.code),
                                Triple(tat3Target, tat3Asset, WearableType.TATTOO.code),
                            ),
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "3 tattoos worn") { it[WearableType.TATTOO]?.size == 3 }
                calls.clear()

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)
                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                assertEquals(4, (res as OutfitActionResult.Success).itemCount)

                // Zero POST link creations and zero DELETE link removals.
                assertTrue(
                    "Must not POST any link creation calls, saw: ${calls.filter { it.method == "POST" && it.url.contains("/ais/") }}",
                    calls.none { it.method == "POST" && it.url.contains("/ais/") },
                )
                assertTrue(
                    "Must not DELETE any links, saw: ${calls.filter { it.method == "DELETE" }}",
                    calls.none { it.method == "DELETE" },
                )

                // Exactly 2 PATCH property updates for the two swapped tattoo links; tat3 and shape untouched.
                val patches = calls.filter { it.method == "PATCH" && it.url.contains("/ais/item/") }
                assertEquals(2, patches.size)
                val patchedByItemId = patches.associate { call ->
                    val itemId = call.url.substringAfterLast('/')
                    val parsed = Llsd.parseXml(call.body.orEmpty().toByteArray()) as? Map<*, *>
                    itemId to parsed?.get("desc")?.toString().orEmpty()
                }
                assertEquals("@1401", patchedByItemId[existingTat1Link.id.toString()])
                assertEquals("@1400", patchedByItemId[existingTat2Link.id.toString()])
                assertFalse("Unchanged tat3 link must not be patched", existingTat3Link.id.toString() in patchedByItemId)
                assertFalse("Non-stackable shape link must not be patched", existingShapeLink.id.toString() in patchedByItemId)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceRejectsCofTrashAndLibraryFolders(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val trashId = UUID.fromString("00000000-0000-4000-8000-000000000010")
                val trashedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000011")
                val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000020")
                val libraryOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000021")

                val login = testLogin(sim).copy(
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        InventoryFolder(activeOutfitId, myOutfitsId, "Formal Evening", 47, 1),
                        InventoryFolder(trashId, rootId, "Trash", 14, 1),
                        InventoryFolder(trashedOutfitId, trashId, "Old Outfit", 47, 1),
                    ),
                    libraryRootId = libraryRootId.toString(),
                    librarySkeleton = listOf(
                        InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                        InventoryFolder(libraryOutfitId, libraryRootId, "Starter Outfit", 47, 1),
                    ),
                )
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                calls.clear()

                assertTrue(session.updateCurrentOutfitInPlace(cofId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(trashId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(trashedOutfitId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(libraryRootId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(libraryOutfitId) is OutfitActionResult.Failed)
                assertTrue("Protected folder rejections must not invoke AIS", calls.none { it.url.contains("/ais/") })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceRejectsSystemUserAndProtectedAncestorFolders(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val categoryId = UUID.fromString("00000000-0000-4000-8000-000000000030")
                val nestedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000031")
                val notices = CopyOnWriteArrayList<ViewerNotice>()

                val login = testLogin(sim).copy(
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        InventoryFolder(activeOutfitId, myOutfitsId, "Formal Evening", 47, 1),
                        InventoryFolder(categoryId, myOutfitsId, "Event Looks", -1, 1),
                        InventoryFolder(nestedOutfitId, categoryId, "Gala Look", 47, 1),
                    ),
                )
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val collectJob = scope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                    session.notices.collect { notices += it }
                }
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.setUserProtectedFolderIds(setOf(activeOutfitId, categoryId))
                calls.clear()
                notices.clear()

                assertTrue(session.updateCurrentOutfitInPlace(rootId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(myOutfitsId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(activeOutfitId) is OutfitActionResult.Failed)
                assertTrue(session.updateCurrentOutfitInPlace(nestedOutfitId) is OutfitActionResult.Failed)

                assertTrue("Protected folder rejections must not invoke AIS", calls.none { it.url.contains("/ais/") })
                assertTrue("Protected folder rejections must not fetch folders", calls.none { it.url.contains("/fetch") })
                val errorReasons = notices.filterIsInstance<ViewerNotice.Error>().map { it.typedReason }
                assertTrue(
                    "Expected SystemFolderProtected for My Outfits, got $errorReasons",
                    errorReasons.any { it == SessionNoticeReason.SystemFolderProtected("My Outfits") },
                )
                assertTrue(
                    "Expected UserFolderProtected for Formal Evening, got $errorReasons",
                    errorReasons.any { it == SessionNoticeReason.UserFolderProtected("Formal Evening") },
                )
                assertTrue(
                    "Expected FolderInsideProtectedAncestor for Gala Look, got $errorReasons",
                    errorReasons.any {
                        it == SessionNoticeReason.FolderInsideProtectedAncestor(
                            folderName = "Gala Look",
                            protectedAncestorName = "Event Looks",
                        )
                    },
                )
                collectJob.cancel()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceRejectsFolderProtectedDuringFetchRace(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                lateinit var session: ViewerSession
                val http = testHttp(
                    calls = calls,
                    folderItemsProvider = { fid ->
                        when (fid) {
                            cofId -> listOf(cofNewJacketLink, cofFolderLink)

                            activeOutfitId -> {
                                // Simulate resident protecting the outfit folder while fetchInventoryFolders is in flight.
                                session.setUserProtectedFolderIds(setOf(activeOutfitId))
                                listOf(existingOldShirtLink)
                            }

                            else -> emptyList()
                        }
                    },
                )
                session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val collectJob = scope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
                    session.notices.collect { notices += it }
                }
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                calls.clear()
                notices.clear()

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed when folder is protected during fetch, got $res", res is OutfitActionResult.Failed)
                assertTrue("Must not invoke AIS mutations after post-fetch protection rejection", calls.none { it.url.contains("/ais/") })
                assertTrue(
                    "Must emit UserFolderProtected notice on post-fetch race",
                    notices.filterIsInstance<ViewerNotice.Error>().any {
                        it.typedReason == SessionNoticeReason.UserFolderProtected("Formal Evening")
                    },
                )
                collectJob.cancel()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun outfitsInventorySnapshotTracksActiveBaseOutfitProtectedAndPreservesRefForUnrelatedFolders(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val categoryId = UUID.fromString("00000000-0000-4000-8000-000000000040")
                val nestedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000041")
                val unrelatedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000042")
                val cofFolderLink = testItem(parentId = cofId, name = "Gala Look", assetType = 25, invType = 8, assetId = nestedOutfitId)

                val login = testLogin(sim).copy(
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        InventoryFolder(categoryId, myOutfitsId, "Event Looks", -1, 1),
                        InventoryFolder(nestedOutfitId, categoryId, "Gala Look", 47, 1),
                        InventoryFolder(unrelatedFolderId, rootId, "Custom Props", -1, 1),
                    ),
                )
                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(cofId to listOf(cofFolderLink)),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                session.fetchInventoryFolders(listOf(cofId))

                val baselineSnap = session.outfitsInventorySnapshot.awaitStateValue(what = "active base outfit") {
                    if (it.activeBaseOutfitId == nestedOutfitId) it else null
                }
                assertFalse("Unprotected active outfit must not be marked protected", baselineSnap.activeBaseOutfitProtected)

                // Protecting an unrelated folder must preserve snapshot reference equality.
                session.setUserProtectedFolderIds(setOf(unrelatedFolderId))
                assertTrue(
                    "Unrelated folder protection must preserve OutfitsInventorySnapshot reference equality",
                    session.outfitsInventorySnapshot.value === baselineSnap,
                )

                // Protecting the active outfit directly must republish with activeBaseOutfitProtected = true.
                session.setUserProtectedFolderIds(setOf(nestedOutfitId))
                val directProtectedSnap = session.outfitsInventorySnapshot.awaitStateValue(what = "direct protected snapshot") {
                    if (it.activeBaseOutfitProtected) it else null
                }
                assertTrue(directProtectedSnap.activeBaseOutfitProtected)

                // Protecting only an ancestor category folder must keep activeBaseOutfitProtected = true.
                session.setUserProtectedFolderIds(setOf(categoryId))
                assertTrue(session.outfitsInventorySnapshot.value.activeBaseOutfitProtected)

                // Clearing protection must republish with activeBaseOutfitProtected = false.
                session.setUserProtectedFolderIds(emptySet())
                val unprotectedSnap = session.outfitsInventorySnapshot.awaitStateValue(what = "unprotected snapshot") {
                    if (!it.activeBaseOutfitProtected) it else null
                }
                assertFalse(unprotectedSnap.activeBaseOutfitProtected)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlacePreservesExistingLinksOnNetworkError(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingOldShirtLink),
                    ),
                    failCreateLink = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed on AIS 403, got $res", res is OutfitActionResult.Failed)
                assertTrue(
                    "Must NOT delete existing links via AIS when creating missing links fails",
                    calls.none { it.method == "DELETE" },
                )
                assertTrue(
                    "Must NOT delete existing links via UDP when creating missing links fails",
                    sim.packets.none { it.first == Msg.RemoveInventoryItem },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceAbortsWithoutDeletingLinksWhenCofFetchFails(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val calls = CopyOnWriteArrayList<RecordedCall>()
            val shapeTarget = UUID.randomUUID()
            val attachmentTarget = UUID.randomUUID()
            val hudTarget = UUID.randomUUID()
            val gestureTarget = UUID.randomUUID()

            val existingShapeLink = testItem(
                parentId = activeOutfitId,
                name = "Shape",
                assetType = 24,
                invType = 18,
                assetId = shapeTarget,
            )
            val existingAttachmentLink = testItem(
                parentId = activeOutfitId,
                name = "Mesh Hair",
                assetType = 24,
                invType = 6,
                assetId = attachmentTarget,
            )
            val existingHudLink = testItem(
                parentId = activeOutfitId,
                name = "AO HUD",
                assetType = 24,
                invType = 6,
                assetId = hudTarget,
            )
            val existingGestureLink = testItem(
                parentId = activeOutfitId,
                name = "Wave Gesture",
                assetType = 24,
                invType = 21,
                assetId = gestureTarget,
            )

            val http = testHttp(
                calls = calls,
                folderItems = mapOf(
                    activeOutfitId to listOf(
                        existingShapeLink,
                        existingAttachmentLink,
                        existingHudLink,
                        existingGestureLink,
                    ),
                ),
                failFetchFolder = { fid, _ -> fid == cofId },
            )
            val session = createTestViewerSession(http, scope)
            session.inventoryHttpFetchRetryBaseDelayMs = 0L
            try {
                val sessionId = UUID.randomUUID()
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = listOf(Triple(shapeTarget, UUID.randomUUID(), WearableType.SHAPE.code)),
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "worn SHAPE") { WearableType.SHAPE in it }
                session.fetchInventoryFolders(listOf(activeOutfitId))
                assertTrue(activeOutfitId in session.inventory.value.loaded)
                assertFalse(cofId in session.inventory.value.loaded)

                val notices = session.notices.recordIn(scope)
                calls.clear()

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected OutfitActionResult.Failed on COF 503, got $res", res is OutfitActionResult.Failed)
                val _ = notices.awaitState(what = "ViewerNotice.Error on COF 503") { list ->
                    list.any { it is ViewerNotice.Error }
                }
                assertTrue(
                    "Must NOT send any DELETE requests when COF fails to load",
                    calls.none { it.method == "DELETE" },
                )
                assertTrue(
                    "Must NOT send any AIS mutations when COF fails to load",
                    calls.none { it.url.contains("/ais/") },
                )
                assertTrue(
                    "Must NOT delete links via UDP when COF fails to load",
                    sim.packets.none { it.first == Msg.RemoveInventoryItem },
                )
                assertEquals(
                    "Existing outfit folder links must remain untouched",
                    setOf(existingShapeLink.id, existingAttachmentLink.id, existingHudLink.id, existingGestureLink.id),
                    session.inventory.value.items[activeOutfitId].orEmpty().map { it.id }.toSet(),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlacePreservesPartialVersionsAndReportsCountsOnPartialBatchFailure(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val oldShirtTarget = UUID.randomUUID()
                val newTargets = List(4) { UUID.randomUUID() }

                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofNewLinks = newTargets.mapIndexed { idx, target ->
                    testItem(parentId = cofId, name = "New Item $idx", assetType = 24, assetId = target)
                }
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val baseHttp = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to (cofNewLinks + cofFolderLink),
                        activeOutfitId to listOf(existingOldShirtLink),
                    ),
                )
                var aisLinkPostCount = 0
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
                        if (method == "POST" && url.startsWith("https://sim.test/ais/category/$activeOutfitId")) {
                            calls += RecordedCall(method, url, body?.toString(Charsets.UTF_8))
                            return if (aisLinkPostCount++ == 0) {
                                val embeddedLinks = LinkedHashMap<String, Any>()
                                for (targetId in newTargets.take(2)) {
                                    val newLinkId = UUID.randomUUID()
                                    embeddedLinks[newLinkId.toString()] = mapOf(
                                        "item_id" to newLinkId,
                                        "linked_id" to targetId,
                                    )
                                }
                                val respXml = Llsd.toXml(
                                    mapOf(
                                        "category_id" to activeOutfitId,
                                        "_categories_versions" to mapOf(activeOutfitId.toString() to 9),
                                        "_embedded" to mapOf("links" to embeddedLinks),
                                    ),
                                )
                                HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                            } else {
                                HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))
                            }
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Use maxLinksPerBatch = 2 and onFolderVersionsUpdated = null so chunk 1 succeeds with
                // updatedCategoryVersions and chunk 2 fails with 403, causing InventoryRepository to throw
                // PartialBatchCreateLinksException and verifying ViewerSession applies partial versions.
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = AisClient(
                            transport = HttpAisTransport(http),
                            capabilityUrl = "https://sim.test/ais",
                            maxLinksPerBatch = 2,
                            onFolderVersionsUpdated = null,
                        ),
                        udpDataSource = UdpInventoryDataSource(),
                    ),
                )

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed on partial batch 403, got $res", res is OutfitActionResult.Failed)
                val failed = res as OutfitActionResult.Failed
                assertTrue(
                    "Failure reason must report accurate partial counts (2 linked, 2 failed), got: ${failed.reason}",
                    failed.reason.contains("2 linked, 2 failed"),
                )
                assertEquals(
                    "Partial folder version from PartialBatchCreateLinksException must be applied",
                    9,
                    session.inventory.value.folders[activeOutfitId]?.version,
                )
                assertTrue(
                    "Must NOT patch descriptions when link creation partially fails",
                    calls.none { it.method == "PATCH" },
                )
                assertTrue(
                    "Must NOT delete existing links via AIS when creating missing links partially fails",
                    calls.none { it.method == "DELETE" },
                )
                assertTrue(
                    "Must NOT delete existing links via UDP when creating missing links partially fails",
                    sim.packets.none { it.first == Msg.RemoveInventoryItem },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceFailsAndPreservesStaleLinksOnUdpOnlyGridWhenRefreshCannotVerify(): Unit = runBlocking {
        FakeSim().use { sim ->
            sim.suppressLinkInventoryReply = true
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.udpLinkReplyTimeoutMs = 150L
                session.udpFolderFetchTimeoutMs = 150L
                session.connect(testLogin(sim).copy(seedCapability = ""))
                session.applyFetchedInventoryBatchForTest(
                    folderUpdates = emptyList(),
                    newItems = mapOf(
                        cofId to listOf(cofShapeLink, cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingOldShirtLink),
                    ),
                )

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed on UDP-only grid when folder refresh cannot verify unconfirmed link, got $res", res is OutfitActionResult.Failed)
                assertFalse("Target outfit folder must be marked unloaded when UDP refresh fails", activeOutfitId in session.inventory.value.loaded)
                assertEquals(
                    "Existing cached items must be preserved when refresh fails",
                    listOf(existingShapeLink.id, existingOldShirtLink.id),
                    session.inventory.value.items[activeOutfitId]?.map { it.id },
                )
                sim.awaitCondition(what = "UDP LinkInventoryItem") { f ->
                    f.packets.any { it.first == Msg.LinkInventoryItem }
                }
                assertEquals(1, sim.packets.count { it.first == Msg.LinkInventoryItem })
                assertEquals(
                    "Stale links must not be removed when unconfirmed UDP replacement link could not be verified",
                    0,
                    sim.packets.count { it.first == Msg.RemoveInventoryItem },
                )
                assertTrue("No HTTP AIS calls should occur on UDP-only grid", calls.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceCompletesOnIdLess2xxAisResponse(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                var idLessLinkCreated = false
                val createdJacketLink = testItem(parentId = activeOutfitId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val baseHttp = testHttp(
                    calls = calls,
                    folderItemsProvider = { fid ->
                        when (fid) {
                            cofId -> listOf(cofShapeLink, cofNewJacketLink, cofFolderLink)

                            activeOutfitId -> if (idLessLinkCreated) {
                                listOf(existingShapeLink, existingOldShirtLink, createdJacketLink)
                            } else {
                                listOf(existingShapeLink, existingOldShirtLink)
                            }

                            else -> emptyList()
                        }
                    },
                    idLessCreateLinkResponse = true,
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
                        val resp = baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                        if (method == "POST" && url.startsWith("https://sim.test/ais/category/$activeOutfitId")) {
                            idLessLinkCreated = true
                        }
                        return resp
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Success on ID-less 2xx AIS response once verified by refresh, got $res", res is OutfitActionResult.Success)
                assertEquals(2, (res as OutfitActionResult.Success).itemCount)
                assertTrue("Target outfit folder must remain loaded after in-place save refresh", activeOutfitId in session.inventory.value.loaded)
                val deletes = calls.filter { it.method == "DELETE" }
                assertEquals(1, deletes.size)
                assertTrue(deletes.single().url.contains(existingOldShirtLink.id.toString()))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceFailsAndPreservesStaleLinksWhenOmittedAisLinkMissingAfterRefresh(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofShapeLink, cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingOldShirtLink),
                    ),
                    idLessCreateLinkResponse = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed when omitted AISv3 link is still missing after refresh, got $res", res is OutfitActionResult.Failed)
                assertTrue("Must send zero HTTP DELETE requests when omitted AISv3 link is unverified", calls.none { it.method == "DELETE" })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceAbortsBeforeDeletesOnAis400AndPartialInvalidLinkUuids(): Unit = runBlocking {
        // 1) HTTP 400 on AIS link creation -> Failed, zero deletes.
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingOldShirtLink),
                    ),
                    createLinkStatus = 400,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed on AIS 400, got $res", res is OutfitActionResult.Failed)
                assertTrue("Must send zero HTTP DELETE requests on AIS 400", calls.none { it.method == "DELETE" })
                assertTrue("Must send zero UDP RemoveInventoryItem packets on AIS 400", sim.packets.none { it.first == Msg.RemoveInventoryItem })
            } finally {
                scope.cancel()
            }
        }

        // 2) Partial invalid link UUIDs in AIS 200 response -> Failed, zero deletes.
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()
                val newBootsTarget = UUID.randomUUID()

                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofNewBootsLink = testItem(parentId = cofId, name = "New Boots", assetType = 24, assetId = newBootsTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofNewJacketLink, cofNewBootsLink, cofFolderLink),
                        activeOutfitId to listOf(existingOldShirtLink),
                    ),
                    invalidSecondLinkUuid = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Failed on partial invalid link UUIDs, got $res", res is OutfitActionResult.Failed)
                assertFalse("Target outfit folder should be invalidated after partial link creation", activeOutfitId in session.inventory.value.loaded)
                assertTrue("Must send zero HTTP DELETE requests on partial invalid link UUIDs", calls.none { it.method == "DELETE" })
                assertTrue("Must send zero UDP RemoveInventoryItem packets on partial invalid link UUIDs", sim.packets.none { it.first == Msg.RemoveInventoryItem })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun removeAllClothesResultPreservesBodyPartsAndRlvaLocksInSingleBatch(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val sessionId = UUID.randomUUID()
                val shapeId = UUID.randomUUID()
                val skinId = UUID.randomUUID()
                val hairId = UUID.randomUUID()
                val eyesId = UUID.randomUUID()
                val shirtId = UUID.randomUUID()
                val pantsId = UUID.randomUUID()
                val jacketId = UUID.randomUUID()

                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Inject worn wearables via AgentWearablesUpdate.
                val wearablesPacket = buildAgentWearablesUpdate(
                    agentId = sim.agent,
                    sessionId = sessionId,
                    wearables = listOf(
                        Triple(shapeId, UUID.randomUUID(), WearableType.SHAPE.code),
                        Triple(skinId, UUID.randomUUID(), WearableType.SKIN.code),
                        Triple(hairId, UUID.randomUUID(), WearableType.HAIR.code),
                        Triple(eyesId, UUID.randomUUID(), WearableType.EYES.code),
                        Triple(shirtId, UUID.randomUUID(), WearableType.SHIRT.code),
                        Triple(pantsId, UUID.randomUUID(), WearableType.PANTS.code),
                        Triple(jacketId, UUID.randomUUID(), WearableType.JACKET.code),
                    ),
                )
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket, true))
                val _ = session.wornWearables.awaitState(what = "worn JACKET") {
                    it[WearableType.JACKET]?.isNotEmpty() == true
                }

                // Lock pants via RLVa @remoutfit:pants=n.
                session.setRlvaEnabled(true)
                val rlvaOwner = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvaOwner, "RLVa Lock", "@remoutfit:pants=n")

                val packetsBefore = sim.packets.count { it.first == Msg.AgentIsNowWearing }
                val res = session.removeAllClothesResult()

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                val ok = res as OutfitActionResult.Success
                assertEquals(2, ok.itemCount)
                assertTrue("Expected locked RLVa count in detail: ${ok.detail}", ok.detail?.contains("1 locked by RLVa") == true)

                // Mandatory body parts and RLVa-locked pants remain worn; shirt & jacket removed.
                val remaining = session.wornWearables.value
                assertEquals(shapeId, remaining[WearableType.SHAPE]?.single()?.itemId)
                assertEquals(skinId, remaining[WearableType.SKIN]?.single()?.itemId)
                assertEquals(hairId, remaining[WearableType.HAIR]?.single()?.itemId)
                assertEquals(eyesId, remaining[WearableType.EYES]?.single()?.itemId)
                assertEquals(pantsId, remaining[WearableType.PANTS]?.single()?.itemId)
                assertNull(remaining[WearableType.SHIRT])
                assertNull(remaining[WearableType.JACKET])

                // Exactly one AgentIsNowWearing packet sent.
                sim.awaitCondition(what = "AgentIsNowWearing packet") {
                    it.packets.count { p -> p.first == Msg.AgentIsNowWearing } > packetsBefore
                }
                assertEquals(1, sim.packets.count { it.first == Msg.AgentIsNowWearing } - packetsBefore)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun partialRlvaLockedStackedRemovalReindexesSurvivingCofLayerOrderAndReleasesGuard(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val sessionId = UUID.randomUUID()
            val rlvRootId = UUID.randomUUID()
            val lockedFolderId = UUID.randomUUID()
            val shapeId = UUID.randomUUID()
            val shirtUnlockedId = UUID.randomUUID()
            val shirtLockedId = UUID.randomUUID()
            val pantsLockedId = UUID.randomUUID()
            val shirtUnlockedLinkId = UUID.randomUUID()
            val shirtLockedLinkId = UUID.randomUUID()
            val pantsLockedLinkId = UUID.randomUUID()

            val shirtLayer0Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 0))
            val shirtLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.SHIRT, 1))
            val pantsStaleLayer1Desc = requireNotNull(WearableLayerOrderCodec.format(WearableType.PANTS, 1))

            val shirtUnlockedItem = testItem(
                id = shirtUnlockedId,
                parentId = rootId,
                name = "Unlocked Base Shirt",
                assetType = 5,
                invType = 18,
                assetId = UUID.randomUUID(),
                flags = WearableType.SHIRT.code,
            )
            val shirtLockedItem = testItem(
                id = shirtLockedId,
                parentId = lockedFolderId,
                name = "Locked Over Shirt",
                assetType = 5,
                invType = 18,
                assetId = UUID.randomUUID(),
                flags = WearableType.SHIRT.code,
            )
            val pantsLockedItem = testItem(
                id = pantsLockedId,
                parentId = lockedFolderId,
                name = "Locked Pants",
                assetType = 5,
                invType = 18,
                assetId = UUID.randomUUID(),
                flags = WearableType.PANTS.code,
            )
            val cofItems = listOf(
                testItem(
                    id = shirtUnlockedLinkId,
                    parentId = cofId,
                    name = shirtUnlockedItem.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = shirtLayer0Desc,
                    assetId = shirtUnlockedId,
                    flags = WearableType.SHIRT.code,
                ),
                testItem(
                    id = shirtLockedLinkId,
                    parentId = cofId,
                    name = shirtLockedItem.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = shirtLayer1Desc,
                    assetId = shirtLockedId,
                    flags = WearableType.SHIRT.code,
                ),
                testItem(
                    id = pantsLockedLinkId,
                    parentId = cofId,
                    name = pantsLockedItem.name,
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = pantsStaleLayer1Desc,
                    assetId = pantsLockedId,
                    flags = WearableType.PANTS.code,
                ),
            )

            val calls = CopyOnWriteArrayList<RecordedCall>()
            val session = ViewerSession(
                testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        rootId to listOf(shirtUnlockedItem),
                        lockedFolderId to listOf(shirtLockedItem, pantsLockedItem),
                        cofId to cofItems,
                    ),
                ),
                scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                val invField = ViewerSession::class.java.getDeclaredField("_inventory")
                invField.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as MutableStateFlow<InventoryState>
                invFlow.value = InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        rlvRootId to InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                        lockedFolderId to InventoryFolder(lockedFolderId, rlvRootId, "Locked", -1, 1),
                    ),
                    items = mapOf(
                        rootId to listOf(shirtUnlockedItem),
                        lockedFolderId to listOf(shirtLockedItem, pantsLockedItem),
                        cofId to cofItems,
                    ),
                    loaded = setOf(rootId, cofId, rlvRootId, lockedFolderId),
                )

                val wearablesPacket = buildAgentWearablesUpdate(
                    agentId = sim.agent,
                    sessionId = sessionId,
                    wearables = listOf(
                        Triple(shapeId, UUID.randomUUID(), WearableType.SHAPE.code),
                        Triple(shirtUnlockedId, shirtUnlockedItem.assetId!!, WearableType.SHIRT.code),
                        Triple(shirtLockedId, shirtLockedItem.assetId!!, WearableType.SHIRT.code),
                        Triple(pantsLockedId, pantsLockedItem.assetId!!, WearableType.PANTS.code),
                    ),
                )
                sim.inject(Outgoing(Msg.AgentWearablesUpdate, wearablesPacket, true))
                val _ = session.wornWearables.awaitState(what = "stacked SHIRT and locked PANTS worn") {
                    it[WearableType.SHIRT]?.map { w -> w.itemId } == listOf(shirtUnlockedId, shirtLockedId) &&
                        it[WearableType.PANTS]?.map { w -> w.itemId } == listOf(pantsLockedId)
                }

                session.setRlvaEnabled(true)
                val rlvaOwner = UUID.randomUUID()
                val _ = session.rlva.processCommand(rlvaOwner, "RLVa Lock", "@detach:Locked=n")
                calls.clear()

                val res = session.removeAllClothesResult()
                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                val ok = res as OutfitActionResult.Success
                assertEquals(1, ok.itemCount)
                assertTrue("Expected locked RLVa count in detail: ${ok.detail}", ok.detail?.contains("locked by RLVa") == true)
                assertEquals(listOf(shirtLockedId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertEquals(listOf(pantsLockedId), session.wornWearables.value[WearableType.PANTS]?.map { it.itemId })

                val cofSyncDone = CompletableDeferred<Unit>()
                session.appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = false) {
                    val _ = cofSyncDone.complete(Unit)
                }
                withTimeout(5_000L) { cofSyncDone.await() }
                assertTrue(
                    "Expected AIS PATCH for surviving locked shirt link and released guard, calls=$calls",
                    calls.any { it.method == "PATCH" && it.url.endsWith("/$shirtLockedLinkId") } &&
                        session.pendingLayerOrderMutations.isEmpty(),
                )

                val delIdx = calls.indexOfFirst { it.method == "DELETE" && it.url.endsWith("/$shirtUnlockedLinkId") }
                val patchIdx = calls.indexOfFirst { it.method == "PATCH" && it.url.endsWith("/$shirtLockedLinkId") }
                assertTrue("Expected DELETE before PATCH in AIS calls: $calls", delIdx in 0 until patchIdx)
                val patchBody = Llsd.parseXml(calls[patchIdx].body.orEmpty()) as? Map<*, *>
                assertEquals(shirtLayer0Desc, patchBody?.get("desc")?.toString())
                assertTrue(
                    "Untouched RLVa-locked PANTS slot must not be patched: $calls",
                    calls.none { it.method == "PATCH" && it.url.endsWith("/$pantsLockedLinkId") },
                )
                assertTrue(session.pendingLayerOrderMutations.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun detachAllAttachmentsResultBatches255ObjectDetachFallsBackAndRespectsRlvaAndHuds(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val unresolvedAttachTarget = UUID.randomUUID()
                val cofUnresolvedLink = testItem(
                    parentId = cofId,
                    name = "Unresolved Necklace",
                    assetType = 24,
                    invType = 6,
                    assetId = unresolvedAttachTarget,
                )
                val http = testHttp(calls, folderItems = mapOf(cofId to listOf(cofUnresolvedLink)))
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolders(listOf(cofId))
                // Record a known body fallback point so this unrezzed COF item is confirmed non-HUD.
                session.attachmentStateReconciler.tracker.recordFallback(unresolvedAttachTarget, 39) // Neck

                // Populate self avatar + 260 removable body attachments + 1 RLVa-locked chest attachment + 1 HUD.
                val selfLocalId = 100L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                val removableLocalIds = (1000L until 1260L).toList()
                for (lid in removableLocalIds) {
                    session.scene.putForTest(
                        SimObject(
                            localId = lid,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            pcode = PCode.PRIM,
                            attachmentPoint = 2, // Skull
                            attachItemId = UUID.randomUUID(),
                        ),
                    )
                }
                val lockedLocalId = 2000L
                session.scene.putForTest(
                    SimObject(
                        localId = lockedLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 1, // Chest
                        attachItemId = UUID.randomUUID(),
                    ),
                )
                val hudLocalId = 3000L
                session.scene.putForTest(
                    SimObject(
                        localId = hudLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = UUID.randomUUID(),
                    ),
                )

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(UUID.randomUUID(), "RLVa Lock", "@detach:chest=n")

                val res = session.detachAllAttachmentsResult(includeHuds = false)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                val ok = res as OutfitActionResult.Success
                assertEquals(261, ok.itemCount) // 260 scene + 1 unresolved COF
                assertTrue("Expected locked RLVa count in detail: ${ok.detail}", ok.detail?.contains("1 locked by RLVa") == true)

                val detachPackets = sim.awaitState(what = "2 ObjectDetach packets") {
                    it.packets.filter { p -> p.first == Msg.ObjectDetach }.takeIf { list -> list.size == 2 }
                }
                val decodedChunks = detachPackets.map { decodeObjectDetachLocalIds(it.second) }
                assertEquals(listOf(255, 5), decodedChunks.map { it.size })
                val allSentLocalIds = decodedChunks.flatten().toSet()
                assertEquals(removableLocalIds.toSet(), allSentLocalIds)
                assertFalse("RLVa-locked attachment must not be detached", lockedLocalId in allSentLocalIds)
                assertFalse("HUD must not be detached when includeHuds=false", hudLocalId in allSentLocalIds)

                val fallbackPackets = sim.awaitState(what = "DetachAttachmentIntoInv packet") {
                    it.packets.filter { p -> p.first == Msg.DetachAttachmentIntoInv }.takeIf { list -> list.isNotEmpty() }
                }
                assertEquals(1, fallbackPackets.size)
                val fbReader = WireReader(fallbackPackets.single().second)
                assertEquals(sim.agent, fbReader.uuid())
                assertEquals(unresolvedAttachTarget, fbReader.uuid())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceRefreshesTargetFolderAtomicallyWithoutBlankingItems(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val refreshedNewJacketLink = testItem(parentId = activeOutfitId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val serverFolders = java.util.concurrent.ConcurrentHashMap<UUID, List<InventoryItem>>(
                    mapOf(
                        cofId to listOf(cofShapeLink, cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingOldShirtLink),
                    ),
                )
                val http = testHttp(
                    calls = calls,
                    folderItemsProvider = { fid ->
                        if (fid == activeOutfitId && calls.any { it.method == "DELETE" }) {
                            listOf(existingShapeLink, refreshedNewJacketLink)
                        } else {
                            serverFolders[fid].orEmpty()
                        }
                    },
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Pre-load the expanded outfit folder as the UI would before saving.
                session.fetchInventoryFolders(listOf(cofId, activeOutfitId))
                assertTrue(activeOutfitId in session.inventory.value.loaded)
                assertEquals(2, session.inventory.value.items[activeOutfitId]?.size)

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                assertTrue("Saved folder must stay in inv.loaded after refresh", activeOutfitId in session.inventory.value.loaded)
                val refreshedItems = session.inventory.value.items[activeOutfitId].orEmpty()
                assertEquals(
                    listOf("New Jacket", "Shape"),
                    refreshedItems.map { it.name }.sorted(),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceReturnsSuccessAndPreservesItemsOnRefreshFailure(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val shapeTarget = UUID.randomUUID()
                val oldShirtTarget = UUID.randomUUID()
                val newJacketTarget = UUID.randomUUID()

                val existingShapeLink = testItem(parentId = activeOutfitId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val existingOldShirtLink = testItem(parentId = activeOutfitId, name = "Old Shirt", assetType = 24, assetId = oldShirtTarget)
                val cofShapeLink = testItem(parentId = cofId, name = "Shape", assetType = 24, assetId = shapeTarget)
                val cofNewJacketLink = testItem(parentId = cofId, name = "New Jacket", assetType = 24, assetId = newJacketTarget)
                val cofFolderLink = testItem(parentId = cofId, name = "Formal Evening", assetType = 25, invType = 8, assetId = activeOutfitId)

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofShapeLink, cofNewJacketLink, cofFolderLink),
                        activeOutfitId to listOf(existingShapeLink, existingOldShirtLink),
                    ),
                    // Initial load (fetch #1) succeeds; post-save refresh (fetch #2+) fails with HTTP 503.
                    failFetchFolder = { fid, count -> fid == activeOutfitId && count >= 2 },
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                session.fetchInventoryFolders(listOf(cofId, activeOutfitId))
                assertTrue(activeOutfitId in session.inventory.value.loaded)

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Non-fatal refresh failure must still return Success, got $res", res is OutfitActionResult.Success)
                assertFalse("Failed refresh must remove targetFolderId from loaded", activeOutfitId in session.inventory.value.loaded)
                assertEquals(
                    "Existing cached items must remain intact until a subsequent reload succeeds",
                    listOf("Old Shirt", "Shape"),
                    session.inventory.value.items[activeOutfitId].orEmpty().map { it.name }.sorted(),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun detachAllAttachmentsResultDetachesReconcilerOnlyNonHudAttachments(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val reconcilerBodyId = UUID.randomUUID()
                val reconcilerUnknownPointId = UUID.randomUUID()
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))

                session.attachmentStateReconciler.recordAttach(listOf(reconcilerBodyId), attachmentPt = 2) // Skull
                session.attachmentStateReconciler.recordAttach(listOf(reconcilerUnknownPointId), attachmentPt = 0) // Unknown / pending default

                assertEquals(AttachmentSlotKind.BODY, session.classifyAttachmentSlot(reconcilerBodyId))
                assertEquals(AttachmentSlotKind.UNKNOWN, session.classifyAttachmentSlot(reconcilerUnknownPointId))

                val res = session.detachAllAttachmentsResult(includeHuds = false)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                val ok = res as OutfitActionResult.Success
                assertEquals(1, ok.itemCount)
                assertTrue(
                    "Expected detail to note skipped unresolved attachment, got ${ok.detail}",
                    ok.detail?.contains("1 unresolved attachment skipped") == true,
                )

                val fallbackPackets = sim.awaitState(what = "1 DetachAttachmentIntoInv packet") {
                    it.packets.filter { p -> p.first == Msg.DetachAttachmentIntoInv }.takeIf { list -> list.size == 1 }
                }
                val detachedItemIds = fallbackPackets.map { pkt ->
                    val r = WireReader(pkt.second)
                    assertEquals(sim.agent, r.uuid())
                    r.uuid()
                }.toSet()
                assertEquals(setOf(reconcilerBodyId), detachedItemIds)
                assertFalse(reconcilerBodyId in session.wornAttachmentIds.value)
                assertTrue(
                    "Point-0 unresolved attachment must remain in wornAttachmentIds on body-only detach",
                    reconcilerUnknownPointId in session.wornAttachmentIds.value,
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun attachmentSlotClassificationCoversBodyHudAndUnknownPoints() {
        assertEquals(AttachmentSlotKind.UNKNOWN, WornAttachmentTracker.classifyPointId(null))
        assertEquals(AttachmentSlotKind.UNKNOWN, WornAttachmentTracker.classifyPointId(0))
        assertEquals(AttachmentSlotKind.UNKNOWN, WornAttachmentTracker.classifyPointId(-1))
        assertEquals(AttachmentSlotKind.UNKNOWN, WornAttachmentTracker.classifyPointId(0x80))
        assertEquals(AttachmentSlotKind.UNKNOWN, WornAttachmentTracker.classifyPointId(99))
        assertEquals(AttachmentSlotKind.BODY, WornAttachmentTracker.classifyPointId(1)) // Chest
        assertEquals(AttachmentSlotKind.BODY, WornAttachmentTracker.classifyPointId(39)) // Neck
        assertEquals(AttachmentSlotKind.HUD, WornAttachmentTracker.classifyPointId(AttachmentPoint.HUD_CENTER))
        assertEquals(AttachmentSlotKind.HUD, WornAttachmentTracker.classifyPointId(AttachmentPoint.HUD_TOP_RIGHT or 0x80))

        val reconciler = AttachmentStateReconciler()
        val scene = app.linkpoint.core.scene.SceneStore()
        val selfId = UUID.randomUUID()
        val bodyId = UUID.randomUUID()
        val hudId = UUID.randomUUID()
        val unknownId = UUID.randomUUID()
        reconciler.recordAttach(listOf(bodyId), attachmentPt = 2)
        reconciler.recordAttach(listOf(hudId), attachmentPt = AttachmentPoint.HUD_BOTTOM_LEFT)
        reconciler.recordAttach(listOf(unknownId), attachmentPt = 0)

        assertEquals(AttachmentSlotKind.BODY, reconciler.classifySlot(bodyId, scene, selfId))
        assertEquals(AttachmentSlotKind.HUD, reconciler.classifySlot(hudId, scene, selfId))
        assertEquals(AttachmentSlotKind.UNKNOWN, reconciler.classifySlot(unknownId, scene, selfId))
    }

    @Test
    fun detachAllAttachmentsResultSkipsUnknownCofItemsOnBodyOnlyAndDetachesAllWhenIncludeHudsTrue(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val unknownCofTargetId = UUID.randomUUID()
                val unknownCofLink = testItem(
                    parentId = cofId,
                    name = "Unrezzed HUD Or Accessory",
                    assetType = 24,
                    invType = 6,
                    assetId = unknownCofTargetId,
                )
                val bodyCofTargetId = UUID.randomUUID()
                val bodyCofLink = testItem(
                    parentId = cofId,
                    name = "Known Jacket",
                    assetType = 24,
                    invType = 6,
                    assetId = bodyCofTargetId,
                )
                val hudCofTargetId = UUID.randomUUID()
                val hudCofLink = testItem(
                    parentId = cofId,
                    name = "Known HUD",
                    assetType = 24,
                    invType = 6,
                    assetId = hudCofTargetId,
                )
                val http = testHttp(calls, folderItems = mapOf(cofId to listOf(unknownCofLink, bodyCofLink, hudCofLink)))
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolders(listOf(cofId))

                // Record unknown item in reconciler at point 0 as well to verify deduped counting across COF + reconciler.
                session.attachmentStateReconciler.recordAttach(listOf(unknownCofTargetId), attachmentPt = 0)
                session.attachmentStateReconciler.recordAttach(listOf(hudCofTargetId), attachmentPt = AttachmentPoint.HUD_TOP_RIGHT)

                // 1) Body-only detach with HUD + unknownCofTargetId (present in both COF and reconciler) +
                // unconfirmed bodyCofTargetId returns NotWorn noting 2 (not 3) unresolved attachments.
                val noBodyRes = session.detachAllAttachmentsResult(includeHuds = false)
                assertTrue("Expected NotWorn, got $noBodyRes", noBodyRes is OutfitActionResult.NotWorn)
                val noBodyDetail = (noBodyRes as OutfitActionResult.NotWorn).detail
                assertTrue(
                    "Expected deduplicated count of 2 unresolved attachments in NotWorn detail, got $noBodyDetail",
                    noBodyDetail?.contains("2 unresolved attachments") == true,
                )
                assertTrue("Must not send DetachAttachmentIntoInv for unknown item", sim.packets.none { it.first == Msg.DetachAttachmentIntoInv })
                assertTrue(unknownCofTargetId in session.wornAttachmentIds.value)
                assertTrue(
                    "Unknown COF link must remain intact",
                    session.inventory.value.items[cofId].orEmpty().any { it.assetId == unknownCofTargetId },
                )

                // 2) Now confirm bodyCofTargetId as BODY and run includeHuds = true -> detaches BODY, HUD, and UNKNOWN in one batch.
                session.attachmentStateReconciler.recordAttach(listOf(bodyCofTargetId), attachmentPt = 1) // Chest
                val allRes = session.detachAllAttachmentsResult(includeHuds = true)
                assertTrue("Expected Success, got $allRes", allRes is OutfitActionResult.Success)
                assertEquals(3, (allRes as OutfitActionResult.Success).itemCount)

                val fallbackPackets = sim.awaitState(what = "3 DetachAttachmentIntoInv packets") {
                    it.packets.filter { p -> p.first == Msg.DetachAttachmentIntoInv }.takeIf { list -> list.size == 3 }
                }
                val detachedIds = fallbackPackets.map { pkt ->
                    val r = WireReader(pkt.second)
                    assertEquals(sim.agent, r.uuid())
                    r.uuid()
                }.toSet()
                assertEquals(setOf(unknownCofTargetId, bodyCofTargetId, hudCofTargetId), detachedIds)
                assertFalse(unknownCofTargetId in session.wornAttachmentIds.value)
                assertFalse(bodyCofTargetId in session.wornAttachmentIds.value)
                assertFalse(hudCofTargetId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun detachAllAttachmentsResultBlocksReconcilerOnlyRlvaLockedAttachment(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val lockedChestId = UUID.randomUUID()
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))

                session.attachmentStateReconciler.recordAttach(listOf(lockedChestId), attachmentPt = 1) // Chest
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(UUID.randomUUID(), "RLVa Lock", "@detach:chest=n")

                val res = session.detachAllAttachmentsResult(includeHuds = false)

                assertTrue("Expected BlockedByRlva, got $res", res is OutfitActionResult.BlockedByRlva)
                assertTrue(
                    "Must not send DetachAttachmentIntoInv for RLVa-locked reconciler item",
                    sim.packets.none { it.first == Msg.DetachAttachmentIntoInv },
                )
                assertTrue("RLVa-locked item must remain in wornAttachmentIds", lockedChestId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun detachAllAttachmentsResultReturnsHudSpecificNotWornWhenOnlyHudsAreWorn(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val cofHudTargetId = UUID.randomUUID()
                val cofHudLink = testItem(
                    parentId = cofId,
                    name = "COF HUD",
                    assetType = 24,
                    invType = 6,
                    assetId = cofHudTargetId,
                )
                val http = testHttp(calls, folderItems = mapOf(cofId to listOf(cofHudLink)))
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }

                // 0) Nothing worn -> standard NotWorn message.
                val emptyRes = session.detachAllAttachmentsResult(includeHuds = false)
                assertEquals(OutfitActionResult.NotWorn("No attachments are currently worn."), emptyRes)

                // 1) Reconciler-only HUD -> HUD-specific NotWorn, no packets, HUD stays tracked.
                val reconcilerHudId = UUID.randomUUID()
                session.attachmentStateReconciler.recordAttach(listOf(reconcilerHudId), attachmentPt = AttachmentPoint.HUD_CENTER)

                val reconcilerOnlyRes = session.detachAllAttachmentsResult(includeHuds = false)
                assertEquals(OutfitActionResult.NotWorn("Only HUD attachments are currently worn."), reconcilerOnlyRes)
                assertTrue(reconcilerHudId in session.wornAttachmentIds.value)

                // 2) Add COF HUD (tracked as HUD point) and scene HUD -> still HUD-specific NotWorn, zero detach packets.
                session.fetchInventoryFolders(listOf(cofId))
                session.attachmentStateReconciler.recordAttach(listOf(cofHudTargetId), attachmentPt = AttachmentPoint.HUD_TOP_LEFT)
                val selfLocalId = 100L
                val sceneHudItemId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 3100L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = sceneHudItemId,
                    ),
                )

                val allHudsRes = session.detachAllAttachmentsResult(includeHuds = false)
                assertEquals(OutfitActionResult.NotWorn("Only HUD attachments are currently worn."), allHudsRes)
                assertTrue("Must not send ObjectDetach for HUDs", sim.packets.none { it.first == Msg.ObjectDetach })
                assertTrue("Must not send DetachAttachmentIntoInv for HUDs", sim.packets.none { it.first == Msg.DetachAttachmentIntoInv })
                assertTrue(reconcilerHudId in session.wornAttachmentIds.value)
                assertTrue(cofHudTargetId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun detachAllAttachmentsResultDeduplicatesReconcilerAgainstSceneTempAndWearables(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val sessionId = UUID.randomUUID()
                val sceneAttachId = UUID.randomUUID()
                val tempAttachId = UUID.randomUUID()
                val wornShirtId = UUID.randomUUID()

                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim, sessionId = sessionId))

                // Mark a wearable as worn.
                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = listOf(Triple(wornShirtId, UUID.randomUUID(), WearableType.SHIRT.code)),
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "worn SHIRT") { it[WearableType.SHIRT]?.isNotEmpty() == true }

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 1001L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2, // Skull
                        attachItemId = sceneAttachId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 1002L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 6, // Right Hand
                        attachItemId = tempAttachId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )

                // Mirror all three IDs into attachmentStateReconciler.
                session.attachmentStateReconciler.recordAttach(listOf(sceneAttachId, tempAttachId, wornShirtId), attachmentPt = 2)

                val res = session.detachAllAttachmentsResult(includeHuds = false)

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                assertEquals(2, (res as OutfitActionResult.Success).itemCount)
                val detachPackets = sim.awaitState(what = "1 ObjectDetach packet") {
                    it.packets.filter { p -> p.first == Msg.ObjectDetach }.takeIf { list -> list.isNotEmpty() }
                }
                assertEquals(setOf(1001L, 1002L), decodeObjectDetachLocalIds(detachPackets.single().second).toSet())
                assertTrue(
                    "Must not send DetachAttachmentIntoInv for scene, temp, or wearable items",
                    sim.packets.none { it.first == Msg.DetachAttachmentIntoInv },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultSkipsBrokenCyclicAndConfirmedMissingCofLinksAndEmitsInfoNotice(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val newFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f1")
                val validShirtId = UUID.randomUUID()
                val unloadedValidId = UUID.randomUUID()
                val missingTargetId = UUID.randomUUID()
                val selfCycleId = UUID.randomUUID()
                val cycleAId = UUID.randomUUID()
                val cycleBId = UUID.randomUUID()

                val cofItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Valid Shirt", assetType = 24, invType = 18, assetId = validShirtId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Unloaded Valid", assetType = 24, invType = 6, assetId = unloadedValidId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Null Link", assetType = 24, invType = 18, assetId = null),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Zero Link", assetType = 24, invType = 18, assetId = Messages.NULL_UUID),
                    testItem(id = selfCycleId, parentId = cofId, name = "Self Cycle", assetType = 24, invType = 18, assetId = selfCycleId),
                    testItem(id = cycleAId, parentId = cofId, name = "Cycle A", assetType = 24, invType = 18, assetId = cycleBId),
                    testItem(id = cycleBId, parentId = cofId, name = "Cycle B", assetType = 24, invType = 18, assetId = cycleAId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Missing Target", assetType = 24, invType = 18, assetId = missingTargetId),
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(cofId to cofItems),
                    createdFolderId = newFolderId,
                    preserveNullAssetId = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                session.confirmedMissingInventoryItemIds.add(missingTargetId)

                val result = session.saveCurrentOutfitResult("Resilient Look")

                assertTrue("Expected SaveOutfitResult.Success, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(newFolderId, success.folderId)
                assertEquals(2, success.linkedItemCount)
                assertEquals(6, success.skippedBrokenLinkCount)

                val linkPosts = calls.filter {
                    it.method == "POST" &&
                        it.url.startsWith("https://sim.test/ais/category/$newFolderId") &&
                        it.body?.contains("<key>links</key>") == true
                }
                assertEquals("Expected one AISv3 link batch for the new outfit folder", 1, linkPosts.size)
                val postedBody = linkPosts.single().body.orEmpty()
                assertTrue(postedBody.contains(validShirtId.toString()))
                assertTrue(postedBody.contains(unloadedValidId.toString()))
                assertFalse(postedBody.contains(Messages.NULL_UUID.toString()))
                assertFalse(postedBody.contains(selfCycleId.toString()))
                assertFalse(postedBody.contains(cycleAId.toString()))
                assertFalse(postedBody.contains(cycleBId.toString()))
                assertFalse(postedBody.contains(missingTargetId.toString()))

                val infoNotice = notices.awaitStateValue(what = "BrokenOutfitLinksSkipped info notice") { list ->
                    list.filterIsInstance<ViewerNotice.Info>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.BrokenOutfitLinksSkipped }
                }
                assertEquals(
                    SessionNoticeReason.BrokenOutfitLinksSkipped(6),
                    infoNotice.typedReason,
                )
                assertTrue(
                    "Should not emit ViewerNotice.Error on clean save with skipped broken links: ${notices.value}",
                    notices.value.none { it is ViewerNotice.Error },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceSkipsBrokenCyclicAndConfirmedMissingCofLinksPreservesNonLinksAndDeletesStaleLinks(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val keptTargetId = UUID.randomUUID()
                val newTargetId = UUID.randomUUID()
                val staleLinkId = UUID.randomUUID()
                val staleTargetId = UUID.randomUUID()
                val nonLinkNoteId = UUID.randomUUID()
                val missingTargetId = UUID.randomUUID()
                val selfCycleId = UUID.randomUUID()

                val cofItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Kept Shirt", assetType = 24, invType = 18, assetId = keptTargetId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "New Pants", assetType = 24, invType = 18, assetId = newTargetId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Null Link", assetType = 24, invType = 18, assetId = null),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Zero Link", assetType = 24, invType = 18, assetId = Messages.NULL_UUID),
                    testItem(id = selfCycleId, parentId = cofId, name = "Self Cycle", assetType = 24, invType = 18, assetId = selfCycleId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Missing Target", assetType = 24, invType = 18, assetId = missingTargetId),
                )
                val existingOutfitItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = activeOutfitId, name = "Kept Shirt", assetType = 24, invType = 18, assetId = keptTargetId),
                    testItem(id = staleLinkId, parentId = activeOutfitId, name = "Old Hat", assetType = 24, invType = 6, assetId = staleTargetId),
                    testItem(id = nonLinkNoteId, parentId = activeOutfitId, name = "Outfit Notes", assetType = 7, invType = 7, assetId = UUID.randomUUID()),
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to cofItems,
                        activeOutfitId to existingOutfitItems,
                    ),
                    preserveNullAssetId = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                session.confirmedMissingInventoryItemIds.add(missingTargetId)

                val result = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected OutfitActionResult.Success, got $result", result is OutfitActionResult.Success)
                val success = result as OutfitActionResult.Success
                assertEquals(2, success.itemCount)
                assertTrue(
                    "Expected skipped broken links note in update detail, got: ${success.detail}",
                    success.detail?.contains("Skipped 4 broken links") == true,
                )

                val linkPosts = calls.filter {
                    it.method == "POST" &&
                        it.url.startsWith("https://sim.test/ais/category/$activeOutfitId") &&
                        it.body?.contains("<key>links</key>") == true
                }
                assertEquals(1, linkPosts.size)
                val postedBody = linkPosts.single().body.orEmpty()
                assertTrue(postedBody.contains(newTargetId.toString()))
                assertFalse(postedBody.contains(Messages.NULL_UUID.toString()))
                assertFalse(postedBody.contains(selfCycleId.toString()))
                assertFalse(postedBody.contains(missingTargetId.toString()))

                val deletes = calls.filter { it.method == "DELETE" }
                assertTrue("Expected stale link $staleLinkId to be deleted", deletes.any { it.url.contains(staleLinkId.toString()) })
                assertTrue("Non-link item $nonLinkNoteId must be preserved", deletes.none { it.url.contains(nonLinkNoteId.toString()) })

                val infoNotice = notices.awaitStateValue(what = "BrokenOutfitLinksSkipped info notice") { list ->
                    list.filterIsInstance<ViewerNotice.Info>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.BrokenOutfitLinksSkipped }
                }
                assertEquals(
                    SessionNoticeReason.BrokenOutfitLinksSkipped(4),
                    infoNotice.typedReason,
                )
                assertTrue(
                    "Should not emit ViewerNotice.Error on clean update with skipped broken links: ${notices.value}",
                    notices.value.none { it is ViewerNotice.Error },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultWithAllBrokenCofLinksSendsNoLinkRequestsAndReturnsCleanSuccess(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val newFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f2")
                val missingTargetId = UUID.randomUUID()
                val selfCycleId = UUID.randomUUID()

                val cofItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Null Link", assetType = 24, invType = 18, assetId = null),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Zero Link", assetType = 24, invType = 18, assetId = Messages.NULL_UUID),
                    testItem(id = selfCycleId, parentId = cofId, name = "Self Cycle", assetType = 24, invType = 18, assetId = selfCycleId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Missing Target", assetType = 24, invType = 18, assetId = missingTargetId),
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(cofId to cofItems),
                    createdFolderId = newFolderId,
                    preserveNullAssetId = true,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                session.confirmedMissingInventoryItemIds.add(missingTargetId)

                val result = session.saveCurrentOutfitResult("All Broken")

                assertTrue("Expected SaveOutfitResult.Success, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(newFolderId, success.folderId)
                assertEquals(0, success.linkedItemCount)
                assertEquals(4, success.skippedBrokenLinkCount)

                val linkPosts = calls.filter {
                    it.method == "POST" &&
                        it.url.startsWith("https://sim.test/ais/category/$newFolderId") &&
                        it.body?.contains("<key>links</key>") == true
                }
                assertTrue("Must not send any AISv3 link creation requests when every COF link is broken", linkPosts.isEmpty())

                val infoNotice = notices.awaitStateValue(what = "BrokenOutfitLinksSkipped info notice") { list ->
                    list.filterIsInstance<ViewerNotice.Info>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.BrokenOutfitLinksSkipped }
                }
                assertEquals(
                    SessionNoticeReason.BrokenOutfitLinksSkipped(4),
                    infoNotice.typedReason,
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultSkipsLibraryWearablesAndAttachmentsAndReportsSkippedCount(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val newFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f3")
                val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
                val libraryClothingId = UUID.fromString("00000000-0000-4000-8000-000000000098")
                val personalShirtId = UUID.randomUUID()
                val libraryShapeId = UUID.randomUUID()
                val libraryHairId = UUID.randomUUID()

                val libraryItems = listOf(
                    testItem(id = libraryShapeId, parentId = libraryClothingId, name = "Starter Shape", assetType = 13, invType = 18),
                    testItem(id = libraryHairId, parentId = libraryClothingId, name = "Starter Hair", assetType = 6, invType = 6),
                )
                val cofItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Personal Shirt", assetType = 24, invType = 18, assetId = personalShirtId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Shape", assetType = 24, invType = 18, assetId = libraryShapeId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Starter Hair", assetType = 24, invType = 6, assetId = libraryHairId),
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to cofItems,
                        libraryClothingId to libraryItems,
                    ),
                    createdFolderId = newFolderId,
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(
                    testLogin(
                        sim = sim,
                        libraryRootId = libraryRootId.toString(),
                        librarySkeleton = listOf(
                            InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                            InventoryFolder(libraryClothingId, libraryRootId, "Clothing", 5, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                session.fetchInventoryFolder(libraryClothingId)

                val result = session.saveCurrentOutfitResult("Starter Mix")

                assertTrue("Expected SaveOutfitResult.Success, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(newFolderId, success.folderId)
                assertEquals(1, success.linkedItemCount)
                assertEquals(0, success.skippedBrokenLinkCount)
                assertEquals(2, success.skippedLibraryItemCount)

                val linkPosts = calls.filter {
                    it.method == "POST" &&
                        it.url.startsWith("https://sim.test/ais/category/$newFolderId") &&
                        it.body?.contains("<key>links</key>") == true
                }
                assertEquals(1, linkPosts.size)
                val postedBody = linkPosts.single().body.orEmpty()
                assertTrue(postedBody.contains(personalShirtId.toString()))
                assertFalse(postedBody.contains(libraryShapeId.toString()))
                assertFalse(postedBody.contains(libraryHairId.toString()))

                val infoNotice = notices.awaitStateValue(what = "LibraryOutfitItemsSkipped info notice") { list ->
                    list.filterIsInstance<ViewerNotice.Info>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.LibraryOutfitItemsSkipped }
                }
                assertEquals(
                    SessionNoticeReason.LibraryOutfitItemsSkipped(2),
                    infoNotice.typedReason,
                )
                assertTrue(
                    "Should not emit ViewerNotice.Error on clean save with skipped Library items: ${notices.value}",
                    notices.value.none { it is ViewerNotice.Error },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceSkipsLibraryAttachmentAndEmitsInfoNotice(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
                val libraryObjectsId = UUID.fromString("00000000-0000-4000-8000-000000000097")
                val keptShirtId = UUID.randomUUID()
                val newPantsId = UUID.randomUUID()
                val libraryAttachmentId = UUID.randomUUID()

                val cofItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Kept Shirt", assetType = 24, invType = 18, assetId = keptShirtId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "New Pants", assetType = 24, invType = 18, assetId = newPantsId),
                    testItem(id = UUID.randomUUID(), parentId = cofId, name = "Library Watch", assetType = 24, invType = 6, assetId = libraryAttachmentId),
                )
                val existingOutfitItems = listOf(
                    testItem(id = UUID.randomUUID(), parentId = activeOutfitId, name = "Kept Shirt", assetType = 24, invType = 18, assetId = keptShirtId),
                )

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to cofItems,
                        activeOutfitId to existingOutfitItems,
                        libraryObjectsId to listOf(
                            testItem(id = libraryAttachmentId, parentId = libraryObjectsId, name = "Library Watch", assetType = 6, invType = 6),
                        ),
                    ),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(
                    testLogin(
                        sim = sim,
                        libraryRootId = libraryRootId.toString(),
                        librarySkeleton = listOf(
                            InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
                            InventoryFolder(libraryObjectsId, libraryRootId, "Objects", 6, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                session.fetchInventoryFolder(libraryObjectsId)

                val result = session.updateCurrentOutfitInPlace(activeOutfitId)

                assertTrue("Expected OutfitActionResult.Success, got $result", result is OutfitActionResult.Success)
                val success = result as OutfitActionResult.Success
                assertEquals(2, success.itemCount)
                assertTrue(
                    "Expected skipped Library item note in update detail, got: ${success.detail}",
                    success.detail?.contains("Skipped 1 Library item") == true,
                )

                val linkPosts = calls.filter {
                    it.method == "POST" &&
                        it.url.startsWith("https://sim.test/ais/category/$activeOutfitId") &&
                        it.body?.contains("<key>links</key>") == true
                }
                assertEquals(1, linkPosts.size)
                val postedBody = linkPosts.single().body.orEmpty()
                assertTrue(postedBody.contains(newPantsId.toString()))
                assertFalse(postedBody.contains(libraryAttachmentId.toString()))

                val infoNotice = notices.awaitStateValue(what = "LibraryOutfitItemsSkipped info notice") { list ->
                    list.filterIsInstance<ViewerNotice.Info>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.LibraryOutfitItemsSkipped }
                }
                assertEquals(
                    SessionNoticeReason.LibraryOutfitItemsSkipped(1),
                    infoNotice.typedReason,
                )
                assertTrue(
                    "Should not emit ViewerNotice.Error on clean update with skipped Library item: ${notices.value}",
                    notices.value.none { it is ViewerNotice.Error },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceBatchesDescriptionUpdatesAndAppliesMergedVersionsOnPartialFailure(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val tatTargets = List(8) { UUID.randomUUID() }
                val tatAssets = List(8) { UUID.randomUUID() }

                // Existing outfit has reverse layer order so all 8 links require description PATCHes.
                val existingTatLinks = tatTargets.mapIndexed { idx, target ->
                    testItem(
                        parentId = activeOutfitId,
                        name = "Tattoo ${idx + 1}",
                        assetType = 24,
                        invType = 18,
                        description = "@140${7 - idx}",
                        assetId = target,
                        flags = WearableType.TATTOO.code,
                    )
                }
                val cofTatLinks = tatTargets.mapIndexed { idx, target ->
                    testItem(
                        parentId = cofId,
                        name = "Tattoo ${idx + 1}",
                        assetType = 24,
                        invType = 18,
                        description = "@140$idx",
                        assetId = target,
                        flags = WearableType.TATTOO.code,
                    )
                }
                val cofFolderLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = 25,
                    invType = 8,
                    assetId = activeOutfitId,
                )

                val baseHttp = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to (cofTatLinks + cofFolderLink),
                        activeOutfitId to existingTatLinks,
                    ),
                )
                val failLinkId = existingTatLinks[3].id.toString()
                val inFlight = AtomicInteger(0)
                val peakInFlight = AtomicInteger(0)
                val patchVersion = AtomicInteger(10)
                val twoInFlight = CompletableDeferred<Unit>()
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
                        if (method == "PATCH" && url.contains("/ais/item/")) {
                            calls += RecordedCall(method, url, body?.toString(Charsets.UTF_8))
                            val active = inFlight.incrementAndGet()
                            val _ = peakInFlight.accumulateAndGet(active, ::maxOf)
                            if (active >= 2) {
                                val _ = twoInFlight.complete(Unit)
                            }
                            try {
                                val _ = withTimeoutOrNull(250L) { twoInFlight.await() }
                                val itemId = url.substringAfterLast('/')
                                if (itemId == failLinkId) {
                                    return HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))
                                }
                                val ver = patchVersion.incrementAndGet()
                                val respXml = Llsd.toXml(
                                    mapOf(
                                        "item_id" to UUID.fromString(itemId),
                                        "_categories_versions" to mapOf(activeOutfitId.toString() to ver),
                                    ),
                                )
                                return HttpResponse(200, respXml.toByteArray(Charsets.UTF_8))
                            } finally {
                                val _ = inFlight.decrementAndGet()
                            }
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = MutableStateFlow<List<ViewerNotice>>(emptyList())
                val noticeCollector = scope.launch {
                    session.notices.collect { notice -> notices.value = notices.value + notice }
                }
                val sessionId = UUID.randomUUID()
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Set onFolderVersionsUpdated = null so version propagation relies on
                // ViewerSession handling PartialBatchUpdateItemPropertiesException.
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = AisClient(
                            transport = HttpAisTransport(http),
                            capabilityUrl = "https://sim.test/ais",
                            onFolderVersionsUpdated = null,
                        ),
                        udpDataSource = UdpInventoryDataSource(),
                    ),
                )

                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = tatTargets.mapIndexed { idx, target ->
                                Triple(target, tatAssets[idx], WearableType.TATTOO.code)
                            },
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "8 tattoos worn") { it[WearableType.TATTOO]?.size == 8 }
                calls.clear()

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)
                assertTrue("Expected Failed on partial PATCH 403, got $res", res is OutfitActionResult.Failed)
                assertTrue(
                    "Expected concurrent PATCH execution (peakInFlight in 2..6), got ${peakInFlight.get()}",
                    peakInFlight.get() in 2..6,
                )
                assertEquals(
                    "Merged folder version from PartialBatchUpdateItemPropertiesException must be applied",
                    17,
                    session.inventory.value.folders[activeOutfitId]?.version,
                )
                assertFalse("Outfit folder must be marked unloaded on partial PATCH failure", activeOutfitId in session.inventory.value.loaded)
                val errorNotice = notices.awaitStateValue(what = "UpdateOutfitLayerOrderFailed notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.UpdateOutfitLayerOrderFailed }
                }
                assertTrue(errorNotice.typedReason is SessionNoticeReason.UpdateOutfitLayerOrderFailed)
                noticeCollector.cancel()
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun updateCurrentOutfitInPlaceAppliesCategoryVersionsOnPartialBatchDeleteException(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val wornTarget = UUID.randomUUID()
                val wornAsset = UUID.randomUUID()
                val staleTarget1 = UUID.randomUUID()
                val staleTarget2 = UUID.randomUUID()

                val keptLink = testItem(
                    parentId = activeOutfitId,
                    name = "Kept Tattoo",
                    assetType = 24,
                    invType = 18,
                    description = "@1400",
                    assetId = wornTarget,
                    flags = WearableType.TATTOO.code,
                )
                val staleLink1 = testItem(
                    parentId = activeOutfitId,
                    name = "Stale Link 1",
                    assetType = 24,
                    invType = 18,
                    description = "",
                    assetId = staleTarget1,
                    flags = WearableType.TATTOO.code,
                )
                val staleLink2 = testItem(
                    parentId = activeOutfitId,
                    name = "Stale Link 2",
                    assetType = 24,
                    invType = 18,
                    description = "",
                    assetId = staleTarget2,
                    flags = WearableType.TATTOO.code,
                )
                val cofKeptLink = testItem(
                    parentId = cofId,
                    name = "Kept Tattoo",
                    assetType = 24,
                    invType = 18,
                    description = "@1400",
                    assetId = wornTarget,
                    flags = WearableType.TATTOO.code,
                )
                val cofFolderLink = testItem(
                    parentId = cofId,
                    name = "Formal Evening",
                    assetType = 25,
                    invType = 8,
                    assetId = activeOutfitId,
                )

                val baseHttp = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        cofId to listOf(cofKeptLink, cofFolderLink),
                        activeOutfitId to listOf(keptLink, staleLink1, staleLink2),
                    ),
                )
                val failLinkId = staleLink2.id.toString()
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
                        if (method == "DELETE" && url.contains("/ais/item/")) {
                            calls += RecordedCall(method, url, body?.toString(Charsets.UTF_8))
                            val itemId = url.substringAfterLast('/')
                            if (itemId == failLinkId) {
                                return HttpResponse(403, "Forbidden".toByteArray(Charsets.UTF_8))
                            }
                            val respXml = Llsd.toXml(
                                mapOf(
                                    "_categories_versions" to mapOf(activeOutfitId.toString() to 23),
                                ),
                            )
                            return HttpResponse(200, respXml.toByteArray(Charsets.UTF_8))
                        }
                        return baseHttp.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    }
                }
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = MutableStateFlow<List<ViewerNotice>>(emptyList())
                val noticeCollector = scope.launch {
                    session.notices.collect { notice -> notices.value = notices.value + notice }
                }
                val sessionId = UUID.randomUUID()
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                // Set onFolderVersionsUpdated = null so version propagation relies on
                // ViewerSession handling PartialBatchDeleteException.
                session.setInventoryRepositoryForTest(
                    InventoryRepository(
                        aisClient = AisClient(
                            transport = HttpAisTransport(http),
                            capabilityUrl = "https://sim.test/ais",
                            onFolderVersionsUpdated = null,
                        ),
                        udpDataSource = UdpInventoryDataSource(),
                    ),
                )

                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = listOf(Triple(wornTarget, wornAsset, WearableType.TATTOO.code)),
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "1 tattoo worn") { it[WearableType.TATTOO]?.size == 1 }
                calls.clear()

                val res = session.updateCurrentOutfitInPlace(activeOutfitId)
                assertTrue("Expected Failed on partial DELETE 403, got $res", res is OutfitActionResult.Failed)
                val failed = res as OutfitActionResult.Failed
                assertTrue("Expected firstError message in Failed reason, got: ${failed.reason}", "403" in failed.reason)
                assertEquals(
                    "Merged folder version from PartialBatchDeleteException must be applied",
                    23,
                    session.inventory.value.folders[activeOutfitId]?.version,
                )
                assertFalse("Outfit folder must be marked unloaded on partial DELETE failure", activeOutfitId in session.inventory.value.loaded)
                val errorNotice = notices.awaitStateValue(what = "RemoveStaleOutfitLinksFailed notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .firstOrNull { it.typedReason is SessionNoticeReason.RemoveStaleOutfitLinksFailed }
                }
                val reason = errorNotice.typedReason as SessionNoticeReason.RemoveStaleOutfitLinksFailed
                assertEquals(failed.reason, reason.detail)
                noticeCollector.cancel()
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun detachAllHudsResultDetachesSceneTempCofAndReconcilerHudsWhileKeepingBodyAndLockedHuds(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val cofHudTargetId = UUID.randomUUID()
                val cofHudLink = testItem(
                    parentId = cofId,
                    name = "Unresolved COF HUD",
                    assetType = 24,
                    invType = 6,
                    assetId = cofHudTargetId,
                )
                val cofBodyTargetId = UUID.randomUUID()
                val cofBodyLink = testItem(
                    parentId = cofId,
                    name = "Unresolved COF Hat",
                    assetType = 24,
                    invType = 6,
                    assetId = cofBodyTargetId,
                )
                val http = testHttp(calls, folderItems = mapOf(cofId to listOf(cofHudLink, cofBodyLink)))
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolders(listOf(cofId))

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))

                val hud1ItemId = UUID.randomUUID()
                val hud2ItemId = UUID.randomUUID()
                val tempHudItemId = UUID.randomUUID()
                val lockedHudFullId = UUID.randomUUID()
                val lockedHudItemId = UUID.randomUUID()
                val bodyItemId = UUID.randomUUID()

                session.scene.putForTest(
                    SimObject(
                        localId = 3001L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_CENTER,
                        attachItemId = hud1ItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 3002L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                        attachItemId = hud2ItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 3003L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                        attachItemId = tempHudItemId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 3004L,
                        fullId = lockedHudFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = lockedHudItemId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 4001L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2, // Skull (body)
                        attachItemId = bodyItemId,
                    ),
                )

                session.attachmentStateReconciler.recordAttach(listOf(cofHudTargetId), attachmentPt = AttachmentPoint.HUD_BOTTOM_LEFT)
                session.attachmentStateReconciler.recordAttach(listOf(cofBodyTargetId), attachmentPt = 6) // Right Hand
                session.attachmentStateReconciler.recordAttach(listOf(bodyItemId), attachmentPt = 2)
                session.attachmentStateReconciler.recordAttach(listOf(lockedHudItemId), attachmentPt = AttachmentPoint.HUD_TOP_RIGHT)

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(lockedHudFullId, "Locked HUD", "@detach=n")

                val res = session.detachAllHudsResult()

                assertTrue("Expected Success, got $res", res is OutfitActionResult.Success)
                val ok = res as OutfitActionResult.Success
                assertEquals(4, ok.itemCount) // 2 scene HUDs + 1 temp HUD + 1 COF HUD
                assertEquals(setOf(3001L, 3002L, 3003L), ok.detachedLocalIds)
                assertTrue("Unlocked HUD 1 item ID must be reported detached", hud1ItemId in ok.detachedItemIds)
                assertTrue("Unlocked HUD 2 item ID must be reported detached", hud2ItemId in ok.detachedItemIds)
                assertTrue("Unlocked temporary HUD item ID must be reported detached", tempHudItemId in ok.detachedItemIds)
                assertTrue("Unlocked COF HUD target ID must be reported detached", cofHudTargetId in ok.detachedItemIds)
                assertFalse("RLVa-locked HUD localId must not be reported detached", 3004L in ok.detachedLocalIds)
                assertFalse("RLVa-locked HUD itemId must not be reported detached", lockedHudItemId in ok.detachedItemIds)
                assertFalse("RLVa-locked HUD fullId must not be reported detached", lockedHudFullId in ok.detachedItemIds)
                assertFalse("Body attachment localId must not be reported detached", 4001L in ok.detachedLocalIds)
                assertFalse("Body attachment itemId must not be reported detached", bodyItemId in ok.detachedItemIds)
                assertFalse("Body COF attachment must not be reported detached", cofBodyTargetId in ok.detachedItemIds)
                assertTrue("Expected HUD wording and RLVa lock count in detail: ${ok.detail}", ok.detail?.contains("HUDs") == true)
                assertTrue("Expected locked RLVa count in detail: ${ok.detail}", ok.detail?.contains("1 locked by RLVa") == true)

                val detachPackets = sim.awaitState(what = "1 ObjectDetach packet") {
                    it.packets.filter { p -> p.first == Msg.ObjectDetach }.takeIf { list -> list.isNotEmpty() }
                }
                assertEquals(1, detachPackets.size)
                val sentLocalIds = decodeObjectDetachLocalIds(detachPackets.single().second).toSet()
                assertEquals(setOf(3001L, 3002L, 3003L), sentLocalIds)
                assertFalse("RLVa-locked HUD must not be detached", 3004L in sentLocalIds)
                assertFalse("Body attachment must not be detached", 4001L in sentLocalIds)

                val fallbackPackets = sim.awaitState(what = "1 DetachAttachmentIntoInv packet") {
                    it.packets.filter { p -> p.first == Msg.DetachAttachmentIntoInv }.takeIf { list -> list.isNotEmpty() }
                }
                assertEquals(1, fallbackPackets.size)
                val fbReader = WireReader(fallbackPackets.single().second)
                assertEquals(sim.agent, fbReader.uuid())
                assertEquals(cofHudTargetId, fbReader.uuid())

                assertFalse("Detached COF HUD must be removed from wornAttachmentIds", cofHudTargetId in session.wornAttachmentIds.value)
                assertTrue("Body COF attachment must remain worn", cofBodyTargetId in session.wornAttachmentIds.value)
                assertTrue("Scene body attachment must remain worn", bodyItemId in session.wornAttachmentIds.value)
                assertTrue("RLVa-locked HUD must remain worn", lockedHudItemId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun detachAllHudsResultReturnsBlockedByRlvaWhenAllHudsLockedAndNotWornWhenOnlyBodyWorn(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))

                // 0) Nothing worn -> HUD-specific NotWorn.
                assertEquals(OutfitActionResult.NotWorn("No HUDs are currently worn."), session.detachAllHudsResult())

                // 1) Only body attachment worn -> still NotWorn and zero packets sent.
                val selfLocalId = 100L
                val bodyItemId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 4100L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2, // Skull
                        attachItemId = bodyItemId,
                    ),
                )
                assertEquals(OutfitActionResult.NotWorn("No HUDs are currently worn."), session.detachAllHudsResult())
                assertTrue("Must not send ObjectDetach when only body is worn", sim.packets.none { it.first == Msg.ObjectDetach })

                // 2) Add one RLVa-locked HUD -> BlockedByRlva and zero packets sent.
                val lockedHudFullId = UUID.randomUUID()
                session.scene.putForTest(
                    SimObject(
                        localId = 3200L,
                        fullId = lockedHudFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_CENTER,
                        attachItemId = UUID.randomUUID(),
                    ),
                )
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(lockedHudFullId, "Locked HUD", "@detach=n")

                val lockedRes = session.detachAllHudsResult()
                assertTrue("Expected BlockedByRlva, got $lockedRes", lockedRes is OutfitActionResult.BlockedByRlva)
                assertTrue(
                    "Expected HUD-specific RLVa message, got ${(lockedRes as OutfitActionResult.BlockedByRlva).reason}",
                    lockedRes.reason?.contains("HUDs") == true,
                )
                assertTrue("Must not send ObjectDetach for locked HUD", sim.packets.none { it.first == Msg.ObjectDetach })
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun detachAllHudsResultReportsUnresolvedAttachmentsInsteadOfNoHudsWorn(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val unknownCofTargetId = UUID.randomUUID()
                val unknownCofLink = testItem(
                    parentId = cofId,
                    name = "Unrezzed HUD",
                    assetType = 24,
                    invType = 6,
                    assetId = unknownCofTargetId,
                )
                val confirmedHudTargetId = UUID.randomUUID()
                val http = testHttp(calls, folderItems = mapOf(cofId to listOf(unknownCofLink)))
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolders(listOf(cofId))

                // 1) Only unresolved attachment present -> NotWorn reports unresolved attachment instead of "No HUDs are currently worn."
                val unresolvedOnlyRes = session.detachAllHudsResult()
                assertTrue("Expected NotWorn, got $unresolvedOnlyRes", unresolvedOnlyRes is OutfitActionResult.NotWorn)
                val notWornDetail = (unresolvedOnlyRes as OutfitActionResult.NotWorn).detail
                assertNotEquals("No HUDs are currently worn.", notWornDetail)
                assertTrue(
                    "Expected unresolved verification wording in detail, got $notWornDetail",
                    notWornDetail?.contains("1 unresolved attachment") == true,
                )
                assertTrue("Must not send DetachAttachmentIntoInv for unresolved item", sim.packets.none { it.first == Msg.DetachAttachmentIntoInv })

                // 2) Add a confirmed HUD alongside the unresolved item -> detaches confirmed HUD, skips unresolved item, notes it in detail.
                session.attachmentStateReconciler.recordAttach(listOf(confirmedHudTargetId), attachmentPt = AttachmentPoint.HUD_CENTER)
                val mixedRes = session.detachAllHudsResult()
                assertTrue("Expected Success, got $mixedRes", mixedRes is OutfitActionResult.Success)
                val ok = mixedRes as OutfitActionResult.Success
                assertEquals(1, ok.itemCount)
                assertTrue("Fallback-only detach must report empty detachedLocalIds", ok.detachedLocalIds.isEmpty())
                assertEquals(setOf(confirmedHudTargetId), ok.detachedItemIds)
                assertTrue(
                    "Expected detail to note skipped unresolved attachment, got ${ok.detail}",
                    ok.detail?.contains("1 unresolved attachment skipped") == true,
                )

                val fallbackPackets = sim.awaitState(what = "1 DetachAttachmentIntoInv packet for confirmed HUD") {
                    it.packets.filter { p -> p.first == Msg.DetachAttachmentIntoInv }.takeIf { list -> list.size == 1 }
                }
                val r = WireReader(fallbackPackets.single().second)
                assertEquals(sim.agent, r.uuid())
                assertEquals(confirmedHudTargetId, r.uuid())
                assertFalse(confirmedHudTargetId in session.wornAttachmentIds.value)
                assertTrue(
                    "Unresolved COF link must remain intact",
                    session.inventory.value.items[cofId].orEmpty().any { it.assetId == unknownCofTargetId },
                )
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun detachAllHudsResultExcludesLockedNullItemAndLockedTempHudsFromDetachedIds(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val session = ViewerSession(testHttp(calls), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))

                val selfLocalId = 100L
                val lockedNullFullId = UUID.randomUUID()
                val lockedTempFullId = UUID.randomUUID()
                val lockedTempItemId = UUID.randomUUID()
                val fallbackHudTargetId = UUID.randomUUID()
                val unlockedHudFullId = UUID.randomUUID()
                val unlockedHudItemId = UUID.randomUUID()

                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 3501L,
                        fullId = lockedNullFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_CENTER,
                        attachItemId = null,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 3502L,
                        fullId = lockedTempFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                        attachItemId = lockedTempItemId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(lockedNullFullId, "Locked Null HUD", "@detach=n")
                val _ = session.rlva.processCommand(lockedTempFullId, "Locked Temp HUD", "@detach=n")

                // 1) Fallback-only partial detach: locked null-itemId + locked temp HUD remain untouched.
                session.attachmentStateReconciler.recordAttach(
                    listOf(fallbackHudTargetId),
                    attachmentPt = AttachmentPoint.HUD_BOTTOM_LEFT,
                )
                val fallbackRes = session.detachAllHudsResult()
                assertTrue("Expected Success, got $fallbackRes", fallbackRes is OutfitActionResult.Success)
                val fallbackOk = fallbackRes as OutfitActionResult.Success
                assertEquals(1, fallbackOk.itemCount)
                assertTrue("Fallback-only detach must not include locked scene localIds", fallbackOk.detachedLocalIds.isEmpty())
                assertEquals(setOf(fallbackHudTargetId), fallbackOk.detachedItemIds)
                assertFalse("Temporary HUD must remain excluded from wornAttachmentIds", lockedTempItemId in session.wornAttachmentIds.value)

                // 2) Add an unlocked scene HUD and re-run: only unlocked HUD localId/itemId are reported detached.
                session.scene.putForTest(
                    SimObject(
                        localId = 3503L,
                        fullId = unlockedHudFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                        attachItemId = unlockedHudItemId,
                    ),
                )
                val sceneRes = session.detachAllHudsResult()
                assertTrue("Expected Success, got $sceneRes", sceneRes is OutfitActionResult.Success)
                val sceneOk = sceneRes as OutfitActionResult.Success
                assertEquals(1, sceneOk.itemCount)
                assertEquals(setOf(3503L), sceneOk.detachedLocalIds)
                assertTrue(unlockedHudItemId in sceneOk.detachedItemIds)
                assertTrue(unlockedHudFullId in sceneOk.detachedItemIds)
                assertFalse(3501L in sceneOk.detachedLocalIds)
                assertFalse(3502L in sceneOk.detachedLocalIds)
                assertFalse(lockedNullFullId in sceneOk.detachedItemIds)
                assertFalse(lockedTempFullId in sceneOk.detachedItemIds)
                assertFalse(lockedTempItemId in sceneOk.detachedItemIds)
                assertFalse("Temporary HUD must remain excluded from wornAttachmentIds", lockedTempItemId in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun removeAllClothesResultEnforcesUnsharedUnwearOnCofOnlyWearables(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val sessionId = UUID.randomUUID()
                val shapeId = UUID.randomUUID()
                val cofOnlyUnsharedShirtId = UUID.randomUUID()
                val cofOnlyShirtLinkId = UUID.randomUUID()

                val http = testHttp(
                    calls = calls,
                    folderItems = mapOf(
                        activeOutfitId to listOf(
                            testItem(id = cofOnlyUnsharedShirtId, parentId = activeOutfitId, name = "Unshared COF Shirt", assetType = 5, flags = WearableType.SHIRT.code),
                        ),
                        cofId to listOf(
                            testItem(
                                id = cofOnlyShirtLinkId,
                                parentId = cofId,
                                name = "Unshared COF Shirt",
                                assetType = ViewerSession.AT_LINK,
                                invType = 18,
                                assetId = cofOnlyUnsharedShirtId,
                                flags = WearableType.SHIRT.code,
                            ),
                        ),
                    ),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim, sessionId = sessionId))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }

                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        buildAgentWearablesUpdate(
                            agentId = sim.agent,
                            sessionId = sessionId,
                            wearables = listOf(Triple(shapeId, UUID.randomUUID(), WearableType.SHAPE.code)),
                        ),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "worn shape") {
                    it[WearableType.SHAPE]?.isNotEmpty() == true
                }
                session.fetchInventoryFolders(listOf(cofId, activeOutfitId))

                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedunwear=n")

                val deletesBefore = calls.count { it.method == "DELETE" }
                val wearingBefore = sim.packets.count { it.first == Msg.AgentIsNowWearing }

                val blockedRes = session.removeAllClothesResult()
                assertTrue("Expected BlockedByRlva for COF-only unshared wearable, got $blockedRes", blockedRes is OutfitActionResult.BlockedByRlva)
                assertEquals(deletesBefore, calls.count { it.method == "DELETE" })
                assertEquals(wearingBefore, sim.packets.count { it.first == Msg.AgentIsNowWearing })
                assertTrue(
                    "COF-only unshared shirt link must remain intact under @unsharedunwear=n",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofOnlyShirtLinkId },
                )

                // Releasing @unsharedunwear=n allows COF-only cleanup to proceed.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@unsharedunwear=y")
                val allowedRes = session.removeAllClothesResult()
                assertTrue("Expected Success after releasing @unsharedunwear=n, got $allowedRes", allowedRes is OutfitActionResult.Success)
                assertEquals(1, (allowedRes as OutfitActionResult.Success).itemCount)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultAvoidsDuplicateFolderAndLinksUnderPostCommit503AndIoException(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val calls = CopyOnWriteArrayList<RecordedCall>()
                val committedOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000f9")
                val shirtTargetId = UUID.fromString("00000000-0000-4000-8000-000000000501")
                val committedLinkId = UUID.fromString("00000000-0000-4000-8000-000000000601")
                val cofShirtLink = testItem(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000502"),
                    parentId = cofId,
                    name = "Fault Resilient Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirtTargetId,
                )
                val serverSubfolders = CopyOnWriteArrayList<Map<String, Any>>()
                val serverOutfitLinks = CopyOnWriteArrayList<InventoryItem>()
                val folderPostUrls = CopyOnWriteArrayList<String>()
                val linkPostUrls = CopyOnWriteArrayList<String>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        val bodyStr = body?.toString(Charsets.UTF_8)
                        calls += RecordedCall(method, url, bodyStr)
                        return when {
                            method == "POST" && url == "https://sim.test/seed" -> HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        "InventoryAPIv3" to "https://sim.test/ais",
                                        "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                    ),
                                ).toByteArray(),
                            )

                            method == "POST" && url == "https://sim.test/fetch" -> {
                                val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                                val requested = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                                    (entry as? Map<*, *>)?.get("folder_id") as? UUID
                                }
                                val respFolders = requested.map { fid ->
                                    val itemsList = when (fid) {
                                        cofId -> listOf(cofShirtLink)
                                        committedOutfitFolderId -> serverOutfitLinks.toList()
                                        else -> emptyList()
                                    }
                                    val categoriesList = when (fid) {
                                        myOutfitsId -> serverSubfolders.toList()
                                        else -> emptyList()
                                    }
                                    mapOf(
                                        "folder_id" to fid,
                                        "version" to 2,
                                        "descendents" to (itemsList.size + categoriesList.size),
                                        "categories" to categoriesList,
                                        "items" to itemsList.map { item ->
                                            mapOf(
                                                "item_id" to item.id,
                                                "parent_id" to fid,
                                                "name" to item.name,
                                                "type" to item.assetType,
                                                "inv_type" to item.invType,
                                                "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                                                "flags" to item.flags,
                                                "desc" to item.description,
                                            )
                                        },
                                    )
                                }
                                HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                            }

                            method == "POST" && url.startsWith("https://sim.test/ais/category/$myOutfitsId?tid=") -> {
                                folderPostUrls += url
                                // Server commits the new outfit folder on first request, then returns HTTP 503
                                if (serverSubfolders.isEmpty()) {
                                    serverSubfolders += mapOf(
                                        "folder_id" to committedOutfitFolderId,
                                        "parent_id" to myOutfitsId,
                                        "name" to "Fault Resilient Look",
                                        "type_default" to 47,
                                        "version" to 1,
                                    )
                                }
                                HttpResponse(503, "Service Unavailable after commit".toByteArray())
                            }

                            method == "POST" && url.startsWith("https://sim.test/ais/category/$committedOutfitFolderId?tid=") -> {
                                linkPostUrls += url
                                // Server commits the outfit link on first request, then drops connection (IOException)
                                if (serverOutfitLinks.isEmpty()) {
                                    serverOutfitLinks += testItem(
                                        id = committedLinkId,
                                        parentId = committedOutfitFolderId,
                                        name = cofShirtLink.name,
                                        assetType = 24,
                                        invType = 18,
                                        assetId = shirtTargetId,
                                    )
                                }
                                throw java.io.IOException("connection reset after link commit")
                            }

                            method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId?tid=") -> {
                                // Base-outfit AT_LINK_FOLDER update in COF succeeds over AIS
                                val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                                val links = (req?.get("links") as? List<*>).orEmpty()
                                val createdLinks = links.map { entry ->
                                    val m = entry as? Map<*, *>
                                    mapOf(
                                        "item_id" to UUID.randomUUID(),
                                        "linked_id" to (m?.get("linked_id") ?: UUID.randomUUID()),
                                        "name" to (m?.get("name") ?: ""),
                                    )
                                }
                                HttpResponse(
                                    200,
                                    Llsd.toXml(
                                        mapOf(
                                            "_embedded" to mapOf("links" to createdLinks),
                                            "_categories_state" to mapOf(cofId.toString() to 3),
                                        ),
                                    ).toByteArray(),
                                )
                            }

                            else -> HttpResponse(404, "Not Found".toByteArray())
                        }
                    }
                }

                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }

                val result = session.saveCurrentOutfitResult("Fault Resilient Look")

                assertTrue("Expected SaveOutfitResult.Success, got $result", result is SaveOutfitResult.Success)
                val success = result as SaveOutfitResult.Success
                assertEquals(committedOutfitFolderId, success.folderId)
                assertEquals(1, success.linkedItemCount)

                // Folder creation retried with the exact same ?tid= and reconciled without UDP CreateInventoryFolder
                assertEquals("createFolder must retry within budget (1 + 3 = 4 attempts)", 4, folderPostUrls.size)
                assertEquals("All createFolder retries must reuse identical ?tid= URL", 1, folderPostUrls.toSet().size)
                assertEquals(
                    "Reconciled outfit folder must not send UDP CreateInventoryFolder",
                    0,
                    sim.packets.count { it.first == Msg.CreateInventoryFolder },
                )

                // Link creation retried with the exact same ?tid= and reconciled without UDP LinkInventoryItem
                assertEquals("postLinkChunk must retry within budget (1 + 3 = 4 attempts)", 4, linkPostUrls.size)
                assertEquals("All postLinkChunk retries must reuse identical ?tid= URL", 1, linkPostUrls.toSet().size)
                assertEquals(
                    "Reconciled outfit links must not send UDP LinkInventoryItem",
                    0,
                    sim.packets.count { it.first == Msg.LinkInventoryItem },
                )
                assertEquals("Server must have exactly 1 outfit folder", 1, serverSubfolders.size)
                assertEquals("Server must have exactly 1 outfit link", 1, serverOutfitLinks.size)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun saveCurrentOutfitResultFailsClosedWhenParentFolderUnloadedAndPreExistingOutfitExists(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val existingOutfitFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000fa")
                val shirtTargetId = UUID.fromString("00000000-0000-4000-8000-000000000511")
                val cofShirtLink = testItem(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000512"),
                    parentId = cofId,
                    name = "PreExisting Collision Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = shirtTargetId,
                )
                val folderPostUrls = CopyOnWriteArrayList<String>()
                val existingOutfitLinkPosts = CopyOnWriteArrayList<String>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when {
                        method == "POST" && url == "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "InventoryAPIv3" to "https://sim.test/ais",
                                    "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                ),
                            ).toByteArray(),
                        )

                        method == "POST" && url == "https://sim.test/fetch" -> {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                            val requested = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                                (entry as? Map<*, *>)?.get("folder_id") as? UUID
                            }
                            if (requested == listOf(myOutfitsId) && folderPostUrls.isEmpty()) {
                                // Best-effort pre-load fails across retries, leaving My Outfits unloaded.
                                HttpResponse(503, "My Outfits temporarily unavailable".toByteArray())
                            } else {
                                val respFolders = requested.map { fid ->
                                    val itemsList = when (fid) {
                                        cofId -> listOf(cofShirtLink)
                                        else -> emptyList()
                                    }
                                    val categoriesList = when (fid) {
                                        myOutfitsId -> listOf(
                                            mapOf(
                                                "folder_id" to existingOutfitFolderId,
                                                "parent_id" to myOutfitsId,
                                                "name" to "Existing Look",
                                                "type_default" to 47,
                                                "version" to 1,
                                            ),
                                        )

                                        else -> emptyList()
                                    }
                                    mapOf(
                                        "folder_id" to fid,
                                        "version" to 2,
                                        "descendents" to (itemsList.size + categoriesList.size),
                                        "categories" to categoriesList,
                                        "items" to itemsList.map { item ->
                                            mapOf(
                                                "item_id" to item.id,
                                                "parent_id" to fid,
                                                "name" to item.name,
                                                "type" to item.assetType,
                                                "inv_type" to item.invType,
                                                "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                                                "flags" to item.flags,
                                                "desc" to item.description,
                                            )
                                        },
                                    )
                                }
                                HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                            }
                        }

                        method == "POST" && url.startsWith("https://sim.test/ais/category/$myOutfitsId?tid=") -> {
                            folderPostUrls += url
                            // Uncommitted AISv3 fault: server does NOT create a new folder.
                            HttpResponse(503, "Service Unavailable before commit".toByteArray())
                        }

                        method == "POST" && url.startsWith("https://sim.test/ais/category/$existingOutfitFolderId?tid=") -> {
                            existingOutfitLinkPosts += url
                            HttpResponse(500, "Must not write into pre-existing outfit folder".toByteArray())
                        }

                        else -> HttpResponse(404, "Not Found".toByteArray())
                    }
                }

                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }
                assertFalse("My Outfits must start unloaded", myOutfitsId in session.inventory.value.loaded)

                val result = session.saveCurrentOutfitResult("Existing Look")

                assertTrue("Expected SaveOutfitResult.Failed when parent folder is unloaded, got $result", result is SaveOutfitResult.Failed)
                assertFalse("My Outfits must remain unloaded after failed pre-load and fail-closed fault", myOutfitsId in session.inventory.value.loaded)
                assertEquals("createFolder must retry within budget (1 + 3 = 4 attempts)", 4, folderPostUrls.size)
                assertTrue(
                    "Fail-closed reconciliation must never write links into pre-existing outfit folder",
                    existingOutfitLinkPosts.isEmpty(),
                )
                assertEquals(
                    "Fail-closed reconciliation must not fall back to UDP CreateInventoryFolder",
                    0,
                    sim.packets.count { it.first == Msg.CreateInventoryFolder },
                )
                assertEquals(
                    "Fail-closed reconciliation must not send UDP LinkInventoryItem",
                    0,
                    sim.packets.count { it.first == Msg.LinkInventoryItem },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun replaceInventoryLinksFailsClosedWhenTargetFolderEvictedAndPreExistingLinkMatches(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val oldShirtId = UUID.fromString("00000000-0000-4000-8000-000000000701")
                val replacementShirtId = UUID.fromString("00000000-0000-4000-8000-000000000702")
                val oldShirtLink = testItem(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000703"),
                    parentId = activeOutfitId,
                    name = "Replacement Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = oldShirtId,
                )
                val preExistingReplacementLink = testItem(
                    id = UUID.fromString("00000000-0000-4000-8000-000000000704"),
                    parentId = activeOutfitId,
                    name = "Replacement Shirt",
                    assetType = 24,
                    invType = 18,
                    assetId = replacementShirtId,
                )
                val replacementShirtItem = testItem(
                    id = replacementShirtId,
                    parentId = rootId,
                    name = "Replacement Shirt",
                    assetType = 5,
                    invType = 18,
                )
                val linkPostUrls = CopyOnWriteArrayList<String>()
                val deleteCalls = CopyOnWriteArrayList<String>()

                val http = object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                    override suspend fun request(
                        method: String,
                        url: String,
                        body: ByteArray?,
                        contentType: String?,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when {
                        method == "POST" && url == "https://sim.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "InventoryAPIv3" to "https://sim.test/ais",
                                    "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                ),
                            ).toByteArray(),
                        )

                        method == "POST" && url == "https://sim.test/fetch" -> {
                            val req = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                            val requested = (req?.get("folders") as? List<*>).orEmpty().mapNotNull { entry ->
                                (entry as? Map<*, *>)?.get("folder_id") as? UUID
                            }
                            val respFolders = requested.map { fid ->
                                val itemsList = when (fid) {
                                    activeOutfitId -> listOf(oldShirtLink, preExistingReplacementLink)
                                    rootId -> listOf(replacementShirtItem)
                                    else -> emptyList()
                                }
                                mapOf(
                                    "folder_id" to fid,
                                    "version" to 2,
                                    "descendents" to itemsList.size,
                                    "categories" to emptyList<Map<String, Any>>(),
                                    "items" to itemsList.map { item ->
                                        mapOf(
                                            "item_id" to item.id,
                                            "parent_id" to fid,
                                            "name" to item.name,
                                            "type" to item.assetType,
                                            "inv_type" to item.invType,
                                            "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                                            "flags" to item.flags,
                                            "desc" to item.description,
                                        )
                                    },
                                )
                            }
                            HttpResponse(200, Llsd.toXml(mapOf("folders" to respFolders)).toByteArray())
                        }

                        method == "POST" && url.startsWith("https://sim.test/ais/category/$activeOutfitId?tid=") -> {
                            linkPostUrls += url
                            // Uncommitted AISv3 fault: server does NOT create a replacement link.
                            HttpResponse(503, "Service Unavailable before link commit".toByteArray())
                        }

                        method == "DELETE" && url.startsWith("https://sim.test/ais/") -> {
                            deleteCalls += url
                            HttpResponse(500, "Must not delete old link after fail-closed fault".toByteArray())
                        }

                        else -> HttpResponse(404, "Not Found".toByteArray())
                    }
                }

                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(testLogin(sim))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3") { it["InventoryAPIv3"] != null }

                // Load the outfit folder, then move active folder away and evict it via memory trim.
                session.fetchInventoryFolder(activeOutfitId)
                assertTrue("Outfit folder must be loaded before eviction", activeOutfitId in session.inventory.value.loaded)
                session.fetchInventoryFolder(cofId)
                val evictedCount = session.trimInventoryMemory(aggressive = true)
                assertTrue("Expected aggressive trim to evict cold outfit folder", evictedCount > 0)
                assertFalse("Outfit folder must be evicted from loaded state", activeOutfitId in session.inventory.value.loaded)

                val result = session.replaceInventoryLinksAsync(
                    links = listOf(oldShirtLink),
                    replacementTarget = replacementShirtItem,
                )

                assertEquals("Evicted folder fault must not report replaced links", 0, result.succeededCount)
                assertEquals("Evicted folder fault must fail closed on link creation", 1, result.failedCount)
                assertTrue(
                    "Expected CREATE_FAILED error, got ${result.errors}",
                    result.errors.any { it.kind == LinkBulkFailureKind.CREATE_FAILED },
                )
                assertEquals("createLinksWithVersions must retry within budget (1 + 3 = 4 attempts)", 4, linkPostUrls.size)
                assertTrue("Fail-closed reconciliation must never delete old links over AIS", deleteCalls.isEmpty())
                assertEquals(
                    "Fail-closed reconciliation must not fall back to UDP LinkInventoryItem",
                    0,
                    sim.packets.count { it.first == Msg.LinkInventoryItem },
                )
                assertEquals(
                    "Fail-closed reconciliation must not delete old links over UDP RemoveInventoryItem",
                    0,
                    sim.packets.count { it.first == Msg.RemoveInventoryItem },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    private fun decodeObjectDetachLocalIds(body: ByteArray): List<Long> {
        val r = WireReader(body)
        r.uuid() // agentId
        r.uuid() // sessionId
        val count = r.u8()
        return List(count) { r.u32() }
    }

    private fun buildAgentWearablesUpdate(
        agentId: UUID,
        sessionId: UUID,
        wearables: List<Triple<UUID, UUID, Int>>,
    ): ByteArray {
        val w = WireWriter()
            .uuid(agentId)
            .uuid(sessionId)
            .u32(1L) // serialNum
            .u8(wearables.size)
        for ((itemId, assetId, typeCode) in wearables) {
            w.uuid(itemId).uuid(assetId).u8(typeCode)
        }
        return w.toByteArray()
    }
}
