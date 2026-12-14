package app.linkpoint.core.inventory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class InventoryRepositoryTest {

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

        val copyResult = repository.copyCategory("folder-1", "folder-2")
        assertEquals("ais-copied-folder-1", copyResult)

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
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String): String {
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
    fun testBroadenedHttpErrorsAndIoExceptionFallbackPerRequestWithoutDisablingAis() = runBlocking {
        val fallbackTriggers = listOf<Pair<String, () -> Nothing>>(
            "AisCapabilityUnavailableException" to { throw AisCapabilityUnavailableException(405, "Method Not Allowed") },
            "HTTP 400" to { throw AisHttpException(400, "Bad Request") },
            "HTTP 404" to { throw AisHttpException(404, "Not Found") },
            "HTTP 405" to { throw AisHttpException(405, "Method Not Allowed") },
            "HTTP 410" to { throw AisHttpException(410, "Gone") },
            "HTTP 415" to { throw AisHttpException(415, "Unsupported Media Type") },
            "HTTP 500" to { throw AisHttpException(500, "Internal Server Error") },
            "HTTP 501" to { throw AisHttpException(501, "Not Implemented") },
            "HTTP 503" to { throw AisHttpException(503, "Service Unavailable") },
            "IOException" to { throw java.io.IOException("Connection reset") },
        )

        for ((label, failure) in fallbackTriggers) {
            var aisCalls = 0
            val udp = UdpInventoryDataSource()
            val singleFailureAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                    aisCalls++
                    failure()
                }
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                    aisCalls++
                    return "ais-created-$name"
                }
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean = true
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }
            val repository = InventoryRepository(singleFailureAis, udp)

            // First call hits AIS, fails, and falls back to UDP for this request only.
            assertEquals("folder-1", repository.moveCategory("folder-1", "folder-2"))
            assertEquals("$label should attempt AIS once", 1, aisCalls)
            assertFalse("$label must not permanently disable AIS", repository.isAisDisabled)
            assertEquals(1, udp.operationLog.size)

            // Next mutation still attempts AIS and succeeds without touching UDP.
            assertEquals("ais-created-Sub", repository.createFolder("folder-1", "Sub", -1))
            assertEquals("$label must still attempt AIS on the next mutation", 2, aisCalls)
            assertEquals(1, udp.operationLog.size)

            // resetAisFallback remains callable and leaves AIS active.
            repository.resetAisFallback()
            assertFalse(repository.isAisDisabled)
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
    fun testDeleteItemsWithVersionsIsolates404And410PerItemAndPreservesSiblingVersions() = runBlocking {
        for (staleStatus in listOf(404, 410)) {
            val localUdp = UdpInventoryDataSource()
            val aisDeleted = java.util.concurrent.CopyOnWriteArrayList<String>()
            val ais = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-moved-$folderId"
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
                override suspend fun deleteFolder(folderId: String): Boolean = true
                override suspend fun deleteItem(itemId: String): Boolean = deleteItemWithVersions(itemId).value
                override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                    if (itemId == "item-stale") {
                        throw AisHttpException(staleStatus, "HTTP $staleStatus")
                    }
                    kotlinx.coroutines.delay(15)
                    aisDeleted += itemId
                    val ver = when (itemId) {
                        "item-1" -> 10
                        "item-3" -> 12
                        else -> 11
                    }
                    return AisMutationResult(
                        value = true,
                        categoryVersions = mapOf("cof-folder" to ver),
                        usedAis = true,
                    )
                }
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            }

            val repository = InventoryRepository(ais, localUdp)
            val result = repository.deleteItemsWithVersions(
                itemIds = listOf("item-1", "item-stale", "item-3"),
                maxConcurrency = 6,
                parentFolderId = "cof-folder",
            )

            assertEquals(listOf(true, true, true), result.value)
            assertTrue("usedAis must remain true when sibling items succeeded over AISv3", result.usedAis)
            assertEquals(mapOf("cof-folder" to 12), result.updatedCategoryVersions)
            assertEquals(setOf("item-1", "item-3"), aisDeleted.toSet())
            assertFalse("UDP delete must never be replayed for item-1", localUdp.operationLog.any { it.contains("item-1") })
            assertFalse("UDP delete must never be replayed for item-3", localUdp.operationLog.any { it.contains("item-3") })
            assertEquals(listOf("UDP:RemoveInventoryItem(itemId=item-stale)"), localUdp.operationLog)
            assertFalse("Per-item HTTP $staleStatus must not disable AISv3", repository.isAisDisabled)

            // Subsequent mutation still uses AISv3.
            assertEquals("ais-moved-cof-folder", repository.moveCategory("cof-folder", "root"))
        }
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
    fun testDeleteItemsWithVersionsIsolatesPerItemFailuresAndPreservesCategoryVersions() = runBlocking {
        val failureCases = listOf<Pair<String, () -> Nothing>>(
            "HTTP 404" to { throw AisHttpException(404, "Not Found") },
            "IOException" to { throw java.io.IOException("Connection reset") },
        )

        for ((label, item2Failure) in failureCases) {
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

                    "item-2" -> item2Failure()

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

            assertEquals("$label: all 3 deletes should complete", listOf(true, true, true), result.value)
            assertEquals(
                "$label: UDP delete must run only for failed item-2",
                listOf("UDP:RemoveInventoryItem(itemId=item-2)"),
                udp.operationLog,
            )
            assertEquals(
                "$label: updatedCategoryVersions from items 1 and 3 must be preserved",
                mapOf("cof" to 12, "extra" to 4),
                result.updatedCategoryVersions,
            )
            assertFalse("$label: transient per-item failure must keep AIS enabled", repository.isAisDisabled)
            assertEquals(listOf("cof"), mutatedFolders)
        }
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
    fun testFallbackToUdpOnHttp400And415() = runBlocking {
        for (status in listOf(400, 415)) {
            val localUdp = UdpInventoryDataSource()
            val rejectingAis = object : AisOperations {
                override suspend fun copyCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun moveCategory(folderId: String, targetFolderId: String): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun renameFolder(folderId: String, newName: String): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun renameItem(itemId: String, newName: String): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun moveItem(itemId: String, targetFolderId: String, newName: String): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun createLink(
                    folderId: String,
                    targetId: String,
                    assetType: Int,
                    invType: Int,
                    name: String,
                    description: String,
                ): String = throw AisHttpException(status, "HTTP $status")
                override suspend fun deleteFolder(folderId: String): Boolean = throw AisHttpException(status, "HTTP $status")
                override suspend fun deleteItem(itemId: String): Boolean = throw AisHttpException(status, "HTTP $status")
                override suspend fun postInventory(folderId: String, jsonPayload: String): String = throw AisHttpException(status, "HTTP $status")
            }

            val repository = InventoryRepository(rejectingAis, localUdp)
            assertEquals("udp-folder-Fallback-folder-1", repository.createFolder("folder-1", "Fallback", -1))
            assertEquals("folder-1", repository.moveCategory("folder-1", "folder-2"))
            assertEquals("folder-1", repository.renameFolder("folder-1", "root", "Renamed", -1))
            assertEquals("item-1", repository.moveItem("item-1", "folder-2", "Moved"))
            assertNull(repository.createLink("cof-1", "target-1", name = "Link"))
            assertEquals(5, localUdp.operationLog.size)
        }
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
            OkHttpAisTransport { _, _, _, _ -> throw AssertionError("copyCategory must not hit transport") },
            "http://grid.example/ais",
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
            OkHttpAisTransport { _, _, _, _ -> AisHttpResponse(200, "{}") },
            "http://grid.example/ais",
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
            OkHttpAisTransport { _, _, _, _ -> aisResponses.removeFirst() },
            "http://grid.example/ais",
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
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String): String? = senderResults.removeFirst()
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
            OkHttpAisTransport { _, _, _, _ ->
                aisCalls++
                throw AssertionError("copyItem must not invoke AIS transport")
            },
            "http://grid.example/ais",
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
            override suspend fun copyItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String): String? = aisSenderResults.removeFirst()
            override fun removeItem(itemId: java.util.UUID) = Unit
        }
        val aisRepo = InventoryRepository(aisClient, UdpInventoryDataSource(packetSender = aisUdpSender))
        repeat(4) {
            assertNull(aisRepo.copyItem(itemUuid, folderUuid))
        }
        assertEquals(serverCopyUuid, aisRepo.copyItem(itemUuid, folderUuid))
        assertEquals(0, aisCalls)
    }
}
