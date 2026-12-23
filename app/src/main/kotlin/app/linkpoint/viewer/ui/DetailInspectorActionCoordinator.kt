package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Visual tone for inline status banners displayed by [DetailInspectorActionCoordinator]. */
internal enum class DetailInspectorStatusTone {
    INFO,
    SUCCESS,
    ERROR,
}

/** Inline status banner model displayed inside [NonWorldDetailSidePane]. */
@Immutable
internal data class DetailInspectorBanner(
    val message: String,
    val tone: DetailInspectorStatusTone,
    val undoLabel: String? = null,
    val onUndo: (() -> Unit)? = null,
    val clearOnNullSelection: Boolean = true,
    val preserveAcrossNextSelectionChange: Boolean = false,
)

/** Pending destructive confirmation dialog request managed by [DetailInspectorActionCoordinator]. */
internal data class DetailInspectorConfirmation(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val dismissLabel: String? = null,
    val confirmTestTag: String = "confirm_destructive_confirm",
    val dismissTestTag: String = "confirm_destructive_dismiss",
    val onConfirm: () -> Unit,
)

/**
 * Shared action coordinator hosted by [NonWorldDetailSidePane] for all split detail inspectors.
 *
 * Centralizes destructive confirmation dialogs, polite live-region inline status banners, and
 * [showUndoSnackbar] dispatch (with automatic inline fallback when [LocalSnackbarHostState] is
 * absent in standalone previews or unit tests).
 */
@Stable
internal class DetailInspectorActionCoordinator(
    snackbarHostState: SnackbarHostState?,
    val scope: CoroutineScope,
) {
    internal var snackbarHostState: SnackbarHostState? = snackbarHostState

    var statusBanner: DetailInspectorBanner? by mutableStateOf(null)
        private set

    var pendingConfirmation: DetailInspectorConfirmation? by mutableStateOf(null)
        private set

    private var undoSnackbarJob: Job? = null

    fun showStatus(
        message: String,
        tone: DetailInspectorStatusTone = DetailInspectorStatusTone.INFO,
        clearOnNullSelection: Boolean = true,
        preserveAcrossNextSelectionChange: Boolean = false,
    ) {
        if (message.isBlank()) return
        statusBanner = DetailInspectorBanner(
            message = message,
            tone = tone,
            clearOnNullSelection = clearOnNullSelection,
            preserveAcrossNextSelectionChange = preserveAcrossNextSelectionChange,
        )
    }

    fun showError(
        message: String,
        clearOnNullSelection: Boolean = true,
    ) {
        showStatus(
            message = message,
            tone = DetailInspectorStatusTone.ERROR,
            clearOnNullSelection = clearOnNullSelection,
        )
    }

    fun showOutcome(
        message: String,
        isError: Boolean,
        clearOnNullSelection: Boolean = true,
    ) {
        showStatus(
            message = message,
            tone = if (isError) DetailInspectorStatusTone.ERROR else DetailInspectorStatusTone.SUCCESS,
            clearOnNullSelection = clearOnNullSelection,
        )
    }

    fun showUndo(
        message: String,
        undoLabel: String,
        clearOnNullSelection: Boolean = true,
        onUndo: () -> Unit,
    ) {
        if (message.isBlank()) return
        val hostSnack = snackbarHostState
        if (hostSnack != null) {
            statusBanner = DetailInspectorBanner(
                message = message,
                tone = DetailInspectorStatusTone.INFO,
                clearOnNullSelection = clearOnNullSelection,
            )
            undoSnackbarJob?.cancel()
            undoSnackbarJob = scope.launch {
                try {
                    val _ = showUndoSnackbar(
                        hostState = hostSnack,
                        message = message,
                        undoLabel = undoLabel,
                        onUndo = onUndo,
                    )
                } catch (e: CancellationException) {
                    throw e
                }
            }
        } else {
            statusBanner = DetailInspectorBanner(
                message = message,
                tone = DetailInspectorStatusTone.INFO,
                undoLabel = undoLabel,
                onUndo = {
                    statusBanner = null
                    onUndo()
                },
                clearOnNullSelection = clearOnNullSelection,
            )
        }
    }

    fun requestConfirmation(confirmation: DetailInspectorConfirmation) {
        pendingConfirmation = confirmation
    }

    fun dismissConfirmation() {
        pendingConfirmation = null
    }

    fun confirmPending() {
        val current = pendingConfirmation ?: return
        pendingConfirmation = null
        current.onConfirm()
    }

    fun clearBanner() {
        statusBanner = null
    }

    fun onDestinationChanged() {
        pendingConfirmation = null
        statusBanner = null
    }

    fun onSelectionChanged(selectionKey: Any?) {
        pendingConfirmation = null
        val current = statusBanner ?: return
        if (current.preserveAcrossNextSelectionChange) {
            statusBanner = current.copy(preserveAcrossNextSelectionChange = false)
            return
        }
        if (selectionKey != null || current.clearOnNullSelection) {
            statusBanner = null
        }
    }
}

