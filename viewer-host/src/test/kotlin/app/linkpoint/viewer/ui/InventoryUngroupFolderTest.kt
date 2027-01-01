package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryUngroupFolderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val parentFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")

    private fun baseState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            parentFolderId to InventoryFolder(parentFolderId, rootId, "Outfits", -1, 1),
        ),
        loaded = setOf(rootId, parentFolderId),
    )

    private fun sampleItem(id: UUID, parentId: UUID, name: String): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = 7,
        invType = 7,
        description = "",
        assetId = UUID.randomUUID(),
    )

    @Test
    fun executeUngroupFolderPreservesMoveUndoAndRecordsFailureWhenWrapperTrashFails() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childFolderId = UUID.randomUUID()
        val childItem = sampleItem(UUID.randomUUID(), wrapperId, "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, parentFolderId, "Cyber Jacket Box", -1, 1)
        val childFolder = InventoryFolder(childFolderId, wrapperId, "Textures", -1, 1)
        val state = baseState().copy(
            folders = baseState().folders + (wrapperId to wrapperFolder) + (childFolderId to childFolder),
            items = mapOf(wrapperId to listOf(childItem)),
            loaded = baseState().loaded + wrapperId,
        )

        val withFormattedError = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { throw IllegalStateException("Trash folder unavailable") },
            formatError = { "Localized trash failure" },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(withFormattedError.wrapperTrashed)
        assertTrue(withFormattedError.moveResult.hasFailures)
        assertEquals(2, withFormattedError.moveResult.succeeded)
        assertEquals(1, withFormattedError.moveResult.failed)
        assertEquals(setOf(wrapperId), withFormattedError.moveResult.failedIds)
        assertEquals(listOf("Localized trash failure"), withFormattedError.moveResult.errors)
        val preservedMoveUndo = withFormattedError.undoCommand as InventoryUndoCommand.Move
        assertEquals(setOf(childFolderId, childItem.id), preservedMoveUndo.entries.map { it.id }.toSet())
        assertEquals(parentFolderId, preservedMoveUndo.destinationFolderId)

        val withDefaultFallback = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { throw IllegalStateException("internal stack detail") },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(withDefaultFallback.wrapperTrashed)
        assertTrue(withDefaultFallback.moveResult.hasFailures)
        assertEquals(2, withDefaultFallback.moveResult.succeeded)
        assertEquals(1, withDefaultFallback.moveResult.failed)
        assertEquals(setOf(wrapperId), withDefaultFallback.moveResult.failedIds)
        assertEquals(listOf("Could not move folder to Trash."), withDefaultFallback.moveResult.errors)
        assertTrue(withDefaultFallback.moveResult.errors.none { it.contains("internal stack detail") })
        val fallbackMoveUndo = withDefaultFallback.undoCommand as InventoryUndoCommand.Move
        assertEquals(setOf(childFolderId, childItem.id), fallbackMoveUndo.entries.map { it.id }.toSet())
    }

    @Test
    fun executeUngroupFolderPropagatesCancellationWhenWrapperTrashCancels() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childItem = sampleItem(UUID.randomUUID(), wrapperId, "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, parentFolderId, "Cyber Jacket Box", -1, 1)
        val state = baseState().copy(
            folders = baseState().folders + (wrapperId to wrapperFolder),
            items = mapOf(wrapperId to listOf(childItem)),
            loaded = baseState().loaded + wrapperId,
        )

        var caught: CancellationException? = null
        try {
            val _ = InventoryActionLogic.executeUngroupFolder(
                folder = wrapperFolder,
                currentState = { state },
                fetchFolder = { error("Already loaded") },
                moveTargetsBulk = { _, _, _, _ ->
                    BulkInventoryResult(
                        succeeded = 1,
                        failed = 0,
                        succeededIds = setOf(childItem.id),
                    )
                },
                trashFolder = { throw CancellationException("cancelled") },
            )
        } catch (e: CancellationException) {
            caught = e
        }
        assertEquals("cancelled", caught?.message)
    }

    @Test
    fun executeUngroupFolderRetainsExistingSuccessEmptyAndPartialFailureBehavior() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childFolderId = UUID.randomUUID()
        val childItem = sampleItem(UUID.randomUUID(), wrapperId, "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, parentFolderId, "Cyber Jacket Box", -1, 1)
        val childFolder = InventoryFolder(childFolderId, wrapperId, "Textures", -1, 1)

        var state = baseState().copy(
            folders = baseState().folders + (wrapperId to wrapperFolder),
        )
        val fetched = mutableListOf<UUID>()
        val trashed = mutableListOf<UUID>()
        val emptyOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { id ->
                fetched += id
                state = state.copy(loaded = state.loaded + id)
            },
            moveTargetsBulk = { _, _, _, _ -> error("Should not move when empty") },
            trashFolder = { trashed += it },
        )
        assertEquals(listOf(wrapperId), fetched)
        assertEquals(InventoryActionLogic.UngroupFolderOutcome.Empty, emptyOutcome)
        assertTrue(trashed.isEmpty())

        state = state.copy(
            folders = state.folders + (childFolderId to childFolder),
            items = mapOf(wrapperId to listOf(childItem)),
            loaded = state.loaded + wrapperId,
        )
        val partialOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    errors = listOf("child folder locked"),
                    failedIds = setOf(childFolderId),
                    succeededIds = setOf(childItem.id),
                )
            },
            trashFolder = { trashed += it },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(partialOutcome.wrapperTrashed)
        assertTrue(trashed.isEmpty())
        val partialMoveUndo = partialOutcome.undoCommand as InventoryUndoCommand.Move
        assertEquals(listOf(childItem.id), partialMoveUndo.entries.map { it.id })

        val fullOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { trashed += it },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertTrue(fullOutcome.wrapperTrashed)
        assertEquals(listOf(wrapperId), trashed)
        val batch = fullOutcome.undoCommand as InventoryUndoCommand.Batch
        assertEquals(2, batch.commands.size)
        assertTrue(batch.commands[0] is InventoryUndoCommand.Move)
        assertTrue(batch.commands[1] is InventoryUndoCommand.Trash)
    }

    @Test
    fun executeUngroupFolderFiltersMoveUndoBySucceededIdsAcrossPrunedPartialAndZeroSuccess() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val skippedChildFolderId = UUID.randomUUID()
        val failedChildFolderId = UUID.randomUUID()
        val succeededChildItem = sampleItem(UUID.randomUUID(), wrapperId, "Succeeded Item")
        val wrapperFolder = InventoryFolder(wrapperId, parentFolderId, "Cyber Jacket Box", -1, 1)
        val skippedChildFolder = InventoryFolder(skippedChildFolderId, wrapperId, "Pruned Child", -1, 1)
        val failedChildFolder = InventoryFolder(failedChildFolderId, wrapperId, "Locked Child", -1, 1)
        val state = baseState().copy(
            folders = baseState().folders +
                (wrapperId to wrapperFolder) +
                (skippedChildFolderId to skippedChildFolder) +
                (failedChildFolderId to failedChildFolder),
            items = mapOf(wrapperId to listOf(succeededChildItem)),
            loaded = baseState().loaded + wrapperId,
        )

        val partialOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                // skippedChildFolderId is neither failed nor succeeded (e.g. skipped/pruned).
                BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    errors = listOf("locked child"),
                    failedIds = setOf(failedChildFolderId),
                    succeededIds = setOf(succeededChildItem.id),
                )
            },
            trashFolder = { error("Wrapper must not be trashed on partial failure") },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(partialOutcome.wrapperTrashed)
        val partialMoveUndo = partialOutcome.undoCommand as InventoryUndoCommand.Move
        assertEquals(listOf(succeededChildItem.id), partialMoveUndo.entries.map { it.id })

        val zeroSuccessFailedOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 0,
                    failed = 1,
                    errors = listOf("region busy"),
                    failedIds = emptySet(),
                    succeededIds = emptySet(),
                )
            },
            trashFolder = { error("Wrapper must not be trashed when move fails") },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(zeroSuccessFailedOutcome.wrapperTrashed)
        assertNull(zeroSuccessFailedOutcome.undoCommand)

        val trashed = mutableListOf<UUID>()
        val zeroSuccessNoFailureOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 0,
                    failed = 0,
                    failedIds = emptySet(),
                    succeededIds = emptySet(),
                )
            },
            trashFolder = { trashed += it },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertTrue(zeroSuccessNoFailureOutcome.wrapperTrashed)
        assertEquals(listOf(wrapperId), trashed)
        val wrapperOnlyUndo = zeroSuccessNoFailureOutcome.undoCommand as InventoryUndoCommand.Trash
        assertEquals(listOf(wrapperId), wrapperOnlyUndo.entries.map { it.id })
    }
}
