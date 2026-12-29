package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.inventory.InventoryUndoOutcome
import app.linkpoint.viewer.R

internal data class InventoryUndoFailureFeedback(
    val message: String,
    val failureDetails: List<String>,
)

internal fun formatUndoAppliedMessage(
    context: Context,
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
            fallbackMessage = context.getString(R.string.social_inventory_action_failed, fallbackLabel),
        )
    return InventoryUndoFailureFeedback(
        message = message,
        failureDetails = failureDetails,
    )
}
