package app.linkpoint.core.inventory

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class InventoryLinkManagerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val outfitSummerId = UUID.fromString("00000000-0000-4000-8000-000000000049")
    private val outfitClubId = UUID.fromString("00000000-0000-4000-8000-000000000050")
    private val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val libOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000105")
    private val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

    private val sourceBody = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000010"),
        parentId = clothingId,
        name = "Maitreya LaraX Body v5.3",
        assetType = InventoryLinkScanner.ASSET_CLOTHING,
        invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
        description = "Old body",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000010"),
        flags = 4, // Shirt (stackable)
    )

    private val replacementBody = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
        parentId = clothingId,
        name = "Maitreya LaraX Body v5.4",
        assetType = InventoryLinkScanner.ASSET_CLOTHING,
        invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
        description = "Updated body",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000011"),
        flags = 4,
    )

    private fun baseFolders(): Map<UUID, InventoryFolder> = mapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
        clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
        cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        outfitSummerId to InventoryFolder(outfitSummerId, myOutfitsId, "Summer Casual Outfit", 47, 1),
        outfitClubId to InventoryFolder(outfitClubId, myOutfitsId, "Club Neon Outfit", 47, 1),
        libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
        libOutfitsId to InventoryFolder(libOutfitsId, libRootId, "Starter Outfits", 47, 1),
    )

    private fun makeLink(
        id: UUID,
        parentId: UUID,
        targetId: UUID?,
        name: String = "Link",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
        description: String = "",
        ownerId: UUID = UUID(0L, 0L),
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
        description = description,
        assetId = targetId,
        ownerId = ownerId,
    )

    private open inner class FakeAis : AisOperations {
        val log = mutableListOf<String>()
        val createdRequests = mutableListOf<Pair<String, AisLinkRequest>>()
        val deletedIds = mutableListOf<String>()

        override suspend fun copyCategory(folderId: String, targetFolderId: String): String = "copied"
        override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "moved"
        override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = "folder"
        override suspend fun deleteFolder(folderId: String): Boolean = true
        override suspend fun deleteItem(itemId: String): Boolean {
            log += "delete:$itemId"
            deletedIds += itemId
            return true
        }

        override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
            log += "delete:$itemId"
            deletedIds += itemId
            return AisMutationResult(value = true, categoryVersions = mapOf(outfitSummerId.toString() to 2), usedAis = true)
        }

        override suspend fun postInventory(folderId: String, jsonPayload: String): String = "posted"

        override suspend fun createLinksWithVersions(
            folderId: String,
            links: List<AisLinkRequest>,
        ): AisMutationResult<List<String?>> {
            log += "create:$folderId:${links.size}"
            val ids = links.map { req ->
                createdRequests += folderId to req
                UUID.randomUUID().toString()
            }
            return AisMutationResult(value = ids, categoryVersions = mapOf(folderId to 3), usedAis = true)
        }
    }

    @Test
    fun findAllLinksFindsItemLinksFolderLinksAndBreadcrumbs() {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Maitreya LaraX Body v5.3",
            description = "@401",
        )
        val cofLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = cofId,
            targetId = sourceBody.id,
            name = "Maitreya LaraX Body v5.3",
        )
        val folderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody),
                outfitSummerId to listOf(summerLink),
                cofId to listOf(cofLink),
                outfitClubId to listOf(folderLink),
            ),
            loaded = baseFolders().keys,
        )

        val itemMatches = InventoryLinkScanner.findAllLinks(state, sourceBody.id)
        assertEquals(2, itemMatches.size)
        // Mutable outfit link sorts before COF link.
        assertEquals(summerLink.id, itemMatches[0].linkItem.id)
        assertEquals("My Outfits / Summer Casual Outfit", itemMatches[0].folderBreadcrumb)
        assertTrue(itemMatches[0].isInMyOutfits)
        assertTrue(itemMatches[0].preservesWearableLayerOrder)
        assertTrue(itemMatches[0].isMutableInBulk)

        assertEquals(cofLink.id, itemMatches[1].linkItem.id)
        assertTrue(itemMatches[1].isInCurrentOutfit)
        assertFalse(itemMatches[1].isMutableInBulk)

        val folderMatches = InventoryLinkScanner.findAllLinks(state, clothingId)
        assertEquals(1, folderMatches.size)
        assertEquals(folderLink.id, folderMatches[0].linkItem.id)
        assertEquals("My Outfits / Club Neon Outfit", folderMatches[0].folderBreadcrumb)
    }

    @Test
    fun findBrokenLinksRespectsPartialCrawlGuardrailAndScopeFilter() {
        val missingTargetId = UUID.fromString("99999999-0000-4000-8000-000000000099")
        val missingFolderId = UUID.fromString("99999999-0000-4000-8000-000000000098")
        val cycleAId = UUID.fromString("30000000-0000-4000-8000-000000000010")
        val cycleBId = UUID.fromString("30000000-0000-4000-8000-000000000011")

        val unresolvedInOutfit = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = missingTargetId,
            name = "Possibly Unloaded Item",
        )
        val zeroTargetInOutfit = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitSummerId,
            targetId = UUID(0L, 0L),
            name = "Zero UUID Link",
        )
        val selfCycleInClothing = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = clothingId,
            targetId = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            name = "Self Cycle Link",
        )
        val cycleA = makeLink(cycleAId, outfitClubId, cycleBId, "Cycle A")
        val cycleB = makeLink(cycleBId, outfitClubId, cycleAId, "Cycle B")
        val brokenFolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = clothingId,
            targetId = missingFolderId,
            name = "Missing Folder Shortcut",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = baseFolders(),
            items = mapOf(
                outfitSummerId to listOf(unresolvedInOutfit, zeroTargetInOutfit),
                outfitClubId to listOf(cycleA, cycleB),
                clothingId to listOf(selfCycleInClothing, brokenFolderLink),
            ),
            loaded = setOf(rootId, outfitSummerId, outfitClubId), // Partial crawl!
        )

        // Partial crawl: unresolved non-zero targets MUST NOT be marked broken.
        val partialAll = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.ALL_INVENTORY, isCrawlComplete = false)
        val partialIds = partialAll.map { it.linkItem.id }.toSet()
        assertFalse(unresolvedInOutfit.id in partialIds)
        assertFalse(brokenFolderLink.id in partialIds)
        assertTrue(zeroTargetInOutfit.id in partialIds)
        assertTrue(selfCycleInClothing.id in partialIds)
        assertTrue(cycleAId in partialIds)
        assertTrue(cycleBId in partialIds)

        // Complete crawl + MY_OUTFITS scope: excludes clothingId entries, includes outfit unresolved.
        val completeOutfits = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.MY_OUTFITS, isCrawlComplete = true)
        val completeOutfitIds = completeOutfits.map { it.linkItem.id }.toSet()
        assertTrue(unresolvedInOutfit.id in completeOutfitIds)
        assertTrue(zeroTargetInOutfit.id in completeOutfitIds)
        assertTrue(cycleAId in completeOutfitIds)
        assertFalse(selfCycleInClothing.id in completeOutfitIds)
        assertFalse(brokenFolderLink.id in completeOutfitIds)

        // Complete crawl + ALL_INVENTORY scope: includes all 6 broken links.
        val completeAll = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.ALL_INVENTORY, isCrawlComplete = true)
        assertEquals(6, completeAll.size)
    }

    @Test
    fun replaceLinksSkipsCofAndLibraryPreservesBomLayerOrderAndCreatesBeforeDeleting() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            description = "@402",
        )
        val cofLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = cofId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            description = "@400",
        )
        val libLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = libOutfitsId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            ownerId = libOwnerId,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to listOf(summerLink),
                cofId to listOf(cofLink),
                libOutfitsId to listOf(libLink),
            ),
            loaded = baseFolders().keys,
        )

        val fakeAis = FakeAis()
        val appliedVersions = mutableMapOf<String, Int>()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            onApplyCategoryVersions = { appliedVersions.putAll(it) },
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(summerLink, cofLink, libLink),
            replacementTarget = replacementBody,
        )

        assertEquals(1, result.succeededCount)
        assertEquals(2, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)

        // Create MUST happen before Delete.
        assertEquals(listOf("create:$outfitSummerId:1", "delete:${summerLink.id}"), fakeAis.log)
        // BoM @402 description MUST be preserved.
        assertEquals(1, fakeAis.createdRequests.size)
        assertEquals(replacementBody.id.toString(), fakeAis.createdRequests[0].second.targetId)
        assertEquals("@402", fakeAis.createdRequests[0].second.description)
        // COF and Library links MUST never be deleted.
        assertEquals(listOf(summerLink.id.toString()), fakeAis.deletedIds)
        assertTrue(appliedVersions.isNotEmpty())
    }

    @Test
    fun partialCreateFailurePreservesOldLinksWhoseReplacementFailed() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 1",
        )
        val link2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 2",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1, link2)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                log += "create:$folderId:${links.size}"
                // First link succeeded, second failed (null ID).
                return AisMutationResult(
                    value = listOf(UUID.randomUUID().toString(), null),
                    categoryVersions = mapOf(folderId to 4),
                    usedAis = true,
                )
            }
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(link1, link2),
            replacementTarget = replacementBody,
        )

        assertEquals(1, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        // Only link1 (whose replacement succeeded) may be deleted; link2 MUST be preserved!
        assertEquals(listOf(link1.id.toString()), fakeAis.deletedIds)
    }

    @Test
    fun replaceLinksRejectsInvalidAisLinkIdsWithoutDeletingOriginals() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000011"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link Null UUID",
        )
        val link2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000012"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link Folder ID",
        )
        val link3 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000013"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link Target ID",
        )
        val link4 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000014"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link Malformed ID",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1, link2, link3, link4)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                log += "create:$folderId:${links.size}"
                return AisMutationResult(
                    value = listOf(
                        Messages.NULL_UUID.toString(),
                        outfitSummerId.toString(),
                        replacementBody.id.toString(),
                        "not-a-uuid",
                    ),
                    categoryVersions = mapOf(folderId to 4),
                    usedAis = true,
                )
            }
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(link1, link2, link3, link4),
            replacementTarget = replacementBody,
        )

        assertEquals(0, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(4, result.failedCount)
        assertTrue("Original links must never be deleted when AIS returns invalid link IDs", fakeAis.deletedIds.isEmpty())
    }

    @Test
    fun deleteLinksSupportsUdpFallbackAndSkipsCof() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
        )
        val cofLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = cofId,
            targetId = sourceBody.id,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(summerLink), cofId to listOf(cofLink)),
            loaded = baseFolders().keys,
        )

        val udp = UdpInventoryDataSource()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(aisClient = null, udpDataSource = udp),
        )

        val result = coordinator.deleteLinks(state = state, links = listOf(summerLink, cofLink))
        assertEquals(1, result.succeededCount)
        assertEquals(1, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(1, udp.operationLog.size)
        assertTrue(udp.operationLog[0].contains(summerLink.id.toString()))
    }

    @Test
    fun cancellationBetweenFolderChunksStopsRemainingFolders() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
        )
        val clubLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitClubId,
            targetId = sourceBody.id,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(summerLink), outfitClubId to listOf(clubLink)),
            loaded = baseFolders().keys,
        )

        val firstFolderFinished = CompletableDeferred<Unit>()
        val allowSecondFolder = CompletableDeferred<Unit>()
        val fakeAis = object : FakeAis() {
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                val res = super.deleteItemWithVersions(itemId)
                if (itemId == summerLink.id.toString()) {
                    val _ = firstFolderFinished.complete(Unit)
                    allowSecondFolder.await()
                }
                return res
            }
        }

        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 1,
        )

        var capturedResult: LinkBulkOperationResult? = null
        val job = launch {
            capturedResult = coordinator.deleteLinks(
                state = state,
                links = listOf(summerLink, clubLink),
            )
        }
        firstFolderFinished.await()
        job.cancel()
        val _ = allowSecondFolder.complete(Unit)
        job.join()

        // Club link must never have been deleted because the job was cancelled before folder 2.
        assertEquals(listOf(summerLink.id.toString()), fakeAis.deletedIds)
        capturedResult?.let {
            assertTrue(it.cancelled)
        }
    }

    @Test
    fun replaceLinksHandlesPartialBatchDeleteExceptionAndAppliesVersions() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 1",
        )
        val link2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 2",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1, link2)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                if (itemId == link2.id.toString()) {
                    throw IllegalStateException("Delete denied for second link")
                }
                log += "delete:$itemId"
                deletedIds += itemId
                return AisMutationResult(
                    value = true,
                    categoryVersions = mapOf(outfitSummerId.toString() to 9),
                    usedAis = true,
                )
            }
        }
        val appliedVersions = mutableMapOf<String, Int>()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            onApplyCategoryVersions = { appliedVersions.putAll(it) },
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(link1, link2),
            replacementTarget = replacementBody,
        )

        assertEquals(1, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(9, appliedVersions[outfitSummerId.toString()])
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.PARTIAL_DELETE, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Summer Casual Outfit", result.errors[0].folderName)
        assertEquals("Delete denied for second link", result.errors[0].detail)
    }

    @Test
    fun replaceLinksRecordsRemoveOldFailedAndKeepsFolderAffectedAfterCreate() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 1",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = throw IllegalStateException("Server refused old link delete")
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(link1),
            replacementTarget = replacementBody,
        )

        assertEquals(0, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertFalse(result.cancelled)
        // Replacement link was already created in outfitSummerId, so the folder MUST be marked affected.
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.REMOVE_OLD_FAILED, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Summer Casual Outfit", result.errors[0].folderName)
        assertEquals("Server refused old link delete", result.errors[0].detail)
    }

    @Test
    fun replaceLinksCreateFailedSkipsTrailingProgressAndDoesNotMarkFolderAffected() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Summer Link",
        )
        val clubLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitClubId,
            targetId = sourceBody.id,
            name = "Club Link",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(summerLink), outfitClubId to listOf(clubLink)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                if (folderId == outfitSummerId.toString()) {
                    throw IllegalStateException("Create rejected")
                }
                return super.createLinksWithVersions(folderId, links)
            }
        }
        val progressEvents = mutableListOf<LinkBulkProgress>()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 1,
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(summerLink, clubLink),
            replacementTarget = replacementBody,
            onProgress = { progressEvents += it },
        )

        assertEquals(1, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(setOf(outfitClubId), result.affectedFolderIds)
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.CREATE_FAILED, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Create rejected", result.errors[0].detail)
        // Folder 1 emits only pre-folder progress (skips trailing progress on CREATE_FAILED),
        // then Folder 2 emits pre-folder progress with completedFolders=1 and trailing progress with completedFolders=2.
        assertEquals(
            listOf(
                LinkBulkProgress(
                    completedFolders = 0,
                    totalFolders = 2,
                    succeededCount = 0,
                    skippedCount = 0,
                    failedCount = 0,
                    currentFolderName = "Summer Casual Outfit",
                ),
                LinkBulkProgress(
                    completedFolders = 1,
                    totalFolders = 2,
                    succeededCount = 0,
                    skippedCount = 0,
                    failedCount = 1,
                    currentFolderName = "Club Neon Outfit",
                ),
                LinkBulkProgress(
                    completedFolders = 2,
                    totalFolders = 2,
                    succeededCount = 1,
                    skippedCount = 0,
                    failedCount = 1,
                    currentFolderName = "Club Neon Outfit",
                ),
            ),
            progressEvents,
        )
    }

    @Test
    fun deleteLinksHandlesPartialBatchDeleteExceptionMarksFolderAffectedAndAppliesVersions() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 1",
        )
        val link2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Link 2",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1, link2)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                if (itemId == link2.id.toString()) {
                    throw IllegalStateException("Partial delete error")
                }
                log += "delete:$itemId"
                deletedIds += itemId
                return AisMutationResult(
                    value = true,
                    categoryVersions = mapOf(outfitSummerId.toString() to 7),
                    usedAis = true,
                )
            }
        }
        val appliedVersions = mutableMapOf<String, Int>()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            onApplyCategoryVersions = { appliedVersions.putAll(it) },
        )

        val result = coordinator.deleteLinks(
            state = state,
            links = listOf(link1, link2),
        )

        assertEquals(1, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(7, appliedVersions[outfitSummerId.toString()])
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.PARTIAL_DELETE, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Summer Casual Outfit", result.errors[0].folderName)
        assertEquals("Partial delete error", result.errors[0].detail)
    }

    @Test
    fun deleteLinksRecordsDeleteFailedAndOmitsUnaffectedFolders() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Summer Link",
        )
        val clubLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = outfitClubId,
            targetId = sourceBody.id,
            name = "Club Link",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(summerLink), outfitClubId to listOf(clubLink)),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> = when (itemId) {
                summerLink.id.toString() -> throw IllegalStateException("Hard delete failure")
                else -> AisMutationResult(value = false, categoryVersions = emptyMap(), usedAis = true)
            }
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.deleteLinks(
            state = state,
            links = listOf(summerLink, clubLink),
        )

        assertEquals(0, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(2, result.failedCount)
        assertFalse(result.cancelled)
        assertTrue(result.affectedFolderIds.isEmpty())
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.DELETE_FAILED, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Summer Casual Outfit", result.errors[0].folderName)
        assertEquals("Hard delete failure", result.errors[0].detail)
    }

    @Test
    fun buildReplacementLinkRequestRejectsFolderLinkAndLinkTarget() {
        val folderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000051"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val itemLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000052"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            assetType = InventoryLinkScanner.ASSET_LINK,
        )

        var folderLinkRejected = false
        try {
            val _ = InventoryLinkScanner.buildReplacementLinkRequest(folderLink, replacementBody)
        } catch (_: IllegalArgumentException) {
            folderLinkRejected = true
        }
        assertTrue(folderLinkRejected)

        var linkTargetRejected = false
        try {
            val _ = InventoryLinkScanner.buildReplacementLinkRequest(itemLink, itemLink)
        } catch (_: IllegalArgumentException) {
            linkTargetRejected = true
        }
        assertTrue(linkTargetRejected)
    }

    @Test
    fun replaceLinksSkipsAllFolderLinksWithoutCreateOrDeleteCalls() = runTest {
        val folderLink1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000061"),
            parentId = outfitSummerId,
            targetId = clothingId,
            name = "Clothing Folder Link 1",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val folderLink2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000062"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder Link 2",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to listOf(folderLink1),
                outfitClubId to listOf(folderLink2),
            ),
            loaded = baseFolders().keys,
        )

        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(folderLink1, folderLink2),
            replacementTarget = replacementBody,
        )

        assertEquals(0, result.succeededCount)
        assertEquals(2, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertFalse(result.cancelled)
        assertTrue(result.affectedFolderIds.isEmpty())
        assertTrue(fakeAis.log.isEmpty())
        assertTrue(fakeAis.createdRequests.isEmpty())
        assertTrue(fakeAis.deletedIds.isEmpty())
    }

    @Test
    fun replaceLinksWithMixedItemAndFolderLinksSkipsFolderLinksAndReplacesOnlyItemLinks() = runTest {
        val summerItemLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000071"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            assetType = InventoryLinkScanner.ASSET_LINK,
            description = "@403",
        )
        val clubFolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000072"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val cofItemLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000073"),
            parentId = cofId,
            targetId = sourceBody.id,
            name = sourceBody.name,
            assetType = InventoryLinkScanner.ASSET_LINK,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to listOf(summerItemLink),
                outfitClubId to listOf(clubFolderLink),
                cofId to listOf(cofItemLink),
            ),
            loaded = baseFolders().keys,
        )

        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(summerItemLink, clubFolderLink, cofItemLink),
            replacementTarget = replacementBody,
        )

        assertEquals(1, result.succeededCount)
        assertEquals(2, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(1, fakeAis.createdRequests.size)
        assertEquals(outfitSummerId.toString(), fakeAis.createdRequests[0].first)
        assertEquals(InventoryLinkScanner.ASSET_LINK, fakeAis.createdRequests[0].second.assetType)
        assertEquals(listOf(summerItemLink.id.toString()), fakeAis.deletedIds)
    }

    @Test
    fun deleteLinksStillDeletesMutableFolderLinksAndSkipsCofFolderLinks() = runTest {
        val mutableFolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000081"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val cofFolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000082"),
            parentId = cofId,
            targetId = clothingId,
            name = "COF Clothing Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                outfitClubId to listOf(mutableFolderLink),
                cofId to listOf(cofFolderLink),
            ),
            loaded = baseFolders().keys,
        )

        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.deleteLinks(
            state = state,
            links = listOf(mutableFolderLink, cofFolderLink),
        )

        assertEquals(1, result.succeededCount)
        assertEquals(1, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertEquals(setOf(outfitClubId), result.affectedFolderIds)
        assertEquals(listOf(mutableFolderLink.id.toString()), fakeAis.deletedIds)
    }

    @Test
    fun linkMatchAndBrokenLinkEntryRejectBulkMutationWhenInTrash() {
        val sampleLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000090"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
        )
        val mutableMatch = LinkMatch(
            linkItem = sampleLink,
            parentFolderId = outfitSummerId,
            parentFolderName = "Summer Casual Outfit",
            folderBreadcrumb = "My Outfits / Summer Casual Outfit",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            preservesWearableLayerOrder = false,
        )
        assertFalse(mutableMatch.isInTrash)
        assertTrue(mutableMatch.isMutableInBulk)
        assertFalse(mutableMatch.copy(isInTrash = true).isMutableInBulk)

        val deletableBroken = BrokenLinkEntry(
            linkItem = sampleLink,
            missingTargetId = sourceBody.id,
            isFolderLink = false,
            parentFolderId = outfitSummerId,
            parentFolderName = "Summer Casual Outfit",
            folderBreadcrumb = "My Outfits / Summer Casual Outfit",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            reason = BrokenLinkReason.TARGET_MISSING,
        )
        assertFalse(deletableBroken.isInTrash)
        assertTrue(deletableBroken.isDeletableInBulk)
        assertFalse(deletableBroken.copy(isInTrash = true).isDeletableInBulk)
    }

    @Test
    fun findAllLinksAndFindBrokenLinksExcludeTrashRootAndTrashSubfolders() {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val trashSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000015")
        val missingTargetId = UUID.fromString("99999999-0000-4000-8000-000000000099")

        val activeLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000101"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Active Body Link",
        )
        val trashRootLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000102"),
            parentId = trashId,
            targetId = sourceBody.id,
            name = "Trashed Body Link",
        )
        val trashSubfolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000103"),
            parentId = trashSubfolderId,
            targetId = sourceBody.id,
            name = "Trashed Outfit Body Link",
        )
        val trashFolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000104"),
            parentId = trashSubfolderId,
            targetId = clothingId,
            name = "Trashed Folder Link",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
        )
        val activeBrokenLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000105"),
            parentId = outfitSummerId,
            targetId = missingTargetId,
            name = "Active Broken Link",
        )
        val trashRootBrokenLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000106"),
            parentId = trashId,
            targetId = UUID(0L, 0L),
            name = "Trashed Zero Link",
        )
        val trashSubfolderBrokenLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000107"),
            parentId = trashSubfolderId,
            targetId = missingTargetId,
            name = "Trashed Missing Target Link",
        )

        val folders = baseFolders() + mapOf(
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Old Outfit", 47, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody),
                outfitSummerId to listOf(activeLink, activeBrokenLink),
                trashId to listOf(trashRootLink, trashRootBrokenLink),
                trashSubfolderId to listOf(trashSubfolderLink, trashFolderLink, trashSubfolderBrokenLink),
            ),
            loaded = folders.keys,
        )

        val itemMatches = InventoryLinkScanner.findAllLinks(state, sourceBody.id)
        assertEquals(listOf(activeLink.id), itemMatches.map { it.linkItem.id })

        val folderMatches = InventoryLinkScanner.findAllLinks(state, clothingId)
        assertTrue(folderMatches.isEmpty())

        val brokenAllComplete = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.ALL_INVENTORY,
            isCrawlComplete = true,
        )
        assertEquals(listOf(activeBrokenLink.id), brokenAllComplete.map { it.linkItem.id })

        val brokenAllPartial = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.ALL_INVENTORY,
            isCrawlComplete = false,
        )
        assertTrue(brokenAllPartial.isEmpty())
    }

    @Test
    fun replaceLinksAndDeleteLinksSkipTrashRootAndTrashSubfoldersWithZeroRepositoryCalls() = runTest {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val trashSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000015")

        val activeLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000201"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Active Body Link",
        )
        val trashRootLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000202"),
            parentId = trashId,
            targetId = sourceBody.id,
            name = "Trash Root Link",
        )
        val trashSubfolderLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000203"),
            parentId = trashSubfolderId,
            targetId = sourceBody.id,
            name = "Trash Subfolder Link",
        )

        val folders = baseFolders() + mapOf(
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Old Outfit", 47, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to listOf(activeLink),
                trashId to listOf(trashRootLink),
                trashSubfolderId to listOf(trashSubfolderLink),
            ),
            loaded = folders.keys,
        )

        val replaceAis = FakeAis()
        val replaceCoordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(replaceAis, UdpInventoryDataSource()),
        )
        val replaceResult = replaceCoordinator.replaceLinks(
            state = state,
            links = listOf(activeLink, trashRootLink, trashSubfolderLink),
            replacementTarget = replacementBody,
        )

        assertEquals(1, replaceResult.succeededCount)
        assertEquals(2, replaceResult.skippedCount)
        assertEquals(0, replaceResult.failedCount)
        assertEquals(setOf(outfitSummerId), replaceResult.affectedFolderIds)
        assertEquals(listOf(outfitSummerId.toString()), replaceAis.createdRequests.map { it.first })
        assertEquals(listOf(activeLink.id.toString()), replaceAis.deletedIds)

        // Trash-only replace batch makes zero repository calls.
        val trashOnlyReplaceAis = FakeAis()
        val trashOnlyReplaceCoordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(trashOnlyReplaceAis, UdpInventoryDataSource()),
        )
        val trashOnlyReplaceResult = trashOnlyReplaceCoordinator.replaceLinks(
            state = state,
            links = listOf(trashRootLink, trashSubfolderLink),
            replacementTarget = replacementBody,
        )
        assertEquals(0, trashOnlyReplaceResult.succeededCount)
        assertEquals(2, trashOnlyReplaceResult.skippedCount)
        assertEquals(0, trashOnlyReplaceResult.failedCount)
        assertTrue(trashOnlyReplaceResult.affectedFolderIds.isEmpty())
        assertTrue(trashOnlyReplaceAis.log.isEmpty())

        val deleteAis = FakeAis()
        val deleteCoordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(deleteAis, UdpInventoryDataSource()),
        )
        val deleteResult = deleteCoordinator.deleteLinks(
            state = state,
            links = listOf(activeLink, trashRootLink, trashSubfolderLink),
        )

        assertEquals(1, deleteResult.succeededCount)
        assertEquals(2, deleteResult.skippedCount)
        assertEquals(0, deleteResult.failedCount)
        assertEquals(setOf(outfitSummerId), deleteResult.affectedFolderIds)
        assertEquals(listOf(activeLink.id.toString()), deleteAis.deletedIds)
    }

    @Test
    fun canCreateLinkToRejectsLibraryCurrentOutfitTrashAndLinks() {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val folders = baseFolders() + (trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1))
        val libraryItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000101"),
            parentId = libOutfitsId,
            name = "Library Shirt",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000101"),
            ownerId = libOwnerId,
        )
        val cofItem = sourceBody.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000102"),
            parentId = cofId,
        )
        val trashItem = sourceBody.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000103"),
            parentId = trashId,
        )
        val personalLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000104"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody),
                libOutfitsId to listOf(libraryItem),
                cofId to listOf(cofItem),
                trashId to listOf(trashItem),
                outfitSummerId to listOf(personalLink),
            ),
            loaded = folders.keys,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
        )

        assertTrue(state.canCreateLinkTo(sourceBody))
        assertFalse(state.canCreateLinkTo(libraryItem))
        assertFalse(state.canCreateLinkTo(cofItem))
        assertFalse(state.canCreateLinkTo(trashItem))
        assertFalse(state.canCreateLinkTo(personalLink))
    }

    @Test
    fun replaceLinksRejectsLibraryReplacementTargetBeforeCallingRepository() = runTest {
        val summerLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000105"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = sourceBody.name,
        )
        val libraryReplacement = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000106"),
            parentId = libOutfitsId,
            name = "Library Starter Body",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000106"),
            ownerId = libOwnerId,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody),
                outfitSummerId to listOf(summerLink),
                libOutfitsId to listOf(libraryReplacement),
            ),
            loaded = baseFolders().keys,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
        )
        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        var thrown: Throwable? = null
        try {
            val _ = coordinator.replaceLinks(
                state = state,
                links = listOf(summerLink),
                replacementTarget = libraryReplacement,
            )
        } catch (e: IllegalArgumentException) {
            thrown = e
        }

        assertTrue("Expected IllegalArgumentException for Library replacement target", thrown is IllegalArgumentException)
        assertTrue("Repository must not be called when replacement target is in Library", fakeAis.createdRequests.isEmpty())
        assertTrue("Old links must not be deleted when replacement target is rejected", fakeAis.deletedIds.isEmpty())
    }

    @Test
    fun deleteLinksOverUdpHandlesPartialBatchDeleteExceptionAndMarksFolderAffected() = runTest {
        val link1 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000201"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "UDP Link 1",
        )
        val link2 = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000202"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "UDP Link 2",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(outfitSummerId to listOf(link1, link2)),
            loaded = baseFolders().keys,
        )

        val partialUdpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) {
                if (itemId == link2.id) {
                    throw IllegalStateException("UDP delete failed")
                }
            }
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(
                aisClient = null,
                udpDataSource = UdpInventoryDataSource(packetSender = partialUdpSender),
            ),
        )

        val result = coordinator.deleteLinks(
            state = state,
            links = listOf(link1, link2),
        )

        assertEquals(1, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(1, result.errors.size)
        assertEquals(LinkBulkFailureKind.PARTIAL_DELETE, result.errors[0].kind)
        assertEquals(outfitSummerId, result.errors[0].folderId)
        assertEquals("Summer Casual Outfit", result.errors[0].folderName)
        assertEquals("UDP delete failed", result.errors[0].detail)
    }

    @Test
    fun findBrokenLinksMyOutfitsSubtreeMatchesFullInventoryAndExcludesTrashAndLibrary() {
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
        val trashedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000051")
        val catLevel1Id = UUID.fromString("00000000-0000-4000-8000-000000000052")
        val catLevel2Id = UUID.fromString("00000000-0000-4000-8000-000000000053")
        val catLevel3Id = UUID.fromString("00000000-0000-4000-8000-000000000054")
        val catLevel4Id = UUID.fromString("00000000-0000-4000-8000-000000000055")
        val deepOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000056")
        val missingTarget = UUID.fromString("99999999-0000-4000-8000-000000000555")

        val folders = baseFolders() + mapOf(
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            trashedOutfitId to InventoryFolder(trashedOutfitId, trashId, "Trashed Outfit", 47, 1),
            catLevel1Id to InventoryFolder(catLevel1Id, myOutfitsId, "Seasons", -1, 1),
            catLevel2Id to InventoryFolder(catLevel2Id, catLevel1Id, "Winter", -1, 1),
            catLevel3Id to InventoryFolder(catLevel3Id, catLevel2Id, "Formal", -1, 1),
            catLevel4Id to InventoryFolder(catLevel4Id, catLevel3Id, "Gala", -1, 1),
            deepOutfitId to InventoryFolder(deepOutfitId, catLevel4Id, "Deep Velvet Gown", 47, 1),
        )

        val directMyOutfitsBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000301"),
            parentId = myOutfitsId,
            targetId = missingTarget,
            name = "Root Broken Link",
        )
        val summerBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000302"),
            parentId = outfitSummerId,
            targetId = missingTarget,
            name = "Summer Broken Link",
        )
        val deepBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000303"),
            parentId = deepOutfitId,
            targetId = UUID(0L, 0L),
            name = "Deep Zero Link",
        )
        val trashedBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000304"),
            parentId = trashedOutfitId,
            targetId = missingTarget,
            name = "Trashed Broken Link",
        )
        val libraryBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000305"),
            parentId = libOutfitsId,
            targetId = missingTarget,
            name = "Library Broken Link",
            ownerId = libOwnerId,
        )
        val clothingBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000306"),
            parentId = clothingId,
            targetId = missingTarget,
            name = "Clothing Broken Link",
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                myOutfitsId to listOf(directMyOutfitsBroken),
                outfitSummerId to listOf(summerBroken),
                deepOutfitId to listOf(deepBroken),
                trashedOutfitId to listOf(trashedBroken),
                libOutfitsId to listOf(libraryBroken),
                clothingId to listOf(clothingBroken),
            ),
            loaded = folders.keys,
        )

        for (isCrawlComplete in listOf(false, true)) {
            val expectedFromAll = InventoryLinkScanner.findBrokenLinks(
                state = state,
                scope = BrokenLinkScope.ALL_INVENTORY,
                isCrawlComplete = isCrawlComplete,
            ).filter { it.isInMyOutfits }

            val actualMyOutfits = InventoryLinkScanner.findBrokenLinks(
                state = state,
                scope = BrokenLinkScope.MY_OUTFITS,
                isCrawlComplete = isCrawlComplete,
            )

            assertEquals(
                "MY_OUTFITS scope must produce identical entries and sort order (isCrawlComplete=$isCrawlComplete)",
                expectedFromAll,
                actualMyOutfits,
            )
        }
        val completeIds = InventoryLinkScanner.findBrokenLinks(
            state = state,
            scope = BrokenLinkScope.MY_OUTFITS,
            isCrawlComplete = true,
        ).map { it.linkItem.id }
        assertEquals(
            listOf(directMyOutfitsBroken.id, deepBroken.id, summerBroken.id),
            completeIds,
        )
    }

    @Test
    fun findBrokenLinksMyOutfitsScalesWithOutfitsSubtreeOnLargeSyntheticInventory() {
        val unrelatedFolderCount = 500
        val itemsPerUnrelatedFolder = 20 // 10,000 unrelated items total
        val folders = LinkedHashMap<UUID, InventoryFolder>(baseFolders())
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val missingTarget = UUID.fromString("99999999-0000-4000-8000-000000000777")

        items[clothingId] = listOf(sourceBody)
        val validOutfitLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000401"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Valid Body Link",
        )
        val brokenOutfitLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000402"),
            parentId = outfitClubId,
            targetId = missingTarget,
            name = "Missing Neon Boots",
        )
        items[outfitSummerId] = listOf(validOutfitLink)
        items[outfitClubId] = listOf(brokenOutfitLink)

        for (f in 0 until unrelatedFolderCount) {
            val fid = UUID(0x0000000000010000L, f.toLong() + 1L)
            folders[fid] = InventoryFolder(fid, rootId, "Unrelated Folder $f", -1, 1)
            val folderItems = ArrayList<InventoryItem>(itemsPerUnrelatedFolder)
            for (i in 0 until itemsPerUnrelatedFolder) {
                val itemId = UUID(0x0000000000020000L + f.toLong(), i.toLong() + 1L)
                folderItems += InventoryItem(
                    id = itemId,
                    parentId = fid,
                    name = "Item $f-$i",
                    description = "",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(0x0000000000030000L + f.toLong(), i.toLong() + 1L),
                )
            }
            items[fid] = folderItems
        }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        // Warm up lazy indexes and JIT.
        val expected = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.ALL_INVENTORY, isCrawlComplete = true)
            .filter { it.isInMyOutfits }
        val actual = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.MY_OUTFITS, isCrawlComplete = true)
        assertEquals(expected, actual)
        assertEquals(listOf(brokenOutfitLink.id), actual.map { it.linkItem.id })

        val iterations = 50
        val fullStartNs = System.nanoTime()
        var fullChecksum = 0
        repeat(iterations) {
            fullChecksum += InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.ALL_INVENTORY, isCrawlComplete = true).size
        }
        val fullElapsedNs = System.nanoTime() - fullStartNs

        val scopedStartNs = System.nanoTime()
        var scopedChecksum = 0
        repeat(iterations) {
            scopedChecksum += InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.MY_OUTFITS, isCrawlComplete = true).size
        }
        val scopedElapsedNs = System.nanoTime() - scopedStartNs

        assertEquals(iterations, fullChecksum)
        assertEquals(iterations, scopedChecksum)
        println(
            "InventoryLinkScanner.findBrokenLinks (500 unrelated folders, 10,000 unrelated items, $iterations iters): " +
                "ALL_INVENTORY=${fullElapsedNs / 1_000_000.0}ms, MY_OUTFITS=${scopedElapsedNs / 1_000_000.0}ms",
        )
        // Timing is reported above for visibility; the wall-clock speedup
        // assertion itself belongs in benchmarkTest (NoWallClockPollingGuardrailTest),
        // while this unit test keeps the checksum correctness assertions.
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun replaceLinksRunsIndependentFoldersInBoundedParallelWithVirtualLatencySpeedup() = runTest {
        val folderCount = 8
        val folders = LinkedHashMap<UUID, InventoryFolder>(baseFolders())
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val folderIds = ArrayList<UUID>(folderCount)
        val links = ArrayList<InventoryItem>(folderCount)
        for (i in 0 until folderCount) {
            val fid = UUID(0x0000000000040000L, i.toLong() + 1L)
            folderIds += fid
            folders[fid] = InventoryFolder(fid, myOutfitsId, "Outfit $i", 47, 1)
            val link = makeLink(
                id = UUID(0x0000000000050000L, i.toLong() + 1L),
                parentId = fid,
                targetId = sourceBody.id,
                name = "Body Link $i",
            )
            links += link
            items[fid] = listOf(link)
        }
        items[clothingId] = listOf(sourceBody, replacementBody)
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        class LatencyTrackingAis : FakeAis() {
            val inFlightFolders = AtomicInteger(0)
            val maxObservedInFlight = AtomicInteger(0)
            val orderedEvents: MutableList<String> = Collections.synchronizedList(ArrayList())

            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                val active = inFlightFolders.incrementAndGet()
                maxObservedInFlight.accumulateAndGet(active, ::maxOf)
                delay(100L)
                orderedEvents += "create:$folderId"
                val ids = links.map { UUID.randomUUID().toString() }
                return AisMutationResult(value = ids, categoryVersions = mapOf(folderId to 3), usedAis = true)
            }

            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                try {
                    delay(100L)
                    orderedEvents += "delete:$itemId"
                    return AisMutationResult(value = true, categoryVersions = emptyMap(), usedAis = true)
                } finally {
                    inFlightFolders.decrementAndGet()
                }
            }
        }

        // Baseline: serial (maxFolderConcurrency = 1)
        val serialAis = LatencyTrackingAis()
        val serialCoordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(serialAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 1,
        )
        val serialStart = currentTime
        val serialResult = serialCoordinator.replaceLinks(
            state = state,
            links = links,
            replacementTarget = replacementBody,
        )
        val serialElapsed = currentTime - serialStart

        // Parallel (maxFolderConcurrency = 4)
        val parallelAis = LatencyTrackingAis()
        val parallelCoordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(parallelAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 4,
        )
        val parallelStart = currentTime
        val parallelResult = parallelCoordinator.replaceLinks(
            state = state,
            links = links,
            replacementTarget = replacementBody,
        )
        val parallelElapsed = currentTime - parallelStart

        assertEquals(folderCount, serialResult.succeededCount)
        assertEquals(folderCount, parallelResult.succeededCount)
        assertEquals(0, parallelResult.failedCount)
        assertFalse(parallelResult.cancelled)
        // Deterministic folder order preserved in affectedFolderIds.
        assertEquals(folderIds, parallelResult.affectedFolderIds.toList())
        // Bounded concurrency cap enforced and actually overlapped.
        assertEquals(1, serialAis.maxObservedInFlight.get())
        assertEquals(4, parallelAis.maxObservedInFlight.get())
        // 8 folders * 200ms serial = 1600ms; 2 waves * 200ms parallel = 400ms (4x speedup).
        assertEquals(1600L, serialElapsed)
        assertEquals(400L, parallelElapsed)
        // Per-folder create-before-delete ordering preserved for every folder.
        for (i in 0 until folderCount) {
            val createIdx = parallelAis.orderedEvents.indexOf("create:${folderIds[i]}")
            val deleteIdx = parallelAis.orderedEvents.indexOf("delete:${links[i].id}")
            assertTrue("Expected create before delete for folder $i", createIdx in 0 until deleteIdx)
        }
    }

    @Test
    fun parallelCancellationStopsQueuedFoldersAndPreservesAlreadyMutatedFolders() = runTest {
        val folderCount = 6
        val folders = LinkedHashMap<UUID, InventoryFolder>(baseFolders())
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val folderIds = ArrayList<UUID>(folderCount)
        val links = ArrayList<InventoryItem>(folderCount)
        for (i in 0 until folderCount) {
            val fid = UUID(0x0000000000060000L, i.toLong() + 1L)
            folderIds += fid
            folders[fid] = InventoryFolder(fid, myOutfitsId, "Cancel Outfit $i", 47, 1)
            val link = makeLink(
                id = UUID(0x0000000000070000L, i.toLong() + 1L),
                parentId = fid,
                targetId = sourceBody.id,
                name = "Cancel Link $i",
            )
            links += link
            items[fid] = listOf(link)
        }
        items[clothingId] = listOf(sourceBody, replacementBody)
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        val startedFolders: MutableList<String> = Collections.synchronizedList(ArrayList())
        val wave2Started = AtomicInteger(0)
        val wave2Entered = CompletableDeferred<Unit>()
        val blockWave2Delete = CompletableDeferred<Unit>()

        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                startedFolders += folderId
                val ids = links.map { UUID.randomUUID().toString() }
                return AisMutationResult(value = ids, categoryVersions = emptyMap(), usedAis = true)
            }

            override suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> {
                // Folders 0 and 1 complete immediately; folders 2 and 3 suspend in delete after create succeeded.
                if (itemId == links[2].id.toString() || itemId == links[3].id.toString()) {
                    if (wave2Started.incrementAndGet() == 2) {
                        val _ = wave2Entered.complete(Unit)
                    }
                    blockWave2Delete.await()
                }
                return AisMutationResult(value = true, categoryVersions = emptyMap(), usedAis = true)
            }
        }

        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 2,
        )

        var result: LinkBulkOperationResult? = null
        val job = launch {
            result = coordinator.replaceLinks(
                state = state,
                links = links,
                replacementTarget = replacementBody,
            )
        }
        wave2Entered.await()
        job.cancel()
        val _ = blockWave2Delete.complete(Unit)
        job.join()

        val captured = requireNotNull(result)
        assertTrue(captured.cancelled)
        assertEquals(2, captured.succeededCount)
        // Folders 0 and 1 finished both create and delete; folders 2 and 3 created links before cancellation.
        assertEquals(listOf(folderIds[0], folderIds[1], folderIds[2], folderIds[3]), captured.affectedFolderIds.toList())
        // Queued folders 4 and 5 must never have started.
        assertFalse(startedFolders.contains(folderIds[4].toString()))
        assertFalse(startedFolders.contains(folderIds[5].toString()))
    }

    @Test
    fun parallelFolderCreateFailureDoesNotAbortSiblingFoldersAndPreservesErrorOrder() = runTest {
        val folderIds = List(4) { i -> UUID(0x0000000000080000L, i.toLong() + 1L) }
        val folders = LinkedHashMap<UUID, InventoryFolder>(baseFolders())
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val links = ArrayList<InventoryItem>()
        for (i in folderIds.indices) {
            folders[folderIds[i]] = InventoryFolder(folderIds[i], myOutfitsId, "Parallel Folder $i", 47, 1)
            val link = makeLink(
                id = UUID(0x0000000000090000L, i.toLong() + 1L),
                parentId = folderIds[i],
                targetId = sourceBody.id,
                name = "Link $i",
            )
            links += link
            items[folderIds[i]] = listOf(link)
        }
        items[clothingId] = listOf(sourceBody, replacementBody)
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                if (folderId == folderIds[1].toString()) {
                    delay(50L)
                    throw IllegalStateException("Folder 1 create failed")
                }
                if (folderId == folderIds[2].toString()) {
                    delay(10L)
                    throw PartialBatchCreateLinksException(
                        partialResult = AisMutationResult(
                            value = listOf(UUID.randomUUID().toString()),
                            categoryVersions = mapOf(folderId to 4),
                            usedAis = true,
                        ),
                        firstError = IllegalStateException("Folder 2 partial create"),
                    )
                }
                delay(30L)
                return super.createLinksWithVersions(folderId, links)
            }
        }

        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
            maxFolderConcurrency = 4,
        )
        val result = coordinator.replaceLinks(
            state = state,
            links = links,
            replacementTarget = replacementBody,
        )

        assertFalse(result.cancelled)
        // Folders 0, 2 (partial created 1 link), and 3 all succeeded; folder 1 failed.
        assertEquals(3, result.succeededCount)
        assertEquals(1, result.failedCount)
        assertEquals(listOf(folderIds[0], folderIds[2], folderIds[3]), result.affectedFolderIds.toList())
        // Errors are merged in deterministic folder order [folder 1, folder 2] even though folder 2 threw earlier.
        assertEquals(
            listOf(LinkBulkFailureKind.CREATE_FAILED, LinkBulkFailureKind.PARTIAL_CREATE),
            result.errors.map { it.kind },
        )
        assertEquals(listOf(folderIds[1], folderIds[2]), result.errors.map { it.folderId })
    }

    @Test
    fun replaceLinkBatchesCoalescesSharedFoldersDeduplicatesLinksAndValidatesAllTargets() = runTest {
        val targetA = replacementBody
        val targetB = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000012"),
            parentId = clothingId,
            name = "Maitreya LaraX Hands v5.4",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Updated hands",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000012"),
            flags = 4,
        )
        val libraryItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000099"),
            parentId = libOutfitsId,
            name = "Library Shirt",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000099"),
            ownerId = libOwnerId,
        )

        val summerLinkA = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000501"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Summer Body Link",
        )
        val summerLinkB = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000502"),
            parentId = outfitSummerId,
            targetId = UUID.fromString("10000000-0000-4000-8000-000000000055"),
            name = "Summer Hands Link",
        )
        val clubLinkA = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000503"),
            parentId = outfitClubId,
            targetId = sourceBody.id,
            name = "Club Body Link",
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, targetA, targetB),
                libOutfitsId to listOf(libraryItem),
                outfitSummerId to listOf(summerLinkA, summerLinkB),
                outfitClubId to listOf(clubLinkA),
            ),
            loaded = baseFolders().keys,
        )

        val fakeAis = object : FakeAis() {
            val createCallsByFolder: MutableList<Pair<String, List<AisLinkRequest>>> =
                Collections.synchronizedList(ArrayList())

            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                createCallsByFolder += folderId to links
                return super.createLinksWithVersions(folderId, links)
            }
        }
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        // Invalid target in second batch must fail fast before any AIS call.
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                coordinator.replaceLinkBatches(
                    state = state,
                    batches = listOf(
                        LinkReplacementBatch(links = listOf(summerLinkA), replacementTarget = targetA),
                        LinkReplacementBatch(links = listOf(summerLinkB), replacementTarget = libraryItem),
                    ),
                )
            }
        }
        assertTrue(fakeAis.createCallsByFolder.isEmpty())

        // Valid multi-batch replacement with a shared folder (outfitSummerId) and duplicate link ID (summerLinkA).
        val result = coordinator.replaceLinkBatches(
            state = state,
            batches = listOf(
                LinkReplacementBatch(links = listOf(summerLinkA, clubLinkA), replacementTarget = targetA),
                LinkReplacementBatch(links = listOf(summerLinkA, summerLinkB), replacementTarget = targetB),
            ),
        )

        assertEquals(3, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertFalse(result.cancelled)
        assertEquals(listOf(outfitSummerId, outfitClubId), result.affectedFolderIds.toList())

        // outfitSummerId must be coalesced into ONE createLinksWithVersions call with 2 requests (targetA and targetB).
        val summerCalls = fakeAis.createCallsByFolder.filter { it.first == outfitSummerId.toString() }
        assertEquals(1, summerCalls.size)
        assertEquals(
            listOf(targetA.id.toString(), targetB.id.toString()),
            summerCalls[0].second.map { it.targetId },
        )
        val clubCalls = fakeAis.createCallsByFolder.filter { it.first == outfitClubId.toString() }
        assertEquals(1, clubCalls.size)
        assertEquals(listOf(targetA.id.toString()), clubCalls[0].second.map { it.targetId })
        assertEquals(
            setOf(summerLinkA.id.toString(), summerLinkB.id.toString(), clubLinkA.id.toString()),
            fakeAis.deletedIds.toSet(),
        )
        assertEquals(3, fakeAis.deletedIds.size)
    }

    @Test
    fun linkMatchAndBrokenLinkEntryReflectUserProtectedFoldersAndProtectedSubtrees() {
        val protectedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        val nestedProtectedChildId = UUID.fromString("00000000-0000-4000-8000-000000000602")
        val missingTargetId = UUID.fromString("99999999-0000-4000-8000-000000000699")

        val mutableLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000601"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Mutable Outfit Link",
        )
        val directProtectedLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000602"),
            parentId = protectedOutfitId,
            targetId = sourceBody.id,
            name = "Direct Protected Link",
        )
        val nestedProtectedLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000603"),
            parentId = nestedProtectedChildId,
            targetId = sourceBody.id,
            name = "Nested Protected Link",
        )

        val mutableBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000604"),
            parentId = outfitSummerId,
            targetId = missingTargetId,
            name = "Mutable Broken Link",
        )
        val directProtectedBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000605"),
            parentId = protectedOutfitId,
            targetId = missingTargetId,
            name = "Direct Protected Broken Link",
        )
        val nestedProtectedBroken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000606"),
            parentId = nestedProtectedChildId,
            targetId = missingTargetId,
            name = "Nested Protected Broken Link",
        )

        val folders = baseFolders() + mapOf(
            protectedOutfitId to InventoryFolder(protectedOutfitId, myOutfitsId, "Protected Archive", -1, 1),
            nestedProtectedChildId to InventoryFolder(nestedProtectedChildId, protectedOutfitId, "Nested Subfolder", -1, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody),
                outfitSummerId to listOf(mutableLink, mutableBroken),
                protectedOutfitId to listOf(directProtectedLink, directProtectedBroken),
                nestedProtectedChildId to listOf(nestedProtectedLink, nestedProtectedBroken),
            ),
            loaded = folders.keys,
            userProtectedFolderIds = setOf(protectedOutfitId),
        )

        val matches = InventoryLinkScanner.findAllLinks(state, sourceBody.id)
        assertEquals(3, matches.size)
        // Mutable match sorts before user-protected matches.
        assertEquals(mutableLink.id, matches[0].linkItem.id)
        assertFalse(matches[0].isInUserProtectedFolder)
        assertTrue(matches[0].isMutableInBulk)

        val directMatch = matches.first { it.linkItem.id == directProtectedLink.id }
        assertTrue(directMatch.isInUserProtectedFolder)
        assertFalse(directMatch.isMutableInBulk)

        val nestedMatch = matches.first { it.linkItem.id == nestedProtectedLink.id }
        assertTrue(nestedMatch.isInUserProtectedFolder)
        assertFalse(nestedMatch.isMutableInBulk)

        val broken = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.MY_OUTFITS, isCrawlComplete = true)
        assertEquals(3, broken.size)
        assertEquals(mutableBroken.id, broken[0].linkItem.id)
        assertFalse(broken[0].isInUserProtectedFolder)
        assertTrue(broken[0].isDeletableInBulk)

        val directBrokenEntry = broken.first { it.linkItem.id == directProtectedBroken.id }
        assertTrue(directBrokenEntry.isInUserProtectedFolder)
        assertFalse(directBrokenEntry.isDeletableInBulk)

        val nestedBrokenEntry = broken.first { it.linkItem.id == nestedProtectedBroken.id }
        assertTrue(nestedBrokenEntry.isInUserProtectedFolder)
        assertFalse(nestedBrokenEntry.isDeletableInBulk)
    }

    @Test
    fun deleteLinksSkipsNonLinkItemsAndUserProtectedFolderSubtrees() = runTest {
        val protectedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000611")
        val nestedProtectedId = UUID.fromString("00000000-0000-4000-8000-000000000612")

        val mutableLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000611"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Mutable Link",
        )
        val directProtectedLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000612"),
            parentId = protectedFolderId,
            targetId = sourceBody.id,
            name = "Direct Protected Link",
        )
        val nestedProtectedLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000613"),
            parentId = nestedProtectedId,
            targetId = sourceBody.id,
            name = "Nested Protected Link",
        )

        val folders = baseFolders() + mapOf(
            protectedFolderId to InventoryFolder(protectedFolderId, myOutfitsId, "Protected Vault", -1, 1),
            nestedProtectedId to InventoryFolder(nestedProtectedId, protectedFolderId, "Vault Child", -1, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody),
                outfitSummerId to listOf(mutableLink),
                protectedFolderId to listOf(directProtectedLink),
                nestedProtectedId to listOf(nestedProtectedLink),
            ),
            loaded = folders.keys,
            userProtectedFolderIds = setOf(protectedFolderId),
        )

        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.deleteLinks(
            state = state,
            links = listOf(sourceBody, directProtectedLink, nestedProtectedLink, mutableLink),
        )

        assertEquals(1, result.succeededCount)
        assertEquals(3, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertEquals(setOf(outfitSummerId), result.affectedFolderIds)
        assertEquals(listOf(mutableLink.id.toString()), fakeAis.deletedIds)
    }

    @Test
    fun replaceLinksResolvesLiveLinksAndReplacementTargetAndSkipsProtectedSubtrees() = runTest {
        val protectedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000621")
        val nestedProtectedId = UUID.fromString("00000000-0000-4000-8000-000000000622")

        // Stale link 1 claims to be in outfitSummerId, but live state moved it under a protected ancestor.
        val movedToProtectedId = UUID.fromString("30000000-0000-4000-8000-000000000621")
        val staleMovedToProtected = makeLink(
            id = movedToProtectedId,
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Stale Summer Link",
        )
        val liveMovedToProtected = staleMovedToProtected.copy(parentId = nestedProtectedId)

        // Stale link 2 claims outfitSummerId + empty description, but live state is in outfitClubId with @402.
        val movedMutableId = UUID.fromString("30000000-0000-4000-8000-000000000622")
        val staleMutableLink = makeLink(
            id = movedMutableId,
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Stale Mutable Link",
            description = "",
        )
        val liveMutableLink = staleMutableLink.copy(parentId = outfitClubId, description = "@402")

        // Stale link 3 is a plain mutable link without layer order so replacementTarget description is used.
        val plainLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000623"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Plain Link",
        )

        val staleReplacementTarget = replacementBody.copy(
            name = "Stale Target Name",
            description = "Stale Target Description",
        )

        val folders = baseFolders() + mapOf(
            protectedFolderId to InventoryFolder(protectedFolderId, myOutfitsId, "Protected Vault", -1, 1),
            nestedProtectedId to InventoryFolder(nestedProtectedId, protectedFolderId, "Nested Vault", -1, 1),
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = folders,
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to listOf(plainLink),
                outfitClubId to listOf(liveMutableLink),
                nestedProtectedId to listOf(liveMovedToProtected),
            ),
            loaded = folders.keys,
            userProtectedFolderIds = setOf(protectedFolderId),
        )

        val fakeAis = FakeAis()
        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource()),
        )

        val result = coordinator.replaceLinks(
            state = state,
            links = listOf(staleMovedToProtected, staleMutableLink, plainLink),
            replacementTarget = staleReplacementTarget,
        )

        assertEquals(2, result.succeededCount)
        assertEquals(1, result.skippedCount)
        assertEquals(0, result.failedCount)
        assertEquals(setOf(outfitClubId, outfitSummerId), result.affectedFolderIds)

        val clubRequest = fakeAis.createdRequests.single { it.first == outfitClubId.toString() }.second
        assertEquals(replacementBody.id.toString(), clubRequest.targetId)
        assertEquals(replacementBody.name, clubRequest.name)
        assertEquals("@402", clubRequest.description)

        val summerRequest = fakeAis.createdRequests.single { it.first == outfitSummerId.toString() }.second
        assertEquals(replacementBody.id.toString(), summerRequest.targetId)
        assertEquals(replacementBody.name, summerRequest.name)
        assertEquals(replacementBody.description, summerRequest.description)

        assertEquals(setOf(movedMutableId.toString(), plainLink.id.toString()), fakeAis.deletedIds.toSet())
    }

    @Test
    fun resolveReplacementDescriptionPreservesLayerTokenOnlyForMatchingStackableClothingSlot() {
        val shirtLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000701"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Shirt Link",
            description = "  @401  ",
        )
        val tattooLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000702"),
            parentId = outfitSummerId,
            targetId = sourceBody.id,
            name = "Tattoo Link",
            description = "@1402",
        )
        val replacementTattoo = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000703"),
            parentId = clothingId,
            name = "Sleeve Tattoo v2",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Fresh tattoo",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000703"),
            flags = 14, // Tattoo (stackable)
        )
        val replacementPants = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000704"),
            parentId = clothingId,
            name = "Denim Pants",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Blue denim",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000704"),
            flags = 5, // Pants (different stackable slot)
        )
        val replacementBodyPart = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000705"),
            parentId = clothingId,
            name = "Custom Skin",
            assetType = InventoryLinkScanner.ASSET_BODY_PART,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Skin tone",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000705"),
            flags = 1, // Skin (body part)
        )
        val replacementPhysics = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000706"),
            parentId = clothingId,
            name = "Bounce Physics",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Physics desc",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000706"),
            flags = 15, // Physics (non-stackable)
        )
        val replacementZeroFlagClothing = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000707"),
            parentId = clothingId,
            name = "Ambiguous Clothing",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Zero flag desc",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000707"),
            flags = 0, // Corrupted/zero flags -> WearableType.SHAPE (body part)
        )
        val replacementAttachment = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000708"),
            parentId = clothingId,
            name = "Mesh Jacket Attachment",
            assetType = 6, // AT_OBJECT
            invType = 6,
            description = "Mesh attachment desc",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000708"),
            flags = 4, // Even if lower byte happens to equal Shirt code, assetType != ASSET_CLOTHING
        )

        // Same-slot stackable clothing preserves trimmed token.
        assertEquals("@401", InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementBody))
        assertEquals("@1402", InventoryLinkScanner.resolveReplacementDescription(tattooLink, replacementTattoo))

        // Cross-slot clothing falls back to replacement target description.
        assertEquals(
            replacementPants.description,
            InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementPants),
        )

        // Clothing-to-bodypart falls back to replacement target description.
        assertEquals(
            replacementBodyPart.description,
            InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementBodyPart),
        )

        // Clothing-to-physics and zero-flag clothing fall back to replacement target description.
        assertEquals(
            replacementPhysics.description,
            InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementPhysics),
        )
        assertEquals(
            replacementZeroFlagClothing.description,
            InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementZeroFlagClothing),
        )

        // Clothing-to-attachment falls back to replacement target description.
        assertEquals(
            replacementAttachment.description,
            InventoryLinkScanner.resolveReplacementDescription(shirtLink, replacementAttachment),
        )
        val attachmentRequest = InventoryLinkScanner.buildReplacementLinkRequest(shirtLink, replacementAttachment)
        assertEquals(replacementAttachment.description, attachmentRequest.description)
        assertEquals(replacementAttachment.invType, attachmentRequest.invType)
    }

    @Test
    fun findAllLinksAndHasStackableWearableLayerOrderValidateTargetAndUnloadedLinkMetadata() {
        val attachmentTarget = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000720"),
            parentId = clothingId,
            name = "Mesh Hair Attachment",
            assetType = 6,
            invType = 6,
            description = "Mesh hair",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000720"),
            flags = 4,
        )
        val pantsTarget = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000721"),
            parentId = clothingId,
            name = "Pants Target",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "Pants",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000721"),
            flags = 5,
        )
        val staleAttachmentLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000720"),
            parentId = outfitSummerId,
            targetId = attachmentTarget.id,
            name = attachmentTarget.name,
            description = "@401",
        )
        val mismatchedClothingLink = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000721"),
            parentId = outfitSummerId,
            targetId = pantsTarget.id,
            name = pantsTarget.name,
            description = "@401",
        )
        val folderLinkWithStaleToken = makeLink(
            id = UUID.fromString("30000000-0000-4000-8000-000000000722"),
            parentId = outfitClubId,
            targetId = clothingId,
            name = "Clothing Folder",
            assetType = InventoryLinkScanner.ASSET_LINK_FOLDER,
            description = "@401",
        )
        val unloadedTargetId = UUID.fromString("10000000-0000-4000-8000-000000000729")
        val unloadedAttachmentLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000723"),
            parentId = outfitSummerId,
            name = "Unloaded Attachment",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = 6,
            description = "@401",
            assetId = unloadedTargetId,
            flags = 0,
        )
        val unloadedMatchingSlotLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000724"),
            parentId = outfitSummerId,
            name = "Unloaded Shirt",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "@401",
            assetId = unloadedTargetId,
            flags = 4,
        )
        val unloadedMismatchedSlotLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000725"),
            parentId = outfitSummerId,
            name = "Unloaded Pants",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "@401",
            assetId = unloadedTargetId,
            flags = 5,
        )
        val unloadedZeroFlagStackableLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000726"),
            parentId = outfitSummerId,
            name = "Unloaded Zero Flag Shirt",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "@401",
            assetId = unloadedTargetId,
            flags = 0,
        )
        val unloadedZeroFlagPhysicsLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000727"),
            parentId = outfitSummerId,
            name = "Unloaded Zero Flag Physics",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "@1500",
            assetId = unloadedTargetId,
            flags = 0,
        )

        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(attachmentTarget, pantsTarget),
                outfitSummerId to listOf(
                    staleAttachmentLink,
                    mismatchedClothingLink,
                    unloadedAttachmentLink,
                    unloadedMatchingSlotLink,
                    unloadedMismatchedSlotLink,
                    unloadedZeroFlagStackableLink,
                    unloadedZeroFlagPhysicsLink,
                ),
                outfitClubId to listOf(folderLinkWithStaleToken),
            ),
            loaded = baseFolders().keys,
        )

        val attachmentMatches = InventoryLinkScanner.findAllLinks(state, attachmentTarget.id)
        assertEquals(1, attachmentMatches.size)
        assertFalse(attachmentMatches[0].preservesWearableLayerOrder)

        val pantsMatches = InventoryLinkScanner.findAllLinks(state, pantsTarget.id)
        assertEquals(1, pantsMatches.size)
        assertFalse(pantsMatches[0].preservesWearableLayerOrder)

        val folderMatches = InventoryLinkScanner.findAllLinks(state, clothingId)
        assertEquals(1, folderMatches.size)
        assertFalse(folderMatches[0].preservesWearableLayerOrder)

        val unloadedMatchesById = InventoryLinkScanner.findAllLinks(state, unloadedTargetId)
            .associateBy { it.linkItem.id }
        assertFalse(unloadedMatchesById.getValue(unloadedAttachmentLink.id).preservesWearableLayerOrder)
        assertTrue(unloadedMatchesById.getValue(unloadedMatchingSlotLink.id).preservesWearableLayerOrder)
        assertFalse(unloadedMatchesById.getValue(unloadedMismatchedSlotLink.id).preservesWearableLayerOrder)
        assertTrue(unloadedMatchesById.getValue(unloadedZeroFlagStackableLink.id).preservesWearableLayerOrder)
        assertFalse(unloadedMatchesById.getValue(unloadedZeroFlagPhysicsLink.id).preservesWearableLayerOrder)
    }

    @Test
    fun findAllLinksStopsPromptlyWhenCancelledMidScan() {
        val folders = baseFolders().toMutableMap()
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val targetId = UUID.fromString("10000000-0000-4000-8000-000000000900")
        for (f in 0 until 20) {
            val folderId = UUID(0x4000L, f.toLong())
            folders[folderId] = InventoryFolder(
                id = folderId,
                parentId = myOutfitsId,
                name = "Outfit $f",
                typeDefault = -1,
                version = 1,
            )
            items[folderId] = (0 until 100).map { i ->
                InventoryItem(
                    id = UUID(0x5000L + f, i.toLong()),
                    parentId = folderId,
                    name = "Link $f-$i",
                    assetType = InventoryLinkScanner.ASSET_LINK,
                    invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
                    description = "",
                    assetId = targetId,
                )
            }
        }
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        var checks = 0
        val thrown = runCatching {
            InventoryLinkScanner.findAllLinks(state, targetId) {
                checks++
                checks <= 3
            }
        }.exceptionOrNull()

        assertTrue("Expected CancellationException, got $thrown", thrown is kotlinx.coroutines.CancellationException)
        assertEquals(4, checks)
    }

    @Test
    fun findBrokenLinksStopsPromptlyWhenCancelledMidScan() {
        val folders = baseFolders().toMutableMap()
        val items = LinkedHashMap<UUID, List<InventoryItem>>()
        val missingTargetId = UUID.fromString("10000000-0000-4000-8000-000000000999")
        for (f in 0 until 20) {
            val folderId = UUID(0x6000L, f.toLong())
            folders[folderId] = InventoryFolder(
                id = folderId,
                parentId = myOutfitsId,
                name = "Outfit $f",
                typeDefault = -1,
                version = 1,
            )
            items[folderId] = (0 until 100).map { i ->
                InventoryItem(
                    id = UUID(0x7000L + f, i.toLong()),
                    parentId = folderId,
                    name = "Broken $f-$i",
                    assetType = InventoryLinkScanner.ASSET_LINK,
                    invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
                    description = "",
                    assetId = missingTargetId,
                )
            }
        }
        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        for (scope in listOf(BrokenLinkScope.ALL_INVENTORY, BrokenLinkScope.MY_OUTFITS)) {
            var checks = 0
            val thrown = runCatching {
                InventoryLinkScanner.findBrokenLinks(state, scope, isCrawlComplete = true) {
                    checks++
                    checks <= 3
                }
            }.exceptionOrNull()

            assertTrue("Expected CancellationException for $scope, got $thrown", thrown is kotlinx.coroutines.CancellationException)
            assertEquals("Scan should abort promptly for $scope", 4, checks)
        }
    }

    @Test
    fun classifyBrokenLinkSingleHopFastPathAndMultiHopCyclesMatchExpectedSemantics() {
        val realItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000801"),
            parentId = clothingId,
            name = "Real Item",
            assetType = InventoryLinkScanner.ASSET_CLOTHING,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000801"),
        )
        val validSingleHop = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000801"),
            parentId = outfitSummerId,
            name = "Valid Single Hop",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = realItem.id,
        )
        val validTwoHop = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000802"),
            parentId = outfitSummerId,
            name = "Valid Two Hop",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = validSingleHop.id,
        )
        val cycleAId = UUID.fromString("30000000-0000-4000-8000-000000000803")
        val cycleBId = UUID.fromString("30000000-0000-4000-8000-000000000804")
        val cycleA = InventoryItem(
            id = cycleAId,
            parentId = outfitSummerId,
            name = "beta cycle",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = cycleBId,
        )
        val cycleB = InventoryItem(
            id = cycleBId,
            parentId = outfitSummerId,
            name = "Alpha cycle",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = cycleAId,
        )
        val missingSingleHop = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000805"),
            parentId = outfitSummerId,
            name = "gamma missing",
            assetType = InventoryLinkScanner.ASSET_LINK,
            invType = InventoryLinkScanner.INV_TYPE_WEARABLE,
            description = "",
            assetId = UUID.fromString("99999999-0000-4000-8000-000000000805"),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(realItem),
                outfitSummerId to listOf(validSingleHop, validTwoHop, cycleA, cycleB, missingSingleHop),
            ),
            loaded = baseFolders().keys,
        )

        val broken = InventoryLinkScanner.findBrokenLinks(state, BrokenLinkScope.MY_OUTFITS, isCrawlComplete = true)
        assertEquals(listOf("Alpha cycle", "beta cycle", "gamma missing"), broken.map { it.linkItem.name })
        assertEquals(BrokenLinkReason.SELF_OR_CYCLE, broken[0].reason)
        assertEquals(BrokenLinkReason.SELF_OR_CYCLE, broken[1].reason)
        assertEquals(BrokenLinkReason.TARGET_MISSING, broken[2].reason)
    }

    @Test
    fun replaceLinksPreservesUncreatedAisChunkOriginalsWhenLaterChunkFallsBackToUdp() = runTest {
        val links = (0 until 55).map { i ->
            makeLink(
                id = UUID(0x00000000000a0000L, i.toLong() + 1L),
                parentId = outfitSummerId,
                targetId = sourceBody.id,
                name = "Link $i",
            )
        }
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to links,
            ),
            loaded = baseFolders().keys,
        )

        var chunkCalls = 0
        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    val ids = links.indices.map { idx ->
                        when (idx) {
                            0 -> null
                            1 -> "   "
                            2 -> Messages.NULL_UUID.toString()
                            3 -> outfitSummerId.toString()
                            4 -> replacementBody.id.toString()
                            else -> UUID.randomUUID().toString()
                        }
                    }
                    return AisMutationResult(
                        value = ids,
                        categoryVersions = mapOf(folderId to 12),
                        usedAis = true,
                    )
                }
                throw AisHttpException(410, "Capability gone")
            }
        }
        val udpDeletedIds = mutableListOf<UUID>()
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) {
                udpDeletedIds += itemId
            }
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? = null
        }

        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource(packetSender = udpSender)),
        )
        val result = coordinator.replaceLinks(
            state = state,
            links = links,
            replacementTarget = replacementBody,
        )

        assertEquals(2, chunkCalls)
        assertEquals(50, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(5, result.failedCount)
        val deletedAll = fakeAis.deletedIds.map(UUID::fromString).toSet() + udpDeletedIds.toSet()
        for (i in 0..4) {
            assertFalse("Uncreated AIS link $i must NOT be deleted when chunk 2 falls back to UDP", links[i].id in deletedAll)
        }
        for (i in 5 until 55) {
            assertTrue("Confirmed link $i must be deleted", links[i].id in deletedAll)
        }
    }

    @Test
    fun replaceLinksPreservesUncreatedAisChunkOriginalsWhenMixedBatchThrowsPartialError() = runTest {
        val links = (0 until 55).map { i ->
            makeLink(
                id = UUID(0x00000000000b0000L, i.toLong() + 1L),
                parentId = outfitSummerId,
                targetId = sourceBody.id,
                name = "Link $i",
            )
        }
        val state = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                clothingId to listOf(sourceBody, replacementBody),
                outfitSummerId to links,
            ),
            loaded = baseFolders().keys,
        )

        var chunkCalls = 0
        val fakeAis = object : FakeAis() {
            override suspend fun createLinksWithVersions(
                folderId: String,
                links: List<AisLinkRequest>,
            ): AisMutationResult<List<String?>> {
                chunkCalls++
                if (chunkCalls == 1) {
                    val ids = links.indices.map { idx ->
                        when (idx) {
                            0 -> null
                            1 -> "not-a-uuid"
                            else -> UUID.randomUUID().toString()
                        }
                    }
                    return AisMutationResult(
                        value = ids,
                        categoryVersions = mapOf(folderId to 15),
                        usedAis = true,
                    )
                }
                throw AisHttpException(410, "Capability gone")
            }
        }
        var udpLinkCalls = 0
        val udpDeletedIds = mutableListOf<UUID>()
        val udpSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) {
                udpDeletedIds += itemId
            }
            override suspend fun linkItem(
                folderId: UUID,
                targetId: UUID,
                assetType: Int,
                invType: Int,
                name: String,
                description: String,
            ): String? {
                udpLinkCalls++
                if (udpLinkCalls == 3) {
                    throw java.io.IOException("UDP link rejected mid-chunk")
                }
                return null
            }
        }

        val coordinator = InventoryLinkManagerCoordinator(
            repository = InventoryRepository(fakeAis, UdpInventoryDataSource(packetSender = udpSender)),
        )
        val result = coordinator.replaceLinks(
            state = state,
            links = links,
            replacementTarget = replacementBody,
        )

        assertEquals(2, chunkCalls)
        assertEquals(50, result.succeededCount)
        assertEquals(0, result.skippedCount)
        assertEquals(5, result.failedCount)
        assertEquals(listOf(LinkBulkFailureKind.PARTIAL_CREATE), result.errors.map { it.kind })
        val deletedAll = fakeAis.deletedIds.map(UUID::fromString).toSet() + udpDeletedIds.toSet()
        for (i in listOf(0, 1, 52, 53, 54)) {
            assertFalse("Uncreated link $i must NOT be deleted on partial failure", links[i].id in deletedAll)
        }
        for (i in 2 until 52) {
            assertTrue("Confirmed link $i must be deleted on partial failure", links[i].id in deletedAll)
        }
    }
}
