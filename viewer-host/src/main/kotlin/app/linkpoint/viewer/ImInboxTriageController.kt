package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.ImInboxTriageSnapshot
import app.linkpoint.viewer.data.ImInboxTriageStore
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Account-scoped controller owning persisted IM thread pins, timed snooze reminders, and message
 * bookmarks for the active resident account.
 *
 * Isolates all records by canonical account scope, clears active in-memory state on logout or
 * account switch, schedules/cancels local snooze alarms via [ImSnoozeReminderScheduler], and
 * wakes snoozed threads early when a new incoming IM arrives from that peer.
 */
class ImInboxTriageController(
    private val appContext: Context,
    private val store: ImInboxTriageStore = ImSnoozeReminderScheduler.defaultStore(appContext),
    private val clock: () -> Long = System::currentTimeMillis,
    private val scheduleAlarm: (Context, ImThreadSnooze, Long) -> Boolean = { ctx, snooze, nowMs ->
        ImSnoozeReminderScheduler.schedule(ctx, snooze, nowMs = nowMs)
    },
    private val cancelAlarm: (Context, String, UUID, Long) -> Unit = { ctx, scope, peerId, nowMs ->
        ImSnoozeReminderScheduler.cancel(ctx, scope, peerId, nowMs = nowMs)
    },
    private val cancelAccountAlarms: (Context, String, Long, ImInboxTriageStore) -> Int = { ctx, scope, nowMs, triageStore ->
        ImSnoozeReminderScheduler.cancelForAccount(ctx, scope, nowMs = nowMs, store = triageStore)
    },
    private val cancelGridAlarms: (Context, String, Long, ImInboxTriageStore) -> Int = { ctx, gridScope, nowMs, triageStore ->
        ImSnoozeReminderScheduler.cancelForGrid(ctx, gridScope, nowMs = nowMs, store = triageStore)
    },
) {
    private val lock = Any()
    private var boundAccountScope: String? = null

    private val _state = MutableStateFlow(ImInboxTriageSnapshot.EMPTY)
    val state: StateFlow<ImInboxTriageSnapshot> = _state.asStateFlow()

    val currentAccountScope: String?
        get() = synchronized(lock) { boundAccountScope }

    /**
     * Binds the controller to [accountScope].
     *
     * Switching accounts clears previous in-memory state and loads only the new account's stored
     * pins, snoozes, and bookmarks. Expired snoozes are pruned and active snoozes are rescheduled.
     */
    fun bindAccount(accountScope: String) {
        val normalized = ImInboxTriageStore.sanitizeScope(accountScope)
        val nowMs = clock()
        val loaded = synchronized(lock) {
            if (boundAccountScope != null && boundAccountScope != normalized) {
                _state.value = ImInboxTriageSnapshot.EMPTY
            }
            boundAccountScope = normalized
            val pruned = store.pruneExpiredSnoozes(normalized, nowMs = nowMs)
            _state.value = pruned
            pruned
        }
        for (snooze in loaded.snoozedThreads.values) {
            if (snooze.isActiveAt(nowMs)) {
                val _ = scheduleAlarm(appContext, snooze, nowMs)
            }
        }
    }

    /**
     * Clears active in-memory state on logout or account teardown without erasing persisted disk
     * data for the account so subsequent logins restore pins, snoozes, and bookmarks.
     */
    fun clearSessionState() {
        synchronized(lock) {
            boundAccountScope = null
            _state.value = ImInboxTriageSnapshot.EMPTY
        }
    }

    /**
     * Immediately resets in-memory triage state when [accountScope] matches the currently bound
     * account without performing disk I/O.
     */
    fun evictAccountInMemory(accountScope: String) {
        if (accountScope.isBlank()) return
        val normalized = ImInboxTriageStore.sanitizeScope(accountScope)
        synchronized(lock) {
            if (boundAccountScope == normalized) {
                _state.value = ImInboxTriageSnapshot.EMPTY
            }
        }
    }

    /**
     * Cancels all pending snooze alarms for [accountScope], deletes persisted triage files on disk,
     * and resets in-memory state when [accountScope] matches the currently bound account.
     */
    fun clearAccount(accountScope: String): Boolean {
        if (accountScope.isBlank()) return false
        val normalized = ImInboxTriageStore.sanitizeScope(accountScope)
        val nowMs = clock()
        val _ = cancelAccountAlarms(appContext, normalized, nowMs, store)
        val deleted = synchronized(lock) {
            if (boundAccountScope == normalized) {
                _state.value = ImInboxTriageSnapshot.EMPTY
            }
            store.clearAccount(normalized)
        }
        if (deleted) {
            val _ = EventReminderScheduler.syncBootReceiverState(appContext, nowMs = nowMs)
        }
        return deleted
    }

    /**
     * Cancels all pending snooze alarms for [gridScope], deletes matching persisted triage
     * directories on disk, and resets in-memory state when the bound account belongs to [gridScope].
     */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val nowMs = clock()
        val _ = cancelGridAlarms(appContext, gridScope, nowMs, store)
        val deleted = synchronized(lock) {
            val current = boundAccountScope
            if (current != null && ImInboxTriageStore.matchesGrid(current, gridScope)) {
                _state.value = ImInboxTriageSnapshot.EMPTY
            }
            store.clearGrid(gridScope)
        }
        if (deleted > 0) {
            val _ = EventReminderScheduler.syncBootReceiverState(appContext, nowMs = nowMs)
        }
        return deleted
    }

    fun setPinned(peerId: UUID, pinned: Boolean): Boolean {
        val scope = activeScopeOrNull() ?: return false
        val nowMs = clock()
        val updated = synchronized(lock) {
            val next = store.setPinned(scope, peerId, pinned = pinned, nowMs = nowMs)
            _state.value = next
            next
        }
        return updated.isPinned(peerId)
    }

    fun togglePin(peerId: UUID): Boolean {
        val currentlyPinned = _state.value.isPinned(peerId)
        return setPinned(peerId, pinned = !currentlyPinned)
    }

    /**
     * Snoozes [peerId] until [snoozeUntilMs], persisting the reminder and scheduling a local alarm.
     * Always succeeds in persisting the snooze even when notification or exact-alarm permissions
     * are not granted.
     */
    fun snoozeThread(
        peerId: UUID,
        peerName: String,
        preview: String,
        snoozeUntilMs: Long,
    ): ImThreadSnooze? {
        val scope = activeScopeOrNull() ?: return null
        val nowMs = clock()
        val effectiveUntil = snoozeUntilMs.coerceAtLeast(nowMs + 1_000L)
        val snooze = ImThreadSnooze(
            peerId = peerId,
            peerName = peerName,
            preview = preview,
            snoozeUntilMs = effectiveUntil,
            snoozedAtMs = nowMs,
            deliveredAtMs = 0L,
            accountScope = scope,
        ).sanitized()
        synchronized(lock) {
            val next = store.snoozeThread(scope, snooze)
            _state.value = next
        }
        val _ = scheduleAlarm(appContext, snooze, nowMs)
        return snooze
    }

    /** Wakes [peerId] back into the active inbox and cancels its scheduled snooze alarm. */
    fun unsnoozeThread(peerId: UUID): Boolean {
        val scope = activeScopeOrNull() ?: return false
        val nowMs = clock()
        val existed = synchronized(lock) {
            val had = peerId in _state.value.snoozedThreads
            if (had) {
                val next = store.unsnoozeThread(scope, peerId)
                _state.value = next
            }
            had
        }
        if (existed) {
            cancelAlarm(appContext, scope, peerId, nowMs)
        }
        return existed
    }

    /**
     * Wakes a snoozed thread automatically when a new incoming IM arrives from [peerId] after the
     * thread was snoozed (`timestampMs > snoozedAtMs`).
     */
    fun onIncomingIm(peerId: UUID, timestampMs: Long): Boolean {
        val scope = activeScopeOrNull() ?: return false
        val nowMs = clock()
        val woken = synchronized(lock) {
            val existing = _state.value.snoozedThreads[peerId] ?: return@synchronized false
            if (timestampMs <= existing.snoozedAtMs) return@synchronized false
            val next = store.unsnoozeThread(scope, peerId)
            _state.value = next
            true
        }
        if (woken) {
            cancelAlarm(appContext, scope, peerId, nowMs)
        }
        return woken
    }

    /** Wakes any snoozed threads whose deadline has elapsed at [nowMs]. */
    fun expireDueSnoozes(nowMs: Long = clock()): List<UUID> {
        val scope = activeScopeOrNull() ?: return emptyList()
        val expiredIds = synchronized(lock) {
            val current = _state.value
            val due = current.snoozedThreads.values.filter { !it.isActiveAt(nowMs) }.map { it.peerId }
            if (due.isEmpty()) return@synchronized emptyList()
            val next = store.pruneExpiredSnoozes(scope, nowMs = nowMs)
            _state.value = next
            due
        }
        return expiredIds
    }

    internal fun onSnoozeExpiredExternally(accountScope: String, peerId: UUID) {
        synchronized(lock) {
            val currentScope = boundAccountScope ?: return
            if (accountScope.isNotEmpty() && ImInboxTriageStore.sanitizeScope(accountScope) != currentScope) {
                return
            }
            if (peerId in _state.value.snoozedThreads) {
                _state.value = _state.value.copy(snoozedThreads = _state.value.snoozedThreads - peerId)
            }
        }
    }

    /** Toggles [bookmark] for the active account. Returns `true` if saved, `false` if removed. */
    fun toggleBookmark(bookmark: ImMessageBookmark): Boolean {
        val scope = activeScopeOrNull() ?: return false
        return synchronized(lock) {
            val (next, saved) = store.toggleBookmark(scope, bookmark)
            _state.value = next
            saved
        }
    }

    fun removeBookmark(bookmarkId: String): Boolean {
        val scope = activeScopeOrNull() ?: return false
        return synchronized(lock) {
            val had = _state.value.isBookmarked(bookmarkId)
            if (had) {
                val next = store.removeBookmark(scope, bookmarkId)
                _state.value = next
            }
            had
        }
    }

    fun isBookmarked(bookmarkId: String): Boolean = _state.value.isBookmarked(bookmarkId)

    private fun activeScopeOrNull(): String? = synchronized(lock) { boundAccountScope }
}
