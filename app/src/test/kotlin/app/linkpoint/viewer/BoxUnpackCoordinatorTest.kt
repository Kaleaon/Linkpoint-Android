package app.linkpoint.viewer

import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.ui.worldActionUnpackStatusMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@OptIn(ExperimentalCoroutinesApi::class)
class BoxUnpackCoordinatorTest {

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val parentFolderId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val receivedFolderId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val destFolderId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    private val objectsFolderId = UUID.fromString("55555555-5555-4555-8555-555555555555")

    private fun testTiming(): BoxUnpackTiming = BoxUnpackTiming(
        rezPollAttempts = 4,
        rezPollDelayMs = 100L,
        taskInventoryPollAttempts = 4,
        taskInventoryPollDelayMs = 100L,
        copyItemDelayMs = 10L,
        verifyPollIntervalMs = 100L,
        verifyIdleTimeoutMs = 300L,
        verifyMaxTimeoutMs = 1_000L,
        returnDeliveryTimeoutMs = 150L,
        returnPollIntervalMs = 50L,
        returnMaxTimeoutMs = 300L,
    )

    private fun sampleBoxItem(
        name: String = "Cyberpunk Outfit Box",
        ownerMask: Long = InventoryItem.PERM_COPY,
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = parentFolderId,
        name = name,
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
        ownerMask = ownerMask,
    )

