package app.linkpoint.core.inventory

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class InventoryRepositoryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var udpDataSource: UdpInventoryDataSource

    @Before
    fun setUp() {
        udpDataSource = UdpInventoryDataSource()
    }

    @Test
    fun testPrimaryAisPathUsedWhenAvailable() = runBlocking {
        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = "ais-copied-$folderId"
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-moved-$folderId"
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = "ais-created-$name"
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = "ais-posted"
        }

        val repository = InventoryRepository(mockAis, udpDataSource)

        try {
            repository.copyCategory("folder-1", "folder-2")
            fail("copyCategory must be rejected without tripping AISv3")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(501, e.statusCode)
        }
        assertFalse(repository.isAisDisabled)

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("ais-moved-folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "Subfolder", 0)
        assertEquals("ais-created-Subfolder", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertTrue(udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testFallbackToUdpWhenAisClientIsNull() = runBlocking {
        val repository = InventoryRepository(null, udpDataSource)

        try {
            repository.copyCategory("folder-1", "folder-2")
            fail("Folder copy must not be emulated as a move over UDP.")
        } catch (_: AisCapabilityUnavailableException) {
            // UDP has no single-message folder-copy operation.
        }
        assertTrue("A rejected folder copy must not enqueue a move", udpDataSource.operationLog.isEmpty())

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "NewDir", -1)
        assertEquals("udp-folder-NewDir-folder-1", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertEquals(5, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("MoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[2].contains("PurgeInventoryDescendents"))
        assertTrue(udpDataSource.operationLog[3].contains("RemoveInventoryFolder"))
    }

    @Test
    fun testFallbackToUdpWhenAisCapabilityUnavailableExceptionOccurs() = runBlocking {
        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw AisCapabilityUnavailableException(501, "Not Implemented")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            override suspend fun deleteFolder(folderId: String): Boolean = throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            override suspend fun deleteItem(itemId: String): Boolean = throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = "ais-posted"
        }

        val repository = InventoryRepository(mockAis, udpDataSource)

        try {
            repository.copyCategory("folder-1", "folder-2")
            fail("Folder copy must not be emulated as a move over UDP.")
        } catch (_: AisCapabilityUnavailableException) {
            // UDP has no single-message folder-copy operation.
        }
        assertTrue("A rejected folder copy must not enqueue a move", udpDataSource.operationLog.isEmpty())

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "NewDir", -1)
        assertEquals("udp-folder-NewDir-folder-1", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertEquals(5, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("MoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[1].contains("CreateInventoryFolder"))
        assertTrue(udpDataSource.operationLog[2].contains("PurgeInventoryDescendents"))
        assertTrue(udpDataSource.operationLog[3].contains("RemoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[4].contains("RemoveInventoryItem"))
    }

    @Test
    fun testRenameMoveItemAndPurgeFallbackAndPacketSender() = runBlocking {
        val sentPackets = mutableListOf<String>()
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) {
                sentPackets += "createFolder:$folderId:$parentId:$name:$folderType"
            }
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) {
                sentPackets += "updateFolder:$folderId:$parentId:$name:$folderType"
            }
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) {
                sentPackets += "moveFolder:$folderId:$targetFolderId"
            }
            override fun removeFolder(folderId: java.util.UUID) {
                sentPackets += "removeFolder:$folderId"
            }
            override fun purgeFolder(folderId: java.util.UUID) {
                sentPackets += "purgeFolder:$folderId"
            }
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) {
                sentPackets += "moveItem:$itemId:$targetFolderId:$newName"
            }
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String, oldAgentId: java.util.UUID?): String {
                sentPackets += "copyItem:$itemId:$targetFolderId:$newName"
                return "00000000-0000-4000-8000-000000000099"
            }
            override fun removeItem(itemId: java.util.UUID) {
                sentPackets += "removeItem:$itemId"
            }
        }
        val fixedNewId = java.util.UUID.fromString("00000000-0000-4000-8000-000000000099")
        val parentUuid = "00000000-0000-4000-8000-000000000001"
        val folderUuid = "00000000-0000-4000-8000-000000000002"
        val trashUuid = "00000000-0000-4000-8000-00000000000e"
        val itemUuid = "10000000-0000-4000-8000-000000000001"

        val liveUdp = UdpInventoryDataSource(packetSender = sender, folderIdGenerator = { fixedNewId })
        // Default AisOperations throws 501 for renameFolder/renameItem/moveItem/copyItem/purgeFolder, testing automatic fallback!
        val partialAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisHttpException(405, "Method Not Allowed")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repository = InventoryRepository(partialAis, liveUdp)
        assertEquals(fixedNewId.toString(), repository.createFolder(parentUuid, "Landmarks 2", -1))
        assertEquals(folderUuid, repository.renameFolder(folderUuid, parentUuid, "Renamed Dir", -1))
        assertEquals(itemUuid, repository.renameItem(itemUuid, folderUuid, "Renamed Note"))
        assertEquals(itemUuid, repository.moveItem(itemUuid, trashUuid))
        assertEquals(fixedNewId.toString(), repository.copyItem(itemUuid, parentUuid, "Copied Note"))
        assertTrue(repository.purgeFolder(trashUuid))
        assertTrue(InventoryRepository(null, liveUdp).deleteFolder(folderUuid))

        assertEquals(
            listOf(
                "createFolder:$fixedNewId:$parentUuid:Landmarks 2:-1",
                "updateFolder:$folderUuid:$parentUuid:Renamed Dir:-1",
                "moveItem:$itemUuid:$folderUuid:Renamed Note",
                "moveItem:$itemUuid:$trashUuid:",
                "copyItem:$itemUuid:$parentUuid:Copied Note",
                "purgeFolder:$trashUuid",
                "purgeFolder:$folderUuid",
                "removeFolder:$folderUuid",
            ),
            sentPackets,
        )
    }

    @Test
    fun invalidUdpInventoryIdsFailInsteadOfSilentlySkippingThePacket() = runBlocking {
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID) = Unit
        }
        val repository = InventoryRepository(null, UdpInventoryDataSource(packetSender = sender))

        try {
            repository.moveCategory("not-a-uuid", "00000000-0000-4000-8000-000000000001")
            fail("Invalid inventory IDs must not be reported as successful moves.")
        } catch (_: IllegalArgumentException) {
            // The request is rejected before a UDP packet can be sent.
        }
    }

    @Test
    fun testServiceFaultsTripCircuitBreakerAfterConsecutiveFailuresAndRecoverAfterCooldown() = runBlocking {
        val serviceFaultTriggers = listOf<Pair<String, () -> Nothing>>(
            "HTTP 500" to { throw AisHttpException(500, "Internal Server Error") },
            "HTTP 503" to { throw AisHttpException(503, "Service Unavailable") },
            "IOException" to { throw java.io.IOException("Connection reset") },
        )

        for ((label, failure) in serviceFaultTriggers) {
            var nowMs = 1_000L
            var aisCalls = 0
            var shouldFail = true
            val udp = UdpInventoryDataSource()
            val ais = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                    aisCalls++
                    if (shouldFail) failure()
                    return "ais-moved-$folderId"
                }
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                    aisCalls++
                    if (shouldFail) failure()
                    return "ais-created-$name"
                }
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean {
                    aisCalls++
                    if (shouldFail) failure()
                    return true
                }
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }
            val repository = InventoryRepository(
                aisClient = ais,
                udpDataSource = udp,
                failureThreshold = 3,
                cooldownMs = 10_000L,
                clockMs = { nowMs },
            )

            // Consecutive faults up to threshold fall back to UDP and open the breaker on the 3rd fault.
            assertEquals("folder-1", repository.moveCategory("folder-1", "folder-2"))
            assertFalse("$label must not open breaker after 1 fault", repository.isAisDisabled)
            assertEquals("folder-1", repository.moveCategory("folder-1", "folder-2"))
            assertFalse("$label must not open breaker after 2 faults", repository.isAisDisabled)
            assertEquals("folder-1", repository.moveCategory("folder-1", "folder-2"))
            assertTrue("$label must open breaker after 3 consecutive faults", repository.isAisDisabled)
            assertEquals(3, aisCalls)
            assertEquals(3, udp.operationLog.size)

            // During cooldown, calls bypass AIS completely and go straight to UDP.
            nowMs += 5_000L
            assertEquals("udp-folder-Sub-folder-1", repository.createFolder("folder-1", "Sub", -1))
            assertEquals("$label circuit breaker must prevent AIS calls during cooldown", 3, aisCalls)
            assertEquals(4, udp.operationLog.size)

            // After cooldown expires, AIS is probed automatically and recovers on success.
            nowMs += 5_000L
            assertFalse("$label cooldown expired so isAisDisabled should be false", repository.isAisDisabled)
            shouldFail = false
            assertEquals("ais-created-Recovered", repository.createFolder("folder-1", "Recovered", -1))
            assertEquals("$label should probe AIS after cooldown", 4, aisCalls)
            assertFalse(repository.isAisDisabled)
            assertEquals(4, udp.operationLog.size)

            // Resetting the circuit breaker immediately clears an open breaker (e.g. region crossing).
            shouldFail = true
            repeat(3) { repository.moveCategory("folder-1", "folder-2") }
            assertTrue(repository.isAisDisabled)
            repository.resetAisFallback()
            assertFalse(repository.isAisDisabled)
            shouldFail = false
            assertEquals("ais-moved-folder-1", repository.moveCategory("folder-1", "folder-2"))
        }
    }

    @Test
    fun testCopyItemRoutesDirectlyToUdpWithoutCallingAisOrDisablingIt() = runBlocking {
        var aisCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                aisCalls++
                return "ais-moved-$folderId"
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String = throw AssertionError("InventoryRepository.copyItem must route directly to UDP without calling AIS")
        }
        val mutatedFolders = mutableListOf<String>()
        val repository = InventoryRepository(ais, udpDataSource, onUdpFolderMutated = { mutatedFolders += it })

        val copiedId = repository.copyItem("item-42", "folder-target", "Jacket Copy")
        assertNull("UDP copyItem without packetSender must return null instead of fabricating an ID", copiedId)
        assertEquals(listOf("folder-target"), mutatedFolders)
        assertEquals(1, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog.single().contains("UDP:CopyInventoryItem"))
        assertFalse(repository.isAisDisabled)

        // Subsequent mutations still use AISv3.
        assertEquals("ais-moved-folder-1", repository.moveCategory("folder-1", "folder-2"))
        assertEquals(1, aisCalls)
        assertEquals(1, udpDataSource.operationLog.size)
    }

    @Test
    fun testDeleteItemsWithVersionsPropagates401And403WithoutUdpFallback() = runBlocking {
        for (authStatus in listOf(401, 403)) {
            val localUdp = UdpInventoryDataSource()
            val ais = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean = throw AisHttpException(authStatus, "HTTP $authStatus")
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }

            val repository = InventoryRepository(ais, localUdp)
            try {
                repository.deleteItemsWithVersions(listOf("item-1", "item-2"))
                fail("Expected HTTP $authStatus to propagate")
            } catch (e: AisHttpException) {
                assertEquals(authStatus, e.statusCode)
            }
            assertTrue("HTTP $authStatus must not fall back to UDP", localUdp.operationLog.isEmpty())
            assertFalse(repository.isAisDisabled)
        }
    }

    @Test
    fun testDeleteItemsWithVersionsIsolatesPerItemIoFailureAndPreservesCategoryVersions() = runBlocking {
        val udp = UdpInventoryDataSource()
        val mutatedFolders = mutableListOf<String>()
        val partialAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = when (itemId) {
                "item-1" -> AisMutationResult(
                    value = true,
                    categoryVersions = mapOf("cof" to 11, "extra" to 4),
                    usedAis = true,
                )

                "item-2" -> throw java.io.IOException("Connection reset")

                "item-3" -> AisMutationResult(
                    value = true,
                    categoryVersions = mapOf("cof" to 12),
                    usedAis = true,
                )

                else -> AisMutationResult(value = true, categoryVersions = emptyMap(), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repository = InventoryRepository(
            aisClient = partialAis,
            udpDataSource = udp,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        val result = repository.deleteItemsWithVersions(
            itemIds = listOf("item-1", "item-2", "item-3"),
            maxConcurrency = 3,
            parentFolderId = "cof",
        )

        assertEquals("all 3 deletes should complete", listOf(true, true, true), result.value)
        assertEquals(
            "UDP delete must run only for failed item-2",
            listOf("UDP:RemoveInventoryItem(itemId=item-2)"),
            udp.operationLog,
        )
        assertEquals(
            "updatedCategoryVersions from items 1 and 3 must be preserved",
            mapOf("cof" to 12, "extra" to 4),
            result.updatedCategoryVersions,
        )
        assertFalse("transient per-item failure must keep AIS enabled", repository.isAisDisabled)
        assertEquals(listOf("cof"), mutatedFolders)
    }

    @Test
    fun testDeleteItemsRunsWithBoundedConcurrencyAndFallsBackSequentiallyToUdp() = runBlocking {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val peak = java.util.concurrent.atomic.AtomicInteger(0)
        val deleted = java.util.concurrent.CopyOnWriteArrayList<String>()
        val concurrentAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean {
                val now = active.incrementAndGet()
                peak.accumulateAndGet(now) { prev, next -> maxOf(prev, next) }
                kotlinx.coroutines.delay(25)
                deleted += itemId
                active.decrementAndGet()
                return true
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val itemIds = (1..18).map { "item-$it" }
        val repo = InventoryRepository(concurrentAis, udpDataSource)
        val results = repo.deleteItems(itemIds, maxConcurrency = 6)

        assertEquals(List(18) { true }, results)
        assertEquals(itemIds.toSet(), deleted.toSet())
        assertTrue("Expected concurrent AIS deletes (peak=${peak.get()})", peak.get() > 1)
        assertTrue("Expected peak concurrency <= 6 (peak=${peak.get()})", peak.get() <= 6)
        assertTrue(udpDataSource.operationLog.isEmpty())

        // HTTP 405 fallback must invoke UdpInventoryDataSource.deleteItem sequentially in order
        val failingAis = object : AisOperations by concurrentAis {
            override suspend fun deleteItem(itemId: String): Boolean = throw AisCapabilityUnavailableException(405, "Method Not Allowed")
        }
        val fallbackRepo = InventoryRepository(failingAis, udpDataSource)
        val fallbackIds = listOf("u-1", "u-2", "u-3", "u-4")
        assertEquals(List(4) { true }, fallbackRepo.deleteItems(fallbackIds, maxConcurrency = 6))
        assertEquals(
            fallbackIds.map { "UDP:RemoveInventoryItem(itemId=$it)" },
            udpDataSource.operationLog,
        )
    }

    @Test
    fun testCreateLinksBatchesOnAisAndFallsBackSequentiallyToUdp() = runBlocking {
        var aisBatchCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
                aisBatchCalls++
                return links.map { "ais-link-${it.targetId}" }
            }
        }

        val requests = listOf(
            AisLinkRequest(targetId = "t-1", assetType = 24, invType = 18, name = "Jacket"),
            AisLinkRequest(targetId = "t-2", assetType = 24, invType = 6, name = "Boots"),
            AisLinkRequest(targetId = "t-3", assetType = 25, invType = 8, name = "Outfit"),
        )
        val repo = InventoryRepository(ais, udpDataSource)
        assertEquals(listOf("ais-link-t-1", "ais-link-t-2", "ais-link-t-3"), repo.createLinks("cof-1", requests))
        assertEquals(1, aisBatchCalls)
        assertTrue(udpDataSource.operationLog.isEmpty())

        // Default AisOperations.createLinks throws 501 -> falls back sequentially to UDP linkItem (returning null without sender)
        val defaultAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val fallbackRepo = InventoryRepository(defaultAis, udpDataSource)
        assertEquals(listOf<String?>(null, null, null), fallbackRepo.createLinks("cof-1", requests))
        assertEquals(3, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("targetId=t-1"))
        assertTrue(udpDataSource.operationLog[1].contains("targetId=t-2"))
        assertTrue(udpDataSource.operationLog[2].contains("targetId=t-3"))
    }

    @Test
    fun testHttp415FallsBackPerOperationWhileHttp400PropagatesWithoutFallback() = runBlocking {
        // HTTP 415 falls back to UDP per operation without opening the global circuit breaker
        val udp415 = UdpInventoryDataSource()
        val ais415 = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun renameFolder(folderId: String, newName: String): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun renameItem(itemId: String, newName: String): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun createLink(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = throw AisHttpException(415, "HTTP 415")
            override suspend fun deleteFolder(folderId: String): Boolean = throw AisHttpException(415, "HTTP 415")
            override suspend fun deleteItem(itemId: String): Boolean = throw AisHttpException(415, "HTTP 415")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = throw AisHttpException(415, "HTTP 415")
        }

        val repo415 = InventoryRepository(ais415, udp415)
        assertEquals("udp-folder-Fallback-folder-1", repo415.createFolder("folder-1", "Fallback", -1))
        assertEquals("folder-1", repo415.moveCategory("folder-1", "folder-2"))
        assertEquals("folder-1", repo415.renameFolder("folder-1", "root", "Renamed", -1))
        assertEquals("item-1", repo415.moveItem("item-1", "folder-2", "Moved"))
        assertNull(repo415.createLink("cof-1", "target-1", name = "Link"))
        assertEquals(5, udp415.operationLog.size)
        assertFalse(repo415.isAisDisabled)

        // HTTP 400 is a resource error and never falls back to UDP or opens the circuit breaker
        val udp400 = UdpInventoryDataSource()
        val ais400 = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(400, "HTTP 400")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(400, "HTTP 400")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisHttpException(400, "HTTP 400")
            override suspend fun deleteFolder(folderId: String): Boolean = throw AisHttpException(400, "HTTP 400")
            override suspend fun deleteItem(itemId: String): Boolean = throw AisHttpException(400, "HTTP 400")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = throw AisHttpException(400, "HTTP 400")
        }
        val repo400 = InventoryRepository(ais400, udp400)
        try {
            repo400.createFolder("folder-1", "Bad", -1)
            fail("Expected HTTP 400 to propagate")
        } catch (e: AisHttpException) {
            assertEquals(400, e.statusCode)
        }
        assertFalse(repo400.isAisDisabled)
        assertTrue(udp400.operationLog.isEmpty())
    }

    @Test
    fun testNonFallbackAuthErrorsPropagateWithoutTrippingCircuitBreaker() = runBlocking {
        for (status in listOf(401, 403)) {
            var aisCalls = 0
            val localUdp = UdpInventoryDataSource()
            val failingAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                    aisCalls++
                    throw AisHttpException(status, "HTTP $status")
                }
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                    aisCalls++
                    throw AisHttpException(status, "HTTP $status")
                }
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean = true
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }

            val repository = InventoryRepository(failingAis, localUdp)
            try {
                repository.createFolder("folder-1", "Blocked", -1)
                fail("Expected HTTP $status to propagate")
            } catch (e: AisHttpException) {
                assertEquals(status, e.statusCode)
            }
            try {
                repository.moveCategory("folder-1", "folder-2")
                fail("Expected HTTP $status to propagate")
            } catch (e: AisHttpException) {
                assertEquals(status, e.statusCode)
            }
            assertFalse("HTTP $status must not trip the per-region AIS circuit breaker", repository.isAisDisabled)
            assertTrue("HTTP $status must not fall back to UDP", localUdp.operationLog.isEmpty())
            assertEquals(2, aisCalls)
        }
    }

    @Test
    fun testAisClientCopyCategoryNeverEmulatesUdpMove() = runBlocking {
        val aisClient = AisClient(
            FakeAisTransport { _, _, _, _ -> throw AssertionError("copyCategory must not hit transport") },
            "https://grid.example/ais",
        )
        val repository = InventoryRepository(aisClient, udpDataSource)
        try {
            repository.copyCategory("folder-1", "folder-2")
            fail("Expected AisCapabilityUnavailableException")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(501, e.statusCode)
        }
        assertTrue(udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun createLinkNeverFallsBackToTargetIdOverUdpOrAis() = runBlocking {
        val folderUuid = "00000000-0000-4000-8000-000000000010"
        val targetUuid = "10000000-0000-4000-8000-000000000020"
        val serverLinkUuid = "20000000-0000-4000-8000-000000000030"

        // 1. UDP without packetSender returns null instead of targetUuid.
        val noSenderRepo = InventoryRepository(null, UdpInventoryDataSource(packetSender = null))
        assertNull(noSenderRepo.createLink(folderUuid, targetUuid, name = "Jacket"))

        // 2. UDP packetSender returning null, targetUuid, or folderUuid is rejected as null; distinct link UUID succeeds.
        val senderResults = mutableListOf<String?>(null, targetUuid, folderUuid, serverLinkUuid)
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID) = Unit
            override suspend fun linkItem(
                folderId: java.util.UUID,
                targetId: java.util.UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? = senderResults.removeAt(0)
        }
        val udpRepo = InventoryRepository(null, UdpInventoryDataSource(packetSender = sender))
        assertNull(udpRepo.createLink(folderUuid, targetUuid, name = "Jacket"))
        assertNull(udpRepo.createLink(folderUuid, targetUuid, name = "Jacket"))
        assertNull(udpRepo.createLink(folderUuid, targetUuid, name = "Jacket"))
        assertEquals(serverLinkUuid, udpRepo.createLink(folderUuid, targetUuid, name = "Jacket"))

        // 3. AIS response omitting link ID throws AisHttpException rather than falling back to targetUuid.
        val aisClient = AisClient(
            FakeAisTransport { _, _, _, _ -> AisHttpResponse(200, "{}") },
            "https://grid.example/ais",
        )
        val aisRepo = InventoryRepository(aisClient, UdpInventoryDataSource(packetSender = sender))
        try {
            aisRepo.createLink(folderUuid, targetUuid, name = "Jacket")
            fail("Expected AisHttpException when AIS omits link ID")
        } catch (e: AisHttpException) {
            assertEquals(200, e.statusCode)
        }
    }

    @Test
    fun createLinkReturnsNullForUdpAndRejectsEchoedAisLinkIdsWhileReturningDistinctLinkId() = runBlocking {
        val cofUuid = "00000000-0000-4000-8000-000000000046"
        val targetUuid = "10000000-0000-4000-8000-000000000099"
        val serverLinkUuid = "30000000-0000-4000-8000-000000000099"
        val sentLinks = mutableListOf<Triple<java.util.UUID, java.util.UUID, String>>()

        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID) = Unit
            override suspend fun linkItem(
                folderId: java.util.UUID,
                targetId: java.util.UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? {
                sentLinks += Triple(folderId, targetId, name)
                return null
            }
        }
        val liveUdp = UdpInventoryDataSource(packetSender = sender)
        val udpRepo = InventoryRepository(null, liveUdp)

        val udpLinkId = udpRepo.createLink(
            folderId = cofUuid,
            targetId = targetUuid,
            name = "Leather Jacket",
        )
        assertNull("UDP LinkInventoryItem must return null instead of targetId", udpLinkId)
        assertEquals(1, sentLinks.size)
        assertEquals(java.util.UUID.fromString(cofUuid), sentLinks[0].first)
        assertEquals(java.util.UUID.fromString(targetUuid), sentLinks[0].second)
        assertEquals("Leather Jacket", sentLinks[0].third)
        assertTrue(liveUdp.operationLog.single().contains("UDP:LinkInventoryItem"))

        val aisResponses = ArrayDeque(
            listOf(
                AisHttpResponse(201, """{"_embedded":{"links":[{"item_id":"$serverLinkUuid","target_id":"$targetUuid"}]}}"""),
                AisHttpResponse(201, ""),
                AisHttpResponse(201, """{"item_id":"$targetUuid"}"""),
                AisHttpResponse(201, """{"category_id":"$cofUuid"}"""),
            ),
        )
        val aisClient = AisClient(
            FakeAisTransport { _, _, _, _ -> aisResponses.removeFirst() },
            "https://grid.example/ais",
        )
        val aisRepo = InventoryRepository(aisClient, liveUdp)

        assertEquals(
            serverLinkUuid,
            aisRepo.createLink(folderId = cofUuid, targetId = targetUuid, name = "Leather Jacket"),
        )
        repeat(3) {
            try {
                aisRepo.createLink(folderId = cofUuid, targetId = targetUuid, name = "Leather Jacket")
                fail("AIS createLink must reject blank, targetId-echo, and folderId-echo responses")
            } catch (e: AisHttpException) {
                assertEquals(201, e.statusCode)
            }
        }
    }

    @Test
    fun copyItemAndCopyCategoryLeaveAisEnabledForSubsequentMutations() = runBlocking {
        var aisCopyItemCalls = 0
        var aisCopyCatCalls = 0
        var aisCreateLinksCalls = 0
        var aisDeleteCalls = 0
        var aisMoveCatCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String {
                aisCopyCatCalls++
                throw AisCapabilityUnavailableException(501, "Not Implemented")
            }
            override suspend fun copyItem(itemId: String, targetFolderId: String, newName: String): String {
                aisCopyItemCalls++
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                aisMoveCatCalls++
                return "ais-moved-$folderId"
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = "ais-folder"
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean {
                aisDeleteCalls++
                return true
            }
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                aisCreateLinksCalls++
                return AisMutationResult(links.map { "ais-link-${it.targetId}" }, mapOf(folderId to 7))
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val udpMutatedFolders = mutableListOf<String>()
        val repo = InventoryRepository(ais, udpDataSource, onUdpFolderMutated = { udpMutatedFolders += it })

        // copyItem routes directly to UDP without calling AIS
        val copied = repo.copyItem("item-1", "folder-2", "Copy")
        assertNull(copied)
        assertTrue(udpDataSource.operationLog.contains("UDP:CopyInventoryItem(itemId=item-1, targetFolderId=folder-2, newName=Copy)"))
        assertEquals(0, aisCopyItemCalls)
        assertEquals(listOf("folder-2"), udpMutatedFolders)
        assertFalse(repo.isAisDisabled)

        // copyCategory rejects without calling AIS or tripping fallback state
        try {
            repo.copyCategory("folder-1", "folder-2")
            fail("Expected copyCategory to reject with 501")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(501, e.statusCode)
        }
        assertEquals(0, aisCopyCatCalls)
        assertFalse(repo.isAisDisabled)

        // Subsequent AIS mutations stay on AISv3
        val linksRes = repo.createLinksWithVersions("cof-1", listOf(AisLinkRequest("t-1", name = "Shirt")))
        assertEquals(listOf("ais-link-t-1"), linksRes.value)
        assertEquals(mapOf("cof-1" to 7), linksRes.categoryVersions)
        assertEquals(1, aisCreateLinksCalls)

        val delRes = repo.deleteItemsWithVersions(listOf("link-1"), parentFolderId = "cof-1")
        assertEquals(listOf(true), delRes.value)
        assertEquals(1, aisDeleteCalls)

        assertEquals("ais-moved-folder-1", repo.moveCategory("folder-1", "folder-2"))
        assertEquals(1, aisMoveCatCalls)
        assertFalse(repo.isAisDisabled)
    }

    @Test
    fun http404OnDeleteIsIdempotentAndDoesNotCallUdpOrTripBreaker() = runBlocking {
        var aisDeleteCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-moved-$folderId"
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                aisDeleteCalls++
                if (itemId == "stale-link") {
                    throw AisHttpException(404, "Not Found")
                }
                return AisMutationResult(value = true, categoryVersions = mapOf("cof-1" to 12), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val udpMutated = mutableListOf<String>()
        val repo = InventoryRepository(ais, udpDataSource, onUdpFolderMutated = { udpMutated += it })

        // Single deleteItemWithVersions receiving 404
        val singleRes = repo.deleteItemWithVersions("stale-link", parentFolderId = "cof-1")
        assertTrue(singleRes.value)
        assertTrue(singleRes.usedAis)
        assertTrue(udpDataSource.operationLog.isEmpty())
        assertTrue(udpMutated.isEmpty())
        assertFalse(repo.isAisDisabled)

        // Batch deleteItemsWithVersions with a mix of valid and 404 stale items
        val batchRes = repo.deleteItemsWithVersions(listOf("valid-1", "stale-link", "valid-2"), parentFolderId = "cof-1")
        assertEquals(listOf(true, true, true), batchRes.value)
        assertEquals(mapOf("cof-1" to 12), batchRes.categoryVersions)
        assertTrue(batchRes.usedAis)
        assertTrue(udpDataSource.operationLog.isEmpty())
        assertTrue(udpMutated.isEmpty())
        assertFalse(repo.isAisDisabled)
        assertEquals(4, aisDeleteCalls)
        assertEquals("ais-moved-folder-1", repo.moveCategory("folder-1", "folder-2"))
    }

    @Test
    fun http404OnDeleteFolderIsIdempotentAndNon404StillPropagatesWithoutUdpFallback() = runBlocking {
        var aisDeleteFolderCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-moved-$folderId"
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean {
                aisDeleteFolderCalls++
                return when (folderId) {
                    "missing-folder" -> throw AisHttpException(404, "Not Found")
                    "bad-request-folder" -> throw AisHttpException(400, "Bad Request")
                    "forbidden-folder" -> throw AisHttpException(403, "Forbidden")
                    else -> true
                }
            }
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val udpMutated = mutableListOf<String>()
        val repo = InventoryRepository(ais, udpDataSource, onUdpFolderMutated = { udpMutated += it })

        // Direct 404 returns true idempotently without UDP fallback or tripping the circuit breaker.
        assertTrue(repo.deleteFolder("missing-folder", parentFolderId = "parent-1"))
        assertTrue(udpDataSource.operationLog.isEmpty())
        assertTrue(udpMutated.isEmpty())
        assertFalse(repo.isAisDisabled)

        // Non-404 resource errors (400, 403) still propagate without UDP fallback or tripping the breaker.
        try {
            val _ = repo.deleteFolder("bad-request-folder", parentFolderId = "parent-1")
            fail("Expected HTTP 400 to propagate")
        } catch (e: AisHttpException) {
            assertEquals(400, e.statusCode)
        }
        try {
            val _ = repo.deleteFolder("forbidden-folder", parentFolderId = "parent-1")
            fail("Expected HTTP 403 to propagate")
        } catch (e: AisHttpException) {
            assertEquals(403, e.statusCode)
        }
        assertTrue(udpDataSource.operationLog.isEmpty())
        assertTrue(udpMutated.isEmpty())
        assertFalse(repo.isAisDisabled)
        assertEquals(3, aisDeleteFolderCalls)
    }

    @Test
    fun http405And501DisableOnlyAffectedOperationWithoutDisablingOtherEndpoints() = runBlocking {
        var renameCalls = 0
        var moveCalls = 0
        var createLinkCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                moveCalls++
                return "ais-moved-$folderId"
            }
            override suspend fun renameFolder(folderId: String, newName: String): String {
                renameCalls++
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun createLinkWithVersions(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): AisMutationResult<String?> {
                createLinkCalls++
                return AisMutationResult("ais-link-$targetId", mapOf(folderId to 3), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val repo = InventoryRepository(ais, udpDataSource)

        // First renameFolder gets 405 -> falls back to UDP and disables only RENAME_FOLDER
        assertEquals("folder-1", repo.renameFolder("folder-1", "root", "New Name"))
        assertEquals(1, renameCalls)
        assertFalse(repo.isAisDisabled)

        // Second renameFolder skips AIS directly
        assertEquals("folder-1", repo.renameFolder("folder-1", "root", "New Name 2"))
        assertEquals(1, renameCalls)
        assertEquals(2, udpDataSource.operationLog.size)

        // Other AIS operations continue using AISv3
        assertEquals("ais-moved-folder-1", repo.moveCategory("folder-1", "folder-2"))
        assertEquals(1, moveCalls)
        assertEquals("ais-link-t-1", repo.createLink("cof-1", "t-1", name = "Hat"))
        assertEquals(1, createLinkCalls)
        assertFalse(repo.isAisDisabled)
    }

    @Test
    fun createLinksWithVersionsReconcilesCommittedChunkOnMidBatch503WithoutUdpReplay() = runBlocking {
        var chunkCalls = 0
        val requests = (1..75).map { i ->
            AisLinkRequest(
                targetId = UUID(0L, i.toLong()).toString(),
                name = "Item $i",
            )
        }
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val chunk1Ids = (1..50).map { i -> UUID(1L, i.toLong()) }
        val chunk2CommittedIds = (51..75).map { i -> UUID(2L, i.toLong()) }
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    return AisMutationResult(
                        value = chunk1Ids.map { it.toString() },
                        categoryVersions = mapOf(folderId to 42),
                        usedAis = true,
                    )
                }
                throw AisHttpException(503, "Service Unavailable after commit")
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        var refreshCalls = 0
        val reconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot {
                refreshCalls++
                val items = (1..50).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = chunk1Ids[i - 1],
                        parentId = cofUuid,
                        name = "Item $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, i.toLong()),
                    )
                } + (51..75).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = chunk2CommittedIds[i - 51],
                        parentId = cofUuid,
                        name = "Item $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, i.toLong()),
                    )
                }
                return FolderReconciliationSnapshot(items = items)
            }
        }

        val udpMutated = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { udpMutated += it },
            folderReconciler = reconciler,
        )

        val result = repo.createLinksWithVersions(cofUuid.toString(), requests)

        assertEquals(2, chunkCalls)
        assertEquals(1, refreshCalls)
        assertEquals(75, result.value.size)
        assertEquals(chunk1Ids.map { it.toString() }, result.value.subList(0, 50))
        assertEquals(chunk2CommittedIds.map { it.toString() }, result.value.subList(50, 75))
        assertEquals(mapOf(cofUuid.toString() to 42), result.categoryVersions)
        assertTrue("Reconciled AIS commits must keep usedAis=true when no UDP replay occurred", result.usedAis)
        assertTrue("Committed links found during reconciliation must not be replayed over UDP", udpDataSource.operationLog.isEmpty())
        assertTrue("No UDP mutation callback should fire when no links were replayed over UDP", udpMutated.isEmpty())
    }

    @Test
    fun createLinksWithVersionsReplaysOnlyMissingLinksOverUdpAfterReconciliation() = runBlocking {
        var chunkCalls = 0
        val requests = (1..75).map { i ->
            AisLinkRequest(
                targetId = UUID(0L, i.toLong()).toString(),
                name = "Item $i",
            )
        }
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val chunk1Ids = (1..50).map { i -> UUID(1L, i.toLong()) }
        // Only the first 10 links of chunk 2 (items 51..60) actually committed before the 503
        val chunk2CommittedIds = (51..60).map { i -> UUID(2L, i.toLong()) }
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    return AisMutationResult(
                        value = chunk1Ids.map { it.toString() },
                        categoryVersions = mapOf(folderId to 42),
                        usedAis = true,
                    )
                }
                throw AisHttpException(503, "Service Unavailable")
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val reconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot {
                val items = (1..50).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = chunk1Ids[i - 1],
                        parentId = cofUuid,
                        name = "Item $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, i.toLong()),
                    )
                } + (51..60).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = chunk2CommittedIds[i - 51],
                        parentId = cofUuid,
                        name = "Item $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, i.toLong()),
                    )
                }
                return FolderReconciliationSnapshot(items = items)
            }
        }

        val udpMutated = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { udpMutated += it },
            folderReconciler = reconciler,
        )

        val result = repo.createLinksWithVersions(cofUuid.toString(), requests)

        assertEquals(2, chunkCalls)
        assertEquals(75, result.value.size)
        assertEquals(chunk1Ids.map { it.toString() }, result.value.subList(0, 50))
        assertEquals(chunk2CommittedIds.map { it.toString() }, result.value.subList(50, 60))
        assertEquals(List(15) { null }, result.value.subList(60, 75))
        assertEquals(mapOf(cofUuid.toString() to 42), result.categoryVersions)
        assertFalse(result.usedAis)
        // Only the 15 confirmed-missing links (items 61..75) were sent over UDP
        assertEquals(15, udpDataSource.operationLog.size)
        assertEquals(15, udpMutated.size)
        assertTrue(udpDataSource.operationLog[0].contains("targetId=${UUID(0L, 61L)}"))
        assertTrue(udpDataSource.operationLog[14].contains("targetId=${UUID(0L, 75L)}"))
    }

    @Test
    fun createLinksWithVersionsFailsClosedWhenReconciliationFailsOrIsUnavailable() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val requests = (1..75).map { i ->
            AisLinkRequest(targetId = UUID(0L, i.toLong()).toString(), name = "Item $i")
        }
        val chunk1Ids = (1..50).map { i -> UUID(1L, i.toLong()).toString() }

        fun failingChunk2Ais(): AisOperations = object : AisOperations {
            var calls = 0
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                calls++
                if (calls == 1) {
                    return AisMutationResult(
                        value = chunk1Ids,
                        categoryVersions = mapOf(folderId to 42),
                        usedAis = true,
                    )
                }
                throw AisHttpException(503, "Service Unavailable")
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val reconcilers: List<Pair<String, FolderReconciler?>> = listOf(
            "throwing reconciler" to object : FolderReconciler {
                override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = throw java.io.IOException("refresh failed")
            },
            "null-returning reconciler" to object : FolderReconciler {
                override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot? = null
            },
            "missing reconciler" to null,
        )

        for ((label, reconciler) in reconcilers) {
            val udp = UdpInventoryDataSource()
            val repo = InventoryRepository(
                aisClient = failingChunk2Ais(),
                udpDataSource = udp,
                folderReconciler = reconciler,
            )
            try {
                val _ = repo.createLinksWithVersions(cofUuid.toString(), requests)
                fail("Expected PartialBatchCreateLinksException for $label")
            } catch (e: PartialBatchCreateLinksException) {
                assertEquals("$label must preserve chunk 1 committed IDs", chunk1Ids, e.partialResult.value)
                assertEquals("$label must preserve chunk 1 category versions", mapOf(cofUuid.toString() to 42), e.partialResult.categoryVersions)
                assertTrue("$label must preserve usedAis=true", e.partialResult.usedAis)
                assertEquals((50 until 75).toSet(), e.failedIndices)
                assertTrue(e.firstError is AisHttpException)
                assertEquals(503, (e.firstError as AisHttpException).statusCode)
            }
            assertTrue("$label must fail closed without any UDP replay", udp.operationLog.isEmpty())
        }
    }

    @Test
    fun createFolderReconcilesParentFolderBeforeUdpFallbackAndFailsClosed() = runBlocking {
        val parentUuid = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val existingOtherId = UUID.fromString("00000000-0000-4000-8000-000000000011")
        val committedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000012")
        val existingWrongTypeId = UUID.fromString("00000000-0000-4000-8000-000000000013")

        val failingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisHttpException(503, "Service Unavailable")
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        // 1. Committed folder found on parent refresh -> returned without UDP creation
        val beforeFolders = listOf(
            app.linkpoint.core.model.InventoryFolder(existingOtherId, parentUuid, "My Outfit", 47, 1),
        )
        val afterWithCommitted = beforeFolders + app.linkpoint.core.model.InventoryFolder(committedOutfitId, parentUuid, "My Outfit", 47, 0)
        val udp1 = UdpInventoryDataSource()
        val mutated1 = mutableListOf<String>()
        val repoCommitted = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp1,
            onUdpFolderMutated = { mutated1 += it },
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot(folders = beforeFolders)
                override suspend fun refreshFolder(folderId: String) = FolderReconciliationSnapshot(folders = afterWithCommitted)
            },
        )
        assertEquals(committedOutfitId.toString(), repoCommitted.createFolder(parentUuid.toString(), "My Outfit", folderType = 47))
        assertTrue("Already-committed folder must not trigger UDP createFolder", udp1.operationLog.isEmpty())
        assertTrue(mutated1.isEmpty())

        // 2. Folder confirmed absent (only a subfolder with wrong folderType appeared) -> falls back to UDP
        val udp2 = UdpInventoryDataSource()
        val mutated2 = mutableListOf<String>()
        val repoAbsent = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp2,
            onUdpFolderMutated = { mutated2 += it },
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot(folders = beforeFolders)
                override suspend fun refreshFolder(folderId: String) = FolderReconciliationSnapshot(
                    folders = beforeFolders + app.linkpoint.core.model.InventoryFolder(existingWrongTypeId, parentUuid, "My Outfit", -1, 0),
                )
            },
        )
        assertEquals("udp-folder-My Outfit-$parentUuid", repoAbsent.createFolder(parentUuid.toString(), "My Outfit", folderType = 47))
        assertEquals(1, udp2.operationLog.size)
        assertEquals(listOf(parentUuid.toString()), mutated2)

        // 3. Reconciliation fails -> fail closed without UDP creation
        val udp3 = UdpInventoryDataSource()
        val repoFailClosed = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp3,
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot(folders = beforeFolders)
                override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = throw java.io.IOException("cannot refresh parent")
            },
        )
        try {
            val _ = repoFailClosed.createFolder(parentUuid.toString(), "My Outfit", folderType = 47)
            fail("Expected SERVICE_FAULT to propagate when reconciliation fails")
        } catch (e: AisHttpException) {
            assertEquals(503, e.statusCode)
        }
        assertTrue("Failed reconciliation must not fall back to UDP createFolder", udp3.operationLog.isEmpty())
    }

    @Test
    fun createLinkWithVersionsReconcilesBeforeUdpFallbackAndFailsClosed() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val targetUuid = UUID.fromString("00000000-0000-4000-8000-0000000000a1")
        val committedLinkUuid = UUID.fromString("00000000-0000-4000-8000-0000000000b1")

        val failingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun createLinkWithVersions(
                folderId: String,
                targetId: String,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): AisMutationResult<String?> = throw java.io.IOException("read timeout after commit")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        // 1. Committed link found -> returned without UDP
        val udp1 = UdpInventoryDataSource()
        val repoCommitted = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp1,
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String) = FolderReconciliationSnapshot(
                    items = listOf(
                        app.linkpoint.core.model.InventoryItem(
                            id = committedLinkUuid,
                            parentId = cofUuid,
                            name = "Jacket",
                            assetType = 24,
                            invType = 18,
                            description = "",
                            assetId = targetUuid,
                        ),
                    ),
                )
            },
        )
        val res1 = repoCommitted.createLinkWithVersions(cofUuid.toString(), targetUuid.toString(), name = "Jacket")
        assertEquals(committedLinkUuid.toString(), res1.value)
        assertTrue(res1.usedAis)
        assertTrue(udp1.operationLog.isEmpty())

        // 2. Link confirmed absent -> falls back to UDP
        val udp2 = UdpInventoryDataSource()
        val repoAbsent = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp2,
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String) = FolderReconciliationSnapshot()
            },
        )
        val res2 = repoAbsent.createLinkWithVersions(cofUuid.toString(), targetUuid.toString(), name = "Jacket")
        assertNull(res2.value)
        assertFalse(res2.usedAis)
        assertEquals(1, udp2.operationLog.size)

        // 3. Reconciliation returns null -> fails closed without UDP
        val udp3 = UdpInventoryDataSource()
        val repoFailClosed = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = udp3,
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot? = null
            },
        )
        try {
            val _ = repoFailClosed.createLinkWithVersions(cofUuid.toString(), targetUuid.toString(), name = "Jacket")
            fail("Expected IOException to propagate when reconciliation cannot confirm state")
        } catch (e: java.io.IOException) {
            assertEquals("read timeout after commit", e.message)
        }
        assertTrue(udp3.operationLog.isEmpty())
    }

    @Test
    fun deleteItemsWithVersionsFallsBackOnlyForSingle503FailureAndPreservesCommittedVersions() = runBlocking {
        val aisDeleted = java.util.concurrent.CopyOnWriteArrayList<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                if (itemId == "item-4") {
                    throw AisHttpException(503, "Service Unavailable")
                }
                aisDeleted += itemId
                val ver = itemId.substringAfter("item-").toInt() + 10
                return AisMutationResult(value = true, categoryVersions = mapOf("cof-1" to ver), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val udpMutated = mutableListOf<String>()
        val repo = InventoryRepository(ais, udpDataSource, onUdpFolderMutated = { udpMutated += it })
        val itemIds = (1..6).map { "item-$it" }

        val result = repo.deleteItemsWithVersions(itemIds, maxConcurrency = 6, parentFolderId = "cof-1")

        assertEquals(List(6) { true }, result.value)
        assertEquals(setOf("item-1", "item-2", "item-3", "item-5", "item-6"), aisDeleted.toSet())
        // Authoritative max version from committed AIS deletes (item-6 -> 16) is preserved
        assertEquals(mapOf("cof-1" to 16), result.categoryVersions)
        // Only the 1 failed item was replayed over UDP and invoked onUdpFolderMutated
        assertEquals(listOf("UDP:RemoveInventoryItem(itemId=item-4)"), udpDataSource.operationLog)
        assertEquals(listOf("cof-1"), udpMutated)
    }

    @Test
    fun nonConsecutiveServiceFaultsSeparatedBy4xxOr405DoNotTripBreaker() = runBlocking {
        var moveCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                moveCalls++
                throw AisHttpException(503, "Service Unavailable")
            }
            override suspend fun renameFolder(folderId: String, newName: String): String = throw AisHttpException(405, "Method Not Allowed")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = throw AisHttpException(404, "Not Found")
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            failureThreshold = 3,
            cooldownMs = 30_000L,
            clockMs = { 1_000L },
        )

        // 2 service faults -> still below threshold (3)
        repo.moveCategory("f1", "t1")
        repo.moveCategory("f2", "t2")
        assertFalse(repo.isAisDisabled)

        // Valid 404 response proves AIS is reachable and resets consecutiveServiceFaults
        assertTrue(repo.deleteFolder("missing-folder"))
        assertFalse(repo.isAisDisabled)

        // 2 more service faults -> still below threshold because 404 reset the streak
        repo.moveCategory("f3", "t3")
        repo.moveCategory("f4", "t4")
        assertFalse(repo.isAisDisabled)

        // Valid 405 unsupported-operation response also resets consecutiveServiceFaults
        repo.renameFolder("f1", "root", "Renamed")
        assertFalse(repo.isAisDisabled)

        // 2 more service faults -> still below threshold because 405 reset the streak
        repo.moveCategory("f5", "t5")
        repo.moveCategory("f6", "t6")
        assertFalse(repo.isAisDisabled)
        assertEquals(6, moveCalls)

        // 3rd consecutive service fault now opens the breaker
        repo.moveCategory("f7", "t7")
        assertTrue(repo.isAisDisabled)
        assertEquals(7, moveCalls)
    }

    @Test
    fun localNonHttpThrowableDuringProbeDoesNotCloseOpenBreaker() = runBlocking {
        var nowMs = 1_000L
        var moveCalls = 0
        var mode = "503"
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                moveCalls++
                when (mode) {
                    "503" -> throw AisHttpException(503, "Service Unavailable")
                    "local" -> throw IllegalStateException("Local client error")
                    else -> return "ais-moved-$folderId"
                }
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            failureThreshold = 3,
            cooldownMs = 30_000L,
            clockMs = { nowMs },
        )

        // Open breaker with 3 consecutive 503s
        repeat(3) { repo.moveCategory("f$it", "t$it") }
        assertTrue(repo.isAisDisabled)
        assertEquals(3, moveCalls)

        // Cooldown expires -> next call is a half-open probe
        nowMs += 30_000L
        assertFalse(repo.isAisDisabled)

        // Local non-HTTP Throwable during probe must propagate and release probeInFlight WITHOUT closing OPEN breaker
        mode = "local"
        try {
            repo.moveCategory("f-probe-local", "t-probe")
            fail("Expected local IllegalStateException to propagate")
        } catch (e: IllegalStateException) {
            assertEquals("Local client error", e.message)
        }
        assertEquals(4, moveCalls)

        // Because breaker remained OPEN (not reset to CLOSED), a single 503 on the next probe immediately re-opens it
        mode = "503"
        repo.moveCategory("f-probe-503", "t-probe")
        assertEquals(5, moveCalls)
        assertTrue("Single 503 on subsequent probe must immediately re-open breaker", repo.isAisDisabled)

        // After another cooldown, a successful probe closes the breaker
        nowMs += 30_000L
        mode = "ok"
        assertEquals("ais-moved-f-recover", repo.moveCategory("f-recover", "t-recover"))
        assertEquals(6, moveCalls)
        assertFalse(repo.isAisDisabled)
    }

    @Test
    fun copyItemNeverFabricatesOrEchoesIdsOverUdpOrAis() = runBlocking {
        val folderUuid = "00000000-0000-4000-8000-000000000010"
        val itemUuid = "10000000-0000-4000-8000-000000000020"
        val serverCopyUuid = "20000000-0000-4000-8000-000000000030"

        // 1. UDP without packetSender returns null instead of fabricating a client UUID.
        val noSenderRepo = InventoryRepository(null, UdpInventoryDataSource(packetSender = null))
        assertNull(noSenderRepo.copyItem(itemUuid, folderUuid, "Copied"))

        // 2. UDP packetSender returning null, blank, itemUuid, or folderUuid is rejected as null; distinct copy UUID succeeds.
        val senderResults = ArrayDeque(listOf(null, "", "   ", itemUuid, folderUuid, serverCopyUuid))
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String, oldAgentId: java.util.UUID?): String? = senderResults.removeFirst()
            override fun removeItem(itemId: java.util.UUID) = Unit
        }
        val udpRepo = InventoryRepository(null, UdpInventoryDataSource(packetSender = sender))
        repeat(5) {
            assertNull(udpRepo.copyItem(itemUuid, folderUuid, "Copied"))
        }
        assertEquals(serverCopyUuid, udpRepo.copyItem(itemUuid, folderUuid, "Copied"))

        // 3. Even when AIS is configured, copyItem routes directly to UDP without hitting AIS transport
        // and still enforces server-confirmed non-echoed copy UUIDs.
        var aisCalls = 0
        val aisClient = AisClient(
            FakeAisTransport { _, _, _, _ ->
                aisCalls++
                throw AssertionError("copyItem must not invoke AIS transport")
            },
            "https://grid.example/ais",
        )
        val aisNoSenderRepo = InventoryRepository(aisClient, UdpInventoryDataSource(packetSender = null))
        assertNull(aisNoSenderRepo.copyItem(itemUuid, folderUuid))
        assertEquals(0, aisCalls)

        val aisSenderResults = ArrayDeque(listOf(null, "", itemUuid, folderUuid, serverCopyUuid))
        val aisUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String, oldAgentId: java.util.UUID?): String? = aisSenderResults.removeFirst()
            override fun removeItem(itemId: java.util.UUID) = Unit
        }
        val aisRepo = InventoryRepository(aisClient, UdpInventoryDataSource(packetSender = aisUdpSender))
        repeat(4) {
            assertNull(aisRepo.copyItem(itemUuid, folderUuid))
        }
        assertEquals(serverCopyUuid, aisRepo.copyItem(itemUuid, folderUuid))
        assertEquals(0, aisCalls)
    }

    @Test
    fun testExhausted429And408FallBackToUdpWithoutTrippingUnsupportedOperations() = runBlocking {
        for (status in listOf(429, 408)) {
            var nowMs = 1_000L
            var shouldFail = true
            var aisCalls = 0
            val localUdp = UdpInventoryDataSource()
            val ais = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
                override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                    aisCalls++
                    if (shouldFail) throw AisHttpException(status, "HTTP $status")
                    return AisMutationResult(value = true, categoryVersions = mapOf("cof-1" to 9), usedAis = true)
                }
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }

            val repo = InventoryRepository(
                aisClient = ais,
                udpDataSource = localUdp,
                failureThreshold = 3,
                cooldownMs = 10_000L,
                clockMs = { nowMs },
            )

            // Exhausted 429/408 falls back to UDP instead of failing as fatal PROPAGATE
            val fallbackRes = repo.deleteItemWithVersions("item-1", parentFolderId = "cof-1")
            assertTrue("HTTP $status should fall back to UDP", fallbackRes.value)
            assertFalse(fallbackRes.usedAis)
            assertEquals(1, localUdp.operationLog.size)
            assertFalse("Single HTTP $status must not disable AIS", repo.isAisDisabled)

            // Subsequent call still tries AIS (not permanently marked unsupported)
            shouldFail = false
            val recoveredRes = repo.deleteItemWithVersions("item-2", parentFolderId = "cof-1")
            assertTrue(recoveredRes.value)
            assertTrue("DELETE_ITEM must remain enabled on AIS after HTTP $status", recoveredRes.usedAis)
            assertEquals(mapOf("cof-1" to 9), recoveredRes.categoryVersions)
            assertEquals(2, aisCalls)
        }
    }

    @Test
    fun testDeleteItemsWithVersionsPreservesPartialSuccessesAndCategoryVersionsOnError() = runBlocking {
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = when (itemId) {
                "item-1" -> AisMutationResult(true, mapOf("cof" to 11), usedAis = true)
                "item-2" -> throw AisHttpException(403, "Forbidden")
                "item-3" -> AisMutationResult(true, mapOf("cof" to 12, "extra" to 5), usedAis = true)
                else -> AisMutationResult(true, emptyMap(), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repo = InventoryRepository(ais, udpDataSource)
        try {
            val _ = repo.deleteItemsWithVersions(
                itemIds = listOf("item-1", "item-2", "item-3"),
                maxConcurrency = 3,
                parentFolderId = "cof",
            )
            fail("Expected PartialBatchDeleteException when item-2 fails with 403")
        } catch (e: PartialBatchDeleteException) {
            assertEquals(listOf(true, false, true), e.partialResult.value)
            assertEquals(mapOf("cof" to 12, "extra" to 5), e.partialResult.updatedCategoryVersions)
            assertEquals(setOf(1), e.failedIndices)
            assertTrue(e.firstError is AisHttpException)
            assertEquals(403, (e.firstError as AisHttpException).statusCode)
        }
        assertTrue("HTTP 403 must not fall back to UDP", udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testCreateLinksWithVersionsPreservesEarlierChunkResultsOnLaterChunkFailure() = runBlocking {
        var chunkIndex = 0
        val aisClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                chunkIndex++
                if (chunkIndex == 1) {
                    AisHttpResponse(
                        201,
                        """
                        {
                          "_embedded": {
                            "links": [
                              {"item_id": "link-1", "target_id": "target-1"},
                              {"item_id": "link-2", "target_id": "target-2"}
                            ]
                          },
                          "_updated_category_versions": {"cof-1": 20}
                        }
                        """.trimIndent(),
                    )
                } else {
                    AisHttpResponse(403, "Forbidden")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxLinksPerBatch = 2,
        )

        val repo = InventoryRepository(aisClient, udpDataSource)
        val requests = listOf(
            AisLinkRequest("target-1", name = "Item 1"),
            AisLinkRequest("target-2", name = "Item 2"),
            AisLinkRequest("target-3", name = "Item 3"),
            AisLinkRequest("target-4", name = "Item 4"),
        )

        try {
            val _ = repo.createLinksWithVersions("cof-1", requests)
            fail("Expected PartialBatchCreateLinksException when chunk 2 fails with 403")
        } catch (e: PartialBatchCreateLinksException) {
            assertEquals(listOf("link-1", "link-2"), e.partialResult.value)
            assertEquals(mapOf("cof-1" to 20), e.partialResult.updatedCategoryVersions)
            assertEquals(setOf(2, 3), e.failedIndices)
            assertTrue(e.firstError is AisHttpException)
            assertEquals(403, (e.firstError as AisHttpException).statusCode)
        }
        assertTrue(udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testHttp410ImmediatelyTripsCircuitBreakerFallsBackToUdpAndRecoversAfterCooldownProbe() = runBlocking {
        var nowMs = 1_000L
        var aisCalls = 0
        var shouldReturn410 = true
        val mutatedFolders = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                aisCalls++
                if (shouldReturn410) throw AisHttpException(410, "Gone")
                return "ais-moved-$folderId"
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                aisCalls++
                if (shouldReturn410) throw AisHttpException(410, "Gone")
                return "ais-created-$name"
            }
            override suspend fun deleteFolder(folderId: String): Boolean {
                aisCalls++
                if (shouldReturn410) throw AisHttpException(410, "Gone")
                return true
            }
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                aisCalls++
                if (shouldReturn410) throw AisHttpException(410, "Gone")
                return AisMutationResult(value = true, categoryVersions = mapOf("cof-1" to 15), usedAis = true)
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
            failureThreshold = 3,
            cooldownMs = 10_000L,
            clockMs = { nowMs },
        )

        // First HTTP 410 immediately falls back to UDP and opens the breaker despite failureThreshold = 3
        assertEquals("folder-1", repo.moveCategory("folder-1", "folder-2"))
        assertTrue("HTTP 410 must open circuit breaker immediately", repo.isAisDisabled)
        assertEquals(1, aisCalls)
        assertEquals(1, udpDataSource.operationLog.size)
        assertEquals(listOf("folder-2"), mutatedFolders)

        // Subsequent mutations during cooldown bypass AIS completely and route straight to UDP
        nowMs += 5_000L
        assertEquals("udp-folder-Sub-folder-1", repo.createFolder("folder-1", "Sub", -1))
        val udpDeleteRes = repo.deleteItemWithVersions("item-1", parentFolderId = "cof-1")
        assertTrue(udpDeleteRes.value)
        assertFalse(udpDeleteRes.usedAis)
        assertEquals("Calls during cooldown must not hit AIS", 1, aisCalls)
        assertEquals(3, udpDataSource.operationLog.size)

        // After cooldown expires, a half-open probe hitting HTTP 410 again falls back to UDP,
        // clears probeInFlight, and restarts the cooldown window
        nowMs += 5_000L
        assertFalse("Cooldown expired so isAisDisabled should be false", repo.isAisDisabled)
        assertEquals("udp-folder-ProbeFail-folder-1", repo.createFolder("folder-1", "ProbeFail", -1))
        assertEquals("Half-open probe must attempt AIS once", 2, aisCalls)
        assertTrue("HTTP 410 during probe must restart cooldown", repo.isAisDisabled)
        assertEquals(4, udpDataSource.operationLog.size)

        // Calls during restarted cooldown again bypass AIS
        nowMs += 5_000L
        assertTrue(repo.deleteFolder("folder-9"))
        assertEquals(2, aisCalls)
        assertEquals(6, udpDataSource.operationLog.size) // PurgeInventoryDescendents + RemoveInventoryFolder

        // After restarted cooldown expires, a successful half-open probe re-enables AIS
        nowMs += 5_000L
        assertFalse(repo.isAisDisabled)
        shouldReturn410 = false
        assertEquals("ais-moved-folder-3", repo.moveCategory("folder-3", "folder-4"))
        assertEquals(3, aisCalls)
        assertFalse("Successful probe must close the circuit breaker", repo.isAisDisabled)

        // Subsequent mutations continue using AIS normally
        val recoveredDelete = repo.deleteItemWithVersions("item-2", parentFolderId = "cof-1")
        assertTrue(recoveredDelete.value)
        assertTrue(recoveredDelete.usedAis)
        assertEquals(mapOf("cof-1" to 15), recoveredDelete.categoryVersions)
        assertEquals(4, aisCalls)
    }

    @Test
    fun lateConcurrentAisSuccessDoesNotCloseBreakerOpenedByHttp410(): Unit = runTest {
        var nowMs = 1_000L
        val lateStarted = CompletableDeferred<Unit>()
        val releaseLateSuccess = CompletableDeferred<Unit>()
        val aisAttempts = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                aisAttempts += folderId
                when (folderId) {
                    "late" -> {
                        val _ = lateStarted.complete(Unit)
                        releaseLateSuccess.await()
                    }

                    "gone" -> throw AisHttpException(410, "Gone")
                }
                return "ais-moved-$folderId"
            }

            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        }
        val repo = InventoryRepository(ais, udpDataSource, cooldownMs = 10_000L, clockMs = { nowMs })
        val late = launch {
            assertEquals("ais-moved-late", repo.moveCategory("late", "destination"))
        }
        lateStarted.await()
        assertEquals("gone", repo.moveCategory("gone", "destination"))
        assertTrue(repo.isAisDisabled)
        val _ = releaseLateSuccess.complete(Unit)
        late.join()

        assertTrue("A pre-breaker success must not close OPEN", repo.isAisDisabled)
        nowMs += 5_000L
        assertEquals("during-cooldown", repo.moveCategory("during-cooldown", "destination"))
        assertEquals(listOf("late", "gone"), aisAttempts)
        assertEquals(2, udpDataSource.operationLog.size)

        nowMs += 5_000L
        assertEquals("ais-moved-probe", repo.moveCategory("probe", "destination"))
        assertFalse(repo.isAisDisabled)
        assertEquals("ais-moved-recovered", repo.moveCategory("recovered", "destination"))
        assertEquals(listOf("late", "gone", "probe", "recovered"), aisAttempts)
        assertEquals(2, udpDataSource.operationLog.size)
    }

    @Test
    fun testDeleteItemsWithVersionsFallsBackToUdpAndTripsBreakerImmediatelyOnHttp410() = runBlocking {
        val aisAttempted = mutableListOf<String>()
        val mutatedFolders = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                aisAttempted += itemId
                return when (itemId) {
                    "item-1" -> AisMutationResult(
                        value = true,
                        categoryVersions = mapOf("cof-1" to 11),
                        usedAis = true,
                    )

                    else -> throw AisHttpException(410, "Gone")
                }
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
            failureThreshold = 3,
            cooldownMs = 10_000L,
            clockMs = { 1_000L },
        )

        val result = repo.deleteItemsWithVersions(
            itemIds = listOf("item-1", "item-2", "item-3", "item-4"),
            maxConcurrency = 1,
            parentFolderId = "cof-1",
        )

        assertEquals(listOf(true, true, true, true), result.value)
        assertFalse(result.usedAis)
        assertEquals(mapOf("cof-1" to 11), result.updatedCategoryVersions)
        assertTrue("HTTP 410 during batch delete must open circuit breaker immediately", repo.isAisDisabled)
        // item-1 succeeded on AIS, item-2 got HTTP 410 and opened breaker, so item-3 and item-4 bypassed AIS
        assertEquals(listOf("item-1", "item-2"), aisAttempted)
        assertEquals(
            listOf(
                "UDP:RemoveInventoryItem(itemId=item-2)",
                "UDP:RemoveInventoryItem(itemId=item-3)",
                "UDP:RemoveInventoryItem(itemId=item-4)",
            ),
            udpDataSource.operationLog,
        )
        assertEquals(listOf("cof-1", "cof-1", "cof-1"), mutatedFolders)
    }

    @Test
    fun testCreateLinksWithVersionsFallsBackRemainingChunksToUdpAndTripsBreakerOnHttp410() = runBlocking {
        var chunkCalls = 0
        val mutatedFolders = mutableListOf<String>()
        val aisClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                chunkCalls++
                if (chunkCalls == 1) {
                    AisHttpResponse(
                        201,
                        """
                        {
                          "_embedded": {
                            "links": [
                              {"item_id": "link-1", "target_id": "target-1"},
                              {"item_id": "link-2", "target_id": "target-2"}
                            ]
                          },
                          "_updated_category_versions": {"cof-1": 31}
                        }
                        """.trimIndent(),
                    )
                } else {
                    AisHttpResponse(410, "Gone")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            maxLinksPerBatch = 2,
        )

        val repo = InventoryRepository(
            aisClient = aisClient,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
            failureThreshold = 3,
            cooldownMs = 10_000L,
            clockMs = { 1_000L },
        )

        val requests = (1..6).map { i -> AisLinkRequest(targetId = "target-$i", name = "Item $i") }
        val result = repo.createLinksWithVersions("cof-1", requests)

        assertEquals("Chunk 3 must not hit AIS after chunk 2 returned HTTP 410", 2, chunkCalls)
        assertTrue("HTTP 410 during createLinksWithVersions must open circuit breaker immediately", repo.isAisDisabled)
        assertFalse(result.usedAis)
        assertEquals(listOf("link-1", "link-2", null, null, null, null), result.value)
        assertEquals(mapOf("cof-1" to 31), result.updatedCategoryVersions)
        assertEquals(4, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("targetId=target-3"))
        assertTrue(udpDataSource.operationLog[1].contains("targetId=target-4"))
        assertTrue(udpDataSource.operationLog[2].contains("targetId=target-5"))
        assertTrue(udpDataSource.operationLog[3].contains("targetId=target-6"))
        assertEquals(List(4) { "cof-1" }, mutatedFolders)
    }

    @Test
    fun testDeleteItemsPropagatesCancellationAndDoesNotStartQueuedItems(): Unit = runBlocking {
        val itemCount = 18
        val maxConcurrency = 6
        val itemIds = List(itemCount) { idx -> "item-${idx + 1}" }
        val startedCount = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val reachedConcurrency = CompletableDeferred<Unit>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean {
                val _ = startedCount.incrementAndGet()
                val cur = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(cur, ::maxOf)
                if (cur >= maxConcurrency) {
                    val _ = reachedConcurrency.complete(Unit)
                }
                return try {
                    delay(5_000)
                    true
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repository = InventoryRepository(ais, udpDataSource)
        val cancelledObserved = AtomicBoolean(false)
        val job = launch(liveIoTestDispatcher()) {
            try {
                val _ = repository.deleteItems(itemIds = itemIds, maxConcurrency = maxConcurrency)
            } catch (e: CancellationException) {
                cancelledObserved.set(true)
                throw e
            }
        }

        reachedConcurrency.await()
        job.cancelAndJoin()

        assertTrue("Expected CancellationException to propagate", cancelledObserved.get())
        assertEquals(maxConcurrency, peakInFlight.get())
        assertEquals(
            "Expected no queued deletes to start after cancellation",
            maxConcurrency,
            startedCount.get(),
        )
        assertTrue("Expected no UDP fallback after cancellation", udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testUdpMoveCategoryAndMoveItemNotifySourceAndTargetOnceOnSameFolder(): Unit = runBlocking {
        val mutatedFolders = mutableListOf<String>()
        val udpRepo = InventoryRepository(
            aisClient = null,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        // Different source and target folders notify both source and target.
        assertEquals("folder-1", udpRepo.moveCategory("folder-1", "folder-target", sourceParentFolderId = "folder-source"))
        assertEquals(listOf("folder-source", "folder-target"), mutatedFolders)
        mutatedFolders.clear()

        // Same-folder move notifies only once.
        assertEquals("folder-1", udpRepo.moveCategory("folder-1", "folder-same", sourceParentFolderId = "folder-same"))
        assertEquals(listOf("folder-same"), mutatedFolders)
        mutatedFolders.clear()

        // Omitted sourceParentFolderId notifies only target.
        assertEquals("folder-1", udpRepo.moveCategory("folder-1", "folder-target"))
        assertEquals(listOf("folder-target"), mutatedFolders)
        mutatedFolders.clear()

        // Item move across folders notifies both source and target.
        assertEquals("item-1", udpRepo.moveItem("item-1", "folder-target", sourceParentFolderId = "folder-source"))
        assertEquals(listOf("folder-source", "folder-target"), mutatedFolders)
        mutatedFolders.clear()

        // Same-folder item move/rename notifies only once.
        assertEquals("item-1", udpRepo.moveItem("item-1", "folder-same", newName = "Renamed", sourceParentFolderId = "folder-same"))
        assertEquals(listOf("folder-same"), mutatedFolders)
        mutatedFolders.clear()

        // Omitted sourceParentFolderId on item move notifies only target.
        assertEquals("item-1", udpRepo.moveItem("item-1", "folder-target"))
        assertEquals(listOf("folder-target"), mutatedFolders)
        mutatedFolders.clear()

        // AIS moves do not trigger UDP mutation callbacks.
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-$folderId"
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = "ais-$itemId"
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val aisRepo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        assertEquals("ais-folder-1", aisRepo.moveCategory("folder-1", "folder-target", sourceParentFolderId = "folder-source"))
        assertEquals("ais-item-1", aisRepo.moveItem("item-1", "folder-target", sourceParentFolderId = "folder-source"))
        assertTrue("AIS moves must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }

    @Test
    fun testUdpDeleteFolderNotifiesParentOnlyWhenDeletedTrue(): Unit = runBlocking {
        val mutatedFolders = mutableListOf<String>()
        var deleteResult = true
        val toggleUdp = object : UdpInventoryDataSource() {
            override fun deleteFolder(folderId: String): Boolean = deleteResult
        }
        val udpRepo = InventoryRepository(
            aisClient = null,
            udpDataSource = toggleUdp,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        // Successful delete with parentFolderId notifies parent.
        assertTrue(udpRepo.deleteFolder("folder-1", parentFolderId = "parent-1"))
        assertEquals(listOf("parent-1"), mutatedFolders)
        mutatedFolders.clear()

        // Successful delete without parentFolderId skips callback.
        assertTrue(udpRepo.deleteFolder("folder-1"))
        assertTrue(mutatedFolders.isEmpty())

        // Failed delete (returns false) does not notify parent.
        deleteResult = false
        assertFalse(udpRepo.deleteFolder("folder-1", parentFolderId = "parent-1"))
        assertTrue("deleteFolder returning false must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())

        // AIS deleteFolder does not invoke UDP callback.
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val aisRepo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        assertTrue(aisRepo.deleteFolder("folder-1", parentFolderId = "parent-1"))
        assertTrue("AIS deleteFolder must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }

    @Test
    fun testThrowingUdpPacketSenderPropagatesErrorAndSkipsFolderMutationCallback(): Unit = runBlocking {
        val noCircuitMessage = "Not connected to simulator circuit"
        val throwingSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun removeFolder(folderId: java.util.UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun purgeFolder(folderId: java.util.UUID): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun updateItem(item: app.linkpoint.core.model.InventoryItem): Nothing = throw IllegalStateException(noCircuitMessage)

            override fun removeItem(itemId: java.util.UUID): Nothing = throw IllegalStateException(noCircuitMessage)
        }

        val parentId = "00000000-0000-4000-8000-000000000001"
        val folderId = "00000000-0000-4000-8000-000000000002"
        val targetFolderId = "00000000-0000-4000-8000-000000000003"
        val itemId1 = "10000000-0000-4000-8000-000000000001"
        val itemId2 = "10000000-0000-4000-8000-000000000002"
        val item = app.linkpoint.core.model.InventoryItem(
            id = java.util.UUID.fromString(itemId1),
            parentId = java.util.UUID.fromString(folderId),
            name = "Test Item",
            assetType = 7,
            invType = 7,
            description = "desc",
            assetId = null,
        )
        val itemUpdate = app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = "updated")

        suspend fun assertThrowsNoCircuit(label: String, block: suspend () -> Unit) {
            try {
                block()
                fail("Expected IllegalStateException for $label")
            } catch (e: IllegalStateException) {
                assertEquals(noCircuitMessage, e.message)
            }
        }

        // 1. Direct UDP path (aisClient == null)
        val directMutated = mutableListOf<String>()
        val directRepo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = throwingSender),
            onUdpFolderMutated = { directMutated += it },
        )
        assertThrowsNoCircuit("direct createFolder") { val _ = directRepo.createFolder(parentId, "Sub", -1) }
        assertThrowsNoCircuit("direct renameFolder") { val _ = directRepo.renameFolder(folderId, parentId, "Renamed", -1) }
        assertThrowsNoCircuit("direct moveCategory") { val _ = directRepo.moveCategory(folderId, targetFolderId, sourceParentFolderId = parentId) }
        assertThrowsNoCircuit("direct deleteFolder") { val _ = directRepo.deleteFolder(folderId, parentFolderId = parentId) }
        assertThrowsNoCircuit("direct purgeFolder") { val _ = directRepo.purgeFolder(folderId) }
        assertThrowsNoCircuit("direct moveItem") { val _ = directRepo.moveItem(itemId1, targetFolderId, sourceParentFolderId = folderId) }
        assertThrowsNoCircuit("direct renameItem") { val _ = directRepo.renameItem(itemId1, folderId, "Renamed") }
        assertThrowsNoCircuit("direct updateItemPropertiesWithVersions") { val _ = directRepo.updateItemPropertiesWithVersions(item, itemUpdate) }
        assertThrowsNoCircuit("direct deleteItem") { val _ = directRepo.deleteItem(itemId1, parentFolderId = folderId) }
        assertThrowsNoCircuit("direct deleteItemsWithVersions") { val _ = directRepo.deleteItemsWithVersions(listOf(itemId1, itemId2), parentFolderId = folderId) }
        assertTrue("Direct UDP failures must not invoke onUdpFolderMutated", directMutated.isEmpty())

        // 2. AISv3 IOException fallback path
        val fallbackMutated = mutableListOf<String>()
        val failingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw java.io.IOException("network down")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw java.io.IOException("network down")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw java.io.IOException("network down")
            override suspend fun renameFolder(folderId: String, newName: String): String = throw java.io.IOException("network down")
            override suspend fun deleteFolder(folderId: String): Boolean = throw java.io.IOException("network down")
            override suspend fun purgeFolder(folderId: String): Boolean = throw java.io.IOException("network down")
            override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = throw java.io.IOException("network down")
            override suspend fun renameItem(itemId: String, newName: String): String = throw java.io.IOException("network down")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> = throw java.io.IOException("network down")
            override suspend fun deleteItem(itemId: String): Boolean = throw java.io.IOException("network down")
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = throw java.io.IOException("network down")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = throw java.io.IOException("network down")
        }
        val fallbackRepo = InventoryRepository(
            aisClient = failingAis,
            udpDataSource = UdpInventoryDataSource(packetSender = throwingSender),
            onUdpFolderMutated = { fallbackMutated += it },
            folderReconciler = object : FolderReconciler {
                override fun snapshotFolder(folderId: String) = FolderReconciliationSnapshot()
                override suspend fun refreshFolder(folderId: String) = FolderReconciliationSnapshot()
            },
        )
        assertThrowsNoCircuit("fallback createFolder") { val _ = fallbackRepo.createFolder(parentId, "Sub", -1) }
        assertThrowsNoCircuit("fallback renameFolder") { val _ = fallbackRepo.renameFolder(folderId, parentId, "Renamed", -1) }
        assertThrowsNoCircuit("fallback moveCategory") { val _ = fallbackRepo.moveCategory(folderId, targetFolderId, sourceParentFolderId = parentId) }
        assertThrowsNoCircuit("fallback deleteFolder") { val _ = fallbackRepo.deleteFolder(folderId, parentFolderId = parentId) }
        assertThrowsNoCircuit("fallback purgeFolder") { val _ = fallbackRepo.purgeFolder(folderId) }
        assertThrowsNoCircuit("fallback moveItem") { val _ = fallbackRepo.moveItem(itemId1, targetFolderId, sourceParentFolderId = folderId) }
        assertThrowsNoCircuit("fallback renameItem") { val _ = fallbackRepo.renameItem(itemId1, folderId, "Renamed") }
        assertThrowsNoCircuit("fallback updateItemPropertiesWithVersions") { val _ = fallbackRepo.updateItemPropertiesWithVersions(item, itemUpdate) }
        assertThrowsNoCircuit("fallback deleteItem") { val _ = fallbackRepo.deleteItem(itemId1, parentFolderId = folderId) }
        assertThrowsNoCircuit("fallback deleteItemsWithVersions") { val _ = fallbackRepo.deleteItemsWithVersions(listOf(itemId1, itemId2), parentFolderId = folderId) }
        assertTrue("AISv3-to-UDP fallback failures must not invoke onUdpFolderMutated", fallbackMutated.isEmpty())

        // 3. Partial batch delete where one item succeeds via AIS and the second falls back to throwing UDP
        val partialMutated = mutableListOf<String>()
        val partialAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = if (itemId == itemId1) {
                AisMutationResult(value = true, categoryVersions = mapOf(folderId to 2), usedAis = true)
            } else {
                throw java.io.IOException("network down")
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
        }
        val partialRepo = InventoryRepository(
            aisClient = partialAis,
            udpDataSource = UdpInventoryDataSource(packetSender = throwingSender),
            onUdpFolderMutated = { partialMutated += it },
        )
        try {
            val _ = partialRepo.deleteItemsWithVersions(listOf(itemId1, itemId2), maxConcurrency = 1, parentFolderId = folderId)
            fail("Expected PartialBatchDeleteException when second item falls back to throwing UDP sender")
        } catch (e: PartialBatchDeleteException) {
            assertEquals(listOf(true, false), e.partialResult.value)
            assertEquals(setOf(1), e.failedIndices)
            assertTrue(e.firstError is IllegalStateException)
            assertEquals(noCircuitMessage, e.firstError.message)
        }
        assertTrue("Failed UDP item in partial batch must not invoke onUdpFolderMutated", partialMutated.isEmpty())
    }

    @Test
    fun testUpdateCategoryThumbnailUsesAisAndFallsBackGracefullyWhenUnavailable() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val thumbId = java.util.UUID.fromString("22222222-2222-4222-8222-222222222222")
        var capturedThumb: java.util.UUID? = null
        val workingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateCategoryThumbnailWithVersions(
                folderId: String,
                thumbnailId: java.util.UUID?,
            ): AisMutationResult<String> {
                capturedThumb = thumbnailId
                return AisMutationResult(value = folderId, categoryVersions = mapOf(folderId to 4), usedAis = true)
            }
        }
        val repoWithAis = InventoryRepository(workingAis, udpDataSource)
        assertTrue(repoWithAis.isCategoryThumbnailSupported)
        val okRes = repoWithAis.updateCategoryThumbnail(folderId, thumbId)
        assertTrue(okRes.usedAis)
        assertEquals(thumbId, capturedThumb)
        assertEquals(mapOf(folderId to 4), okRes.categoryVersions)

        val repoNoAis = InventoryRepository(null, udpDataSource)
        assertFalse(repoNoAis.isCategoryThumbnailSupported)
        val noAisRes = repoNoAis.updateCategoryThumbnail(folderId, thumbId)
        assertFalse(noAisRes.usedAis)
        assertEquals(folderId, noAisRes.value)

        val unsupportedAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateCategoryThumbnail(folderId: String, thumbnailId: java.util.UUID?): String = throw AisCapabilityUnavailableException(501, "Not supported")
        }
        val repoUnsupported = InventoryRepository(unsupportedAis, udpDataSource)
        val fallbackRes = repoUnsupported.updateCategoryThumbnail(folderId, thumbId)
        assertFalse(fallbackRes.usedAis)
        assertFalse("Unsupported thumbnail op must be remembered without tripping other ops", repoUnsupported.isCategoryThumbnailSupported)
        assertFalse(repoUnsupported.isAisDisabled)
    }

    @Test
    fun testUpdateItemThumbnailIsAisOnlyWithZeroUdpFallbackOrFolderMutation() = runBlocking {
        val folderId = java.util.UUID.fromString("11111111-1111-4111-8111-111111111111")
        val itemId = java.util.UUID.fromString("33333333-3333-4333-8333-333333333333")
        val thumbId = java.util.UUID.fromString("22222222-2222-4222-8222-222222222222")
        val mutatedFolders = mutableListOf<String>()

        var capturedItemId: String? = null
        var capturedThumb: java.util.UUID? = null
        val workingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemThumbnailWithVersions(
                itemId: String,
                thumbnailId: java.util.UUID?,
            ): AisMutationResult<String> {
                capturedItemId = itemId
                capturedThumb = thumbnailId
                return AisMutationResult(
                    value = itemId,
                    categoryVersions = mapOf(folderId.toString() to 5),
                    usedAis = true,
                )
            }
        }
        val repoWithAis = InventoryRepository(
            aisClient = workingAis,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        assertTrue(repoWithAis.isItemThumbnailSupported)
        val okRes = repoWithAis.updateItemThumbnail(itemId.toString(), thumbId)
        assertTrue(okRes.usedAis)
        assertEquals(itemId.toString(), capturedItemId)
        assertEquals(thumbId, capturedThumb)
        assertEquals(mapOf(folderId.toString() to 5), okRes.categoryVersions)
        assertTrue(udpDataSource.operationLog.isEmpty())
        assertTrue(mutatedFolders.isEmpty())

        // Absent AISv3 -> returns usedAis = false with zero UDP calls or folder mutations.
        val repoNoAis = InventoryRepository(
            aisClient = null,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        assertFalse(repoNoAis.isItemThumbnailSupported)
        val noAisRes = repoNoAis.updateItemThumbnail(itemId.toString(), thumbId)
        assertFalse(noAisRes.usedAis)
        assertEquals(itemId.toString(), noAisRes.value)
        assertTrue(noAisRes.categoryVersions.isEmpty())
        assertTrue("Absent AISv3 must not send UDP UpdateInventoryItem", udpDataSource.operationLog.isEmpty())
        assertTrue("Absent AISv3 must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())

        // Open circuit breaker -> returns usedAis = false with zero AIS calls, zero UDP calls, and zero folder mutations.
        var nowMs = 1_000L
        var itemThumbCallsWhileOpen = 0
        val trippingAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(503, "Service Unavailable")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemThumbnailWithVersions(
                itemId: String,
                thumbnailId: java.util.UUID?,
            ): AisMutationResult<String> {
                itemThumbCallsWhileOpen++
                return AisMutationResult(value = itemId, categoryVersions = emptyMap(), usedAis = true)
            }
        }
        val openUdp = UdpInventoryDataSource()
        val openMutated = mutableListOf<String>()
        val repoOpen = InventoryRepository(
            aisClient = trippingAis,
            udpDataSource = openUdp,
            onUdpFolderMutated = { openMutated += it },
            failureThreshold = 1,
            cooldownMs = 30_000L,
            clockMs = { nowMs },
        )
        val _ = repoOpen.moveCategory(folderId.toString(), folderId.toString())
        assertTrue(repoOpen.isAisDisabled)
        assertFalse(repoOpen.isItemThumbnailSupported)
        openUdp.operationLog.clear()
        openMutated.clear()

        val openRes = repoOpen.updateItemThumbnail(itemId.toString(), thumbId)
        assertFalse(openRes.usedAis)
        assertEquals(itemId.toString(), openRes.value)
        assertEquals(0, itemThumbCallsWhileOpen)
        assertTrue("Open breaker must not send UDP UpdateInventoryItem", openUdp.operationLog.isEmpty())
        assertTrue("Open breaker must not invoke onUdpFolderMutated", openMutated.isEmpty())
    }

    @Test
    fun testUpdateItemThumbnailUnsupportedStatusDoesNotDisableItemPropertiesOrCategoryThumbnails() = runBlocking {
        val folderId = java.util.UUID.fromString("11111111-1111-4111-8111-111111111111")
        val itemId = java.util.UUID.fromString("33333333-3333-4333-8333-333333333333")
        val thumbId = java.util.UUID.fromString("22222222-2222-4222-8222-222222222222")
        val item = app.linkpoint.core.model.InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Layer Shirt",
            assetType = 5,
            invType = 18,
            description = "@0",
            assetId = null,
        )
        val propUpdate = app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = "@1")

        for (statusCode in listOf(405, 501, 415)) {
            var thumbAisCalls = 0
            var propAisCalls = 0
            val udp = UdpInventoryDataSource()
            val mutatedFolders = mutableListOf<String>()
            val partialAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
                override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
                override suspend fun deleteItem(itemId: String): Boolean = error("unused")
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
                override suspend fun updateItemThumbnailWithVersions(
                    itemId: String,
                    thumbnailId: java.util.UUID?,
                ): AisMutationResult<String> {
                    thumbAisCalls++
                    throw AisHttpException(statusCode, "HTTP $statusCode")
                }
                override suspend fun updateItemPropertiesWithVersions(
                    itemId: String,
                    update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
                ): AisMutationResult<String> {
                    propAisCalls++
                    return AisMutationResult(
                        value = itemId,
                        categoryVersions = mapOf(folderId.toString() to 8),
                        usedAis = true,
                    )
                }
            }
            val repo = InventoryRepository(
                aisClient = partialAis,
                udpDataSource = udp,
                onUdpFolderMutated = { mutatedFolders += it },
            )

            val thumbRes = repo.updateItemThumbnail(itemId.toString(), thumbId)
            assertFalse("HTTP $statusCode must return usedAis = false", thumbRes.usedAis)
            assertEquals(itemId.toString(), thumbRes.value)
            assertTrue("HTTP $statusCode must not send UDP UpdateInventoryItem", udp.operationLog.isEmpty())
            assertTrue("HTTP $statusCode must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
            assertFalse("HTTP $statusCode must disable UPDATE_ITEM_THUMBNAIL", repo.isItemThumbnailSupported)
            assertTrue("HTTP $statusCode on item thumbnail must not disable category thumbnails", repo.isCategoryThumbnailSupported)
            assertFalse("HTTP $statusCode on item thumbnail must not open the circuit breaker", repo.isAisDisabled)

            // Subsequent updateItemThumbnail skips AIS without retrying.
            val secondThumbRes = repo.updateItemThumbnail(itemId.toString(), thumbId)
            assertFalse(secondThumbRes.usedAis)
            assertEquals(1, thumbAisCalls)

            // Subsequent updateItemPropertiesWithVersions (e.g. COF/outfit layer-order sync) still executes over AISv3.
            val propRes = repo.updateItemPropertiesWithVersions(item, propUpdate)
            assertTrue("HTTP $statusCode on item thumbnail must not disable UPDATE_ITEM_PROPERTIES", propRes.usedAis)
            assertEquals(1, propAisCalls)
            assertEquals(mapOf(folderId.toString() to 8), propRes.categoryVersions)
            assertTrue(udp.operationLog.isEmpty())
            assertTrue(mutatedFolders.isEmpty())

            // resetAisFallback clears UPDATE_ITEM_THUMBNAIL together with other unsupportedOperations entries.
            repo.resetAisFallback()
            assertTrue("resetAisFallback must re-enable UPDATE_ITEM_THUMBNAIL", repo.isItemThumbnailSupported)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun testUpdateItemsPropertiesWithVersionsRunsConcurrentlyRespectsMaxConcurrencyAndMergesVersions(): Unit = runTest {
        val folderId = java.util.UUID.randomUUID()
        val extraFolderId = java.util.UUID.randomUUID()
        val updates = List(18) { idx ->
            val itemId = java.util.UUID.randomUUID()
            val desc = "@140$idx"
            val item = app.linkpoint.core.model.InventoryItem(
                id = itemId,
                parentId = folderId,
                name = "Layer $idx",
                assetType = 24,
                invType = 18,
                description = desc,
                assetId = java.util.UUID.randomUUID(),
            )
            item to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = desc)
        }
        val expectedOrder = updates.map { it.first.id.toString() }
        val indexByItemId = expectedOrder.withIndex().associate { it.value to it.index }

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> {
                val active = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(active, ::maxOf)
                try {
                    delay(100L)
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
                val idx = indexByItemId.getValue(itemId)
                // Return non-monotonic versions so mergeCategoryVersions must pick the max per folder.
                val versions = buildMap {
                    put(folderId.toString(), if (idx == 5) 99 else 10 + idx)
                    if (idx % 3 == 0) {
                        put(extraFolderId.toString(), 50 - idx)
                    }
                }
                return AisMutationResult(value = itemId, categoryVersions = versions, usedAis = true)
            }
        }

        val repo = InventoryRepository(ais, udpDataSource)
        val startMs = currentTime
        val result = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 6)
        val elapsedMs = currentTime - startMs

        assertEquals(expectedOrder, result.value)
        assertTrue(result.usedAis)
        assertEquals(6, peakInFlight.get())
        assertEquals(
            "18 updates at maxConcurrency=6 with 100ms simulated RTT must complete in 3 waves (300ms)",
            300L,
            elapsedMs,
        )
        assertEquals(
            mapOf(folderId.toString() to 99, extraFolderId.toString() to 50),
            result.updatedCategoryVersions,
        )
        assertTrue(udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testUpdateItemsPropertiesWithVersionsPreservesPartialSuccessesAndCategoryVersionsOnError(): Unit = runBlocking {
        val folderId = java.util.UUID.randomUUID()
        val items = List(3) { idx ->
            app.linkpoint.core.model.InventoryItem(
                id = java.util.UUID.randomUUID(),
                parentId = folderId,
                name = "Layer $idx",
                assetType = 24,
                invType = 18,
                description = "@140$idx",
                assetId = java.util.UUID.randomUUID(),
            )
        }
        val updates = items.map { it to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = it.description) }
        val id0 = items[0].id.toString()
        val id1 = items[1].id.toString()
        val id2 = items[2].id.toString()

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> = when (itemId) {
                id0 -> AisMutationResult(id0, mapOf("cof" to 11), usedAis = true)
                id1 -> throw AisHttpException(403, "Forbidden")
                id2 -> AisMutationResult(id2, mapOf("cof" to 12, "extra" to 5), usedAis = true)
                else -> error("unexpected item $itemId")
            }
        }

        val repo = InventoryRepository(ais, udpDataSource)
        try {
            val _ = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 3)
            fail("Expected PartialBatchUpdateItemPropertiesException when item 1 fails with 403")
        } catch (e: PartialBatchUpdateItemPropertiesException) {
            assertEquals(listOf(id0, null, id2), e.partialResult.value)
            assertEquals(mapOf("cof" to 12, "extra" to 5), e.partialResult.updatedCategoryVersions)
            assertTrue(e.partialResult.usedAis)
            assertEquals(setOf(1), e.failedIndices)
            assertTrue(e.firstError is AisHttpException)
            assertEquals(403, (e.firstError as AisHttpException).statusCode)
        }
        assertTrue("HTTP 403 must not fall back to UDP", udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testUpdateItemsPropertiesWithVersionsHalfOpenBreakerProbesSingleItemBeforeParallelizing(): Unit = runTest {
        var nowMs = 1_000L
        val folderId = java.util.UUID.randomUUID()
        val updates = List(8) { idx ->
            val item = app.linkpoint.core.model.InventoryItem(
                id = java.util.UUID.randomUUID(),
                parentId = folderId,
                name = "Layer $idx",
                assetType = 24,
                invType = 18,
                description = "@140$idx",
                assetId = java.util.UUID.randomUUID(),
            )
            item to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = "@140$idx")
        }
        val firstId = updates[0].first.id.toString()
        var failWith410 = true
        val inFlight = AtomicInteger(0)
        val probeConcurrency = AtomicInteger(0)
        val postProbePeakInFlight = AtomicInteger(0)

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> {
                if (failWith410) {
                    throw AisHttpException(410, "Capability gone")
                }
                val active = inFlight.incrementAndGet()
                if (itemId == firstId) {
                    val _ = probeConcurrency.accumulateAndGet(active, ::maxOf)
                } else {
                    val _ = postProbePeakInFlight.accumulateAndGet(active, ::maxOf)
                }
                try {
                    delay(50L)
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
                return AisMutationResult(itemId, mapOf(folderId.toString() to 25), usedAis = true)
            }
        }

        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            cooldownMs = 5_000L,
            clockMs = { nowMs },
        )

        // Trip breaker via HTTP 410.
        val tripped = repo.updateItemPropertiesWithVersions(updates[0].first, updates[0].second)
        assertFalse(tripped.usedAis)
        assertTrue(repo.isAisDisabled)

        // Advance past cooldown so breaker enters half-open state.
        nowMs += 5_001L
        failWith410 = false

        val result = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 6)
        assertTrue(result.usedAis)
        assertFalse(repo.isAisDisabled)
        assertEquals(updates.map { it.first.id.toString() }, result.value)
        assertEquals("Half-open probe must execute alone before launching workers", 1, probeConcurrency.get())
        assertEquals("Remaining 7 items must run concurrently up to maxConcurrency=6", 6, postProbePeakInFlight.get())
    }

    @Test
    fun testUpdateItemsPropertiesWithVersionsFallsBackPerItemToUdpAndInvokesFolderMutated(): Unit = runBlocking {
        val folderA = java.util.UUID.randomUUID()
        val folderB = java.util.UUID.randomUUID()
        val item0 = app.linkpoint.core.model.InventoryItem(java.util.UUID.randomUUID(), folderA, "L0", 24, 18, "@1400", java.util.UUID.randomUUID())
        val item1 = app.linkpoint.core.model.InventoryItem(java.util.UUID.randomUUID(), folderB, "L1", 24, 18, "@1401", java.util.UUID.randomUUID())
        val item2 = app.linkpoint.core.model.InventoryItem(java.util.UUID.randomUUID(), folderA, "L2", 24, 18, "@1402", java.util.UUID.randomUUID())
        val updates = listOf(item0, item1, item2).map {
            it to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = it.description)
        }
        val mutatedFolders = mutableListOf<String>()

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> = when (itemId) {
                item0.id.toString() -> AisMutationResult(itemId, mapOf(folderA.toString() to 11), usedAis = true)
                item1.id.toString() -> throw AisHttpException(503, "Service Unavailable")
                item2.id.toString() -> AisMutationResult(itemId, mapOf(folderA.toString() to 12), usedAis = true)
                else -> error("unexpected $itemId")
            }
        }

        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        val result = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 3)
        assertFalse("Mixed AIS + UDP fallback must report usedAis = false", result.usedAis)
        assertEquals(listOf(item0.id.toString(), item1.id.toString(), item2.id.toString()), result.value)
        assertEquals(mapOf(folderA.toString() to 12), result.updatedCategoryVersions)
        assertEquals(listOf(folderB.toString()), mutatedFolders)
        assertEquals(1, udpDataSource.operationLog.size)
        assertFalse("Single 503 must not open the breaker", repo.isAisDisabled)
    }

    @Test
    fun testUpdateItemsPropertiesWithVersionsFallsBackToUdpOnUnsupportedOperationWithoutOpeningBreaker(): Unit = runBlocking {
        val folderId = java.util.UUID.randomUUID()
        val items = List(3) { idx ->
            app.linkpoint.core.model.InventoryItem(
                id = java.util.UUID.randomUUID(),
                parentId = folderId,
                name = "Layer $idx",
                assetType = 24,
                invType = 18,
                description = "@140$idx",
                assetId = java.util.UUID.randomUUID(),
            )
        }
        val updates = items.map { it to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = it.description) }
        val aisCalls = AtomicInteger(0)
        val mutatedFolders = mutableListOf<String>()

        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> {
                val _ = aisCalls.incrementAndGet()
                throw AisHttpException(501, "Not Implemented")
            }
        }

        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )
        val firstBatch = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 1)
        assertFalse(firstBatch.usedAis)
        assertEquals(items.map { it.id.toString() }, firstBatch.value)
        assertEquals(1, aisCalls.get())
        assertEquals(3, udpDataSource.operationLog.size)
        assertEquals(List(3) { folderId.toString() }, mutatedFolders)
        assertFalse("HTTP 501 must not open the global AIS breaker", repo.isAisDisabled)

        // Subsequent batch must go straight to UDP without calling AIS again.
        val secondBatch = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = 6)
        assertFalse(secondBatch.usedAis)
        assertEquals(1, aisCalls.get())
        assertEquals(6, udpDataSource.operationLog.size)
    }

    @Test
    fun testUpdateItemsPropertiesWithVersionsPropagatesCancellationWithoutStartingQueuedItems(): Unit = runBlocking {
        val folderId = java.util.UUID.randomUUID()
        val maxConcurrency = 6
        val updates = List(18) { idx ->
            val item = app.linkpoint.core.model.InventoryItem(
                id = java.util.UUID.randomUUID(),
                parentId = folderId,
                name = "Layer $idx",
                assetType = 24,
                invType = 18,
                description = "@140$idx",
                assetId = java.util.UUID.randomUUID(),
            )
            item to app.linkpoint.core.model.InventoryItemPropertiesUpdate(description = "@140$idx")
        }
        val startedCount = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val reachedConcurrency = CompletableDeferred<Unit>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = error("unused")
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = error("unused")
            override suspend fun deleteFolder(folderId: String): Boolean = error("unused")
            override suspend fun deleteItem(itemId: String): Boolean = error("unused")
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = error("unused")
            override suspend fun updateItemPropertiesWithVersions(
                itemId: String,
                update: app.linkpoint.core.model.InventoryItemPropertiesUpdate,
            ): AisMutationResult<String> {
                val _ = startedCount.incrementAndGet()
                val cur = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(cur, ::maxOf)
                if (cur >= maxConcurrency) {
                    val _ = reachedConcurrency.complete(Unit)
                }
                return try {
                    delay(5_000)
                    AisMutationResult(itemId, emptyMap(), usedAis = true)
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }
        }

        val repo = InventoryRepository(ais, udpDataSource)
        val cancelledObserved = AtomicBoolean(false)
        val job = launch(liveIoTestDispatcher()) {
            try {
                val _ = repo.updateItemsPropertiesWithVersions(updates, maxConcurrency = maxConcurrency)
            } catch (e: CancellationException) {
                cancelledObserved.set(true)
                throw e
            }
        }

        reachedConcurrency.await()
        job.cancelAndJoin()

        assertTrue("Expected CancellationException to propagate", cancelledObserved.get())
        assertEquals(maxConcurrency, peakInFlight.get())
        assertEquals(maxConcurrency, startedCount.get())
        assertTrue("Expected no UDP fallback after cancellation", udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testDeleteItemsWithVersionsDirectUdpPartialFailureThrowsPartialBatchDeleteException() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val id0 = "22222222-2222-4222-8222-222222222200"
        val id1 = "22222222-2222-4222-8222-222222222201"
        val id2 = "22222222-2222-4222-8222-222222222202"
        val failUuid = java.util.UUID.fromString(id1)
        val mutatedFolders = mutableListOf<String>()

        val partialUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID) {
                if (itemId == failUuid) {
                    throw IllegalStateException("UDP circuit dropped")
                }
            }
        }
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = partialUdpSender),
            onUdpFolderMutated = { mutatedFolders += it },
        )

        try {
            val _ = repo.deleteItemsWithVersions(listOf(id0, id1, id2), parentFolderId = folderId)
            fail("Expected PartialBatchDeleteException on mid-batch UDP failure")
        } catch (e: PartialBatchDeleteException) {
            assertEquals(listOf(true, false, true), e.partialResult.value)
            assertFalse(e.partialResult.usedAis)
            assertTrue(e.partialResult.updatedCategoryVersions.isEmpty())
            assertEquals(setOf(1), e.failedIndices)
            assertTrue(e.firstError is IllegalStateException)
            assertEquals("UDP circuit dropped", e.firstError.message)
        }
        assertEquals(listOf(folderId, folderId), mutatedFolders)
    }

    @Test
    fun testDeleteItemsWithVersionsDirectUdpTotalFailureThrowsRawExceptionWithoutFolderMutation() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val id0 = "22222222-2222-4222-8222-222222222210"
        val id1 = "22222222-2222-4222-8222-222222222211"
        val mutatedFolders = mutableListOf<String>()

        val failingUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID): Unit = throw IllegalStateException("UDP circuit offline")
        }
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = failingUdpSender),
            onUdpFolderMutated = { mutatedFolders += it },
        )

        try {
            val _ = repo.deleteItemsWithVersions(listOf(id0, id1), parentFolderId = folderId)
            fail("Expected raw IllegalStateException on total UDP failure")
        } catch (e: PartialBatchDeleteException) {
            fail("Total UDP failure must not wrap in PartialBatchDeleteException: $e")
        } catch (e: IllegalStateException) {
            assertEquals("UDP circuit offline", e.message)
        }
        assertTrue("Total UDP failure must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }

    @Test
    fun testDeleteItemsWithVersionsDirectUdpPropagatesCancellationException() = runBlocking {
        val folderId = "11111111-1111-4111-8111-111111111111"
        val id0 = "22222222-2222-4222-8222-222222222220"
        val id1 = "22222222-2222-4222-8222-222222222221"
        val cancelUuid = java.util.UUID.fromString(id1)

        val cancellingUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) = Unit
            override fun removeFolder(folderId: java.util.UUID) = Unit
            override fun purgeFolder(folderId: java.util.UUID) = Unit
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) = Unit
            override fun removeItem(itemId: java.util.UUID) {
                if (itemId == cancelUuid) {
                    throw CancellationException("cancelled mid-batch")
                }
            }
        }
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = cancellingUdpSender),
        )

        var caughtCancellation: CancellationException? = null
        try {
            val _ = repo.deleteItemsWithVersions(listOf(id0, id1), parentFolderId = folderId)
            fail("Expected CancellationException to propagate")
        } catch (e: CancellationException) {
            caughtCancellation = e
        }
        assertEquals("cancelled mid-batch", caughtCancellation?.message)
    }

    @Test
    fun createLinksWithVersionsRecoversFromHttp404ViaUdpAndOpensBreakerWhenConfirmed() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val target1 = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val target2 = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val target3 = UUID.fromString("00000000-0000-4000-8000-000000000003")
        val udpLink1 = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val udpLink2 = UUID.fromString("00000000-0000-4000-8000-000000001002")
        val udpLink3 = UUID.fromString("00000000-0000-4000-8000-000000001003")
        val linkIdsByTarget = mapOf(
            target1 to udpLink1.toString(),
            target2 to udpLink2.toString(),
            target3 to udpLink3.toString(),
        )

        var aisCalls = 0
        val aisClient = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                aisCalls++
                AisHttpResponse(404, "Not Found")
            },
            capabilityUrl = "https://grid.example/ais",
            maxLinksPerBatch = 2,
        )
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? = linkIdsByTarget[targetId]
        }
        // Simulate FetchInventoryDescendents2 cap also failing during a cap outage.
        val failingReconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = throw java.io.IOException("FetchInventoryDescendents2 cap also returned 404")
        }
        val udp = UdpInventoryDataSource(packetSender = udpSender)
        val mutatedFolders = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = aisClient,
            udpDataSource = udp,
            onUdpFolderMutated = { mutatedFolders += it },
            folderReconciler = failingReconciler,
        )

        val requests = listOf(
            AisLinkRequest(targetId = target1.toString(), name = "Shirt"),
            AisLinkRequest(targetId = target2.toString(), name = "Pants"),
            AisLinkRequest(targetId = target3.toString(), name = "Boots"),
        )
        val result = repo.createLinksWithVersions(cofUuid.toString(), requests)

        assertEquals("Chunk 2 must route directly to UDP after chunk 1 404 fallback", 1, aisCalls)
        assertFalse(result.usedAis)
        assertEquals(listOf(udpLink1.toString(), udpLink2.toString(), udpLink3.toString()), result.value)
        assertEquals(3, udp.operationLog.size)
        assertEquals(List(3) { cofUuid.toString() }, mutatedFolders)
        assertTrue("Confirmed UDP recovery after AIS 404 must open AIS circuit breaker", repo.isAisDisabled)
    }

    @Test
    fun createLinksWithVersionsAfterTransientFaultThen404ReconcilesAndFailsClosed() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val target1 = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val target2 = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val committedLink1 = UUID.fromString("00000000-0000-4000-8000-000000002001")
        val udpLink2 = UUID.fromString("00000000-0000-4000-8000-000000002002")
        val requests = listOf(
            AisLinkRequest(targetId = target1.toString(), name = "Shirt"),
            AisLinkRequest(targetId = target2.toString(), name = "Pants"),
        )

        // 1. When reconciliation succeeds, already-committed link1 is not duplicated and only link2 replays over UDP.
        var attempts = 0
        val aisWithRetry404 = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                attempts++
                if (attempts == 1) {
                    AisHttpResponse(503, "Service Unavailable")
                } else {
                    AisHttpResponse(404, "Not Found")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            baseBackoffMs = 1L,
            delayFn = {},
            jitterFraction = { 0.0 },
        )
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? = if (targetId == target2) udpLink2.toString() else null
        }
        val reconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot(
                items = listOf(
                    app.linkpoint.core.model.InventoryItem(
                        id = committedLink1,
                        parentId = cofUuid,
                        name = "Shirt",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = target1,
                    ),
                ),
            )
        }
        val udp1 = UdpInventoryDataSource(packetSender = udpSender)
        val repo1 = InventoryRepository(aisWithRetry404, udp1, folderReconciler = reconciler)
        val res = repo1.createLinksWithVersions(cofUuid.toString(), requests)
        assertEquals(listOf(committedLink1.toString(), udpLink2.toString()), res.value)
        assertEquals("Only missing link2 must replay over UDP", 1, udp1.operationLog.size)
        assertTrue(udp1.operationLog[0].contains("targetId=$target2"))

        // 2. When reconciliation fails after a transient-fault-then-404, must fail closed without UDP replay.
        var attempts2 = 0
        val aisWithRetry404FailClosed = AisClient(
            transport = FakeAisTransport { _, _, _, _ ->
                attempts2++
                if (attempts2 == 1) {
                    AisHttpResponse(503, "Service Unavailable")
                } else {
                    AisHttpResponse(404, "Not Found")
                }
            },
            capabilityUrl = "https://grid.example/ais",
            baseBackoffMs = 1L,
            delayFn = {},
            jitterFraction = { 0.0 },
        )
        val udp2 = UdpInventoryDataSource(packetSender = udpSender)
        val repo2 = InventoryRepository(aisWithRetry404FailClosed, udp2, folderReconciler = null)
        try {
            val _ = repo2.createLinksWithVersions(cofUuid.toString(), requests)
            fail("Expected AisHttpException(404) when post-retry 404 cannot be reconciled")
        } catch (e: AisHttpException) {
            assertEquals(404, e.statusCode)
            assertTrue(e.afterTransientFault)
        }
        assertTrue("Post-retry 404 without reconciler must fail closed without UDP replay", udp2.operationLog.isEmpty())
    }

    @Test
    fun createLinkAndCreateLinksPropagatePermanentFailureWhenUdpRejectsAfter404AndNeverFallbackOn400() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val missingTarget = UUID.fromString("00000000-0000-4000-8000-000000009999")

        val ais404 = AisClient(
            transport = FakeAisTransport { _, _, _, _ -> AisHttpResponse(404, "Target item not found") },
            capabilityUrl = "https://grid.example/ais",
        )
        val rejectingUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String = throw java.io.IOException("Simulator rejected inventory link for $targetId")
        }
        val repo404 = InventoryRepository(ais404, UdpInventoryDataSource(packetSender = rejectingUdpSender))

        // Single createLinkWithVersions propagates UDP rejection with AIS 404 suppressed and keeps breaker closed.
        try {
            val _ = repo404.createLinkWithVersions(cofUuid.toString(), missingTarget.toString(), name = "Deleted Item")
            fail("Expected IOException when UDP also rejects after AIS 404")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("Simulator rejected inventory link"))
            assertTrue(
                "Original AIS 404 must be attached as suppressed",
                e.suppressed.any { it is AisHttpException && it.statusCode == 404 },
            )
        }
        assertFalse("Permanent failure where UDP also rejected must not open AIS breaker", repo404.isAisDisabled)

        // Batch createLinksWithVersions also propagates UDP rejection without opening breaker.
        try {
            val _ = repo404.createLinksWithVersions(
                cofUuid.toString(),
                listOf(AisLinkRequest(targetId = missingTarget.toString(), name = "Deleted Item")),
            )
            fail("Expected IOException when UDP also rejects batch link after AIS 404")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("Simulator rejected inventory link"))
            assertTrue(e.suppressed.any { it is AisHttpException && it.statusCode == 404 })
        }
        assertFalse(repo404.isAisDisabled)

        // HTTP 400 Bad Request must still propagate directly without UDP fallback.
        val ais400 = AisClient(
            transport = FakeAisTransport { _, _, _, _ -> AisHttpResponse(400, "Bad Request") },
            capabilityUrl = "https://grid.example/ais",
        )
        val udp400 = UdpInventoryDataSource()
        val repo400 = InventoryRepository(ais400, udp400)
        try {
            val _ = repo400.createLinksWithVersions(
                cofUuid.toString(),
                listOf(AisLinkRequest(targetId = missingTarget.toString(), name = "Bad")),
            )
            fail("Expected AisHttpException(400)")
        } catch (e: AisHttpException) {
            assertEquals(400, e.statusCode)
        }
        assertTrue("HTTP 400 must not fall back to UDP", udp400.operationLog.isEmpty())
    }

    @Test
    fun createLinksWithVersionsTracksPerEntryProvenanceAcrossAisThenUdpChunks() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val requests = (1..55).map { i ->
            AisLinkRequest(targetId = UUID(0L, i.toLong()).toString(), name = "Item $i")
        }
        val chunk1Ids: List<String?> = (1..49).map { i -> UUID(1L, i.toLong()).toString() } + listOf(null)
        var chunkCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    return AisMutationResult(
                        value = chunk1Ids,
                        categoryVersions = mapOf(folderId to 10),
                        usedAis = true,
                    )
                }
                throw AisHttpException(410, "Capability gone")
            }
        }
        val repo = InventoryRepository(ais, udpDataSource)

        val result = repo.createLinksWithVersions(cofUuid.toString(), requests)

        assertEquals(2, chunkCalls)
        assertFalse("Aggregate usedAis must remain false when any chunk used UDP", result.usedAis)
        assertEquals(55, result.value.size)
        assertEquals(55, result.entryUsedAis.size)
        assertEquals(List(50) { true }, result.entryUsedAis.subList(0, 50))
        assertEquals(List(5) { false }, result.entryUsedAis.subList(50, 55))
        assertTrue("Null AIS entry in chunk 1 must keep AIS provenance", result.usedAisAt(49))
        assertFalse("UDP fallback entry in chunk 2 must have UDP provenance", result.usedAisAt(50))
        assertEquals(5, udpDataSource.operationLog.size)
    }

    @Test
    fun createLinksWithVersionsTracksPerEntryProvenanceForIntraChunkReconciliationAndUdpFallback() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")

        // Case 1: SERVICE_FAULT (503) reconciles indices 0, 2, 4 from snapshot and replays 1, 3 over UDP.
        val sfRequests = (1..5).map { i ->
            AisLinkRequest(targetId = UUID(0L, i.toLong()).toString(), name = "SF $i")
        }
        val sfAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> = throw AisHttpException(503, "Service Unavailable")
        }
        val sfReconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot(
                items = listOf(1, 3, 5).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = UUID(10L, i.toLong()),
                        parentId = cofUuid,
                        name = "SF $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, i.toLong()),
                    )
                },
            )
        }
        val sfUdp = UdpInventoryDataSource()
        val sfResult = InventoryRepository(sfAis, sfUdp, folderReconciler = sfReconciler)
            .createLinksWithVersions(cofUuid.toString(), sfRequests)

        assertFalse(sfResult.usedAis)
        assertEquals(listOf(true, false, true, false, true), sfResult.entryUsedAis)
        assertEquals(2, sfUdp.operationLog.size)

        // Case 2: HTTP 404 reconciles indices 0, 3 from snapshot and replays 1, 2 over UDP.
        val notFoundRequests = (1..4).map { i ->
            AisLinkRequest(targetId = UUID(0L, 100L + i).toString(), name = "NF $i")
        }
        val notFoundAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> = throw AisHttpException(404, "Not Found")
        }
        val notFoundReconciler = object : FolderReconciler {
            override fun snapshotFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot()
            override suspend fun refreshFolder(folderId: String): FolderReconciliationSnapshot = FolderReconciliationSnapshot(
                items = listOf(1, 4).map { i ->
                    app.linkpoint.core.model.InventoryItem(
                        id = UUID(20L, i.toLong()),
                        parentId = cofUuid,
                        name = "NF $i",
                        assetType = 24,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, 100L + i),
                    )
                },
            )
        }
        val notFoundUdp = UdpInventoryDataSource()
        val notFoundResult = InventoryRepository(notFoundAis, notFoundUdp, folderReconciler = notFoundReconciler)
            .createLinksWithVersions(cofUuid.toString(), notFoundRequests)

        assertFalse(notFoundResult.usedAis)
        assertEquals(listOf(true, false, false, true), notFoundResult.entryUsedAis)
        assertEquals(2, notFoundUdp.operationLog.size)
    }

    @Test
    fun createLinksWithVersionsIncludesPerEntryProvenanceInPartialBatchException() = runBlocking {
        val cofUuid = UUID.fromString("00000000-0000-4000-8000-000000000c0f")
        val requests = (1..55).map { i ->
            AisLinkRequest(targetId = UUID(0L, i.toLong()).toString(), name = "Item $i")
        }
        val chunk1Ids: List<String?> = listOf(null) + (2..50).map { i -> UUID(1L, i.toLong()).toString() }
        var chunkCalls = 0
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    return AisMutationResult(
                        value = chunk1Ids,
                        categoryVersions = mapOf(folderId to 7),
                        usedAis = true,
                    )
                }
                throw AisHttpException(410, "Capability gone")
            }
        }
        var udpCalls = 0
        val partialFailingSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? {
                udpCalls++
                if (udpCalls == 3) {
                    throw java.io.IOException("UDP link rejected on 3rd fallback item")
                }
                return null
            }
        }
        val repo = InventoryRepository(ais, UdpInventoryDataSource(packetSender = partialFailingSender))

        try {
            val _ = repo.createLinksWithVersions(cofUuid.toString(), requests)
            fail("Expected PartialBatchCreateLinksException")
        } catch (e: PartialBatchCreateLinksException) {
            assertEquals(52, e.partialResult.value.size)
            assertEquals(52, e.partialResult.entryUsedAis.size)
            assertFalse(e.partialResult.usedAis)
            assertEquals(List(50) { true }, e.partialResult.entryUsedAis.subList(0, 50))
            assertEquals(List(2) { false }, e.partialResult.entryUsedAis.subList(50, 52))
            assertTrue("Out-of-bounds index must fail closed as AIS", e.partialResult.usedAisAt(52))
            assertEquals((52 until 55).toSet(), e.failedIndices)
        }
    }

    @Test
    fun moveFolderToTrashViaUdpBypassesHealthyAisAndNotifiesMutatedFolders() {
        val folderId = UUID.randomUUID()
        val parentId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        var aisMoveCalled = false
        var aisDeleteCalled = false
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                aisMoveCalled = true
                return folderId
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean {
                aisDeleteCalled = true
                return true
            }
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }
        val movedViaUdp = mutableListOf<Pair<UUID, UUID>>()
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) {
                movedViaUdp += folderId to targetFolderId
            }
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
        }
        val mutatedFolders = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = UdpInventoryDataSource(packetSender = sender),
            onUdpFolderMutated = { mutatedFolders += it },
        )

        val result = repo.moveFolderToTrashViaUdp(
            folderId = folderId.toString(),
            trashFolderId = trashId.toString(),
            sourceParentFolderId = parentId.toString(),
        )

        assertEquals(folderId.toString(), result)
        assertFalse("moveFolderToTrashViaUdp must bypass AIS moveCategory", aisMoveCalled)
        assertFalse("moveFolderToTrashViaUdp must never call AIS deleteFolder", aisDeleteCalled)
        assertEquals(listOf(folderId to trashId), movedViaUdp)
        assertEquals(listOf(parentId.toString(), trashId.toString()), mutatedFolders)
    }
}
