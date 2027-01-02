package app.linkpoint.viewer.ui

import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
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
        var nextMoveBulkResult: ((List<UUID>, List<UUID>, UUID) -> BulkInventoryResult)? = null
        var nextTrashBulkResult: ((List<UUID>, List<UUID>) -> BulkInventoryResult)? = null
        var nextRestoreBulkResult: ((List<UUID>, List<UUID>) -> BulkInventoryResult)? = null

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
            return nextMoveBulkResult?.invoke(folderIds, itemIds, destinationFolderId)
                ?: BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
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
            return nextTrashBulkResult?.invoke(folderIds, itemIds)
                ?: BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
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
            return nextRestoreBulkResult?.invoke(folderIds, itemIds)
                ?: BulkInventoryResult(succeeded = folderIds.size + itemIds.size, failed = 0)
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
    fun equalCommandAtCapacityRetainsMostRecentIdentityForContextualUndo() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator(maxCapacity = 1)
        val original = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
        val replacement = original.copy()
        coordinator.record(original)
        coordinator.record(replacement)

        assertEquals(listOf(replacement), coordinator.state.value.undoStack)
        assertTrue(coordinator.state.value.peekUndo === replacement)
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(executor, original))
        assertTrue(executor.calls.isEmpty())
        assertTrue(coordinator.undo(executor, replacement) is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item1Id:Old Jacket"), executor.calls)
        assertFalse(coordinator.state.value.canUndo)
    }

    @Test
    fun scopedRecordingAtCapacityRetainsMostRecentEqualCommandIdentity() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator(maxCapacity = 1)
        val original = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
        val replacement = original.copy()
        coordinator.record(original)
        assertTrue(coordinator.recordIfCurrent(replacement, coordinator.state.value.scopeGeneration))

        assertTrue(coordinator.state.value.peekUndo === replacement)
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(executor, original))
        assertTrue(executor.calls.isEmpty())
        assertTrue(coordinator.undo(executor, replacement) is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item1Id:Old Jacket"), executor.calls)
    }

    @Test
    fun contextualUndoDoesNotReverseNewerOrEqualButUnrelatedCommand() = runTest {
        val executor = FakeInventoryUndoExecutor(sampleInventory())
        val coordinator = InventoryUndoCoordinator()
        val handoff = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
        val unrelated = InventoryUndoCommand.Rename(item2Id, false, "Old Boots", "New Boots")
        coordinator.record(handoff)
        coordinator.record(unrelated)

        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(executor, handoff))
        assertTrue(executor.calls.isEmpty())
        assertEquals(listOf(handoff, unrelated), coordinator.state.value.undoStack)
        assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item2Id:Old Boots"), executor.calls)

        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(executor, handoff.copy()))
        assertEquals(1, executor.calls.size)
        assertTrue(coordinator.undo(executor, handoff) is InventoryUndoOutcome.Applied)
        assertEquals("renameItem:$item1Id:Old Jacket", executor.calls.last())

        coordinator.clear()
        coordinator.record(handoff.copy())
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(executor, handoff))
        assertEquals(2, executor.calls.size)
    }

    @Test
    fun suspendedContextualUndoDoesNotPolluteNewAccountOrDiscardNewerMutation() = runTest {
        for (clearScope in listOf(true, false)) {
            val executor = FakeInventoryUndoExecutor(sampleInventory())
            val coordinator = InventoryUndoCoordinator()
            val handoff = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun renameItem(itemId: UUID, newName: String) {
                    val _ = entered.complete(Unit)
                    resume.await()
                    executor.renameItem(itemId, newName)
                }
            }
            coordinator.record(handoff)
            val result = async { coordinator.undo(gated, handoff) }
            entered.await()
            if (clearScope) {
                coordinator.clear()
            }
            val later = handoff.copy()
            coordinator.record(later)
            val _ = resume.complete(Unit)

            assertTrue(result.await() is InventoryUndoOutcome.Applied)
            assertEquals(listOf("renameItem:$item1Id:Old Jacket"), executor.calls)
            assertEquals(1, coordinator.state.value.undoStack.size)
            assertTrue(coordinator.state.value.peekUndo === later)
            assertFalse(coordinator.state.value.canRedo)
        }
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
    fun allFailedBulkRedoTrashReturnsFailedAndPreservesRedoStack() = runTest {
        val executor = FakeInventoryUndoExecutor(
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

        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        executor.nextTrashBulkResult = { _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf(
                    "Cannot move worn item to Trash.",
                    "Cannot move worn item to Trash.",
                ),
            )
        }

        val redoOutcome = coordinator.redo(executor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Failed)
        val failed = redoOutcome as InventoryUndoOutcome.Failed
        assertTrue(failed.isRedo)
        assertEquals(2, failed.failedCount)
        assertEquals(listOf("Cannot move worn item to Trash."), failed.failureDetails)
        assertEquals("Cannot move worn item to Trash.", failed.cause.message)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)
    }

    @Test
    fun allFailedBulkMoveUndoAndRedoPreserveStacksAndSurfaceErrors() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderB, subFolderParent = folderB),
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

        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf("Simulator timed out", "  ", "Simulator timed out"),
            )
        }
        val undoFailed = coordinator.undo(executor)
        assertTrue(undoFailed is InventoryUndoOutcome.Failed)
        val failedUndo = undoFailed as InventoryUndoOutcome.Failed
        assertFalse(failedUndo.isRedo)
        assertEquals(2, failedUndo.failedCount)
        assertEquals(listOf("Simulator timed out"), failedUndo.failureDetails)
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)

        // Allow undo to succeed, then fail redo
        executor.nextMoveBulkResult = null
        assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
        assertTrue(coordinator.state.value.canRedo)

        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf("AISv3 HTTP 503"),
            )
        }
        val redoFailed = coordinator.redo(executor)
        assertTrue(redoFailed is InventoryUndoOutcome.Failed)
        val failedRedo = redoFailed as InventoryUndoOutcome.Failed
        assertTrue(failedRedo.isRedo)
        assertEquals(2, failedRedo.failedCount)
        assertEquals(listOf("AISv3 HTTP 503"), failedRedo.failureDetails)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)
    }

    @Test
    fun allFailedBulkTrashUndoDirectAndFallbackPreserveUndoStack() = runTest {
        // Direct restore (previous parent exists -> moveBulk)
        val directExecutor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, subFolderParent = trashId),
        )
        directExecutor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf("Move failed: connection reset"),
            )
        }
        val directCoordinator = InventoryUndoCoordinator()
        directCoordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                ),
            ),
        )
        val directOutcome = directCoordinator.undo(directExecutor)
        assertTrue(directOutcome is InventoryUndoOutcome.Failed)
        assertEquals(
            listOf("Move failed: connection reset"),
            (directOutcome as InventoryUndoOutcome.Failed).failureDetails,
        )
        assertTrue(directCoordinator.state.value.canUndo)
        assertFalse(directCoordinator.state.value.canRedo)

        // Fallback restore (previous parent missing -> restoreBulkFromTrash)
        val fallbackExecutor = FakeInventoryUndoExecutor(
            sampleInventory(includeFolderA = false, item1Parent = trashId, subFolderParent = trashId),
        )
        fallbackExecutor.nextRestoreBulkResult = { _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf("Restore timed out"),
            )
        }
        val fallbackCoordinator = InventoryUndoCoordinator()
        fallbackCoordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                ),
            ),
        )
        val fallbackOutcome = fallbackCoordinator.undo(fallbackExecutor)
        assertTrue(fallbackOutcome is InventoryUndoOutcome.Failed)
        assertEquals(
            listOf("Restore timed out"),
            (fallbackOutcome as InventoryUndoOutcome.Failed).failureDetails,
        )
        assertTrue(fallbackCoordinator.state.value.canUndo)
        assertFalse(fallbackCoordinator.state.value.canRedo)
    }

    @Test
    fun zeroSuccessAndZeroFailureBulkResultStillReturnsStaleTargetAndPopsCommand() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderB, subFolderParent = folderB),
        )
        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(succeeded = 0, failed = 0)
        }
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

        val outcome = coordinator.undo(executor)
        assertTrue(outcome is InventoryUndoOutcome.StaleTarget)
        assertFalse(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun partialBulkFailuresReportCountsAndDetailsAndTransitionStack() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, item2Parent = trashId, subFolderParent = trashId),
        )
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", folderA),
                ),
            ),
        )

        // Partial undo (2 restored, 1 failed)
        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 2,
                failed = 1,
                failedIds = setOf(item2Id),
                errors = listOf("Protected folder blocked restore"),
            )
        }
        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        val appliedUndo = undoOutcome as InventoryUndoOutcome.Applied
        assertEquals(2, appliedUndo.appliedCount)
        assertEquals(0, appliedUndo.skippedMissingCount)
        assertEquals(1, appliedUndo.failedCount)
        assertEquals(listOf("Protected folder blocked restore"), appliedUndo.failureDetails)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        // Partial redo (2 trashed, 1 worn item blocked)
        executor.nextTrashBulkResult = { _, _ ->
            BulkInventoryResult(
                succeeded = 2,
                failed = 1,
                failedIds = setOf(item1Id),
                errors = listOf("Detach worn item before moving to Trash."),
            )
        }
        val redoOutcome = coordinator.redo(executor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Applied)
        val appliedRedo = redoOutcome as InventoryUndoOutcome.Applied
        assertTrue(appliedRedo.isRedo)
        assertEquals(2, appliedRedo.appliedCount)
        assertEquals(0, appliedRedo.skippedMissingCount)
        assertEquals(1, appliedRedo.failedCount)
        assertEquals(listOf("Detach worn item before moving to Trash."), appliedRedo.failureDetails)
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun mixedMissingTargetsAndRuntimeFailuresAreTrackedSeparately() = runTest {
        // item2 is missing before execution; subFolder + item1 are live (1 succeeds, 1 fails)
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(includeItem2 = false, item1Parent = folderB, subFolderParent = folderB),
        )
        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 1,
                failed = 1,
                failedIds = setOf(item1Id),
                errors = listOf("Request timed out"),
            )
        }
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.MovedEntry(item2Id, false, "Boots", folderA),
                ),
                destinationFolderId = folderB,
                destinationName = "Folder B",
            ),
        )

        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        val applied = undoOutcome as InventoryUndoOutcome.Applied
        assertEquals(1, applied.appliedCount)
        assertEquals(1, applied.skippedMissingCount)
        assertEquals(1, applied.failedCount)
        assertEquals(listOf("Request timed out"), applied.failureDetails)

        // Now redo where item2 is still missing and both remaining targets fail at runtime -> Failed (not StaleTarget)
        executor.nextMoveBulkResult = { _, _, _ ->
            BulkInventoryResult(
                succeeded = 0,
                failed = 2,
                failedIds = setOf(subFolderId, item1Id),
                errors = listOf("AISv3 unavailable"),
            )
        }
        val redoOutcome = coordinator.redo(executor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Failed)
        val failed = redoOutcome as InventoryUndoOutcome.Failed
        assertEquals(2, failed.failedCount)
        assertEquals(listOf("AISv3 unavailable"), failed.failureDetails)
        assertTrue(coordinator.state.value.canRedo)
    }

    @Test
    fun multiGroupBulkMoveUndoAggregatesSuccessesFailuresAndErrorsAcrossGroups() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, item2Parent = trashId, subFolderParent = trashId),
        )
        val item3Id = UUID.fromString("10000000-0000-4000-8000-000000000003")
        val invWithItem3 = executor.inv.copy(
            items = executor.inv.items.toMutableMap().apply {
                val list = getOrDefault(trashId, emptyList()).toMutableList()
                list.add(InventoryItem(item3Id, trashId, "Gloves", 5, 5, "", null))
                put(trashId, list)
            },
        )
        executor.inv = invWithItem3

        executor.nextMoveBulkResult = { _, _, destId ->
            if (destId == folderA) {
                BulkInventoryResult(succeeded = 1, failed = 1, errors = listOf("Error A"))
            } else {
                BulkInventoryResult(succeeded = 0, failed = 2, errors = listOf("Error B"))
            }
        }

        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.MovedEntry(item2Id, false, "Boots", folderB),
                    InventoryUndoCommand.MovedEntry(item3Id, false, "Gloves", folderB),
                ),
                destinationFolderId = trashId,
                destinationName = "Trash",
            ),
        )

        val outcome = coordinator.undo(executor)
        assertTrue(outcome is InventoryUndoOutcome.Applied)
        val applied = outcome as InventoryUndoOutcome.Applied
        assertEquals(1, applied.appliedCount)
        assertEquals(0, applied.skippedMissingCount)
        assertEquals(3, applied.failedCount)
        assertEquals(listOf("Error A", "Error B"), applied.failureDetails)
    }

    @Test
    fun cancellationExceptionDuringBulkUndoAndRedoIsRethrownUnchanged() = runTest {
        val executor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderB, subFolderParent = folderB),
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

        executor.failNextWith = CancellationException("undo cancelled")
        var caughtUndo = false
        try {
            val _ = coordinator.undo(executor)
        } catch (_: CancellationException) {
            caughtUndo = true
        }
        assertTrue(caughtUndo)
        assertTrue(coordinator.state.value.canUndo)

        // Succeed undo, then cancel redo
        assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
        executor.failNextWith = CancellationException("redo cancelled")
        var caughtRedo = false
        try {
            val _ = coordinator.redo(executor)
        } catch (_: CancellationException) {
            caughtRedo = true
        }
        assertTrue(caughtRedo)
        assertTrue(coordinator.state.value.canRedo)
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

    @Test
    fun batchCommandUndoesInReverseOrderAndRedoesInForwardOrder() = runTest {
        val invAfterTriage = sampleInventory(
            item1Parent = trashId,
            item2Parent = trashId,
            subFolderParent = folderB,
        )
        val executor = FakeInventoryUndoExecutor(invAfterTriage)
        val coordinator = InventoryUndoCoordinator()

        val batch = InventoryUndoCommand.Batch(
            commands = listOf(
                InventoryUndoCommand.Trash(
                    entries = listOf(
                        InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", subFolderId),
                        InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", subFolderId),
                    ),
                ),
                InventoryUndoCommand.Move(
                    entries = listOf(
                        InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    ),
                    destinationFolderId = folderB,
                    destinationName = "Folder B",
                ),
            ),
        )
        coordinator.record(batch)
        assertEquals(1, coordinator.state.value.undoStack.size)

        // Undo reverses in reverse order: Move back to folderA first, then restore trashed items to subFolderId
        val undoOutcome = coordinator.undo(executor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        assertEquals(
            listOf(
                "moveFolder:$subFolderId:$folderA",
                "moveBulk:0:2:$subFolderId",
            ),
            executor.calls,
        )
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        // Redo replays in forward order: Trash items first, then move folder to folderB
        executor.calls.clear()
        executor.inv = sampleInventory(
            item1Parent = subFolderId,
            item2Parent = subFolderId,
            subFolderParent = folderA,
        )
        val redoOutcome = coordinator.redo(executor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Applied)
        assertEquals(
            listOf(
                "trashBulk:0:2",
                "moveFolder:$subFolderId:$folderB",
            ),
            executor.calls,
        )
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun clearDuringNonContextualUndoLeavesStacksEmptyAndPreservesNewSession() = runTest {
        // Applied branch: clear() during suspended non-contextual undo() leaves both stacks empty.
        run {
            val executor = FakeInventoryUndoExecutor(sampleInventory())
            val coordinator = InventoryUndoCoordinator()
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun renameItem(itemId: UUID, newName: String) {
                    val _ = entered.complete(Unit)
                    resume.await()
                    executor.renameItem(itemId, newName)
                }
            }
            coordinator.record(InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket"))

            val deferred = async { coordinator.undo(gated) }
            entered.await()
            coordinator.clear()
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.Applied)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
            assertTrue(coordinator.state.value.redoStack.isEmpty())
        }

        // StaleTarget branch: clear() + new session equal command must not pop the new session's undoStack.
        run {
            val executor = FakeInventoryUndoExecutor(
                sampleInventory(item1Parent = folderB, subFolderParent = folderB),
            )
            val coordinator = InventoryUndoCoordinator()
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun moveBulk(
                    folderIds: List<UUID>,
                    itemIds: List<UUID>,
                    destinationFolderId: UUID,
                ): BulkInventoryResult {
                    val _ = entered.complete(Unit)
                    resume.await()
                    return BulkInventoryResult(succeeded = 0, failed = 0)
                }
            }
            val moveCommand = InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                ),
                destinationFolderId = folderB,
                destinationName = "Folder B",
            )
            coordinator.record(moveCommand)

            val deferred = async { coordinator.undo(gated) }
            entered.await()
            coordinator.clear()
            val newSessionCommand = moveCommand.copy()
            coordinator.record(newSessionCommand)
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.StaleTarget)
            assertEquals(listOf(newSessionCommand), coordinator.state.value.undoStack)
            assertTrue(coordinator.state.value.redoStack.isEmpty())
        }

        // IllegalArgumentException branch: clear() + new session equal command must not pop the new session's undoStack.
        run {
            val executor = FakeInventoryUndoExecutor(sampleInventory())
            val coordinator = InventoryUndoCoordinator()
            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun renameItem(itemId: UUID, newName: String) {
                    val _ = entered.complete(Unit)
                    resume.await()
                    throw IllegalArgumentException("Invalid target")
                }
            }
            val command = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
            coordinator.record(command)

            val deferred = async { coordinator.undo(gated) }
            entered.await()
            coordinator.clear()
            val newSessionCommand = command.copy()
            coordinator.record(newSessionCommand)
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.Failed)
            assertEquals(listOf(newSessionCommand), coordinator.state.value.undoStack)
            assertTrue(coordinator.state.value.redoStack.isEmpty())
        }
    }

    @Test
    fun clearDuringRedoLeavesStacksEmptyAndPreservesNewSession() = runTest {
        // Applied branch: clear() during suspended redo() leaves both stacks empty.
        run {
            val executor = FakeInventoryUndoExecutor(sampleInventory())
            val coordinator = InventoryUndoCoordinator()
            coordinator.record(InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket"))
            assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)

            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun renameItem(itemId: UUID, newName: String) {
                    val _ = entered.complete(Unit)
                    resume.await()
                    executor.renameItem(itemId, newName)
                }
            }

            val deferred = async { coordinator.redo(gated) }
            entered.await()
            coordinator.clear()
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.Applied)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
            assertTrue(coordinator.state.value.redoStack.isEmpty())
        }

        // StaleTarget branch: clear() during suspended redo() must not pop a new session's redoStack.
        run {
            val executor = FakeInventoryUndoExecutor(
                sampleInventory(item1Parent = folderB, subFolderParent = folderB),
            )
            val coordinator = InventoryUndoCoordinator()
            val moveCommand = InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                ),
                destinationFolderId = folderB,
                destinationName = "Folder B",
            )
            coordinator.record(moveCommand)
            assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)

            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun moveBulk(
                    folderIds: List<UUID>,
                    itemIds: List<UUID>,
                    destinationFolderId: UUID,
                ): BulkInventoryResult {
                    val _ = entered.complete(Unit)
                    resume.await()
                    return BulkInventoryResult(succeeded = 0, failed = 0)
                }
            }

            val deferred = async { coordinator.redo(gated) }
            entered.await()
            coordinator.clear()
            val newSessionCommand = moveCommand.copy()
            coordinator.record(newSessionCommand)
            assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.StaleTarget)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
            assertEquals(listOf(newSessionCommand), coordinator.state.value.redoStack)
        }

        // IllegalArgumentException branch: clear() during suspended redo() must not pop a new session's redoStack.
        run {
            val executor = FakeInventoryUndoExecutor(sampleInventory())
            val coordinator = InventoryUndoCoordinator()
            val command = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
            coordinator.record(command)
            assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)

            val entered = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val gated = object : InventoryUndoExecutor by executor {
                override suspend fun renameItem(itemId: UUID, newName: String) {
                    val _ = entered.complete(Unit)
                    resume.await()
                    throw IllegalArgumentException("Invalid redo target")
                }
            }

            val deferred = async { coordinator.redo(gated) }
            entered.await()
            coordinator.clear()
            val newSessionCommand = command.copy()
            coordinator.record(newSessionCommand)
            assertTrue(coordinator.undo(executor) is InventoryUndoOutcome.Applied)
            val _ = resume.complete(Unit)

            assertTrue(deferred.await() is InventoryUndoOutcome.Failed)
            assertTrue(coordinator.state.value.undoStack.isEmpty())
            assertEquals(listOf(newSessionCommand), coordinator.state.value.redoStack)
        }
    }

    @Test
    fun multiDestinationMoveUndoReportsPartialSuccessAndPopsStackWhenSecondGroupThrows() = runTest {
        val item3Id = UUID.fromString("10000000-0000-4000-8000-000000000003")
        val baseInv = sampleInventory(item1Parent = subFolderId, item2Parent = subFolderId)
        val invWithItem3 = baseInv.copy(
            items = baseInv.items.toMutableMap().apply {
                val list = getOrDefault(subFolderId, emptyList()).toMutableList()
                list.add(InventoryItem(item3Id, subFolderId, "Gloves", 5, 5, "", null))
                put(subFolderId, list)
            },
        )
        val baseExecutor = FakeInventoryUndoExecutor(invWithItem3)
        val throwingExecutor = object : InventoryUndoExecutor by baseExecutor {
            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult {
                if (destinationFolderId == folderB) {
                    throw IOException("Folder B move failed")
                }
                return baseExecutor.moveBulk(folderIds, itemIds, destinationFolderId)
            }
        }

        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.MovedEntry(item2Id, false, "Boots", folderB),
                    InventoryUndoCommand.MovedEntry(item3Id, false, "Gloves", folderB),
                ),
                destinationFolderId = subFolderId,
                destinationName = "SubFolder",
            ),
        )

        val partialOutcome = coordinator.undo(throwingExecutor)
        assertTrue(partialOutcome is InventoryUndoOutcome.Applied)
        val applied = partialOutcome as InventoryUndoOutcome.Applied
        assertFalse(applied.isRedo)
        assertEquals(1, applied.appliedCount)
        assertEquals(0, applied.skippedMissingCount)
        assertEquals(2, applied.failedCount)
        assertEquals(listOf("Folder B move failed"), applied.failureDetails)
        assertEquals(listOf("moveItem:$item1Id:$folderA"), baseExecutor.calls)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        // Total failure when all destination groups throw returns Failed and preserves undoStack.
        val allFailCoordinator = InventoryUndoCoordinator()
        allFailCoordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.MovedEntry(item2Id, false, "Boots", folderB),
                    InventoryUndoCommand.MovedEntry(item3Id, false, "Gloves", folderB),
                ),
                destinationFolderId = subFolderId,
                destinationName = "SubFolder",
            ),
        )
        val allThrowingExecutor = object : InventoryUndoExecutor by FakeInventoryUndoExecutor(invWithItem3) {
            override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID): Unit = throw IOException("Folder A move failed")

            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult = throw IOException("Folder B move failed")
        }
        val failedOutcome = allFailCoordinator.undo(allThrowingExecutor)
        assertTrue(failedOutcome is InventoryUndoOutcome.Failed)
        val failed = failedOutcome as InventoryUndoOutcome.Failed
        assertEquals(3, failed.failedCount)
        assertEquals(listOf("Folder A move failed", "Folder B move failed"), failed.failureDetails)
        assertTrue(allFailCoordinator.state.value.canUndo)
        assertFalse(allFailCoordinator.state.value.canRedo)
    }

    @Test
    fun trashUndoIsolatesDirectGroupAndFallbackRestoreExceptions() = runTest {
        // Case 1: Two groupedDirect destinations; first succeeds, second throws.
        val directBase = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, item2Parent = trashId),
        )
        val directThrowing = object : InventoryUndoExecutor by directBase {
            override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
                if (destinationFolderId == folderB) {
                    throw IOException("Direct restore to Folder B failed")
                }
                directBase.moveItem(itemId, destinationFolderId)
            }
        }
        val directCoordinator = InventoryUndoCoordinator()
        directCoordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", folderB),
                ),
            ),
        )

        val directOutcome = directCoordinator.undo(directThrowing)
        assertTrue(directOutcome is InventoryUndoOutcome.Applied)
        val appliedDirect = directOutcome as InventoryUndoOutcome.Applied
        assertEquals(1, appliedDirect.appliedCount)
        assertEquals(1, appliedDirect.failedCount)
        assertEquals(listOf("Direct restore to Folder B failed"), appliedDirect.failureDetails)
        assertEquals(listOf("moveItem:$item1Id:$folderA"), directBase.calls)
        assertFalse(directCoordinator.state.value.canUndo)
        assertTrue(directCoordinator.state.value.canRedo)

        // Case 2: Direct restore succeeds, fallbackRestore throws.
        val missingParentId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val fallbackBase = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, item2Parent = trashId, subFolderParent = trashId),
        )
        val fallbackThrowing = object : InventoryUndoExecutor by fallbackBase {
            override suspend fun restoreBulkFromTrash(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
            ): BulkInventoryResult = throw IOException("Fallback restore failed")
        }
        val fallbackCoordinator = InventoryUndoCoordinator()
        fallbackCoordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", missingParentId),
                    InventoryUndoCommand.TrashedEntry(subFolderId, true, "SubFolder", missingParentId),
                ),
            ),
        )

        val fallbackOutcome = fallbackCoordinator.undo(fallbackThrowing)
        assertTrue(fallbackOutcome is InventoryUndoOutcome.Applied)
        val appliedFallback = fallbackOutcome as InventoryUndoOutcome.Applied
        assertEquals(1, appliedFallback.appliedCount)
        assertEquals(2, appliedFallback.failedCount)
        assertEquals(listOf("Fallback restore failed"), appliedFallback.failureDetails)
        assertEquals(listOf("moveItem:$item1Id:$folderA"), fallbackBase.calls)
        assertFalse(fallbackCoordinator.state.value.canUndo)
        assertTrue(fallbackCoordinator.state.value.canRedo)
    }

    @Test
    fun batchUndoAndRedoIsolateThrowingSubCommandsAndReportPartialProgress() = runTest {
        val baseExecutor = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderA, subFolderParent = folderB),
        )
        var failRename = true
        var failMoveFolder = false
        val throwingExecutor = object : InventoryUndoExecutor by baseExecutor {
            override suspend fun renameItem(itemId: UUID, newName: String) {
                if (failRename) {
                    throw IOException("Rename undo failed")
                }
                baseExecutor.renameItem(itemId, newName)
            }

            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                if (failMoveFolder) {
                    throw IOException("Move redo failed")
                }
                baseExecutor.moveFolder(folderId, destinationFolderId)
            }
        }

        val coordinator = InventoryUndoCoordinator()
        coordinator.record(
            InventoryUndoCommand.Batch(
                commands = listOf(
                    InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket"),
                    InventoryUndoCommand.Move(
                        entries = listOf(
                            InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                        ),
                        destinationFolderId = folderB,
                        destinationName = "Folder B",
                    ),
                ),
            ),
        )

        // Undo runs in reverse order: Move succeeds, Rename throws.
        val undoOutcome = coordinator.undo(throwingExecutor)
        assertTrue(undoOutcome is InventoryUndoOutcome.Applied)
        val appliedUndo = undoOutcome as InventoryUndoOutcome.Applied
        assertFalse(appliedUndo.isRedo)
        assertEquals(1, appliedUndo.appliedCount)
        assertEquals(1, appliedUndo.failedCount)
        assertEquals(listOf("Rename undo failed"), appliedUndo.failureDetails)
        assertEquals(listOf("moveFolder:$subFolderId:$folderA"), baseExecutor.calls)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        // Redo runs in forward order: Rename succeeds, Move throws.
        baseExecutor.calls.clear()
        failRename = false
        failMoveFolder = true
        val redoOutcome = coordinator.redo(throwingExecutor)
        assertTrue(redoOutcome is InventoryUndoOutcome.Applied)
        val appliedRedo = redoOutcome as InventoryUndoOutcome.Applied
        assertTrue(appliedRedo.isRedo)
        assertEquals(1, appliedRedo.appliedCount)
        assertEquals(1, appliedRedo.failedCount)
        assertEquals(listOf("Move redo failed"), appliedRedo.failureDetails)
        assertEquals(listOf("renameItem:$item1Id:New Jacket"), baseExecutor.calls)
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }

    @Test
    fun cancellationExceptionPropagatesOutOfMultiGroupMoveTrashAndBatchUndoAndRedo() = runTest {
        // 1. Multi-group Move undo: second group throws CancellationException.
        val moveBase = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = subFolderId, item2Parent = subFolderId),
        )
        val moveCancelExecutor = object : InventoryUndoExecutor by moveBase {
            override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
                if (destinationFolderId == folderB) {
                    throw CancellationException("move group cancelled")
                }
                moveBase.moveItem(itemId, destinationFolderId)
            }
        }
        val moveCoordinator = InventoryUndoCoordinator()
        moveCoordinator.record(
            InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.MovedEntry(item2Id, false, "Boots", folderB),
                ),
                destinationFolderId = subFolderId,
                destinationName = "SubFolder",
            ),
        )
        var moveCancelled = false
        try {
            val _ = moveCoordinator.undo(moveCancelExecutor)
        } catch (_: CancellationException) {
            moveCancelled = true
        }
        assertTrue(moveCancelled)
        assertTrue(moveCoordinator.state.value.canUndo)

        // 2. Trash undo: direct restore succeeds, fallback restore throws CancellationException.
        val missingParentId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val trashBase = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = trashId, item2Parent = trashId),
        )
        val trashCancelExecutor = object : InventoryUndoExecutor by trashBase {
            override suspend fun restoreFromTrash(itemId: UUID): UUID = throw CancellationException("fallback restore cancelled")
        }
        val trashCoordinator = InventoryUndoCoordinator()
        trashCoordinator.record(
            InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(item1Id, false, "Jacket", folderA),
                    InventoryUndoCommand.TrashedEntry(item2Id, false, "Boots", missingParentId),
                ),
            ),
        )
        var trashCancelled = false
        try {
            val _ = trashCoordinator.undo(trashCancelExecutor)
        } catch (_: CancellationException) {
            trashCancelled = true
        }
        assertTrue(trashCancelled)
        assertTrue(trashCoordinator.state.value.canUndo)

        // 3. Batch undo & redo: second sub-command throws CancellationException.
        val batchBase = FakeInventoryUndoExecutor(
            sampleInventory(item1Parent = folderA, subFolderParent = folderB),
        )
        var cancelRename = true
        var cancelMove = false
        val batchCancelExecutor = object : InventoryUndoExecutor by batchBase {
            override suspend fun renameItem(itemId: UUID, newName: String) {
                if (cancelRename) {
                    throw CancellationException("batch undo cancelled")
                }
                batchBase.renameItem(itemId, newName)
            }

            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                if (cancelMove) {
                    throw CancellationException("batch redo cancelled")
                }
                batchBase.moveFolder(folderId, destinationFolderId)
            }
        }
        val batchCoordinator = InventoryUndoCoordinator()
        batchCoordinator.record(
            InventoryUndoCommand.Batch(
                commands = listOf(
                    InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket"),
                    InventoryUndoCommand.Move(
                        entries = listOf(
                            InventoryUndoCommand.MovedEntry(subFolderId, true, "SubFolder", folderA),
                        ),
                        destinationFolderId = folderB,
                        destinationName = "Folder B",
                    ),
                ),
            ),
        )
        var batchUndoCancelled = false
        try {
            val _ = batchCoordinator.undo(batchCancelExecutor)
        } catch (_: CancellationException) {
            batchUndoCancelled = true
        }
        assertTrue(batchUndoCancelled)
        assertTrue(batchCoordinator.state.value.canUndo)

        // Let batch undo succeed, then cancel during batch redo.
        cancelRename = false
        assertTrue(batchCoordinator.undo(batchCancelExecutor) is InventoryUndoOutcome.Applied)
        cancelMove = true
        var batchRedoCancelled = false
        try {
            val _ = batchCoordinator.redo(batchCancelExecutor)
        } catch (_: CancellationException) {
            batchRedoCancelled = true
        }
        assertTrue(batchRedoCancelled)
        assertTrue(batchCoordinator.state.value.canRedo)
    }

    @Test
    fun concurrentUndoAndRedoCallsAreSerializedWithoutDoubleExecutionOrDuplicateStackEntries() = runTest {
        val baseExecutor = FakeInventoryUndoExecutor(sampleInventory())
        val undoEntered = CompletableDeferred<Unit>()
        val undoResume = CompletableDeferred<Unit>()
        val redoEntered = CompletableDeferred<Unit>()
        val redoResume = CompletableDeferred<Unit>()
        val gatedExecutor = object : InventoryUndoExecutor by baseExecutor {
            override suspend fun renameItem(itemId: UUID, newName: String) {
                if (newName == "Old Jacket") {
                    val _ = undoEntered.complete(Unit)
                    undoResume.await()
                } else if (newName == "New Jacket") {
                    val _ = redoEntered.complete(Unit)
                    redoResume.await()
                }
                baseExecutor.renameItem(itemId, newName)
            }
        }
        val coordinator = InventoryUndoCoordinator()
        val command = InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket")
        coordinator.record(command)

        val firstUndo = async { coordinator.undo(gatedExecutor) }
        undoEntered.await()

        // While first undo is suspended, concurrent undo and redo both return NothingToApply immediately.
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(gatedExecutor))
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.redo(gatedExecutor))

        val _ = undoResume.complete(Unit)
        assertTrue(firstUndo.await() is InventoryUndoOutcome.Applied)
        assertEquals(listOf("renameItem:$item1Id:Old Jacket"), baseExecutor.calls)
        assertTrue(coordinator.state.value.undoStack.isEmpty())
        assertEquals(listOf(command), coordinator.state.value.redoStack)

        val firstRedo = async { coordinator.redo(gatedExecutor) }
        redoEntered.await()

        // While first redo is suspended, concurrent redo and undo both return NothingToApply immediately.
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.redo(gatedExecutor))
        assertEquals(InventoryUndoOutcome.NothingToApply, coordinator.undo(gatedExecutor))

        val _ = redoResume.complete(Unit)
        assertTrue(firstRedo.await() is InventoryUndoOutcome.Applied)
        assertEquals(
            listOf("renameItem:$item1Id:Old Jacket", "renameItem:$item1Id:New Jacket"),
            baseExecutor.calls,
        )
        assertEquals(listOf(command), coordinator.state.value.undoStack)
        assertTrue(coordinator.state.value.redoStack.isEmpty())
    }

    @Test
    fun cancelledInFlightUndoAndRedoReleaseMutexForSubsequentCalls() = runTest {
        val baseExecutor = FakeInventoryUndoExecutor(sampleInventory())
        val undoEntered = CompletableDeferred<Unit>()
        val undoGate = CompletableDeferred<Unit>()
        val redoEntered = CompletableDeferred<Unit>()
        val redoGate = CompletableDeferred<Unit>()
        var blockUndo = true
        var blockRedo = true
        val gatedExecutor = object : InventoryUndoExecutor by baseExecutor {
            override suspend fun renameItem(itemId: UUID, newName: String) {
                if (newName == "Old Jacket" && blockUndo) {
                    val _ = undoEntered.complete(Unit)
                    undoGate.await()
                } else if (newName == "New Jacket" && blockRedo) {
                    val _ = redoEntered.complete(Unit)
                    redoGate.await()
                }
                baseExecutor.renameItem(itemId, newName)
            }
        }
        val coordinator = InventoryUndoCoordinator()
        coordinator.record(InventoryUndoCommand.Rename(item1Id, false, "Old Jacket", "New Jacket"))

        val cancelledUndo = async { coordinator.undo(gatedExecutor) }
        undoEntered.await()
        cancelledUndo.cancel()
        var undoCancelled = false
        try {
            val _ = cancelledUndo.await()
        } catch (_: CancellationException) {
            undoCancelled = true
        }
        assertTrue(undoCancelled)
        assertTrue(coordinator.state.value.canUndo)

        // Mutex must be released after cancellation so a follow-up undo succeeds.
        blockUndo = false
        assertTrue(coordinator.undo(gatedExecutor) is InventoryUndoOutcome.Applied)
        assertFalse(coordinator.state.value.canUndo)
        assertTrue(coordinator.state.value.canRedo)

        val cancelledRedo = async { coordinator.redo(gatedExecutor) }
        redoEntered.await()
        cancelledRedo.cancel()
        var redoCancelled = false
        try {
            val _ = cancelledRedo.await()
        } catch (_: CancellationException) {
            redoCancelled = true
        }
        assertTrue(redoCancelled)
        assertTrue(coordinator.state.value.canRedo)

        // Mutex must be released after cancellation so a follow-up redo succeeds.
        blockRedo = false
        assertTrue(coordinator.redo(gatedExecutor) is InventoryUndoOutcome.Applied)
        assertTrue(coordinator.state.value.canUndo)
        assertFalse(coordinator.state.value.canRedo)
    }
}
