package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal data class InventoryUndoFailureFeedback(
    val message: String,
    val failureDetails: List<String>,
)

internal fun formatUndoAppliedMessage(
    context: android.content.Context,
    outcome: InventoryUndoOutcome.Applied,
    actionLabel: String,
): String = when {
    outcome.failedCount > 0 && outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_failed_and_missing
        } else {
            R.plurals.inventory_undo_applied_partial_failed_and_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
        outcome.skippedMissingCount,
    )

    outcome.failedCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_failed
        } else {
            R.plurals.inventory_undo_applied_partial_failed
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
    )

    outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            R.plurals.inventory_redo_applied_partial_missing
        } else {
            R.plurals.inventory_undo_applied_partial_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.skippedMissingCount,
    )

    else -> context.getString(
        if (outcome.isRedo) R.string.inventory_redo_applied else R.string.inventory_undo_applied,
        actionLabel,
    )
}

internal fun resolveUndoFailureFeedback(
    context: android.content.Context,
    outcome: InventoryUndoOutcome.Failed,
): InventoryUndoFailureFeedback {
    val failureDetails = outcome.failureDetails
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    val fallbackLabel = if (outcome.isRedo) "redo" else "undo"
    val message = failureDetails.firstOrNull()
        ?: outcome.cause.toUserFacingError(
            context,
            fallbackMessage = context.getString(R.string.social_inventory_action_failed, fallbackLabel),
        )
    return InventoryUndoFailureFeedback(
        message = message,
        failureDetails = failureDetails,
    )
}

