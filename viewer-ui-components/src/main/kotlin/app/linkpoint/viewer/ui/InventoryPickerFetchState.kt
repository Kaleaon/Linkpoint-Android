package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import kotlinx.coroutines.CancellationException

/**
 * Shared Compose fetch-state holder for inventory pickers performing single-folder or
 * multi-folder fetches.
 *
 * Tracks active loading, user-facing localized error copy (mapped through
 * [Throwable.toUserFacingError] with [ViewerResourceBridge.stringResByName("inventory_share_picker_folder_load_failed", "Could not load folder contents. Try again.")]
 * as the default fallback), and a monotonic retry/refresh nonce while always propagating
 * [CancellationException].
 */
@Stable
class InventoryPickerFetchState {
    var isLoading: Boolean by mutableStateOf(false)
        private set

    var errorMessage: String? by mutableStateOf(null)
        private set

    var retryNonce: Int by mutableIntStateOf(0)
        private set

    private var handledRetryNonce: Int = 0

    /**
     * Returns `true` if [retry] has been triggered since the previous call and marks the
     * current [retryNonce] as handled.
     */
    fun consumeManualRefresh(): Boolean {
        val isManual = retryNonce != handledRetryNonce
        handledRetryNonce = retryNonce
        return isManual
    }

    /** Clears any active error message and requests a fresh fetch attempt. */
    fun retry() {
        errorMessage = null
        retryNonce++
    }

    /** Clears any active error message without changing [isLoading] or [retryNonce]. */
    fun clearError() {
        errorMessage = null
    }

    /** Resets both [isLoading] and [errorMessage] (for example when RLVa locks inventory). */
    fun clearAll() {
        isLoading = false
        errorMessage = null
    }

    /**
     * Executes [block] while updating [isLoading] and [errorMessage].
     *
     * Returns `true` when [block] completes normally, `false` when a non-cancellation
     * [Exception] is caught and mapped into [errorMessage], and rethrows
     * [CancellationException].
     */
    suspend fun runFetch(
        context: Context,
        @StringRes fallbackErrorResId: Int = ViewerResourceBridge.stringResByName("inventory_share_picker_folder_load_failed", "Could not load folder contents. Try again."),
        logTag: String = "InventoryPickerFetch",
        block: suspend () -> Unit,
    ): Boolean {
        isLoading = true
        errorMessage = null
        return try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = e.toUserFacingError(
                context = context,
                fallbackResId = fallbackErrorResId,
                logTag = logTag,
            )
            false
        } finally {
            isLoading = false
        }
    }
}

/**
 * Remembers an [InventoryPickerFetchState] scoped to [keys] (for example personal vs. Library
 * root or picker asset type) so switching scope automatically clears stale fetch errors.
 */
@Composable
fun rememberInventoryPickerFetchState(
    vararg keys: Any?,
): InventoryPickerFetchState = remember(*keys) { InventoryPickerFetchState() }

/**
 * Renders a [LinkpointInlineStatusBanner] with [AsyncActionFeedback.Error] and an optional
 * retry control whenever [fetchState] has an active error and is not currently loading.
 */
@Composable
fun InventoryPickerFetchErrorBanner(
    fetchState: InventoryPickerFetchState,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onRetry: (() -> Unit)? = { fetchState.retry() },
    testTag: String? = null,
) {
    val activeError = fetchState.errorMessage?.takeIf { visible && !fetchState.isLoading }
    if (activeError != null) {
        LinkpointInlineStatusBanner(
            feedback = AsyncActionFeedback.Error(activeError),
            modifier = modifier,
            onRetry = onRetry,
            testTag = testTag,
        )
    }
}
