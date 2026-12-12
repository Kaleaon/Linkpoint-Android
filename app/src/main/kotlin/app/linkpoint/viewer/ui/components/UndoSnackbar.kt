package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Default 5-second Undo window for local state resets and reversible removals. */
const val UNDO_SNACKBAR_TIMEOUT_MS: Long = 5_000L

/**
 * Shell-level [SnackbarHostState] provided by `Root` so Undo snackbars survive
 * recompositions and empty-state transitions within child screens.
 */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

/**
 * Displays a [Snackbar] with an `Undo` action that automatically dismisses after
 * [timeoutMs] (default 5 seconds). If the user taps `Undo` before dismissal, [onUndo]
 * is invoked and this function returns `true`.
 */
suspend fun showUndoSnackbar(
    hostState: SnackbarHostState,
    message: String,
    undoLabel: String = "Undo",
    timeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    onUndo: () -> Unit,
): Boolean =
    coroutineScope {
        hostState.currentSnackbarData?.dismiss()
        val dismissJob =
            launch {
                delay(timeoutMs)
                hostState.currentSnackbarData?.dismiss()
            }
        try {
            val result =
                hostState.showSnackbar(
                    message = message,
                    actionLabel = undoLabel,
                    withDismissAction = false,
                    duration = SnackbarDuration.Indefinite,
                )
            dismissJob.cancel()
            if (result == SnackbarResult.ActionPerformed) {
                onUndo()
                true
            } else {
                false
            }
        } catch (e: CancellationException) {
            dismissJob.cancel()
            throw e
        } finally {
            dismissJob.cancel()
        }
    }

/**
 * Linkpoint [SnackbarHost] whose action button enforces a minimum 48dp touch height
 * for thumb-zone ergonomics across mobile shells.
 */
@Composable
fun LinkpointSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { data ->
        val actionLabel = data.visuals.actionLabel
        Snackbar(
            modifier = Modifier.padding(12.dp),
            action =
                if (actionLabel != null) {
                    {
                        TextButton(
                            onClick = { data.performAction() },
                            modifier =
                                Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("undo_snackbar_action"),
                        ) {
                            Text(
                                text = actionLabel,
                                color = MaterialTheme.colorScheme.inversePrimary,
                            )
                        }
                    }
                } else {
                    null
                },
        ) {
            Text(data.visuals.message)
        }
    }
}
