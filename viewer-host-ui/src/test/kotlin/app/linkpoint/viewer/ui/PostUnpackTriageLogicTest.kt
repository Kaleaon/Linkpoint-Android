package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class PostUnpackTriageLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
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
        id: UUID = UUID.randomUUID(),
    ): InventoryItem = InventoryItem(
        id = id,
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

    private open class StatefulUndoExecutor(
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
            return BulkInventoryResult(
                succeeded = folderIds.size + itemIds.size,
                failed = 0,
                succeededIds = (folderIds + itemIds).toSet(),
            )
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
            return BulkInventoryResult(
                succeeded = folderIds.size + itemIds.size,
                failed = 0,
                succeededIds = (folderIds + itemIds).toSet(),
            )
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
            return BulkInventoryResult(
                succeeded = folderIds.size + itemIds.size,
                failed = 0,
                succeededIds = (folderIds + itemIds).toSet(),
            )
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
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID): Unit = throw IOException("Move failed")
        }
        val coordinator = InventoryUndoCoordinator()
        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv,
            unpackedFolderId,
            clothingId,
            listOf(landmark.id),
            failing,
            coordinator,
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
            inv,
            unpackedFolderId,
            clothingId,
            listOf(landmark.id),
            switching,
            coordinator,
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
    fun buildTriagePlanNeverPreSelectsCopyableSpentBoxWhenItemsWereSkipped() {
        val copyableBox = item("Mixed Box", 6, parentId = receivedId, canCopy = true)
        val inv = sampleInventory(receivedItems = listOf(copyableBox))

        val plan = PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = unpackedFolderId,
            sourceBoxItemId = copyableBox.id,
            skippedItemCount = 1,
        )
        assertNotNull(plan)
        assertFalse(plan!!.sourceBoxIsNoCopy)
        assertFalse("Must never pre-select trashing source box when items were skipped", plan.defaultTrashSourceBox)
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

    @Test
    fun buildTriagePlanSortsGroupedItemsWithLocaleCollationAndUuidTieBreaker() {
        val lowerUuid = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val higherUuid = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val eAccent = item("Écharpe", assetType = 5)
        val foulard = item("Foulard", assetType = 5)
        val cape = item("Cape", assetType = 5)
        val jacketUpper = item("Jacket", assetType = 5, id = higherUuid)
        val jacketLower = item("jacket", assetType = 5, id = lowerUuid)

        val invForward = sampleInventory(
            unpackedItems = listOf(foulard, jacketUpper, eAccent, jacketLower, cape),
        )
        val invReversed = sampleInventory(
            unpackedItems = listOf(jacketLower, eAccent, jacketUpper, foulard, cape),
        )

        val planForward = PostUnpackTriageLogic.buildTriagePlan(
            inv = invForward,
            folderId = unpackedFolderId,
            locale = Locale.FRENCH,
        )
        val planReversed = PostUnpackTriageLogic.buildTriagePlan(
            inv = invReversed,
            folderId = unpackedFolderId,
            locale = Locale.FRENCH,
        )
        assertNotNull(planForward)
        assertNotNull(planReversed)

        val expectedIds = listOf(cape.id, eAccent.id, foulard.id, lowerUuid, higherUuid)
        val forwardIds = planForward!!.groups
            .first { it.category == UnpackTriageCategory.WEARABLE }
            .items
            .map { it.item.id }
        val reversedIds = planReversed!!.groups
            .first { it.category == UnpackTriageCategory.WEARABLE }
            .items
            .map { it.item.id }

        assertEquals(expectedIds, forwardIds)
        assertEquals(expectedIds, reversedIds)
    }

    @Test
    fun eligibleWardrobeMoveTargetsSortsBreadcrumbsWithLocaleCollationAndUuidTieBreaker() {
        val eFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val fFolderId = UUID.fromString("00000000-0000-4000-8000-000000000302")
        val tieLowId = UUID.fromString("00000000-0000-4000-8000-000000000303")
        val tieHighId = UUID.fromString("00000000-0000-4000-8000-000000000304")

        val base = sampleInventory()
        val extraFolders = linkedMapOf(
            fFolderId to InventoryFolder(fFolderId, clothingId, "Foulards", -1, 1),
            tieHighId to InventoryFolder(tieHighId, clothingId, "Hats", -1, 1),
            eFolderId to InventoryFolder(eFolderId, clothingId, "Écharpes", -1, 1),
            tieLowId to InventoryFolder(tieLowId, clothingId, "hats", -1, 1),
        )
        val invForward = base.copy(
            folders = base.folders + extraFolders,
            loaded = base.loaded + extraFolders.keys,
        )
        val invReversed = base.copy(
            folders = base.folders + linkedMapOf(
                tieLowId to extraFolders.getValue(tieLowId),
                eFolderId to extraFolders.getValue(eFolderId),
                tieHighId to extraFolders.getValue(tieHighId),
                fFolderId to extraFolders.getValue(fFolderId),
            ),
            loaded = base.loaded + extraFolders.keys,
        )

        val targetsForward = PostUnpackTriageLogic.eligibleWardrobeMoveTargets(
            inv = invForward,
            movingFolderIds = listOf(unpackedFolderId),
            locale = Locale.FRENCH,
        )
        val targetsReversed = PostUnpackTriageLogic.eligibleWardrobeMoveTargets(
            inv = invReversed,
            movingFolderIds = listOf(unpackedFolderId),
            locale = Locale.FRENCH,
        )

        val idsForward = targetsForward.map { it.id }
        val idsReversed = targetsReversed.map { it.id }
        assertEquals(idsForward, idsReversed)

        // Suggested top-level wardrobe folders and root folder retain top priority
        assertEquals(listOf(clothingId, bodyPartsId, objectsId, rootId), idsForward.take(4))

        // Clothing subfolders sort by French collation ('Écharpes' before 'Foulards') and tie-break by UUID
        val customOrder = idsForward.filter { it in extraFolders.keys }
        assertEquals(listOf(eFolderId, fFolderId, tieLowId, tieHighId), customOrder)
    }

    @Test
    fun executePostUnpackTriageBatchPreservesTrashUndoWhenMoveFolderThrows() = runTest {
        val landmark = item("Store LM", 3, canCopy = true)
        val notecard = item("Credits", 7, canCopy = true)
        val inv = sampleInventory(unpackedItems = listOf(landmark, notecard))
        val executor = object : StatefulUndoExecutor(inv) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID): Unit = throw IllegalStateException("Region rejected folder move")
        }
        val coordinator = InventoryUndoCoordinator()

        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = executor.currentInventory(),
            folderId = unpackedFolderId,
            destinationFolderId = clothingId,
            trashItemIds = listOf(landmark.id, notecard.id),
            executor = executor,
            undoCoordinator = coordinator,
        )

        assertEquals(0, result.movedFolderCount)
        assertEquals(2, result.trashedCount)
        assertEquals(1, result.failedCount)
        assertEquals(emptyList<String>(), result.failureDetails)
        assertTrue(result.recordedUndoCommand is InventoryUndoCommand.Trash)
        assertEquals(result.recordedUndoCommand, coordinator.state.value.peekUndo)
        assertEquals(trashId, executor.currentInventory().findItem(landmark.id)?.parentId)
        assertEquals(trashId, executor.currentInventory().findItem(notecard.id)?.parentId)

        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(landmark.id)?.parentId)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(notecard.id)?.parentId)
    }

    @Test
    fun executePostUnpackTriageBatchPreservesTrashUndoWhenFolderIsUserProtectedOrHasProtectedDescendant() = runTest {
        val landmark = item("Store LM", 3, canCopy = true)
        val childProtectedId = UUID.fromString("00000000-0000-4000-8000-000000000199")
        val base = sampleInventory(unpackedItems = listOf(landmark))
        val userProtectedInv = base.copy(userProtectedFolderIds = setOf(unpackedFolderId))
        val executor1 = StatefulUndoExecutor(userProtectedInv)
        val coordinator1 = InventoryUndoCoordinator()

        val result1 = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = executor1.currentInventory(),
            folderId = unpackedFolderId,
            destinationFolderId = clothingId,
            trashItemIds = listOf(landmark.id),
            executor = executor1,
            undoCoordinator = coordinator1,
        )

        assertEquals(0, result1.movedFolderCount)
        assertEquals(1, result1.trashedCount)
        assertEquals(1, result1.failedCount)
        assertTrue(result1.failureDetails.single().contains("Protected folder"))
        assertTrue(result1.recordedUndoCommand is InventoryUndoCommand.Trash)
        assertFalse(executor1.calls.any { it.startsWith("moveFolder:") })

        val descendantInv = base.copy(
            folders = base.folders + (childProtectedId to InventoryFolder(childProtectedId, unpackedFolderId, "Keepsake", -1, 1)),
            loaded = base.loaded + childProtectedId,
            userProtectedFolderIds = setOf(childProtectedId),
        )
        val executor2 = StatefulUndoExecutor(descendantInv)
        val coordinator2 = InventoryUndoCoordinator()

        val result2 = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = executor2.currentInventory(),
            folderId = unpackedFolderId,
            destinationFolderId = clothingId,
            trashItemIds = listOf(landmark.id),
            executor = executor2,
            undoCoordinator = coordinator2,
        )

        assertEquals(0, result2.movedFolderCount)
        assertEquals(1, result2.trashedCount)
        assertEquals(1, result2.failedCount)
        assertTrue(result2.failureDetails.single().contains("Keepsake"))
        assertTrue(result2.recordedUndoCommand is InventoryUndoCommand.Trash)
        assertFalse(executor2.calls.any { it.startsWith("moveFolder:") })
    }

    @Test
    fun bulkFailureDetailsAreRedactedAndOnlySuccessfulTrashIsUndoable() = runTest {
        val moved = item("Store LM", 3)
        val failed = item("Private note", 7)
        val inv = sampleInventory(unpackedItems = listOf(moved, failed))
        val executor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult {
                trashItem(moved.id)
                return BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    failedIds = setOf(failed.id),
                    succeededIds = setOf(moved.id),
                    errors = listOf("private-path-identifier"),
                )
            }
        }
        val coordinator = InventoryUndoCoordinator()
        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = inv,
            folderId = unpackedFolderId,
            destinationFolderId = null,
            trashItemIds = listOf(moved.id, failed.id),
            executor = executor,
            undoCoordinator = coordinator,
        )
        assertTrue(result.failureDetails.isEmpty())
        assertEquals(1, result.trashedCount)
        assertEquals(1, result.failedCount)
        val command = result.recordedUndoCommand as InventoryUndoCommand.Trash
        assertEquals(listOf(moved.id), command.entries.map { it.id })
        assertEquals(trashId, executor.currentInventory().findItem(moved.id)?.parentId)
        assertEquals(unpackedFolderId, executor.currentInventory().findItem(failed.id)?.parentId)
    }

    @Test
    fun executePostUnpackTriageBatchCatchesSingleItemTrashErrorAndStillMovesFolder() = runTest {
        val landmark = item("Store LM", 3, canCopy = true)
        val inv = sampleInventory(unpackedItems = listOf(landmark))
        val executor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashItem(itemId: UUID): Unit = throw IllegalStateException("Trash service unavailable")
        }
        val coordinator = InventoryUndoCoordinator()

        val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = executor.currentInventory(),
            folderId = unpackedFolderId,
            destinationFolderId = clothingId,
            trashItemIds = listOf(landmark.id),
            executor = executor,
            undoCoordinator = coordinator,
        )

        assertEquals(1, result.movedFolderCount)
        assertEquals(0, result.trashedCount)
        assertEquals(1, result.failedCount)
        assertEquals(emptyList<String>(), result.failureDetails)
        assertTrue(result.recordedUndoCommand is InventoryUndoCommand.Move)
    }

    @Test
    fun executeTryOnBatchesRejectUserProtectedAndDescendantProtectedFoldersAndCatchExceptions() = runTest {
        val protectedChildId = UUID.fromString("00000000-0000-4000-8000-000000000198")
        val base = sampleInventory()
        val protectedInv = base.copy(
            folders = base.folders + (protectedChildId to InventoryFolder(protectedChildId, secondDemoFolderId, "Vault", -1, 1)),
            loaded = base.loaded + protectedChildId,
            userProtectedFolderIds = setOf(unpackedFolderId, protectedChildId),
        )
        val executor = StatefulUndoExecutor(protectedInv)
        val coordinator = InventoryUndoCoordinator()

        val moveRejected = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = executor.currentInventory(),
            folderIds = listOf(unpackedFolderId, secondDemoFolderId),
            destinationFolderId = clothingId,
            executor = executor,
            undoCoordinator = coordinator,
        )
        assertEquals(0, moveRejected.movedFolderCount)
        assertEquals(2, moveRejected.failedCount)
        assertTrue(moveRejected.failureDetails.any { it.contains("Protected folder") })
        assertTrue(moveRejected.failureDetails.any { it.contains("Vault") })
        assertNull(moveRejected.recordedUndoCommand)
        assertTrue(executor.calls.isEmpty())

        val trashRejected = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = executor.currentInventory(),
            folderIds = listOf(unpackedFolderId, secondDemoFolderId),
            executor = executor,
            undoCoordinator = coordinator,
        )
        assertEquals(0, trashRejected.trashedCount)
        assertEquals(2, trashRejected.failedCount)
        assertTrue(trashRejected.failureDetails.any { it.contains("Protected folder") })
        assertTrue(trashRejected.failureDetails.any { it.contains("Vault") })
        assertNull(trashRejected.recordedUndoCommand)
        assertTrue(executor.calls.isEmpty())

        val throwingExecutor = object : StatefulUndoExecutor(base) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID): Unit = throw IllegalStateException("Move failed on server")

            override suspend fun trashFolder(folderId: UUID): Unit = throw IllegalStateException("Trash failed on server")
        }

        val moveFailed = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = throwingExecutor.currentInventory(),
            folderIds = listOf(unpackedFolderId),
            destinationFolderId = clothingId,
            executor = throwingExecutor,
            undoCoordinator = coordinator,
        )
        assertEquals(0, moveFailed.movedFolderCount)
        assertEquals(1, moveFailed.failedCount)
        assertEquals(emptyList<String>(), moveFailed.failureDetails)
        assertNull(moveFailed.recordedUndoCommand)

        val trashFailed = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = throwingExecutor.currentInventory(),
            folderIds = listOf(unpackedFolderId),
            executor = throwingExecutor,
            undoCoordinator = coordinator,
        )
        assertEquals(0, trashFailed.trashedCount)
        assertEquals(1, trashFailed.failedCount)
        assertEquals(emptyList<String>(), trashFailed.failureDetails)
        assertNull(trashFailed.recordedUndoCommand)
    }

    @Test
    fun executePostUnpackTriageBatchRethrowsCancellationException() = runTest {
        val inv = sampleInventory()
        val cancellingExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID): Unit = throw CancellationException("cancelled")
        }
        val coordinator = InventoryUndoCoordinator()

        var caughtCancellation = false
        try {
            val _ = PostUnpackTriageLogic.executePostUnpackTriageBatch(
                inv = cancellingExecutor.currentInventory(),
                folderId = unpackedFolderId,
                destinationFolderId = clothingId,
                trashItemIds = emptyList(),
                executor = cancellingExecutor,
                undoCoordinator = coordinator,
            )
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue("CancellationException must be rethrown", caughtCancellation)
    }

    @Test
    fun buildTriagePlanResolvesReturnedNoCopyBoxInObjectsByNewUuidAndIgnoresStalePreRezId() {
        val stalePreRezId = UUID.randomUUID()
        val returnedNoCopyBox = item(
            name = "Returned No-Copy Gacha Box",
            assetType = 6,
            parentId = objectsId,
            canCopy = false,
        )
        val base = sampleInventory(unpackedItems = listOf(item("Gacha Prize", 6, canCopy = false)))
        val inv = base.copy(items = base.items + (objectsId to listOf(returnedNoCopyBox)))

        val stalePlan = PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = unpackedFolderId,
            sourceBoxItemId = stalePreRezId,
        )
        assertNotNull(stalePlan)
        assertNull("Stale pre-rez UUID must not resolve a source box", stalePlan!!.sourceBox)
        assertFalse(stalePlan.defaultTrashSourceBox)

        val returnedPlan = PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = unpackedFolderId,
            sourceBoxItemId = returnedNoCopyBox.id,
        )
        assertNotNull(returnedPlan)
        assertEquals(returnedNoCopyBox.id, returnedPlan!!.sourceBox?.id)
        assertTrue("Returned no-copy box must be flagged as no-copy", returnedPlan.sourceBoxIsNoCopy)
        assertFalse("Returned no-copy box must remain unchecked by default", returnedPlan.defaultTrashSourceBox)
    }

    @Test
    fun executeTryOnFolderMoveBatchReturnsScopeChangedAndRecordsNothingAfterClear() = runTest {
        // Single-folder move with clear() mid-execution
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val switching = object : InventoryUndoExecutor by executor {
                override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                    executor.moveFolder(folderId, destinationFolderId)
                    coordinator.clear()
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId),
                destinationFolderId = clothingId,
                executor = switching,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertFalse(result.hasChanges)
            assertNull(result.recordedUndoCommand)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
        }

        // Bulk move with clear() and new-session command mid-execution
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val newSessionCommand = InventoryUndoCommand.Rename(UUID.randomUUID(), false, "Before", "After")
            val switching = object : InventoryUndoExecutor by executor {
                override suspend fun moveBulk(
                    folderIds: List<UUID>,
                    itemIds: List<UUID>,
                    destinationFolderId: UUID,
                ): BulkInventoryResult {
                    val bulkResult = executor.moveBulk(folderIds, itemIds, destinationFolderId)
                    coordinator.clear()
                    coordinator.record(newSessionCommand)
                    return bulkResult
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId, secondDemoFolderId),
                destinationFolderId = clothingId,
                executor = switching,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertFalse(result.hasChanges)
            assertNull(result.recordedUndoCommand)
            assertEquals(listOf(newSessionCommand), coordinator.state.value.undoStack)
        }

        // Single-folder move that fails after scope change returns scopeChanged = true
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val failingAfterClear = object : InventoryUndoExecutor by executor {
                override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                    coordinator.clear()
                    throw IOException("Disconnected during move")
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId),
                destinationFolderId = clothingId,
                executor = failingAfterClear,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertEquals(0, result.failedCount)
            assertNull(result.recordedUndoCommand)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
        }
    }

    @Test
    fun executeTryOnFolderTrashBatchReturnsScopeChangedAndRecordsNothingAfterClear() = runTest {
        // Single-folder trash with clear() mid-execution
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val switching = object : InventoryUndoExecutor by executor {
                override suspend fun trashFolder(folderId: UUID) {
                    executor.trashFolder(folderId)
                    coordinator.clear()
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId),
                executor = switching,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertFalse(result.hasChanges)
            assertNull(result.recordedUndoCommand)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
        }

        // Bulk trash with clear() and new-session command mid-execution
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val newSessionCommand = InventoryUndoCommand.Rename(UUID.randomUUID(), false, "Before", "After")
            val switching = object : InventoryUndoExecutor by executor {
                override suspend fun trashBulk(
                    folderIds: List<UUID>,
                    itemIds: List<UUID>,
                ): BulkInventoryResult {
                    val bulkResult = executor.trashBulk(folderIds, itemIds)
                    coordinator.clear()
                    coordinator.record(newSessionCommand)
                    return bulkResult
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId, secondDemoFolderId),
                executor = switching,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertFalse(result.hasChanges)
            assertNull(result.recordedUndoCommand)
            assertEquals(listOf(newSessionCommand), coordinator.state.value.undoStack)
        }

        // Single-folder trash that fails after scope change returns scopeChanged = true
        run {
            val inv = sampleInventory()
            val executor = StatefulUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            val failingAfterClear = object : InventoryUndoExecutor by executor {
                override suspend fun trashFolder(folderId: UUID) {
                    coordinator.clear()
                    throw IOException("Disconnected during trash")
                }
            }

            val result = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
                inv = inv,
                folderIds = listOf(unpackedFolderId),
                executor = failingAfterClear,
                undoCoordinator = coordinator,
            )

            assertTrue(result.scopeChanged)
            assertEquals(0, result.failedCount)
            assertNull(result.recordedUndoCommand)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
        }
    }

    @Test
    fun executePostUnpackTriageBatchBulkTrashFiltersUndoBySucceededIds() = runTest {
        val skipped = item("Skipped LM", 3)
        val failed = item("Locked Note", 7)
        val trashed = item("Old Script", 10)
        val inv = sampleInventory(unpackedItems = listOf(skipped, failed, trashed))

        val partialExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult {
                trashItem(trashed.id)
                return BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    failedIds = setOf(failed.id),
                    succeededIds = setOf(trashed.id),
                )
            }
        }
        val partialCoordinator = InventoryUndoCoordinator()
        val partialResult = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = inv,
            folderId = unpackedFolderId,
            destinationFolderId = null,
            trashItemIds = listOf(skipped.id, failed.id, trashed.id),
            executor = partialExecutor,
            undoCoordinator = partialCoordinator,
        )
        assertEquals(1, partialResult.trashedCount)
        assertEquals(1, partialResult.failedCount)
        val partialTrashUndo = partialResult.recordedUndoCommand as InventoryUndoCommand.Trash
        assertEquals(listOf(trashed.id), partialTrashUndo.entries.map { it.id })

        val zeroSuccessExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult = BulkInventoryResult(
                succeeded = 0,
                failed = 0,
                failedIds = emptySet(),
                succeededIds = emptySet(),
            )
        }
        val zeroSuccessCoordinator = InventoryUndoCoordinator()
        val zeroSuccessResult = PostUnpackTriageLogic.executePostUnpackTriageBatch(
            inv = inv,
            folderId = unpackedFolderId,
            destinationFolderId = null,
            trashItemIds = listOf(skipped.id, trashed.id),
            executor = zeroSuccessExecutor,
            undoCoordinator = zeroSuccessCoordinator,
        )
        assertEquals(0, zeroSuccessResult.trashedCount)
        assertEquals(0, zeroSuccessResult.failedCount)
        assertNull(zeroSuccessResult.recordedUndoCommand)
        assertNull(zeroSuccessCoordinator.state.value.peekUndo)
    }

    @Test
    fun executeTryOnFolderMoveBatchFiltersUndoBySucceededIdsAcrossPrunedDescendantsAndZeroSuccess() = runTest {
        val nestedChildId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val base = sampleInventory()
        val inv = base.copy(
            folders = base.folders + (nestedChildId to InventoryFolder(nestedChildId, unpackedFolderId, "Nested Demo", -1, 1)),
            loaded = base.loaded + nestedChildId,
        )

        val prunedPartialExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult {
                moveFolder(secondDemoFolderId, destinationFolderId)
                // nestedChildId was pruned under failing parent unpackedFolderId, so it is absent from both failedIds and succeededIds.
                return BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    failedIds = setOf(unpackedFolderId),
                    succeededIds = setOf(secondDemoFolderId),
                )
            }
        }
        val partialCoordinator = InventoryUndoCoordinator()
        val partialResult = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = inv,
            folderIds = listOf(nestedChildId, unpackedFolderId, secondDemoFolderId),
            destinationFolderId = clothingId,
            executor = prunedPartialExecutor,
            undoCoordinator = partialCoordinator,
        )
        assertEquals(1, partialResult.movedFolderCount)
        assertEquals(1, partialResult.failedCount)
        val moveUndo = partialResult.recordedUndoCommand as InventoryUndoCommand.Move
        assertEquals(listOf(secondDemoFolderId), moveUndo.entries.map { it.id })

        val zeroSuccessExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult = BulkInventoryResult(
                succeeded = 0,
                failed = 0,
                failedIds = emptySet(),
                succeededIds = emptySet(),
            )
        }
        val zeroSuccessCoordinator = InventoryUndoCoordinator()
        val zeroSuccessResult = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = inv,
            folderIds = listOf(unpackedFolderId, secondDemoFolderId),
            destinationFolderId = clothingId,
            executor = zeroSuccessExecutor,
            undoCoordinator = zeroSuccessCoordinator,
        )
        assertEquals(0, zeroSuccessResult.movedFolderCount)
        assertEquals(0, zeroSuccessResult.failedCount)
        assertNull(zeroSuccessResult.recordedUndoCommand)
        assertNull(zeroSuccessCoordinator.state.value.peekUndo)
    }

    @Test
    fun executeTryOnFolderTrashBatchFiltersUndoBySucceededIdsAcrossPrunedDescendantsAndZeroSuccess() = runTest {
        val nestedChildId = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val base = sampleInventory()
        val inv = base.copy(
            folders = base.folders + (nestedChildId to InventoryFolder(nestedChildId, unpackedFolderId, "Nested Demo", -1, 1)),
            loaded = base.loaded + nestedChildId,
        )

        val prunedPartialExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult {
                trashFolder(secondDemoFolderId)
                // nestedChildId was pruned under failing parent unpackedFolderId, so it is absent from both failedIds and succeededIds.
                return BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    failedIds = setOf(unpackedFolderId),
                    succeededIds = setOf(secondDemoFolderId),
                )
            }
        }
        val partialCoordinator = InventoryUndoCoordinator()
        val partialResult = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = inv,
            folderIds = listOf(nestedChildId, unpackedFolderId, secondDemoFolderId),
            executor = prunedPartialExecutor,
            undoCoordinator = partialCoordinator,
        )
        assertEquals(1, partialResult.trashedCount)
        assertEquals(1, partialResult.failedCount)
        val trashUndo = partialResult.recordedUndoCommand as InventoryUndoCommand.Trash
        assertEquals(listOf(secondDemoFolderId), trashUndo.entries.map { it.id })

        val zeroSuccessExecutor = object : StatefulUndoExecutor(inv) {
            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult = BulkInventoryResult(
                succeeded = 0,
                failed = 0,
                failedIds = emptySet(),
                succeededIds = emptySet(),
            )
        }
        val zeroSuccessCoordinator = InventoryUndoCoordinator()
        val zeroSuccessResult = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = inv,
            folderIds = listOf(unpackedFolderId, secondDemoFolderId),
            executor = zeroSuccessExecutor,
            undoCoordinator = zeroSuccessCoordinator,
        )
        assertEquals(0, zeroSuccessResult.trashedCount)
        assertEquals(0, zeroSuccessResult.failedCount)
        assertNull(zeroSuccessResult.recordedUndoCommand)
        assertNull(zeroSuccessCoordinator.state.value.peekUndo)
    }

    @Test
    fun folderMutabilityAndInvalidDestinationErrorsUseLocalizedStringsWhenContextProvided() = runTest {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val deConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val deContext = baseContext.createConfigurationContext(deConfig)

        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000200")
        val libraryNamedId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val libraryBlankId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val cofChildId = UUID.fromString("00000000-0000-4000-8000-000000000203")
        val protectedParentId = UUID.fromString("00000000-0000-4000-8000-000000000204")
        val childOfProtectedId = UUID.fromString("00000000-0000-4000-8000-000000000205")
        val descendantProtectedId = UUID.fromString("00000000-0000-4000-8000-000000000206")
        val childOfUnpackedId = UUID.fromString("00000000-0000-4000-8000-000000000207")

        val base = sampleInventory()
        val inv = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + mapOf(
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                libraryNamedId to InventoryFolder(libraryNamedId, libraryRootId, "Starter Outfits", -1, 1),
                libraryBlankId to InventoryFolder(libraryBlankId, libraryRootId, "   ", -1, 1),
                cofChildId to InventoryFolder(cofChildId, cofId, "Active Links", -1, 1),
                protectedParentId to InventoryFolder(protectedParentId, receivedId, "Wardrobe Vault", -1, 1),
                childOfProtectedId to InventoryFolder(childOfProtectedId, protectedParentId, "Inner Outfit", -1, 1),
                descendantProtectedId to InventoryFolder(descendantProtectedId, secondDemoFolderId, "Keepsake", -1, 1),
                childOfUnpackedId to InventoryFolder(childOfUnpackedId, unpackedFolderId, "Nested Box", -1, 1),
            ),
            loaded = base.loaded + setOf(
                libraryRootId,
                libraryNamedId,
                libraryBlankId,
                cofChildId,
                protectedParentId,
                childOfProtectedId,
                descendantProtectedId,
                childOfUnpackedId,
            ),
            userProtectedFolderIds = setOf(protectedParentId, descendantProtectedId),
        )
        val executor = StatefulUndoExecutor(inv)
        val coordinator = InventoryUndoCoordinator()

        suspend fun moveSingle(folderId: UUID, destId: UUID = clothingId): String {
            val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
                inv = inv,
                folderId = folderId,
                destinationFolderId = destId,
                trashItemIds = emptyList(),
                executor = executor,
                undoCoordinator = coordinator,
                context = deContext,
            )
            assertEquals(1, result.failedCount)
            assertEquals(0, result.movedFolderCount)
            return result.failureDetails.single()
        }

        val libraryNamedError = moveSingle(libraryNamedId)
        assertEquals(
            deContext.getString(UiComponentsR.string.core_notice_library_folder_read_only_named, "Starter Outfits"),
            libraryNamedError,
        )
        assertFalse(libraryNamedError.startsWith("Library folder"))

        val libraryBlankError = moveSingle(libraryBlankId)
        assertEquals(
            deContext.getString(UiComponentsR.string.core_notice_library_folder_read_only),
            libraryBlankError,
        )
        assertFalse(libraryBlankError.startsWith("Library folders"))

        val systemFolderError = moveSingle(objectsId)
        assertEquals(
            deContext.getString(UiComponentsR.string.core_notice_system_folder_protected, "Objects"),
            systemFolderError,
        )
        assertFalse(systemFolderError.startsWith("System folder"))

        val cofError = moveSingle(cofChildId)
        assertEquals(
            deContext.getString(UiComponentsR.string.core_notice_cof_folders_protected),
            cofError,
        )
        assertFalse(cofError.startsWith("Folders inside Current Outfit"))

        val userProtectedError = moveSingle(protectedParentId)
        assertEquals(
            deContext.getString(UiComponentsR.string.core_notice_user_folder_protected, "Wardrobe Vault"),
            userProtectedError,
        )
        assertFalse(userProtectedError.startsWith("Protected folder"))

        val protectedAncestorError = moveSingle(childOfProtectedId)
        assertEquals(
            deContext.getString(
                UiComponentsR.string.core_notice_folder_inside_protected_ancestor,
                "Inner Outfit",
                "Wardrobe Vault",
            ),
            protectedAncestorError,
        )
        assertFalse(protectedAncestorError.startsWith("Folder \"Inner Outfit\""))

        val protectedDescendantError = moveSingle(secondDemoFolderId)
        assertEquals(
            deContext.getString(
                UiComponentsR.string.core_notice_ancestor_contains_protected_folder,
                "Neon Boots Demo",
                "Keepsake",
            ),
            protectedDescendantError,
        )
        assertFalse(protectedDescendantError.startsWith("Folder \"Neon Boots Demo\""))

        val expectedInvalidDestination = deContext.getString(
            UiComponentsR.string.post_unpack_triage_error_invalid_destination,
            "Cyber Jacket Box",
        )
        assertFalse(expectedInvalidDestination.startsWith("Cannot move folder"))

        val triageInvalidDestError = moveSingle(unpackedFolderId, destId = childOfUnpackedId)
        assertEquals(expectedInvalidDestination, triageInvalidDestError)

        val tryOnMoveResult = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
            inv = inv,
            folderIds = listOf(unpackedFolderId, protectedParentId),
            destinationFolderId = childOfUnpackedId,
            executor = executor,
            undoCoordinator = coordinator,
            context = deContext,
        )
        assertEquals(0, tryOnMoveResult.movedFolderCount)
        assertEquals(2, tryOnMoveResult.failedCount)
        assertEquals(
            listOf(expectedInvalidDestination, userProtectedError),
            tryOnMoveResult.failureDetails,
        )

        val tryOnTrashResult = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
            inv = inv,
            folderIds = listOf(libraryNamedId, secondDemoFolderId),
            executor = executor,
            undoCoordinator = coordinator,
            context = deContext,
        )
        assertEquals(0, tryOnTrashResult.trashedCount)
        assertEquals(2, tryOnTrashResult.failedCount)
        assertEquals(
            listOf(libraryNamedError, protectedDescendantError),
            tryOnTrashResult.failureDetails,
        )
        assertTrue(executor.calls.isEmpty())
    }
}
