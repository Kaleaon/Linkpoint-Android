package app.linkpoint.viewer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** One quick-reply toast currently on screen. */
data class QuickReplyToastItem(
    val coalesceKey: String,
    val kind: QuickReplyToastKind,
    val conversationKey: String,
    val title: String,
    val latestText: String,
    val senderId: String? = null,
    val messageCount: Int = 1,
    val firstShownAtMs: Long,
    val lastShownAtMs: Long,
    val expiresAtMs: Long,
    val replyFocused: Boolean = false,
    val draft: String = "",
    /** Who a quick reply goes to (peer, group, or conference session). */
    val replyTargetId: UUID? = null,
    /**
     * Raw peer name for the reply's history label; never rendered, so
     * an RLVa-gated [title] does not leak the fallback into history.
     */
    val replyPeerName: String? = null,
) {
    /**
     * A toast the resident is actively answering never expires or gets
     * evicted from under them: focus in the reply field, or a typed
     * draft, both pause expiry until the reply is sent or cleared.
     */
    val expiryPaused: Boolean
        get() = replyFocused || draft.isNotBlank()
}

/** Outcome of [QuickReplyToastController.offer]. */
data class QuickReplyToastOfferResult(
    val decision: QuickReplyToastDecision,
    /** The toast now on screen for this conversation, if any. */
    val item: QuickReplyToastItem? = null,
    /** Toast evicted to make room under the visible cap, if any. */
    val evicted: QuickReplyToastItem? = null,
    /**
     * True when the policy said SHOW but every visible toast was being
     * answered, so the new toast was dropped rather than evicting a
     * draft. The message itself is unaffected; only the toast is lost.
     */
    val droppedForProtectedCap: Boolean = false,
)

/**
 * Host state for foreground IM/group quick-reply toasts: the visible
 * list [QuickReplyToastPolicy] decides against, plus expiry, eviction,
 * coalescing, and reply-draft protection.
 *
 * The controller owns no timers. The host renders [items], calls
 * [pruneExpired] when [nextExpiryMs] comes due (or on any tick), and
 * feeds arrivals through [offer] with a context sampled at arrival;
 * the visible-set fields of that context are overridden from the
 * controller's own state so they can never disagree with what is on
 * screen. All entry points are synchronized; arrivals, dismissals,
 * and focus changes may come from different threads.
 */
class QuickReplyToastController {
    private val lock = Any()
    private val _items = MutableStateFlow<List<QuickReplyToastItem>>(emptyList())
    val items: StateFlow<List<QuickReplyToastItem>> = _items.asStateFlow()

    private val lastShownAtByCoalesceKey = HashMap<String, Long>()

    fun offer(
        candidate: QuickReplyToastCandidate,
        title: String,
        text: String,
        context: QuickReplyToastContext,
        replyTargetId: UUID? = null,
        replyPeerName: String? = null,
    ): QuickReplyToastOfferResult = synchronized(lock) {
        pruneExpiredLocked(context.nowMs)
        val current = _items.value
        val decision = QuickReplyToastPolicy.decide(
            candidate,
            context.copy(
                visibleCoalesceKeys = current.mapTo(mutableSetOf()) { it.coalesceKey },
                lastShownAtByCoalesceKey = HashMap(lastShownAtByCoalesceKey),
                visibleToastCount = current.size,
            ),
        )
        when (decision.action) {
            QuickReplyToastAction.SUPPRESS -> QuickReplyToastOfferResult(decision)

            QuickReplyToastAction.COALESCE_INTO_VISIBLE,
            QuickReplyToastAction.SHOW,
            -> presentLocked(candidate, title, text, context.nowMs, decision, replyTargetId, replyPeerName)
        }
    }

