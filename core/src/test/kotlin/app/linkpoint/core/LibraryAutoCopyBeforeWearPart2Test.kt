package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class LibraryAutoCopyBeforeWearPart2Test : LibraryAutoCopyBeforeWearTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wearOutfitFolderResultParallelizesLibraryCopiesWithBoundedConcurrencyAndCoalescedSortedInventoryUpdate(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        val wearableDefs = listOf(
            WearableType.SHIRT to "Zulu Shirt",
            WearableType.PANTS to "alpha Pants",
            WearableType.JACKET to "Mike Jacket",
            WearableType.SHOES to "bravo Shoes",
        )
        val attachmentNames = listOf("Yankee Hat", "charlie Ring", "Oscar Cape", "delta Boots")
        val gestureNames = listOf("Whiskey Wave", "echo Bow")

        val libWearables = wearableDefs.map { (slot, name) ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = libOutfitId,
                name = name,
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = slot.code,
                ownerId = libOwnerId,
            )
        }
        val libAttachments = attachmentNames.map { name ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = libOutfitId,
                name = name,
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.randomUUID(),
                ownerId = libOwnerId,
            )
        }
        val libGestures = gestureNames.map { name ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = libOutfitId,
                name = name,
                assetType = ViewerSession.AT_GESTURE,
                invType = 20,
                description = "",
                assetId = UUID.randomUUID(),
                ownerId = libOwnerId,
            )
        }
        val allLibItems = libWearables + libAttachments + libGestures
        val copiedIdsBySource = allLibItems.associate { it.id.toString() to UUID.randomUUID() }

        val maxConcurrency = LIBRARY_OUTFIT_COPY_CONCURRENCY
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val batchBarrierReached = CompletableDeferred<Unit>()
        val releaseFirstWave = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { itemId, _, _ ->
                        val active = inFlight.incrementAndGet()
                        while (true) {
                            val prev = peakInFlight.get()
                            if (active <= prev || peakInFlight.compareAndSet(prev, active)) break
                        }
                        try {
                            if (active >= maxConcurrency) {
                                val _ = batchBarrierReached.complete(Unit)
                            }
                            releaseFirstWave.await()
                            copiedIdsBySource.getValue(itemId).toString()
                        } finally {
                            val _ = inFlight.decrementAndGet()
                        }
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            libOutfitId to allLibItems,
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val destFolderItemCounts = CopyOnWriteArrayList<Int>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    var lastList: List<InventoryItem>? = null
                    session.inventory.collect { st ->
                        val current = st.items[createdFolderId]
                        if (current != null && current !== lastList) {
                            lastList = current
                            val _ = destFolderItemCounts.add(current.size)
                        }
                    }
                }

                val wearJob = async { session.wearOutfitFolderResult(libOutfitId, replace = true) }

                // All maxConcurrency workers must enter onCopyItem concurrently before any finishes.
                withTimeout(5_000L) { batchBarrierReached.await() }
                assertEquals(
                    "Concurrency must be bounded to LIBRARY_OUTFIT_COPY_CONCURRENCY",
                    maxConcurrency,
                    peakInFlight.get(),
                )

                val _ = releaseFirstWave.complete(Unit)
                val result = withTimeout(5_000L) { wearJob.await() }
                collector.cancel()

                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertEquals(allLibItems.size, (result as OutfitActionResult.Success).itemCount)
                assertEquals(allLibItems.size, ais.copiedItems.size)
                assertEquals(
                    "Peak concurrent copies must equal bounded concurrency",
                    maxConcurrency,
                    peakInFlight.get(),
                )

                // Inventory state updates for the copied items must be coalesced into a single batch emission.
                val nonEmptyCounts = destFolderItemCounts.filter { it > 0 }
                assertEquals(
                    "Expected a single coalesced inventory state update for all ${allLibItems.size} copied items, got counts=$destFolderItemCounts",
                    listOf(allLibItems.size),
                    nonEmptyCounts,
                )

                val destItems = session.inventory.value.items[createdFolderId].orEmpty()
                assertEquals(allLibItems.size, destItems.size)
                val expectedSortedNames = allLibItems.map { it.name }.sortedBy { it.lowercase() }
                assertEquals(
                    "Destination folder items must be sorted case-insensitively by name",
                    expectedSortedNames,
                    destItems.map { it.name },
                )

                // Verify all copied wearables, attachments, and gestures were applied.
                for ((def, item) in wearableDefs.zip(libWearables)) {
                    val slot = def.first
                    val expectedCopyId = copiedIdsBySource.getValue(item.id.toString())
                    assertEquals(listOf(expectedCopyId), session.wornWearables.value[slot]?.map { it.itemId })
                }
                val expectedAttachmentCopies = libAttachments.map { copiedIdsBySource.getValue(it.id.toString()) }.toSet()
                sim.rezzedAttachmentsSignal.awaitCondition(what = "all copied attachments rezzed") {
                    expectedAttachmentCopies.all { it in sim.rezzedAttachments }
                }
                assertEquals(expectedAttachmentCopies, sim.rezzedAttachments.toSet())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultReleasesOutfitMutationMutexDuringLibraryCopyWaterfall(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()
        val libShirtId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()
        val personalJacketId = UUID.randomUUID()

        val copyEntered = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { _, _, _ ->
                        val _ = copyEntered.complete(Unit)
                        releaseCopy.await()
                        copiedShirtId.toString()
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

                val libShirt = InventoryItem(
                    id = libShirtId,
                    parentId = libOutfitId,
                    name = "Starter Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                    ownerId = libOwnerId,
                )
                val personalJacket = InventoryItem(
                    id = personalJacketId,
                    parentId = clothingId,
                    name = "Personal Jacket",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.JACKET.code,
                    ownerId = sim.agent,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to listOf(personalJacket),
                            libOutfitId to listOf(libShirt),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val libWearJob = async { session.wearOutfitFolderResult(libOutfitId, replace = false) }
                withTimeout(5_000L) { copyEntered.await() }

                // outfitMutationMutex must NOT be held during the network copy waterfall.
                assertFalse(
                    "outfitMutationMutex should not be held during library item copy waterfall",
                    session.isOutfitMutationBusy.value,
                )

                // An unrelated personal outfit action must succeed immediately without blocking.
                val personalResult = session.wearItemResult(personalJacket, replace = false)
                assertTrue("Expected personal wear to succeed while library copy is in flight, got $personalResult", personalResult is OutfitActionResult.Success)
                assertEquals(listOf(personalJacketId), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })

                // Duplicate taps on the same library folder must still be rejected by inFlightLibraryFolderCopies.
                val duplicateResult = session.wearOutfitFolderResult(libOutfitId, replace = false)
                assertTrue("Expected duplicate library wear to fail fast, got $duplicateResult", duplicateResult is OutfitActionResult.Failed)
                assertTrue((duplicateResult as OutfitActionResult.Failed).reason.contains("Already copying", ignoreCase = true))

                val _ = releaseCopy.complete(Unit)
                val libResult = withTimeout(5_000L) { libWearJob.await() }
                assertTrue("Expected library wear to succeed, got $libResult", libResult is OutfitActionResult.Success)

                // Both the personal jacket worn mid-copy and the copied library shirt must be worn.
                assertEquals(listOf(personalJacketId), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })
                assertEquals(listOf(copiedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultDeduplicatesLibrarySourcesAndContinuesOnPartialCopyFailure(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()

        val libShirtId = UUID.randomUUID()
        val libHatId = UUID.randomUUID()
        val libWaveId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()
        val copiedWaveId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { itemId, _, _ ->
                        when (itemId) {
                            libShirtId.toString() -> copiedShirtId.toString()
                            libHatId.toString() -> throw IOException("Hat copy failed")
                            libWaveId.toString() -> copiedWaveId.toString()
                            else -> error("Unexpected copy item $itemId")
                        }
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

                val libShirt = InventoryItem(
                    id = libShirtId,
                    parentId = libOutfitId,
                    name = "Starter Shirt",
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
                    name = "Broken Hat",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                val libWave = InventoryItem(
                    id = libWaveId,
                    parentId = libOutfitId,
                    name = "Starter Wave",
                    assetType = ViewerSession.AT_GESTURE,
                    invType = 20,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                // Personal folder with two links to the same library shirt + a failing library hat + a library gesture.
                val linkShirt1 = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Starter Shirt Link 1",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val linkShirt2 = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Starter Shirt Link 2",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val linkHat = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Broken Hat Link",
                    assetType = ViewerSession.AT_LINK,
                    invType = 6,
                    description = "",
                    assetId = libHatId,
                )
                val linkWave = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalOutfitId,
                    name = "Starter Wave Link",
                    assetType = ViewerSession.AT_LINK,
                    invType = 20,
                    description = "",
                    assetId = libWaveId,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            personalOutfitId to InventoryFolder(personalOutfitId, myOutfitsId, "Mixed Outfit", 47, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            objectsId to emptyList(),
                            libOutfitId to listOf(libShirt, libHat, libWave),
                            personalOutfitId to listOf(linkShirt1, linkShirt2, linkHat, linkWave),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId, personalOutfitId),
                    ),
                )

                val skippedNotice = CompletableDeferred<ViewerNotice.Error>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error && it.text.contains("Skipped 1 item") } as ViewerNotice.Error
                    val _ = skippedNotice.complete(err)
                }

                val result = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                val notice = withTimeout(5_000L) { skippedNotice.await() }
                collector.cancel()

                assertTrue("Expected partial Success, got $result", result is OutfitActionResult.Success)
                assertTrue(notice.text.contains("Mixed Outfit"))
                // Duplicate links to libShirt must result in only 1 copy request for libShirtId.
                assertEquals(1, ais.copiedItems.count { it.first == libShirtId.toString() })
                assertEquals(1, ais.copiedItems.count { it.first == libHatId.toString() })
                assertEquals(1, ais.copiedItems.count { it.first == libWaveId.toString() })
                assertEquals(listOf(copiedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertTrue(sim.rezzedAttachments.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearFolderOutfitItemsResultReleasesOutfitMutationMutexDuringLibraryCopy(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val shoppingFolderId = UUID.randomUUID()
        val libShirtId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()
        val personalJacketId = UUID.randomUUID()

        val copyEntered = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ ->
                        val _ = copyEntered.complete(Unit)
                        releaseCopy.await()
                        copiedShirtId.toString()
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

                val libShirt = InventoryItem(
                    id = libShirtId,
                    parentId = libOutfitId,
                    name = "Starter Shirt",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.SHIRT.code,
                    ownerId = libOwnerId,
                )
                val libShirtLink = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = shoppingFolderId,
                    name = "Starter Shirt Link",
                    assetType = ViewerSession.AT_LINK,
                    invType = 18,
                    description = "",
                    assetId = libShirtId,
                    flags = WearableType.SHIRT.code,
                )
                val personalJacket = InventoryItem(
                    id = personalJacketId,
                    parentId = clothingId,
                    name = "Personal Jacket",
                    assetType = 5,
                    invType = 18,
                    description = "",
                    assetId = UUID.randomUUID(),
                    flags = WearableType.JACKET.code,
                    ownerId = sim.agent,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            shoppingFolderId to InventoryFolder(shoppingFolderId, rootId, "Shopping Box", -1, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to listOf(personalJacket),
                            libOutfitId to listOf(libShirt),
                            shoppingFolderId to listOf(libShirtLink),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId, shoppingFolderId),
                    ),
                )

                val wearJob = scope.async { session.wearFolderOutfitItemsResult(shoppingFolderId) }
                withTimeout(5_000L) { copyEntered.await() }

                assertFalse(
                    "outfitMutationMutex should not be held while wearFolderOutfitItemsResult copies library items",
                    session.isOutfitMutationBusy.value,
                )
                val personalResult = session.wearItemResult(personalJacket, replace = false)
                assertTrue("Expected personal wear to succeed while folder library copy is in flight, got $personalResult", personalResult is OutfitActionResult.Success)

                val _ = releaseCopy.complete(Unit)
                val wearResult = withTimeout(5_000L) { wearJob.await() }
                assertTrue("Expected Success from wearFolderOutfitItemsResult, got $wearResult", wearResult is OutfitActionResult.Success)
                assertEquals(1, (wearResult as OutfitActionResult.Success).itemCount)
                withTimeout(5_000L) {
                    session.wornWearables.first { worn ->
                        worn[WearableType.SHIRT]?.any { it.itemId == copiedShirtId } == true
                    }
                }
                assertEquals(listOf(personalJacketId), session.wornWearables.value[WearableType.JACKET]?.map { it.itemId })
                assertEquals(listOf(copiedShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultBatchesMultiFolderFallbackRefreshesIntoSinglePost(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()

        val shirtAssetId = UUID.randomUUID()
        val eyesAssetId = UUID.randomUUID()
        val hatAssetId = UUID.randomUUID()
        val waveAssetId = UUID.randomUUID()

        val libShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = shirtAssetId,
            flags = WearableType.SHIRT.code,
            ownerId = libOwnerId,
        )
        val libEyes = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Eyes",
            assetType = 13,
            invType = 18,
            description = "",
            assetId = eyesAssetId,
            flags = WearableType.EYES.code,
            ownerId = libOwnerId,
        )
        val libHat = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = hatAssetId,
            ownerId = libOwnerId,
        )
        val libWave = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Wave",
            assetType = ViewerSession.AT_GESTURE,
            invType = 20,
            description = "",
            assetId = waveAssetId,
            ownerId = libOwnerId,
        )

        val fetchPosts = CopyOnWriteArrayList<List<UUID>>()
        FakeSim().use { sim ->
            val copiedShirt = libShirt.copy(id = UUID.randomUUID(), parentId = clothingId, ownerId = sim.agent)
            val copiedEyes = libEyes.copy(id = UUID.randomUUID(), parentId = bodyPartsId, ownerId = sim.agent)
            val copiedHat = libHat.copy(id = UUID.randomUUID(), parentId = objectsId, ownerId = sim.agent)
            val copiedWave = libWave.copy(id = UUID.randomUUID(), parentId = gesturesId, ownerId = sim.agent)
            val copiedByFolder = mapOf(
                clothingId to listOf(copiedShirt),
                bodyPartsId to listOf(copiedEyes),
                objectsId to listOf(copiedHat),
                gesturesId to listOf(copiedWave),
            )
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/fetch") -> {
                        val requested = parseRequestedFolderIds(body)
                        val _ = fetchPosts.add(requested)
                        val reply = mapOf(
                            "folders" to requested.map { fid ->
                                llsdFolderEntry(fid, copiedByFolder[fid].orEmpty())
                            },
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                myOutfitsId = myOutfitsId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                http = http,
                extraInventoryFolders = listOf(
                    InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                    InventoryFolder(gesturesId, rootId, "Gestures", ViewerSession.AT_GESTURE, 1),
                ),
            )
            try {
                // Returning empty string simulates an unconfirmed copy requiring fallback folder refresh.
                val ais = RecordingAis(onCopyItem = { _, _, _ -> "" })
                injectRepository(session, ais)
                markWearablesSynced(session)

                val links = listOf(
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Shirt Link", ViewerSession.AT_LINK, 18, "", libShirt.id, WearableType.SHIRT.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Eyes Link", ViewerSession.AT_LINK, 18, "", libEyes.id, WearableType.EYES.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Hat Link", ViewerSession.AT_LINK, 6, "", libHat.id),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Wave Link", ViewerSession.AT_LINK, 20, "", libWave.id),
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            personalOutfitId to InventoryFolder(personalOutfitId, myOutfitsId, "Mixed Outfit", 47, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            bodyPartsId to emptyList(),
                            objectsId to emptyList(),
                            gesturesId to emptyList(),
                            libOutfitId to listOf(libShirt, libEyes, libHat, libWave),
                            personalOutfitId to links,
                        ),
                        loaded = setOf(rootId, cofId, clothingId, bodyPartsId, objectsId, gesturesId, myOutfitsId, libOutfitId, personalOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertEquals(4, (result as OutfitActionResult.Success).itemCount)
                assertEquals(
                    "Expected all 4 destination folders to be refreshed in a single FetchInventoryDescendents2 POST, got $fetchPosts",
                    1,
                    fetchPosts.size,
                )
                assertEquals(
                    setOf(clothingId, bodyPartsId, objectsId, gesturesId),
                    fetchPosts[0].toSet(),
                )
                assertEquals(listOf(copiedShirt.id), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertEquals(listOf(copiedEyes.id), session.wornWearables.value[WearableType.EYES]?.map { it.itemId })
                sim.rezzedAttachmentsSignal.awaitCondition(what = "copied hat rezzed") {
                    copiedHat.id in sim.rezzedAttachments
                }
                sim.activatedGesturesSignal.awaitCondition(what = "copied gesture activated") {
                    copiedWave.id in sim.activatedGestures
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultForcedBatchRefreshWaitsForStaleInFlightFolderFetch(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()

        val libShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerId = libOwnerId,
        )
        val libHat = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = libOwnerId,
        )

        val staleFetchEntered = CompletableDeferred<Unit>()
        val releaseStaleFetch = CompletableDeferred<Unit>()
        val staleFetchCompleted = java.util.concurrent.atomic.AtomicBoolean(false)
        val batchFetchSawStaleComplete = java.util.concurrent.atomic.AtomicBoolean(false)
        val copiesCompleted = AtomicInteger(0)
        val allCopiesDone = CompletableDeferred<Unit>()
        val fetchPosts = CopyOnWriteArrayList<List<UUID>>()

        FakeSim().use { sim ->
            val copiedShirt = libShirt.copy(id = UUID.randomUUID(), parentId = clothingId, ownerId = sim.agent)
            val copiedHat = libHat.copy(id = UUID.randomUUID(), parentId = objectsId, ownerId = sim.agent)

            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/fetch") -> {
                        val requested = parseRequestedFolderIds(body)
                        val _ = fetchPosts.add(requested)
                        if (requested == listOf(clothingId) && !staleFetchCompleted.get()) {
                            val _ = staleFetchEntered.complete(Unit)
                            releaseStaleFetch.await()
                            staleFetchCompleted.set(true)
                            // Pre-copy stale snapshot: does NOT contain copiedShirt.
                            val staleReply = mapOf("folders" to listOf(llsdFolderEntry(clothingId, emptyList())))
                            HttpResponse(200, Llsd.toXml(staleReply).toByteArray(Charsets.UTF_8))
                        } else {
                            batchFetchSawStaleComplete.set(staleFetchCompleted.get())
                            val byFolder = mapOf(
                                clothingId to listOf(copiedShirt),
                                objectsId to listOf(copiedHat),
                            )
                            val freshReply = mapOf(
                                "folders" to requested.map { fid -> llsdFolderEntry(fid, byFolder[fid].orEmpty()) },
                            )
                            HttpResponse(200, Llsd.toXml(freshReply).toByteArray(Charsets.UTF_8))
                        }
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                myOutfitsId = myOutfitsId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                http = http,
            )
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ ->
                        if (copiesCompleted.incrementAndGet() == 2) {
                            val _ = allCopiesDone.complete(Unit)
                        }
                        ""
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

                val links = listOf(
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Shirt Link", ViewerSession.AT_LINK, 18, "", libShirt.id, WearableType.SHIRT.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Hat Link", ViewerSession.AT_LINK, 6, "", libHat.id),
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            personalOutfitId to InventoryFolder(personalOutfitId, myOutfitsId, "Mixed Outfit", 47, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            objectsId to emptyList(),
                            libOutfitId to listOf(libShirt, libHat),
                            personalOutfitId to links,
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId, personalOutfitId),
                    ),
                )

                val staleFetchJob = async { session.fetchInventoryFolder(clothingId, force = true) }
                withTimeout(5_000L) { staleFetchEntered.await() }

                val wearJob = async { session.wearOutfitFolderResult(personalOutfitId, replace = true) }
                withTimeout(5_000L) { allCopiesDone.await() }
                // Give the forced batch refresh a moment to block on the stale in-flight clothingId fetch.
                delay(50L)
                assertEquals(
                    "Forced batch refresh must wait for stale in-flight fetch before issuing fresh POST",
                    1,
                    fetchPosts.size,
                )

                val _ = releaseStaleFetch.complete(Unit)
                withTimeout(5_000L) { staleFetchJob.await() }
                val result = withTimeout(5_000L) { wearJob.await() }

                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertTrue("Expected fresh batch POST to start only after stale fetch finished", batchFetchSawStaleComplete.get())
                assertEquals("Expected 1 stale POST + 1 fresh batched POST", 2, fetchPosts.size)
                assertEquals(setOf(clothingId, objectsId), fetchPosts[1].toSet())
                assertEquals(listOf(copiedShirt.id), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                sim.rezzedAttachmentsSignal.awaitCondition(what = "copied hat rezzed") {
                    copiedHat.id in sim.rezzedAttachments
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultIsolatesPartialFolderFailureDuringFallbackBatchRefresh(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()

        val libShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerId = libOwnerId,
        )
        val libHat = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Broken Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = libOwnerId,
        )
        val libWave = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Starter Wave",
            assetType = ViewerSession.AT_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = libOwnerId,
        )

        FakeSim().use { sim ->
            val copiedShirt = libShirt.copy(id = UUID.randomUUID(), parentId = clothingId, ownerId = sim.agent)
            val copiedWave = libWave.copy(id = UUID.randomUUID(), parentId = gesturesId, ownerId = sim.agent)
            val healthyByFolder = mapOf(
                clothingId to listOf(copiedShirt),
                gesturesId to listOf(copiedWave),
            )
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/fetch") -> {
                        val requested = parseRequestedFolderIds(body)
                        val goodFolders = requested.filter { it != objectsId }.map { fid ->
                            llsdFolderEntry(fid, healthyByFolder[fid].orEmpty())
                        }
                        val badFolders = if (objectsId in requested) {
                            listOf(mapOf("folder_id" to objectsId, "error" to "not found"))
                        } else {
                            emptyList()
                        }
                        val reply = mapOf(
                            "folders" to goodFolders,
                            "bad_folders" to badFolders,
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                myOutfitsId = myOutfitsId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                http = http,
                extraInventoryFolders = listOf(
                    InventoryFolder(gesturesId, rootId, "Gestures", ViewerSession.AT_GESTURE, 1),
                ),
            )
            try {
                val ais = RecordingAis(onCopyItem = { _, _, _ -> "" })
                injectRepository(session, ais)
                markWearablesSynced(session)

                val links = listOf(
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Shirt Link", ViewerSession.AT_LINK, 18, "", libShirt.id, WearableType.SHIRT.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Hat Link", ViewerSession.AT_LINK, 6, "", libHat.id),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Wave Link", ViewerSession.AT_LINK, 20, "", libWave.id),
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            personalOutfitId to InventoryFolder(personalOutfitId, myOutfitsId, "Mixed Outfit", 47, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            objectsId to emptyList(),
                            gesturesId to emptyList(),
                            libOutfitId to listOf(libShirt, libHat, libWave),
                            personalOutfitId to links,
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, gesturesId, myOutfitsId, libOutfitId, personalOutfitId),
                    ),
                )

                val skippedNotice = CompletableDeferred<ViewerNotice.Error>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error && it.text.contains("Skipped 1 item") } as ViewerNotice.Error
                    val _ = skippedNotice.complete(err)
                }

                val result = session.wearOutfitFolderResult(personalOutfitId, replace = true)
                val notice = withTimeout(5_000L) { skippedNotice.await() }
                collector.cancel()

                assertTrue("Expected partial Success, got $result", result is OutfitActionResult.Success)
                assertTrue(notice.text.contains("Mixed Outfit"))
                assertEquals(listOf(copiedShirt.id), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                sim.activatedGesturesSignal.awaitCondition(what = "healthy gesture activated") {
                    copiedWave.id in sim.activatedGestures
                }
                assertTrue("Failed folder attachment must not be rezzed", sim.rezzedAttachments.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultBatchedFallbackRefreshAvoidsSerialFolderDelayWaterfall(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val gesturesId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val personalOutfitId = UUID.randomUUID()

        val libShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Delayed Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
            ownerId = libOwnerId,
        )
        val libEyes = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Delayed Eyes",
            assetType = 13,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.EYES.code,
            ownerId = libOwnerId,
        )
        val libHat = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Delayed Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = libOwnerId,
        )
        val libWave = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Delayed Wave",
            assetType = ViewerSession.AT_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = libOwnerId,
        )

        val postCount = AtomicInteger(0)
        FakeSim().use { sim ->
            val copiedByFolder = mapOf(
                clothingId to listOf(libShirt.copy(id = UUID.randomUUID(), parentId = clothingId, ownerId = sim.agent)),
                bodyPartsId to listOf(libEyes.copy(id = UUID.randomUUID(), parentId = bodyPartsId, ownerId = sim.agent)),
                objectsId to listOf(libHat.copy(id = UUID.randomUUID(), parentId = objectsId, ownerId = sim.agent)),
                gesturesId to listOf(libWave.copy(id = UUID.randomUUID(), parentId = gesturesId, ownerId = sim.agent)),
            )
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "InventoryAPIv3" to "https://sim.test/ais",
                                "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/fetch") -> {
                        val _ = postCount.incrementAndGet()
                        val requested = parseRequestedFolderIds(body)
                        val reply = mapOf(
                            "folders" to requested.map { fid -> llsdFolderEntry(fid, copiedByFolder[fid].orEmpty()) },
                        )
                        HttpResponse(200, Llsd.toXml(reply).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = liveIoTestScope()
            val session = connectSession(
                sim = sim,
                scope = scope,
                rootId = rootId,
                cofId = cofId,
                clothingId = clothingId,
                objectsId = objectsId,
                myOutfitsId = myOutfitsId,
                libRootId = libRootId,
                libOutfitId = libOutfitId,
                http = http,
                extraInventoryFolders = listOf(
                    InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                    InventoryFolder(gesturesId, rootId, "Gestures", ViewerSession.AT_GESTURE, 1),
                ),
            )
            try {
                val ais = RecordingAis(onCopyItem = { _, _, _ -> "" })
                injectRepository(session, ais)
                markWearablesSynced(session)

                val links = listOf(
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Shirt Link", ViewerSession.AT_LINK, 18, "", libShirt.id, WearableType.SHIRT.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Eyes Link", ViewerSession.AT_LINK, 18, "", libEyes.id, WearableType.EYES.code),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Hat Link", ViewerSession.AT_LINK, 6, "", libHat.id),
                    InventoryItem(UUID.randomUUID(), personalOutfitId, "Wave Link", ViewerSession.AT_LINK, 20, "", libWave.id),
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        folders = session.inventory.value.folders + (
                            personalOutfitId to InventoryFolder(personalOutfitId, myOutfitsId, "Delayed Outfit", 47, 1)
                            ),
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            bodyPartsId to emptyList(),
                            objectsId to emptyList(),
                            gesturesId to emptyList(),
                            libOutfitId to listOf(libShirt, libEyes, libHat, libWave),
                            personalOutfitId to links,
                        ),
                        loaded = setOf(rootId, cofId, clothingId, bodyPartsId, objectsId, gesturesId, myOutfitsId, libOutfitId, personalOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(personalOutfitId, replace = true)

                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertEquals(4, (result as OutfitActionResult.Success).itemCount)
                assertEquals("Expected 1 batched POST across 4 destination folders", 1, postCount.get())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
