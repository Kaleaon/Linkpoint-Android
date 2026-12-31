package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.Context

data class InventoryUndoFailureFeedback(
    val message: String,
    val failureDetails: List<String>,
)

fun formatUndoAppliedMessage(
    context: Context,
    outcome: InventoryUndoOutcome.Applied,
    actionLabel: String,
): String = when {
    outcome.failedCount > 0 && outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            UiComponentsR.plurals.inventory_redo_applied_partial_failed_and_missing
        } else {
            UiComponentsR.plurals.inventory_undo_applied_partial_failed_and_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
        outcome.skippedMissingCount,
    )

    outcome.failedCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            UiComponentsR.plurals.inventory_redo_applied_partial_failed
        } else {
            UiComponentsR.plurals.inventory_undo_applied_partial_failed
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.failedCount,
    )

    outcome.skippedMissingCount > 0 -> context.resources.getQuantityString(
        if (outcome.isRedo) {
            UiComponentsR.plurals.inventory_redo_applied_partial_missing
        } else {
            UiComponentsR.plurals.inventory_undo_applied_partial_missing
        },
        outcome.appliedCount,
        actionLabel,
        outcome.appliedCount,
        outcome.skippedMissingCount,
    )

    else -> context.getString(
        if (outcome.isRedo) UiComponentsR.string.inventory_redo_applied else UiComponentsR.string.inventory_undo_applied,
        actionLabel,
    )
}

fun resolveUndoFailureFeedback(
    context: Context,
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
            fallbackMessage = context.getString(UiComponentsR.string.social_inventory_action_failed, fallbackLabel),
        )
    return InventoryUndoFailureFeedback(
        message = message,
        failureDetails = failureDetails,
    )
}
