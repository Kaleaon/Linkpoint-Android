package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Reversible inventory mutation command captured prior to execution.
 *
 * Permanent operations (Empty Trash, Empty Lost and Found, permanent asset/folder deletion)
 * are intentionally excluded and must never be recorded here.
 */
sealed class InventoryUndoCommand {
    data class Rename(
        val targetId: UUID,
        val isFolder: Boolean,
        val previousName: String,
        val newName: String,
    ) : InventoryUndoCommand()

    data class MovedEntry(
        val id: UUID,
        val isFolder: Boolean,
        val name: String,
        val previousParentId: UUID,
    )

    data class Move(
        val entries: List<MovedEntry>,
        val destinationFolderId: UUID,
        val destinationName: String,
    ) : InventoryUndoCommand()

    data class TrashedEntry(
        val id: UUID,
        val isFolder: Boolean,
        val name: String,
        val previousParentId: UUID,
    )

    data class Trash(
        val entries: List<TrashedEntry>,
    ) : InventoryUndoCommand()

    /**
     * Composite reversible batch (e.g. post-unpack triage combining folder move + clutter trash)
     * that enters the undo stack as a single one-tap undo/redo entry.
     */
    data class Batch(
        val commands: List<InventoryUndoCommand>,
    ) : InventoryUndoCommand()
}

data class InventoryUndoState(
    val undoStack: List<InventoryUndoCommand> = emptyList(),
    val redoStack: List<InventoryUndoCommand> = emptyList(),
    val maxCapacity: Int = InventoryUndoCoordinator.DEFAULT_MAX_CAPACITY,
    val scopeGeneration: Long = 0L,
    // A completed recording is distinct even if every command in the bounded stack compares equal.
    val recordRevision: Long = 0L,
) {
    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    val peekUndo: InventoryUndoCommand?
        get() = undoStack.lastOrNull()

    val peekRedo: InventoryUndoCommand?
        get() = redoStack.lastOrNull()
}

sealed class InventoryUndoOutcome {
    data class Applied(
        val command: InventoryUndoCommand,
        val isRedo: Boolean,
        val appliedCount: Int,
        val skippedMissingCount: Int = 0,
        val failedCount: Int = 0,
        val failureDetails: List<String> = emptyList(),
    ) : InventoryUndoOutcome()

    data object NothingToApply : InventoryUndoOutcome()

    data class StaleTarget(
        val command: InventoryUndoCommand,
        val isRedo: Boolean,
    ) : InventoryUndoOutcome()

    data class Failed(
        val command: InventoryUndoCommand,
        val isRedo: Boolean,
        val cause: Exception,
        val failedCount: Int = 0,
        val failureDetails: List<String> = emptyList(),
    ) : InventoryUndoOutcome()
}

/**
 * Execution facade over [ViewerSession] inventory mutation APIs, enabling pure unit testing
 * of inverse command execution without a live grid connection.
 */
interface InventoryUndoExecutor {
    fun currentInventory(): InventoryState

    suspend fun renameFolder(folderId: UUID, newName: String)

    suspend fun renameItem(itemId: UUID, newName: String)

    suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID)

    suspend fun moveItem(itemId: UUID, destinationFolderId: UUID)

    suspend fun moveBulk(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
    ): BulkInventoryResult

    suspend fun trashFolder(folderId: UUID)

    suspend fun trashItem(itemId: UUID)

    suspend fun trashBulk(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
    ): BulkInventoryResult

    suspend fun restoreFolderFromTrash(folderId: UUID): UUID

    suspend fun restoreFromTrash(itemId: UUID): UUID

    suspend fun restoreBulkFromTrash(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
    ): BulkInventoryResult
}

