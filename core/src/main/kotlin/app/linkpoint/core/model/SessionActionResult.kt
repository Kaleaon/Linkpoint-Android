package app.linkpoint.core.model

/**
 * Typed outcome for core session actions (instant messages, teleports, object rename, and object
 * transform) so callers can distinguish executed actions from RLVa-blocked or skipped no-ops.
 */
sealed interface SessionActionResult {
    val isExecuted: Boolean get() = this is Executed
    val isBlockedByRlva: Boolean get() = this is BlockedByRlva

    data object Executed : SessionActionResult

    data class BlockedByRlva(
        val reason: String,
        val typedReason: SessionNoticeReason? = null,
    ) : SessionActionResult

    data class Skipped(
        val reason: String,
    ) : SessionActionResult
}
