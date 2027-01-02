package app.linkpoint.core

import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class CofCoordinatorAndAttachmentTrackerPart2Test : CofCoordinatorAndAttachmentTrackerTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun syncWearableLayerOrdersCoalescesMultipleSlotsIntoOneBatchAndHandlesPartialFailure(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 10)

        val tat1 = UUID.randomUUID()
        val tat2 = UUID.randomUUID()
        val shirt1 = UUID.randomUUID()
        val shirt2 = UUID.randomUUID()
        val sock1 = UUID.randomUUID()
        val sock2 = UUID.randomUUID()

        val tatLink1 = UUID.randomUUID()
        val tatLink2 = UUID.randomUUID()
        val shirtLink1 = UUID.randomUUID()
        val shirtLink2 = UUID.randomUUID()
        val sockLink1 = UUID.randomUUID()
        val sockLink2 = UUID.randomUUID()

        val fetchCount = AtomicInteger(0)
        val patchedCalls = CopyOnWriteArrayList<Pair<String, String?>>()
        val updatedVersions = CopyOnWriteArrayList<Map<String, Int>>()
        val failureReasons = CopyOnWriteArrayList<SessionNoticeReason>()
        val versionCounter = AtomicInteger(10)
        var failLinkId: String? = null

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): app.linkpoint.core.inventory.AisMutationResult<String> {
                if (itemId == failLinkId) {
                    throw app.linkpoint.core.inventory.AisHttpException(404, "COF link not found")
                }
                val _ = patchedCalls.add(itemId to update.description)
                val nextVersion = versionCounter.incrementAndGet()
                return app.linkpoint.core.inventory.AisMutationResult(
                    value = itemId,
                    categoryVersions = mapOf(cofId.toString() to nextVersion),
                    usedAis = true,
                )
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val initialCofItems = listOf(
            InventoryItem(tatLink1, cofId, "Tat 1", ViewerSession.AT_LINK, 18, "@1400", tat1, flags = WearableType.TATTOO.code),
            InventoryItem(tatLink2, cofId, "Tat 2", ViewerSession.AT_LINK, 18, "@1401", tat2, flags = WearableType.TATTOO.code),
            InventoryItem(shirtLink1, cofId, "Shirt 1", ViewerSession.AT_LINK, 18, "@400", shirt1, flags = WearableType.SHIRT.code),
            InventoryItem(shirtLink2, cofId, "Shirt 2", ViewerSession.AT_LINK, 18, "@401", shirt2, flags = WearableType.SHIRT.code),
            InventoryItem(sockLink1, cofId, "Sock 1", ViewerSession.AT_LINK, 18, "@700", sock1, flags = WearableType.SOCKS.code),
            InventoryItem(sockLink2, cofId, "Sock 2", ViewerSession.AT_LINK, 18, "@701", sock2, flags = WearableType.SOCKS.code),
        )
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to cofFolder,
                ),
                items = emptyMap(),
                loaded = setOf(rootId),
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { folderId ->
                val _ = fetchCount.incrementAndGet()
                assertEquals(cofId, folderId)
                invFlow.value = invFlow.value.copy(
                    items = invFlow.value.items + (cofId to initialCofItems),
                    loaded = invFlow.value.loaded + cofId,
                )
            },
            repositoryProvider = { repo },
            onSyncFailureReason = { reason, _, _ -> val _ = failureReasons.add(reason) },
            onUpdatedCategoryVersions = { versions -> val _ = updatedVersions.add(versions) },
        )

        // Coalesce 3 stackable slots: tat1/tat2 swap, shirt1/shirt2 swap, sock1/sock2 unchanged.
        val ok = coordinator.syncWearableLayerOrders(
            linkedMapOf(
                WearableType.TATTOO to listOf(tat2, tat1),
                WearableType.SHIRT to listOf(shirt2, shirt1),
                WearableType.SOCKS to listOf(sock1, sock2),
            ),
        ).succeeded
        assertTrue(ok)
        assertEquals("COF must be fetched exactly once across all slots", 1, fetchCount.get())
        assertEquals(
            setOf(
                tatLink2.toString() to "@1400",
                tatLink1.toString() to "@1401",
                shirtLink2.toString() to "@400",
                shirtLink1.toString() to "@401",
            ),
            patchedCalls.toSet(),
        )
        assertEquals("Merged versions must be propagated once per batch", listOf(mapOf(cofId.toString() to 14)), updatedVersions.toList())
        assertTrue(failureReasons.isEmpty())
        assertTrue(cofId in invFlow.value.loaded)
        val localAfterSuccess = invFlow.value.items[cofId].orEmpty().associateBy { it.id }
        assertEquals("@1400", localAfterSuccess[tatLink2]?.description)
        assertEquals("@1401", localAfterSuccess[tatLink1]?.description)
        assertEquals("@400", localAfterSuccess[shirtLink2]?.description)
        assertEquals("@401", localAfterSuccess[shirtLink1]?.description)
        assertEquals("@700", localAfterSuccess[sockLink1]?.description)
        assertEquals("@701", localAfterSuccess[sockLink2]?.description)

        // Partial failure across multiple slots: shirtLink1 fails with 404 while other 3 links succeed.
        patchedCalls.clear()
        updatedVersions.clear()
        failLinkId = shirtLink1.toString()
        val partialOk = coordinator.syncWearableLayerOrders(
            linkedMapOf(
                WearableType.TATTOO to listOf(tat1, tat2),
                WearableType.SHIRT to listOf(shirt1, shirt2),
            ),
        ).succeeded
        assertFalse(partialOk)
        assertFalse("COF must be marked stale on partial failure", cofId in invFlow.value.loaded)
        assertEquals(
            listOf(SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.SAVE_LAYER_ORDER)),
            failureReasons.toList(),
        )
        assertEquals(listOf(mapOf(cofId.toString() to 17)), updatedVersions.toList())
        val localAfterPartial = invFlow.value.items[cofId].orEmpty().associateBy { it.id }
        assertEquals("@1400", localAfterPartial[tatLink1]?.description)
        assertEquals("@1401", localAfterPartial[tatLink2]?.description)
        assertEquals("@401", localAfterPartial[shirtLink2]?.description)
        assertEquals("Failed link must retain previous local description", "@401", localAfterPartial[shirtLink1]?.description)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun syncWearableLayerOrdersCompletesTwentyChangedLinksInFourVirtualRttWaves(): Unit = runTest {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 20)

        val slots = listOf(WearableType.TATTOO, WearableType.SHIRT, WearableType.SOCKS, WearableType.UNIVERSAL)
        val linksPerSlot = 5
        val totalLinks = slots.size * linksPerSlot
        val rttMs = 100L
        val expectedMaxWaves = (totalLinks + 5) / 6 // ceil(20 / 6) = 4

        val cofItems = ArrayList<InventoryItem>(totalLinks)
        val orderedBySlot = LinkedHashMap<WearableType, List<UUID>>()
        for (slot in slots) {
            val targets = List(linksPerSlot) { UUID.randomUUID() }
            orderedBySlot[slot] = targets
            for (target in targets) {
                cofItems += InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = cofId,
                    name = "${slot.name} layer",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = target,
                    flags = slot.code,
                )
            }
        }

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val completedCount = AtomicInteger(0)
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): app.linkpoint.core.inventory.AisMutationResult<String> {
                val active = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(active, ::maxOf)
                try {
                    delay(rttMs)
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
                val version = 20 + completedCount.incrementAndGet()
                return app.linkpoint.core.inventory.AisMutationResult(
                    value = itemId,
                    categoryVersions = mapOf(cofId.toString() to version),
                    usedAis = true,
                )
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to cofFolder,
                ),
                items = mapOf(cofId to cofItems),
                loaded = setOf(cofId, rootId),
            ),
        )
        val updatedVersions = CopyOnWriteArrayList<Map<String, Int>>()
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { error("COF already loaded") },
            repositoryProvider = { repo },
            onUpdatedCategoryVersions = { versions -> val _ = updatedVersions.add(versions) },
        )

        val startTime = currentTime
        assertTrue(coordinator.syncWearableLayerOrders(orderedBySlot).succeeded)
        val elapsedVirtualMs = currentTime - startTime

        assertEquals(totalLinks, completedCount.get())
        assertEquals("Batch must saturate maxConcurrency=6 without exceeding it", 6, peakInFlight.get())
        assertTrue(
            "Expected $totalLinks links to finish in <= $expectedMaxWaves RTT waves (${expectedMaxWaves * rttMs}ms), took ${elapsedVirtualMs}ms",
            elapsedVirtualMs <= expectedMaxWaves * rttMs,
        )
        assertEquals(listOf(mapOf(cofId.toString() to (20 + totalLinks))), updatedVersions.toList())
    }

    @Test
    fun syncWearableLayerOrderAndLinkRemovalMarkCofStaleWhenUdpFallbackThrows(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 10)

        val tat1Id = UUID.randomUUID()
        val tat2Id = UUID.randomUUID()
        val link1Id = UUID.randomUUID()
        val link2Id = UUID.randomUUID()
        val noCircuitMessage = "Not connected to simulator circuit"

        val throwingSender = object : app.linkpoint.core.inventory.UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun moveFolder(folderId: UUID, targetFolderId: UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun removeFolder(folderId: UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun purgeFolder(folderId: UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun updateItem(item: InventoryItem): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun removeItem(itemId: UUID): Nothing = throw IllegalStateException(noCircuitMessage)
        }

        val failingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = throw IOException("AIS unreachable")
            override suspend fun deleteItemWithVersions(itemId: String): app.linkpoint.core.inventory.AisMutationResult<Boolean> = throw IOException("AIS unreachable")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): app.linkpoint.core.inventory.AisMutationResult<String> = throw IOException("AIS unreachable")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        }

        val mutatedFolders = CopyOnWriteArrayList<String>()
        val repo = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = UdpInventoryDataSource(packetSender = throwingSender),
            onUdpFolderMutated = { val _ = mutatedFolders.add(it) },
        )

        val initialLinks = listOf(
            InventoryItem(link1Id, cofId, "Tat 1", ViewerSession.AT_LINK, 18, "@1400", tat1Id, flags = WearableType.TATTOO.code),
            InventoryItem(link2Id, cofId, "Tat 2", ViewerSession.AT_LINK, 18, "@1401", tat2Id, flags = WearableType.TATTOO.code),
        )
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to cofFolder,
                ),
                items = mapOf(cofId to initialLinks),
                loaded = setOf(cofId, rootId),
            ),
        )
        val syncFailures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { error("COF already loaded") },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> val _ = syncFailures.add(msg to cause) },
        )

        // 1. syncWearableLayerOrder: AIS IOException -> UDP fallback throws -> COF stale, local descriptions unchanged, onSyncFailure invoked.
        assertFalse(coordinator.syncWearableLayerOrder(WearableType.TATTOO, listOf(tat2Id, tat1Id)).succeeded)
        assertFalse("COF must be marked stale after UDP fallback failure in syncWearableLayerOrder", cofId in invFlow.value.loaded)
        val afterOrderById = invFlow.value.items[cofId].orEmpty().associateBy { it.id }
        assertEquals("@1400", afterOrderById[link1Id]?.description)
        assertEquals("@1401", afterOrderById[link2Id]?.description)
        assertEquals(1, syncFailures.size)
        assertTrue(syncFailures[0].second is IllegalStateException)
        assertEquals(noCircuitMessage, syncFailures[0].second?.message)

        // Restore loaded flag to test link removal independently.
        invFlow.value = invFlow.value.copy(loaded = setOf(cofId, rootId))

        // 2. Link removal: AIS IOException -> UDP fallback throws -> COF stale, local links preserved, onSyncFailure invoked.
        assertFalse(coordinator.removeLinksByIds(cofId, listOf(link1Id, link2Id)).succeeded)
        assertFalse("COF must be marked stale after UDP fallback failure in link removal", cofId in invFlow.value.loaded)
        assertEquals(setOf(link1Id, link2Id), invFlow.value.items[cofId].orEmpty().map { it.id }.toSet())
        assertEquals(2, syncFailures.size)
        assertTrue(syncFailures[1].second is IllegalStateException)
        assertEquals(noCircuitMessage, syncFailures[1].second?.message)
        assertTrue("Throwing UDP fallback must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }

    @Test
    fun aisAddAndDeleteWithoutCofVersionMarkCofVersionStaleForFullAndPartialBatches(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val otherFolderId = UUID.randomUUID()

        val item1 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 1", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val item2 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 2", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val item3 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 3", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val item4 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 4", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val item5 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 5", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val item6 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 6", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)

        var createVersionsResponse: Map<String, Int> = emptyMap()
        val deleteResponses = HashMap<String, () -> app.linkpoint.core.inventory.AisMutationResult<Boolean>>()
        val staleCalls = java.util.concurrent.atomic.AtomicInteger(0)

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): app.linkpoint.core.inventory.AisMutationResult<Boolean> = deleteResponses[itemId]?.invoke()
                ?: app.linkpoint.core.inventory.AisMutationResult(true, emptyMap(), usedAis = true)
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<app.linkpoint.core.inventory.AisLinkRequest>,
            ): app.linkpoint.core.inventory.AisMutationResult<List<String?>> = app.linkpoint.core.inventory.AisMutationResult(
                value = links.map { UUID.randomUUID().toString() },
                categoryVersions = createVersionsResponse,
                usedAis = true,
            )
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 5),
                ),
                items = mapOf(
                    cofId to emptyList(),
                    rootId to listOf(item1, item2, item3, item4, item5, item6),
                ),
                loaded = setOf(cofId, rootId),
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { repo },
            onSyncFailure = { _, _ -> },
            onCofVersionStale = { val _ = staleCalls.incrementAndGet() },
        )

        // 1) syncAddItems with empty updatedCategoryVersions (e.g. HTTP 204 / omitted) -> marks COF version stale.
        createVersionsResponse = emptyMap()
        assertTrue(coordinator.syncAddItems(listOf(item1)).succeeded)
        assertEquals("Empty updatedCategoryVersions on AIS add must call onCofVersionStale", 1, staleCalls.get())

        // 2) syncAddItems with only another folder ID in updatedCategoryVersions -> still marks COF version stale.
        createVersionsResponse = mapOf(otherFolderId.toString() to 9)
        assertTrue(coordinator.syncAddItems(listOf(item2)).succeeded)
        assertEquals("Non-COF updatedCategoryVersions on AIS add must call onCofVersionStale", 2, staleCalls.get())

        // 3) syncAddItems with COF ID in uppercase -> case-insensitive match, must NOT mark COF version stale.
        createVersionsResponse = mapOf(cofId.toString().uppercase() to 7)
        assertTrue(coordinator.syncAddItems(listOf(item3)).succeeded)
        assertEquals("Case-insensitive COF version on AIS add must not call onCofVersionStale", 2, staleCalls.get())

        val link1Id = invFlow.value.items[cofId]!!.first { it.assetId == item1.id }.id
        val link2Id = invFlow.value.items[cofId]!!.first { it.assetId == item2.id }.id
        val link3Id = invFlow.value.items[cofId]!!.first { it.assetId == item3.id }.id

        // 4) removeLinksByIds with HTTP 404 (empty versions, usedAis = true) -> marks COF version stale.
        deleteResponses[link1Id.toString()] = { throw app.linkpoint.core.inventory.AisHttpException(404, "Not Found") }
        assertTrue(coordinator.removeLinksByIds(cofId, listOf(link1Id)).succeeded)
        assertEquals("HTTP 404 AIS delete must call onCofVersionStale", 3, staleCalls.get())

        // 5) removeLinksByIds with only another folder ID -> marks COF version stale.
        deleteResponses[link2Id.toString()] = {
            app.linkpoint.core.inventory.AisMutationResult(true, mapOf(otherFolderId.toString() to 10), usedAis = true)
        }
        assertTrue(coordinator.removeLinksByIds(cofId, listOf(link2Id)).succeeded)
        assertEquals("Non-COF updatedCategoryVersions on AIS delete must call onCofVersionStale", 4, staleCalls.get())

        // 6) removeLinksByIds with COF ID in uppercase -> must NOT mark COF version stale.
        deleteResponses[link3Id.toString()] = {
            app.linkpoint.core.inventory.AisMutationResult(true, mapOf(cofId.toString().uppercase() to 11), usedAis = true)
        }
        assertTrue(coordinator.removeLinksByIds(cofId, listOf(link3Id)).succeeded)
        assertEquals("Case-insensitive COF version on AIS delete must not call onCofVersionStale", 4, staleCalls.get())

        // 7) Partial batch delete (link4 succeeds without COF version, link5 fails with 403) -> marks COF version stale.
        val link4 = InventoryItem(UUID.randomUUID(), cofId, "Partial Del 1", ViewerSession.AT_LINK, 18, "", item4.id)
        val link5 = InventoryItem(UUID.randomUUID(), cofId, "Partial Del 2", ViewerSession.AT_LINK, 18, "", item5.id)
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (cofId to listOf(link4, link5)),
            loaded = invFlow.value.loaded + cofId,
        )
        deleteResponses[link4.id.toString()] = {
            app.linkpoint.core.inventory.AisMutationResult(true, emptyMap(), usedAis = true)
        }
        deleteResponses[link5.id.toString()] = {
            throw app.linkpoint.core.inventory.AisHttpException(403, "Forbidden")
        }
        assertFalse(coordinator.removeLinksByIds(cofId, listOf(link4.id, link5.id)).succeeded)
        assertEquals("Partial AIS delete without COF version must call onCofVersionStale", 5, staleCalls.get())

        // 8) Partial chunked createLinks (chunk 1 succeeds via AIS without COF version, chunk 2 fails with 403) -> marks COF version stale.
        var chunkCalls = 0
        val partialCreateClient = app.linkpoint.core.inventory.AisClient(
            transport = app.linkpoint.core.inventory.FakeAisTransport { _, _, _, _ ->
                chunkCalls++
                if (chunkCalls == 1) {
                    app.linkpoint.core.inventory.AisHttpResponse(
                        201,
                        """{"_embedded":{"links":[{"item_id":"${UUID.randomUUID()}","target_id":"${item4.id}"},{"item_id":"${UUID.randomUUID()}","target_id":"${item5.id}"}]}}""",
                    )
                } else {
                    app.linkpoint.core.inventory.AisHttpResponse(403, "Forbidden")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxLinksPerBatch = 2,
        )
        val partialCreateRepo = InventoryRepository(partialCreateClient, UdpInventoryDataSource())
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (cofId to emptyList()),
            loaded = invFlow.value.loaded + cofId,
        )
        val partialCreateCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { partialCreateRepo },
            onSyncFailure = { _, _ -> },
            onCofVersionStale = { val _ = staleCalls.incrementAndGet() },
        )
        assertFalse(partialCreateCoordinator.syncAddItems(listOf(item4, item5, item6)).succeeded)
        assertEquals("Partial AIS create without COF version must call onCofVersionStale", 6, staleCalls.get())
    }

    @Test
    fun wearOutfitFolderReplaceWithKillObjectSendsNoDuplicateCofDeletesOrExtraSsaBakes(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val newOutfitId = UUID.randomUUID()

        val shapeId = UUID.randomUUID()
        val oldAttachId = UUID.randomUUID()
        val oldAttachLinkId = UUID.randomUUID()
        val incomingShirtId = UUID.randomUUID()

        val cofShapeLink = InventoryItem(UUID.randomUUID(), cofId, "Shape", ViewerSession.AT_LINK, 18, "", shapeId, flags = WearableType.SHAPE.code)
        val cofOldAttachLink = InventoryItem(oldAttachLinkId, cofId, "Old Hat", ViewerSession.AT_LINK, 6, "", oldAttachId)
        val incomingShirt = InventoryItem(incomingShirtId, newOutfitId, "New Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)

        val deletedLinkIds = CopyOnWriteArrayList<String>()
        val bakePosts = CopyOnWriteArrayList<Int>()
        val bakeSignal = TestSignal()
        val serverCofVersion = java.util.concurrent.atomic.AtomicInteger(5)

        FakeGridSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "UpdateAvatarAppearance" to "https://sim.test/ssa-bake",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url == "https://sim.test/fetch" -> {
                        val req = body?.toString(Charsets.UTF_8).orEmpty()
                        if (req.contains(cofId.toString())) {
                            HttpResponse(200, llsdFolderResponse(cofId, listOf(cofShapeLink, cofOldAttachLink)))
                        } else {
                            HttpResponse(200, llsdFolderResponse(newOutfitId, listOf(incomingShirt)))
                        }
                    }

                    method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId?tid=") -> {
                        val parsed = Llsd.parseXml(requireNotNull(body)) as Map<*, *>
                        val linksJson = (parsed["links"] as List<*>).joinToString(",") { link ->
                            val target = (link as Map<*, *>)["linked_id"].toString()
                            """{"item_id":"${UUID.randomUUID()}","target_id":"$target"}"""
                        }
                        val nextVer = serverCofVersion.incrementAndGet()
                        HttpResponse(
                            200,
                            """{"_embedded":{"links":[$linksJson]},"_updated_category_versions":{"$cofId":$nextVer}}""".toByteArray(Charsets.UTF_8),
                        )
                    }

                    method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                        // Small delay ensures KillObject arrives before the batch delete finishes removing the link.
                        delay(50)
                        val deletedId = url.substringAfterLast('/')
                        deletedLinkIds += deletedId
                        val nextVer = serverCofVersion.incrementAndGet()
                        HttpResponse(
                            200,
                            """{"_updated_category_versions":{"$cofId":$nextVer}}""".toByteArray(Charsets.UTF_8),
                        )
                    }

                    url == "https://sim.test/ssa-bake" -> {
                        val map = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                        val ver = (map?.get("cof_version") as? Number)?.toInt() ?: -1
                        bakePosts += ver
                        bakeSignal.signal()
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, newOutfitId))
                val _ = session.capabilities.awaitState(what = "SSA and AIS caps") {
                    it["InventoryAPIv3"] != null && it["UpdateAvatarAppearance"] != null
                }

                // Inject avatar and worn attachment from simulator.
                val avatarLocalId = 200L
                val oldAttachLocalId = 201L
                sim.inject(Outgoing(Msg.ObjectUpdate, buildFullObjectUpdate(avatarLocalId, sim.agent, 0L, 0, PCode.AVATAR), true))
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        buildFullObjectUpdate(
                            localId = oldAttachLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = avatarLocalId,
                            attachmentPoint = 6,
                            nameValues = "AttachItemID STRING RW SV $oldAttachId",
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "oldAttach worn") { oldAttachId in it }

                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID())),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "SHAPE worn") { WearableType.SHAPE in it }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(newOutfitId)
                bakePosts.clear()

                // Launch outfit replacement and inject KillObject as soon as DetachAttachmentIntoInv is observed.
                val replaceJob = async {
                    session.wearOutfitFolderResult(newOutfitId, replace = true)
                }
                sim.activitySignal.awaitCondition(what = "oldAttach detached by replace") {
                    oldAttachId in sim.detachedAttachments
                }
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(oldAttachLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "oldAttach removed by KillObject") { scene ->
                    if (scene.get(oldAttachLocalId) == null) Unit else null
                }
                val replacement = kotlinx.coroutines.withTimeout(5_000) { replaceJob.await() }
                assertTrue("Expected outfit replacement to succeed, got $replacement", replacement.isSuccess)

                bakeSignal.awaitCondition(what = "SSA bake posted") { bakePosts.isNotEmpty() }
                // Give any stray queued COF mutation / SSA bake a chance to run if deduplication failed.
                delay(150)

                assertEquals(
                    "Old attachment COF link must be deleted exactly once (no duplicate delete from KillObject)",
                    listOf(oldAttachLinkId.toString()),
                    deletedLinkIds.toList(),
                )
                assertEquals(
                    "Outfit replace with KillObject must trigger exactly one SSA bake",
                    1,
                    bakePosts.size,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchInventoryFolderWaitsForInFlightRegionCapabilitiesAfterConnect(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val seedStarted = CompletableDeferred<Unit>()
        val releaseSeed = CompletableDeferred<Unit>()
        val invFetchCount = AtomicInteger(0)

        FakeSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://sim.test/seed" -> {
                        val _ = seedStarted.complete(Unit)
                        releaseSeed.await()
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                        )
                    }

                    "https://sim.test/inv" -> {
                        val _ = invFetchCount.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to cofId,
                                            "version" to 4,
                                            "descendents" to 0,
                                            "categories" to emptyList<Any>(),
                                            "items" to emptyList<Any>(),
                                        ),
                                    ),
                                ),
                            ).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L).apply {
                udpFolderFetchTimeoutMs = 50L
            }
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 42,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Cap",
                    lastName = "Waiter",
                    regionX = 256000,
                    regionY = 256000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootId.toString(),
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                    ),
                )
                session.connect(login)
                seedStarted.await()
                assertTrue("Capabilities must still be empty while seed fetch is in flight", session.capabilities.value.isEmpty())

                val fetchDeferred = async { session.fetchInventoryFolder(cofId) }
                val _ = releaseSeed.complete(Unit)
                fetchDeferred.await()

                assertTrue("COF must be loaded after awaiting in-flight capabilities", cofId in session.inventory.value.loaded)
                assertEquals("FetchInventoryDescendents2 must be used once caps arrive", 1, invFetchCount.get())
                assertTrue(
                    "Must not fall back to UDP FetchInventoryDescendents while seed cap is in flight",
                    sim.packets.none { it.first == Msg.FetchInventoryDescendents },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchInventoryFolderRetriesWithRefreshedCapabilityAfterTeleportCapRotation(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val twoferInvStarted = CompletableDeferred<Unit>()
        val releaseTwoferInv = CompletableDeferred<Unit>()
        val orwoodInvHits = AtomicInteger(0)
        val twoferInvHits = AtomicInteger(0)

        FakeSim().use { twoferSim ->
            FakeSim().use { orwoodSim ->
                val http = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse = when (url) {
                        "https://twofer.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://twofer.test/inv")).toByteArray(),
                        )

                        "https://twofer.test/inv" -> {
                            val _ = twoferInvHits.incrementAndGet()
                            val _ = twoferInvStarted.complete(Unit)
                            releaseTwoferInv.await()
                            HttpResponse(404, ByteArray(0))
                        }

                        "https://orwood.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://orwood.test/inv")).toByteArray(),
                        )

                        "https://orwood.test/inv" -> {
                            val _ = orwoodInvHits.incrementAndGet()
                            HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        "folders" to listOf(
                                            mapOf(
                                                "folder_id" to cofId,
                                                "version" to 9,
                                                "descendents" to 0,
                                                "categories" to emptyList<Any>(),
                                                "items" to emptyList<Any>(),
                                            ),
                                        ),
                                    ),
                                ).toByteArray(),
                            )
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val scope = liveIoTestScope()
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L).apply {
                    udpFolderFetchTimeoutMs = 50L
                }
                try {
                    val login = LoginResult(
                        agentId = twoferSim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 42,
                        simIp = "127.0.0.1",
                        simPort = twoferSim.socket.localPort,
                        seedCapability = "https://twofer.test/seed",
                        firstName = "Teleport",
                        lastName = "Resident",
                        regionX = 256000,
                        regionY = 256000,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = rootId.toString(),
                        mfaHash = null,
                        raw = emptyMap(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        ),
                    )
                    session.connect(login)
                    val _ = session.capabilities.awaitState(what = "Twofer FetchInventoryDescendents2") {
                        it["FetchInventoryDescendents2"] == "https://twofer.test/inv"
                    }

                    // Start COF fetch against Twofer's capability, then teleport to Orwood before Twofer fails with 404.
                    val fetchDeferred = async { session.fetchInventoryFolder(cofId) }
                    twoferInvStarted.await()

                    val teleportWriter = WireWriter()
                        .uuid(twoferSim.agent)
                        .u32(0L)
                        .u8(127).u8(0).u8(0).u8(1)
                        .u8((orwoodSim.socket.localPort ushr 8) and 0xFF)
                        .u8(orwoodSim.socket.localPort and 0xFF)
                        .u64((3000L * 256 shl 32) or (3001L * 256))
                        .str2("https://orwood.test/seed")
                        .u8(13)
                        .u32(0L)
                    twoferSim.inject(Outgoing(Msg.TeleportFinish, teleportWriter.toByteArray(), true))

                    val _ = session.capabilities.awaitState(what = "Orwood FetchInventoryDescendents2") {
                        it["FetchInventoryDescendents2"] == "https://orwood.test/inv"
                    }
                    val _ = releaseTwoferInv.complete(Unit)
                    fetchDeferred.await()

                    assertTrue("COF must load via Orwood's refreshed capability", cofId in session.inventory.value.loaded)
                    assertEquals(9, session.inventory.value.folders[cofId]?.version)
                    assertEquals(1, twoferInvHits.get())
                    assertEquals(1, orwoodInvHits.get())
                    assertTrue(
                        "Must not fall back to UDP FetchInventoryDescendents on cap rotation",
                        twoferSim.packets.none { it.first == Msg.FetchInventoryDescendents } &&
                            orwoodSim.packets.none { it.first == Msg.FetchInventoryDescendents },
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun cofSyncCoordinatorRetriesTransientCofLoadFailureAndResolvesMissingCofId(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirtItem = InventoryItem(UUID.randomUUID(), rootId, "Retry Shirt", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val createdLinkId = UUID.randomUUID()
        val createdTargets = CopyOnWriteArrayList<String>()

        val fakeAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(folderId: String, targetId: String, assetType: Int, invType: Int, name: String, description: String): String {
                val _ = createdTargets.add(targetId)
                return createdLinkId.toString()
            }
            override suspend fun createLinks(folderId: String, links: List<app.linkpoint.core.inventory.AisLinkRequest>): List<String?> = links.map { req ->
                createLink(folderId, req.targetId, req.assetType, req.invType, req.name, req.description)
            }
        }
        val repo = InventoryRepository(fakeAis, UdpInventoryDataSource())

        // 1) Transient COF fetch failure on attempt 1 recovers on attempt 2 when canFetchCof() is true.
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                ),
                loaded = emptySet(),
            ),
        )
        val fetchAttempts = AtomicInteger(0)
        val failures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val retryCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { id ->
                if (fetchAttempts.incrementAndGet() == 1) {
                    throw IOException("transient cap timeout")
                }
                invFlow.value = invFlow.value.copy(loaded = invFlow.value.loaded + id)
            },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> val _ = failures.add(msg to cause) },
            canFetchCof = { true },
            maxCofLoadAttempts = 2,
            cofLoadRetryDelayMs = 0L,
        )

        assertTrue(retryCoordinator.syncAddItems(itemsToLink = listOf(shirtItem)).succeeded)
        assertEquals(2, fetchAttempts.get())
        assertTrue("Transient retry recovery must not report failure: $failures", failures.isEmpty())
        assertEquals(listOf(shirtItem.id.toString()), createdTargets.toList())

        // 2) Persistent COF fetch failure exhausts retries and fires onSyncFailure exactly once.
        val persistentFlow = MutableStateFlow(invFlow.value.copy(loaded = emptySet()))
        val persistentAttempts = AtomicInteger(0)
        val persistentFailures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val persistentFailCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = persistentFlow,
            fetchFolder = {
                val _ = persistentAttempts.incrementAndGet()
                throw IOException("still unreachable")
            },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> val _ = persistentFailures.add(msg to cause) },
            canFetchCof = { true },
            maxCofLoadAttempts = 2,
            cofLoadRetryDelayMs = 0L,
        )
        assertFalse(persistentFailCoordinator.syncAddItems(itemsToLink = listOf(shirtItem)).succeeded)
        assertEquals(2, persistentAttempts.get())
        assertEquals(1, persistentFailures.size)
        assertEquals("Failed to load Current Outfit Folder before updating outfit", persistentFailures.single().first)

        // 3) Missing COF ID in initial skeleton is resolved by fetching the unloaded inventory root folder.
        createdTargets.clear()
        val missingCofFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                loaded = emptySet(),
            ),
        )
        val fetchedFolders = CopyOnWriteArrayList<UUID>()
        val missingCofFailures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val missingCofCoordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = {
                missingCofFlow.value.folders.values.firstOrNull { it.typeDefault == ViewerSession.FT_CURRENT_OUTFIT }?.id
            },
            inventoryFlow = missingCofFlow,
            fetchFolder = { id ->
                val _ = fetchedFolders.add(id)
                if (id == rootId) {
                    val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)
                    missingCofFlow.value = missingCofFlow.value.copy(
                        folders = missingCofFlow.value.folders + (cofId to cofFolder),
                        loaded = missingCofFlow.value.loaded + rootId,
                    )
                } else {
                    missingCofFlow.value = missingCofFlow.value.copy(
                        loaded = missingCofFlow.value.loaded + id,
                    )
                }
            },
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> val _ = missingCofFailures.add(msg to cause) },
            canFetchCof = { true },
            cofLoadRetryDelayMs = 0L,
        )

        assertTrue(missingCofCoordinator.syncAddItems(itemsToLink = listOf(shirtItem)).succeeded)
        assertEquals(listOf(rootId, cofId), fetchedFolders.toList())
        assertTrue(missingCofFailures.isEmpty())
        assertEquals(listOf(shirtItem.id.toString()), createdTargets.toList())
    }

    @Test
    fun wearFolderOutfitItemsResultOnAttachmentOnlyFolderTriggersAppearanceSyncAfterCofMutation(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val braceletItem = InventoryItem(UUID.randomUUID(), outfitId, "Silver Bracelet", 6, 6, "", UUID.randomUUID())
        val braceletLinkId = UUID.randomUUID()

        FakeGridSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                                "InventoryAPIv3" to "https://sim.test/ais",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url == "https://sim.test/fetch" -> HttpResponse(200, llsdFolderResponse(cofId, emptyList()))

                    method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId?tid=") -> {
                        delay(40)
                        sim.events += "HTTP:AIS_CREATE:$braceletLinkId"
                        HttpResponse(200, """{"item_id":"$braceletLinkId"}""".toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, outfitId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.activitySignal.awaitCondition(what = "initial connect UDP:APPEARANCE") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }

                seedFolderItems(session, cofId, emptyList(), markLoaded = true)
                seedFolderItems(session, outfitId, listOf(braceletItem), markLoaded = true)
                sim.events.clear()

                val folderRes = session.wearFolderOutfitItemsResult(outfitId)
                assertTrue("Expected Success wearing attachment-only folder, got $folderRes", folderRes is app.linkpoint.core.model.OutfitActionResult.Success)
                assertEquals(1, (folderRes as app.linkpoint.core.model.OutfitActionResult.Success).itemCount)
                sim.activitySignal.awaitCondition(what = "UDP:APPEARANCE after attachment-only folder wear") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }

                val createIdx = sim.events.indexOf("HTTP:AIS_CREATE:$braceletLinkId")
                val appearIdx = sim.events.indexOfFirst { it.startsWith("UDP:APPEARANCE:") }
                assertTrue(
                    "Attachment-only folder wear must create COF link before syncing appearance: ${sim.events}",
                    createIdx in 0 until appearIdx,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun syncAddItemsSkipsOnCofMutatedAndAlreadyLinkedSimulatorAttachSkipsDuplicateWriteAndBake(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val alreadyLinkedItem = InventoryItem(UUID.randomUUID(), rootId, "Existing Ring", 6, 6, "", UUID.randomUUID())
        val newItem = InventoryItem(UUID.randomUUID(), rootId, "New Ring", 6, 6, "", UUID.randomUUID())
        val existingLink = InventoryItem(UUID.randomUUID(), cofId, alreadyLinkedItem.name, ViewerSession.AT_LINK, 6, "", alreadyLinkedItem.id)

        // 1) Direct CofSyncCoordinator check: onCofMutated is skipped when target is already in COF.
        val createdTargets = CopyOnWriteArrayList<String>()
        val fakeAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun renameFolder(folderId: String, newName: String): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun purgeFolder(folderId: String): Boolean = false
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = error("unused")
            override suspend fun renameItem(itemId: String, newName: String): String = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLink(folderId: String, targetId: String, assetType: Int, invType: Int, name: String, description: String): String {
                createdTargets += targetId
                return UUID.randomUUID().toString()
            }

            override suspend fun createLinks(
                folderId: String,
                links: List<app.linkpoint.core.inventory.AisLinkRequest>,
            ): List<String?> = links.map { req ->
                createLink(folderId, req.targetId, req.assetType, req.invType, req.name, req.description)
            }
        }
        val invFlow = MutableStateFlow(
            InventoryState(
                items = mapOf(rootId to listOf(alreadyLinkedItem, newItem), cofId to listOf(existingLink)),
                loaded = setOf(rootId, cofId),
            ),
        )
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { InventoryRepository(fakeAis, UdpInventoryDataSource()) },
            onSyncFailure = { msg, _ -> error("Unexpected sync failure: $msg") },
        )
        val mutatedCount = AtomicInteger(0)
        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = listOf(alreadyLinkedItem),
                onCofMutated = { mutatedCount.incrementAndGet() },
            ).succeeded,
        )
        assertEquals("Already-linked item must not invoke onCofMutated", 0, mutatedCount.get())
        assertTrue("Already-linked item must not create duplicate link", createdTargets.isEmpty())

        assertTrue(
            coordinator.syncAddItems(
                itemsToLink = listOf(newItem),
                onCofMutated = { mutatedCount.incrementAndGet() },
            ).succeeded,
        )
        assertEquals("New item must invoke onCofMutated once", 1, mutatedCount.get())
        assertEquals(listOf(newItem.id.toString()), createdTargets.toList())

        // 2) Full ViewerSession check: already-linked simulator attach triggers no COF write and no extra appearance sync.
        val aisCreateCount = AtomicInteger(0)
        FakeGridSim().use { sim ->
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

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
                        Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                    )

                    method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId") -> {
                        aisCreateCount.incrementAndGet()
                        HttpResponse(200, """{"item_id":"${UUID.randomUUID()}"}""".toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, outfitId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.activitySignal.awaitCondition(what = "initial connect UDP:APPEARANCE") {
                    sim.events.any { it.startsWith("UDP:APPEARANCE:") }
                }

                seedFolderItems(session, rootId, listOf(alreadyLinkedItem), markLoaded = true)
                seedFolderItems(session, cofId, listOf(existingLink), markLoaded = true)
                val avatarLocalId = 100L
                sim.inject(Outgoing(Msg.ObjectUpdate, buildFullObjectUpdate(avatarLocalId, sim.agent, 0L, 0, PCode.AVATAR), true))
                val _ = session.scene.awaitSceneValue(what = "avatar observed") { it.findByFullId(sim.agent) }

                sim.events.clear()
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        buildFullObjectUpdate(
                            localId = 105L,
                            fullId = UUID.randomUUID(),
                            parentId = avatarLocalId,
                            attachmentPoint = 6,
                            nameValues = "AttachItemID STRING RW SV ${alreadyLinkedItem.id}",
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "already-linked attachment tracked") {
                    alreadyLinkedItem.id in it
                }
                delay(200)

                assertEquals("Already-linked simulator attach must not create duplicate COF links", 0, aisCreateCount.get())
                assertTrue(
                    "Already-linked simulator attach must not trigger unnecessary appearance sync: ${sim.events}",
                    sim.events.none { it.startsWith("UDP:APPEARANCE:") },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun staleAgentWearablesUpdateWithLowerSerialDoesNotOverwriteWornWearables(): Unit = runBlocking {
        FakeGridSim().use { sim ->
            val rootId = UUID.randomUUID()
            val cofId = UUID.randomUUID()
            val myOutfitsId = UUID.randomUUID()
            val outfitId = UUID.randomUUID()
            val shapeId = UUID.randomUUID()
            val shirtId = UUID.randomUUID()
            val jacketId = UUID.randomUUID()

            val http = FakeHttp { _, _ ->
                HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
            }

            val scope = liveIoTestScope()
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, logoutTimeoutMs = 5_000L)
            try {
                session.connect(buildLogin(sim, rootId, cofId, myOutfitsId, outfitId))

                val shape = WornWearable(WearableType.SHAPE, shapeId, UUID.randomUUID())
                val shirt = WornWearable(WearableType.SHIRT, shirtId, UUID.randomUUID())
                val jacket = WornWearable(WearableType.JACKET, jacketId, UUID.randomUUID())

                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 5L,
                        wearables = listOf(shape, shirt),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "serial 5 wearables applied") {
                    it[WearableType.SHIRT]?.singleOrNull()?.itemId == shirtId
                }

                // A stale out-of-order reply with a lower serialNum must not clobber newer wearables.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 2L,
                        wearables = emptyList(),
                    ),
                )
                // Inject a subsequent packet on the same circuit so we know the stale update has been processed.
                val sentinelLocalId = 777L
                sim.inject(Outgoing(Msg.ObjectUpdate, buildFullObjectUpdate(sentinelLocalId, sim.agent, 0L, 0, PCode.AVATAR), true))
                val _ = session.scene.awaitObject(sentinelLocalId)

                assertEquals(shapeId, session.wornWearables.value[WearableType.SHAPE]?.singleOrNull()?.itemId)
                assertEquals(shirtId, session.wornWearables.value[WearableType.SHIRT]?.singleOrNull()?.itemId)

                // An equal-serial simulator resend remains accepted.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 5L,
                        wearables = listOf(shape, jacket),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "equal-serial wearables refresh applied") {
                    it[WearableType.JACKET]?.singleOrNull()?.itemId == jacketId
                }
                assertNull(session.wornWearables.value[WearableType.SHIRT])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun ensureCofLoadedSkipsOuterRetryOnNonRetryableInventoryFetchExceptionAndPreservesCause(): Unit = runBlocking {
        val cofId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val targetItemId = UUID.randomUUID()
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                ),
            ),
        )
        // 1. Non-retryable InventoryFetchException (HTTP 403) must skip outer retry and preserve cause.
        val nonRetryableAttempts = AtomicInteger(0)
        val nonRetryableFailures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val nonRetryableError = InventoryFetchException(
            message = "FetchInventoryDescendents2 failed with HTTP 403",
            statusCode = 403,
            retryable = false,
        )
        val nonRetryableCoordinator = CofSyncCoordinator(
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {
                val _ = nonRetryableAttempts.incrementAndGet()
                throw nonRetryableError
            },
            repositoryProvider = { throw UnsupportedOperationException("not used") },
            onSyncFailure = { msg, cause -> nonRetryableFailures += msg to cause },
            canFetchCof = { true },
            cofLoadRetryDelayMs = 0L,
        )
        val nonRetryableResult = nonRetryableCoordinator.syncAddItems(
            listOf(
                InventoryItem(
                    id = targetItemId,
                    parentId = rootId,
                    name = "Test Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                ),
            ),
        ).succeeded
        assertFalse(nonRetryableResult)
        assertEquals("Non-retryable InventoryFetchException must skip outer COF retry", 1, nonRetryableAttempts.get())
        assertEquals(1, nonRetryableFailures.size)
        assertTrue(nonRetryableFailures.single().second === nonRetryableError)

        // 2. Retryable InventoryFetchException (HTTP 503) retries up to DEFAULT_MAX_COF_LOAD_ATTEMPTS and preserves cause.
        val retryableAttempts = AtomicInteger(0)
        val retryableFailures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val retryableError = InventoryFetchException(
            message = "FetchInventoryDescendents2 failed with HTTP 503",
            statusCode = 503,
            retryable = true,
        )
        val retryableCoordinator = CofSyncCoordinator(
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {
                val _ = retryableAttempts.incrementAndGet()
                throw retryableError
            },
            repositoryProvider = { throw UnsupportedOperationException("not used") },
            onSyncFailure = { msg, cause -> retryableFailures += msg to cause },
            canFetchCof = { true },
            cofLoadRetryDelayMs = 0L,
        )
        val retryableResult = retryableCoordinator.syncAddItems(
            listOf(
                InventoryItem(
                    id = targetItemId,
                    parentId = rootId,
                    name = "Test Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                ),
            ),
        ).succeeded
        assertFalse(retryableResult)
        assertEquals(CofSyncCoordinator.DEFAULT_MAX_COF_LOAD_ATTEMPTS, retryableAttempts.get())
        assertEquals(1, retryableFailures.size)
        assertTrue(retryableFailures.single().second === retryableError)
    }

    @Test
    fun secondLifeCofSyncFailsWithoutUdpFallbackAndLogsHttpTelemetry(): Unit = runBlocking {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val shirtId = UUID.fromString("11111111-0000-4000-8000-000000000701")
        val shirtAssetId = UUID.fromString("22222222-0000-4000-8000-000000000701")
        val httpAttempts = AtomicInteger(0)

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, scope)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when (url) {
                    "https://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
                    )

                    "https://sim.test/inv" -> {
                        val _ = httpAttempts.incrementAndGet()
                        HttpResponse(403, "Forbidden".toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                errorRecoveryManager = recovery,
            )
            session.inventoryHttpFetchRetryBaseDelayMs = 0L
            try {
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
                    mfaHash = null,
                    raw = emptyMap(),
                    inventorySkeleton = listOf(
                        InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                        InventoryFolder(outfitFolderId, myOutfitsId, "New Outfit", -1, 1),
                    ),
                )
                session.connect(login, grid = Grid.AGNI)
                val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") { "FetchInventoryDescendents2" in it }

                // Seed initial wearables and an unloaded COF, then wear a shirt to trigger COF load.
                sim.inject(
                    simAgentWearablesUpdate(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(
                            WornWearable(
                                itemId = UUID.fromString("44444444-0000-4000-8000-000000000001"),
                                assetId = UUID.fromString("55555555-0000-4000-8000-000000000001"),
                                wearableType = WearableType.SHAPE,
                            ),
                        ),
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "initial shape wearable") { WearableType.SHAPE in it }
                val shirt = InventoryItem(
                    id = shirtId,
                    parentId = outfitFolderId,
                    name = "SL Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = shirtAssetId,
                    flags = WearableType.SHIRT.code,
                )
                seedFolderItems(session, outfitFolderId, listOf(shirt), markLoaded = true)
                markFolderUnloaded(session, cofId)

                session.wearItem(shirt)
                val telemetry = recovery.telemetryLogs.awaitStateValue(timeoutMs = 3_000L, what = "COF_SYNC_FAILED telemetry") { entries ->
                    entries.firstOrNull { it.code == "COF_SYNC_FAILED" }
                }
                assertTrue("Expected HTTP 403 in COF_SYNC_FAILED telemetry, got: ${telemetry.message}", "HTTP 403" in telemetry.message)
                assertEquals("Non-retryable 403 must not trigger HTTP or outer COF retries", 1, httpAttempts.get())
                assertEquals(0, sim.packets.count { it.first == Msg.FetchInventoryDescendents })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun removeLinksByIdsPrunesDeletedLinksOnPartialUdpDeleteFailure(): Unit = runBlocking {
        val cofId = UUID.randomUUID()
        val link1 = InventoryItem(UUID.randomUUID(), cofId, "Shirt Link", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
        val link2 = InventoryItem(UUID.randomUUID(), cofId, "Pants Link", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())
        val link3 = InventoryItem(UUID.randomUUID(), cofId, "Shoes Link", ViewerSession.AT_LINK, 18, "", assetId = UUID.randomUUID())

        val partialUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) {
                if (itemId == link2.id) {
                    throw IllegalStateException("UDP send failed")
                }
            }
        }
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = partialUdpSender),
        )
        val invFlow = MutableStateFlow(
            InventoryState(
                items = mapOf(cofId to listOf(link1, link2, link3)),
                loaded = setOf(cofId),
            ),
        )
        val failures = CopyOnWriteArrayList<Pair<String, Throwable?>>()
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { repo },
            onSyncFailure = { msg, cause -> failures += msg to cause },
        )

        val ok = coordinator.removeLinksByIds(cofId, listOf(link1.id, link2.id, link3.id)).succeeded

        assertFalse("Partial UDP delete failure must return false", ok)
        assertEquals(
            "Successfully deleted COF links must be pruned while the failed link remains",
            listOf(link2.id),
            invFlow.value.items[cofId]?.map { it.id },
        )
        assertFalse("COF folder must be marked stale after partial UDP delete failure", cofId in invFlow.value.loaded)
        assertEquals(1, failures.size)
        assertEquals("UDP send failed", failures[0].second?.message)
    }

    @Test
    fun syncAddItemsVerifiesOmittedAisLinksAfterRefreshAndFailsWhenStillMissing(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirt1 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 1", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val shirt2 = InventoryItem(UUID.randomUUID(), rootId, "Shirt 2", 5, 18, "", UUID.randomUUID(), flags = WearableType.SHIRT.code)
        val confirmedLink1Id = UUID.randomUUID()
        val refreshedLink2Id = UUID.randomUUID()

        var aisReturnIds: List<String?> = listOf(confirmedLink1Id.toString(), null)
        var includeLink2OnRefresh = false
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = false
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<app.linkpoint.core.inventory.AisLinkRequest>,
            ): app.linkpoint.core.inventory.AisMutationResult<List<String?>> = app.linkpoint.core.inventory.AisMutationResult(
                value = aisReturnIds,
                categoryVersions = mapOf(cofId.toString() to 2),
                usedAis = true,
            )
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                ),
                items = mapOf(
                    cofId to emptyList(),
                    rootId to listOf(shirt1, shirt2),
                ),
                loaded = setOf(cofId, rootId),
            ),
        )
        val typedFailures = CopyOnWriteArrayList<CofSyncFailureKind>()
        val refreshCount = AtomicInteger(0)
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = { fid ->
                if (fid == cofId) {
                    val _ = refreshCount.incrementAndGet()
                    val serverItems = buildList {
                        add(InventoryItem(confirmedLink1Id, cofId, shirt1.name, ViewerSession.AT_LINK, 18, "", assetId = shirt1.id))
                        if (includeLink2OnRefresh) {
                            add(InventoryItem(refreshedLink2Id, cofId, shirt2.name, ViewerSession.AT_LINK, 18, "", assetId = shirt2.id))
                        }
                    }
                    invFlow.value = invFlow.value.copy(
                        items = invFlow.value.items + (cofId to serverItems),
                        loaded = invFlow.value.loaded + cofId,
                    )
                }
            },
            repositoryProvider = { repo },
            onSyncFailure = { _, _ -> },
            onSyncFailureReason = { reason, _, _ ->
                if (reason is SessionNoticeReason.CofSyncFailed) {
                    typedFailures += reason.kind
                }
            },
            canFetchCof = { true },
        )

        // 1) Omitted AISv3 link remains missing after refresh -> returns false, marks COF stale, reports SAVE_LINK.
        val missingResult = coordinator.syncAddItems(listOf(shirt1, shirt2)).succeeded
        assertFalse("Omitted AISv3 link missing after refresh must fail syncAddItems", missingResult)
        assertEquals("Expected one COF refresh to verify omitted AISv3 link", 1, refreshCount.get())
        assertFalse("COF must be marked stale when omitted AISv3 link stays missing", cofId in invFlow.value.loaded)
        assertEquals(listOf(CofSyncFailureKind.SAVE_LINK), typedFailures)
        assertEquals(listOf(confirmedLink1Id), invFlow.value.items[cofId]?.map { it.id })

        // 2) Omitted AISv3 link appears in COF on refresh -> returns true with no new failure.
        typedFailures.clear()
        aisReturnIds = listOf(null)
        includeLink2OnRefresh = true
        invFlow.value = invFlow.value.copy(loaded = invFlow.value.loaded + cofId)
        val recoveredResult = coordinator.syncAddItems(listOf(shirt2)).succeeded
        assertTrue("Omitted AISv3 link found after COF refresh must succeed", recoveredResult)
        assertTrue("Expected no sync failure when refresh confirms omitted AISv3 link", typedFailures.isEmpty())
        assertTrue("COF should remain loaded after verified refresh", cofId in invFlow.value.loaded)
    }
}