class ViewerSessionInventoryUndoExecutor(
    private val session: ViewerSession,
) : InventoryUndoExecutor {
    override fun currentInventory(): InventoryState = session.inventory.value

    override suspend fun renameFolder(folderId: UUID, newName: String) {
        session.renameInventoryFolderAsync(folderId, newName)
    }

    override suspend fun renameItem(itemId: UUID, newName: String) {
        session.renameInventoryItemAsync(itemId, newName)
    }

    override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
        session.moveInventoryFolderAsync(folderId, destinationFolderId)
    }

    override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
        session.moveInventoryItemAsync(itemId, destinationFolderId)
    }

    override suspend fun moveBulk(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
    ): BulkInventoryResult = session.moveInventoryTargetsBulkAsync(
        folderIds = folderIds,
        itemIds = itemIds,
        destinationFolderId = destinationFolderId,
    )

    override suspend fun trashFolder(folderId: UUID) {
        session.trashInventoryFolderAsync(folderId)
    }

    override suspend fun trashItem(itemId: UUID) {
        session.trashInventoryItemAsync(itemId)
    }

    override suspend fun trashBulk(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
    ): BulkInventoryResult = session.trashInventoryTargetsBulkAsync(
        folderIds = folderIds,
        itemIds = itemIds,
    )

    override suspend fun restoreFolderFromTrash(folderId: UUID): UUID = session.restoreFolderFromTrashAsync(folderId)

    override suspend fun restoreFromTrash(itemId: UUID): UUID = session.restoreFromTrashAsync(itemId)

    override suspend fun restoreBulkFromTrash(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
    ): BulkInventoryResult = session.restoreInventoryTargetsBulkAsync(
        folderIds = folderIds,
        itemIds = itemIds,
    )
}

/**
 * Bounded session-scoped coordinator for Inventory Undo and Redo.
 *
 * Maintains at most [maxCapacity] commands (default 20) in memory only.
 */
