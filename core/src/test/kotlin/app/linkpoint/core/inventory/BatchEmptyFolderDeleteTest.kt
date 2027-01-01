package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.updateInventoryState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class BatchEmptyFolderDeleteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryDeleteFoldersRespectsBoundedConcurrencyAndZeroPurges() = runBlocking {
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val deleteCalls = CopyOnWriteArrayList<String>()
        val purgeCalls = CopyOnWriteArrayList<String>()
        val udp = UdpInventoryDataSource()

        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw UnsupportedOperationException()
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw UnsupportedOperationException()
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw UnsupportedOperationException()
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = ""

            override suspend fun purgeFolder(folderId: String): Boolean {
                purgeCalls += folderId
                return true
            }

            override suspend fun deleteFolder(folderId: String): Boolean {
                val active = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(active, ::maxOf)
                deleteCalls += folderId
                try {
                    delay(25L)
                    return true
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }
        }

        val repo = InventoryRepository(mockAis, udp)
        val requests = (1..12).map { idx ->
            FolderDeleteRequest(folderId = "folder-$idx", parentFolderId = "parent-1")
        }

        val outcomes = repo.deleteFolders(requests, maxConcurrency = 6)

        assertEquals(12, outcomes.size)
        assertTrue(outcomes.all { it.succeeded && it.usedAis })
        assertEquals(12, deleteCalls.size)
        assertEquals(0, purgeCalls.size)
        assertTrue("Expected concurrent execution (>1), peak=${peakInFlight.get()}", peakInFlight.get() > 1)
        assertTrue("Expected bounded concurrency <= 6, peak=${peakInFlight.get()}", peakInFlight.get() <= 6)
        assertTrue(udp.operationLog.isEmpty())
    }

    @Test
    fun repositoryDeleteFoldersHandles404PartialErrorAndCircuitBreakerFallback() = runBlocking {
        val udp = UdpInventoryDataSource()
        val mutatedParents = CopyOnWriteArrayList<String>()
        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw UnsupportedOperationException()
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw UnsupportedOperationException()
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw UnsupportedOperationException()
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = ""

            override suspend fun deleteFolder(folderId: String): Boolean = when (folderId) {
                "stale-404" -> throw AisHttpException(404, "Not Found")
                "forbidden-403" -> throw AisHttpException(403, "Forbidden")
                "fault-503" -> throw AisHttpException(503, "Service Unavailable")
                else -> true
            }
        }

        val repo = InventoryRepository(
            aisClient = mockAis,
            udpDataSource = udp,
            onUdpFolderMutated = { mutatedParents += it },
            failureThreshold = 1,
        )

        val outcomes = repo.deleteFolders(
            requests = listOf(
                FolderDeleteRequest("ok-1", "parent-a"),
                FolderDeleteRequest("stale-404", "parent-a"),
                FolderDeleteRequest("forbidden-403", "parent-a"),
                FolderDeleteRequest("fault-503", "parent-b"),
            ),
            maxConcurrency = 1,
        )

        assertTrue(outcomes[0].succeeded && outcomes[0].usedAis)
        assertTrue("404 should be treated as already deleted", outcomes[1].succeeded && outcomes[1].usedAis)
        assertFalse("403 must fail only the forbidden folder", outcomes[2].succeeded)
        assertTrue(outcomes[2].error is AisHttpException)
        assertTrue("503 should fall back to UDP", outcomes[3].succeeded && !outcomes[3].usedAis)
        assertTrue("Circuit breaker should be open after 503", repo.isAisDisabled)
        assertTrue("UDP fallback must notify parent mutation", "parent-b" in mutatedParents)
    }

    @Test
    fun deleteInventoryFoldersResultSkipsPurgeForLoadedEmptyFoldersAndBatchesStateUpdate() = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            var session: ViewerSession? = null
            try {
                val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
                val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
                val cofId = UUID.fromString("00000000-0000-4000-8000-000000000003")
                val trashId = UUID.fromString("00000000-0000-4000-8000-000000000004")

                val loadedEmptyIds = (1..8).map { i ->
                    UUID.fromString("10000000-0000-4000-8000-00000000000$i")
                }
                val unloadedFolderId = UUID.fromString("20000000-0000-4000-8000-000000000001")
                val nonEmptyFolderId = UUID.fromString("20000000-0000-4000-8000-000000000002")
                val nonEmptyItemId = UUID.fromString("30000000-0000-4000-8000-000000000001")

                val deleteFolderCalls = CopyOnWriteArrayList<String>()
                val purgeFolderCalls = CopyOnWriteArrayList<String>()
                val inFlightDeletes = AtomicInteger(0)
                val peakInFlightDeletes = AtomicInteger(0)

                val http = buildBatchTestHttp(
                    onRequest = { method, url ->
                        if (method == "DELETE" && url.startsWith("https://sim.test/ais/category/")) {
                            val suffix = url.removePrefix("https://sim.test/ais/category/")
                            if (suffix.endsWith("/children")) {
                                purgeFolderCalls += suffix.removeSuffix("/children")
                                HttpResponse(200, ByteArray(0))
                            } else {
                                val active = inFlightDeletes.incrementAndGet()
                                peakInFlightDeletes.accumulateAndGet(active, ::maxOf)
                                deleteFolderCalls += suffix
                                try {
                                    delay(20L)
                                    HttpResponse(200, ByteArray(0))
                                } finally {
                                    val _ = inFlightDeletes.decrementAndGet()
                                }
                            }
                        } else {
                            null
                        }
                    },
                )

                val activeSession = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session = activeSession
                val skeleton = listOf(
                    InventoryFolder(id = rootId, parentId = UUID(0, 0), name = "My Inventory", typeDefault = 8, version = 1),
                    InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                    InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
                    InventoryFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14, version = 1),
                ) + loadedEmptyIds.mapIndexed { idx, id ->
                    InventoryFolder(id = id, parentId = myOutfitsId, name = "Empty Outfit $idx", typeDefault = 47, version = 1)
                } + listOf(
                    InventoryFolder(id = unloadedFolderId, parentId = myOutfitsId, name = "Unloaded Outfit", typeDefault = 47, version = 1),
                    InventoryFolder(id = nonEmptyFolderId, parentId = myOutfitsId, name = "Non-Empty Outfit", typeDefault = 47, version = 1),
                )

                activeSession.connect(buildLogin(sim, rootId, skeleton))
                val _ = activeSession.capabilities.awaitStateValue(what = "InventoryAPIv3") { it["InventoryAPIv3"] }

                // Mark the 8 empty folders and the non-empty folder as loaded; leave unloadedFolderId unloaded.
                activeSession.updateInventoryState { st, index ->
                    val nonEmptyItem = InventoryItem(
                        id = nonEmptyItemId,
                        parentId = nonEmptyFolderId,
                        name = "Landmark Link",
                        description = "",
                        assetType = 3,
                        invType = 3,
                        assetId = UUID.randomUUID(),
                    )
                    index[nonEmptyItem.id] = nonEmptyFolderId
                    st.copy(
                        items = st.items + loadedEmptyIds.associateWith { emptyList<InventoryItem>() } + (nonEmptyFolderId to listOf(nonEmptyItem)),
                        loaded = st.loaded + loadedEmptyIds + nonEmptyFolderId + cofId,
                    )
                }

                // 1. Deleting 8 loaded empty folders: 8 deleteFolder calls, 0 purgeFolder calls, 1 state update.
                val stateUpdates = AtomicInteger(0)
                val collectorJob = launch {
                    var first = true
                    activeSession.inventory.collect {
                        if (first) {
                            first = false
                        } else {
                            val _ = stateUpdates.incrementAndGet()
                        }
                    }
                }
                delay(20L)

                val emptyRes = activeSession.deleteInventoryFoldersResult(loadedEmptyIds)
                delay(20L)
                collectorJob.cancel()

                assertEquals(8, emptyRes.succeeded)
                assertEquals(0, emptyRes.failed)
                assertEquals(loadedEmptyIds.toSet(), emptyRes.succeededIds)
                assertEquals(8, deleteFolderCalls.size)
                assertEquals(0, purgeFolderCalls.size)
                assertTrue("Expected bounded concurrency <= 6, got ${peakInFlightDeletes.get()}", peakInFlightDeletes.get() in 2..6)
                assertEquals("Expected single batched inventory state update", 1, stateUpdates.get())
                for (id in loadedEmptyIds) {
                    assertNull("Deleted folder $id must be removed from inventory state", activeSession.inventory.value.folders[id])
                }

                // 2. Unloaded and non-empty folders fall back to purge-then-delete.
                deleteFolderCalls.clear()
                purgeFolderCalls.clear()
                val fallbackRes = activeSession.deleteInventoryFoldersResult(listOf(unloadedFolderId, nonEmptyFolderId))
                assertEquals(2, fallbackRes.succeeded)
                assertEquals(0, fallbackRes.failed)
                assertEquals(setOf(unloadedFolderId.toString(), nonEmptyFolderId.toString()), purgeFolderCalls.toSet())
                assertEquals(setOf(unloadedFolderId.toString(), nonEmptyFolderId.toString()), deleteFolderCalls.toSet())
                assertNull(activeSession.inventory.value.folders[unloadedFolderId])
                assertNull(activeSession.inventory.value.folders[nonEmptyFolderId])
            } finally {
                session?.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun deleteInventoryFoldersResultRespectsRlvaProtectedAndPartialFailuresAndAcquiresLockOnce() = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            var session: ViewerSession? = null
            try {
                val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
                val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
                val cofId = UUID.fromString("00000000-0000-4000-8000-000000000003")
                val rlvRootId = UUID.fromString("00000000-0000-4000-8000-000000000005")
                val lockedFolderId = UUID.fromString("40000000-0000-4000-8000-000000000001")
                val protectedFolderId = UUID.fromString("40000000-0000-4000-8000-000000000002")
                val validFolderAId = UUID.fromString("40000000-0000-4000-8000-000000000003")
                val validFolderBId = UUID.fromString("40000000-0000-4000-8000-000000000004")
                val serverErrorFolderId = UUID.fromString("40000000-0000-4000-8000-000000000005")

                val deleteEntered = CompletableDeferred<Unit>()
                val releaseDelete = CompletableDeferred<Unit>()
                val deleteCalls = CopyOnWriteArrayList<String>()

                val http = buildBatchTestHttp(
                    onRequest = { method, url ->
                        if (method == "DELETE" && url.startsWith("https://sim.test/ais/category/")) {
                            val id = url.removePrefix("https://sim.test/ais/category/")
                            deleteCalls += id
                            val _ = deleteEntered.complete(Unit)
                            releaseDelete.await()
                            if (id == serverErrorFolderId.toString()) {
                                HttpResponse(403, ByteArray(0))
                            } else {
                                HttpResponse(200, ByteArray(0))
                            }
                        } else {
                            null
                        }
                    },
                )

                val activeSession = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session = activeSession
                val skeleton = listOf(
                    InventoryFolder(id = rootId, parentId = UUID(0, 0), name = "My Inventory", typeDefault = 8, version = 1),
                    InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                    InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
                    InventoryFolder(id = rlvRootId, parentId = rootId, name = "#RLV", typeDefault = -1, version = 1),
                    InventoryFolder(id = lockedFolderId, parentId = rlvRootId, name = "Locked Collar", typeDefault = -1, version = 1),
                    InventoryFolder(id = protectedFolderId, parentId = myOutfitsId, name = "Protected Outfit", typeDefault = 47, version = 1),
                    InventoryFolder(id = validFolderAId, parentId = myOutfitsId, name = "Valid Empty A", typeDefault = 47, version = 1),
                    InventoryFolder(id = validFolderBId, parentId = myOutfitsId, name = "Valid Empty B", typeDefault = 47, version = 1),
                    InventoryFolder(id = serverErrorFolderId, parentId = myOutfitsId, name = "Forbidden Empty", typeDefault = 47, version = 1),
                )

                activeSession.connect(buildLogin(sim, rootId, skeleton))
                val _ = activeSession.capabilities.awaitStateValue(what = "InventoryAPIv3") { it["InventoryAPIv3"] }

                val allTargetIds = listOf(lockedFolderId, protectedFolderId, validFolderAId, validFolderBId, serverErrorFolderId)
                activeSession.updateInventoryState { st, _ ->
                    st.copy(
                        items = st.items + allTargetIds.associateWith { emptyList<InventoryItem>() },
                        loaded = st.loaded + allTargetIds + cofId,
                        userProtectedFolderIds = setOf(protectedFolderId),
                    )
                }

                // Lock the RLV folder via RLVa @detach:Locked Collar=n.
                activeSession.setRlvaEnabled(true)
                val ownerId = UUID.randomUUID()
                val _ = activeSession.rlva.processCommand(ownerId, "Collar", "@detach:Locked Collar=n")

                val batchJob = async {
                    activeSession.deleteInventoryFoldersResult(allTargetIds)
                }

                withTimeout(5_000L) { deleteEntered.await() }
                assertTrue("Expected outfit mutation lock to be held during batch delete", activeSession.isOutfitMutationBusy.value)
                assertTrue(
                    "Overlapping single-folder rename must be rejected while batch delete holds lock",
                    activeSession.renameInventoryFolderResult(validFolderAId, "Blocked") is OutfitActionResult.Failed,
                )
                val _ = releaseDelete.complete(Unit)

                val result = withTimeout(5_000L) { batchJob.await() }
                assertFalse("Outfit mutation lock must be released after batch delete", activeSession.isOutfitMutationBusy.value)

                assertEquals(2, result.succeeded)
                assertEquals(3, result.failed)
                assertEquals(setOf(validFolderAId, validFolderBId), result.succeededIds)
                assertEquals(setOf(lockedFolderId, protectedFolderId, serverErrorFolderId), result.failedIds)

                // Guarded folders must never reach the network.
                assertFalse(lockedFolderId.toString() in deleteCalls)
                assertFalse(protectedFolderId.toString() in deleteCalls)

                // Succeeded folders are removed from local state; failed/guarded folders remain.
                assertNull(activeSession.inventory.value.folders[validFolderAId])
                assertNull(activeSession.inventory.value.folders[validFolderBId])
                assertTrue(lockedFolderId in activeSession.inventory.value.folders)
                assertTrue(protectedFolderId in activeSession.inventory.value.folders)
                assertTrue(serverErrorFolderId in activeSession.inventory.value.folders)
            } finally {
                session?.logout()
                scope.cancel()
            }
        }
    }

    private fun buildLogin(
        sim: FakeSim,
        rootId: UUID,
        skeleton: List<InventoryFolder>,
    ): LoginResult = LoginResult(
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
        inventorySkeleton = skeleton,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildBatchTestHttp(
        onRequest: suspend (method: String, url: String) -> HttpResponse?,
    ): Http = object : Http {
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
            onRequest(method, url)?.let { return it }
            return when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "InventoryAPIv3" to "https://sim.test/ais",
                            "FetchInventoryDescendents2" to "https://sim.test/inv",
                        ),
                    ).toByteArray(),
                )

                "https://sim.test/inv" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("folders" to emptyList<Any>())).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
    }
}