    private fun presentLocked(
        candidate: QuickReplyToastCandidate,
        title: String,
        text: String,
        nowMs: Long,
        decision: QuickReplyToastDecision,
        replyTargetId: UUID?,
        replyPeerName: String?,
    ): QuickReplyToastOfferResult {
        val current = _items.value.toMutableList()
        val existingIndex = current.indexOfFirst { it.coalesceKey == decision.coalesceKey }
        if (existingIndex >= 0) {
            // Same conversation already on screen (coalesced, or shown
            // again after the window): fold into that card instead of
            // stacking a duplicate, preserving any draft and focus.
            val existing = current.removeAt(existingIndex)
            val updated = existing.copy(
                title = title.trim().ifBlank { existing.title },
                latestText = text.trim(),
                senderId = candidate.senderId ?: existing.senderId,
                messageCount = existing.messageCount + 1,
                lastShownAtMs = nowMs,
                expiresAtMs = maxOf(existing.expiresAtMs, decision.expiresAtMs),
                replyTargetId = replyTargetId ?: existing.replyTargetId,
                replyPeerName = replyPeerName ?: existing.replyPeerName,
            )
            current.add(updated)
            lastShownAtByCoalesceKey[decision.coalesceKey] = nowMs
            _items.value = current
            return QuickReplyToastOfferResult(decision, item = updated)
        }

        var evicted: QuickReplyToastItem? = null
        if (decision.evictOldestVisible || current.size >= QuickReplyToastPolicy.MAX_VISIBLE_TOASTS) {
            val evictIndex = current.indexOfFirst { !it.expiryPaused }
            if (evictIndex < 0) {
                return QuickReplyToastOfferResult(decision, droppedForProtectedCap = true)
            }
            evicted = current.removeAt(evictIndex)
        }
        val item = QuickReplyToastItem(
            coalesceKey = decision.coalesceKey,
            kind = candidate.kind,
            conversationKey = candidate.conversationKey.trim(),
            title = title.trim(),
            latestText = text.trim(),
            senderId = candidate.senderId,
            firstShownAtMs = nowMs,
            lastShownAtMs = nowMs,
            expiresAtMs = decision.expiresAtMs,
            replyTargetId = replyTargetId,
            replyPeerName = replyPeerName,
        )
        current.add(item)
        lastShownAtByCoalesceKey[decision.coalesceKey] = nowMs
        _items.value = current
        return QuickReplyToastOfferResult(decision, item = item, evicted = evicted)
    }

    /** Removes one toast (manual dismiss or reply sent). True if it was visible. */
    fun dismiss(coalesceKey: String): Boolean = synchronized(lock) {
        val current = _items.value
        val updated = current.filterNot { it.coalesceKey == coalesceKey }
        if (updated.size == current.size) {
            false
        } else {
            _items.value = updated
            true
        }
    }

    /** Drops every toast (logout, disconnect, account switch). */
    fun clear() {
        synchronized(lock) {
            _items.value = emptyList()
            lastShownAtByCoalesceKey.clear()
        }
    }

    fun setReplyFocused(
        coalesceKey: String,
        focused: Boolean,
        nowMs: Long,
    ) {
        synchronized(lock) {
            _items.value = _items.value.map { item ->
                if (item.coalesceKey != coalesceKey) {
                    item
                } else if (focused) {
                    item.copy(replyFocused = true)
                } else {
                    // Leaving the reply field with nothing typed gets a
                    // short grace instead of expiring mid-glance; a
                    // typed draft keeps expiry paused on its own.
                    item.copy(
                        replyFocused = false,
                        expiresAtMs = if (item.draft.isBlank()) {
                            maxOf(item.expiresAtMs, nowMs + UNFOCUS_GRACE_MS)
                        } else {
                            item.expiresAtMs
                        },
                    )
                }
            }
        }
    }

    fun setDraft(
        coalesceKey: String,
        draft: String,
    ) {
        synchronized(lock) {
            _items.value = _items.value.map { item ->
                if (item.coalesceKey == coalesceKey) item.copy(draft = draft) else item
            }
        }
    }

    /** Removes toasts whose expiry has passed and are not being answered. */
    fun pruneExpired(nowMs: Long): List<QuickReplyToastItem> = synchronized(lock) {
        pruneExpiredLocked(nowMs)
    }

    private fun pruneExpiredLocked(nowMs: Long): List<QuickReplyToastItem> {
        val current = _items.value
        val (expired, kept) = current.partition { !it.expiryPaused && it.expiresAtMs <= nowMs }
        if (expired.isNotEmpty()) {
            _items.value = kept
        }
        val visibleKeys = kept.mapTo(mutableSetOf()) { it.coalesceKey }
        val iter = lastShownAtByCoalesceKey.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in visibleKeys &&
                nowMs - entry.value >= QuickReplyToastPolicy.COALESCE_WINDOW_MS
            ) {
                iter.remove()
            }
        }
        return expired
    }

    /** When the next unprotected toast expires, or null if none will. */
    fun nextExpiryMs(): Long? = synchronized(lock) {
        _items.value.filterNot { it.expiryPaused }.minOfOrNull { it.expiresAtMs }
    }

    companion object {
        /** Grace after leaving an empty reply field before expiry bites. */
        const val UNFOCUS_GRACE_MS = 3_000L
    }
}