class InventoryUndoCoordinator(
    val maxCapacity: Int = DEFAULT_MAX_CAPACITY,
) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be positive" }
    }

    private val _state = MutableStateFlow(InventoryUndoState(maxCapacity = maxCapacity))
    val state: StateFlow<InventoryUndoState> = _state.asStateFlow()
    private val operationMutexRef = AtomicReference(Mutex())

    /**
     * Records a completed reversible mutation, evicting the oldest entry if the undo stack
     * exceeds [maxCapacity], and clearing the redo stack.
     */
    fun record(command: InventoryUndoCommand) {
        if (!isNonEmpty(command)) return
        _state.update { current ->
            current.copy(
                undoStack = (current.undoStack + command).takeLast(maxCapacity),
                redoStack = emptyList(),
                recordRevision = current.recordRevision + 1L,
            )
        }
    }

    /** Records only into the same inventory scope that started the operation. */
    fun recordIfCurrent(command: InventoryUndoCommand, scopeGeneration: Long): Boolean {
        if (!isNonEmpty(command)) return false
        while (true) {
            val current = _state.value
            if (current.scopeGeneration != scopeGeneration) return false
            val next = current.copy(
                undoStack = (current.undoStack + command).takeLast(maxCapacity),
                redoStack = emptyList(),
                recordRevision = current.recordRevision + 1L,
            )
            if (_state.compareAndSet(current, next)) return true
        }
    }

    /**
     * Removes commands whose target items/folders no longer exist in [inv].
     */
    fun pruneStale(inv: InventoryState) {
        _state.update { current ->
            val prunedUndo = current.undoStack.filter { isLiveOnUndoStack(it, inv) }
            val prunedRedo = current.redoStack.filter { hasAnyLiveTarget(it, inv) }
            if (prunedUndo == current.undoStack && prunedRedo == current.redoStack) {
                current
            } else {
                current.copy(undoStack = prunedUndo, redoStack = prunedRedo)
            }
        }
    }

    fun clear() {
        _state.update { current ->
            InventoryUndoState(maxCapacity = maxCapacity, scopeGeneration = current.scopeGeneration + 1L)
        }
        operationMutexRef.set(Mutex())
    }

    suspend fun undo(
        executor: InventoryUndoExecutor,
        expectedCommand: InventoryUndoCommand? = null,
    ): InventoryUndoOutcome {
        val mutex = operationMutexRef.get()
        if (!mutex.tryLock()) return InventoryUndoOutcome.NothingToApply
        try {
            if (operationMutexRef.get() !== mutex) return InventoryUndoOutcome.NothingToApply
            val initial = _state.value
            val command = initial.undoStack.lastOrNull() ?: return InventoryUndoOutcome.NothingToApply
            // A contextual Undo must never apply a different, later inventory mutation.
            if (expectedCommand != null && command !== expectedCommand) return InventoryUndoOutcome.NothingToApply
            val inv = executor.currentInventory()
            return try {
                val outcome = executeInverse(command, inv, executor)
                if (expectedCommand != null) {
                    when (outcome) {
                        is InventoryUndoOutcome.Applied -> finishContextualUndo(command, initial.scopeGeneration, applied = true)
                        is InventoryUndoOutcome.StaleTarget -> finishContextualUndo(command, initial.scopeGeneration, applied = false)
                        else -> Unit
                    }
                    return outcome
                }
                when (outcome) {
                    is InventoryUndoOutcome.Applied -> {
                        _state.update { current ->
                            if (current.scopeGeneration != initial.scopeGeneration) return@update current
                            val nextUndo = if (current.undoStack.lastOrNull() == command) {
                                current.undoStack.dropLast(1)
                            } else {
                                current.undoStack
                            }
                            current.copy(
                                undoStack = nextUndo,
                                redoStack = (current.redoStack + command).takeLast(maxCapacity),
                            )
                        }
                    }

                    is InventoryUndoOutcome.StaleTarget -> {
                        _state.update { current ->
                            if (current.scopeGeneration != initial.scopeGeneration) return@update current
                            val nextUndo = if (current.undoStack.lastOrNull() == command) {
                                current.undoStack.dropLast(1)
                            } else {
                                current.undoStack
                            }
                            current.copy(undoStack = nextUndo)
                        }
                    }

                    is InventoryUndoOutcome.NothingToApply,
                    is InventoryUndoOutcome.Failed,
                    -> Unit
                }
                outcome
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                if (expectedCommand != null) {
                    finishContextualUndo(command, initial.scopeGeneration, applied = false)
                    return InventoryUndoOutcome.Failed(command = command, isRedo = false, cause = e)
                }
                _state.update { current ->
                    if (current.scopeGeneration != initial.scopeGeneration) return@update current
                    val nextUndo = if (current.undoStack.lastOrNull() == command) {
                        current.undoStack.dropLast(1)
                    } else {
                        current.undoStack
                    }
                    current.copy(undoStack = nextUndo)
                }
                InventoryUndoOutcome.Failed(command = command, isRedo = false, cause = e)
            } catch (e: Exception) {
                InventoryUndoOutcome.Failed(command = command, isRedo = false, cause = e)
            }
        } finally {
            mutex.unlock()
        }
    }

    /**
     * A completed contextual operation can update only its original session history.
     * A later inventory mutation invalidates redo but must remain on the undo stack.
     */
    private fun finishContextualUndo(command: InventoryUndoCommand, scopeGeneration: Long, applied: Boolean) {
        _state.update { current ->
            if (current.scopeGeneration != scopeGeneration) return@update current
            val index = current.undoStack.indexOfLast { it === command }
            if (index < 0) return@update current
            val redo = if (applied && index == current.undoStack.lastIndex) {
                (current.redoStack + command).takeLast(maxCapacity)
            } else {
                current.redoStack
            }
            current.copy(
                undoStack = current.undoStack.filterIndexed { i, _ -> i != index },
                redoStack = redo,
            )
        }
    }

    suspend fun redo(executor: InventoryUndoExecutor): InventoryUndoOutcome {
        val mutex = operationMutexRef.get()
        if (!mutex.tryLock()) return InventoryUndoOutcome.NothingToApply
        try {
            if (operationMutexRef.get() !== mutex) return InventoryUndoOutcome.NothingToApply
            val initial = _state.value
            val command = initial.redoStack.lastOrNull() ?: return InventoryUndoOutcome.NothingToApply
            val inv = executor.currentInventory()
            return try {
                val outcome = executeForward(command, inv, executor)
                when (outcome) {
                    is InventoryUndoOutcome.Applied -> {
                        _state.update { current ->
                            if (current.scopeGeneration != initial.scopeGeneration) return@update current
                            val nextRedo = if (current.redoStack.lastOrNull() == command) {
                                current.redoStack.dropLast(1)
                            } else {
                                current.redoStack
                            }
                            current.copy(
                                undoStack = (current.undoStack + command).takeLast(maxCapacity),
                                redoStack = nextRedo,
                            )
                        }
                    }

                    is InventoryUndoOutcome.StaleTarget -> {
                        _state.update { current ->
                            if (current.scopeGeneration != initial.scopeGeneration) return@update current
                            val nextRedo = if (current.redoStack.lastOrNull() == command) {
                                current.redoStack.dropLast(1)
                            } else {
                                current.redoStack
                            }
                            current.copy(redoStack = nextRedo)
                        }
                    }

                    is InventoryUndoOutcome.NothingToApply,
                    is InventoryUndoOutcome.Failed,
                    -> Unit
                }
                outcome
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _state.update { current ->
                    if (current.scopeGeneration != initial.scopeGeneration) return@update current
                    val nextRedo = if (current.redoStack.lastOrNull() == command) {
                        current.redoStack.dropLast(1)
                    } else {
                        current.redoStack
                    }
                    current.copy(redoStack = nextRedo)
                }
                InventoryUndoOutcome.Failed(command = command, isRedo = true, cause = e)
            } catch (e: Exception) {
                InventoryUndoOutcome.Failed(command = command, isRedo = true, cause = e)
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun executeInverse(
        command: InventoryUndoCommand,
        inv: InventoryState,
        executor: InventoryUndoExecutor,
    ): InventoryUndoOutcome = when (command) {
        is InventoryUndoCommand.Rename -> {
            if (!targetExists(inv, command.targetId, command.isFolder)) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = false)
            } else {
                if (command.isFolder) {
                    executor.renameFolder(command.targetId, command.previousName)
                } else {
                    executor.renameItem(command.targetId, command.previousName)
                }
                InventoryUndoOutcome.Applied(command = command, isRedo = false, appliedCount = 1)
            }
        }

        is InventoryUndoCommand.Move -> {
            val validEntries = command.entries.filter { entry ->
                targetExists(inv, entry.id, entry.isFolder) &&
                    canMoveIntoDestination(inv, entry.id, entry.isFolder, entry.previousParentId)
            }
            if (validEntries.isEmpty()) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = false)
            } else {
                var applied = 0
                var failed = 0
                val errors = ArrayList<String>()
                val caughtExceptions = ArrayList<Exception>()
                val groupedByDest = validEntries.groupBy { it.previousParentId }
                for ((destId, group) in groupedByDest) {
                    try {
                        if (group.size == 1) {
                            val single = group.first()
                            if (single.isFolder) {
                                executor.moveFolder(single.id, destId)
                            } else {
                                executor.moveItem(single.id, destId)
                            }
                            applied++
                        } else {
                            val folderIds = group.filter { it.isFolder }.map { it.id }
                            val itemIds = group.filterNot { it.isFolder }.map { it.id }
                            val bulk = executor.moveBulk(folderIds, itemIds, destId)
                            applied += bulk.succeeded
                            failed += bulk.failed
                            errors.addAll(bulk.errors)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += group.size
                        caughtExceptions.add(e)
                    }
                }
                buildBulkOutcome(
                    command = command,
                    isRedo = false,
                    appliedCount = applied,
                    skippedMissingCount = command.entries.size - validEntries.size,
                    failedCount = failed,
                    rawErrors = errors,
                    caughtExceptions = caughtExceptions,
                )
            }
        }

        is InventoryUndoCommand.Trash -> {
            val liveEntries = command.entries.filter { isTargetInTrash(inv, it.id, it.isFolder) }
            if (liveEntries.isEmpty()) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = false)
            } else {
                val directRestore = ArrayList<InventoryUndoCommand.TrashedEntry>()
                val fallbackRestore = ArrayList<InventoryUndoCommand.TrashedEntry>()
                for (entry in liveEntries) {
                    val safeMove = canMoveIntoDestination(inv, entry.id, entry.isFolder, entry.previousParentId)
                    if (safeMove) {
                        directRestore.add(entry)
                    } else {
                        fallbackRestore.add(entry)
                    }
                }
                var applied = 0
                var failed = 0
                val errors = ArrayList<String>()
                val caughtExceptions = ArrayList<Exception>()
                val groupedDirect = directRestore.groupBy { it.previousParentId }
                for ((destId, group) in groupedDirect) {
                    try {
                        if (group.size == 1) {
                            val single = group.first()
                            if (single.isFolder) {
                                executor.moveFolder(single.id, destId)
                            } else {
                                executor.moveItem(single.id, destId)
                            }
                            applied++
                        } else {
                            val folderIds = group.filter { it.isFolder }.map { it.id }
                            val itemIds = group.filterNot { it.isFolder }.map { it.id }
                            val bulk = executor.moveBulk(folderIds, itemIds, destId)
                            applied += bulk.succeeded
                            failed += bulk.failed
                            errors.addAll(bulk.errors)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += group.size
                        caughtExceptions.add(e)
                    }
                }
                if (fallbackRestore.isNotEmpty()) {
                    try {
                        if (fallbackRestore.size == 1) {
                            val single = fallbackRestore.first()
                            if (single.isFolder) {
                                val _ = executor.restoreFolderFromTrash(single.id)
                            } else {
                                val _ = executor.restoreFromTrash(single.id)
                            }
                            applied++
                        } else {
                            val folderIds = fallbackRestore.filter { it.isFolder }.map { it.id }
                            val itemIds = fallbackRestore.filterNot { it.isFolder }.map { it.id }
                            val bulk = executor.restoreBulkFromTrash(folderIds, itemIds)
                            applied += bulk.succeeded
                            failed += bulk.failed
                            errors.addAll(bulk.errors)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += fallbackRestore.size
                        caughtExceptions.add(e)
                    }
                }
                buildBulkOutcome(
                    command = command,
                    isRedo = false,
                    appliedCount = applied,
                    skippedMissingCount = command.entries.size - liveEntries.size,
                    failedCount = failed,
                    rawErrors = errors,
                    caughtExceptions = caughtExceptions,
                )
            }
        }

        is InventoryUndoCommand.Batch -> {
            var applied = 0
            var skipped = 0
            var failed = 0
            val errors = ArrayList<String>()
            val caughtExceptions = ArrayList<Exception>()
            for (subCommand in command.commands.asReversed()) {
                try {
                    val currentInv = executor.currentInventory()
                    when (val subOutcome = executeInverse(subCommand, currentInv, executor)) {
                        is InventoryUndoOutcome.Applied -> {
                            applied += subOutcome.appliedCount
                            skipped += subOutcome.skippedMissingCount
                            failed += subOutcome.failedCount
                            errors.addAll(subOutcome.failureDetails)
                        }

                        is InventoryUndoOutcome.StaleTarget -> {
                            skipped++
                        }

                        is InventoryUndoOutcome.Failed -> {
                            failed += subOutcome.failedCount.coerceAtLeast(1)
                            if (subOutcome.failureDetails.isNotEmpty()) {
                                errors.addAll(subOutcome.failureDetails)
                            } else {
                                subOutcome.cause.message?.let(errors::add)
                            }
                        }

                        InventoryUndoOutcome.NothingToApply -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    caughtExceptions.add(e)
                }
            }
            buildBulkOutcome(
                command = command,
                isRedo = false,
                appliedCount = applied,
                skippedMissingCount = skipped,
                failedCount = failed,
                rawErrors = errors,
                caughtExceptions = caughtExceptions,
            )
        }
    }

    private suspend fun executeForward(
        command: InventoryUndoCommand,
        inv: InventoryState,
        executor: InventoryUndoExecutor,
    ): InventoryUndoOutcome = when (command) {
        is InventoryUndoCommand.Rename -> {
            if (!targetExists(inv, command.targetId, command.isFolder)) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = true)
            } else {
                if (command.isFolder) {
                    executor.renameFolder(command.targetId, command.newName)
                } else {
                    executor.renameItem(command.targetId, command.newName)
                }
                InventoryUndoOutcome.Applied(command = command, isRedo = true, appliedCount = 1)
            }
        }

        is InventoryUndoCommand.Move -> {
            if (command.destinationFolderId !in inv.folders) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = true)
            } else {
                val validEntries = command.entries.filter { entry ->
                    targetExists(inv, entry.id, entry.isFolder) &&
                        canMoveIntoDestination(inv, entry.id, entry.isFolder, command.destinationFolderId)
                }
                if (validEntries.isEmpty()) {
                    InventoryUndoOutcome.StaleTarget(command = command, isRedo = true)
                } else if (validEntries.size == 1) {
                    val single = validEntries.first()
                    if (single.isFolder) {
                        executor.moveFolder(single.id, command.destinationFolderId)
                    } else {
                        executor.moveItem(single.id, command.destinationFolderId)
                    }
                    InventoryUndoOutcome.Applied(
                        command = command,
                        isRedo = true,
                        appliedCount = 1,
                        skippedMissingCount = (command.entries.size - 1).coerceAtLeast(0),
                    )
                } else {
                    val folderIds = validEntries.filter { it.isFolder }.map { it.id }
                    val itemIds = validEntries.filterNot { it.isFolder }.map { it.id }
                    val bulk = executor.moveBulk(folderIds, itemIds, command.destinationFolderId)
                    buildBulkOutcome(
                        command = command,
                        isRedo = true,
                        appliedCount = bulk.succeeded,
                        skippedMissingCount = command.entries.size - validEntries.size,
                        failedCount = bulk.failed,
                        rawErrors = bulk.errors,
                    )
                }
            }
        }

        is InventoryUndoCommand.Trash -> {
            val validEntries = command.entries.filter { targetExists(inv, it.id, it.isFolder) }
            if (validEntries.isEmpty()) {
                InventoryUndoOutcome.StaleTarget(command = command, isRedo = true)
            } else if (validEntries.size == 1) {
                val single = validEntries.first()
                if (single.isFolder) {
                    executor.trashFolder(single.id)
                } else {
                    executor.trashItem(single.id)
                }
                InventoryUndoOutcome.Applied(
                    command = command,
                    isRedo = true,
                    appliedCount = 1,
                    skippedMissingCount = (command.entries.size - 1).coerceAtLeast(0),
                )
            } else {
                val folderIds = validEntries.filter { it.isFolder }.map { it.id }
                val itemIds = validEntries.filterNot { it.isFolder }.map { it.id }
                val bulk = executor.trashBulk(folderIds, itemIds)
                buildBulkOutcome(
                    command = command,
                    isRedo = true,
                    appliedCount = bulk.succeeded,
                    skippedMissingCount = command.entries.size - validEntries.size,
                    failedCount = bulk.failed,
                    rawErrors = bulk.errors,
                )
            }
        }

        is InventoryUndoCommand.Batch -> {
            var applied = 0
            var skipped = 0
            var failed = 0
            val errors = ArrayList<String>()
            val caughtExceptions = ArrayList<Exception>()
            for (subCommand in command.commands) {
                try {
                    val currentInv = executor.currentInventory()
                    when (val subOutcome = executeForward(subCommand, currentInv, executor)) {
                        is InventoryUndoOutcome.Applied -> {
                            applied += subOutcome.appliedCount
                            skipped += subOutcome.skippedMissingCount
                            failed += subOutcome.failedCount
                            errors.addAll(subOutcome.failureDetails)
                        }

                        is InventoryUndoOutcome.StaleTarget -> {
                            skipped++
                        }

                        is InventoryUndoOutcome.Failed -> {
                            failed += subOutcome.failedCount.coerceAtLeast(1)
                            if (subOutcome.failureDetails.isNotEmpty()) {
                                errors.addAll(subOutcome.failureDetails)
                            } else {
                                subOutcome.cause.message?.let(errors::add)
                            }
                        }

                        InventoryUndoOutcome.NothingToApply -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    caughtExceptions.add(e)
                }
            }
            buildBulkOutcome(
                command = command,
                isRedo = true,
                appliedCount = applied,
                skippedMissingCount = skipped,
                failedCount = failed,
                rawErrors = errors,
                caughtExceptions = caughtExceptions,
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_CAPACITY: Int = 20
        private const val DEFAULT_BULK_FAILURE_MESSAGE: String = "Bulk inventory operation failed."

        private fun buildBulkOutcome(
            command: InventoryUndoCommand,
            isRedo: Boolean,
            appliedCount: Int,
            skippedMissingCount: Int,
            failedCount: Int,
            rawErrors: List<String>,
            caughtExceptions: List<Exception> = emptyList(),
        ): InventoryUndoOutcome {
            val failureDetails = (rawErrors + caughtExceptions.mapNotNull { it.message })
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            return when {
                appliedCount > 0 -> InventoryUndoOutcome.Applied(
                    command = command,
                    isRedo = isRedo,
                    appliedCount = appliedCount,
                    skippedMissingCount = skippedMissingCount.coerceAtLeast(0),
                    failedCount = failedCount.coerceAtLeast(0),
                    failureDetails = failureDetails,
                )

                failedCount > 0 -> InventoryUndoOutcome.Failed(
                    command = command,
                    isRedo = isRedo,
                    cause = caughtExceptions.firstOrNull() ?: IllegalStateException(
                        failureDetails.firstOrNull() ?: DEFAULT_BULK_FAILURE_MESSAGE,
                    ),
                    failedCount = failedCount,
                    failureDetails = failureDetails,
                )

                else -> InventoryUndoOutcome.StaleTarget(
                    command = command,
                    isRedo = isRedo,
                )
            }
        }

        private fun isNonEmpty(command: InventoryUndoCommand): Boolean = when (command) {
            is InventoryUndoCommand.Rename -> command.previousName != command.newName
            is InventoryUndoCommand.Move -> command.entries.isNotEmpty()
            is InventoryUndoCommand.Trash -> command.entries.isNotEmpty()
            is InventoryUndoCommand.Batch -> command.commands.any { isNonEmpty(it) }
        }

        private fun targetExists(
            inv: InventoryState,
            id: UUID,
            isFolder: Boolean,
        ): Boolean = if (isFolder) id in inv.folders else inv.findItem(id) != null

        private fun isTargetInTrash(
            inv: InventoryState,
            id: UUID,
            isFolder: Boolean,
        ): Boolean = if (isFolder) {
            id in inv.folders && inv.isFolderInTrash(id)
        } else {
            inv.findItem(id)?.let { inv.isItemInTrash(it) } == true
        }

        private fun canMoveIntoDestination(
            inv: InventoryState,
            targetId: UUID,
            isFolder: Boolean,
            destinationFolderId: UUID,
        ): Boolean = inv.isValidDestinationFolder(
            destinationFolderId = destinationFolderId,
            movingFolderId = if (isFolder) targetId else null,
            allowTrash = false,
        )

        private fun isLiveOnUndoStack(
            command: InventoryUndoCommand,
            inv: InventoryState,
        ): Boolean = when (command) {
            is InventoryUndoCommand.Trash -> command.entries.any { isTargetInTrash(inv, it.id, it.isFolder) }

            is InventoryUndoCommand.Batch -> command.commands.any { isLiveOnUndoStack(it, inv) }

            is InventoryUndoCommand.Rename,
            is InventoryUndoCommand.Move,
            -> hasAnyLiveTarget(command, inv)
        }

        private fun hasAnyLiveTarget(
            command: InventoryUndoCommand,
            inv: InventoryState,
        ): Boolean = when (command) {
            is InventoryUndoCommand.Rename -> targetExists(inv, command.targetId, command.isFolder)
            is InventoryUndoCommand.Move -> command.entries.any { targetExists(inv, it.id, it.isFolder) }
            is InventoryUndoCommand.Trash -> command.entries.any { targetExists(inv, it.id, it.isFolder) }
            is InventoryUndoCommand.Batch -> command.commands.any { hasAnyLiveTarget(it, inv) }
        }
    }
}
