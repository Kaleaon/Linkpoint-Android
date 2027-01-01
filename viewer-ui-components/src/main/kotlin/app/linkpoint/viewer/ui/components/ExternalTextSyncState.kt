package app.linkpoint.viewer.ui.components

private const val MAX_PENDING_TEXT_DISPATCHES = 32

/**
 * Tracks in-flight local text dispatches against asynchronous external text emissions so
 * Compose text fields backed by local [androidx.compose.ui.text.input.TextFieldValue] state
 * ignore stale echoes of their own edits (including blank-draft prunes from `ChatDraftStore`)
 * while still accepting genuine external edits and clears.
 */
class ExternalTextSyncState(
    var lastObservedExternalText: String,
    var lastDispatchedText: String? = null,
    val pendingDispatches: ArrayDeque<String> = ArrayDeque(),
) {
    fun recordDispatch(dispatched: String) {
        lastDispatchedText = dispatched
        if (pendingDispatches.lastOrNull() != dispatched) {
            if (pendingDispatches.size >= MAX_PENDING_TEXT_DISPATCHES) {
                val _ = pendingDispatches.removeFirst()
            }
            pendingDispatches.addLast(dispatched)
        }
    }

    fun consumeInFlightMatch(externalText: String): Boolean {
        val matchIndex = pendingDispatches.indexOf(externalText)
        if (matchIndex < 0) return false
        repeat(matchIndex + 1) {
            val _ = pendingDispatches.removeFirst()
        }
        return true
    }

    fun consumeBlankEcho(activeBlankText: String) {
        while (pendingDispatches.isNotEmpty() && pendingDispatches.first() != activeBlankText) {
            val _ = pendingDispatches.removeFirst()
        }
        if (pendingDispatches.firstOrNull() == activeBlankText) {
            val _ = pendingDispatches.removeFirst()
        }
    }

    fun clearPending() {
        lastDispatchedText = null
        pendingDispatches.clear()
    }

    /**
     * Reconciles [externalText] against [currentLocalText] and the pending dispatch queue.
     *
     * Returns `true` when [externalText] is a genuine external update that should replace the
     * local text field value (and clears pending dispatches), or `false` when [externalText] is
     * unchanged, matches an in-flight local dispatch, or is an empty echo of an active
     * whitespace-only draft pruned by `ChatDraftStore`.
     */
    fun reconcileExternalText(
        externalText: String,
        currentLocalText: String,
    ): Boolean {
        if (externalText == lastObservedExternalText) return false
        lastObservedExternalText = externalText
        val isInFlightEcho = consumeInFlightMatch(externalText)
        val isBlankDraftEcho = externalText.isEmpty() &&
            currentLocalText.isBlank() &&
            currentLocalText == lastDispatchedText
        if (isBlankDraftEcho) {
            consumeBlankEcho(currentLocalText)
            return false
        }
        if (!isInFlightEcho && currentLocalText != externalText) {
            clearPending()
            return true
        }
        return false
    }
}