internal class InventoryScreenActionRunners(
    private val host: ViewerHost,
    private val ctx: android.content.Context,
    private val uiState: InventoryUiState,
    private val uiScope: CoroutineScope,
    private val snack: SnackbarHostState,
    private val inv: InventoryState,
    private val selectedTargets: List<InventoryTarget>,
    private val isConnected: Boolean,
    private val inventoryLocked: Boolean,
    private val undoExecutor: ViewerSessionInventoryUndoExecutor,
    private val undoActionLabel: String,
    private val undoTargetMissingMsg: String,
    private val redoTargetMissingMsg: String,
    private val bulkVerbMoving: String,
    private val bulkPastMoved: String,
    private val bulkVerbCopying: String,
    private val bulkPastCopied: String,
    private val bulkVerbLinking: String,
    private val bulkPastLinked: String,
) {
    private fun describeUndoCommandAction(command: InventoryUndoCommand): String = when (command) {
        is InventoryUndoCommand.Rename -> ctx.getString(R.string.inventory_undo_action_rename)
        is InventoryUndoCommand.Move -> ctx.getString(R.string.inventory_undo_action_move)
        is InventoryUndoCommand.Trash -> ctx.getString(R.string.inventory_undo_action_trash)
        is InventoryUndoCommand.Batch -> ctx.getString(R.string.inventory_undo_action_triage)
    }

    private fun runUndoOrRedo(isRedo: Boolean) {
        with(uiState) {
            if (mutationBusy || !isConnected || inventoryLocked) return
            uiScope.launch {
                mutationBusy = true
                bulkFailureDetails = emptyList()
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                val outcome = try {
                    if (isRedo) {
                        host.inventoryUndoCoordinator.redo(undoExecutor)
                    } else {
                        host.inventoryUndoCoordinator.undo(undoExecutor)
                    }
                } finally {
                    mutationBusy = false
                }
                when (outcome) {
                    is InventoryUndoOutcome.Applied -> {
                        val failureDetails = outcome.failureDetails
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                        if (failureDetails.isNotEmpty()) {
                            bulkFailureDetails = failureDetails
                        }
                        val actionLabel = describeUndoCommandAction(outcome.command)
                        val msg = formatUndoAppliedMessage(ctx, outcome, actionLabel)
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = msg,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    is InventoryUndoOutcome.StaleTarget -> {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = if (isRedo) redoTargetMissingMsg else undoTargetMissingMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    is InventoryUndoOutcome.Failed -> {
                        val feedback = resolveUndoFailureFeedback(ctx, outcome)
                        if (feedback.failureDetails.isNotEmpty()) {
                            bulkFailureDetails = feedback.failureDetails
                        } else {
                            error = feedback.message
                        }
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = feedback.message,
                            duration = SnackbarDuration.Short,
                        )
                    }

                    InventoryUndoOutcome.NothingToApply -> Unit
                }
            }
        }
    }

    fun performUndo() = runUndoOrRedo(isRedo = false)

    fun performRedo() = runUndoOrRedo(isRedo = true)

    fun runBulkOperation(
        verb: String,
        pastTense: String,
        totalCount: Int = selectedTargets.size,
        syncSelection: Boolean = true,
        block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
    ) = launchBulkInventoryOperation(
        ctx = ctx,
        uiScope = uiScope,
        uiState = uiState,
        snack = snack,
        totalCount = totalCount,
        verb = verb,
        pastTense = pastTense,
        isConnected = { host.session.state.value == ConnectionState.CONNECTED },
        syncSelection = syncSelection,
        block = block,
    )

    fun runReversibleBulkOperation(
        verb: String,
        pastTense: String,
        totalCount: Int = selectedTargets.size,
        syncSelection: Boolean = true,
        buildUndoCommand: (BulkInventoryResult) -> InventoryUndoCommand?,
        block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
    ) = launchBulkInventoryOperation(
        ctx = ctx,
        uiScope = uiScope,
        uiState = uiState,
        snack = snack,
        totalCount = totalCount,
        verb = verb,
        pastTense = pastTense,
        isConnected = { host.session.state.value == ConnectionState.CONNECTED },
        syncSelection = syncSelection,
        undoLabel = undoActionLabel,
        buildUndoCommand = buildUndoCommand,
        onRecordUndoCommand = host.inventoryUndoCoordinator::record,
        onUndoAction = ::performUndo,
        block = block,
    )

    fun runMutation(actionLabel: String, block: suspend () -> Unit) = launchInventoryMutation(
        ctx = ctx,
        uiScope = uiScope,
        uiState = uiState,
        actionLabel = actionLabel,
        isConnected = { host.session.state.value == ConnectionState.CONNECTED },
        block = block,
    )

    fun runReversibleMutation(
        actionLabel: String,
        command: InventoryUndoCommand,
        snackbarMessage: String,
        block: suspend () -> Unit,
    ) = launchInventoryMutation(
        ctx = ctx,
        uiScope = uiScope,
        uiState = uiState,
        actionLabel = actionLabel,
        isConnected = { host.session.state.value == ConnectionState.CONNECTED },
        onSuccess = {
            host.inventoryUndoCoordinator.record(command)
            uiScope.launch {
                val _ = showUndoSnackbar(
                    hostState = snack,
                    message = snackbarMessage,
                    undoLabel = undoActionLabel,
                    onUndo = ::performUndo,
                )
            }
        },
        block = block,
    )

    fun moveSelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        val plan = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id)
        val movableFolders = plan.movableFolders
        val movableItems = plan.movableItems
        val folderIds = movableFolders.map { it.id }
        val itemIds = movableItems.map { it.id }
        val totalToMove = plan.totalMovableCount
        if (totalToMove == 0) return
        val folderMeta = movableFolders.associateBy { it.id }
        val itemMeta = movableItems.associateBy { it.id }
        runReversibleBulkOperation(
            bulkVerbMoving,
            bulkPastMoved,
            totalToMove,
            true,
            { result ->
                val succeededIds = (folderIds + itemIds).filterNot { it in result.failedIds }
                val movedEntries = succeededIds.mapNotNull { movedId ->
                    val folder = folderMeta[movedId]
                    if (folder != null) {
                        val prevParent = folder.parentId ?: return@mapNotNull null
                        InventoryUndoCommand.MovedEntry(
                            id = folder.id,
                            isFolder = true,
                            name = folder.name,
                            previousParentId = prevParent,
                        )
                    } else {
                        val item = itemMeta[movedId] ?: return@mapNotNull null
                        InventoryUndoCommand.MovedEntry(
                            id = item.id,
                            isFolder = false,
                            name = item.name,
                            previousParentId = item.parentId,
                        )
                    }
                }
                val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
                if (movedEntries.isEmpty()) {
                    null
                } else {
                    InventoryUndoCommand.Move(
                        entries = movedEntries,
                        destinationFolderId = dest.id,
                        destinationName = destName,
                    )
                }
            },
        ) { onProgress ->
            host.session.moveInventoryTargetsBulkAsync(
                folderIds = folderIds,
                itemIds = itemIds,
                destinationFolderId = dest.id,
                onProgress = onProgress,
            )
        }
    }

    fun copySelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        val copyableItems = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id).copyableItems
        if (copyableItems.isEmpty()) return
        var batchOutcome: InventoryActionLogic.CrossPaneBulkBatchOutcome? = null
        launchBulkInventoryOperation(
            ctx = ctx,
            uiScope = uiScope,
            uiState = uiState,
            snack = snack,
            totalCount = copyableItems.size,
            verb = bulkVerbCopying,
            pastTense = bulkPastCopied,
            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
            syncSelection = true,
            routeSingleTotalFailureToErrorBanner = true,
            onResult = { result ->
                val notice = InventoryActionLogic.formatCrossPaneCopyNotice(
                    succeededNames = batchOutcome?.succeededNames.orEmpty(),
                    failedCount = result.failed,
                    folderName = dest.name,
                    pastTenseLabel = bulkPastCopied,
                )?.asString(ctx)
                uiState.outfitNotice = notice
                notice
            },
        ) { onProgress ->
            val batch = host.session.copyInventoryItemsBatchAsync(
                itemIds = copyableItems.map { it.id },
                targetFolderId = dest.id,
            )
            onProgress(copyableItems.size, copyableItems.size)
            val adapted = InventoryActionLogic.adaptCopyBatchResult(
                items = copyableItems,
                batch = batch,
            ) { item, cause ->
                val fallback = ctx.getString(R.string.social_inventory_action_failed, "copy")
                val reason = cause?.toUserFacingError(ctx, fallbackMessage = fallback) ?: fallback
                "${item.name}: $reason"
            }
            batchOutcome = adapted
            adapted.bulkResult
        }
    }

    fun linkSelectionToOtherPane(destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        val linkableItems = InventoryActionLogic.planCrossPaneBulkTransfer(inv, selectedTargets, dest.id).linkableItems
        if (linkableItems.isEmpty()) return
        var batchOutcome: InventoryActionLogic.CrossPaneBulkBatchOutcome? = null
        launchBulkInventoryOperation(
            ctx = ctx,
            uiScope = uiScope,
            uiState = uiState,
            snack = snack,
            totalCount = linkableItems.size,
            verb = bulkVerbLinking,
            pastTense = bulkPastLinked,
            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
            syncSelection = true,
            routeSingleTotalFailureToErrorBanner = true,
            onResult = { result ->
                val notice = InventoryActionLogic.formatCrossPaneLinkNotice(
                    succeededNames = batchOutcome?.succeededNames.orEmpty(),
                    failedCount = result.failed,
                    folderName = dest.name,
                )?.asString(ctx)
                uiState.outfitNotice = notice
                notice
            },
        ) { onProgress ->
            val batch = host.session.createInventoryLinksBatchAsync(
                requests = InventoryActionLogic.buildLinkBatchRequests(linkableItems),
                targetFolderId = dest.id,
            )
            onProgress(linkableItems.size, linkableItems.size)
            val adapted = InventoryActionLogic.adaptLinkBatchResult(batch) { request, cause ->
                val fallback = ctx.getString(R.string.social_inventory_action_failed, "create link")
                val reason = cause?.toUserFacingError(ctx, fallbackMessage = fallback) ?: fallback
                "${request.name}: $reason"
            }
            batchOutcome = adapted
            adapted.bulkResult
        }
    }

    fun moveSingleTargetToOtherPane(target: InventoryTarget, destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        if (!InventoryActionLogic.crossPaneEligibilityFor(inv, target, dest.id).canMove) return
        val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
        val previousParentId = when (target) {
            is InventoryTarget.Folder -> target.folder.parentId
            is InventoryTarget.Item -> target.item.parentId
        }
        if (previousParentId == dest.id) return
        val movedEntry = previousParentId?.let { prevParent ->
            InventoryUndoCommand.MovedEntry(
                id = when (target) {
                    is InventoryTarget.Folder -> target.folder.id
                    is InventoryTarget.Item -> target.item.id
                },
                isFolder = target is InventoryTarget.Folder,
                name = target.name,
                previousParentId = prevParent,
            )
        }
        val moveBlock: suspend () -> Unit = {
            when (target) {
                is InventoryTarget.Folder -> host.session.moveInventoryFolderAsync(target.folder.id, dest.id)
                is InventoryTarget.Item -> host.session.moveInventoryItemAsync(target.item.id, dest.id)
            }
        }
        if (movedEntry != null) {
            val snackMessage = ctx.getString(
                R.string.inventory_undo_moved,
                LocaleFormatters.isolateBidi(target.name),
            )
            runReversibleMutation(
                "move",
                InventoryUndoCommand.Move(
                    entries = listOf(movedEntry),
                    destinationFolderId = dest.id,
                    destinationName = destName,
                ),
                snackMessage,
                moveBlock,
            )
        } else {
            runMutation("move", moveBlock)
        }
    }

    fun copySingleItemToOtherPane(item: InventoryItem, destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        if (!InventoryActionLogic.crossPaneEligibilityFor(inv, InventoryTarget.Item(item), dest.id).canCopy) return
        val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
        runMutation("copy") {
            host.session.copyInventoryItemAsync(item.id, dest.id)
            uiState.outfitNotice = ctx.getString(R.string.social_info_notice_copied_item, item.name, destName)
        }
    }

    fun linkSingleItemToOtherPane(item: InventoryItem, destTarget: InventoryOtherPaneTarget) {
        if (uiState.mutationBusy || !isConnected || inventoryLocked) return
        val dest = destTarget.folder
        if (!InventoryActionLogic.crossPaneEligibilityFor(inv, InventoryTarget.Item(item), dest.id).canLink) return
        val destName = dest.name.ifBlank { ctx.getString(R.string.social_info_my_inventory) }
        runMutation("create link") {
            host.session.createInventoryLinkAsync(item.id, dest.id)
            uiState.outfitNotice = ctx.getString(R.string.social_info_notice_created_link, item.name, destName)
        }
    }

    fun pasteClipboardIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardIntoFolder(
        host,
        ctx,
        folder,
        ::runMutation,
        { uiState.outfitNotice = it },
        { uiState.error = it },
    ) { uiState.bulkFailureDetails = it }

    fun pasteClipboardLinkIntoFolder(folder: InventoryFolder) = pasteInventoryClipboardLinkIntoFolder(
        host,
        ctx,
        folder,
        ::runMutation,
        { uiState.outfitNotice = it },
        { uiState.error = it },
    ) { uiState.bulkFailureDetails = it }
}