    private fun sampleTaskItems(
        count: Int,
        noCopyIndex: Int = -1,
    ): List<TaskInventoryItem> = (0 until count).map { idx ->
        TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Item ${idx + 1}",
            description = "",
            assetType = 5,
            invType = 5,
            ownerMask = if (idx == noCopyIndex) 0L else InventoryItem.PERM_COPY,
        )
    }

    private class FakeBoxUnpackGateway(
        var connected: Boolean = true,
        var canRezAllowed: Boolean = true,
        var canOpenInventoryAllowed: Boolean = true,
        var canEditAllowed: Boolean = true,
        var selfUuid: UUID? = UUID.fromString("11111111-1111-4111-8111-111111111111"),
        var activeGroupUuid: UUID? = null,
        val receivedFolder: UUID = UUID.fromString("33333333-3333-4333-8333-333333333333"),
        var objectsFolder: UUID? = UUID.fromString("55555555-5555-4555-8555-555555555555"),
    ) : BoxUnpackGateway {
        val sceneObjects = mutableListOf<SimObject>()
        val props = mutableMapOf<UUID, ObjectPropertiesInfo>()
        val taskStates = mutableMapOf<UUID, TaskInventoryLoadState>()
        val taskInvs = mutableMapOf<UUID, List<TaskInventoryItem>>()
        val folderItems = mutableMapOf<UUID, MutableSet<UUID>>()
        val deliveriesFlow = MutableSharedFlow<InventoryDeliveryEvent>(
            extraBufferCapacity = 32,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        val rezCalls = mutableListOf<InventoryItem>()
        val requestTaskInventoryCalls = mutableListOf<Long>()
        val createFolderCalls = mutableListOf<Pair<UUID, String>>()
        val removeFolderCalls = mutableListOf<UUID>()
        val copyCalls = mutableListOf<Triple<Long, UUID, UUID>>()
        val takeCalls = mutableListOf<Long>()
        val wearCalls = mutableListOf<UUID>()
        val tryOnCalls = mutableListOf<Pair<UUID, String>>()
        val fetchHistory = mutableListOf<Pair<UUID, Boolean>>()
        var fetchCalls: Int = 0

        var onResolveInventoryItem: (InventoryItem) -> InventoryItem = { it }
        var onCanEditObject: ((Long, UUID?) -> Boolean)? = null
        var onIsWritableUnpackParent: (InventoryItem) -> Boolean = { true }
        var onRez: (InventoryItem) -> Vec3 = { Vec3(128f, 128f, 30f) }
        var onRequestTaskInventory: (Long) -> Unit = { localId ->
            sceneObjects.firstOrNull { it.localId == localId }?.fullId?.let { id ->
                (taskStates[id] as? TaskInventoryLoadState.Loaded)?.let { loaded ->
                    taskStates[id] = TaskInventoryLoadState.Loaded(loaded.items.toList())
                }
            }
        }
        var circuitMarker = Any()
        var onCopy: () -> Unit = {}
        var onCaptureTransferFence: ((Long, UUID) -> app.linkpoint.core.ViewerSession.TaskInventoryTransferFence?)? = null
        var onFolderItemIdsRead: ((UUID, Set<UUID>) -> Unit)? = null
        var onCreateFolder: suspend (UUID, String) -> UUID = { _, _ ->
            UUID.fromString("44444444-4444-4444-8444-444444444444")
        }
        var onRemoveFolder: suspend (UUID) -> Unit = {}
        var onFetchFolder: suspend (UUID, Int) -> Unit = { _, _ -> }
        var onTakeObject: (Long) -> Unit = {}
        var regionHandle = 100L
        var sessionUuid = UUID.randomUUID()
        var onWearFolder: suspend (UUID) -> OutfitActionResult = { OutfitActionResult.Success(itemCount = 2) }
        var onTryOnFolder: suspend (UUID, String) -> OutfitActionResult = { _, _ -> OutfitActionResult.Success(itemCount = 2) }

        override fun isConnected(): Boolean = connected
        override fun canRez(): Boolean = canRezAllowed
        override fun canOpenInventory(): Boolean = canOpenInventoryAllowed
        override fun canEditObject(localId: Long, objectId: UUID?): Boolean = onCanEditObject?.invoke(localId, objectId) ?: canEditAllowed
        override fun selfId(): UUID? = selfUuid
        override fun activeGroupId(): UUID? = activeGroupUuid
        override fun sceneSnapshot(): List<SimObject> = sceneObjects.toList()
        override fun objectProperties(): Map<UUID, ObjectPropertiesInfo> = props.toMap()
        override fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState> = taskStates.toMap()
        override fun taskInventories(): Map<UUID, List<TaskInventoryItem>> = taskInvs.toMap()
        override val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent> = deliveriesFlow
        override fun folderItemIds(folderId: UUID): Set<UUID> {
            val result = folderItems[folderId]?.toSet().orEmpty()
            onFolderItemIdsRead?.invoke(folderId, result)
            return result
        }
        override fun resolveInventoryItem(item: InventoryItem): InventoryItem = onResolveInventoryItem(item)
        override fun isWritableUnpackParent(item: InventoryItem): Boolean = onIsWritableUnpackParent(item)
        override fun receivedItemsOrObjectsFolderId(): UUID = receivedFolder
        override fun objectsFolderId(): UUID? = objectsFolder

        override fun rezInventoryItem(item: InventoryItem): Vec3 {
            rezCalls += item
            return onRez(item)
        }

        override fun inspectObject(localId: Long) = Unit

        override fun requestTaskInventory(localId: Long) {
            requestTaskInventoryCalls += localId
            onRequestTaskInventory(localId)
        }

        override suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID {
            createFolderCalls += parentId to name
            return onCreateFolder(parentId, name)
        }

        override suspend fun removeInventoryFolderAsync(folderId: UUID) {
            removeFolderCalls += folderId
            onRemoveFolder(folderId)
        }

        override fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID): app.linkpoint.core.ViewerSession.TaskInventoryTransferFence? {
            onCaptureTransferFence?.let { return it(localId, objectId) }
            val account = selfUuid ?: return null
            val expectedCircuit = circuitMarker
            val fence = object : app.linkpoint.core.ViewerSession.TaskInventoryTransferFence {
                override fun isCurrent(): Boolean = connected && selfUuid == account && circuitMarker === expectedCircuit &&
                    sceneObjects.any { it.localId == localId && it.fullId == objectId }

                override fun copyToFolder(folderId: UUID, itemId: UUID): Boolean {
                    if (!isCurrent()) return false
                    copyTaskInventoryToFolder(localId, folderId, itemId)
                    return true
                }
            }
            return fence.takeIf { it.isCurrent() }
        }

        override fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) {
            copyCalls += Triple(localId, folderId, itemId)
            onCopy()
        }

        override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) {
            fetchCalls++
            fetchHistory += folderId to force
            onFetchFolder(folderId, fetchCalls)
        }

        override fun sceneContext(): BoxUnpackSceneContext? {
            val uuid = selfUuid
            return if (connected && uuid != null) {
                BoxUnpackSceneContext(uuid, sessionUuid, regionHandle)
            } else {
                null
            }
        }

        override fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean {
            if (sceneContext() != context) return false
            val current = sceneObjects.firstOrNull { it.localId == localId } ?: return false
            if (current.fullId != fullId) return false
            takeCalls += localId
            onTakeObject(localId)
            return true
        }

        override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult {
            wearCalls += folderId
            return onWearFolder(folderId)
        }

        override suspend fun tryOnFolderOutfitItemsResult(folderId: UUID, demoName: String): OutfitActionResult {
            tryOnCalls += folderId to demoName
            return onTryOnFolder(folderId, demoName)
        }

        fun addFolderItem(folderId: UUID, itemId: UUID = UUID.randomUUID()): UUID {
            folderItems.getOrPut(folderId) { LinkedHashSet() }.add(itemId)
            return itemId
        }
    }

    @Test
    fun unpackBoxItemWaitsForAllExpectedItemsBeforeCallingTakeObject() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 500L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val boxItems = sampleTaskItems(count = 3)
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Cyberpunk Outfit Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(boxItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }

        var takeCountAfterFirstItem = -1
        var takeCountAfterSecondItem = -1
        gateway.onFetchFolder = { folderId, attempt ->
            when (attempt) {
                1 -> {
                    val _ = gateway.addFolderItem(folderId)
                    // Also emit unrelated parent-folder deliveries; must not trigger early takeObject.
                    val _ = gateway.deliveriesFlow.tryEmit(
                        InventoryDeliveryEvent(
                            folderIds = setOf(parentFolderId),
                            items = listOf(
                                InventoryItem(
                                    id = UUID.randomUUID(),
                                    parentId = parentFolderId,
                                    name = "Unrelated 1",
                                    assetType = 5,
                                    invType = 5,
                                    description = "",
                                    assetId = UUID.randomUUID(),
                                ),
                                InventoryItem(
                                    id = UUID.randomUUID(),
                                    parentId = parentFolderId,
                                    name = "Unrelated 2",
                                    assetType = 5,
                                    invType = 5,
                                    description = "",
                                    assetId = UUID.randomUUID(),
                                ),
                            ),
                        ),
                    )
                    takeCountAfterFirstItem = gateway.takeCalls.size
                }

                2 -> {
                    takeCountAfterSecondItem = gateway.takeCalls.size
                    val _ = gateway.addFolderItem(folderId)
                }

                3 -> {
                    val _ = gateway.addFolderItem(folderId)
                }
            }
        }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackBoxItem(sampleBoxItem())
        advanceUntilIdle()

        assertEquals("Must not call takeObject after only 1 item", 0, takeCountAfterFirstItem)
        assertEquals("Must not call takeObject after only 2 items", 0, takeCountAfterSecondItem)
        assertEquals("Must call takeObject once all 3 items are verified", listOf(500L), gateway.takeCalls)
        assertEquals(1, succeededCount)

        val finalState = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $finalState", finalState is UnpackProgressState.Done)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_copied_and_returned, 3, 3, "Cyberpunk Outfit Box"),
            (finalState as UnpackProgressState.Done).summary,
        )
    }

    @Test
    fun unpackBoxItemKeepsBoxInWorldAndReportsPartialCountsOnTimeout() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 501L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val boxItems = sampleTaskItems(count = 3, noCopyIndex = 1)
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Rare Outfit Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(boxItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, attempt ->
            if (attempt == 1) {
                // Only 1 of 3 eligible items arrives before timeout.
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Rare Outfit Box"))
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertTrue("Must keep box in-world when fewer than expected items arrive", gateway.takeCalls.isEmpty())
        assertEquals(
            "Must transfer all 3 eligible items (2 copyable + 1 owned no-copy)",
            boxItems.map { it.itemId },
            gateway.copyCalls.map { it.third },
        )
        assertTrue(
            "Must not delete destination folder when at least one item arrived",
            gateway.removeFolderCalls.isEmpty(),
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Unconfirmed state, got $state", state is UnpackProgressState.Unconfirmed)
        val unconfirmed = state as UnpackProgressState.Unconfirmed
        assertEquals(501L, unconfirmed.boxLocalId)
        assertTrue(unconfirmed.hasNoCopyContents)
        assertEquals(
            UiText.PluralResource(
                R.plurals.unpack_unconfirmed_timeout,
                3,
                1,
                3,
                "Rare Outfit Box",
            ),
            unconfirmed.reason,
        )
        // Structurally equal data copied from an old card must not authorize recovery.
        var recovered = false
        coordinator.recoverUnconfirmed(unconfirmed.copy()) { recovered = true }
        assertFalse(recovered)
        assertTrue(coordinator.unpackProgress.value === unconfirmed)
        // Same local/full object IDs in a new simulator session are insufficient.
        gateway.circuitMarker = Any()
        coordinator.recoverUnconfirmed(unconfirmed) { recovered = true }
        assertFalse(recovered)
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
    }

    @Test
    fun unpackBoxItemMovesOwnedNoCopyItemsAndReturnsBoxOnSuccess() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 503L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val noCopyItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rezzedFullId,
                assetId = UUID.randomUUID(),
                name = "No-Copy Script",
                description = "",
                assetType = 10,
                invType = 10,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                ownerId = selfId,
            ),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "No-Copy Gacha Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(noCopyItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("No-Copy Gacha Box"))
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(listOf(503L), gateway.takeCalls)
        assertEquals(1, gateway.createFolderCalls.size)
        assertEquals(listOf(noCopyItems.single().itemId), gateway.copyCalls.map { it.third })
        assertTrue(gateway.removeFolderCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(1, done.unpackedItemCount)
        assertEquals(1, done.movedItemCount)
        assertEquals(0, done.skippedItemCount)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_moved_and_returned, 1, 1, "No-Copy Gacha Box"),
            done.summary,
        )
    }

    @Test
    fun unpackBoxItemDeclinedMoveReturnsBoxWithoutCreatingFolderOrSendingTransfer() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 503L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val noCopyItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rezzedFullId,
                assetId = UUID.randomUUID(),
                name = "No-Copy Script",
                description = "",
                assetType = 10,
                invType = 10,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                ownerId = selfId,
            ),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "No-Copy Gacha Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(noCopyItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("No-Copy Gacha Box"))
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        assertTrue(gateway.createFolderCalls.isEmpty())
        assertTrue(gateway.copyCalls.isEmpty())
        pending!!.respond(false)
        advanceUntilIdle()

        assertEquals(listOf(503L), gateway.takeCalls)
        assertTrue(gateway.createFolderCalls.isEmpty())
        assertTrue(gateway.copyCalls.isEmpty())
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
    }

    @Test
    fun unpackBoxItemReturnsImmediatelyWithoutCreatingFolderWhenGroupOwnedPrimHasOnlyNoCopyItems() = runTest {
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            activeGroupUuid = groupId,
        )
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 505L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val noCopyItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rezzedFullId,
                assetId = UUID.randomUUID(),
                name = "Group No-Copy Item",
                description = "",
                assetType = 10,
                invType = 10,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                ownerId = null,
            ),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Group No-Copy Box",
                ownerId = null,
                groupId = groupId,
                ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(noCopyItems)
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Group No-Copy Box"))
        advanceUntilIdle()

        assertEquals("Must return box immediately when group-owned items are no-copy", listOf(505L), gateway.takeCalls)
        assertTrue("Must not create destination folder for ineligible group box", gateway.createFolderCalls.isEmpty())
        assertTrue("Must not copy any ineligible items", gateway.copyCalls.isEmpty())
        assertTrue("Must not call removeInventoryFolderAsync when no folder was created", gateway.removeFolderCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_no_copyable_returned, "Group No-Copy Box"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackBoxItemReportsSkippedCountWhenMixedBoxContainsForeignOwnerItem() = runTest {
        val otherOwnerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 506L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val ownedNoCopy = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rezzedFullId,
            assetId = UUID.randomUUID(),
            name = "Owned No-Copy Prize",
            description = "",
            assetType = 6,
            invType = 6,
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            ownerId = selfId,
        )
        val foreignItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rezzedFullId,
            assetId = UUID.randomUUID(),
            name = "Foreign Item",
            description = "",
            assetType = 5,
            invType = 5,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ownerId = otherOwnerId,
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Mixed Purchase Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(listOf(ownedNoCopy, foreignItem))
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(sampleBoxItem("Mixed Purchase Box"))
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(listOf(ownedNoCopy.itemId), gateway.copyCalls.map { it.third })
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(1, done.unpackedItemCount)
        assertEquals(1, done.movedItemCount)
        assertEquals(1, done.skippedItemCount)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_summary_with_skipped,
                UiText.PluralResource(R.plurals.unpack_moved_and_returned, 1, 1, "Mixed Purchase Box"),
                UiText.PluralResource(R.plurals.unpack_skipped_item_count, 1, 1),
            ),
            done.summary,
        )
    }

    @Test
    fun unpackBoxItemReturnsImmediatelyWithNotOwnerErrorWhenOnlyNonOwnerItemsExist() = runTest {
        val otherOwnerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 504L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val nonOwnerItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rezzedFullId,
                assetId = UUID.randomUUID(),
                name = "Foreign Item",
                description = "",
                assetType = 5,
                invType = 5,
                ownerMask = InventoryItem.PERM_COPY,
                ownerId = otherOwnerId,
            ),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Foreign Content Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(nonOwnerItems)
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Foreign Content Box"))
        advanceUntilIdle()

        assertEquals("Must return box immediately when only non-owner items exist", listOf(504L), gateway.takeCalls)
        assertTrue("Must not create destination folder when only non-owner items exist", gateway.createFolderCalls.isEmpty())
        assertTrue("Must not copy non-owner items", gateway.copyCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_not_owner, "Foreign Content Box"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackBoxItemTransfersCopyableAndOwnedNoCopyItemsAndReturnsMixedBox() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 505L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val mixedItems = sampleTaskItems(count = 3, noCopyIndex = 1)
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Mixed Outfit Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(mixedItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(3) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackBoxItem(sampleBoxItem("Mixed Outfit Box"))
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(1, gateway.createFolderCalls.size)
        assertEquals(
            "Must transfer all 3 items (2 copyable + 1 owned no-copy)",
            mixedItems.map { it.itemId },
            gateway.copyCalls.map { it.third },
        )
        assertEquals("Must return mixed box once all eligible items arrive", listOf(505L), gateway.takeCalls)
        assertTrue(gateway.removeFolderCalls.isEmpty())
        assertEquals(1, succeededCount)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(3, done.unpackedItemCount)
        assertEquals(1, done.movedItemCount)
        assertEquals(0, done.skippedItemCount)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_copied_and_moved_returned,
                UiText.PluralResource(R.plurals.unpack_item_count, 2, 2),
                UiText.PluralResource(R.plurals.unpack_item_count, 1, 1),
                "Mixed Outfit Box",
            ),
            done.summary,
        )
    }

    @Test
    fun unpackBoxItemPreservesNoCopyDestinationButRollsBackCopyOnlyOnZeroDeliveryTimeout() = runTest {
        for ((hasNoCopy, rollbackThrows) in listOf(false to false, false to true, true to false)) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val rezzedFullId = UUID.randomUUID()
            val rezzedObj = SimObject(
                localId = 506L,
                fullId = rezzedFullId,
                ownerId = selfId,
                position = Vec3(128f, 128f, 30f),
            )
            val mixedItems = sampleTaskItems(count = 3, noCopyIndex = if (hasNoCopy) 1 else -1)
            gateway.onRez = {
                gateway.sceneObjects += rezzedObj
                gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                    objectId = rezzedFullId,
                    name = "Zero Delivery Box",
                    ownerId = selfId,
                )
                gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(mixedItems)
                Vec3(128f, 128f, 30f)
            }
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { _, _ -> }
            if (rollbackThrows) {
                gateway.onRemoveFolder = { throw IllegalStateException("Simulated rollback failure") }
            }

            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            coordinator.unpackBoxItem(sampleBoxItem("Zero Delivery Box"))
            advanceTimeBy(1_000)
            runCurrent()
            val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
            if (hasNoCopy) {
                assertNotNull("Expected pre-transfer confirmation", pending)
                pending!!.respond(true)
            }
            advanceUntilIdle()

            assertEquals(
                "Preserve no-copy destination for late delivery; roll back copy-only folder",
                if (hasNoCopy) emptyList<UUID>() else listOf(destFolderId),
                gateway.removeFolderCalls,
            )
            assertTrue("Must keep box in-world on zero-delivery timeout", gateway.takeCalls.isEmpty())
            val state = coordinator.unpackProgress.value
            assertTrue("Expected Unconfirmed state, got $state", state is UnpackProgressState.Unconfirmed)
            val unconfirmed = state as UnpackProgressState.Unconfirmed
            assertEquals(506L, unconfirmed.boxLocalId)
            assertEquals(
                "hasNoCopyContents must still be derived from resolvedContents",
                hasNoCopy,
                unconfirmed.hasNoCopyContents,
            )
            assertEquals(
                UiText.PluralResource(
                    R.plurals.unpack_unconfirmed_timeout,
                    3,
                    0,
                    3,
                    "Zero Delivery Box",
                ),
                unconfirmed.reason,
            )
        }
    }

    @Test
    fun bulkUnpackNeverUsesAReplacementIdentityAfterTaskInventoryRead() = runTest {
        for (inventoryBox in listOf(false, true)) {
            for (change in listOf("account", "circuit", "object")) {
                val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
                val objectId = UUID.randomUUID()
                val obj = SimObject(
                    localId = 5060L,
                    fullId = objectId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                )
                fun exposeBox() {
                    gateway.sceneObjects += obj
                    gateway.props[objectId] = ObjectPropertiesInfo(objectId = objectId, name = "Fenced Box", ownerId = selfId)
                    gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2, noCopyIndex = 0))
                }
                if (inventoryBox) {
                    gateway.onRez = {
                        exposeBox()
                        Vec3(128f, 128f, 30f)
                    }
                } else {
                    exposeBox()
                }
                gateway.onRequestTaskInventory = {
                    when (change) {
                        "account" -> gateway.selfUuid = UUID.randomUUID()
                        "circuit" -> gateway.circuitMarker = Any()
                        "object" -> gateway.sceneObjects[0] = obj.copy(fullId = UUID.randomUUID())
                    }
                }
                val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
                if (inventoryBox) {
                    coordinator.unpackBoxItem(sampleBoxItem("Fenced Box"))
                } else {
                    coordinator.unpackRezzedObject(obj, displayName = "Fenced Box")
                }
                advanceUntilIdle()

                assertTrue("Must not present consent for stale identity: $change, box=$inventoryBox", coordinator.unpackProgress.value is UnpackProgressState.Error)
                assertTrue(gateway.createFolderCalls.isEmpty())
                assertTrue(gateway.copyCalls.isEmpty())
                assertTrue(gateway.takeCalls.isEmpty())
            }
        }
    }

    @Test
    fun unpackBoxItemDoesNotTakeRecycledObjectOrExposeStaleRecoveryAfterNoCopyTransfer() = runTest {
        for (cancelAfterSend in listOf(false, true)) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val rezzedFullId = UUID.randomUUID()
            val rezzedObj = SimObject(
                localId = 5061L,
                fullId = rezzedFullId,
                ownerId = selfId,
                position = Vec3(128f, 128f, 30f),
            )
            val contents = sampleTaskItems(count = 2, noCopyIndex = 0)
            gateway.onRez = {
                gateway.sceneObjects += rezzedObj
                gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                    objectId = rezzedFullId,
                    name = "Fenced Box",
                    ownerId = selfId,
                )
                gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(contents)
                Vec3(128f, 128f, 30f)
            }
            gateway.onCreateFolder = { _, _ -> destFolderId }
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
            gateway.onCopy = {
                gateway.sceneObjects[0] = rezzedObj.copy(fullId = UUID.randomUUID())
                if (cancelAfterSend) coordinator.reset()
            }

            coordinator.unpackBoxItem(sampleBoxItem("Fenced Box"))
            advanceTimeBy(1_000)
            runCurrent()
            val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
            assertNotNull("Expected pre-transfer confirmation", pending)
            pending!!.respond(true)
            advanceUntilIdle()

            assertEquals(1, gateway.copyCalls.size)
            assertTrue("Never take an object using a recycled simulator local ID", gateway.takeCalls.isEmpty())
            assertTrue("The no-copy destination must remain", gateway.removeFolderCalls.isEmpty())
            if (cancelAfterSend) {
                assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
            } else {
                assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
            }
        }
    }

    @Test
    fun unpackBoxItemReturnsBoxAndEmitsErrorWhenFolderCreationFails() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 502L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val boxItems = sampleTaskItems(count = 2)
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Failing Folder Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(boxItems)
            Vec3(128f, 128f, 30f)
        }
        gateway.onCreateFolder = { _, _ -> throw IllegalStateException("folder create failed") }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Failing Folder Box"))
        advanceUntilIdle()

        assertEquals("Must return rezzed box via takeObject on folder creation failure", listOf(502L), gateway.takeCalls)
        assertTrue("Must never fall back to copying into parent folder", gateway.copyCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals("Failing Folder Box", (state as UnpackProgressState.Error).itemName)
    }

    @Test
    fun unpackRezzedObjectEmitsErrorWhenFolderCreationFails() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 599L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> throw IllegalStateException("folder create failed") }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(obj, displayName = "World Vendor Box", alsoWear = false)
        advanceUntilIdle()

        assertEquals(listOf(599L), gateway.requestTaskInventoryCalls)
        assertTrue("Must never fall back to copying into parent folder", gateway.copyCalls.isEmpty())
        assertTrue("Must never take already-rezzed world object", gateway.takeCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals("World Vendor Box", (state as UnpackProgressState.Error).itemName)
    }

    @Test
    fun unpackRezzedObjectEmitsErrorWhenZeroItemsArrive() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 600L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        // fetchInventoryFolder succeeds, but zero items ever arrive in destFolderId.
        gateway.onFetchFolder = { _, _ -> }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(obj, displayName = "Empty Delivery Box", alsoWear = true)
        advanceUntilIdle()

        assertEquals(listOf(600L), gateway.requestTaskInventoryCalls)
        assertEquals(
            "Zero-delivery unpack must roll back the empty newly created folder",
            listOf(destFolderId),
            gateway.removeFolderCalls,
        )
        assertTrue("Must not wear items when zero items arrived", gateway.wearCalls.isEmpty())
        assertTrue("Must never take already-rezzed world object", gateway.takeCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state instead of Done, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_no_items_arrived, 2, "Empty Delivery Box", 2),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackRezzedObjectWaitsForAllExpectedItemsBeforeWearing() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 601L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 3))
        gateway.onCreateFolder = { _, _ -> destFolderId }

        var wearCallsBeforeAllItems = -1
        gateway.onFetchFolder = { folderId, attempt ->
            when (attempt) {
                1 -> {
                    val _ = gateway.addFolderItem(folderId)
                    wearCallsBeforeAllItems = gateway.wearCalls.size
                }

                3 -> {
                    // Delayed arrival extends idle timeout without timing out.
                    val _ = gateway.addFolderItem(folderId)
                    wearCallsBeforeAllItems = gateway.wearCalls.size
                }

                5 -> {
                    val _ = gateway.addFolderItem(folderId)
                }
            }
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(obj, displayName = "Outfit Vendor Box", alsoWear = true)
        advanceUntilIdle()

        assertEquals(listOf(601L), gateway.requestTaskInventoryCalls)
        assertEquals("Must not wear before all items arrive", 0, wearCallsBeforeAllItems)
        assertEquals(listOf(destFolderId), gateway.wearCalls)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_copied_and_wearing,
                UiText.PluralResource(R.plurals.unpack_item_count, 3, 3),
                "Outfit Vendor Box",
                UiText.PluralResource(R.plurals.unpack_item_count, 2, 2),
            ),
            (state as UnpackProgressState.Done).summary,
        )
    }

    @Test
    fun unpackRezzedObjectStopsAtBoundedMaxTimeoutWhenItemsTrickleIndefinitely() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 602L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 50))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        // Trickle 1 item on every single poll so idleMs keeps resetting; verifyMaxTimeoutMs must bound it.
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(obj, displayName = "Huge Box", alsoWear = false)
        advanceUntilIdle()

        assertEquals("Polling must terminate at verifyMaxTimeoutMs (10 polls of 100ms)", 10, gateway.fetchCalls)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state on partial timeout, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_partial_timeout, 50, 10, 50, "Huge Box"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun singleFlightRejectsOverlappingUnpackWithoutOverwritingProgress() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val firstObjId = UUID.randomUUID()
        val secondObjId = UUID.randomUUID()
        val firstObj = SimObject(localId = 700L, fullId = firstObjId, ownerId = selfId)
        val secondObj = SimObject(localId = 701L, fullId = secondObjId, ownerId = selfId)
        gateway.taskStates[firstObjId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
        gateway.taskStates[secondObjId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(firstObj, displayName = "First Box")
        runCurrent()
        val activeState = coordinator.unpackProgress.value
        assertTrue(activeState is UnpackProgressState.Working)
        assertEquals("First Box", (activeState as UnpackProgressState.Working).itemName)
        assertTrue(coordinator.isBusy())

        // Attempt overlapping unpackRezzedObject and unpackBoxItem while first is active.
        coordinator.unpackRezzedObject(secondObj, displayName = "Second Box")
        coordinator.unpackBoxItem(sampleBoxItem("Third Box"))
        advanceTimeBy(20L)

        // Progress must still belong to First Box and no second rez/copy was launched.
        val duringState = coordinator.unpackProgress.value
        assertTrue(duringState is UnpackProgressState.Working)
        assertEquals("First Box", (duringState as UnpackProgressState.Working).itemName)
        assertTrue("Overlapping unpackBoxItem must not rez", gateway.rezCalls.isEmpty())

        advanceUntilIdle()
        assertFalse(coordinator.isBusy())
        assertEquals(
            "Only First Box's item should have been copied",
            listOf(700L),
            gateway.copyCalls.map { it.first },
        )
        val doneState = coordinator.unpackProgress.value
        assertTrue(doneState is UnpackProgressState.Done)
        assertEquals("First Box", (doneState as UnpackProgressState.Done).itemName)
    }

    @Test
    fun worldActionUnpackStatusMessageMapsAllStates() {
        assertNull(worldActionUnpackStatusMessage(UnpackProgressState.Idle))
        val workingMsg = UiText.DynamicString("Verifying copied items (2/3)…")
        assertEquals(
            workingMsg,
            worldActionUnpackStatusMessage(UnpackProgressState.Working("Box", workingMsg)),
        )
        val doneMsg = UiText.DynamicString("Copied 3 items into \"Box\".")
        assertEquals(
            doneMsg,
            worldActionUnpackStatusMessage(UnpackProgressState.Done("Box", doneMsg)),
        )
        val wearWarningMsg = UiText.DynamicString("Outfit changes are restricted by RLVa")
        assertEquals(
            UiText.StringResource(R.string.unpack_done_with_wear_warning, doneMsg, wearWarningMsg),
            worldActionUnpackStatusMessage(
                UnpackProgressState.Done("Box", doneMsg, wearWarning = wearWarningMsg),
            ),
        )
        val unconfirmedMsg = UiText.DynamicString("Verified 1 of 3 items in \"Box\" before timeout, so the box stayed in-world.")
        assertEquals(
            unconfirmedMsg,
            worldActionUnpackStatusMessage(
                UnpackProgressState.Unconfirmed(
                    itemName = "Box",
                    reason = unconfirmedMsg,
                    boxLocalId = 42L,
                ),
            ),
        )
        val errorMsg = UiText.DynamicString("No items arrived in \"Box\".")
        assertEquals(
            errorMsg,
            worldActionUnpackStatusMessage(UnpackProgressState.Error("Box", errorMsg)),
        )
    }

    @Test
    fun unpackBoxItemForceRefreshesParentFolderWhenNoCopyBoxRezTimesOut() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        // onRez does not spawn any world object, simulating a no-build or full parcel rejection.
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem(name = "No-Copy Gacha Box", ownerMask = 0x00082000L))
        advanceUntilIdle()

        assertEquals(
            "Must force-refresh parent folder when a no-copy box fails to rez",
            listOf(parentFolderId to true),
            gateway.fetchHistory,
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_box_did_not_rez),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackBoxItemDoesNotForceRefreshParentFolderWhenCopyableBoxRezTimesOut() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem(name = "Copyable Outfit Box", ownerMask = InventoryItem.PERM_COPY))
        advanceUntilIdle()

        assertTrue(
            "Copyable box rez timeout must not unnecessarily force-refresh parent folder",
            gateway.fetchHistory.isEmpty(),
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
    }

    @Test
    fun unpackBoxItemStillReportsRezErrorWhenNoCopyParentRefreshFails() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        gateway.onFetchFolder = { _, _ -> throw IllegalStateException("folder refresh failed") }
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem(name = "No-Copy Rare Box", ownerMask = 0x00082000L))
        advanceUntilIdle()

        assertEquals(listOf(parentFolderId to true), gateway.fetchHistory)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_box_did_not_rez),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun isWritableUnpackParentFolderRejectsLibraryCofTrashAndZeroUuid() {
        val personalRootId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val personalObjectsId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa06")
        val personalReceivedId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa50")
        val cofId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa46")
        val cofSubfolderId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa47")
        val trashId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa14")
        val trashSubfolderId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa15")
        val libraryRootId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val librarySubfolderId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb01")
        val libraryOwnerId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb99")

        val inventory = InventoryState(
            rootId = personalRootId,
            libraryRootId = libraryRootId,
            libraryOwnerId = libraryOwnerId,
            folders = mapOf(
                personalRootId to InventoryFolder(personalRootId, null, "My Inventory", 8, 0),
                personalObjectsId to InventoryFolder(personalObjectsId, personalRootId, "Objects", 6, 0),
                personalReceivedId to InventoryFolder(personalReceivedId, personalRootId, "Received Items", 50, 0),
                cofId to InventoryFolder(cofId, personalRootId, "Current Outfit", 46, 0),
                cofSubfolderId to InventoryFolder(cofSubfolderId, cofId, "Nested COF", -1, 0),
                trashId to InventoryFolder(trashId, personalRootId, "Trash", 14, 0),
                trashSubfolderId to InventoryFolder(trashSubfolderId, trashId, "Nested Trash", -1, 0),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", -1, 0),
                librarySubfolderId to InventoryFolder(librarySubfolderId, libraryRootId, "Clothing", 6, 0),
            ),
        )

        fun boxIn(folderId: UUID, ownerId: UUID = selfId): InventoryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Starter Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerId = ownerId,
        )

        assertTrue(isWritableUnpackParentFolder(inventory, boxIn(personalRootId)))
        assertTrue(isWritableUnpackParentFolder(inventory, boxIn(personalObjectsId)))
        assertTrue(isWritableUnpackParentFolder(inventory, boxIn(personalReceivedId)))

        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(libraryRootId)))
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(librarySubfolderId)))
        assertFalse(
            "Library-owned item with unindexed parent must not be treated as writable",
            isWritableUnpackParentFolder(inventory, boxIn(UUID.randomUUID(), ownerId = libraryOwnerId)),
        )
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(cofId)))
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(cofSubfolderId)))
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(trashId)))
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(trashSubfolderId)))
        assertFalse(isWritableUnpackParentFolder(inventory, boxIn(UUID(0L, 0L))))

        // Fallback safety: if preferred fallback accidentally points to a Library folder, resolve personal Received Items.
        assertEquals(
            personalReceivedId,
            resolvePersonalUnpackFallbackFolderId(inventory, librarySubfolderId),
        )
        assertEquals(
            personalObjectsId,
            resolvePersonalUnpackFallbackFolderId(inventory, personalObjectsId),
        )
    }

    @Test
    fun unpackBoxItemRoutesLibraryAndCofBoxesToPersonalFallbackFolder() = runTest {
        val personalRootId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val personalReceivedId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa50")
        val cofId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa46")
        val libraryRootId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val libraryObjectsId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbb06")

        val inventory = InventoryState(
            rootId = personalRootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                personalRootId to InventoryFolder(personalRootId, null, "My Inventory", 8, 0),
                personalReceivedId to InventoryFolder(personalReceivedId, personalRootId, "Received Items", 50, 0),
                cofId to InventoryFolder(cofId, personalRootId, "Current Outfit", 46, 0),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", -1, 0),
                libraryObjectsId to InventoryFolder(libraryObjectsId, libraryRootId, "Objects", 6, 0),
            ),
        )

        for ((label, boxParentId, expectedCreateParentId) in listOf(
            Triple("Library Box", libraryObjectsId, personalReceivedId),
            Triple("COF Box", cofId, personalReceivedId),
            Triple("Personal Box", personalRootId, personalRootId),
        )) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = personalReceivedId)
            gateway.onIsWritableUnpackParent = { candidate -> isWritableUnpackParentFolder(inventory, candidate) }
            val rezzedFullId = UUID.randomUUID()
            val rezzedObj = SimObject(
                localId = 800L,
                fullId = rezzedFullId,
                ownerId = selfId,
                position = Vec3(128f, 128f, 30f),
            )
            gateway.onRez = {
                gateway.sceneObjects += rezzedObj
                gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                    objectId = rezzedFullId,
                    name = label,
                    ownerId = selfId,
                )
                gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
                Vec3(128f, 128f, 30f)
            }
            gateway.onCreateFolder = { parentId, _ ->
                if (inventory.isLibraryFolder(parentId) || inventory.isCurrentOutfitFolder(parentId)) {
                    throw IllegalArgumentException("Cannot create folder in read-only parent")
                }
                destFolderId
            }
            gateway.onFetchFolder = { folderId, _ ->
                val _ = gateway.addFolderItem(folderId)
                val _ = gateway.addFolderItem(folderId)
            }

            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            val boxItem = sampleBoxItem(label).copy(parentId = boxParentId)
            coordinator.unpackBoxItem(boxItem)
            advanceUntilIdle()

            assertEquals(
                "Expected destination parent for $label",
                listOf(expectedCreateParentId to label),
                gateway.createFolderCalls,
            )
            assertEquals("Expected box returned via takeObject for $label", listOf(800L), gateway.takeCalls)
            assertTrue(
                "Expected Done state for $label, got ${coordinator.unpackProgress.value}",
                coordinator.unpackProgress.value is UnpackProgressState.Done,
            )
        }
    }

    @Test
    fun loadTaskInventoryCapturesLateFullIdFromSceneSnapshotDuringPolling() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val lateFullId = UUID.randomUUID()
        val initialObj = SimObject(
            localId = 900L,
            fullId = null,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        gateway.sceneObjects += initialObj
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(initialObj, displayName = "Late UUID Box")
        // Advance past the first poll attempt while fullId is still null.
        advanceTimeBy(150L)
        assertTrue(coordinator.isBusy())

        // Populate fullId in sceneSnapshot and task inventory before the next poll attempt.
        gateway.sceneObjects.clear()
        gateway.sceneObjects += initialObj.copy(fullId = lateFullId)
        gateway.taskStates[lateFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))

        advanceUntilIdle()

        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state after late fullId arrival, got $state", state is UnpackProgressState.Done)
        assertEquals(2, gateway.copyCalls.size)
        assertTrue("Must never take already-rezzed world object", gateway.takeCalls.isEmpty())
    }

    @Test
    fun resetAfterRezCallsTakeObjectOnceWhenConnected() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 901L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Cancelled Box",
                ownerId = selfId,
            )
            // Leave task inventory loading so the coroutine suspends inside loadTaskInventory.
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loading
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Cancelled Box"))
        // Advance past the first rez poll (100ms) so targetObj is matched and task inventory polling begins.
        advanceTimeBy(150L)
        assertTrue(coordinator.isBusy())
        assertTrue(gateway.takeCalls.isEmpty())

        coordinator.reset()
        advanceUntilIdle()

        assertEquals(
            "Cancelling post-rez unpack while connected must return the box once via takeObject",
            listOf(901L),
            gateway.takeCalls,
        )
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun resetAfterRezSkipsTakeObjectWhenDisconnected() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 902L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Disconnected Box",
                ownerId = selfId,
            )
            gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loading
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Disconnected Box"))
        advanceTimeBy(150L)
        assertTrue(coordinator.isBusy())

        gateway.connected = false
        coordinator.reset()
        advanceUntilIdle()

        assertTrue(
            "Cancelling post-rez unpack after disconnect must skip takeObject",
            gateway.takeCalls.isEmpty(),
        )
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
    }

    @Test
    fun unpackBoxItemRezTimeoutRefreshesResolvedAtLinkTargetParentFolder() = runTest {
        val linkFolderId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val targetFolderId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val targetItemId = UUID.randomUUID()
        val targetItem = InventoryItem(
            id = targetItemId,
            parentId = targetFolderId,
            name = "No-Copy Linked Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L, // no-copy
        )
        val linkItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = linkFolderId,
            name = "No-Copy Linked Box",
            assetType = 24, // AT_LINK
            invType = 6,
            description = "",
            assetId = targetItemId,
            ownerMask = InventoryItem.PERM_COPY,
        )

        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        gateway.onResolveInventoryItem = { candidate ->
            if (candidate.id == linkItem.id) targetItem else candidate
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(linkItem)
        advanceUntilIdle()

        assertEquals(
            "Must force-refresh the resolved target's parent folder rather than the link's parent folder",
            listOf(targetFolderId to true),
            gateway.fetchHistory,
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
    }

    @Test
    fun unpackBoxItemRezTimeoutSkipsFolderRefreshForUnresolvedAtLinkOrZeroParent() = runTest {
        val linkFolderId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = linkFolderId,
            name = "Unresolved Link Box",
            assetType = 24, // AT_LINK
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L,
        )
        val zeroParentTarget = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID(0L, 0L),
            name = "Zero Parent Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L,
        )

        for (candidate in listOf(unresolvedLink, zeroParentTarget)) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            coordinator.unpackBoxItem(candidate)
            advanceUntilIdle()

            assertTrue(
                "Must skip fetchInventoryFolder for ${candidate.name}",
                gateway.fetchHistory.isEmpty(),
            )
            assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
        }
    }

    @Test
    fun unpackRezzedObjectIgnoresStaleCachedTaskInventoryAndVerifiesFreshCount() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 650L, fullId = objFullId, ownerId = selfId)
        val staleItems = sampleTaskItems(count = 3, noCopyIndex = 0)
        val freshItems = listOf(staleItems.last())

        // Pre-populate stale cache in both taskStates and taskInvs.
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(staleItems)
        gateway.taskInvs[objFullId] = staleItems
        gateway.onRequestTaskInventory = { localId ->
            if (localId == obj.localId) {
                gateway.taskStates[objFullId] = TaskInventoryLoadState.Loading
            }
        }
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackRezzedObject(obj, displayName = "Partially Emptied Box", alsoWear = false)
        // Advance past the first poll while Loading: coordinator must NOT return stale taskInvs.
        advanceTimeBy(150L)
        assertEquals(listOf(650L), gateway.requestTaskInventoryCalls)
        assertTrue("Must not copy stale cached items while Loading", gateway.copyCalls.isEmpty())

        // Fresh reply arrives with only 1 remaining item.
        gateway.taskInvs[objFullId] = freshItems
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(freshItems)
        advanceUntilIdle()

        assertEquals(
            "Must copy only the fresh item count",
            listOf(Triple(650L, destFolderId, freshItems.single().itemId)),
            gateway.copyCalls,
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state without timeout, got $state", state is UnpackProgressState.Done)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_copied_into_folder, 1, 1, "Partially Emptied Box"),
            (state as UnpackProgressState.Done).summary,
        )
    }

    @Test
    fun copySingleTaskItemVerifiesDeliveryViaFolderRefreshAndDeliveryEvent() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 710L, fullId = objFullId, ownerId = selfId)
        gateway.sceneObjects += obj
        gateway.props[objFullId] = ObjectPropertiesInfo(
            objectId = objFullId,
            ownerId = selfId,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val item = sampleTaskItems(count = 1).single().copy(name = "Starter Notecard", ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(item))
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val result = coordinator.copySingleTaskItem(obj = obj, item = item, destFolderId = destFolderId)
        assertEquals(TaskItemCopyResult.Verified("Starter Notecard", destFolderId), result)
        assertEquals(listOf(Triple(710L, destFolderId, item.itemId)), gateway.copyCalls)
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
    }

    @Test
    fun copySingleTaskItemRejectsUnownedObjectAndGroupOwnedNoCopyItemWithoutSendingPacket() = runTest {
        val otherOwnerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            activeGroupUuid = groupId,
            receivedFolder = receivedFolderId,
        )
        val otherObjId = UUID.randomUUID()
        val otherObj = SimObject(localId = 711L, fullId = otherObjId, ownerId = otherOwnerId)
        gateway.sceneObjects += otherObj
        gateway.props[otherObjId] = ObjectPropertiesInfo(
            objectId = otherObjId,
            ownerId = otherOwnerId,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val copyableItem = sampleTaskItems(count = 1).single().copy(name = "Vendor Item")
        gateway.taskStates[otherObjId] = TaskInventoryLoadState.Loaded(listOf(copyableItem))

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val unownedResult = coordinator.copySingleTaskItem(otherObj, copyableItem, destFolderId)
        assertTrue("Expected PermissionDenied for unowned object, got $unownedResult", unownedResult is TaskItemCopyResult.PermissionDenied)
        assertEquals(
            UiText.StringResource(R.string.unpack_copy_no_permission, "Vendor Item"),
            (unownedResult as TaskItemCopyResult.PermissionDenied).reason,
        )
        assertTrue("Must not dispatch MoveTaskInventory for unowned object", gateway.copyCalls.isEmpty())

        val groupObjId = UUID.randomUUID()
        val groupObj = SimObject(localId = 712L, fullId = groupObjId, ownerId = null)
        gateway.sceneObjects += groupObj
        gateway.props[groupObjId] = ObjectPropertiesInfo(
            objectId = groupObjId,
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        val noCopyItem = sampleTaskItems(count = 1, noCopyIndex = 0).single().copy(name = "Group Trophy", ownerId = null)
        gateway.taskStates[groupObjId] = TaskInventoryLoadState.Loaded(listOf(noCopyItem))

        val groupNoCopyResult = coordinator.copySingleTaskItem(groupObj, noCopyItem, destFolderId)
        assertTrue(
            "Expected PermissionDenied for group-owned no-copy item, got $groupNoCopyResult",
            groupNoCopyResult is TaskItemCopyResult.PermissionDenied,
        )
        assertEquals(
            UiText.StringResource(R.string.unpack_copy_no_copy_permission, "Group Trophy"),
            (groupNoCopyResult as TaskItemCopyResult.PermissionDenied).reason,
        )
        assertTrue("Must not dispatch MoveTaskInventory for group-owned no-copy item", gateway.copyCalls.isEmpty())
    }

    @Test
    fun copySingleTaskItemMovesOwnedNoCopyItemAndRefreshesTaskInventoryOnVerifiedDelivery() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val ownObjId = UUID.randomUUID()
        val ownObj = SimObject(localId = 714L, fullId = ownObjId, ownerId = selfId)
        gateway.sceneObjects += ownObj
        gateway.props[ownObjId] = ObjectPropertiesInfo(
            objectId = ownObjId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
        )
        val noCopyItem = sampleTaskItems(count = 1, noCopyIndex = 0).single().copy(
            name = "Unique Trophy",
            ownerId = selfId,
        )
        gateway.taskStates[ownObjId] = TaskInventoryLoadState.Loaded(listOf(noCopyItem))
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val result = coordinator.copySingleTaskItem(ownObj, noCopyItem, destFolderId)
        assertEquals(
            TaskItemCopyResult.Verified(
                itemName = "Unique Trophy",
                destFolderId = destFolderId,
                wasMoved = true,
            ),
            result,
        )
        assertEquals(listOf(Triple(714L, destFolderId, noCopyItem.itemId)), gateway.copyCalls)
        assertEquals(listOf(714L), gateway.requestTaskInventoryCalls)
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
    }

    @Test
    fun copySingleTaskItemDoesNotRefreshTaskInventoryWhenNoCopyMoveIsUnconfirmed() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val ownObjId = UUID.randomUUID()
        val ownObj = SimObject(localId = 715L, fullId = ownObjId, ownerId = selfId)
        gateway.sceneObjects += ownObj
        gateway.props[ownObjId] = ObjectPropertiesInfo(
            objectId = ownObjId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val noCopyItem = sampleTaskItems(count = 1, noCopyIndex = 0).single().copy(
            name = "Delayed Trophy",
            ownerId = selfId,
        )
        gateway.taskStates[ownObjId] = TaskInventoryLoadState.Loaded(listOf(noCopyItem))

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val result = coordinator.copySingleTaskItem(ownObj, noCopyItem, destFolderId)
        assertTrue("Expected Unconfirmed on timeout, got $result", result is TaskItemCopyResult.Unconfirmed)
        assertEquals(listOf(Triple(715L, destFolderId, noCopyItem.itemId)), gateway.copyCalls)
        assertTrue("Must not refresh task inventory when delivery is unconfirmed", gateway.requestTaskInventoryCalls.isEmpty())
    }

    @Test
    fun copySingleTaskItemAllowsMissingObjectPropertiesAndReportsUnconfirmedOrErrorOnFailure() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 713L, fullId = objFullId, ownerId = null)
        gateway.sceneObjects += obj
        // Intentionally omit gateway.props[objFullId] to verify graceful fallback.
        val item = sampleTaskItems(count = 1).single().copy(name = "Unloaded Props Item")
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(item))

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        // 1. No item arrives before timeout -> Unconfirmed.
        val unconfirmed = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Unconfirmed on timeout, got $unconfirmed", unconfirmed is TaskItemCopyResult.Unconfirmed)
        assertEquals(
            UiText.StringResource(R.string.unpack_copy_not_arrived_timeout, "Unloaded Props Item"),
            (unconfirmed as TaskItemCopyResult.Unconfirmed).reason,
        )
        assertEquals(1, gateway.copyCalls.size)

        // 2. Folder refresh fails and no delivery arrives -> Error.
        gateway.onFetchFolder = { _, _ -> throw IllegalStateException("folder refresh failed") }
        val errorResult = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Error when folder refresh fails, got $errorResult", errorResult is TaskItemCopyResult.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_copy_delivery_unverified, "Unloaded Props Item"),
            (errorResult as TaskItemCopyResult.Error).reason,
        )
    }

    @Test
    fun copySingleTaskItemRejectsStaleOrMismatchedSceneIdentityWithoutSendingPacket() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 716L, fullId = objFullId, ownerId = selfId)
        val item = sampleTaskItems(count = 1).single().copy(name = "Stale Prim Item", ownerId = selfId)
        gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(item))

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        // 1. Object missing from live scene snapshot -> Error without dispatching packet.
        val missingResult = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Error for missing localId, got $missingResult", missingResult is TaskItemCopyResult.Error)
        assertTrue("Must not dispatch MoveTaskInventory for missing object", gateway.copyCalls.isEmpty())
        assertTrue(gateway.requestTaskInventoryCalls.isEmpty())

        // 2. localId recycled for a different fullId -> Error without dispatching packet.
        val recycledFullId = UUID.randomUUID()
        gateway.sceneObjects += SimObject(localId = 716L, fullId = recycledFullId, ownerId = selfId)
        val mismatchedResult = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Error for mismatched fullId, got $mismatchedResult", mismatchedResult is TaskItemCopyResult.Error)
        assertTrue("Must not dispatch MoveTaskInventory for recycled localId", gateway.copyCalls.isEmpty())
        assertTrue(gateway.requestTaskInventoryCalls.isEmpty())
    }

    @Test
    fun copySingleTaskItemAbortsWithoutDispatchingWhenTransferFenceBecomesInvalidBeforeSend() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 717L, fullId = objFullId, ownerId = selfId)
        val item = sampleTaskItems(count = 1, noCopyIndex = 0).single().copy(name = "Fenced Trophy", ownerId = selfId)
        gateway.sceneObjects += obj
        gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(item))

        var isCurrentChecks = 0
        gateway.onCaptureTransferFence = { localId, _ ->
            object : app.linkpoint.core.ViewerSession.TaskInventoryTransferFence {
                override fun isCurrent(): Boolean {
                    isCurrentChecks++
                    // Valid when captured, invalidated before copyAndVerifyDelivery sends MoveTaskInventory.
                    return isCurrentChecks == 1
                }

                override fun copyToFolder(folderId: UUID, itemId: UUID): Boolean {
                    gateway.copyTaskInventoryToFolder(localId, folderId, itemId)
                    return true
                }
            }
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val invalidatedResult = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Error when fence invalidates before send, got $invalidatedResult", invalidatedResult is TaskItemCopyResult.Error)
        assertTrue("Must not dispatch MoveTaskInventory when fence is invalid", gateway.copyCalls.isEmpty())
        assertTrue(gateway.requestTaskInventoryCalls.isEmpty())

        // Also verify null fence capture returns Error without dispatching.
        gateway.onCaptureTransferFence = { _, _ -> null }
        val nullFenceResult = coordinator.copySingleTaskItem(obj, item, destFolderId)
        assertTrue("Expected Error when fence capture returns null, got $nullFenceResult", nullFenceResult is TaskItemCopyResult.Error)
        assertTrue("Must not dispatch MoveTaskInventory when fence is null", gateway.copyCalls.isEmpty())
    }

    @Test
    fun copySingleTaskItemSkipsPostMoveRefreshWhenDisconnectedOrCircuitChangedAfterVerifiedDelivery() = runTest {
        for (mode in listOf("disconnected", "circuit")) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val ownObjId = UUID.randomUUID()
            val ownObj = SimObject(localId = 718L, fullId = ownObjId, ownerId = selfId)
            val noCopyItem = sampleTaskItems(count = 1, noCopyIndex = 0).single().copy(
                name = "Unique Trophy",
                ownerId = selfId,
            )
            gateway.sceneObjects += ownObj
            gateway.props[ownObjId] = ObjectPropertiesInfo(
                objectId = ownObjId,
                ownerId = selfId,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
            )
            gateway.taskStates[ownObjId] = TaskInventoryLoadState.Loaded(listOf(noCopyItem))
            gateway.onFetchFolder = { folderId, _ ->
                val _ = gateway.addFolderItem(folderId)
            }
            gateway.onFolderItemIdsRead = { folderId, ids ->
                if (folderId == destFolderId && ids.isNotEmpty()) {
                    when (mode) {
                        "disconnected" -> gateway.connected = false
                        "circuit" -> gateway.circuitMarker = Any()
                    }
                }
            }

            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            val result = coordinator.copySingleTaskItem(ownObj, noCopyItem, destFolderId)
            assertEquals(
                "Already confirmed move must still return Verified ($mode)",
                TaskItemCopyResult.Verified(
                    itemName = "Unique Trophy",
                    destFolderId = destFolderId,
                    wasMoved = true,
                ),
                result,
            )
            assertEquals(listOf(Triple(718L, destFolderId, noCopyItem.itemId)), gateway.copyCalls)
            assertTrue(
                "Must skip post-move task inventory refresh when $mode",
                gateway.requestTaskInventoryCalls.isEmpty(),
            )
        }
    }

    @Test
    fun resetDuringRezPollingReturnsMatchedBoxOnceWhenConnected() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 903L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        gateway.onRez = {
            gateway.sceneObjects += rezzedObj
            gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                objectId = rezzedFullId,
                name = "Rez Poll Cancelled Box",
                ownerId = selfId,
            )
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(sampleBoxItem("Rez Poll Cancelled Box", ownerMask = 0x00082000L))
        // Advance partway through the first rez poll delay (100ms) so rezInventoryItem has run
        // and the coroutine is suspended inside delay(timing.rezPollDelayMs).
        advanceTimeBy(50L)
        assertTrue(coordinator.isBusy())
        assertTrue(gateway.takeCalls.isEmpty())

        coordinator.reset()
        advanceUntilIdle()

        assertEquals(
            "Cancelling during rez polling while connected must return the matched box once via takeObject",
            listOf(903L),
            gateway.takeCalls,
        )
        assertTrue(
            "Must skip source folder refresh when the rezzed box matched and was returned",
            gateway.fetchHistory.isEmpty(),
        )
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun resetDuringRezPollingRefreshesNoCopySourceFolderWhenConnectedWithoutMatchedBox() = runTest {
        val linkFolderId = UUID.fromString("88888888-8888-4888-8888-888888888888")
        val targetFolderId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val targetItemId = UUID.randomUUID()
        val targetItem = InventoryItem(
            id = targetItemId,
            parentId = targetFolderId,
            name = "No-Copy Poll Cancelled Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L, // no-copy
        )
        val linkItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = linkFolderId,
            name = "No-Copy Poll Cancelled Box",
            assetType = 24, // AT_LINK
            invType = 6,
            description = "",
            assetId = targetItemId,
            ownerMask = InventoryItem.PERM_COPY,
        )

        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        gateway.onResolveInventoryItem = { candidate ->
            if (candidate.id == linkItem.id) targetItem else candidate
        }
        gateway.onFetchFolder = { _, _ ->
            throw IllegalStateException("Transient refresh failure")
        }

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        coordinator.unpackBoxItem(linkItem)
        advanceTimeBy(50L)
        assertTrue(coordinator.isBusy())

        coordinator.reset()
        advanceUntilIdle()

        assertTrue("No box matched so takeObject must not be called", gateway.takeCalls.isEmpty())
        assertEquals(
            "Cancelling during rez polling without a matched no-copy box must force-refresh the resolved parent folder",
            listOf(targetFolderId to true),
            gateway.fetchHistory,
        )
        assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
        assertFalse(coordinator.isBusy())
    }

    @Test
    fun resetDuringRezPollingSkipsFolderRefreshForUnresolvedAtLinkZeroParentOrCopyable() = runTest {
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            name = "Unresolved Link Poll Box",
            assetType = 24, // AT_LINK
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L,
        )
        val zeroParentNoCopy = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID(0L, 0L),
            name = "Zero Parent Poll Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = 0x00082000L,
        )
        val copyableBox = sampleBoxItem("Copyable Poll Box", ownerMask = InventoryItem.PERM_COPY)

        for (candidate in listOf(unresolvedLink, zeroParentNoCopy, copyableBox)) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            coordinator.unpackBoxItem(candidate)
            advanceTimeBy(50L)
            assertTrue(coordinator.isBusy())

            coordinator.reset()
            advanceUntilIdle()

            assertTrue("Must not call takeObject for ${candidate.name}", gateway.takeCalls.isEmpty())
            assertTrue(
                "Must skip fetchInventoryFolder on cancellation for ${candidate.name}",
                gateway.fetchHistory.isEmpty(),
            )
            assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
            assertFalse(coordinator.isBusy())
        }
    }

    @Test
    fun resetDuringRezPollingSkipsTakeAndFolderRefreshWhenDisconnected() = runTest {
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 904L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val noCopyBox = sampleBoxItem("Disconnected Poll Box", ownerMask = 0x00082000L)

        // Case 1: matched box present in sceneSnapshot while disconnected.
        run {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            gateway.onRez = {
                gateway.sceneObjects += rezzedObj
                gateway.props[rezzedFullId] = ObjectPropertiesInfo(
                    objectId = rezzedFullId,
                    name = noCopyBox.name,
                    ownerId = selfId,
                )
                Vec3(128f, 128f, 30f)
            }
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            coordinator.unpackBoxItem(noCopyBox)
            advanceTimeBy(50L)
            assertTrue(coordinator.isBusy())

            gateway.connected = false
            coordinator.reset()
            advanceUntilIdle()

            assertTrue("Disconnected reset must skip takeObject", gateway.takeCalls.isEmpty())
            assertTrue("Disconnected reset must skip fetchInventoryFolder", gateway.fetchHistory.isEmpty())
            assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
            assertFalse(coordinator.isBusy())
        }

        // Case 2: no matched box present for no-copy item while disconnected.
        run {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
            )

            coordinator.unpackBoxItem(noCopyBox)
            advanceTimeBy(50L)
            assertTrue(coordinator.isBusy())

            gateway.connected = false
            coordinator.reset()
            advanceUntilIdle()

            assertTrue("Disconnected reset must skip takeObject", gateway.takeCalls.isEmpty())
            assertTrue("Disconnected reset must skip fetchInventoryFolder", gateway.fetchHistory.isEmpty())
            assertEquals(UnpackProgressState.Idle, coordinator.unpackProgress.value)
            assertFalse(coordinator.isBusy())
        }
    }

    @Test
    fun unpackBoxItemBlocksEarlyWhenRlvaForbidsRezWhileUnpackRezzedObjectStillRuns() = runTest {
        val box = sampleBoxItem("RLVa Blocked Box")
        val gateway = FakeBoxUnpackGateway(
            connected = true,
            canRezAllowed = false,
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
        )
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        // Inventory box unpack requires rezzing, so @rez=n blocks immediately with localized error.
        coordinator.unpackBoxItem(box)
        advanceUntilIdle()

        assertTrue("Expected zero rez calls when RLVa blocks rezzing", gateway.rezCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected UnpackProgressState.Error, got $state", state is UnpackProgressState.Error)
        val error = state as UnpackProgressState.Error
        assertEquals("RLVa Blocked Box", error.itemName)
        assertEquals(UiText.StringResource(R.string.core_notice_rlva_rez_restricted), error.reason)
        assertFalse(coordinator.isBusy())

        // Already-rezzed in-world object unpack does not rez and must remain unaffected by @rez=n.
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 9001L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val taskItems = sampleTaskItems(count = 1)
        gateway.sceneObjects += rezzedObj
        gateway.props[rezzedFullId] = ObjectPropertiesInfo(
            objectId = rezzedFullId,
            name = "Already Rezzed Box",
            ownerId = selfId,
        )
        gateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(taskItems)
        gateway.taskInvs[rezzedFullId] = taskItems
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            if (folderId == destFolderId) {
                gateway.folderItems.getOrPut(folderId) { mutableSetOf() }.add(UUID.randomUUID())
            }
        }

        coordinator.unpackRezzedObject(rezzedObj, displayName = "Already Rezzed Box")
        advanceUntilIdle()

        assertTrue("Expected Done for unpackRezzedObject under @rez=n, got ${coordinator.unpackProgress.value}", coordinator.unpackProgress.value is UnpackProgressState.Done)
        assertTrue("unpackRezzedObject must never call rezInventoryItem", gateway.rezCalls.isEmpty())
    }

    @Test
    fun unpackRezzedObjectAlsoWearMapsZeroWornSuccessToCopiedIntoFolder() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 701L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }
        gateway.onWearFolder = { OutfitActionResult.Success(itemCount = 0) }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackRezzedObject(obj, displayName = "Notecard Box", alsoWear = true)
        advanceUntilIdle()

        assertEquals(listOf(destFolderId), gateway.wearCalls)
        assertEquals(1, succeededCount)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_copied_into_folder, 2, 2, "Notecard Box"),
            (state as UnpackProgressState.Done).summary,
        )
    }

    @Test
    fun unpackRezzedObjectAlsoWearPreservesDoneWithWearWarningOnNonSuccessOutfitResults() = runTest {
        val cases = listOf(
            OutfitActionResult.Failed("Restore this folder from Trash before wearing it as an outfit."),
            OutfitActionResult.BlockedByRlva("Outfit changes are restricted by RLVa"),
            OutfitActionResult.NotConnected,
            OutfitActionResult.AttachmentLimitReached(currentCount = 38, maxCount = 38),
        )
        for ((index, wearResult) in cases.withIndex()) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val objFullId = UUID.randomUUID()
            val obj = SimObject(localId = 710L + index, fullId = objFullId, ownerId = selfId)
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { folderId, _ ->
                repeat(2) {
                    val _ = gateway.addFolderItem(folderId)
                }
            }
            gateway.onWearFolder = { wearResult }

            var succeededCount = 0
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
                onUnpackSucceeded = { succeededCount++ },
            )

            coordinator.unpackRezzedObject(obj, displayName = "Restricted Box", alsoWear = true)
            advanceUntilIdle()

            assertEquals(listOf(destFolderId), gateway.wearCalls)
            assertEquals("onUnpackSucceeded must run after verified unpack even when wear returns $wearResult", 1, succeededCount)
            val state = coordinator.unpackProgress.value
            assertTrue("Expected Done state for $wearResult, got $state", state is UnpackProgressState.Done)
            val done = state as UnpackProgressState.Done
            assertEquals(destFolderId, done.destFolderId)
            assertEquals(2, done.unpackedItemCount)
            assertEquals(
                UiText.PluralResource(R.plurals.unpack_copied_into_folder, 2, 2, "Restricted Box"),
                done.summary,
            )
            assertEquals(
                UiText.DynamicString(wearResult.toUserMessage()),
                done.wearWarning,
            )
        }
    }

    @Test
    fun unpackRezzedObjectAlsoWearPreservesDoneWithWearWarningOnException() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 718L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }
        gateway.onWearFolder = { throw IllegalStateException("wear boom") }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackRezzedObject(obj, displayName = "Broken Wear Box", alsoWear = true)
        advanceUntilIdle()

        assertEquals(1, succeededCount)
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state when wear throws non-cancellation exception", done)
        assertEquals(destFolderId, done!!.destFolderId)
        assertEquals(2, done.unpackedItemCount)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_copied_into_folder, 2, 2, "Broken Wear Box"),
            done.summary,
        )
        assertEquals(
            UiText.StringResource(R.string.world_build_studio_copy_wear_failed, "Broken Wear Box"),
            done.wearWarning,
        )
    }

    @Test
    fun unpackRezzedObjectAlsoWearRethrowsCancellationExceptionWithoutDone() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 719L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }
        gateway.onWearFolder = { throw kotlinx.coroutines.CancellationException("cancelled during wear") }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackRezzedObject(obj, displayName = "Cancelled Box", alsoWear = true)
        advanceUntilIdle()

        assertEquals(0, succeededCount)
        assertFalse(
            "CancellationException during wear must not emit Done",
            coordinator.unpackProgress.value is UnpackProgressState.Done,
        )
    }

    @Test
    fun unpackBoxItemAlsoTryOnPreservesDoneWithWearWarningOnFailureAndException() = runTest {
        val scenarios: List<Pair<String, Pair<suspend (UUID, String) -> OutfitActionResult, UiText>>> = listOf(
            "non-success" to (
                suspend { _: UUID, _: String -> OutfitActionResult.BlockedByRlva("Outfit changes are restricted by RLVa") } to
                    UiText.DynamicString("Outfit changes are restricted by RLVa")
                ),
            "exception" to (
                suspend { _: UUID, _: String -> throw IllegalStateException("try-on failed") } to
                    UiText.StringResource(R.string.world_build_studio_copy_wear_failed, "Try-On Outfit Box")
                ),
        )
        for ((index, scenario) in scenarios.withIndex()) {
            val (label, pair) = scenario
            val (tryOnAction, expectedWarning) = pair
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val boxItem = sampleBoxItem("Try-On Outfit Box", ownerMask = InventoryItem.PERM_COPY)
            val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
            val objFullId = UUID.randomUUID()
            gateway.onRez = {
                val _ = gateway.sceneObjects.add(
                    SimObject(
                        localId = 950L + index,
                        fullId = objFullId,
                        ownerId = selfId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                )
                Vec3(128f, 128f, 30f)
            }
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 3))
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { folderId, _ ->
                repeat(3) {
                    val _ = gateway.addFolderItem(folderId)
                }
            }
            gateway.onTryOnFolder = tryOnAction

            var succeededCount = 0
            val coordinator = BoxUnpackCoordinator(
                scope = this,
                gateway = gateway,
                timing = testTiming(),
                onUnpackSucceeded = { succeededCount++ },
            )

            coordinator.unpackBoxItem(boxItem, alsoTryOn = true)
            advanceUntilIdle()

            assertEquals("Expected onUnpackSucceeded for $label", 1, succeededCount)
            val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
            assertNotNull("Expected Done state for $label, got ${coordinator.unpackProgress.value}", done)
            assertEquals(destFolderId, done!!.destFolderId)
            assertEquals(3, done.unpackedItemCount)
            assertEquals(boxItem.id, done.sourceBoxItemId)
            assertEquals(
                UiText.PluralResource(R.plurals.unpack_copied_and_returned, 3, 3, "Try-On Outfit Box"),
                done.summary,
            )
            assertEquals(expectedWarning, done.wearWarning)
        }
    }

    @Test
    fun unpackRezzedObjectAlsoWearWaitsForSerializedSuspendWearBeforeFinishing() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 720L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }
        val wearStarted = CompletableDeferred<Unit>()
        val releaseWear = CompletableDeferred<OutfitActionResult>()
        gateway.onWearFolder = {
            val _ = wearStarted.complete(Unit)
            releaseWear.await()
        }

        var succeededCount = 0
        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
            onUnpackSucceeded = { succeededCount++ },
        )

        coordinator.unpackRezzedObject(obj, displayName = "Queued Outfit Box", alsoWear = true)
        advanceUntilIdle()

        assertTrue("Expected wearFolderOutfitItemsResult to be invoked", wearStarted.isCompleted)
        assertTrue("Coordinator must remain busy while waiting on serialized wear", coordinator.isBusy())
        assertEquals(0, succeededCount)
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Working)

        val _ = releaseWear.complete(OutfitActionResult.Success(itemCount = 2))
        advanceUntilIdle()

        assertFalse(coordinator.isBusy())
        assertEquals(1, succeededCount)
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_copied_and_wearing,
                UiText.PluralResource(R.plurals.unpack_item_count, 2, 2),
                "Queued Outfit Box",
                UiText.PluralResource(R.plurals.unpack_item_count, 2, 2),
            ),
            (state as UnpackProgressState.Done).summary,
        )
    }

    @Test
    fun unpackRezzedObjectRejectsNonOwnedPrimImmediatelyWithoutCreatingFolderOrWaiting() = runTest {
        val otherOwnerId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 801L, fullId = objFullId, ownerId = otherOwnerId)
        gateway.props[objFullId] = ObjectPropertiesInfo(
            objectId = objFullId,
            name = "Someone Else's Vendor",
            ownerId = otherOwnerId,
        )
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))

        val coordinator = BoxUnpackCoordinator(
            scope = this,
            gateway = gateway,
            timing = testTiming(),
        )

        val startVirtualTime = testScheduler.currentTime
        coordinator.unpackRezzedObject(obj, displayName = "Someone Else's Vendor")
        advanceUntilIdle()
        val elapsedVirtualTime = testScheduler.currentTime - startVirtualTime

        assertEquals("Non-owned unpack must fail immediately without polling delays", 0L, elapsedVirtualTime)
        assertTrue("Must skip task inventory load for known non-owned prim", gateway.requestTaskInventoryCalls.isEmpty())
        assertTrue("Must never create destination folder for non-owned prim", gateway.createFolderCalls.isEmpty())
        assertTrue("Must never copy items for non-owned prim", gateway.copyCalls.isEmpty())
        assertTrue("Must not call removeInventoryFolderAsync when no folder was created", gateway.removeFolderCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_not_owner, "Someone Else's Vendor"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackRezzedObjectRespectsGroupOwnedModifyPermission() = runTest {
        val groupId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val otherGroupId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 802L, fullId = objFullId, ownerId = null)
        val groupModProps = ObjectPropertiesInfo(
            objectId = objFullId,
            name = "Group Outfit Box",
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        val groupMaskOnlyProps = ObjectPropertiesInfo(
            objectId = objFullId,
            name = "Group Outfit Box",
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
            groupMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        // Wrong active group -> rejected immediately
        run {
            val gateway = FakeBoxUnpackGateway(
                selfUuid = selfId,
                activeGroupUuid = otherGroupId,
                receivedFolder = receivedFolderId,
            )
            gateway.props[objFullId] = groupModProps
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())

            coordinator.unpackRezzedObject(obj, displayName = "Group Outfit Box")
            advanceUntilIdle()

            assertTrue(gateway.createFolderCalls.isEmpty())
            val state = coordinator.unpackProgress.value
            assertTrue("Expected Error for mismatched active group, got $state", state is UnpackProgressState.Error)
            assertEquals(
                UiText.StringResource(R.string.unpack_not_owner, "Group Outfit Box"),
                (state as UnpackProgressState.Error).reason,
            )
        }

        // Matching active group with ownerMask PERM_MODIFY (including item.ownerId == groupId) -> succeeds
        run {
            val gateway = FakeBoxUnpackGateway(
                selfUuid = selfId,
                activeGroupUuid = groupId,
                receivedFolder = receivedFolderId,
            )
            gateway.props[objFullId] = groupModProps
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(
                sampleTaskItems(count = 1).map { it.copy(ownerId = groupId, groupId = groupId) },
            )
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { folderId, _ ->
                val _ = gateway.addFolderItem(folderId)
            }
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())

            coordinator.unpackRezzedObject(obj, displayName = "Group Outfit Box")
            advanceUntilIdle()

            assertEquals(1, gateway.createFolderCalls.size)
            assertEquals(1, gateway.copyCalls.size)
            assertTrue(gateway.removeFolderCalls.isEmpty())
            assertTrue("Expected Done for group-owned modifiable prim, got ${coordinator.unpackProgress.value}", coordinator.unpackProgress.value is UnpackProgressState.Done)
        }

        // Matching active group with only groupMask PERM_MODIFY (ownerMask lacks PERM_MODIFY) -> rejected
        run {
            val gateway = FakeBoxUnpackGateway(
                selfUuid = selfId,
                activeGroupUuid = groupId,
                receivedFolder = receivedFolderId,
            )
            gateway.props[objFullId] = groupMaskOnlyProps
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())

            coordinator.unpackRezzedObject(obj, displayName = "Group Outfit Box")
            advanceUntilIdle()

            assertTrue(gateway.createFolderCalls.isEmpty())
            val state = coordinator.unpackProgress.value
            assertTrue("Expected Error when group-owned prim lacks ownerMask PERM_MODIFY, got $state", state is UnpackProgressState.Error)
        }
    }

    @Test
    fun unpackRezzedObjectMovesOwnedNoCopyItemsAndRefreshesTaskInventory() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 803L, fullId = objFullId, ownerId = selfId)
        val noCopyItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = objFullId,
                assetId = UUID.randomUUID(),
                name = "No-Copy Script",
                description = "",
                assetType = 10,
                invType = 10,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                ownerId = selfId,
            ),
        )
        gateway.sceneObjects += obj
        gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "No-Copy Box", ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(noCopyItems)
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            val _ = gateway.addFolderItem(folderId)
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "No-Copy Box")
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(
            "Must load, revalidate after consent, and refresh after moving no-copy item",
            listOf(803L, 803L, 803L),
            gateway.requestTaskInventoryCalls,
        )
        assertEquals(1, gateway.createFolderCalls.size)
        assertEquals(listOf(noCopyItems.single().itemId), gateway.copyCalls.map { it.third })
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(1, done.unpackedItemCount)
        assertEquals(1, done.movedItemCount)
        assertEquals(0, done.skippedItemCount)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_moved_into_folder, 1, 1, "No-Copy Box"),
            done.summary,
        )
    }

    @Test
    fun confirmedBulkMoveRejectsMissingOrChangedPermissionSnapshotBeforeCreatingFolder() = runTest {
        for (change in listOf("missing", "cached", "owner", "permission", "item", "object owner")) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val objectId = UUID.randomUUID()
            val obj = SimObject(localId = 8032L, fullId = objectId, ownerId = selfId)
            val contents = sampleTaskItems(count = 2, noCopyIndex = 0)
            gateway.sceneObjects += obj
            gateway.props[objectId] = ObjectPropertiesInfo(objectId = objectId, name = "Fenced Box", ownerId = selfId)
            gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(contents)
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
            coordinator.unpackRezzedObject(obj, displayName = "Fenced Box")
            advanceTimeBy(1_000)
            runCurrent()
            val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
            assertNotNull(pending)
            gateway.onRequestTaskInventory = {
                when (change) {
                    "missing" -> gateway.taskStates[objectId] = TaskInventoryLoadState.Loading

                    "cached" -> Unit

                    "owner" -> gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(
                        listOf(contents[0].copy(ownerId = UUID.randomUUID()), contents[1]),
                    )

                    "permission" -> gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(
                        listOf(contents[0], contents[1].copy(ownerMask = 0L)),
                    )

                    "item" -> gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(
                        listOf(contents[0], contents[1].copy(itemId = UUID.randomUUID())),
                    )

                    "object owner" -> {
                        gateway.sceneObjects[0] = obj.copy(ownerId = UUID.randomUUID())
                        gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(contents)
                    }
                }
            }
            pending!!.respond(true)
            advanceUntilIdle()
            assertTrue("Changed snapshot $change must fail", coordinator.unpackProgress.value is UnpackProgressState.Error)
            assertTrue(gateway.createFolderCalls.isEmpty())
            assertTrue(gateway.copyCalls.isEmpty())
            assertTrue(gateway.takeCalls.isEmpty())
        }
    }

    @Test
    fun confirmedBulkMoveStopsWhenRemainingItemPermissionsChangeAfterFirstPacket() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objectId = UUID.randomUUID()
        val obj = SimObject(localId = 8034L, fullId = objectId, ownerId = selfId)
        val contents = sampleTaskItems(count = 2, noCopyIndex = 0)
        gateway.sceneObjects += obj
        gateway.props[objectId] = ObjectPropertiesInfo(objectId = objectId, name = "Fenced Box", ownerId = selfId)
        gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(contents)
        gateway.onCopy = {
            gateway.taskStates[objectId] = TaskInventoryLoadState.Loaded(listOf(contents[1].copy(ownerMask = 0L)))
        }
        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Fenced Box")
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull(pending)
        pending!!.respond(true)
        advanceUntilIdle()
        assertEquals(listOf(contents[0].itemId), gateway.copyCalls.map { it.third })
        assertTrue(gateway.removeFolderCalls.isEmpty())
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
    }

    @Test
    fun unpackRezzedObjectStopsConfirmedMixedTransfersWhenIdentityChangesAfterApproval() = runTest {
        for (changeAfterFirstSend in listOf(false, true)) {
            for (change in listOf("account", "circuit", "object")) {
                val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
                val objFullId = UUID.randomUUID()
                val obj = SimObject(localId = 8033L, fullId = objFullId, ownerId = selfId)
                gateway.sceneObjects += obj
                gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "Fenced Box", ownerId = selfId)
                gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2, noCopyIndex = 1))
                fun changeIdentity() {
                    when (change) {
                        "account" -> gateway.selfUuid = UUID.randomUUID()
                        "circuit" -> gateway.circuitMarker = Any()
                        "object" -> gateway.sceneObjects[0] = obj.copy(fullId = UUID.randomUUID())
                    }
                }
                gateway.onCreateFolder = { _, _ ->
                    if (!changeAfterFirstSend) changeIdentity()
                    destFolderId
                }
                if (changeAfterFirstSend) gateway.onCopy = { changeIdentity() }
                val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
                coordinator.unpackRezzedObject(obj, displayName = "Fenced Box")
                advanceTimeBy(1_000)
                runCurrent()
                val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
                assertNotNull("Expected pre-transfer confirmation", pending)
                pending!!.respond(true)
                advanceUntilIdle()

                assertEquals("$change changed, after first send=$changeAfterFirstSend", if (changeAfterFirstSend) 1 else 0, gateway.copyCalls.size)
                assertTrue("Retain destination if transfer may have been sent", gateway.removeFolderCalls.isEmpty())
                assertEquals("Do not verify the former account's destination", 0, gateway.fetchCalls)
                assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
            }
        }
    }

    @Test
    fun unpackRezzedObjectPreservesNoCopyDestinationOnZeroDeliveryTimeout() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 8032L, fullId = objFullId, ownerId = selfId)
        gateway.sceneObjects += obj
        gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "Delayed Box", ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2, noCopyIndex = 1))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { _, _ -> }
        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())

        coordinator.unpackRezzedObject(obj, displayName = "Delayed Box")
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(2, gateway.copyCalls.size)
        assertTrue("Preserve the destination for a late no-copy delivery", gateway.removeFolderCalls.isEmpty())
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Error)
    }

    @Test
    fun unpackRezzedObjectRejectsGroupOwnedPrimWhenAllItemsLackCopyPermissionBeforeCreatingFolder() = runTest {
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            activeGroupUuid = groupId,
        )
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 8031L, fullId = objFullId, ownerId = null)
        val noCopyItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = objFullId,
                assetId = UUID.randomUUID(),
                name = "Group No-Copy Script",
                description = "",
                assetType = 10,
                invType = 10,
                ownerMask = ObjectPermissionsLogic.PERM_TRANSFER,
                ownerId = null,
            ),
        )
        gateway.props[objFullId] = ObjectPropertiesInfo(
            objectId = objFullId,
            name = "Group No-Copy Box",
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(noCopyItems)

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Group No-Copy Box")
        advanceUntilIdle()

        assertEquals(listOf(8031L), gateway.requestTaskInventoryCalls)
        assertTrue("Must not create folder when all group-owned items lack PERM_COPY", gateway.createFolderCalls.isEmpty())
        assertTrue("Must not send MoveTaskInventory for group-owned no-copy items", gateway.copyCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.StringResource(R.string.unpack_no_copyable, "Group No-Copy Box"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackRezzedObjectTransfersBothCopyableAndOwnedNoCopyItemsAndRefreshesTaskInventory() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 804L, fullId = objFullId, ownerId = selfId)
        val mixedItems = sampleTaskItems(count = 3, noCopyIndex = 1)
        gateway.sceneObjects += obj
        gateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "Mixed Box", ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(mixedItems)
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(3) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Mixed Box")
        advanceTimeBy(1_000)
        runCurrent()
        val pending = (coordinator.unpackProgress.value as? UnpackProgressState.Working)?.moveConfirmation
        assertNotNull("Expected pre-transfer confirmation", pending)
        pending!!.respond(true)
        advanceUntilIdle()

        assertEquals(1, gateway.createFolderCalls.size)
        assertEquals(
            "Must transfer all 3 items (2 copyable + 1 owned no-copy)",
            mixedItems.map { it.itemId },
            gateway.copyCalls.map { it.third },
        )
        assertEquals(
            "Must revalidate after consent and refresh after moving owned no-copy item",
            listOf(804L, 804L, 804L),
            gateway.requestTaskInventoryCalls,
        )
        assertTrue(gateway.removeFolderCalls.isEmpty())
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(3, done.unpackedItemCount)
        assertEquals(1, done.movedItemCount)
        assertEquals(0, done.skippedItemCount)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_copied_and_moved_into_folder,
                UiText.PluralResource(R.plurals.unpack_item_count, 2, 2),
                UiText.PluralResource(R.plurals.unpack_item_count, 1, 1),
                "Mixed Box",
            ),
            done.summary,
        )
    }

    @Test
    fun unpackRezzedObjectOnGroupOwnedMixedPrimSkipsNoCopyAndReportsSkippedCount() = runTest {
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            activeGroupUuid = groupId,
        )
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 8041L, fullId = objFullId, ownerId = null)
        val mixedItems = sampleTaskItems(count = 3, noCopyIndex = 1).map { it.copy(ownerId = null) }
        gateway.props[objFullId] = ObjectPropertiesInfo(
            objectId = objFullId,
            name = "Group Mixed Box",
            ownerId = null,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(mixedItems)
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Group Mixed Box")
        advanceUntilIdle()

        assertEquals(
            "Must copy only the 2 copy-eligible items and skip the group no-copy entry",
            listOf(mixedItems[0].itemId, mixedItems[2].itemId),
            gateway.copyCalls.map { it.third },
        )
        assertEquals(
            "Must not refresh task inventory when no items were moved",
            listOf(8041L),
            gateway.requestTaskInventoryCalls,
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Done state, got $state", state is UnpackProgressState.Done)
        val done = state as UnpackProgressState.Done
        assertEquals(2, done.unpackedItemCount)
        assertEquals(0, done.movedItemCount)
        assertEquals(1, done.skippedItemCount)
        assertEquals(
            UiText.StringResource(
                R.string.unpack_summary_with_skipped,
                UiText.PluralResource(R.plurals.unpack_copied_into_folder, 2, 2, "Group Mixed Box"),
                UiText.PluralResource(R.plurals.unpack_skipped_item_count, 1, 1),
            ),
            done.summary,
        )
    }

    @Test
    fun unpackRezzedObjectRollsBackEmptyFolderOnZeroDeliveryWhenOwnerUnknownAndPreservesErrorIfRollbackFails() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 805L, fullId = objFullId, ownerId = null)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { _, _ -> }
        gateway.onRemoveFolder = { throw IllegalStateException("Simulated rollback failure") }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Unknown Owner Box")
        advanceUntilIdle()

        assertEquals(1, gateway.createFolderCalls.size)
        assertEquals(
            "Zero-delivery unpack must attempt empty-folder rollback",
            listOf(destFolderId),
            gateway.removeFolderCalls,
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state, got $state", state is UnpackProgressState.Error)
        assertEquals(
            "Original unpack error must be preserved when rollback throws",
            UiText.PluralResource(R.plurals.unpack_no_items_arrived, 2, "Unknown Owner Box", 2),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackRezzedObjectDoesNotRemoveFolderWhenPartialItemsArrived() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 806L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, attempt ->
            if (attempt == 1) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Partial Box")
        advanceUntilIdle()

        assertTrue(
            "Must never remove destination folder when at least one item arrived",
            gateway.removeFolderCalls.isEmpty(),
        )
        val state = coordinator.unpackProgress.value
        assertTrue("Expected Error state for partial delivery, got $state", state is UnpackProgressState.Error)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_partial_timeout, 2, 1, 2, "Partial Box"),
            (state as UnpackProgressState.Error).reason,
        )
    }

    @Test
    fun unpackRezzedObjectWithTryOnRoutesToTryOnGateway() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 807L, fullId = objFullId, ownerId = selfId)
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackRezzedObject(obj, displayName = "Cyber Jacket Demo", alsoWear = true, tryOn = true)
        advanceUntilIdle()

        assertEquals(listOf(destFolderId to "Cyber Jacket Demo"), gateway.tryOnCalls)
        assertTrue("Standard wearFolder should not be called when tryOn=true", gateway.wearCalls.isEmpty())
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state", done)
        assertEquals(destFolderId, done!!.destFolderId)
        assertEquals(2, done.unpackedItemCount)
        assertNull("Rezzed object unpack should not set sourceBoxItemId", done.sourceBoxItemId)
    }

    @Test
    fun unpackBoxItemPopulatesCompletionMetadataOnDoneState() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val boxItem = sampleBoxItem("Cyber Jacket Box")
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            gateway.sceneObjects.add(
                SimObject(
                    localId = 909L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 3))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(3) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(boxItem, alsoTryOn = false)
        advanceUntilIdle()

        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state after inventory box unpack", done)
        assertEquals(destFolderId, done!!.destFolderId)
        assertEquals(3, done.unpackedItemCount)
        assertEquals(boxItem.id, done.sourceBoxItemId)
        assertEquals(listOf(909L), gateway.takeCalls)
    }

    @Test
    fun copyableBoxStillInInventorySafelyTakesTemporaryCopyAndPreservesOriginalSourceBoxId() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val boxItem = sampleBoxItem("Copyable Outfit Box", ownerMask = InventoryItem.PERM_COPY)
        val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 910L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(boxItem, alsoTryOn = false)
        advanceUntilIdle()

        assertEquals("Return the known temporary box rather than delete it using a cached original", listOf(910L), gateway.takeCalls)
        assertTrue("Original copyable box must remain in its folder", boxItem.id in gateway.folderItemIds(boxItem.parentId))
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state", done)
        assertEquals(boxItem.id, done!!.sourceBoxItemId)
        assertEquals(
            UiText.PluralResource(R.plurals.unpack_copied_and_returned, 2, 2, "Copyable Outfit Box"),
            done.summary,
        )
    }

    @Test
    fun copyableBoxRemovedFromInventoryBeforeCleanupFallsBackToTakeObject() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val boxItem = sampleBoxItem("Missing Original Box", ownerMask = InventoryItem.PERM_COPY)
        val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 911L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            // Simulate original disappearing from inventory before cleanup.
            val _ = gateway.folderItems[boxItem.parentId]?.remove(boxItem.id)
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            repeat(2) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(boxItem, alsoTryOn = false)
        advanceUntilIdle()

        assertEquals("Must fall back to takeObject when original presence is uncertain", listOf(911L), gateway.takeCalls)
    }

    @Test
    fun linkToNoCopyItemAndUnresolvedLinkReturnVerifiedTemporaryCopy() = runTest {
        val noCopyTarget = sampleBoxItem("Linked No-Copy Box", ownerMask = InventoryItem.PERM_TRANSFER)
        val linkToNoCopy = InventoryItem(
            id = UUID.randomUUID(),
            parentId = parentFolderId,
            name = "Link to No-Copy Box",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = noCopyTarget.id,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = parentFolderId,
            name = "Unresolved Link Box",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_ALL,
        )

        for ((idx, candidate) in listOf(linkToNoCopy, unresolvedLink).withIndex()) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val _ = gateway.addFolderItem(candidate.parentId, candidate.id)
            val _ = gateway.addFolderItem(noCopyTarget.parentId, noCopyTarget.id)
            gateway.onResolveInventoryItem = { item ->
                if (item.id == linkToNoCopy.id) noCopyTarget else item
            }
            val objFullId = UUID.randomUUID()
            val localId = 920L + idx
            gateway.onRez = {
                val _ = gateway.sceneObjects.add(
                    SimObject(
                        localId = localId,
                        fullId = objFullId,
                        ownerId = selfId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                )
                Vec3(128f, 128f, 30f)
            }
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { folderId, _ ->
                if (folderId == destFolderId) {
                    val _ = gateway.addFolderItem(folderId)
                }
            }

            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
            coordinator.unpackBoxItem(candidate)
            advanceUntilIdle()

            assertEquals("Must call takeObject for ${candidate.name}", listOf(localId), gateway.takeCalls)
        }
    }

    @Test
    fun copyableBoxCancelledAfterRezSafelyReturnsTemporaryCopyWithoutTouchingOriginal() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val boxItem = sampleBoxItem("Cancelled Copyable Box", ownerMask = InventoryItem.PERM_COPY)
        val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 930L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loading
            Vec3(128f, 128f, 30f)
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(boxItem)
        advanceTimeBy(150L)
        assertTrue(coordinator.isBusy())

        coordinator.reset()
        advanceUntilIdle()

        assertEquals("Cancelling may return only the verified temporary box", listOf(930L), gateway.takeCalls)
        assertTrue("Original copyable item must remain in inventory", boxItem.id in gateway.folderItemIds(boxItem.parentId))
    }

    @Test
    fun copyableBoxUnconfirmedPartialUnpackDoesNotTake() = runTest {
        val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
        val boxItem = sampleBoxItem("Partial Copyable Box", ownerMask = InventoryItem.PERM_COPY)
        val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 931L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 3))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, attempt ->
            if (folderId == destFolderId && attempt == 1) {
                val _ = gateway.addFolderItem(folderId)
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(boxItem)
        advanceUntilIdle()

        assertTrue("Unconfirmed partial unpack must never take box", gateway.takeCalls.isEmpty())
        assertTrue(coordinator.unpackProgress.value is UnpackProgressState.Unconfirmed)
    }

    @Test
    fun cleanupNeverTakesRecycledLocalIdOrObjectFromChangedSessionOrRegion() = runTest {
        val mutations: List<(FakeBoxUnpackGateway, SimObject) -> Unit> = listOf(
            { gateway, obj ->
                gateway.sceneObjects.clear()
                gateway.sceneObjects += obj.copy(fullId = UUID.randomUUID())
            },
            { gateway, _ -> gateway.regionHandle++ },
            { gateway, _ -> gateway.sessionUuid = UUID.randomUUID() },
        )
        for (mutate in mutations) {
            val gateway = FakeBoxUnpackGateway(selfUuid = selfId, receivedFolder = receivedFolderId)
            val boxItem = sampleBoxItem("Private Box", ownerMask = InventoryItem.PERM_COPY)
            val _ = gateway.addFolderItem(boxItem.parentId, boxItem.id)
            val objFullId = UUID.randomUUID()
            val original = SimObject(
                localId = 935L,
                fullId = objFullId,
                ownerId = selfId,
                position = Vec3(128f, 128f, 30f),
            )
            gateway.onRez = {
                gateway.sceneObjects += original
                original.position
            }
            gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
            gateway.onCreateFolder = { _, _ -> destFolderId }
            gateway.onFetchFolder = { folderId, _ ->
                mutate(gateway, original)
                repeat(2) { val _ = gateway.addFolderItem(folderId) }
            }
            val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
            coordinator.unpackBoxItem(boxItem)
            advanceUntilIdle()

            assertTrue("Contents can be confirmed without a cleanup request", coordinator.unpackProgress.value is UnpackProgressState.Done)
            assertTrue("Never take a recycled local ID or changed region/session's object", gateway.takeCalls.isEmpty())
            assertTrue(boxItem.id in gateway.folderItemIds(boxItem.parentId))
        }
    }

    @Test
    fun noCopyBoxCapturesReturnedUuidFromLiveInventoryDelivery() = runTest {
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            objectsFolder = objectsFolderId,
        )
        val preExistingObjectsItemId = gateway.addFolderItem(objectsFolderId)
        val noCopyBox = sampleBoxItem("No-Copy Gacha Box", ownerMask = InventoryItem.PERM_TRANSFER)
        val returnedBoxUuid = UUID.randomUUID()
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 940L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 2))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            if (folderId == destFolderId) {
                repeat(2) {
                    val _ = gateway.addFolderItem(folderId)
                }
            }
        }
        gateway.onTakeObject = {
            // Live delivery emitted synchronously when simulator responds to DeRezObject;
            // coordinator must already be subscribed before calling takeObject.
            val _ = gateway.deliveriesFlow.tryEmit(
                InventoryDeliveryEvent(
                    folderIds = setOf(objectsFolderId),
                    items = listOf(
                        InventoryItem(
                            id = preExistingObjectsItemId,
                            parentId = objectsFolderId,
                            name = "Old Object",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                            ownerMask = InventoryItem.PERM_ALL,
                        ),
                        InventoryItem(
                            id = returnedBoxUuid,
                            parentId = objectsFolderId,
                            name = "No-Copy Gacha Box",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = UUID.randomUUID(),
                            ownerMask = InventoryItem.PERM_TRANSFER,
                        ),
                    ),
                ),
            )
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(noCopyBox)
        advanceUntilIdle()

        assertEquals("No-copy box must be reclaimed via takeObject", listOf(940L), gateway.takeCalls)
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state", done)
        assertEquals(
            "Done state must report server-assigned returned UUID rather than stale pre-rez ID",
            returnedBoxUuid,
            done!!.sourceBoxItemId,
        )
    }

    @Test
    fun noCopyBoxFallsBackToForcedObjectsFolderRefreshDiffWhenLiveDeliveryIsMissed() = runTest {
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            objectsFolder = objectsFolderId,
        )
        val _ = gateway.addFolderItem(objectsFolderId)
        val noCopyBox = sampleBoxItem("Delayed Return No-Copy Box", ownerMask = InventoryItem.PERM_TRANSFER)
        val returnedBoxUuid = UUID.randomUUID()
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 941L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            when (folderId) {
                destFolderId -> {
                    val _ = gateway.addFolderItem(folderId)
                }

                objectsFolderId -> {
                    val _ = gateway.addFolderItem(objectsFolderId, returnedBoxUuid)
                }
            }
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(noCopyBox)
        advanceUntilIdle()

        assertEquals(listOf(941L), gateway.takeCalls)
        assertTrue(
            "Must force-refresh Objects folder when live delivery does not arrive",
            gateway.fetchHistory.contains(objectsFolderId to true),
        )
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Expected Done state", done)
        assertEquals(returnedBoxUuid, done!!.sourceBoxItemId)
    }

    @Test
    fun noCopyBoxEmitsNullSourceBoxItemIdWhenReturnResolutionTimesOut() = runTest {
        val gateway = FakeBoxUnpackGateway(
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
            objectsFolder = objectsFolderId,
        )
        val _ = gateway.addFolderItem(objectsFolderId)
        val noCopyBox = sampleBoxItem("Slow Sim No-Copy Box", ownerMask = InventoryItem.PERM_TRANSFER)
        val objFullId = UUID.randomUUID()
        gateway.onRez = {
            val _ = gateway.sceneObjects.add(
                SimObject(
                    localId = 942L,
                    fullId = objFullId,
                    ownerId = selfId,
                    position = Vec3(128f, 128f, 30f),
                ),
            )
            Vec3(128f, 128f, 30f)
        }
        gateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(sampleTaskItems(count = 1))
        gateway.onCreateFolder = { _, _ -> destFolderId }
        gateway.onFetchFolder = { folderId, _ ->
            if (folderId == destFolderId) {
                val _ = gateway.addFolderItem(folderId)
            }
            // Objects folder never receives the returned item before timeout.
        }

        val coordinator = BoxUnpackCoordinator(scope = this, gateway = gateway, timing = testTiming())
        coordinator.unpackBoxItem(noCopyBox)
        advanceUntilIdle()

        assertEquals(listOf(942L), gateway.takeCalls)
        val done = coordinator.unpackProgress.value as? UnpackProgressState.Done
        assertNotNull("Unpack must still complete when returned-ID wait times out", done)
        assertNull("Timed-out no-copy return must emit null rather than stale pre-rez UUID", done!!.sourceBoxItemId)
    }

    @Test
    fun rlvaInventoryAndEditRestrictionsFailFastAcrossUnpackAndSingleCopy() = runTest {
        val box = sampleBoxItem("RLVa Guarded Box")
        val rezzedFullId = UUID.randomUUID()
        val rezzedObj = SimObject(
            localId = 950L,
            fullId = rezzedFullId,
            ownerId = selfId,
            position = Vec3(128f, 128f, 30f),
        )
        val taskItems = sampleTaskItems(count = 2)

        // 1. @showinv=n blocks unpackBoxItem, unpackRezzedObject, and copySingleTaskItem without rezzing, creating folders, or copying.
        val invBlockedGateway = FakeBoxUnpackGateway(
            connected = true,
            canOpenInventoryAllowed = false,
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
        )
        invBlockedGateway.sceneObjects += rezzedObj
        invBlockedGateway.props[rezzedFullId] = ObjectPropertiesInfo(
            objectId = rezzedFullId,
            name = "RLVa Guarded Box",
            ownerId = selfId,
        )
        invBlockedGateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(taskItems)
        val invBlockedCoordinator = BoxUnpackCoordinator(scope = this, gateway = invBlockedGateway, timing = testTiming())

        invBlockedCoordinator.unpackBoxItem(box)
        advanceUntilIdle()
        val boxInvErr = invBlockedCoordinator.unpackProgress.value as? UnpackProgressState.Error
        assertNotNull("Expected Error state for unpackBoxItem under @showinv=n", boxInvErr)
        assertEquals(UiText.StringResource(FeatureInventoryR.string.world_rlva_inventory_locked_message), boxInvErr!!.reason)

        invBlockedCoordinator.unpackRezzedObject(rezzedObj, displayName = "RLVa Guarded Box")
        advanceUntilIdle()
        val rezzedInvErr = invBlockedCoordinator.unpackProgress.value as? UnpackProgressState.Error
        assertNotNull("Expected Error state for unpackRezzedObject under @showinv=n", rezzedInvErr)
        assertEquals(UiText.StringResource(FeatureInventoryR.string.world_rlva_inventory_locked_message), rezzedInvErr!!.reason)

        val singleInvResult = invBlockedCoordinator.copySingleTaskItem(rezzedObj, taskItems.first(), destFolderId)
        assertTrue("Expected PermissionDenied under @showinv=n, got $singleInvResult", singleInvResult is TaskItemCopyResult.PermissionDenied)
        assertEquals(
            UiText.StringResource(FeatureInventoryR.string.world_rlva_inventory_locked_message),
            (singleInvResult as TaskItemCopyResult.PermissionDenied).reason,
        )
        assertTrue("Expected zero rez calls under @showinv=n", invBlockedGateway.rezCalls.isEmpty())
        assertTrue("Expected zero createFolder calls under @showinv=n", invBlockedGateway.createFolderCalls.isEmpty())
        assertTrue("Expected zero copyTaskInventoryToFolder calls under @showinv=n", invBlockedGateway.copyCalls.isEmpty())

        // 2. @edit=n / @editobj:<uuid>=n blocks unpackBoxItem, unpackRezzedObject, and copySingleTaskItem without rezzing, creating folders, or copying.
        val editBlockedGateway = FakeBoxUnpackGateway(
            connected = true,
            canEditAllowed = false,
            selfUuid = selfId,
            receivedFolder = receivedFolderId,
        )
        editBlockedGateway.sceneObjects += rezzedObj
        editBlockedGateway.props[rezzedFullId] = ObjectPropertiesInfo(
            objectId = rezzedFullId,
            name = "RLVa Guarded Box",
            ownerId = selfId,
        )
        editBlockedGateway.taskStates[rezzedFullId] = TaskInventoryLoadState.Loaded(taskItems)
        val editBlockedCoordinator = BoxUnpackCoordinator(scope = this, gateway = editBlockedGateway, timing = testTiming())

        editBlockedCoordinator.unpackBoxItem(box)
        advanceUntilIdle()
        val boxEditErr = editBlockedCoordinator.unpackProgress.value as? UnpackProgressState.Error
        assertNotNull("Expected Error state for unpackBoxItem under @edit=n", boxEditErr)
        assertEquals(UiText.StringResource(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), boxEditErr!!.reason)

        editBlockedCoordinator.unpackRezzedObject(rezzedObj, displayName = "RLVa Guarded Box")
        advanceUntilIdle()
        val rezzedEditErr = editBlockedCoordinator.unpackProgress.value as? UnpackProgressState.Error
        assertNotNull("Expected Error state for unpackRezzedObject under @edit=n", rezzedEditErr)
        assertEquals(UiText.StringResource(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted), rezzedEditErr!!.reason)

        val singleEditResult = editBlockedCoordinator.copySingleTaskItem(rezzedObj, taskItems.first(), destFolderId)
        assertTrue("Expected PermissionDenied under @edit=n, got $singleEditResult", singleEditResult is TaskItemCopyResult.PermissionDenied)
        assertEquals(
            UiText.StringResource(FeatureWorldToolsR.string.core_notice_rlva_edit_restricted),
            (singleEditResult as TaskItemCopyResult.PermissionDenied).reason,
        )
        assertTrue("Expected zero rez calls under @edit=n", editBlockedGateway.rezCalls.isEmpty())
        assertTrue("Expected zero createFolder calls under @edit=n", editBlockedGateway.createFolderCalls.isEmpty())
        assertTrue("Expected zero copyTaskInventoryToFolder calls under @edit=n", editBlockedGateway.copyCalls.isEmpty())
    }
}
