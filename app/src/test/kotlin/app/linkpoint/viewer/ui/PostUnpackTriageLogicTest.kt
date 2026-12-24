package app.linkpoint.viewer.ui

import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

class PostUnpackTriageLogicTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val bodyPartsId = UUID.fromString("00000000-0000-4000-8000-000000000013")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val receivedId = UUID.fromString("00000000-0000-4000-8000-000000000050")
    private val unpackedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val secondDemoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")

    private fun item(
        name: String,
        assetType: Int,
        parentId: UUID = unpackedFolderId,
        canCopy: Boolean = true,
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = null,
        ownerMask = if (canCopy) InventoryItem.PERM_ALL else InventoryItem.PERM_TRANSFER,
    )

    private fun sampleInventory(
        unpackedItems: List<InventoryItem> = emptyList(),
        receivedItems: List<InventoryItem> = emptyList(),
    ): InventoryState {
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            bodyPartsId to InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            receivedId to InventoryFolder(receivedId, rootId, "Received Items", 50, 1),
            unpackedFolderId to InventoryFolder(unpackedFolderId, receivedId, "Cyber Jacket Box", -1, 1),
            secondDemoFolderId to InventoryFolder(secondDemoFolderId, receivedId, "Neon Boots Demo", -1, 1),
        )
        val items = linkedMapOf<UUID, List<InventoryItem>>()
        if (unpackedItems.isNotEmpty()) {
            items[unpackedFolderId] = unpackedItems
        }
        if (receivedItems.isNotEmpty()) {
            items[receivedId] = receivedItems
        }
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys.toSet(),
        )
    }

    private class StatefulUndoExecutor(
        var inv: InventoryState,
    ) : InventoryUndoExecutor {
        val calls = mutableListOf<String>()

        override fun currentInventory(): InventoryState = inv

        override suspend fun renameFolder(folderId: UUID, newName: String) {
            calls += "renameFolder:$folderId:$newName"
        }

        override suspend fun renameItem(itemId: UUID, newName: String) {
            calls += "renameItem:$itemId:$newName"
        }

        override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
            calls += "moveFolder:$folderId:$destinationFolderId"
            val f = inv.folders[folderId] ?: return
            inv = inv.copy(folders = inv.folders + (folderId to f.copy(parentId = destinationFolderId)))
        }

        override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
            calls += "moveItem:$itemId:$destinationFolderId"
            val existing = inv.findItem(itemId) ?: return
            val updatedItems = inv.items.toMutableMap()
            updatedItems[existing.parentId] = updatedItems[existing.parentId].orEmpty().filterNot { it.id == itemId }
            updatedItems[destinationFolderId] = updatedItems[destinationFolderId].orEmpty() + existing.copy(parentId = destinationFolderId)
            inv = inv.copy(items = updatedItems)
        }

        override suspend fun moveBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
        ): BulkInventoryResult {
            calls += "moveBulk:${folderIds.size}:${itemIds.size}:$destinationFolderId"
            folderIds.forEach { moveFolder(it, destinationFolderId) }
            itemIds.forEach { moveItem(it, destinationFolderId) }
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }

        override suspend fun trashFolder(folderId: UUID) {
            calls += "trashFolder:$folderId"
            val trash = inv.trashFolderId() ?: return
            val f = inv.folders[folderId] ?: return
            inv = inv.copy(folders = inv.folders + (folderId to f.copy(parentId = trash)))
        }

        override suspend fun trashItem(itemId: UUID) {
            calls += "trashItem:$itemId"
            val trash = inv.trashFolderId() ?: return
            moveItem(itemId, trash)
        }

        override suspend fun trashBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult {
            calls += "trashBulk:${folderIds.size}:${itemIds.size}"
            val trash = inv.trashFolderId() ?: return BulkInventoryResult(succeeded = 0, failed = folderIds.size + itemIds.size)
            folderIds.forEach { trashFolder(it) }
            itemIds.forEach { moveItem(it, trash) }
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }

        override suspend fun restoreFolderFromTrash(folderId: UUID): UUID {
            calls += "restoreFolderFromTrash:$folderId"
            val target = inv.rootId ?: UUID(0, 0)
            moveFolder(folderId, target)
            return target
        }

        override suspend fun restoreFromTrash(itemId: UUID): UUID {
            calls += "restoreFromTrash:$itemId"
            val target = inv.rootId ?: UUID(0, 0)
            moveItem(itemId, target)
            return target
        }

        override suspend fun restoreBulkFromTrash(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult {
            calls += "restoreBulkFromTrash:${folderIds.size}:${itemIds.size}"
            val target = inv.rootId ?: UUID(0, 0)
            folderIds.forEach { moveFolder(it, target) }
            itemIds.forEach { moveItem(it, target) }
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }
    }

    @Test
    fun classifyUnpackedItemCategorizesAllExpectedTypesDeterministically() {
        assertEquals(UnpackTriageCategory.WEARABLE, PostUnpackTriageLogic.classifyUnpackedItem(item("Silk Shirt", 5)))
        assertEquals(UnpackTriageCategory.WEARABLE, PostUnpackTriageLogic.classifyUnpackedItem(item("Bento Shape", 13)))
        assertEquals(UnpackTriageCategory.ATTACHMENT, PostUnpackTriageLogic.classifyUnpackedItem(item("Cyber Visor", 6)))
        assertEquals(UnpackTriageCategory.HUD, PostUnpackTriageLogic.classifyUnpackedItem(item("Cyber Jacket Texture HUD", 6)))
        assertEquals(UnpackTriageCategory.HUD, PostUnpackTriageLogic.classifyUnpackedItem(item("Lipstick Applier", 6)))
        assertEquals(UnpackTriageCategory.DEMO_OR_ALT_SIZE, PostUnpackTriageLogic.classifyUnpackedItem(item("Cyber Jacket (Maitreya)", 6)))
        assertEquals(UnpackTriageCategory.DEMO_OR_ALT_SIZE, PostUnpackTriageLogic.classifyUnpackedItem(item("Cyber Jacket - Legacy", 6)))
        assertEquals(UnpackTriageCategory.DEMO_OR_ALT_SIZE, PostUnpackTriageLogic.classifyUnpackedItem(item("Summer Dress DEMO", 5)))
        assertEquals(UnpackTriageCategory.DEMO_OR_ALT_SIZE, PostUnpackTriageLogic.classifyUnpackedItem(item("Pants - L", 6)))
        assertEquals(UnpackTriageCategory.LANDMARK, PostUnpackTriageLogic.classifyUnpackedItem(item("Mainstore Landmark", 3)))
        assertEquals(UnpackTriageCategory.NOTECARD, PostUnpackTriageLogic.classifyUnpackedItem(item("Read Me & Credits", 7)))
        assertEquals(UnpackTriageCategory.SCRIPT, PostUnpackTriageLogic.classifyUnpackedItem(item("Unpacker Script", 10)))
        assertEquals(UnpackTriageCategory.OTHER, PostUnpackTriageLogic.classifyUnpackedItem(item("Product Poster", 0)))
    }

    @Test
    fun buildTriagePlanNeverPreSelectsNoCopyItemsOrNoCopySpentBox() {
        val copyableLandmark = item("Store LM", 3, canCopy = true)
        val noCopyLandmark = item("Rare Gacha LM", 3, canCopy = false)
        val copyableNotecard = item("Styling Guide", 7, canCopy = true)
        val noCopyScript = item("Exclusive Script", 10, canCopy = false)
        val wearable = item("Jacket Alpha", 5, canCopy = true)
        val noCopyBox = item("Gacha Box", 6, parentId = receivedId, canCopy = false)

        val inv = sampleInventory(
            unpackedItems = listOf(copyableLandmark, noCopyLandmark, copyableNotecard, noCopyScript, wearable),
            receivedItems = listOf(noCopyBox),
        )

        val plan = PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = unpackedFolderId,
            sourceBoxItemId = noCopyBox.id,
        )
        assertNotNull(plan)
        plan!!

        // Only copyable clutter items are pre-selected
        assertEquals(setOf(copyableLandmark.id, copyableNotecard.id), plan.defaultTrashItemIds)
        assertFalse("No-copy landmark must never be pre-selected", noCopyLandmark.id in plan.defaultTrashItemIds)
        assertFalse("No-copy script must never be pre-selected", noCopyScript.id in plan.defaultTrashItemIds)

        // No-copy spent box is badged and never pre-selected
        assertTrue(plan.sourceBoxIsNoCopy)
        assertFalse(plan.defaultTrashSourceBox)

        // Verify no-copy flags on classified items
        val allClassified = plan.groups.flatMap { it.items }.associateBy { it.item.id }
        assertTrue(allClassified.getValue(noCopyLandmark.id).isNoCopy)
        assertTrue(allClassified.getValue(noCopyScript.id).isNoCopy)
        assertFalse(allClassified.getValue(copyableLandmark.id).isNoCopy)

        // Suggested wardrobe folders include Clothing, Body Parts, Objects in order
        assertEquals(listOf(clothingId, bodyPartsId, objectsId), plan.suggestedWardrobeFolders.map { it.id })
    }

    @Test
    fun partialFailurePreservesConfirmedTrashUndoWithoutClaimingFolderMove() = runTest {
        val landmark = item("Store LM", 3)
        val inv = sampleInventory(unpackedItems = listOf(landmark))
        val executor = StatefulUndoExecutor(inv)
        val failing = object : InventoryUndoExecutor by executor {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                throw IOException("Move failed")
            }
        }
        val coordinator = InventoryUndoCoordinator()
        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv, unpackedFolderId, clothingId, listOf(landmark.id), failing, coordinator,
        )
        assertEquals(0, result.movedFolderCount)
        assertEquals(1, result.trashedCount)
        assertEquals(1, result.failedCount)
        assertTrue(result.folderMoveFailed)
        assertFalse(result.scopeChanged)
        assertEquals(receivedId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(trashId, executor.currentInventory().findItem(landmark.id)?.parentId)
        assertTrue(result.recordedUndoCommand is InventoryUndoCommand.Trash)
        assertTrue(coordinator.state.value.peekUndo === result.recordedUndoCommand)
        assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(landmark.id)?.parentId)
    }

    @Test
    fun scopeChangeAfterTrashPreventsFolderMoveAndOldAccountUndoRecord() = runTest {
        val landmark = item("Store LM", 3)
        val inv = sampleInventory(unpackedItems = listOf(landmark))
        val executor = StatefulUndoExecutor(inv)
        val coordinator = InventoryUndoCoordinator()
        val newAccountCommand = InventoryUndoCommand.Rename(UUID.randomUUID(), false, "Before", "After")
        val switching = object : InventoryUndoExecutor by executor {
            override suspend fun trashItem(itemId: UUID) {
                executor.trashItem(itemId)
                coordinator.clear()
                coordinator.record(newAccountCommand)
            }
        }
        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv, unpackedFolderId, clothingId, listOf(landmark.id), switching, coordinator,
        )
        assertTrue(result.scopeChanged)
        assertFalse(result.hasChanges)
        assertNull(result.recordedUndoCommand)
        assertFalse(executor.calls.any { it.startsWith("moveFolder:") })
        assertEquals(listOf(newAccountCommand), coordinator.state.value.undoStack)
    }

    @Test
    fun buildTriagePlanPreSelectsCopyableSpentBox() {
        val copyableBox = item("Apparel Box", 6, parentId = receivedId, canCopy = true)
        val inv = sampleInventory(receivedItems = listOf(copyableBox))

        val plan = PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = unpackedFolderId,
            sourceBoxItemId = copyableBox.id,
        )
        assertNotNull(plan)
        assertFalse(plan!!.sourceBoxIsNoCopy)
        assertTrue(plan.defaultTrashSourceBox)
    }

    @Test
    fun executePostUnpackTriageBatchMovesFolderAndTrashesClutterAndRollsBackInOneTap() = runTest {
        val landmark = item("Store LM", 3, canCopy = true)
        val notecard = item("Credits", 7, canCopy = true)
        val spentBox = item("Cyber Jacket Box", 6, parentId = receivedId, canCopy = true)
        val inv = sampleInventory(
            unpackedItems = listOf(landmark, notecard),
            receivedItems = listOf(spentBox),
        )
        val executor = StatefulUndoExecutor(inv)
        val coordinator = InventoryUndoCoordinator()

        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = executor.currentInventory(),
            folderId = unpackedFolderId,
            destinationFolderId = clothingId,
            trashItemIds = listOf(landmark.id, notecard.id, spentBox.id),
            executor = executor,
            undoCoordinator = coordinator,
        )

        assertEquals(1, result.movedFolderCount)
        assertEquals(3, result.trashedCount)
        assertTrue(result.recordedUndoCommand is InventoryUndoCommand.Batch)
        assertEquals(clothingId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(trashId, executor.currentInventory().findItem(landmark.id)?.parentId)
        assertEquals(trashId, executor.currentInventory().findItem(notecard.id)?.parentId)
        assertEquals(trashId, executor.currentInventory().findItem(spentBox.id)?.parentId)

        // One-tap undo restores BOTH the folder's previous parent AND all trashed items
        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertEquals(receivedId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(landmark.id)?.parentId)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(notecard.id)?.parentId)
        assertEquals(receivedId, executor.currentInventory().findItem(spentBox.id)?.parentId)
    }

    @Test
    fun executeTryOnFolderMoveAndTrashBatchesRecordReversibleCommands() = runTest {
        val inv = sampleInventory()
        val executor = StatefulUndoExecutor(inv)
        val coordinator = InventoryUndoCoordinator()

        val moveResult = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = executor.currentInventory(),
            folderIds = listOf(unpackedFolderId, secondDemoFolderId, clothingId), // clothingId is protected & excluded
            destinationFolderId = clothingId,
            executor = executor,
            undoCoordinator = coordinator,
        )
        assertEquals(2, moveResult.movedFolderCount)
        assertEquals(clothingId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(clothingId, executor.currentInventory().folders[secondDemoFolderId]?.parentId)

        val undoMove = coordinator.undo(executor)
        assertTrue(undoMove is InventoryUndoOutcome.Applied)
        assertEquals(receivedId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(receivedId, executor.currentInventory().folders[secondDemoFolderId]?.parentId)

        val trashResult = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = executor.currentInventory(),
            folderIds = listOf(unpackedFolderId, secondDemoFolderId, cofId), // cofId is protected & excluded
            executor = executor,
            undoCoordinator = coordinator,
        )
        assertEquals(2, trashResult.trashedCount)
        assertEquals(trashId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(trashId, executor.currentInventory().folders[secondDemoFolderId]?.parentId)
        assertEquals(rootId, executor.currentInventory().folders[cofId]?.parentId)

        val undoTrash = coordinator.undo(executor)
        assertTrue(undoTrash is InventoryUndoOutcome.Applied)
        assertEquals(receivedId, executor.currentInventory().folders[unpackedFolderId]?.parentId)
        assertEquals(receivedId, executor.currentInventory().folders[secondDemoFolderId]?.parentId)
    }
}
