package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.UUID

class OutfitWearablesAndAttachmentPart4Test : OutfitWearablesAndAttachmentTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wearFolderOutfitItemsResultAllowsValidUnloadedAttachmentLinkWithoutItemFetchCap(): Unit = runBlocking {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000705")
        val unloadedHatTargetId = UUID.fromString("10000000-0000-4000-8000-000000000741")
        val trashedHatId = UUID.fromString("10000000-0000-4000-8000-000000000742")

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
                            folderId -> listOf(
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Unloaded Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to unloadedHatTargetId,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Null UUID Mesh Link",
                                    "type" to 24,
                                    "inv_type" to 22,
                                    "flags" to 0,
                                    "asset_id" to Messages.NULL_UUID,
                                ),
                                mapOf(
                                    "item_id" to UUID.randomUUID(),
                                    "parent_id" to folderId,
                                    "name" to "Trashed Hat Link",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to trashedHatId,
                                ),
                            )

                            trashId -> listOf(
                                mapOf(
                                    "item_id" to trashedHatId,
                                    "parent_id" to trashId,
                                    "name" to "Trashed Hat",
                                    "type" to 6,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to UUID.randomUUID(),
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
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(trashId, rootId, "Trash", 14, 1) +
                    InventoryFolder(folderId, rootId, "Legacy Box", -1, 1)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "FetchInventoryDescendents2 cap") { it["FetchInventoryDescendents2"] }
                session.fetchInventoryFolder(trashId)
                session.fetchInventoryFolder(folderId)

                val folderRes = session.wearFolderOutfitItemsResult(folderId)
                assertTrue("Expected Success wearing unloaded attachment link, got $folderRes", folderRes is OutfitActionResult.Success)
                assertEquals(1, (folderRes as OutfitActionResult.Success).itemCount)

                val _ = notices.awaitStateValue(what = "2 skipped links notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 2 broken outfit links" in it.text }
                }
                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for unloaded hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertEquals(listOf(unloadedHatTargetId), rezzedIds)
                assertTrue(unloadedHatTargetId in session.wornAttachmentIds.value)
                assertFalse(trashedHatId in session.wornAttachmentIds.value)
                assertFalse(Messages.NULL_UUID in session.wornAttachmentIds.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearablesSyncedReflectsServerSyncAndResetsOnLogout() = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(testHttp(sim), scope)
                assertFalse("New session must start with wearablesSynced == false", session.wearablesSynced.value)

                session.connect(buildLogin(sim))
                syncEmptyInitialWearables(sim, session)
                assertTrue("wearablesSynced must be true after AgentWearablesUpdate", session.wearablesSynced.value)

                session.logout()
                assertFalse("wearablesSynced must reset to false on logout", session.wearablesSynced.value)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultCopiesLinkedLibraryWearableAndAttachmentToDefaultFolders(): Unit = runBlocking {
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000706")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000900")
        val libOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libShirtId = UUID.fromString("20000000-0000-4000-8000-000000000751")
        val libHatId = UUID.fromString("20000000-0000-4000-8000-000000000752")
        val personalPantsId = UUID.fromString("10000000-0000-4000-8000-000000000753")
        val copiedShirtId = UUID.fromString("40000000-0000-4000-8000-000000000751")
        val copiedHatId = UUID.fromString("40000000-0000-4000-8000-000000000752")

        val copiedItems = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val createdLinks = Collections.synchronizedList(mutableListOf<String>())
        val linksSignal = TestSignal()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
                val _ = copiedItems.add(itemId to targetFolderId)
                return when (itemId) {
                    libShirtId.toString() -> copiedShirtId.toString()
                    libHatId.toString() -> copiedHatId.toString()
                    else -> error("Unexpected copy for $itemId")
                }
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
                val _ = createdLinks.add(targetId)
                linksSignal.signal()
                return UUID.randomUUID().toString()
            }

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
                createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
            }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(shoppingFolderId, rootId, "Unpacked Box", -1, 1)
                val libFolders = listOf(
                    InventoryFolder(libRootId, null, "Library", 8, 1),
                    InventoryFolder(libOutfitId, libRootId, "Library Starter", 5, 1),
                )
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        libraryRootId = libRootId.toString(),
                        libraryOwnerId = libOwnerId.toString(),
                        librarySkeleton = libFolders,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)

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
                val personalPants = InventoryItem(
                    id = personalPantsId,
                    parentId = shoppingFolderId,
                    name = "Personal Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.PANTS.code,
                )
                val libShirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val libHatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Hat",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        cofId to emptyList(),
                        shoppingFolderId to listOf(libShirtLink, libHatLink, personalPants),
                        libOutfitId to listOf(libShirt, libHat),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, objectsId, shoppingFolderId, libOutfitId),
                )

                val folderRes = session.wearFolderOutfitItemsResult(shoppingFolderId)
                assertTrue("Expected Success wearing library folder items, got $folderRes", folderRes is OutfitActionResult.Success)
                assertEquals(3, (folderRes as OutfitActionResult.Success).itemCount)

                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for copied hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertEquals(listOf(copiedHatId), rezzedIds)
                assertFalse("Raw Library attachment UUID must never be rezzed", libHatId in rezzedIds)

                val wearingIds = sim.awaitState(what = "AgentIsNowWearing for copied shirt and personal pants") { f ->
                    f.packets.lastOrNull { it.first == Msg.AgentIsNowWearing }
                        ?.let { decodeAgentIsNowWearing(it.second).map { (id, _) -> id }.filter { it != Messages.NULL_UUID }.toSet() }
                        ?.takeIf { copiedShirtId in it && personalPantsId in it }
                }
                assertTrue(shapeTargetId in wearingIds)
                assertTrue(copiedShirtId in wearingIds)
                assertTrue(personalPantsId in wearingIds)
                assertFalse("Raw Library wearable UUID must never be worn", libShirtId in wearingIds)

                assertEquals(
                    mapOf(
                        libShirtId.toString() to clothingFolderId.toString(),
                        libHatId.toString() to objectsId.toString(),
                    ),
                    copiedItems.toMap(),
                )

                linksSignal.awaitCondition(what = "3 COF links created") { createdLinks.size >= 3 }
                assertEquals(
                    setOf(copiedShirtId.toString(), personalPantsId.toString(), copiedHatId.toString()),
                    createdLinks.toSet(),
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultSkipsNonCopyableLibraryItemsAndPreservesPriorBodyParts(): Unit = runBlocking {
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000707")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000910")
        val libOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000911")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val noCopyLibShapeId = UUID.fromString("20000000-0000-4000-8000-000000000761")
        val personalPantsId = UUID.fromString("10000000-0000-4000-8000-000000000762")

        val createdLinks = Collections.synchronizedList(mutableListOf<String>())
        val linksSignal = TestSignal()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("non-copyable item must not invoke copyItem")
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
                val _ = createdLinks.add(targetId)
                linksSignal.signal()
                return UUID.randomUUID().toString()
            }

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
                createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
            }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(shoppingFolderId, rootId, "Unpacked Box", -1, 1)
                val libFolders = listOf(
                    InventoryFolder(libRootId, null, "Library", 8, 1),
                    InventoryFolder(libOutfitId, libRootId, "Library Starter", 5, 1),
                )
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        libraryRootId = libRootId.toString(),
                        libraryOwnerId = libOwnerId.toString(),
                        librarySkeleton = libFolders,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)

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
                val personalPants = InventoryItem(
                    id = personalPantsId,
                    parentId = shoppingFolderId,
                    name = "Personal Pants",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.PANTS.code,
                )
                val shapeLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "No-Copy Library Shape",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = noCopyLibShapeId,
                    flags = WearableType.SHAPE.code,
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        cofId to emptyList(),
                        shoppingFolderId to listOf(shapeLink, personalPants),
                        libOutfitId to listOf(noCopyLibShape),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, objectsId, shoppingFolderId, libOutfitId),
                )

                val _ = session.wearFolderOutfitItemsResult(shoppingFolderId)

                val _ = notices.awaitStateValue(what = "skipped Library item notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Skipped 1 item that could not be copied" in it.text }
                }
                val wearingIds = sim.awaitState(what = "AgentIsNowWearing preserving prior shape") { f ->
                    f.packets.lastOrNull { it.first == Msg.AgentIsNowWearing }
                        ?.let { decodeAgentIsNowWearing(it.second).map { (id, _) -> id }.filter { it != Messages.NULL_UUID }.toSet() }
                        ?.takeIf { personalPantsId in it }
                }
                assertEquals(setOf(shapeTargetId, personalPantsId), wearingIds)
                assertFalse("Non-copyable Library Shape UUID must never be worn", noCopyLibShapeId in wearingIds)
                assertEquals(listOf(shapeTargetId), session.wornWearables.value[WearableType.SHAPE]?.map { it.itemId })

                linksSignal.awaitCondition(what = "COF link created for personal pants") { createdLinks.isNotEmpty() }
                assertEquals(setOf(personalPantsId.toString()), createdLinks.toSet())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultPrefetchesUnloadedLibraryAttachmentLinkBeforeWearablesSync(): Unit = runBlocking {
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000708")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000920")
        val libOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000921")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libShirtId = UUID.fromString("20000000-0000-4000-8000-000000000771")
        val libHatId = UUID.fromString("20000000-0000-4000-8000-000000000772")
        val copiedHatId = UUID.fromString("40000000-0000-4000-8000-000000000772")

        val fetchedItemIds = Collections.synchronizedList(mutableListOf<UUID>())
        val copiedItems = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val createdLinks = Collections.synchronizedList(mutableListOf<String>())
        val linksSignal = TestSignal()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
                val _ = copiedItems.add(itemId to targetFolderId)
                return when (itemId) {
                    libHatId.toString() -> copiedHatId.toString()
                    else -> error("Unexpected copy for $itemId")
                }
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
                val _ = createdLinks.add(targetId)
                linksSignal.signal()
                return UUID.randomUUID().toString()
            }

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { link ->
                createLink(folderId, link.targetId, link.assetType, link.invType, link.name, link.description)
            }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "FetchInventory2" to "https://sim.test/fetch_items",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/fetch_items" -> {
                    val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                    val reqItems = (req["items"] as List<*>).map { (it as Map<*, *>)["item_id"] as UUID }
                    val _ = fetchedItemIds.addAll(reqItems)
                    val found = reqItems.mapNotNull { id ->
                        when (id) {
                            libHatId -> mapOf(
                                "item_id" to libHatId,
                                "parent_id" to libOutfitId,
                                "name" to "Library Hat",
                                "type" to 6,
                                "inv_type" to 6,
                                "flags" to 0,
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf("owner_id" to libOwnerId, "owner_mask" to 0x7FFFFFFF),
                            )

                            libShirtId -> mapOf(
                                "item_id" to libShirtId,
                                "parent_id" to libOutfitId,
                                "name" to "Library Shirt",
                                "type" to 5,
                                "inv_type" to 18,
                                "flags" to WearableType.SHIRT.code,
                                "asset_id" to UUID.randomUUID(),
                                "permissions" to mapOf("owner_id" to libOwnerId, "owner_mask" to 0x7FFFFFFF),
                            )

                            else -> null
                        }
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("items" to found)).toByteArray())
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
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(shoppingFolderId, rootId, "Unpacked Box", -1, 1)
                val libFolders = listOf(
                    InventoryFolder(libRootId, null, "Library", 8, 1),
                    InventoryFolder(libOutfitId, libRootId, "Library Starter", 5, 1),
                )
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        libraryRootId = libRootId.toString(),
                        libraryOwnerId = libOwnerId.toString(),
                        librarySkeleton = libFolders,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "FetchInventory2 cap") { it["FetchInventory2"] }
                // Wait for initial login AgentWearablesRequest, but do NOT inject AgentWearablesUpdate.
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)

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

                val libShirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val libHatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Hat",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        cofId to emptyList(),
                        shoppingFolderId to listOf(libShirtLink, libHatLink),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, objectsId, shoppingFolderId),
                )

                val folderRes = session.wearFolderOutfitItemsResult(shoppingFolderId)
                assertTrue("Unsynced wearFolderOutfitItemsResult should succeed for attachment-only items, got $folderRes", folderRes is OutfitActionResult.Success)
                assertEquals("Unsynced wearFolderOutfitItemsResult should return attachment-only count", 1, (folderRes as OutfitActionResult.Success).itemCount)

                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for copied prefetched Library hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertTrue("FetchInventory2 must prefetch unloaded Library attachment link", libHatId in fetchedItemIds)
                assertEquals(listOf(copiedHatId), rezzedIds)
                assertFalse("Raw Library attachment UUID must never be rezzed", libHatId in rezzedIds)
                assertEquals(mapOf(libHatId.toString() to objectsId.toString()), copiedItems.toMap())
                assertTrue("Must not send AgentIsNowWearing before wearable sync", sim.packets.none { it.first == Msg.AgentIsNowWearing })

                linksSignal.awaitCondition(what = "COF link created for copied hat") { createdLinks.isNotEmpty() }
                assertEquals(setOf(copiedHatId.toString()), createdLinks.toSet())
                val _ = notices.awaitStateValue(what = "unsynced wearables notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Syncing current wearables" in it.text }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultDirectLibraryPathReturnsAttachmentOnlyCountBeforeWearablesSync(): Unit = runBlocking {
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000709")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000930")
        val libOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000931")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libShirtId = UUID.fromString("20000000-0000-4000-8000-000000000781")
        val libHatId = UUID.fromString("20000000-0000-4000-8000-000000000782")
        val copiedHatId = UUID.fromString("40000000-0000-4000-8000-000000000782")

        val copiedItems = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
                val _ = copiedItems.add(itemId to targetFolderId)
                return when (itemId) {
                    libHatId.toString() -> copiedHatId.toString()
                    else -> error("Unexpected copy for $itemId")
                }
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
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { UUID.randomUUID().toString() }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                val folders = skeletonFolders() +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(shoppingFolderId, rootId, "Unpacked Box", -1, 1)
                val libFolders = listOf(
                    InventoryFolder(libRootId, null, "Library", 8, 1),
                    InventoryFolder(libOutfitId, libRootId, "Library Starter", 5, 1),
                )
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        libraryRootId = libRootId.toString(),
                        libraryOwnerId = libOwnerId.toString(),
                        librarySkeleton = libFolders,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                // Wait for initial login AgentWearablesRequest, but do NOT inject AgentWearablesUpdate.
                val _ = sim.awaitPacket(Msg.AgentWearablesRequest)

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
                val libShirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val libHatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Hat",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        cofId to emptyList(),
                        shoppingFolderId to listOf(libShirtLink, libHatLink),
                        libOutfitId to listOf(libShirt, libHat),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, objectsId, shoppingFolderId, libOutfitId),
                )

                val folderRes = session.wearFolderOutfitItemsResult(shoppingFolderId)
                assertTrue("Direct Library path before wearable sync should succeed for attachment-only items, got $folderRes", folderRes is OutfitActionResult.Success)
                assertEquals("Direct Library path before wearable sync must return attachment-only count", 1, (folderRes as OutfitActionResult.Success).itemCount)

                val rezzedIds = sim.awaitState(what = "RezMultipleAttachmentsFromInv for copied Library hat") { f ->
                    f.packets.filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                        .takeIf { it.isNotEmpty() }
                        ?.flatMap { decodeRezMultipleAttachments(it.second) }
                }
                assertEquals(listOf(copiedHatId), rezzedIds)
                assertEquals(mapOf(libHatId.toString() to objectsId.toString()), copiedItems.toMap())
                assertTrue("Must not send AgentIsNowWearing before wearable sync", sim.packets.none { it.first == Msg.AgentIsNowWearing })
                assertTrue("_wornWearables must remain empty before wearable sync", session.wornWearables.value.isEmpty())
                val _ = notices.awaitStateValue(what = "unsynced wearables notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull { "Syncing current wearables" in it.text }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultAbortsCommitWhenDisconnectedDuringLibraryCopy(): Unit = runBlocking {
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val shoppingFolderId = UUID.fromString("00000000-0000-4000-8000-00000000070a")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000940")
        val libOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000941")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

        val libShirtId = UUID.fromString("20000000-0000-4000-8000-000000000791")
        val libHatId = UUID.fromString("20000000-0000-4000-8000-000000000792")
        val copiedShirtId = UUID.fromString("40000000-0000-4000-8000-000000000791")
        val copiedHatId = UUID.fromString("40000000-0000-4000-8000-000000000792")

        val copyStarted = CompletableDeferred<Unit>()
        val allowCopyToFinish = CompletableDeferred<Unit>()
        val uncaughtErrors = Collections.synchronizedList(mutableListOf<Throwable>())
        val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
            val _ = uncaughtErrors.add(throwable)
        }

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
                val _ = copyStarted.complete(Unit)
                allowCopyToFinish.await()
                return when (itemId) {
                    libShirtId.toString() -> copiedShirtId.toString()
                    libHatId.toString() -> copiedHatId.toString()
                    else -> error("Unexpected copy for $itemId")
                }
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
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> = links.map { UUID.randomUUID().toString() }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope() + exceptionHandler
            try {
                val session = createTestViewerSession(http, scope)
                val folders = skeletonFolders() +
                    InventoryFolder(objectsId, rootId, "Objects", 6, 1) +
                    InventoryFolder(shoppingFolderId, rootId, "Unpacked Box", -1, 1)
                val libFolders = listOf(
                    InventoryFolder(libRootId, null, "Library", 8, 1),
                    InventoryFolder(libOutfitId, libRootId, "Library Starter", 5, 1),
                )
                session.connect(
                    buildLogin(sim).copy(
                        inventorySkeleton = folders,
                        libraryRootId = libRootId.toString(),
                        libraryOwnerId = libOwnerId.toString(),
                        librarySkeleton = libFolders,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)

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
                val libShirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Shirt",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val libHatLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Library Hat",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        cofId to emptyList(),
                        shoppingFolderId to listOf(libShirtLink, libHatLink),
                        libOutfitId to listOf(libShirt, libHat),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, objectsId, shoppingFolderId, libOutfitId),
                )

                val wearingCountBefore = sim.packets.count { it.first == Msg.AgentIsNowWearing }
                val rezCountBefore = sim.packets.count { it.first == Msg.RezMultipleAttachmentsFromInv }

                val wearJob = scope.async { session.wearFolderOutfitItemsResult(shoppingFolderId) }

                // Wait until Library copy is in flight, then disconnect before it finishes.
                copyStarted.await()
                val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val stateFlow = stateField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<app.linkpoint.core.model.ConnectionState>
                stateFlow.value = app.linkpoint.core.model.ConnectionState.DISCONNECTED
                ViewerSession::class.java.getDeclaredField("circuit").apply { isAccessible = true }.set(session, null)

                val _ = allowCopyToFinish.complete(Unit)

                val wearResult = withTimeout(5_000L) { wearJob.await() }
                assertTrue("Mid-copy disconnect must return NotConnected, got $wearResult", wearResult is OutfitActionResult.NotConnected)

                assertTrue("Mid-copy disconnect must not throw uncaught exceptions: $uncaughtErrors", uncaughtErrors.isEmpty())
                assertEquals(
                    "Mid-copy disconnect must not mutate _wornWearables",
                    listOf(shapeTargetId),
                    session.wornWearables.value.values.flatten().map { it.itemId },
                )
                assertEquals(
                    "Mid-copy disconnect must not send AgentIsNowWearing",
                    wearingCountBefore,
                    sim.packets.count { it.first == Msg.AgentIsNowWearing },
                )
                assertEquals(
                    "Mid-copy disconnect must not send RezMultipleAttachmentsFromInv",
                    rezCountBefore,
                    sim.packets.count { it.first == Msg.RezMultipleAttachmentsFromInv },
                )
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearOutfitFolderResult replace skips re-rezzing shared worn attachments, deduplicates targets, and keeps COF complete`() = runBlocking {
        val sharedBodyId = UUID.randomUUID()
        val sharedHudId = UUID.randomUUID()
        val removedHatId = UUID.randomUUID()
        val newRingId = UUID.randomUUID()
        val staleCofItemId = UUID.randomUUID()
        val tempCuffId = UUID.randomUUID()
        val nextOutfitId = UUID.randomUUID()
        val allWornOutfitId = UUID.randomUUID()

        val folders = skeletonFolders() +
            InventoryFolder(nextOutfitId, myOutfitsId, "Next Outfit", -1, 1) +
            InventoryFolder(allWornOutfitId, myOutfitsId, "All Worn Outfit", -1, 1)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val session = createTestViewerSession(http, scope)
            val noticeJob = scope.launch { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                syncInitialWearables(sim, session)

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 101L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1, // Chest
                        attachItemId = sharedBodyId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 102L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 35, // HUD Center
                        attachItemId = sharedHudId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 103L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 2, // Skull
                        attachItemId = removedHatId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 104L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 6, // Right Hand
                        attachItemId = tempCuffId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(listOf(sharedBodyId), attachmentPt = 1)
                session.attachmentStateReconciler.recordAttach(listOf(sharedHudId), attachmentPt = 35)
                session.attachmentStateReconciler.recordAttach(listOf(removedHatId), attachmentPt = 2)

                val sharedBodyItem = InventoryItem(sharedBodyId, clothingFolderId, "Mesh Body", 6, 6, "", UUID.randomUUID())
                val sharedHudItem = InventoryItem(sharedHudId, clothingFolderId, "AO HUD", 6, 6, "", UUID.randomUUID())
                val removedHatItem = InventoryItem(removedHatId, clothingFolderId, "Old Hat", 6, 6, "", UUID.randomUUID())
                val newRingItem = InventoryItem(newRingId, clothingFolderId, "New Ring", 6, 6, "", UUID.randomUUID())
                val staleCofItem = InventoryItem(staleCofItemId, clothingFolderId, "Missing Cape", 6, 6, "", UUID.randomUUID())
                val tempCuffItem = InventoryItem(tempCuffId, clothingFolderId, "Cuff", 6, 6, "", UUID.randomUUID())

                val cofShapeLink = InventoryItem(cofShapeLinkId, cofId, "Classic Shape", ViewerSession.AT_LINK, 18, "", shapeTargetId, flags = 0)
                val cofSharedBodyLink = InventoryItem(UUID.randomUUID(), cofId, "Mesh Body", ViewerSession.AT_LINK, 6, "", sharedBodyId)
                val cofSharedHudLink = InventoryItem(UUID.randomUUID(), cofId, "AO HUD", ViewerSession.AT_LINK, 6, "", sharedHudId)
                val cofRemovedHatLink = InventoryItem(UUID.randomUUID(), cofId, "Old Hat", ViewerSession.AT_LINK, 6, "", removedHatId)
                val cofStaleLink = InventoryItem(UUID.randomUUID(), cofId, "Missing Cape", ViewerSession.AT_LINK, 6, "", staleCofItemId)

                val nextOutfitLinks = listOf(
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "Mesh Body", ViewerSession.AT_LINK, 6, "", sharedBodyId),
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "AO HUD", ViewerSession.AT_LINK, 6, "", sharedHudId),
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "New Ring", ViewerSession.AT_LINK, 6, "", newRingId),
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "New Ring (dup)", ViewerSession.AT_LINK, 6, "", newRingId),
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "Missing Cape", ViewerSession.AT_LINK, 6, "", staleCofItemId),
                    InventoryItem(UUID.randomUUID(), nextOutfitId, "Cuff", ViewerSession.AT_LINK, 6, "", tempCuffId),
                )
                val allWornLinks = listOf(
                    InventoryItem(UUID.randomUUID(), allWornOutfitId, "Mesh Body", ViewerSession.AT_LINK, 6, "", sharedBodyId),
                    InventoryItem(UUID.randomUUID(), allWornOutfitId, "AO HUD", ViewerSession.AT_LINK, 6, "", sharedHudId),
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        clothingFolderId to listOf(sharedBodyItem, sharedHudItem, removedHatItem, newRingItem, staleCofItem, tempCuffItem),
                        cofId to listOf(cofShapeLink, cofSharedBodyLink, cofSharedHudLink, cofRemovedHatLink, cofStaleLink),
                        nextOutfitId to nextOutfitLinks,
                        allWornOutfitId to allWornLinks,
                    ),
                    loaded = setOf(rootId, cofId, myOutfitsId, clothingFolderId, nextOutfitId, allWornOutfitId),
                )

                val packetCountBefore = sim.packets.size
                val result = session.wearOutfitFolderResult(nextOutfitId, replace = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)

                val rezPackets = sim.packets.drop(packetCountBefore).filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                val rezzedIds = rezPackets.flatMap { decodeRezMultipleAttachments(it.second) }
                assertEquals(
                    "Only unworn deduplicated items (including stale COF and temp-only item) should be rezzed",
                    listOf(newRingId, staleCofItemId, tempCuffId),
                    rezzedIds,
                )
                assertFalse("Already-worn body must not be re-rezzed", sharedBodyId in rezzedIds)
                assertFalse("Already-worn HUD must not be re-rezzed", sharedHudId in rezzedIds)

                val pendingUnknown = session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds()
                assertFalse("Already-worn body must not enter pendingUnknownPointItemIds", sharedBodyId in pendingUnknown)
                assertFalse("Already-worn HUD must not enter pendingUnknownPointItemIds", sharedHudId in pendingUnknown)
                assertTrue("Newly rezzed ring should be pending unknown-point confirmation", newRingId in pendingUnknown)
                assertTrue("Stale-COF item should be pending unknown-point confirmation", staleCofItemId in pendingUnknown)
                assertTrue("Inventory cuff replacing temp cuff should be pending unknown-point confirmation", tempCuffId in pendingUnknown)

                val linkTargets = sim.packets
                    .filter { it.first == Msg.LinkInventoryItem }
                    .map { decodeLinkInventoryItemTarget(it.second) }
                assertTrue("New ring should be linked in COF", newRingId in linkTargets)
                assertTrue("Cuff should be linked in COF", tempCuffId in linkTargets)

                // Now replace with an outfit whose attachments are ALL already worn.
                val packetCountBeforeAllWorn = sim.packets.size
                val noticesBeforeAllWorn = notices.size
                val allWornResult = session.wearOutfitFolderResult(allWornOutfitId, replace = true)
                assertTrue("All-worn outfit replace must succeed, got $allWornResult", allWornResult is OutfitActionResult.Success)
                val allWornRezPackets = sim.packets.drop(packetCountBeforeAllWorn).filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                assertTrue("All-worn outfit replace must send zero RezMultipleAttachmentsFromInv packets", allWornRezPackets.isEmpty())
                val newNotices = notices.drop(noticesBeforeAllWorn)
                assertFalse(
                    "All-worn outfit replace must not emit a false RLVa restriction notice",
                    newNotices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaOutfitRestricted },
                )
            } finally {
                noticeJob.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearFolderOutfitItemsResult skips already-worn HUD, deduplicates targets, keeps COF complete, and handles all-worn folder`() = runBlocking {
        val wornHudId = UUID.randomUUID()
        val newNecklaceId = UUID.randomUUID()
        val newBraceletId = UUID.randomUUID()
        val accessoryFolderId = UUID.randomUUID()
        val allWornFolderId = UUID.randomUUID()

        val folders = skeletonFolders() +
            InventoryFolder(accessoryFolderId, rootId, "Accessories", -1, 1) +
            InventoryFolder(allWornFolderId, rootId, "Already Worn", -1, 1)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val session = createTestViewerSession(http, scope)
            val noticeJob = scope.launch { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                syncInitialWearables(sim, session)

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = 101L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 35, // HUD Center
                        attachItemId = wornHudId,
                    ),
                )
                session.attachmentStateReconciler.recordAttach(listOf(wornHudId), attachmentPt = 35)

                val wornHudItem = InventoryItem(wornHudId, clothingFolderId, "Worn HUD", 6, 6, "", UUID.randomUUID())
                val necklaceItem = InventoryItem(newNecklaceId, clothingFolderId, "Necklace", 6, 6, "", UUID.randomUUID())
                val braceletItem = InventoryItem(newBraceletId, clothingFolderId, "Bracelet", 6, 6, "", UUID.randomUUID())

                val accessoryItems = listOf(
                    InventoryItem(UUID.randomUUID(), accessoryFolderId, "Worn HUD", ViewerSession.AT_LINK, 6, "", wornHudId),
                    InventoryItem(UUID.randomUUID(), accessoryFolderId, "Necklace", ViewerSession.AT_LINK, 6, "", newNecklaceId),
                    InventoryItem(UUID.randomUUID(), accessoryFolderId, "Necklace (dup)", ViewerSession.AT_LINK, 6, "", newNecklaceId),
                    InventoryItem(UUID.randomUUID(), accessoryFolderId, "Bracelet", ViewerSession.AT_LINK, 6, "", newBraceletId),
                )
                val allWornItems = listOf(
                    InventoryItem(UUID.randomUUID(), allWornFolderId, "Worn HUD", ViewerSession.AT_LINK, 6, "", wornHudId),
                )

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        clothingFolderId to listOf(wornHudItem, necklaceItem, braceletItem),
                        cofId to emptyList(),
                        accessoryFolderId to accessoryItems,
                        allWornFolderId to allWornItems,
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, accessoryFolderId, allWornFolderId),
                )

                val packetCountBefore = sim.packets.size
                val appliedRes = session.wearFolderOutfitItemsResult(accessoryFolderId)
                assertTrue("Expected Success wearing accessory folder, got $appliedRes", appliedRes is OutfitActionResult.Success)
                assertEquals(4, (appliedRes as OutfitActionResult.Success).itemCount)

                // awaitCondition, not awaitState: FakeSim.awaitState returns
                // the first non-null check result, and a Boolean false is
                // non-null, so a predicate passed to it never actually waits
                // for the UDP packets to reach the fake sim.
                sim.awaitCondition(what = "folder rez and COF links sent") { f ->
                    val hasRez = f.packets.drop(packetCountBefore).any { it.first == Msg.RezMultipleAttachmentsFromInv }
                    val linkTargets = f.packets
                        .filter { it.first == Msg.LinkInventoryItem }
                        .map { decodeLinkInventoryItemTarget(it.second) }
                        .toSet()
                    hasRez && wornHudId in linkTargets && newNecklaceId in linkTargets && newBraceletId in linkTargets
                }

                val rezPackets = sim.packets.drop(packetCountBefore).filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                val rezzedIds = rezPackets.flatMap { decodeRezMultipleAttachments(it.second) }
                assertEquals(
                    "Only unworn deduplicated folder attachments should be rezzed",
                    listOf(newNecklaceId, newBraceletId),
                    rezzedIds,
                )
                assertFalse("Already-worn HUD must not be re-rezzed", wornHudId in rezzedIds)
                assertFalse(
                    "Already-worn HUD must not enter pendingUnknownPointItemIds",
                    wornHudId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds(),
                )

                // Now wear a folder where every attachment is already worn.
                val packetCountBeforeAllWorn = sim.packets.size
                val noticesBeforeAllWorn = notices.size
                val allWornRes = session.wearFolderOutfitItemsResult(allWornFolderId)
                assertTrue("Expected Success for all-worn folder, got $allWornRes", allWornRes is OutfitActionResult.Success)
                assertEquals(1, (allWornRes as OutfitActionResult.Success).itemCount)

                val mutexField = ViewerSession::class.java.getDeclaredField("outfitMutationMutex").apply { isAccessible = true }
                val mutex = mutexField.get(session) as kotlinx.coroutines.sync.Mutex
                mutex.lock()
                mutex.unlock()

                val allWornRezPackets = sim.packets.drop(packetCountBeforeAllWorn).filter { it.first == Msg.RezMultipleAttachmentsFromInv }
                assertTrue("All-worn folder must send zero RezMultipleAttachmentsFromInv packets", allWornRezPackets.isEmpty())
                val newNotices = notices.drop(noticesBeforeAllWorn)
                assertFalse(
                    "All-worn folder must not emit a false RLVa restriction notice",
                    newNotices.any { it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaOutfitRestricted },
                )
            } finally {
                noticeJob.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearOutfitFolderResult guards batch attachments in pendingOptimisticCofAdds during COF sync and clears on completion and error`(): Unit = runBlocking {
        val outfit1Id = UUID.randomUUID()
        val outfit2Id = UUID.randomUUID()
        val att1Id = UUID.randomUUID()
        val att2Id = UUID.randomUUID()
        val att3Id = UUID.randomUUID()

        val folders = skeletonFolders() +
            InventoryFolder(outfit1Id, rootId, "Batch Outfit 1", 5, 1) +
            InventoryFolder(outfit2Id, rootId, "Batch Outfit 2", 5, 1)

        val createLinksBatches = Collections.synchronizedList(mutableListOf<List<String>>())
        var enteredSync = CompletableDeferred<Unit>()
        var releaseSync = CompletableDeferred<Unit>()
        var failSync = false

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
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
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
                val _ = createLinksBatches.add(links.map { it.targetId })
                val _ = enteredSync.complete(Unit)
                releaseSync.await()
                if (failSync) {
                    throw java.io.IOException("Simulated COF sync failure")
                }
                return links.map { UUID.randomUUID().toString() }
            }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)

                val udpSender = object : UdpInventoryPacketSender {
                    override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                    override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                    override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
                    override fun removeFolder(folderId: UUID) = Unit
                    override fun purgeFolder(folderId: UUID) = Unit
                    override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
                    override fun removeItem(itemId: UUID) = Unit
                    override suspend fun copyItem(itemId: UUID, targetFolderId: UUID, newName: String, oldAgentId: UUID?): String = error("unused")
                }
                val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource(packetSender = udpSender))
                ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }.set(session, repo)
                ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }.set(session, "https://sim.test/ais")

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))

                val att1 = InventoryItem(att1Id, clothingFolderId, "Crown", 6, 6, "", UUID.randomUUID())
                val att2 = InventoryItem(att2Id, clothingFolderId, "Cape", 6, 6, "", UUID.randomUUID())
                val att3 = InventoryItem(att3Id, clothingFolderId, "Staff", 6, 6, "", UUID.randomUUID())

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        clothingFolderId to listOf(att1, att2, att3),
                        cofId to emptyList(),
                        outfit1Id to listOf(
                            InventoryItem(UUID.randomUUID(), outfit1Id, "Crown", ViewerSession.AT_LINK, 6, "", att1Id),
                            InventoryItem(UUID.randomUUID(), outfit1Id, "Cape", ViewerSession.AT_LINK, 6, "", att2Id),
                        ),
                        outfit2Id to listOf(
                            InventoryItem(UUID.randomUUID(), outfit2Id, "Staff", ViewerSession.AT_LINK, 6, "", att3Id),
                        ),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, outfit1Id, outfit2Id),
                )

                val reconcileMethod = ViewerSession::class.java.getDeclaredMethod("reconcileAttachmentLifecycle").apply { isAccessible = true }

                // 1. Success path: simulator Attached events arriving mid-COF-sync must not enqueue duplicate syncAddItems.
                val wearJob = scope.launch {
                    val result = session.wearOutfitFolderResult(outfit1Id, replace = false)
                    assertTrue("Expected wearOutfitFolderResult to succeed, got $result", result.isSuccess)
                }
                withTimeout(5_000L) { enteredSync.await() }

                assertTrue("att1 must be guarded in pendingOptimisticCofAdds during COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
                assertTrue("att2 must be guarded in pendingOptimisticCofAdds during COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

                session.scene.putForTest(SimObject(localId = 201L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 2, attachItemId = att1Id))
                session.scene.putForTest(SimObject(localId = 202L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 9, attachItemId = att2Id))
                val _ = reconcileMethod.invoke(session)

                val _ = releaseSync.complete(Unit)
                withTimeout(5_000L) { wearJob.join() }

                assertEquals("Simulator Attached events must not enqueue duplicate COF syncAddItems jobs", 1, createLinksBatches.size)
                assertEquals(setOf(att1Id.toString(), att2Id.toString()), createLinksBatches.single().toSet())
                assertFalse("att1 guard must be cleared after COF sync completes", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
                assertFalse("att2 guard must be cleared after COF sync completes", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

                // 2. Error path: throwing inside COF sync must still clear pendingOptimisticCofAdds.
                enteredSync = CompletableDeferred()
                releaseSync = CompletableDeferred()
                failSync = true
                val errorJob = scope.launch {
                    val _ = runCatching { session.wearOutfitFolderResult(outfit2Id, replace = false) }
                }
                withTimeout(5_000L) { enteredSync.await() }
                assertTrue("att3 must be guarded during COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))
                val _ = releaseSync.complete(Unit)
                withTimeout(5_000L) { errorJob.join() }
                assertFalse("att3 guard must be cleared when COF sync throws", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `wearFolderOutfitItemsResult guards batch attachments in pendingOptimisticCofAdds during async COF sync and clears on completion and error`(): Unit = runBlocking {
        val folder1Id = UUID.randomUUID()
        val folder2Id = UUID.randomUUID()
        val att1Id = UUID.randomUUID()
        val att2Id = UUID.randomUUID()
        val att3Id = UUID.randomUUID()

        val folders = skeletonFolders() +
            InventoryFolder(folder1Id, rootId, "Folder Wear 1", -1, 1) +
            InventoryFolder(folder2Id, rootId, "Folder Wear 2", -1, 1)

        val createLinksBatches = Collections.synchronizedList(mutableListOf<List<String>>())
        var enteredSync = CompletableDeferred<Unit>()
        var releaseSync = CompletableDeferred<Unit>()
        var failSync = false

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun purgeFolder(folderId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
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
            ): String = UUID.randomUUID().toString()

            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
                val _ = createLinksBatches.add(links.map { it.targetId })
                val _ = enteredSync.complete(Unit)
                releaseSync.await()
                if (failSync) {
                    throw java.io.IOException("Simulated folder COF sync failure")
                }
                return links.map { UUID.randomUUID().toString() }
            }
        }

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
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(http, scope)
                session.connect(buildLogin(sim).copy(inventorySkeleton = folders))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)

                val udpSender = object : UdpInventoryPacketSender {
                    override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                    override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
                    override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
                    override fun removeFolder(folderId: UUID) = Unit
                    override fun purgeFolder(folderId: UUID) = Unit
                    override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
                    override fun removeItem(itemId: UUID) = Unit
                    override suspend fun copyItem(itemId: UUID, targetFolderId: UUID, newName: String, oldAgentId: UUID?): String = error("unused")
                }
                val repo = InventoryRepository(aisClient = ais, udpDataSource = UdpInventoryDataSource(packetSender = udpSender))
                ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }.set(session, repo)
                ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl").apply { isAccessible = true }.set(session, "https://sim.test/ais")

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = sim.agent, pcode = PCode.AVATAR))

                val att1 = InventoryItem(att1Id, clothingFolderId, "Ring", 6, 6, "", UUID.randomUUID())
                val att2 = InventoryItem(att2Id, clothingFolderId, "Watch", 6, 6, "", UUID.randomUUID())
                val att3 = InventoryItem(att3Id, clothingFolderId, "Brooch", 6, 6, "", UUID.randomUUID())

                val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val invFlow = invField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
                invFlow.value = invFlow.value.copy(
                    items = mapOf(
                        clothingFolderId to listOf(att1, att2, att3),
                        cofId to emptyList(),
                        folder1Id to listOf(
                            InventoryItem(UUID.randomUUID(), folder1Id, "Ring", ViewerSession.AT_LINK, 6, "", att1Id),
                            InventoryItem(UUID.randomUUID(), folder1Id, "Watch", ViewerSession.AT_LINK, 6, "", att2Id),
                        ),
                        folder2Id to listOf(
                            InventoryItem(UUID.randomUUID(), folder2Id, "Brooch", ViewerSession.AT_LINK, 6, "", att3Id),
                        ),
                    ),
                    loaded = setOf(rootId, cofId, clothingFolderId, folder1Id, folder2Id),
                )

                val reconcileMethod = ViewerSession::class.java.getDeclaredMethod("reconcileAttachmentLifecycle").apply { isAccessible = true }

                // 1. Success path: simulator Attached events arriving while async folder COF sync is in flight.
                val appliedRes = session.wearFolderOutfitItemsResult(folder1Id)
                assertTrue("Expected Success wearing folder1, got $appliedRes", appliedRes is OutfitActionResult.Success)
                assertEquals(2, (appliedRes as OutfitActionResult.Success).itemCount)
                withTimeout(5_000L) { enteredSync.await() }

                assertTrue("att1 must be guarded in pendingOptimisticCofAdds during folder COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
                assertTrue("att2 must be guarded in pendingOptimisticCofAdds during folder COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

                session.scene.putForTest(SimObject(localId = 301L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 5, attachItemId = att1Id))
                session.scene.putForTest(SimObject(localId = 302L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 6, attachItemId = att2Id))
                val _ = reconcileMethod.invoke(session)

                val _ = releaseSync.complete(Unit)
                withTimeout(5_000L) {
                    session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {}
                }
                assertFalse("att1 guard must be cleared after async COF sync completes", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
                assertFalse("att2 guard must be cleared after async COF sync completes", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

                assertEquals("Simulator Attached events must not enqueue duplicate COF syncAddItems jobs", 1, createLinksBatches.size)
                assertEquals(setOf(att1Id.toString(), att2Id.toString()), createLinksBatches.single().toSet())

                // 2. Error path: throwing inside async folder COF sync must still clear pendingOptimisticCofAdds.
                enteredSync = CompletableDeferred()
                releaseSync = CompletableDeferred()
                failSync = true
                val errRes = session.wearFolderOutfitItemsResult(folder2Id)
                assertTrue("Expected Success dispatching folder2 before async COF failure, got $errRes", errRes is OutfitActionResult.Success)
                assertEquals(1, (errRes as OutfitActionResult.Success).itemCount)
                withTimeout(5_000L) { enteredSync.await() }
                assertTrue("att3 must be guarded during folder COF sync", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))
                val _ = releaseSync.complete(Unit)
                withTimeout(5_000L) {
                    session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {}
                }
                assertFalse("att3 guard must be cleared after async COF sync error", session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))
            } finally {
                scope.cancel()
            }
        }
    }
}
