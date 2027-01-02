package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@IgnorableReturnValue
fun launchInventoryMutation(
    ctx: Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    actionLabel: String,
    isConnected: () -> Boolean = { true },
    onSuccess: (() -> Unit)? = null,
    block: suspend () -> Unit,
): Job? {
    with(uiState) {
        if (!isConnected() || mutationBusy || !uiScope.isActive) return null
        mutationBusy = true
        error = null
        canRetryInventoryLoad = false
        lastFailedRefreshFolderId = null
        val entered = AtomicBoolean(false)
        var launchedJob: Job? = null
        try {
            val job = uiScope.launch {
                entered.set(true)
                var succeeded = false
                try {
                    block()
                    succeeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(FeatureInventoryR.string.social_inventory_action_failed, actionLabel))
                } finally {
                    mutationBusy = false
                }
                if (succeeded) {
                    onSuccess?.invoke()
                }
            }
            launchedJob = job
            val _ = job.invokeOnCompletion {
                if (!entered.get()) {
                    mutationBusy = false
                }
            }
        } finally {
            if (launchedJob == null) {
                mutationBusy = false
            }
        }
        return launchedJob
    }
}

fun launchBulkInventoryOperation(
    ctx: Context,
    uiScope: CoroutineScope,
    uiState: InventoryUiState,
    snack: SnackbarHostState,
    totalCount: Int,
    verb: String,
    pastTense: String,
    isConnected: () -> Boolean = { true },
    syncSelection: Boolean = true,
    undoLabel: String? = null,
    buildUndoCommand: ((BulkInventoryResult) -> InventoryUndoCommand?)? = null,
    onRecordUndoCommand: ((InventoryUndoCommand) -> Unit)? = null,
    onUndoAction: (() -> Unit)? = null,
    routeSingleTotalFailureToErrorBanner: Boolean = false,
    onResult: ((BulkInventoryResult) -> String?)? = null,
    block: suspend (onProgress: (Int, Int) -> Unit) -> BulkInventoryResult,
) {
    with(uiState) {
        if (!isConnected() || mutationBusy || !uiScope.isActive) return
        mutationBusy = true
        bulkActionVerb = verb
        bulkProgress = 0 to totalCount
        bulkFailureDetails = emptyList()
        error = null
        canRetryInventoryLoad = false
        lastFailedRefreshFolderId = null
        var launched = false
        try {
            val _ = uiScope.launch {
                var completionSummary: String? = null
                var undoRecorded = false
                var failureMessage: String? = null
                try {
                    val result = block { done, total ->
                        bulkProgress = done to total
                    }
                    selectionState = InventoryActionLogic.resolveSelectionAfterBulkOperation(
                        selectionState = selectionState,
                        result = result,
                        syncSelection = syncSelection,
                    )
                    if (result.hasFailures) {
                        val details = InventoryActionLogic.formatBulkFailureDetails(ctx, result)
                            .filter { it.isNotBlank() }
                            .distinct()
                        if (routeSingleTotalFailureToErrorBanner && result.succeeded == 0 && result.failed == 1 && details.size == 1) {
                            bulkFailureDetails = emptyList()
                            error = details.single()
                        } else if (routeSingleTotalFailureToErrorBanner && result.succeeded == 0 && details.isEmpty()) {
                            bulkFailureDetails = emptyList()
                            error = ctx.getString(FeatureInventoryR.string.social_inventory_complete_failed, verb)
                        } else {
                            bulkFailureDetails = details
                        }
                    }
                    val undoCommand = if (result.succeeded > 0) buildUndoCommand?.invoke(result) else null
                    if (undoCommand != null && onRecordUndoCommand != null) {
                        onRecordUndoCommand(undoCommand)
                        undoRecorded = true
                    }
                    completionSummary = onResult?.invoke(result)
                        ?: InventoryActionLogic.formatBulkActionSummary(
                            actionPastTense = pastTense,
                            succeeded = result.succeeded,
                            failed = result.failed,
                        ).asString(ctx)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.toUserFacingError(ctx, fallbackMessage = ctx.getString(FeatureInventoryR.string.social_inventory_complete_failed, verb))
                    error = msg
                    failureMessage = msg
                } finally {
                    bulkProgress = null
                    bulkActionVerb = null
                    mutationBusy = false
                }
                val summary = completionSummary
                val failure = failureMessage
                if (summary != null) {
                    if (undoRecorded && onUndoAction != null) {
                        val _ = showUndoSnackbar(
                            hostState = snack,
                            message = summary,
                            undoLabel = undoLabel,
                            onUndo = onUndoAction,
                        )
                    } else {
                        snack.currentSnackbarData?.dismiss()
                        val _ = snack.showSnackbar(
                            message = summary,
                            duration = SnackbarDuration.Short,
                        )
                    }
                } else if (failure != null) {
                    snack.currentSnackbarData?.dismiss()
                    val _ = snack.showSnackbar(
                        message = failure,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
            launched = true
        } finally {
            if (!launched) {
                bulkProgress = null
                bulkActionVerb = null
                mutationBusy = false
            }
        }
    }
}
