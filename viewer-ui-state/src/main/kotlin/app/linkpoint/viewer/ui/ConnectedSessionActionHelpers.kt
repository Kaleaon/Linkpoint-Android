package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.CancellationException

/**
 * Returns true when [ViewerSession] is currently in [ConnectionState.CONNECTED] and safe to
 * dispatch simulator-mutating requests.
 */
fun ViewerSession.isConnected(): Boolean = state.value == ConnectionState.CONNECTED

/**
 * Shared UI-layer safe-dispatch boundary for simulator actions that require an active connection.
 *
 * Checks [ViewerSession.state] before invoking [action] and catches [IllegalStateException] in case
 * the socket transitions to [ConnectionState.RECONNECTING] or [ConnectionState.DISCONNECTED]
 * between the check and the simulator call. Returns `true` when [action] completed without a
 * disconnected error or handled failure, or `false` if skipped/caught (invoking [onDisconnected]
 * with [disconnectedMessage] when provided, or [onFailure] for other non-cancellation failures when
 * provided). When [onFailure] is `null`, non-[IllegalStateException] failures are rethrown.
 */
inline fun runConnectedSessionAction(
    session: ViewerSession,
    disconnectedMessage: String? = null,
    noinline onDisconnected: ((String) -> Unit)? = null,
    noinline onFailure: ((Throwable) -> Unit)? = null,
    action: () -> Unit,
): Boolean {
    if (!session.isConnected()) {
        if (disconnectedMessage != null) {
            onDisconnected?.invoke(disconnectedMessage)
        }
        return false
    }
    val result = runCatching(action)
    val failure = result.exceptionOrNull()
    if (failure is CancellationException) throw failure
    if (failure is IllegalStateException) {
        if (disconnectedMessage != null) {
            onDisconnected?.invoke(disconnectedMessage)
        }
        return false
    }
    if (failure != null) {
        if (onFailure != null) {
            onFailure(failure)
            return false
        }
        throw failure
    }
    return true
}
