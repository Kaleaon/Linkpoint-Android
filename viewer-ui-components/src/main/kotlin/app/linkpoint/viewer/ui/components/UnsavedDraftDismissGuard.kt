package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Reusable dismiss-guard state for multi-field authoring modals ([ThemedDialog] /
 * [ThemedBottomSheet]).
 *
 * Clean drafts (`hasUnsavedChanges == false`) dismiss immediately via [onConfirmDiscard].
 * Dirty drafts (`hasUnsavedChanges == true`) expose [canDismiss] = `false`, intercept
 * scrim taps, Back/Escape presses, swipe-down gestures, and header/footer close actions via
 * [onDismissBlocked] or [requestDismiss], and show [UnsavedDraftDiscardDialog] until the
 * user explicitly chooses to keep editing or discard changes.
 */
@Stable
class UnsavedDraftDismissGuardState internal constructor(
    hasUnsavedChanges: Boolean,
    private val onConfirmDiscard: () -> Unit,
) {
    var hasUnsavedChanges: Boolean by mutableStateOf(hasUnsavedChanges)
        internal set

    var showDiscardDialog: Boolean by mutableStateOf(false)
        internal set

    val canDismiss: Boolean
        get() = !hasUnsavedChanges

    fun requestDismiss() {
        if (hasUnsavedChanges) {
            showDiscardDialog = true
        } else {
            onConfirmDiscard()
        }
    }

    fun onDismissBlocked() {
        if (hasUnsavedChanges) {
            showDiscardDialog = true
        }
    }

    fun keepEditing() {
        showDiscardDialog = false
    }

    fun confirmDiscard() {
        showDiscardDialog = false
        onConfirmDiscard()
    }
}

/**
 * Remembers an [UnsavedDraftDismissGuardState] synchronized with [hasUnsavedChanges].
 *
 * Wire the returned state directly into [ThemedDialog] or [ThemedBottomSheet]:
 * - `onDismissRequest = guard::requestDismiss`
 * - `canDismiss = guard.canDismiss`
 * - `onDismissBlocked = guard::onDismissBlocked`
 * - Render [UnsavedDraftDiscardDialog] alongside the modal.
 */
@Composable
fun rememberUnsavedDraftDismissGuard(
    hasUnsavedChanges: Boolean,
    onConfirmDiscard: () -> Unit,
    key: Any? = Unit,
): UnsavedDraftDismissGuardState {
    val currentOnConfirmDiscard by rememberUpdatedState(onConfirmDiscard)
    val state = remember(key) {
        UnsavedDraftDismissGuardState(
            hasUnsavedChanges = hasUnsavedChanges,
            onConfirmDiscard = { currentOnConfirmDiscard() },
        )
    }
    state.hasUnsavedChanges = hasUnsavedChanges
    if (!hasUnsavedChanges && state.showDiscardDialog) {
        state.showDiscardDialog = false
    }
    return state
}

/**
 * Renders [ConfirmDiscardChangesDialog] whenever [state.showDiscardDialog] is `true`.
 */
@Composable
fun UnsavedDraftDiscardDialog(
    state: UnsavedDraftDismissGuardState,
    title: String = stringResource(UiComponentsR.string.form_discard_changes_title),
    message: String = stringResource(UiComponentsR.string.form_discard_changes_body),
    discardLabel: String = stringResource(UiComponentsR.string.form_discard_changes_confirm),
    keepEditingLabel: String = stringResource(UiComponentsR.string.form_discard_changes_keep_editing),
    discardTestTag: String = "form_discard_confirm",
    keepEditingTestTag: String = "form_discard_keep_editing",
) {
    if (state.showDiscardDialog) {
        ConfirmDiscardChangesDialog(
            onDiscard = state::confirmDiscard,
            onKeepEditing = state::keepEditing,
            title = title,
            message = message,
            discardLabel = discardLabel,
            keepEditingLabel = keepEditingLabel,
            discardTestTag = discardTestTag,
            keepEditingTestTag = keepEditingTestTag,
        )
    }
}
