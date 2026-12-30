package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Shared per-account async snapshot persistence helper with a FIFO hydration barrier.
 *
 * When a [scope] is supplied, disk loads, coalesced saves, and account/grid clears execute on a
 * single-threaded [serializedIoDispatcher] derived from [ioDispatcher]. Mutations arriving before
 * the bound account finishes hydrating apply optimistically in memory and queue their pure reducer
 * transforms behind hydration so disk data is merged rather than overwritten. When [scope] is
 * `null`, operations execute synchronously on the caller thread for deterministic unit tests.
 */
internal class AsyncAccountSnapshotStore<S>(
    private val loadFromDisk: (accountScope: String) -> S,
    private val saveToDisk: (accountScope: String, snapshot: S) -> Unit,
    private val clearAccountOnDisk: (accountScope: String) -> Unit,
    private val clearGridOnDisk: (gridCacheKey: String) -> Unit,
    private val matchesGrid: (accountScope: String, safeGridKey: String) -> Boolean,
    private val currentSnapshot: () -> S,
    private val publishSnapshot: (snapshot: S, fromHydration: Boolean) -> Unit,
    private val onAccountCleared: () -> Unit,
    private val onDehydrated: () -> Unit,
    private val onReset: () -> Unit = onAccountCleared,
    private val scope: CoroutineScope? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    internal val lock: Any = Any(),
) {
    private data class PendingSave<S>(
        val accountScope: String,
        val snapshot: S,
    )

    // Dispatchers.Unconfined does not support limitedParallelism; it already runs
    // launched work inline on the caller thread, so use it as-is (test hosts inject it).
    private val serializedIoDispatcher: CoroutineDispatcher? = scope?.let {
        if (ioDispatcher == Dispatchers.Unconfined) ioDispatcher else ioDispatcher.limitedParallelism(1)
    }
    private var boundAccountScope: String? = null
    private var hydratedAccountScope: String? = null
    private var hydratingAccountScope: String? = null
    private var bindGeneration: Long = 0L
    private var hydrationJob: Job? = null
    private val pendingTransforms = ArrayDeque<(S) -> S>()
    private val pendingPostHydrationCallbacks = ArrayDeque<(S) -> Unit>()
    private val pendingSavesByScope = HashMap<String, PendingSave<S>>()

    val isAsyncMode: Boolean
        get() = scope != null && serializedIoDispatcher != null

    val isAccountBound: Boolean
        get() = synchronized(lock) { boundAccountScope != null }

    fun boundAccountScopeOrNull(): String? = synchronized(lock) { boundAccountScope }

    fun isBoundAccountHydrated(): Boolean = synchronized(lock) {
        val activeScope = boundAccountScope
        activeScope != null && hydratedAccountScope == activeScope
    }

    /**
     * Binds [accountScope], cancelling any in-flight hydration and dropping queued transforms or
     * callbacks from prior generations. Hydrates synchronously when [scope] is `null`, or stays
     * lazy in async mode while clearing prior-account state on account switch.
     */
    fun bindAccount(
        accountScope: String,
        onBeforeHydrateSync: () -> Unit = {},
        onReboundSameAccount: () -> Unit = {},
    ) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) {
            reset()
            return
        }
        if (!isAsyncMode) {
            synchronized(lock) {
                boundAccountScope = normalized
                bindGeneration++
                pendingTransforms.clear()
                pendingPostHydrationCallbacks.clear()
                hydratedAccountScope = null
                onBeforeHydrateSync()
                hydrateSyncLocked(normalized)
            }
            return
        }

        synchronized(lock) {
            val accountChanged = boundAccountScope == null || !boundAccountScope.equals(normalized, ignoreCase = true)
            boundAccountScope = normalized
            bindGeneration++
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountScope = null
            pendingTransforms.clear()
            pendingPostHydrationCallbacks.clear()
            if (accountChanged) {
                hydratedAccountScope = null
                onAccountCleared()
            } else {
                if (hydratedAccountScope != null) {
                    hydratedAccountScope = normalized
                }
                onReboundSameAccount()
            }
        }
    }

    /** Idempotently hydrates the bound account from disk (asynchronously when [isAsyncMode]). */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /**
     * Synchronously hydrates the bound account when running in non-async mode (`scope == null`).
     * Must be called while holding [lock] or via synchronized callers.
     */
    fun hydrateIfSyncLocked() {
        if (isAsyncMode) return
        val targetScope = boundAccountScope ?: return
        hydrateSyncLocked(targetScope)
    }

    /**
     * Dehydrates in-memory snapshot state without deleting persisted files or dropping already
     * committed pending disk saves. Drops any in-flight hydration and queued unhydrated work.
     */
    fun dehydrate() {
        synchronized(lock) {
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountScope = null
            hydratedAccountScope = null
            bindGeneration++
            pendingTransforms.clear()
            pendingPostHydrationCallbacks.clear()
            onDehydrated()
        }
    }

    /** Clears bound account scope and in-memory state on logout or disconnect. */
    fun reset() {
        synchronized(lock) {
            resetLocked()
        }
    }

    /**
     * Applies [transform] to the bound account's snapshot.
     *
     * When the bound account is hydrated (or in sync mode), publishes the transformed snapshot and
     * schedules a coalesced disk save if it changed. When unhydrated or mid-hydration in async
     * mode, applies [transform] optimistically to in-memory state, queues [transform] in FIFO
     * order, and triggers hydration without writing to disk until hydration completes.
     */
    fun mutate(transform: (S) -> S): Boolean = synchronized(lock) {
        val accountScope = boundAccountScope ?: return false
        if (!isAsyncMode) {
            hydrateSyncLocked(accountScope)
            val current = currentSnapshot()
            val next = transform(current)
            if (next == current) return true
            publishSnapshot(next, false)
            saveToDisk(accountScope, next)
            return true
        }
        if (hydratedAccountScope == accountScope) {
            val current = currentSnapshot()
            val next = transform(current)
            if (next == current) return true
            publishSnapshot(next, false)
            persistSnapshotLocked(accountScope, next)
            return true
        }

        // Unhydrated or mid-hydration: update optimistically, enqueue behind hydration barrier,
        // and trigger disk hydration instead of overwriting disk with an unhydrated snapshot.
        val current = currentSnapshot()
        val optimisticNext = transform(current)
        if (optimisticNext != current) {
            publishSnapshot(optimisticNext, false)
        }
        pendingTransforms.addLast(transform)
        ensureHydratedLocked()
        true
    }

    /**
     * Runs [action] against the hydrated snapshot for the bound account. Executes immediately
     * when already hydrated or in sync mode; otherwise enqueues [action] behind the hydration
     * barrier and triggers hydration. Queued actions are discarded if [bindGeneration] changes.
     */
    fun runAfterHydration(action: (S) -> Unit) {
        val immediateSnapshot: S? = synchronized(lock) {
            val accountScope = boundAccountScope ?: return
            if (!isAsyncMode) {
                hydrateSyncLocked(accountScope)
                currentSnapshot()
            } else if (hydratedAccountScope == accountScope) {
                currentSnapshot()
            } else {
                pendingPostHydrationCallbacks.addLast(action)
                ensureHydratedLocked()
                null
            }
        }
        if (immediateSnapshot != null) {
            action(immediateSnapshot)
        }
    }

    /** Evicts in-memory state and queued saves for [accountScope] without performing disk I/O. */
    fun evictAccountInMemory(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
    }

    /** Evicts in-memory state and queued work for [accountScope] and deletes persisted files. */
    fun clearAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                clearAccountOnDisk(normalized)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    clearAccountOnDisk(normalized)
                }
            }
        }
    }

    /**
     * Evicts in-memory state synchronously and awaits deletion of persisted files for
     * [accountScope] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearAccountAndAwait(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        synchronized(lock) {
            evictAccountInMemoryLocked(normalized)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            clearAccountOnDisk(normalized)
        } else {
            withContext(dispatcher) {
                clearAccountOnDisk(normalized)
            }
        }
    }

    /** Evicts in-memory state and queued work for [gridCacheKey] and purges grid storage. */
    fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
            val coroutineScope = scope
            val dispatcher = serializedIoDispatcher
            if (coroutineScope == null || dispatcher == null) {
                clearGridOnDisk(gridCacheKey)
            } else {
                val _ = coroutineScope.launch(dispatcher) {
                    clearGridOnDisk(gridCacheKey)
                }
            }
        }
    }

    /**
     * Evicts in-memory state synchronously and awaits purging of persisted files for
     * [gridCacheKey] on [serializedIoDispatcher] when configured.
     */
    suspend fun clearGridAndAwait(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            evictGridInMemoryLocked(safeGrid)
        }
        val dispatcher = serializedIoDispatcher
        if (dispatcher == null) {
            clearGridOnDisk(gridCacheKey)
        } else {
            withContext(dispatcher) {
                clearGridOnDisk(gridCacheKey)
            }
        }
    }

    private fun ensureHydratedLocked() {
        val targetScope = boundAccountScope ?: return
        if (hydratedAccountScope == targetScope) return
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            hydrateSyncLocked(targetScope)
            return
        }
        if (hydrationJob?.isActive == true && hydratingAccountScope == targetScope) return
        hydrationJob?.cancel()
        val generation = bindGeneration
        hydratingAccountScope = targetScope
        hydrationJob = coroutineScope.launch(dispatcher) {
            val loaded = loadFromDisk(targetScope)
            val callbacksToRun = ArrayList<(S) -> Unit>()
            synchronized(lock) {
                if (
                    bindGeneration != generation ||
                    boundAccountScope != targetScope ||
                    hydratingAccountScope != targetScope
                ) {
                    return@launch
                }
                hydratedAccountScope = targetScope
                hydratingAccountScope = null
                hydrationJob = null

                var merged = loaded
                while (pendingTransforms.isNotEmpty()) {
                    val transform = pendingTransforms.removeFirst()
                    merged = transform(merged)
                }
                publishSnapshot(merged, true)
                if (merged != loaded) {
                    persistSnapshotLocked(targetScope, merged)
                }
                while (pendingPostHydrationCallbacks.isNotEmpty()) {
                    val _ = callbacksToRun.add(pendingPostHydrationCallbacks.removeFirst())
                }
            }
            for (callback in callbacksToRun) {
                val snapshotForCallback = synchronized(lock) {
                    if (bindGeneration != generation || boundAccountScope != targetScope) {
                        return@launch
                    }
                    currentSnapshot()
                }
                callback(snapshotForCallback)
            }
        }
    }

    private fun hydrateSyncLocked(targetScope: String) {
        if (hydratedAccountScope == targetScope) return
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        val loaded = loadFromDisk(targetScope)
        hydratedAccountScope = targetScope
        publishSnapshot(loaded, true)
    }

    private fun persistSnapshotLocked(accountScope: String, snapshot: S) {
        val coroutineScope = scope
        val dispatcher = serializedIoDispatcher
        if (coroutineScope == null || dispatcher == null) {
            saveToDisk(accountScope, snapshot)
            return
        }
        val key = scopeKey(accountScope)
        val alreadyQueued = pendingSavesByScope.containsKey(key)
        pendingSavesByScope[key] = PendingSave(accountScope = accountScope, snapshot = snapshot)
        if (alreadyQueued) return
        val _ = coroutineScope.launch(dispatcher) {
            val pending = synchronized(lock) {
                pendingSavesByScope.remove(key)
            } ?: return@launch
            saveToDisk(pending.accountScope, pending.snapshot)
        }
    }

    private fun evictAccountInMemoryLocked(normalized: String) {
        val current = boundAccountScope
        if (current != null && current.equals(normalized, ignoreCase = true)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.remove(scopeKey(normalized))
    }

    private fun evictGridInMemoryLocked(safeGrid: String) {
        val current = boundAccountScope
        if (current != null && matchesGrid(current, safeGrid)) {
            resetLocked()
        }
        val _ = pendingSavesByScope.entries.removeIf { (_, pending) ->
            matchesGrid(pending.accountScope, safeGrid)
        }
    }

    private fun resetLocked() {
        hydrationJob?.cancel()
        hydrationJob = null
        hydratingAccountScope = null
        hydratedAccountScope = null
        bindGeneration++
        pendingTransforms.clear()
        pendingPostHydrationCallbacks.clear()
        boundAccountScope = null
        onReset()
    }

    private fun scopeKey(accountScope: String): String = accountScope.trim().lowercase(Locale.US)
}
