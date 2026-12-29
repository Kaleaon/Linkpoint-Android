package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class BoxUnpackCoordinatorRlvaTest {

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val parentFolderId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val receivedFolderId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val destFolderId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    private class FakeGateway(
        var canOpenInventoryAllowed: Boolean = true,
        var canEditAllowed: Boolean = true,
        private val selfUuid: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111"),
        private val receivedFolder: UUID = UUID.fromString("33333333-3333-4333-8333-333333333333"),
    ) : BoxUnpackGateway {
        val sceneObjects = mutableListOf<SimObject>()
        val props = mutableMapOf<UUID, ObjectPropertiesInfo>()
        val taskStates = mutableMapOf<UUID, TaskInventoryLoadState>()
        val taskInvs = mutableMapOf<UUID, List<TaskInventoryItem>>()
        val deliveriesFlow = MutableSharedFlow<InventoryDeliveryEvent>(
            extraBufferCapacity = 16,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        val rezCalls = mutableListOf<InventoryItem>()
        val requestTaskInventoryCalls = mutableListOf<Long>()
        val createFolderCalls = mutableListOf<Pair<UUID, String>>()
        val copyCalls = mutableListOf<Triple<Long, UUID, UUID>>()
        val takeCalls = mutableListOf<Long>()

        var onCanEditObject: ((Long, UUID?) -> Boolean)? = null

        override fun isConnected(): Boolean = true
        override fun selfId(): UUID = selfUuid
        override fun sceneSnapshot(): List<SimObject> = sceneObjects.toList()
        override fun objectProperties(): Map<UUID, ObjectPropertiesInfo> = props.toMap()
        override fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState> = taskStates.toMap()
        override fun taskInventories(): Map<UUID, List<TaskInventoryItem>> = taskInvs.toMap()
        override val inventoryDeliveries: SharedFlow<InventoryDeliveryEvent> = deliveriesFlow
        override fun folderItemIds(folderId: UUID): Set<UUID> = emptySet()
        override fun captureTaskInventoryTransferFence(
            localId: Long,
            objectId: UUID,
        ): ViewerSession.TaskInventoryTransferFence? = null
        override fun receivedItemsOrObjectsFolderId(): UUID = receivedFolder
        override fun canOpenInventory(): Boolean = canOpenInventoryAllowed
        override fun canEditObject(localId: Long, objectId: UUID?): Boolean = onCanEditObject?.invoke(localId, objectId) ?: canEditAllowed
        override fun rezInventoryItem(item: InventoryItem): Vec3 {
            rezCalls += item
            return Vec3(128f, 128f, 30f)
        }
        override fun inspectObject(localId: Long) = Unit
        override fun requestTaskInventory(localId: Long) {
            requestTaskInventoryCalls += localId
        }
        override suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID {
            createFolderCalls += parentId to name
            return UUID.fromString("44444444-4444-4444-8444-444444444444")
        }
        override suspend fun removeInventoryFolderAsync(folderId: UUID) = Unit
        override fun captureTaskInventoryTransferFence(localId: Long, objectId: UUID): ViewerSession.TaskInventoryTransferFence? {
            val fence = object : ViewerSession.TaskInventoryTransferFence {
                override fun isCurrent(): Boolean = sceneObjects.any { it.localId == localId && it.fullId == objectId }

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
        }
        override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) = Unit
        override fun sceneContext(): BoxUnpackSceneContext = BoxUnpackSceneContext(selfUuid, UUID(0L, 1L), 100L)
        override fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean {
            takeCalls += localId
            return true
        }
        override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = OutfitActionResult.Success(0)
    }

    @Test
    fun rlvaInventoryAndEditGuardsFailFastWithoutCreatingFoldersOrCopying() = runTest {
        val box = InventoryItem(
            id = UUID.randomUUID(),
            parentId = parentFolderId,
            name = "RLVa Guarded Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY,
        )
        val objFullId = UUID.randomUUID()
        val obj = SimObject(localId = 800L, fullId = objFullId, ownerId = selfId, position = Vec3(128f, 128f, 30f))
        val taskItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objFullId,
            assetId = UUID.randomUUID(),
            name = "Shirt",
            description = "",
            assetType = 5,
            invType = 5,
            ownerMask = InventoryItem.PERM_COPY,
        )

        val expectedInvReason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE))
        val expectedEditReason = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED))

        // 1. Blocked @showinv=n
        val invGateway = FakeGateway(canOpenInventoryAllowed = false, selfUuid = selfId, receivedFolder = receivedFolderId)
        invGateway.sceneObjects += obj
        invGateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "RLVa Guarded Box", ownerId = selfId)
        invGateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(taskItem))
        val invCoord = BoxUnpackCoordinator(scope = this, gateway = invGateway)

        invCoord.unpackBoxItem(box)
        advanceUntilIdle()
        assertEquals(expectedInvReason, (invCoord.unpackProgress.value as? UnpackProgressState.Error)?.reason)
        assertFalse(invCoord.isBusy())

        invCoord.unpackRezzedObject(obj, displayName = "RLVa Guarded Box")
        advanceUntilIdle()
        assertEquals(expectedInvReason, (invCoord.unpackProgress.value as? UnpackProgressState.Error)?.reason)

        val invSingle = invCoord.copySingleTaskItem(obj, taskItem, destFolderId)
        assertTrue(invSingle is TaskItemCopyResult.PermissionDenied)
        assertEquals(expectedInvReason, (invSingle as TaskItemCopyResult.PermissionDenied).reason)
        assertTrue(invGateway.rezCalls.isEmpty())
        assertTrue(invGateway.requestTaskInventoryCalls.isEmpty())
        assertTrue(invGateway.createFolderCalls.isEmpty())
        assertTrue(invGateway.copyCalls.isEmpty())

        // 2. Blocked @edit=n / @editobj:<uuid>=n
        val editGateway = FakeGateway(canEditAllowed = false, selfUuid = selfId, receivedFolder = receivedFolderId)
        editGateway.sceneObjects += obj
        editGateway.props[objFullId] = ObjectPropertiesInfo(objectId = objFullId, name = "RLVa Guarded Box", ownerId = selfId)
        editGateway.taskStates[objFullId] = TaskInventoryLoadState.Loaded(listOf(taskItem))
        val editCoord = BoxUnpackCoordinator(scope = this, gateway = editGateway)

        editCoord.unpackBoxItem(box)
        advanceUntilIdle()
        assertEquals(expectedEditReason, (editCoord.unpackProgress.value as? UnpackProgressState.Error)?.reason)
        assertFalse(editCoord.isBusy())

        editCoord.unpackRezzedObject(obj, displayName = "RLVa Guarded Box")
        advanceUntilIdle()
        val editErr = editCoord.unpackProgress.value as? UnpackProgressState.Error
        assertNotNull(editErr)
        assertEquals(expectedEditReason, editErr!!.reason)

        val editSingle = editCoord.copySingleTaskItem(obj, taskItem, destFolderId)
        assertTrue(editSingle is TaskItemCopyResult.PermissionDenied)
        assertEquals(expectedEditReason, (editSingle as TaskItemCopyResult.PermissionDenied).reason)
        assertTrue(editGateway.rezCalls.isEmpty())
        assertTrue(editGateway.requestTaskInventoryCalls.isEmpty())
        assertTrue(editGateway.createFolderCalls.isEmpty())
        assertTrue(editGateway.copyCalls.isEmpty())
    }
}