internal val LocalDetailInspectorActionCoordinator =
    staticCompositionLocalOf<DetailInspectorActionCoordinator?> { null }

@Composable
internal fun rememberDetailInspectorActionCoordinator(
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    scope: CoroutineScope = rememberCoroutineScope(),
): DetailInspectorActionCoordinator {
    val coordinator = remember(scope) {
        DetailInspectorActionCoordinator(
            snackbarHostState = snackbarHostState,
            scope = scope,
        )
    }
    coordinator.snackbarHostState = snackbarHostState
    return coordinator
}

@Composable
internal fun rememberCurrentDetailInspectorActionCoordinator(): DetailInspectorActionCoordinator {
    val existing = LocalDetailInspectorActionCoordinator.current
    if (existing != null) return existing
    return rememberDetailInspectorActionCoordinator()
}

@Composable
internal fun DetailInspectorStatusBannerHost(
    coordinator: DetailInspectorActionCoordinator,
    modifier: Modifier = Modifier,
) {
    val banner = coordinator.statusBanner ?: return
    val (badgeTone, icon) = when (banner.tone) {
        DetailInspectorStatusTone.ERROR -> StatusBadgeTone.ERROR to Icons.Filled.ErrorOutline
        DetailInspectorStatusTone.SUCCESS -> StatusBadgeTone.POSITIVE to Icons.Filled.CheckCircle
        DetailInspectorStatusTone.INFO -> StatusBadgeTone.PRIMARY to LinkpointIcons.Status.Info
    }
    val undoLabel = banner.undoLabel
    val onUndo = banner.onUndo
    ThemedInlineStatusBanner(
        message = banner.message,
        tone = badgeTone,
        icon = icon,
        liveRegionMode = LiveRegionMode.Polite,
        trailingAction = if (undoLabel != null && onUndo != null) {
            {
                ThemedButton(
                    onClick = onUndo,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_inspector_status_undo"),
                ) {
                    Text(undoLabel)
                }
            }
        } else {
            null
        },
        modifier = modifier.testTag("detail_inspector_status_banner"),
    )
}

@Composable
internal fun DetailInspectorConfirmationDialogHost(
    coordinator: DetailInspectorActionCoordinator,
) {
    val confirmation = coordinator.pendingConfirmation ?: return
    if (confirmation.dismissLabel != null) {
        ConfirmDestructiveDialog(
            title = confirmation.title,
            message = confirmation.message,
            confirmLabel = confirmation.confirmLabel,
            dismissLabel = confirmation.dismissLabel,
            confirmTestTag = confirmation.confirmTestTag,
            dismissTestTag = confirmation.dismissTestTag,
            onConfirm = { coordinator.confirmPending() },
            onDismiss = { coordinator.dismissConfirmation() },
        )
    } else {
        ConfirmDestructiveDialog(
            title = confirmation.title,
            message = confirmation.message,
            confirmLabel = confirmation.confirmLabel,
            confirmTestTag = confirmation.confirmTestTag,
            dismissTestTag = confirmation.dismissTestTag,
            onConfirm = { coordinator.confirmPending() },
            onDismiss = { coordinator.dismissConfirmation() },
        )
    }
}
