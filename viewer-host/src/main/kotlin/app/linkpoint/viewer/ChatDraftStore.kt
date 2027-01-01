package app.linkpoint.viewer

import app.linkpoint.core.chat.ChatInputHistoryBuffer
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** Identifies an independent chat composer draft buffer. */
sealed interface ChatDraftKey {
    data object Local : ChatDraftKey
    data class Im(val peerId: UUID) : ChatDraftKey
    data class Conference(val sessionId: UUID) : ChatDraftKey
    data class Group(val groupId: UUID) : ChatDraftKey
}

/**
 * In-memory per-thread draft store owned by [ViewerHost].
 *
 * Preserves unsent composer text independently across Local chat, IM peers, ad-hoc conferences,
 * and group chats across tab switches, thread switches, configuration changes, and same-account
 * reconnects. Drafts are never persisted to disk and are bounded to [maxEntries] keys (evicting
 * the least-recently-updated entry first).
 */
class ChatDraftStore(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
    }

    private val lock = Any()
    private var boundAccountKey: String? = null
    private val lru = LinkedHashMap<ChatDraftKey, String>(16, 0.75f, false)
    private val keyFlows = HashMap<ChatDraftKey, KeyEntry>()
    private var draftsCollectorCount = 0
    private var _clearRevision = 0L

    private val _drafts = MutableStateFlow<Map<ChatDraftKey, String>>(emptyMap())

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    val drafts: StateFlow<Map<ChatDraftKey, String>> = object : StateFlow<Map<ChatDraftKey, String>> {
        override val value: Map<ChatDraftKey, String>
            get() = synchronized(lock) {
                if (lru.isEmpty()) emptyMap() else LinkedHashMap(lru)
            }

        override val replayCache: List<Map<ChatDraftKey, String>>
            get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<Map<ChatDraftKey, String>>): Nothing {
            synchronized(lock) {
                draftsCollectorCount++
                if (draftsCollectorCount == 1) {
                    _drafts.value = if (lru.isEmpty()) emptyMap() else LinkedHashMap(lru)
                }
            }
            try {
                _drafts.collect(collector)
            } finally {
                synchronized(lock) {
                    draftsCollectorCount--
                }
            }
        }
    }

    /**
     * Returns a per-key [StateFlow] that emits only when [key] changes, clears, or evicts.
     *
     * The returned flow implements structural equality per `(store, key)` so Compose callers can
     * safely observe it without restarting collection across recompositions. Backing per-key
     * [MutableStateFlow] entries are pruned automatically once their active collector count drops
     * to zero.
     */
    fun draftFlow(key: ChatDraftKey): StateFlow<String> = KeyDraftStateFlow(this, key)

    fun activeKeyFlowCountForTesting(): Int = synchronized(lock) { keyFlows.size }

    fun activeCollectorCountForTesting(key: ChatDraftKey): Int = synchronized(lock) { keyFlows[key]?.activeCollectors ?: 0 }

    fun hasActiveAggregateDraftsCollectorsForTesting(): Boolean = synchronized(lock) { draftsCollectorCount > 0 }

    fun draftFor(key: ChatDraftKey): String = synchronized(lock) { lru[key].orEmpty() }

    /**
     * Monotonic counter incremented whenever a draft is cleared via [clear], [clearAll], or an
     * account switch. Used by composers to detect synchronous clear-on-send even if [draftFlow]
     * conflated a non-empty edit back to empty before collection caught up.
     */
    fun clearRevision(): Long = synchronized(lock) { _clearRevision }

    fun setDraft(key: ChatDraftKey, text: String) {
        if (text.isBlank()) {
            clear(key)
            return
        }
        synchronized(lock) {
            val previous = lru[key]
            if (previous == text) return
            if (previous != null) {
                val _ = lru.remove(key)
            }
            lru[key] = text
            keyFlows[key]?.flow?.value = text
            while (lru.size > maxEntries) {
                val iterator = lru.entries.iterator()
                if (!iterator.hasNext()) break
                val oldestKey = iterator.next().key
                iterator.remove()
                keyFlows[oldestKey]?.let { entry ->
                    entry.flow.value = ""
                    if (entry.activeCollectors == 0) {
                        val _ = keyFlows.remove(oldestKey)
                    }
                }
            }
            if (draftsCollectorCount > 0) {
                _drafts.value = LinkedHashMap(lru)
            }
        }
    }

    fun clear(key: ChatDraftKey) {
        synchronized(lock) {
            _clearRevision++
            val removed = lru.remove(key)
            keyFlows[key]?.let { entry ->
                entry.flow.value = ""
                if (entry.activeCollectors == 0) {
                    val _ = keyFlows.remove(key)
                }
            }
            if (removed != null && draftsCollectorCount > 0) {
                _drafts.value = if (lru.isEmpty()) emptyMap() else LinkedHashMap(lru)
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            boundAccountKey = null
            clearAllEntriesLocked()
        }
    }

    /**
     * Binds the store to the connected resident account key.
     *
     * Same-account reconnects preserve existing drafts; connecting under a different account
     * clears all previously stored drafts.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            val previous = boundAccountKey
            if (previous != null && previous != normalized) {
                clearAllEntriesLocked()
            }
            boundAccountKey = normalized
        }
    }

    private fun clearAllEntriesLocked() {
        _clearRevision++
        if (lru.isEmpty() && keyFlows.isEmpty()) return
        lru.clear()
        val iterator = keyFlows.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            entry.flow.value = ""
            if (entry.activeCollectors == 0) {
                iterator.remove()
            }
        }
        if (draftsCollectorCount > 0) {
            _drafts.value = emptyMap()
        }
    }

    private suspend fun collectKeyFlow(
        key: ChatDraftKey,
        collector: FlowCollector<String>,
    ): Nothing {
        val entry = synchronized(lock) {
            val currentValue = lru[key].orEmpty()
            val existing = keyFlows[key]
            if (existing != null) {
                existing.activeCollectors++
                existing.flow.value = currentValue
                existing
            } else {
                KeyEntry(MutableStateFlow(currentValue), activeCollectors = 1).also {
                    keyFlows[key] = it
                }
            }
        }
        try {
            entry.flow.collect(collector)
        } finally {
            synchronized(lock) {
                entry.activeCollectors--
                if (entry.activeCollectors == 0) {
                    val _ = keyFlows.remove(key)
                }
            }
        }
    }

    private class KeyEntry(
        val flow: MutableStateFlow<String>,
        var activeCollectors: Int = 0,
    )

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class KeyDraftStateFlow(
        private val store: ChatDraftStore,
        private val key: ChatDraftKey,
    ) : StateFlow<String> {
        override val value: String
            get() = store.draftFor(key)

        override val replayCache: List<String>
            get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<String>): Nothing = store.collectKeyFlow(key, collector)

        override fun equals(other: Any?): Boolean = other is KeyDraftStateFlow && other.store === store && other.key == key

        override fun hashCode(): Int = 31 * System.identityHashCode(store) + key.hashCode()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 64
    }
}

/**
 * In-memory per-thread sent-message history store owned by [ViewerHost].
 *
 * Stores bounded per-thread sent-line ring buffers keyed by [ChatDraftKey] across Local chat,
 * IM peers, ad-hoc conferences, and group chats. Same-account reconnects preserve history;
 * switching accounts or logging out clears all stored buffers.
 */
class ChatSentHistoryStore(
    private val maxThreads: Int = DEFAULT_MAX_THREADS,
    private val maxLinesPerThread: Int = ChatInputHistoryBuffer.DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxThreads > 0) { "maxThreads must be positive, was $maxThreads" }
        require(maxLinesPerThread > 0) { "maxLinesPerThread must be positive, was $maxLinesPerThread" }
    }

    private val accountLock = Any()
    private var boundAccountKey: String? = null

    private val _history = MutableStateFlow<Map<ChatDraftKey, List<String>>>(emptyMap())
    val history: StateFlow<Map<ChatDraftKey, List<String>>> = _history.asStateFlow()

    fun historyFor(key: ChatDraftKey): List<String> = _history.value[key].orEmpty()

    fun record(key: ChatDraftKey, line: String) {
        if (line.isBlank()) return
        _history.update { current ->
            val existing = current[key].orEmpty()
            val updatedLines = ChatInputHistoryBuffer.appendLine(
                existing = existing,
                line = line,
                maxEntries = maxLinesPerThread,
            )
            if (updatedLines === existing && key in current) return@update current
            val updated = LinkedHashMap<ChatDraftKey, List<String>>(current.size + 1)
            for ((existingKey, existingValue) in current) {
                if (existingKey != key) {
                    updated[existingKey] = existingValue
                }
            }
            updated[key] = updatedLines
            while (updated.size > maxThreads) {
                val oldestKey = updated.keys.firstOrNull() ?: break
                val _ = updated.remove(oldestKey)
            }
            updated
        }
    }

    fun clear(key: ChatDraftKey) {
        _history.update { current ->
            if (key !in current) current else current - key
        }
    }

    fun clearAll() {
        synchronized(accountLock) {
            boundAccountKey = null
            _history.value = emptyMap()
        }
    }

    /**
     * Binds the store to the connected resident account key.
     *
     * Same-account reconnects preserve sent history; connecting under a different account
     * clears all previously stored buffers.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        if (normalized.isEmpty()) return
        synchronized(accountLock) {
            val previous = boundAccountKey
            if (previous != null && previous != normalized) {
                _history.value = emptyMap()
            }
            boundAccountKey = normalized
        }
    }

    companion object {
        const val DEFAULT_MAX_THREADS: Int = ChatDraftStore.DEFAULT_MAX_ENTRIES
    }
}