@Composable
internal fun rememberInventoryScreenActionRunners(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    uiScope: CoroutineScope,
    snack: SnackbarHostState,
    inv: InventoryState,
    selectedTargets: List<InventoryTarget>,
    isConnected: Boolean,
    inventoryLocked: Boolean,
): InventoryScreenActionRunners {
    val undoExecutor = remember(host.session) {
        ViewerSessionInventoryUndoExecutor(host.session)
    }
    val undoActionLabel = stringResource(R.string.shell_undo_action)
    val undoTargetMissingMsg = stringResource(R.string.inventory_undo_target_missing)
    val redoTargetMissingMsg = stringResource(R.string.inventory_redo_target_missing)
    val bulkVerbMoving = stringResource(R.string.inventory_bulk_verb_moving)
    val bulkPastMoved = stringResource(R.string.inventory_bulk_past_moved)
    val bulkVerbCopying = stringResource(R.string.inventory_bulk_verb_copying)
    val bulkPastCopied = stringResource(R.string.inventory_bulk_past_copied)
    val bulkVerbLinking = stringResource(R.string.inventory_bulk_verb_linking)
    val bulkPastLinked = stringResource(R.string.inventory_bulk_past_linked)
    return InventoryScreenActionRunners(
        host = host,
        ctx = ctx,
        uiState = uiState,
        uiScope = uiScope,
        snack = snack,
        inv = inv,
        selectedTargets = selectedTargets,
        isConnected = isConnected,
        inventoryLocked = inventoryLocked,
        undoExecutor = undoExecutor,
        undoActionLabel = undoActionLabel,
        undoTargetMissingMsg = undoTargetMissingMsg,
        redoTargetMissingMsg = redoTargetMissingMsg,
        bulkVerbMoving = bulkVerbMoving,
        bulkPastMoved = bulkPastMoved,
        bulkVerbCopying = bulkVerbCopying,
        bulkPastCopied = bulkPastCopied,
        bulkVerbLinking = bulkVerbLinking,
        bulkPastLinked = bulkPastLinked,
    )
}
