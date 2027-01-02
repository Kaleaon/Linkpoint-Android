package app.linkpoint.core

import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.UUID

class OptimisticCofAddCleanupTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000051")
    private val gesturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000052")

    private fun skeletonFolders(extra: List<InventoryFolder> = emptyList()): List<InventoryFolder> = listOf(
        InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(gesturesFolderId, rootId, "Gestures", 21, 1),
    ) + extra

    private fun buildLogin(sim: FakeSim, folders: List<InventoryFolder>): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = folders,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun testHttp(folderItemsProvider: (UUID) -> List<InventoryItem>): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                        "FetchInventoryDescendents2" to "https://sim.test/inv",
                    ),
                ).toByteArray(),
            )

            "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                val items = folderItemsProvider(folderId).map { item ->
                    mapOf(
                        "item_id" to item.id,
                        "parent_id" to item.parentId,
                        "name" to item.name,
                        "type" to item.assetType,
                        "inv_type" to item.invType,
                        "flags" to item.flags,
                        "asset_id" to (item.assetId ?: Messages.NULL_UUID),
                    )
                }
                val resp = mapOf(
                    "folders" to listOf(
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to items.size,
                            "categories" to emptyList<Map<String, Any>>(),
                            "items" to items,
                        ),
                    ),
                )
                HttpResponse(200, Llsd.toXml(resp).toByteArray())
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun noopUdpSender(): UdpInventoryPacketSender = object : UdpInventoryPacketSender {
        override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
        override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
        override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
        override fun removeFolder(folderId: UUID) = Unit
        override fun purgeFolder(folderId: UUID) = Unit
        override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
        override fun removeItem(itemId: UUID) = Unit
        override suspend fun copyItem(itemId: UUID, targetFolderId: UUID, newName: String, oldAgentId: UUID?): String = error("unused")
    }

    private class RecordingAis(
        val onCreateLinks: suspend (List<AisLinkRequest>) -> List<String?> = { links ->
            links.map { UUID.randomUUID().toString() }
        },
    ) : AisOperations {
        val createdLinkBatches: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
        val deletedItemIds: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
        override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
        override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
        override suspend fun deleteFolder(folderId: String): Boolean = true
        override suspend fun purgeFolder(folderId: String): Boolean = true
        override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
        override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
        override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
        override suspend fun deleteItem(itemId: String): Boolean {
            val _ = deletedItemIds.add(itemId)
            return true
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
            val _ = createdLinkBatches.add(listOf(targetId))
            return UUID.randomUUID().toString()
        }

        override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
            val _ = createdLinkBatches.add(links.map { it.targetId })
            return onCreateLinks(links)
        }
    }

    private fun installAis(session: ViewerSession, ais: AisOperations) {
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = UdpInventoryDataSource(packetSender = noopUdpSender()),
        )
        ViewerSession::class.java.getDeclaredField("cachedInventoryRepo").apply { isAccessible = true }.set(session, repo)
        ViewerSession::class.java.getDeclaredField("cachedInventoryAisUrl")
            .apply { isAccessible = true }
            .set(session, "https://sim.test/ais")
    }

    @Suppress("UNCHECKED_CAST")
    private fun inventoryFlow(session: ViewerSession): MutableStateFlow<InventoryState> = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        .get(session) as MutableStateFlow<InventoryState>

    private suspend fun syncInitialWearables(sim: FakeSim, session: ViewerSession) {
        val shapeId = UUID.randomUUID()
        val skinId = UUID.randomUUID()
        val hairId = UUID.randomUUID()
        val eyesId = UUID.randomUUID()
        val w = WireWriter()
            .uuid(sim.agent)
            .uuid(UUID.randomUUID())
            .u32(1L)
            .u8(4)
            .uuid(shapeId).uuid(UUID.randomUUID()).u8(WearableType.SHAPE.code)
            .uuid(skinId).uuid(UUID.randomUUID()).u8(WearableType.SKIN.code)
            .uuid(hairId).uuid(UUID.randomUUID()).u8(WearableType.HAIR.code)
            .uuid(eyesId).uuid(UUID.randomUUID()).u8(WearableType.EYES.code)
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), reliable = true))
        val _ = session.wornWearables.awaitState(what = "initial wearables") {
            it[WearableType.SHAPE]?.any { entry -> entry.itemId == shapeId } == true
        }
    }

    private suspend fun withConnectedSession(
        extraFolders: List<InventoryFolder> = emptyList(),
        ais: AisOperations,
        block: suspend (FakeSim, ViewerSession, CoroutineScope) -> Unit,
    ) {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                var sessionRef: ViewerSession? = null
                val session = createTestViewerSession(
                    testHttp { folderId -> sessionRef?.inventory?.value?.items?.get(folderId).orEmpty() },
                    scope,
                )
                sessionRef = session
                session.connect(buildLogin(sim, skeletonFolders(extraFolders)))
                val _ = session.capabilities.awaitStateValue(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] }
                syncInitialWearables(sim, session)
                installAis(session, ais)
                session.scene.putForTest(SimObject(localId = 100L, fullId = sim.agent, pcode = PCode.AVATAR))
                block(sim, session, scope)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `applyWearOutfitPlan filters early detach while keeping wearables and gestures and removes late detach`(): Unit = runBlocking {
        val outfit1Id = UUID.randomUUID()
        val outfit2Id = UUID.randomUUID()
        val outfit3Id = UUID.randomUUID()
        val outfit4Id = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val gestureId = UUID.randomUUID()
        val att1Id = UUID.randomUUID()
        val att2Id = UUID.randomUUID()
        val att3Id = UUID.randomUUID()
        val att4Id = UUID.randomUUID()
        val att5Id = UUID.randomUUID()
        val existingAtt1CofLinkId = UUID.randomUUID()
        val existingAtt5CofLinkId = UUID.randomUUID()

        var enteredSync: CompletableDeferred<Unit>? = null
        var releaseSync: CompletableDeferred<Unit>? = null
        var failSync = false

        val ais = RecordingAis(
            onCreateLinks = { links ->
                val _ = enteredSync?.complete(Unit)
                releaseSync?.await()
                if (failSync) throw IOException("Simulated full outfit COF failure")
                links.map { UUID.randomUUID().toString() }
            },
        )

        withConnectedSession(
            extraFolders = listOf(
                InventoryFolder(outfit1Id, myOutfitsId, "Outfit 1", -1, 1),
                InventoryFolder(outfit2Id, myOutfitsId, "Outfit 2", -1, 1),
                InventoryFolder(outfit3Id, myOutfitsId, "Outfit 3", -1, 1),
                InventoryFolder(outfit4Id, myOutfitsId, "Outfit 4", -1, 1),
            ),
            ais = ais,
        ) { _, session, scope ->
            val shirt = InventoryItem(shirtId, clothingFolderId, "Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val gesture = InventoryItem(gestureId, gesturesFolderId, "Wave", ViewerSession.AT_GESTURE, 20, "", UUID.randomUUID())
            val att1 = InventoryItem(att1Id, clothingFolderId, "SelfDetachingHud", 6, 6, "", UUID.randomUUID())
            val att2 = InventoryItem(att2Id, clothingFolderId, "Hat", 6, 6, "", UUID.randomUUID())
            val att3 = InventoryItem(att3Id, clothingFolderId, "LateDetachHud", 6, 6, "", UUID.randomUUID())
            val att4 = InventoryItem(att4Id, clothingFolderId, "NullCofHud", 6, 6, "", UUID.randomUUID())
            val att5 = InventoryItem(att5Id, clothingFolderId, "FailHud", 6, 6, "", UUID.randomUUID())

            val invFlow = inventoryFlow(session)
            invFlow.value = invFlow.value.copy(
                items = mapOf(
                    clothingFolderId to listOf(shirt, att1, att2, att3, att4, att5),
                    gesturesFolderId to listOf(gesture),
                    cofId to listOf(
                        InventoryItem(existingAtt1CofLinkId, cofId, "SelfDetachingHud", ViewerSession.AT_LINK, 6, "", att1Id),
                    ),
                    outfit1Id to listOf(
                        InventoryItem(UUID.randomUUID(), outfit1Id, "Shirt", ViewerSession.AT_LINK, 18, "", shirtId),
                        InventoryItem(UUID.randomUUID(), outfit1Id, "Wave", ViewerSession.AT_LINK, 20, "", gestureId),
                        InventoryItem(UUID.randomUUID(), outfit1Id, "SelfDetachingHud", ViewerSession.AT_LINK, 6, "", att1Id),
                        InventoryItem(UUID.randomUUID(), outfit1Id, "Hat", ViewerSession.AT_LINK, 6, "", att2Id),
                    ),
                    outfit2Id to listOf(
                        InventoryItem(UUID.randomUUID(), outfit2Id, "LateDetachHud", ViewerSession.AT_LINK, 6, "", att3Id),
                    ),
                    outfit3Id to listOf(
                        InventoryItem(UUID.randomUUID(), outfit3Id, "FailHud", ViewerSession.AT_LINK, 6, "", att5Id),
                    ),
                    outfit4Id to listOf(
                        InventoryItem(UUID.randomUUID(), outfit4Id, "NullCofHud", ViewerSession.AT_LINK, 6, "", att4Id),
                    ),
                ),
                loaded = setOf(rootId, cofId, myOutfitsId, clothingFolderId, gesturesFolderId, outfit1Id, outfit2Id, outfit3Id, outfit4Id),
            )

            // 1. Early detach before syncAddItems runs: block COF queue while mutateLocalState runs.
            val barrierEntered = CompletableDeferred<Unit>()
            val barrierRelease = CompletableDeferred<Unit>()
            session.appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = false) {
                val _ = barrierEntered.complete(Unit)
                barrierRelease.await()
            }
            withTimeout(5_000L) { barrierEntered.await() }

            val earlyWearJob = scope.launch {
                val res = session.wearOutfitFolderResult(outfit1Id, replace = false)
                assertTrue("Expected wearOutfitFolderResult to succeed, got $res", res.isSuccess)
            }
            withTimeout(5_000L) {
                // Wait until transmitBatchAttachments has recorded att1Id as pending optimistic COF add.
                session.attachmentStateReconciler.wornAttachmentIds.awaitState(what = "att1 pending attach") {
                    session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id)
                }
            }
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att1Id))
            val _ = barrierRelease.complete(Unit)
            withTimeout(5_000L) { earlyWearJob.join() }

            val firstBatch = ais.createdLinkBatches.single().toSet()
            assertFalse("Early-detached att1 must be excluded from COF createLinks", att1Id.toString() in firstBatch)
            assertTrue("Non-detached att2 must remain in COF createLinks", att2Id.toString() in firstBatch)
            assertTrue("Wearable shirt must remain unaffected by early-detach filtering", shirtId.toString() in firstBatch)
            assertTrue("Gesture must remain unaffected by early-detach filtering", gestureId.toString() in firstBatch)
            assertTrue("Pre-existing COF link for early-detached att1 must be deleted", existingAtt1CofLinkId.toString() in ais.deletedItemIds)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

            // 2. Late detach while createLinks is in flight: follow-up removeLinksMatching deletes the stale link.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val lateWearJob = scope.launch {
                val res = session.wearOutfitFolderResult(outfit2Id, replace = false)
                assertTrue("Expected outfit2 wear to succeed, got $res", res.isSuccess)
            }
            withTimeout(5_000L) { enteredSync!!.await() }
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att3Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { lateWearJob.join() }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertTrue("Late-detached att3 must trigger COF link deletion", ais.deletedItemIds.isNotEmpty())
            assertFalse(
                "Late-detached att3 must not remain linked in COF",
                invFlow.value.items[cofId].orEmpty().any { it.assetId == att3Id },
            )
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))

            // 3. Exception during COF sync + late detach with COF ID present vs null COF ID deferral.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            failSync = true
            val errorWearJob = scope.launch {
                val _ = runCatching { session.wearOutfitFolderResult(outfit3Id, replace = false) }
            }
            withTimeout(5_000L) { enteredSync!!.await() }
            invFlow.value = invFlow.value.copy(
                items = invFlow.value.items + (
                    cofId to (
                        invFlow.value.items[cofId].orEmpty() +
                            InventoryItem(existingAtt5CofLinkId, cofId, "FailHud", ViewerSession.AT_LINK, 6, "", att5Id)
                        )
                    ),
            )
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att5Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { errorWearJob.join() }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att5Id))
            assertTrue(
                "Exception cleanup must still remove late-detached att5 COF link",
                existingAtt5CofLinkId.toString() in ais.deletedItemIds,
            )

            // 4. Late detach when currentOutfitFolderId() becomes null: enqueue deferred COF removal.
            failSync = false
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val nullCofWearJob = scope.launch {
                val _ = session.wearOutfitFolderResult(outfit4Id, replace = false)
            }
            withTimeout(5_000L) { enteredSync.await() }
            invFlow.value = invFlow.value.copy(folders = invFlow.value.folders - cofId)
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att4Id))
            val _ = releaseSync.complete(Unit)
            withTimeout(5_000L) { nullCofWearJob.join() }

            val deferred = session.attachmentStateReconciler.drainDeferredCofRemovals()
            assertTrue("Late detach with null COF ID must enqueue deferred removal for att4", att4Id in deferred)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att4Id))
        }
    }

    @Test
    fun `commitFolderOutfitItems filters early detach, removes late detach, defers on null COF, and cleans up on error`(): Unit = runBlocking {
        val folder1Id = UUID.randomUUID()
        val folder2Id = UUID.randomUUID()
        val folder3Id = UUID.randomUUID()
        val folder4Id = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val att1Id = UUID.randomUUID()
        val att2Id = UUID.randomUUID()
        val att3Id = UUID.randomUUID()
        val att4Id = UUID.randomUUID()
        val att5Id = UUID.randomUUID()
        val existingAtt1CofLinkId = UUID.randomUUID()
        val existingAtt5CofLinkId = UUID.randomUUID()

        var enteredSync: CompletableDeferred<Unit>? = null
        var releaseSync: CompletableDeferred<Unit>? = null
        var failSync = false

        val ais = RecordingAis(
            onCreateLinks = { links ->
                val _ = enteredSync?.complete(Unit)
                releaseSync?.await()
                if (failSync) throw IOException("Simulated folder COF failure")
                links.map { UUID.randomUUID().toString() }
            },
        )

        withConnectedSession(
            extraFolders = listOf(
                InventoryFolder(folder1Id, rootId, "Folder 1", -1, 1),
                InventoryFolder(folder2Id, rootId, "Folder 2", -1, 1),
                InventoryFolder(folder3Id, rootId, "Folder 3", -1, 1),
                InventoryFolder(folder4Id, rootId, "Folder 4", -1, 1),
            ),
            ais = ais,
        ) { _, session, _ ->
            val shirt = InventoryItem(shirtId, clothingFolderId, "Folder Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
            val att1 = InventoryItem(att1Id, clothingFolderId, "EarlyDetachRing", 6, 6, "", UUID.randomUUID())
            val att2 = InventoryItem(att2Id, clothingFolderId, "Watch", 6, 6, "", UUID.randomUUID())
            val att3 = InventoryItem(att3Id, clothingFolderId, "LateDetachPin", 6, 6, "", UUID.randomUUID())
            val att4 = InventoryItem(att4Id, clothingFolderId, "NullCofPin", 6, 6, "", UUID.randomUUID())
            val att5 = InventoryItem(att5Id, clothingFolderId, "ErrorPin", 6, 6, "", UUID.randomUUID())

            val invFlow = inventoryFlow(session)
            invFlow.value = invFlow.value.copy(
                items = mapOf(
                    clothingFolderId to listOf(shirt, att1, att2, att3, att4, att5),
                    cofId to listOf(
                        InventoryItem(existingAtt1CofLinkId, cofId, "EarlyDetachRing", ViewerSession.AT_LINK, 6, "", att1Id),
                    ),
                    folder1Id to listOf(
                        InventoryItem(UUID.randomUUID(), folder1Id, "Folder Shirt", ViewerSession.AT_LINK, 18, "", shirtId),
                        InventoryItem(UUID.randomUUID(), folder1Id, "EarlyDetachRing", ViewerSession.AT_LINK, 6, "", att1Id),
                        InventoryItem(UUID.randomUUID(), folder1Id, "Watch", ViewerSession.AT_LINK, 6, "", att2Id),
                    ),
                    folder2Id to listOf(
                        InventoryItem(UUID.randomUUID(), folder2Id, "LateDetachPin", ViewerSession.AT_LINK, 6, "", att3Id),
                    ),
                    folder3Id to listOf(
                        InventoryItem(UUID.randomUUID(), folder3Id, "ErrorPin", ViewerSession.AT_LINK, 6, "", att5Id),
                    ),
                    folder4Id to listOf(
                        InventoryItem(UUID.randomUUID(), folder4Id, "NullCofPin", ViewerSession.AT_LINK, 6, "", att4Id),
                    ),
                ),
                loaded = setOf(rootId, cofId, clothingFolderId, folder1Id, folder2Id, folder3Id, folder4Id),
            )

            // 1. Early detach before async cofMutation executes.
            val barrierEntered = CompletableDeferred<Unit>()
            val barrierRelease = CompletableDeferred<Unit>()
            session.appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = false) {
                val _ = barrierEntered.complete(Unit)
                barrierRelease.await()
            }
            withTimeout(5_000L) { barrierEntered.await() }

            val res1 = session.wearFolderOutfitItemsResult(folder1Id)
            assertTrue("Expected Success for folder1, got $res1", res1 is OutfitActionResult.Success)
            assertTrue(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att1Id))
            val _ = barrierRelease.complete(Unit)
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            val firstBatch = ais.createdLinkBatches.single().toSet()
            assertFalse("Early-detached att1 must be dropped from folder COF createLinks", att1Id.toString() in firstBatch)
            assertTrue("Non-detached att2 must be linked", att2Id.toString() in firstBatch)
            assertTrue("Wearable shirt must remain unaffected", shirtId.toString() in firstBatch)
            assertTrue("Pre-existing COF link for att1 must be deleted", existingAtt1CofLinkId.toString() in ais.deletedItemIds)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

            // 2. Late detach during async createLinks.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val res2 = session.wearFolderOutfitItemsResult(folder2Id)
            assertTrue("Expected Success for folder2, got $res2", res2 is OutfitActionResult.Success)
            withTimeout(5_000L) { enteredSync!!.await() }
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att3Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }
            // Drain the follow-up removal job enqueued by onFinally.
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertTrue("Late-detached att3 must trigger follow-up COF removal", ais.deletedItemIds.isNotEmpty())
            assertFalse(invFlow.value.items[cofId].orEmpty().any { it.assetId == att3Id })
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))

            // 3. Exception during async COF sync still cleans up pendingOptimisticCofAdds and late detaches.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            failSync = true
            val res3 = session.wearFolderOutfitItemsResult(folder3Id)
            assertTrue("Expected Success dispatching folder3, got $res3", res3 is OutfitActionResult.Success)
            withTimeout(5_000L) { enteredSync!!.await() }
            invFlow.value = invFlow.value.copy(
                items = invFlow.value.items + (
                    cofId to (
                        invFlow.value.items[cofId].orEmpty() +
                            InventoryItem(existingAtt5CofLinkId, cofId, "ErrorPin", ViewerSession.AT_LINK, 6, "", att5Id)
                        )
                    ),
            )
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att5Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att5Id))
            assertTrue(
                "Exception onFinally must still remove late-detached att5 COF link",
                existingAtt5CofLinkId.toString() in ais.deletedItemIds,
            )

            // 4. Late detach when currentOutfitFolderId() is null defers removal.
            failSync = false
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val res4 = session.wearFolderOutfitItemsResult(folder4Id)
            assertTrue("Expected Success dispatching folder4 for null COF test, got $res4", res4 is OutfitActionResult.Success)
            withTimeout(5_000L) { enteredSync.await() }
            invFlow.value = invFlow.value.copy(folders = invFlow.value.folders - cofId)
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att4Id))
            val _ = releaseSync.complete(Unit)
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            val deferred = session.attachmentStateReconciler.drainDeferredCofRemovals()
            assertTrue("Late detach with null COF ID must defer removal for att4", att4Id in deferred)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att4Id))
        }
    }

    @Test
    fun `revertToTryOnSnapshotResult filters early detach, removes late detach, defers on null COF, and cleans up on error`(): Unit = runBlocking {
        val shirtId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()
        val att1Id = UUID.randomUUID()
        val att2Id = UUID.randomUUID()
        val att3Id = UUID.randomUUID()
        val att4Id = UUID.randomUUID()
        val att5Id = UUID.randomUUID()
        val existingAtt5CofLinkId = UUID.randomUUID()

        var enteredSync: CompletableDeferred<Unit>? = null
        var releaseSync: CompletableDeferred<Unit>? = null
        var failSync = false

        val ais = RecordingAis(
            onCreateLinks = { links ->
                val _ = enteredSync?.complete(Unit)
                releaseSync?.await()
                if (failSync) throw IOException("Simulated try-on revert COF failure")
                links.map { UUID.randomUUID().toString() }
            },
        )

        withConnectedSession(ais = ais) { _, session, scope ->
            val shirt = InventoryItem(shirtId, clothingFolderId, "Base Shirt", 5, 18, "", shirtAssetId, flags = WearableType.SHIRT.code)
            val att1 = InventoryItem(att1Id, clothingFolderId, "EarlyDetachRestore", 6, 6, "", UUID.randomUUID())
            val att2 = InventoryItem(att2Id, clothingFolderId, "KeptRestore", 6, 6, "", UUID.randomUUID())
            val att3 = InventoryItem(att3Id, clothingFolderId, "LateDetachRestore", 6, 6, "", UUID.randomUUID())
            val att4 = InventoryItem(att4Id, clothingFolderId, "NullCofRestore", 6, 6, "", UUID.randomUUID())
            val att5 = InventoryItem(att5Id, clothingFolderId, "ErrorRestore", 6, 6, "", UUID.randomUUID())

            val invFlow = inventoryFlow(session)
            invFlow.value = invFlow.value.copy(
                items = mapOf(
                    clothingFolderId to listOf(shirt, att1, att2, att3, att4, att5),
                    cofId to emptyList(),
                ),
                loaded = setOf(rootId, cofId, clothingFolderId),
            )

            // 1. Early detach before syncAddItems runs during try-on revert.
            val snapshot1 = TryOnOutfitSnapshot(
                capturedAtMs = 1_000L,
                baseOutfitFolderId = null,
                cofTargetIds = setOf(shirtId, att1Id, att2Id),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = mapOf(
                    WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtId, shirtAssetId)),
                ),
                attachmentsByItemId = mapOf(
                    att1Id to TryOnAttachmentRecord(att1Id, "EarlyDetachRestore", 5, "Left Hand"),
                    att2Id to TryOnAttachmentRecord(att2Id, "KeptRestore", 6, "Right Hand"),
                ),
            )
            val barrierEntered = CompletableDeferred<Unit>()
            val barrierRelease = CompletableDeferred<Unit>()
            session.appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = false) {
                val _ = barrierEntered.complete(Unit)
                barrierRelease.await()
            }
            withTimeout(5_000L) { barrierEntered.await() }

            val earlyRevertJob = scope.launch {
                val res = session.revertToTryOnSnapshotResult(snapshot1)
                assertTrue("Expected revert1 to succeed, got $res", res.failureMessage == null)
            }
            withTimeout(5_000L) {
                session.attachmentStateReconciler.wornAttachmentIds.awaitState(what = "att1 pending revert attach") {
                    session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id)
                }
            }
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att1Id))
            val _ = barrierRelease.complete(Unit)
            withTimeout(5_000L) { earlyRevertJob.join() }

            val firstBatch = ais.createdLinkBatches.single().toSet()
            assertFalse("Early-detached restored att1 must be omitted from COF createLinks", att1Id.toString() in firstBatch)
            assertTrue("Non-detached restored att2 must be linked", att2Id.toString() in firstBatch)
            assertTrue("Restored wearable shirt must remain unaffected", shirtId.toString() in firstBatch)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att1Id))
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att2Id))

            // 2. Late detach during try-on revert createLinks.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val snapshot2 = TryOnOutfitSnapshot(
                capturedAtMs = 2_000L,
                baseOutfitFolderId = null,
                cofTargetIds = setOf(att3Id),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = mapOf(
                    att3Id to TryOnAttachmentRecord(att3Id, "LateDetachRestore", 7, "Pelvis"),
                ),
            )
            val lateRevertJob = scope.launch {
                val res = session.revertToTryOnSnapshotResult(snapshot2, onlyRestoreAttachmentIds = setOf(att3Id))
                assertTrue("Expected revert2 to succeed, got $res", res.failureMessage == null)
            }
            withTimeout(5_000L) { enteredSync!!.await() }
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att3Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { lateRevertJob.join() }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertTrue("Late-detached att3 must trigger COF removal", ais.deletedItemIds.isNotEmpty())
            assertFalse(invFlow.value.items[cofId].orEmpty().any { it.assetId == att3Id })
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att3Id))

            // 3. Exception during try-on revert COF sync still cleans up pendingOptimisticCofAdds and late detaches.
            ais.deletedItemIds.clear()
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            failSync = true
            val snapshot3 = TryOnOutfitSnapshot(
                capturedAtMs = 3_000L,
                baseOutfitFolderId = null,
                cofTargetIds = setOf(att4Id, att5Id),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = mapOf(
                    att4Id to TryOnAttachmentRecord(att4Id, "NullCofRestore", 8, "Mouth"),
                    att5Id to TryOnAttachmentRecord(att5Id, "ErrorRestore", 9, "Chin"),
                ),
            )
            val errorRevertJob = scope.launch {
                val _ = runCatching {
                    session.revertToTryOnSnapshotResult(snapshot3, onlyRestoreAttachmentIds = setOf(att5Id))
                }
            }
            withTimeout(5_000L) { enteredSync!!.await() }
            invFlow.value = invFlow.value.copy(
                items = invFlow.value.items + (
                    cofId to (
                        invFlow.value.items[cofId].orEmpty() +
                            InventoryItem(existingAtt5CofLinkId, cofId, "ErrorRestore", ViewerSession.AT_LINK, 6, "", att5Id)
                        )
                    ),
            )
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att5Id))
            val _ = releaseSync!!.complete(Unit)
            withTimeout(5_000L) { errorRevertJob.join() }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att5Id))
            assertTrue(
                "Exception cleanup must still remove late-detached att5 COF link",
                existingAtt5CofLinkId.toString() in ais.deletedItemIds,
            )

            // 4. Late detach when currentOutfitFolderId() is null defers removal.
            failSync = false
            enteredSync = CompletableDeferred()
            releaseSync = CompletableDeferred()
            val nullCofRevertJob = scope.launch {
                val _ = session.revertToTryOnSnapshotResult(snapshot3, onlyRestoreAttachmentIds = setOf(att4Id))
            }
            withTimeout(5_000L) { enteredSync.await() }
            invFlow.value = invFlow.value.copy(folders = invFlow.value.folders - cofId)
            session.attachmentStateReconciler.onSimulatorDetached(setOf(att4Id))
            val _ = releaseSync.complete(Unit)
            withTimeout(5_000L) { nullCofRevertJob.join() }

            val deferred = session.attachmentStateReconciler.drainDeferredCofRemovals()
            assertTrue("Late detach with null COF ID must defer removal for att4", att4Id in deferred)
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(att4Id))
        }
    }

    @Test
    fun `attachInventoryItemResult cleans up late detach during COF sync via shared helper`(): Unit = runBlocking {
        val attId = UUID.randomUUID()
        val enteredSync = CompletableDeferred<Unit>()
        val releaseSync = CompletableDeferred<Unit>()

        val ais = RecordingAis(
            onCreateLinks = { links ->
                val _ = enteredSync.complete(Unit)
                releaseSync.await()
                links.map { UUID.randomUUID().toString() }
            },
        )

        withConnectedSession(ais = ais) { _, session, _ ->
            val att = InventoryItem(attId, clothingFolderId, "SingleSelfDetach", 6, 6, "", UUID.randomUUID())
            val invFlow = inventoryFlow(session)
            invFlow.value = invFlow.value.copy(
                items = mapOf(
                    clothingFolderId to listOf(att),
                    cofId to emptyList(),
                ),
                loaded = setOf(rootId, cofId, clothingFolderId),
            )

            val res = session.attachInventoryItemResult(att, attachmentPt = 5, add = true)
            assertTrue("Expected attachInventoryItemResult to succeed, got $res", res.isSuccess)
            withTimeout(5_000L) { enteredSync.await() }
            assertTrue(session.attachmentStateReconciler.isPendingOptimisticCofAdd(attId))

            session.attachmentStateReconciler.onSimulatorDetached(setOf(attId))
            val _ = releaseSync.complete(Unit)
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }
            withTimeout(5_000L) { session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {} }

            assertTrue("Late detach during single-item attach must delete stale COF link", ais.deletedItemIds.isNotEmpty())
            assertFalse(invFlow.value.items[cofId].orEmpty().any { it.assetId == attId })
            assertFalse(session.attachmentStateReconciler.isPendingOptimisticCofAdd(attId))
        }
    }
}
