package app.linkpoint.viewer.ui.components

import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.dispatchComposeKeyEvent

/**
 * Resolves the active modal window's `OnBackPressedDispatcherOwner` from the current [LocalView]
 * view tree and provides it via [LocalOnBackPressedDispatcherOwner] so child `BackHandler` and
 * `PredictiveBackHandler` callbacks register on the modal window rather than the host activity.
 *
 * Passes the resolved modal window's [OnBackPressedDispatcher] (or `null` when the view tree does
 * not expose one) to [content] so hardware `Key.Back` dispatch can query and invoke enabled child
 * callbacks before falling back to modal dismissal.
 */
@Composable
fun ProvideModalBackPressedDispatcherOwner(
    content: @Composable (backDispatcher: OnBackPressedDispatcher?) -> Unit,
) {
    val modalBackOwner = LocalView.current.findViewTreeOnBackPressedDispatcherOwner()
    val modalBackDispatcher = modalBackOwner?.onBackPressedDispatcher
    if (modalBackOwner != null) {
        CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides modalBackOwner) {
            content(modalBackDispatcher)
        }
    } else {
        content(null)
    }
}

/**
 * Shared back-or-dismiss dispatch used by both hardware `Key.Back` and default modal right soft
 * keys so they follow the exact same precedence:
 * 1. Optional caller [onBackOverride].
 * 2. Enabled child `BackHandler` / `PredictiveBackHandler` callbacks on [backDispatcher].
 * 3. Fallback modal dismissal via [onDismiss] when [canDismissOnBack] is `true`.
 */
fun dispatchModalBackOrDismiss(
    backDispatcher: OnBackPressedDispatcher?,
    canDismissOnBack: Boolean,
    onDismiss: () -> Unit,
    onBackOverride: (() -> Boolean)? = null,
): Boolean = when {
    onBackOverride?.invoke() == true -> true

    backDispatcher?.hasEnabledCallbacks() == true -> {
        backDispatcher.onBackPressed()
        true
    }

    canDismissOnBack -> {
        onDismiss()
        true
    }

    else -> false
}

/**
 * Shared hardware key-event dispatcher for modal containers ([AccessibleModalOverlayHost],
 * [ThemedModalDialog], [ThemedDialog], [ThemedAlertDialog], and [ThemedBottomSheet]).
 *
 * Preserves the priority order:
 * 1. Soft-key dispatch ([SoftKeyHost.dispatchComposeKeyEvent]).
 * 2. D-pad capture exit ([DpadCaptureCoordinator.tryExitActiveCapture]).
 * 3. Hardware `Key.Back` `KeyDown`:
 *    a. Optional caller [onBackOverride].
 *    b. Enabled child `BackHandler` / `PredictiveBackHandler` callbacks on [backDispatcher].
 *    c. Fallback modal dismissal via [onDismiss] when [canDismissOnBack] is `true`.
 * 4. Hardware `Key.Escape` `KeyDown` via [shouldDismissOnEscape], bypassing child back stacks.
 */
fun dispatchModalPreviewKeyEvent(
    keyEvent: KeyEvent,
    softKeyRegistry: SoftKeyHost?,
    focusedView: View?,
    isImeVisible: Boolean,
    dpadCaptureCoordinator: DpadCaptureCoordinator?,
    backDispatcher: OnBackPressedDispatcher?,
    canDismissOnBack: Boolean,
    shouldDismissOnEscape: (Key, KeyEventType) -> Boolean,
    onDismiss: () -> Unit,
    onBackOverride: (() -> Boolean)? = null,
): Boolean = when {
    softKeyRegistry?.dispatchComposeKeyEvent(
        keyEvent,
        focusedView = focusedView,
        isImeVisible = isImeVisible,
    ) == true -> true

    isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
        dpadCaptureCoordinator?.tryExitActiveCapture() == true -> true

    keyEvent.key == Key.Back && keyEvent.type == KeyEventType.KeyDown -> dispatchModalBackOrDismiss(
        backDispatcher = backDispatcher,
        canDismissOnBack = canDismissOnBack,
        onDismiss = onDismiss,
        onBackOverride = onBackOverride,
    )

    shouldDismissOnEscape(keyEvent.key, keyEvent.type) -> {
        onDismiss()
        true
    }

    else -> false
}
