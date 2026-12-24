package app.linkpoint.viewer.ui

import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

class InventoryUndoCoordinatorTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val libraryFolderId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val folderA = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val folderB = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val subFolderId = UUID.fromString("00000000-0000-4000-8000-000000000030")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val trashSubFolderId = UUID.fromString("00000000-0000-4000-8000-000000000015")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val item1Id = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val item2Id = UUID.fromString("10000000-0000-4000-8000-000000000002")

    private class FakeInventoryUndoExecutor(
        var inv: InventoryState,
    ) : InventoryUndoExecutor {
        val calls = mutableListOf<String>()
        var failNextWith: Throwable? = null

        private fun checkFail() {
            failNextWith?.let { err ->
                failNextWith = null
                throw err
            }
        }

        override fun currentInventory(): InventoryState = inv

        override suspend fun renameFolder(folderId: UUID, newName: String) {
            checkFail()
            calls += "renameFolder:$folderId:$newName"
        }

        override suspend fun renameItem(itemId: UUID, newName: String) {
            checkFail()
            calls += "renameItem:$itemId:$newName"
        }

        override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
            checkFail()
            calls += "moveFolder:$folderId:$destinationFolderId"
        }

        override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
            checkFail()
            calls += "moveItem:$itemId:$destinationFolderId"
        }

        override suspend fun moveBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
            destinationFolderId: UUID,
        ): BulkInventoryResult {
            checkFail()
            calls += "moveBulk:${folderIds.size}:${itemIds.size}:$destinationFolderId"
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }

        override suspend fun trashFolder(folderId: UUID) {
            checkFail()
            calls += "trashFolder:$folderId"
        }

        override suspend fun trashItem(itemId: UUID) {
            checkFail()
            calls += "trashItem:$itemId"
        }

        override suspend fun trashBulk(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult {
            checkFail()
            calls += "trashBulk:${folderIds.size}:${itemIds.size}"
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }

        override suspend fun restoreFolderFromTrash(folderId: UUID): UUID {
            checkFail()
            calls += "restoreFolderFromTrash:$folderId"
            return rootId
        }

        override suspend fun restoreFromTrash(itemId: UUID): UUID {
            checkFail()
            calls += "restoreFromTrash:$itemId"
            return rootId
        }

        override suspend fun restoreBulkFromTrash(
            folderIds: List<UUID>,
            itemIds: List<UUID>,
        ): BulkInventoryResult {
            checkFail()
            calls += "restoreBulkFromTrash:${folderIds.size}:${itemIds.size}"
            return BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
        }

        private val rootId: UUID
            get() = inv.rootId ?: UUID(0, 0)
    }

    private fun sampleInventory(
        includeFolderA: Boolean = true,
        includeItem1: Boolean = true,
        includeItem2: Boolean = true,
        includeSubFolder: Boolean = true,
        item1Parent: UUID = folderA,
        item2Parent: UUID = folderA,
        subFolderParent: UUID = folderA,
    ): InventoryState {
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            libraryFolderId to InventoryFolder(libraryFolderId, libraryRootId, "Library Clothing", -1, 1),
            folderB to InventoryFolder(folderB, rootId, "Folder B", -1, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            trashSubFolderId to InventoryFolder(trashSubFolderId, trashId, "Trashed Subfolder", -1, 1),
            currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        )
        if (includeFolderA) {
            folders[folderA] = InventoryFolder(folderA, rootId, "Folder A", -1, 1)
        }
        if (includeSubFolder) {
            folders[subFolderId] = InventoryFolder(subFolderId, subFolderParent, "SubFolder", -1, 1)
        }
        val itemsByFolder = linkedMapOf<UUID, MutableList<InventoryItem>>()
        if (includeItem1) {
            itemsByFolder.getOrPut(item1Parent) { mutableListOf() }.add(
                InventoryItem(item1Id, item1Parent, "Jacket", 5, 5, "", null),
            )
        }
        if (includeItem2) {
            itemsByFolder.getOrPut(item2Parent) { mutableListOf() }.add(
                InventoryItem(item2Id, item2Parent, "Boots", 5, 5, "", null),
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = itemsByFolder,
            loaded = folders.keys.toSet(),
            libraryRootId = libraryRootId,
        )
    }

    @Test
    fun boundedStackEvictsOldestCommandsAtCapacity20() {
        val coordinator = InventoryUndoCoordinator()
        assertEquals(20, coordinator.maxCapacity)
        for (i in 1..25) {
            coordinator.record(
                InventoryUndoCommand.Rename(
                    targetId = item1Id,
                    isFolder = false,
                    previousName = "Name ${i - 1}",
                    newName = "Name $i",
                ),
            )
        }
        val state = coordinator.state.value
        assertEquals(20, state.undoStack.size)
        val first = state.undoStack.first() as InventoryUndoCommand.Rename
        val last = state.undoStack.last() as InventoryUndoCommand.Rename
        assertEquals("Name 6", first.newName)
        assertEquals("Name 25", last.newName)
    }

    @Test
    fun renameUndoAndRedoExecuteInverseCommandsAndNewMutationClearsRedo() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Rename(
                targetId = item1Id,
                isFolder = false,
                previousName = "Old Jacket",
                newName = "New Jacket",
            ),
        )

        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item1Id:Old Jacket"), executor.calls)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        val redoOutcome = coordinator.redo(executor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Applied)
        assertEquals("renameItem:$item1Id:New Jacket", executor.calls.last())
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)

        // Undo again, then record a new command -> redo stack is cleared
        val _ = coordinator.undo(executor)
        assertTrue(coordinator.state.value.canRedo)
        coordinator.record(
            InventoryUndoCommand.Rename(
                targetId = subFolderId,
                isFolder = true,
                previousName = "SubFolder",
                newName = "Renamed SubFolder",
            ),
        )
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun singleAndBulkMoveUndoAndRedoExecuteExpectedSessionApis() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderB, item2Parent = folderB, subFolderParent = folderB),
        )
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                ),
                destinationFolderId = folderB,
                destinationName = "Folder B",
            ),
        )

        val undo = coordinator.undo(executor)
        assertTrue(undo is InventoryUndoOutcome.Applied)
        assertEquals(listOf("moveBulk:1:1:$folderA"), executor.calls)

        val redo = coordinator.redo(executor)
        assertTrue(redo is InventoryUndoOutcome.Applied)
        assertEquals("moveBulk:1:1:$folderB", executor.calls.last())
    }

    @Test
    fun trashUndoRestoresToPreviousParentWhenPresentAndFallsBackToRestoreWhenMissing() = runTest {
        // Case 1: previous parent still exists -> moves back to previousParentId
        val executor1 = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, subFolderParent = trashId),
        )
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                ),
            ),
        )
        val undo1 = coordinator.undo(executor1)
        assertTrue(undo1 is InventoryUndoOutcome.Applied)
        assertEquals(listOf("moveBulk:1:1:$folderA"), executor1.calls)

        val redo1 = coordinator.redo(executor1)
        assertTrue(redo1 is InventoryUndoOutcome.Applied)
        assertEquals("trashBulk:1:1", executor1.calls.last())

        // Case 2: previous parent was deleted -> falls back to restoreBulkFromTrash
        val executor2 = FakeInventoryUndoExecutor(
            sampleInventory(includeFolderA = false, item1Parent = trashId, subFolderParent = trashId),
        )
        val undo2 = coordinator.undo(executor2)
        assertTrue(undo2 is InventoryUndoOutcome.Applied)
        assertEquals(listOf("restoreBulkFromTrash:1:1"), executor2.calls)
    }

    @Test
    fun missingTargetReturnsStaleTargetAndPruneStaleClearsPurgedCommands() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory(includeItem1 = false))
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Rename(
                targetId = item1Id,
                isFolder = false,
                previousName = "Jacket",
                newName = "Jacket 2",
            ),
        )

        val outcome = coordinator.undo(executor)
        assertTrue(outcome is InventoryUndoOutcome.StaleTarget)
        assertTrue(executor.calls.isEmpty())
        assertFalse(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)

        // Verify pruneStale drops commands whose targets were purged (e.g. Empty Trash)
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA)),
            ),
        )
        assertTrue(coordinator.state.value.canUndo)
        coordinator.pruneStale(sampleInventory(includeItem1 = false))
        assertFalse(coordinator.state.value.canUndo)
    }

    @Test
    fun failedExecutionPreservesStackAndCancellationIsRethrown() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Rename(item1Id, false, "Jacket", "Jacket v2"),
        )

        executor.failNextWith = IOException("Network timeout")
        val failed = coordinator.undo(executor)
        assertTrue(failed is InventoryUndoOutcome.Failed)
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)

        executor.failNextWith = CancellationException("cancelled")
        var caughtCancellation = false
        try {
            val _ = coordinator.undo(executor)
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)

        coordinator.clear()
        assertFalse(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun moveUndoRejectsTrashTrashSubfolderLibraryAndCurrentOutfitDestinations() = runTest {
        val disallowedDestinations = listOf(
            trashId,
            trashSubFolderId,
            libraryRootId,
            libraryFolderId,
            currentOutfitId,
        )
        for (destId in disallowedDestinations) {
            val inv = sampleInventory(item1Parent = folderB, subFolderParent = folderB)
            assertFalse(
                "Expected destination $destId to be rejected by InventoryState.isValidDestinationFolder",
                inv.isValidDestinationFolder(destinationFolderId = destId, allowTrash = false),
            )
            val executor = FakeInventoryUndoExecutor(inv)
            val coordinator = InventoryUndoCoordinator()
            coordinator.record(
                InventoryUndoCommand.Move(
                    entries = listOf(
                        InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", destId),
                        InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", destId),
                    ),
                    destinationFolderId = folderB,
                    destinationName = "Folder B",
                ),
            )

            val outcome = coordinator.undo(executor)
            assertTrue(
                "Expected StaleTarget for disallowed previousParentId=$destId, got $outcome",
                outcome is InventoryUndoOutcome.StaleTarget,
            )
            assertTrue(executor.calls.isEmpty())
            assertFalse(coordinator.state.value.canUndo)
            assertFalse(coordinator.state.value.canRedo)
        }
    }

    @Test
    fun moveRedoRejectsDisallowedDestinationAndPopsCommand() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory(item1Parent = folderB))
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA)),
                destinationFolderId = trashSubFolderId,
                destinationName = "Trashed Subfolder",
            ),
        )

        val undo = coordinator.undo(executor)
        assertTrue(undo is InventoryUndoOutcome.Applied)
        assertTrue(coordinator.state.value.canRedo)
        executor.calls.clear()

        val redo = coordinator.redo(executor)
        assertTrue(redo is InventoryUndoOutcome.StaleTarget)
        assertTrue(executor.calls.isEmpty())
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun trashUndoAfterManualRestoreReturnsStaleTargetAndLeavesRestoredTargetsUntouched() = runTest {
        // Both item and folder were manually restored out of Trash into folderB.
        val restoredInv = sampleInventory(item1Parent = folderB, subFolderParent = folderB)
        val executor = FakeInventoryUndoExecutor(restoredInv)
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", folderA),
                ),
            ),
        )

        val outcome = coordinator.undo(executor)
        assertTrue(outcome is InventoryUndoOutcome.StaleTarget)
        assertTrue(executor.calls.isEmpty())
        assertFalse(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)

        // Bulk Trash where item1 was manually restored to folderB, while item2 remains in Trash subfolder.
        val partialInv = sampleInventory(item1Parent = folderB, item2Parent = trashSubFolderId)
        val partialExecutor = FakeInventoryUndoExecutor(partialInv)
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", folderA),
                ),
            ),
        )

        val partialOutcome = coordinator.undo(partialExecutor)
        assertTrue(partialOutcome is InventoryUndoOutcome.Applied)
        val applied = partialOutcome as InventoryUndoOutcome.Applied
        assertEquals(1, applied.appliedCount)
        assertEquals(1, applied.skippedMissingCount)
        assertEquals(listOf("moveItem:$item2Id:$folderA"), partialExecutor.calls)
    }

    @Test
    fun pruneStaleDropsRestoredTrashCommandsOnUndoStackButKeepsRedoStack() = runTest {
        val coordinator = InventoryUndoCoordinator()
        val trashedInv = sampleInventory(item1Parent = trashId)
        val restoredInv = sampleInventory(item1Parent = folderB)

        // Trash command on undoStack stays while item is in Trash, then is pruned after manual restore.
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA)),
            ),
        )
        coordinator.pruneStale(trashedInv)
        assertTrue(coordinator.state.value.canUndo)
        coordinator.pruneStale(restoredInv)
        assertFalse(coordinator.state.value.canUndo)

        // Undone Trash command on redoStack targets an item currently outside Trash and must remain live.
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA)),
            ),
        )
        val executor = FakeInventoryUndoExecutor(trashedInv)
        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertTrue(coordinator.state.value.canRedo)

        coordinator.pruneStale(restoredInv)
        assertTrue(coordinator.state.value.canRedo)
    }

    @Test
    fun illegalArgumentExceptionPopsFailingCommandOnUndoAndRedoSoLaterCommandsProceed() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Rename(item1Id, false, "Jacket", "Jacket v2"),
        )
        coordinator.record(
            InventoryUndoCommand.Rename(item2Id, false, "Boots", "Boots v2"),
        )

        // Undo top command fails with IllegalArgumentException -> popped, allowing earlier command to undo.
        executor.failNextWith = IllegalArgumentException("Invalid destination")
        val failedUndo = coordinator.undo(executor)
        assertTrue(failedUndo is InventoryUndoOutcome.Failed)
        assertEquals(1, coordinator.state.value.undoStack.size)
        assertFalse(coordinator.state.value.canRedo)

        val nextUndo = coordinator.undo(executor)
        assertTrue(nextUndo is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item1Id:Jacket"), executor.calls)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        // Redo fails with IllegalArgumentException -> popped from redoStack.
        executor.failNextWith = IllegalArgumentException("Invalid redo state")
        val failedRedo = coordinator.redo(executor)
        assertTrue(failedRedo is InventoryUndoOutcome.Failed)
        assertFalse(coordinator.state.value.canRedo)
    }
}
