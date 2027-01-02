package app.linkpoint.core

import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class LibraryAutoCopyBeforeWearTest : LibraryAutoCopyBeforeWearTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun cofSyncCoordinatorSyncAddItemsSkipsLibraryItemsAndClearsLibraryBaseOutfitFolder(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()

        val personalShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Personal Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
        )
        val libraryJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libOutfitId,
            name = "Library Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            ownerId = libOwnerId,
        )
        val personalLinkToLibrary = InventoryItem(
            id = UUID.randomUUID(),
            parentId = clothingId,
            name = "Link to Library Jacket",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "",
            assetId = libraryJacket.id,
            flags = WearableType.JACKET.code,
        )
        val libFolder = InventoryFolder(libOutfitId, libRootId, "Starter Outfit", 5, 1)
        val invFlow = MutableStateFlow(
            InventoryState(
                rootId = rootId,
                libraryRootId = libRootId,
                libraryOwnerId = libOwnerId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                    clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                    libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                    libOutfitId to libFolder,
                ),
                items = mapOf(
                    cofId to emptyList(),
                    clothingId to listOf(personalShirt, personalLinkToLibrary),
                    libOutfitId to listOf(libraryJacket),
                ),
                loaded = setOf(cofId, clothingId, libOutfitId),
            ),
        )
        val ais = RecordingAis()
        val repo = InventoryRepository(ais, UdpInventoryDataSource())
        val coordinator = CofSyncCoordinator(
            mutex = Mutex(),
            currentCofId = { cofId },
            inventoryFlow = invFlow,
            fetchFolder = {},
            repositoryProvider = { repo },
            onSyncFailure = { _, _ -> },
        )

        val ok = coordinator.syncAddItems(
            itemsToLink = listOf(personalShirt, libraryJacket, personalLinkToLibrary),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(libFolder),
        ).succeeded
        assertTrue(ok)
        assertEquals(1, ais.createdLinks.size)
        assertEquals(personalShirt.id.toString(), ais.createdLinks.single().targetId)
        assertEquals(ViewerSession.AT_LINK, ais.createdLinks.single().assetType)
        assertTrue(ais.createdLinks.none { it.targetId == libraryJacket.id.toString() })
        assertTrue(ais.createdLinks.none { it.assetType == ViewerSession.AT_LINK_FOLDER })
    }

    @Test
    fun wearItemResultCopiesLibraryWearableToPersonalInventoryAndLinksPersonalCopyInCof(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libShirtId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()
        val cofLinkedSignal = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ -> copiedShirtId.toString() },
                    onCreateLink = { _, targetId, _, _, _, _ ->
                        if (targetId == copiedShirtId.toString()) {
                            val _ = cofLinkedSignal.complete(Unit)
                        }
                        UUID.randomUUID().toString()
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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            libOutfitId to listOf(libShirt),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearItemResult(libShirt, replace = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertTrue(
                    "Expected copy notice detail, got ${(result as OutfitActionResult.Success).detail}",
                    result.detail.orEmpty().contains("My Inventory", ignoreCase = true),
                )

                withTimeout(5_000L) { cofLinkedSignal.await() }

                assertEquals(1, ais.copiedItems.size)
                assertEquals(libShirtId.toString(), ais.copiedItems.single().first)
                assertEquals(clothingId.toString(), ais.copiedItems.single().second)

                val personalCopy = session.inventory.value.findItem(copiedShirtId)
                assertNotNull(personalCopy)
                assertEquals(sim.agent, personalCopy!!.ownerId)
                assertFalse(session.inventory.value.isLibraryItem(personalCopy))

                val wornShirts = session.wornWearables.value[WearableType.SHIRT].orEmpty()
                assertEquals(listOf(copiedShirtId), wornShirts.map { it.itemId })
                assertEquals(listOf(copiedShirtId.toString()), ais.createdLinks.map { it.targetId })
                assertTrue(ais.createdLinks.none { it.targetId == libShirtId.toString() })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearItemResultBlockedByRlvaDoesNotCopyLibraryItem(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                markWearablesSynced(session)
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@addoutfit=n")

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearItemResult(libShirt, replace = true)
                assertTrue("Expected BlockedByRlva, got $result", result is OutfitActionResult.BlockedByRlva)
                assertTrue("RLVa block must prevent copying Library item", ais.copiedItems.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearItemResultCopyFailureEmitsErrorNoticeAndDoesNotWear(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ -> throw IOException("Copy service unavailable") },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val errorNotice = CompletableDeferred<ViewerNotice.Error>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
                    val _ = errorNotice.complete(err)
                }
                val _ = session.wearItemResult(libShirt, replace = true)
                val received = withTimeout(5_000L) { errorNotice.await() }
                collector.cancel()

                assertTrue(received.text.contains("Copy service unavailable"))
                assertTrue(session.wornWearables.value.isEmpty())
                assertTrue(ais.createdLinks.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun attachInventoryItemResultCopiesLibraryAttachmentToPersonalInventoryAndLinksPersonalCopyInCof(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libObjId = UUID.randomUUID()
        val copiedObjId = UUID.randomUUID()
        val cofLinkedSignal = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ -> copiedObjId.toString() },
                    onCreateLink = { _, targetId, _, _, _, _ ->
                        if (targetId == copiedObjId.toString()) {
                            val _ = cofLinkedSignal.complete(Unit)
                        }
                        UUID.randomUUID().toString()
                    },
                )
                injectRepository(session, ais)

                val libObj = InventoryItem(
                    id = libObjId,
                    parentId = libOutfitId,
                    name = "Starter Hat",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            objectsId to emptyList(),
                            libOutfitId to listOf(libObj),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.attachInventoryItemResult(libObj, attachmentPt = 2, add = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertTrue((result as OutfitActionResult.Success).detail.orEmpty().contains("My Inventory", ignoreCase = true))

                withTimeout(5_000L) { cofLinkedSignal.await() }

                assertEquals(1, ais.copiedItems.size)
                assertEquals(libObjId.toString(), ais.copiedItems.single().first)
                assertEquals(objectsId.toString(), ais.copiedItems.single().second)

                val personalCopy = session.inventory.value.findItem(copiedObjId)
                assertNotNull(personalCopy)
                assertEquals(sim.agent, personalCopy!!.ownerId)
                assertFalse(session.inventory.value.isLibraryItem(personalCopy))
                sim.rezzedAttachmentsSignal.awaitCondition(what = "copied attachment rezzed") {
                    copiedObjId in sim.rezzedAttachments
                }
                assertEquals(listOf(copiedObjId), sim.rezzedAttachments.toList())
                assertEquals(listOf(copiedObjId.toString()), ais.createdLinks.map { it.targetId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearItemResultSuppressesDuplicateInFlightLibraryCopyAndCleansUpAfterCompletion(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libShirtId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()
        val copyEntered = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()
        val cofLinkedSignal = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ ->
                        val _ = copyEntered.complete(Unit)
                        releaseCopy.await()
                        copiedShirtId.toString()
                    },
                    onCreateLink = { _, targetId, _, _, _, _ ->
                        if (targetId == copiedShirtId.toString()) {
                            val _ = cofLinkedSignal.complete(Unit)
                        }
                        UUID.randomUUID().toString()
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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            clothingId to emptyList(),
                            libOutfitId to listOf(libShirt),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val first = session.wearItemResult(libShirt, replace = true)
                assertTrue("Expected Success, got $first", first is OutfitActionResult.Success)
                assertEquals(
                    "Copying \"Starter Shirt\" to My Inventory to wear…",
                    (first as OutfitActionResult.Success).detail,
                )

                withTimeout(5_000L) { copyEntered.await() }

                val duplicate = session.wearItemResult(libShirt, replace = true)
                assertTrue("Expected Success for duplicate in-flight copy, got $duplicate", duplicate is OutfitActionResult.Success)
                assertEquals(
                    "Already copying \"Starter Shirt\" to My Inventory…",
                    (duplicate as OutfitActionResult.Success).detail,
                )
                assertEquals(1, ais.copiedItems.size)

                val _ = releaseCopy.complete(Unit)
                withTimeout(5_000L) { cofLinkedSignal.await() }

                assertEquals(1, ais.copiedItems.size)
                assertEquals(listOf(copiedShirtId), session.wornWearables.value[WearableType.SHIRT].orEmpty().map { it.itemId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun attachInventoryItemResultCopyFailureEmitsErrorNoticeAndAllowsRetry(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val libObjId = UUID.randomUUID()
        val copiedObjId = UUID.randomUUID()
        var copyAttempts = 0
        val cofLinkedSignal = CompletableDeferred<Unit>()

        FakeSim().use { sim ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCopyItem = { _, _, _ ->
                        copyAttempts += 1
                        if (copyAttempts == 1) {
                            throw IOException("Attachment copy service unavailable")
                        }
                        copiedObjId.toString()
                    },
                    onCreateLink = { _, targetId, _, _, _, _ ->
                        if (targetId == copiedObjId.toString()) {
                            val _ = cofLinkedSignal.complete(Unit)
                        }
                        UUID.randomUUID().toString()
                    },
                )
                injectRepository(session, ais)

                val libObj = InventoryItem(
                    id = libObjId,
                    parentId = libOutfitId,
                    name = "Starter Hat",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            objectsId to emptyList(),
                            libOutfitId to listOf(libObj),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val errorNotice = CompletableDeferred<ViewerNotice.Error>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
                    val _ = errorNotice.complete(err)
                }

                val first = session.attachInventoryItemResult(libObj, attachmentPt = 2, add = false)
                assertTrue("Expected Success, got $first", first is OutfitActionResult.Success)
                assertEquals(
                    "Copying \"Starter Hat\" to My Inventory to attach…",
                    (first as OutfitActionResult.Success).detail,
                )

                val received = withTimeout(5_000L) { errorNotice.await() }
                collector.cancel()

                assertTrue(received.text.contains("Attachment copy service unavailable"))
                assertTrue(sim.rezzedAttachments.isEmpty())
                assertTrue(ais.createdLinks.isEmpty())

                // Verify inFlightLibraryItemCopies was cleared in finally so retry succeeds.
                val retry = session.attachInventoryItemResult(libObj, attachmentPt = 2, add = true)
                assertTrue("Expected Success on retry, got $retry", retry is OutfitActionResult.Success)
                assertEquals(
                    "Copying \"Starter Hat\" to My Inventory to add…",
                    (retry as OutfitActionResult.Success).detail,
                )

                withTimeout(5_000L) { cofLinkedSignal.await() }
                sim.rezzedAttachmentsSignal.awaitCondition(what = "retried copied attachment rezzed") {
                    copiedObjId in sim.rezzedAttachments
                }
                assertEquals(2, ais.copiedItems.size)
                assertEquals(listOf(copiedObjId), sim.rezzedAttachments.toList())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultAbortsBeforeLiveMutationWhenCofBecomesUnloadedDuringLibraryCopy(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        val existingShapeId = UUID.randomUUID()
        val existingShapeAssetId = UUID.randomUUID()
        val existingShirtId = UUID.randomUUID()
        val existingShirtAssetId = UUID.randomUUID()
        val existingAttachmentId = UUID.randomUUID()
        val existingGestureId = UUID.randomUUID()
        val existingGestureAssetId = UUID.randomUUID()

        val libShirtId = UUID.randomUUID()
        val libHatId = UUID.randomUUID()
        val libWaveId = UUID.randomUUID()
        val copiedIdsBySource = mapOf(
            libShirtId.toString() to UUID.randomUUID(),
            libHatId.toString() to UUID.randomUUID(),
            libWaveId.toString() to UUID.randomUUID(),
        )

        val failCofHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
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

                "https://sim.test/inv" -> HttpResponse(500, "COF unavailable".toByteArray())

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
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
                http = failCofHttp,
                activeGestures = listOf(existingGestureId to existingGestureAssetId),
            )
            try {
                val notices = session.notices.recordIn(scope)
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { itemId, _, _ ->
                        // Simulate COF becoming unloaded while outfitMutationMutex is released during library copying.
                        val currentInv = session.inventory.value
                        if (cofId in currentInv.loaded) {
                            setInventory(session, currentInv.copy(loaded = currentInv.loaded - cofId))
                        }
                        copiedIdsBySource.getValue(itemId).toString()
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(
                    session,
                    mapOf(
                        WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, existingShapeId, existingShapeAssetId)),
                        WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, existingShirtId, existingShirtAssetId)),
                    ),
                )
                val _ = session.activeGestures.awaitState(what = "initial active gesture") { list ->
                    list.any { it.itemId == existingGestureId }
                }
                val selfLocalId = 9101L
                session.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = sim.agent,
                        pcode = PCode.AVATAR,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 9102L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = existingAttachmentId,
                    ),
                )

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
                    name = "Starter Hat",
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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            libOutfitId to listOf(libShirt, libHat, libWave),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val wearablesBefore = session.wornWearables.value
                val gesturesBefore = session.activeGestures.value.map { it.itemId }
                val packetsBefore = sim.receivedMessageIds.size

                val result = session.wearOutfitFolderResult(libOutfitId, replace = true)
                assertTrue("Expected Failed result when COF reload fails after library copy, got $result", result is OutfitActionResult.Failed)
                assertTrue(result.noticeAlreadyEmitted)
                val reason = (result as OutfitActionResult.Failed).reason
                assertTrue("Expected failure reason to mention Starter Outfit, got: $reason", reason.contains("Starter Outfit"))
                val errNotice = notices.awaitStateValue(what = "COF load failure notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE)
                    }
                }
                assertEquals(reason, errNotice.text)
                assertEquals("Worn wearables must remain unchanged", wearablesBefore, session.wornWearables.value)
                assertEquals("Active gestures must remain unchanged", gesturesBefore, session.activeGestures.value.map { it.itemId })
                assertEquals(
                    "Live scene attachments must remain unchanged",
                    listOf(existingAttachmentId),
                    session.scene.bodyAttachmentsOf(selfLocalId).mapNotNull { it.attachItemId },
                )
                val newPackets = sim.receivedMessageIds.drop(packetsBefore)
                assertTrue("Must not send AgentSetAppearance", Msg.AgentSetAppearance !in newPackets)
                assertTrue("Must not send AgentIsNowWearing", Msg.AgentIsNowWearing !in newPackets)
                assertTrue("Must not send ObjectDetach", Msg.ObjectDetach !in newPackets)
                assertTrue("Must not send RezMultipleAttachmentsFromInv", Msg.RezMultipleAttachmentsFromInv !in newPackets)
                assertTrue("Must not send RemoveInventoryItem", Msg.RemoveInventoryItem !in newPackets)
                assertTrue("Must not send ActivateGestures", Msg.ActivateGestures !in newPackets)
                assertTrue("Must not send DeactivateGestures", Msg.DeactivateGestures !in newPackets)
                assertTrue("Must not create COF links on abort", ais.createdLinks.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultCopiesLibraryOutfitFolderToPersonalInventoryAndLinksPersonalCopiesInCof(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        val libShirtId = UUID.randomUUID()
        val libHatId = UUID.randomUUID()
        val libWaveId = UUID.randomUUID()
        val copiedIdsBySource = mapOf(
            libShirtId.toString() to UUID.randomUUID(),
            libHatId.toString() to UUID.randomUUID(),
            libWaveId.toString() to UUID.randomUUID(),
        )

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { itemId, _, _ -> copiedIdsBySource.getValue(itemId).toString() },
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
                    name = "Starter Hat",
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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(
                            cofId to emptyList(),
                            libOutfitId to listOf(libShirt, libHat, libWave),
                        ),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(libOutfitId, replace = true)
                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                val ok = result as OutfitActionResult.Success
                assertEquals(3, ok.itemCount)
                assertTrue(ok.detail.orEmpty().contains("My Inventory", ignoreCase = true))

                // Personal folder created under My Outfits with FT_OUTFIT (47).
                assertEquals(1, ais.createdFolders.size)
                assertEquals(myOutfitsId.toString(), ais.createdFolders.single().first)
                assertEquals("Starter Outfit", ais.createdFolders.single().second)
                assertEquals(47, ais.createdFolders.single().third)
                assertEquals(47, session.inventory.value.folders[createdFolderId]?.typeDefault)
                assertTrue(ais.purgedFolders.isEmpty())
                assertTrue(ais.deletedFolders.isEmpty())

                // All three items copied into the new personal folder.
                assertEquals(3, ais.copiedItems.size)
                assertTrue(ais.copiedItems.all { it.second == createdFolderId.toString() })

                val expectedShirtCopy = copiedIdsBySource.getValue(libShirtId.toString())
                val expectedHatCopy = copiedIdsBySource.getValue(libHatId.toString())
                val expectedWaveCopy = copiedIdsBySource.getValue(libWaveId.toString())

                // Personal copies worn/attached/activated, never Library UUIDs.
                assertEquals(listOf(expectedShirtCopy), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                sim.rezzedAttachmentsSignal.awaitCondition(what = "copied outfit attachment rezzed") {
                    expectedHatCopy in sim.rezzedAttachments
                }
                assertTrue(expectedHatCopy in sim.rezzedAttachments)
                assertFalse(libHatId in sim.rezzedAttachments)

                // COF links point ONLY to personal copies and the new personal folder.
                val linkedTargets = ais.createdLinks.filter { it.assetType == ViewerSession.AT_LINK }.map { it.targetId }.toSet()
                assertEquals(
                    setOf(expectedShirtCopy.toString(), expectedHatCopy.toString(), expectedWaveCopy.toString()),
                    linkedTargets,
                )
                val folderLinks = ais.createdLinks.filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                assertEquals(1, folderLinks.size)
                assertEquals(createdFolderId.toString(), folderLinks.single().targetId)
                assertNotEquals(libOutfitId.toString(), folderLinks.single().targetId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultBlockedByRlvaCreatesNoPersonalFolderOrCopies(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis()
                injectRepository(session, ais)
                markWearablesSynced(session)
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@addoutfit=n")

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(libOutfitId, replace = false)
                assertTrue("Expected BlockedByRlva, got $result", result is OutfitActionResult.BlockedByRlva)
                assertTrue("RLVa block must not create a personal folder", ais.createdFolders.isEmpty())
                assertTrue("RLVa block must not copy Library items", ais.copiedItems.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultCopyFailureEmitsErrorAndAbortsWithoutStrippingCurrentOutfit(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        val existingShirtId = UUID.randomUUID()
        val existingWornShirt = WornWearable(WearableType.SHIRT, existingShirtId, UUID.randomUUID(), "Existing Shirt")

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { _, _, _ -> throw IOException("Inventory copy rejected") },
                )
                injectRepository(session, ais)
                markWearablesSynced(session, mapOf(WearableType.SHIRT to listOf(existingWornShirt)))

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val errorNotice = CompletableDeferred<ViewerNotice.Error>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    val err = session.notices.first { it is ViewerNotice.Error } as ViewerNotice.Error
                    val _ = errorNotice.complete(err)
                }

                val result = session.wearOutfitFolderResult(libOutfitId, replace = true)
                val received = withTimeout(5_000L) { errorNotice.await() }
                collector.cancel()

                assertTrue("Expected Failed, got $result", result is OutfitActionResult.Failed)
                assertTrue(received.text.contains("Inventory copy rejected"))
                // Empty destination folder created with FT_OUTFIT (47) must be purged and removed on total copy failure.
                assertEquals(1, ais.createdFolders.size)
                assertEquals(47, ais.createdFolders.single().third)
                assertEquals(listOf(createdFolderId.toString()), ais.purgedFolders)
                assertEquals(listOf(createdFolderId.toString()), ais.deletedFolders)
                assertEquals(null, session.inventory.value.folders[createdFolderId])
                // Current outfit must remain intact.
                assertEquals(listOf(existingShirtId), session.wornWearables.value[WearableType.SHIRT]?.map { it.itemId })
                assertTrue(ais.createdLinks.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultCopyFailurePreservesOriginalFailureWhenRollbackThrows(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { _, _, _ -> throw IOException("Inventory copy rejected") },
                    onPurgeFolder = { throw IllegalStateException("Purge rejected") },
                    onDeleteFolder = { throw IllegalStateException("Delete rejected") },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(libOutfitId, replace = true)

                assertTrue("Expected Failed, got $result", result is OutfitActionResult.Failed)
                assertTrue(
                    "Expected original copy failure message, got $result",
                    (result as OutfitActionResult.Failed).reason.contains("Inventory copy rejected"),
                )
                // Both purge and delete were attempted even though purge threw.
                assertEquals(listOf(createdFolderId.toString()), ais.purgedFolders)
                assertEquals(listOf(createdFolderId.toString()), ais.deletedFolders)
                assertTrue(ais.createdLinks.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultPartialCopySuccessKeepsDestinationFolder(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()
        val createdFolderId = UUID.randomUUID()

        val libShirtId = UUID.randomUUID()
        val libHatId = UUID.randomUUID()
        val copiedShirtId = UUID.randomUUID()

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ -> createdFolderId.toString() },
                    onCopyItem = { itemId, _, _ ->
                        if (itemId == libShirtId.toString()) {
                            copiedShirtId.toString()
                        } else {
                            throw IOException("Attachment copy rejected")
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
                    name = "Starter Hat",
                    assetType = 6,
                    invType = 6,
                    description = "",
                    assetId = UUID.randomUUID(),
                    ownerId = libOwnerId,
                )
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt, libHat)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val result = session.wearOutfitFolderResult(libOutfitId, replace = true)

                assertTrue("Expected Success, got $result", result is OutfitActionResult.Success)
                assertEquals(1, ais.createdFolders.size)
                assertEquals(47, ais.createdFolders.single().third)
                assertTrue("Partial copy success must not purge destination folder", ais.purgedFolders.isEmpty())
                assertTrue("Partial copy success must not delete destination folder", ais.deletedFolders.isEmpty())
                assertEquals(47, session.inventory.value.folders[createdFolderId]?.typeDefault)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun wearOutfitFolderResultRejectsConcurrentDuplicateLibraryFolderCopy(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libOutfitId = UUID.randomUUID()

        val copyStarted = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()
        val createFolderCalls = AtomicInteger(0)

        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = connectSession(sim, scope, rootId, cofId, clothingId, objectsId, myOutfitsId, libRootId, libOutfitId)
            try {
                val ais = RecordingAis(
                    onCreateFolder = { _, _, _ ->
                        val _ = createFolderCalls.incrementAndGet()
                        val _ = copyStarted.complete(Unit)
                        releaseCopy.await()
                        UUID.randomUUID().toString()
                    },
                )
                injectRepository(session, ais)
                markWearablesSynced(session)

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
                setInventory(
                    session,
                    session.inventory.value.copy(
                        items = mapOf(cofId to emptyList(), libOutfitId to listOf(libShirt)),
                        loaded = setOf(rootId, cofId, clothingId, objectsId, myOutfitsId, libOutfitId),
                    ),
                )

                val firstJob = async { session.wearOutfitFolderResult(libOutfitId, replace = true) }
                withTimeout(5_000L) { copyStarted.await() }

                val secondResult = session.wearOutfitFolderResult(libOutfitId, replace = true)
                assertTrue("Expected concurrent tap to be rejected, got $secondResult", secondResult is OutfitActionResult.Failed)
                assertTrue((secondResult as OutfitActionResult.Failed).reason.contains("Already copying", ignoreCase = true))

                val _ = releaseCopy.complete(Unit)
                val firstResult = firstJob.await()
                assertTrue("Expected first copy to succeed, got $firstResult", firstResult is OutfitActionResult.Success)
                assertEquals(1, createFolderCalls.get())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
