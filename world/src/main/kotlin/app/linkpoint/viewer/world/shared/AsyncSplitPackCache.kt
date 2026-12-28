package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe bounded LRU background cache helper for async CPU split-texture packing.
 *
 * Owns the synchronized access-order [LinkedHashMap], [inFlight] deduplication map,
 * `clearGeneration` invalidation fence, [completedGeneration] counter, and
 * [SplitPackWorkerPermitLimiter] coordination shared by [SplitSpecularPackCache] and
 * [SplitTransmissionThicknessPackCache].
 */
internal class AsyncSplitPackCache<K, V>(
    maxEntries: Int,
    maxBytes: Long,
    private val workerScope: CoroutineScope,
    private val ownsScope: Boolean,
    private val workerPermitLimiter: SplitPackWorkerPermitLimiter,
    private val isDisallowedKey: (K) -> Boolean,
    private val estimatedBytesOf: (V) -> Long,
) {
    private val lock = Any()
    private val lru = LinkedHashMap<K, V>(16, 0.75f, true)
    private val inFlight = HashMap<K, Job>()
    private var currentBytes: Long = 0L
    private var clearGeneration: Long = 0L
    private val completedGeneration = AtomicLong(0L)

    @Volatile var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    @Volatile var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    val maxConcurrentWorkers: Int
        get() = workerPermitLimiter.maxConcurrentWorkers

    val readyGeneration: Long
        get() = completedGeneration.get()

    val size: Int
        get() = synchronized(lock) { lru.size }

    val totalBytes: Long
        get() = synchronized(lock) { currentBytes }

    /** Admitted current-generation work, including active jobs and permit waiters. */
    internal val pendingJobCount: Int
        get() = synchronized(lock) { inFlight.size }

    fun get(key: K): V? = if (isDisallowedKey(key)) null else synchronized(lock) { lru[key] }

    fun put(key: K, value: V): List<K> {
        if (isDisallowedKey(key)) return emptyList()
        return synchronized(lock) { putLocked(key, value) }
    }

    fun getOrEnqueue(
        key: K,
        onReady: ((K) -> Unit)? = null,
        pack: suspend (K) -> V?,
    ): V? {
        if (isDisallowedKey(key)) return null
        val job = synchronized(lock) {
            lru[key]?.let { return it }
            // Admission is bounded independently of running-worker permits. Visible
            // demand retries next frame after a slot frees; never queue an unlimited burst.
            if (key in inFlight || inFlight.size >= maxEntries) return null
            val jobGeneration = clearGeneration
            workerScope.launch(start = CoroutineStart.LAZY) {
                try {
                    workerPermitLimiter.acquire()
                    try {
                        val packed = pack(key)
                        if (packed != null) {
                            val stored = synchronized(lock) {
                                if (clearGeneration == jobGeneration) {
                                    val _ = putLocked(key, packed)
                                    true
                                } else {
                                    false
                                }
                            }
                            if (stored) {
                                val _ = completedGeneration.incrementAndGet()
                                onReady?.invoke(key)
                            }
                        }
                    } finally {
                        workerPermitLimiter.release()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Transient decode or network failure: leave uncached so future frames can retry.
                }
            }.also { inFlight[key] = it }
        }
        // Completion also runs if the scope is canceled before the coroutine body starts.
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (inFlight[key] === job) {
                    val _ = inFlight.remove(key)
                }
            }
        }
        val _ = job.start()
        return null
    }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        synchronized(lock) {
            maxEntries = newMaxEntries.coerceAtLeast(1)
            maxBytes = newMaxBytes.coerceAtLeast(1L)
            val _ = evictToLimitsLocked(
                targetEntries = maxEntries,
                targetBytes = maxBytes,
                keepAtLeastOne = false,
            )
        }
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            // Fence pending packs as well as resident data, just like the shared texture pool's
            // aggressive trim. Jobs from the pre-trim generation must not repopulate it later.
            clear()
            return
        }
        synchronized(lock) {
            val targetEntries = minOf(maxEntries / 2, lru.size / 2)
            val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
            val _ = evictToLimitsLocked(
                targetEntries = targetEntries,
                targetBytes = targetBytes,
                keepAtLeastOne = false,
            )
        }
    }

    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        workerPermitLimiter.updateConcurrency(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )
    }

    /** Clears cached results and cancels this cache's stale generation of active/queued jobs. */
    fun clear() {
        val staleJobs = synchronized(lock) {
            clearGeneration++
            lru.clear()
            val jobs = inFlight.values.toList()
            inFlight.clear()
            currentBytes = 0L
            jobs
        }
        // Cancel outside the cache lock: completion and permit handoff may run inline.
        for (job in staleJobs) job.cancel()
    }

    /**
     * Evicts all cached entries whose key matches [predicate] and cancels any matching in-flight
     * packing jobs. Returns the number of cached entries removed.
     */
    fun evictWhere(predicate: (K) -> Boolean): Int {
        var evictedCount = 0
        val canceledJobs = ArrayList<Job>()
        synchronized(lock) {
            val lruIter = lru.entries.iterator()
            while (lruIter.hasNext()) {
                val entry = lruIter.next()
                if (predicate(entry.key)) {
                    currentBytes = (currentBytes - estimatedBytesOf(entry.value)).coerceAtLeast(0L)
                    lruIter.remove()
                    evictedCount++
                }
            }
            val jobIter = inFlight.entries.iterator()
            while (jobIter.hasNext()) {
                val entry = jobIter.next()
                if (predicate(entry.key)) {
                    canceledJobs += entry.value
                    jobIter.remove()
                }
            }
        }
        for (job in canceledJobs) job.cancel()
        return evictedCount
    }

    fun close() {
        clear()
        if (ownsScope) {
            workerScope.cancel()
        }
    }

    private fun putLocked(key: K, value: V): List<K> {
        lru.remove(key)?.let { previous ->
            currentBytes = (currentBytes - estimatedBytesOf(previous)).coerceAtLeast(0L)
        }
        lru[key] = value
        currentBytes += estimatedBytesOf(value)
        return evictToLimitsLocked(
            targetEntries = maxEntries,
            targetBytes = maxBytes,
            keepAtLeastOne = true,
        )
    }

    private fun evictToLimitsLocked(
        targetEntries: Int,
        targetBytes: Long,
        keepAtLeastOne: Boolean,
    ): List<K> {
        val evicted = ArrayList<K>()
        val iter = lru.entries.iterator()
        while (
            iter.hasNext() &&
            (lru.size > targetEntries || (currentBytes > targetBytes && (!keepAtLeastOne || lru.size > 1)))
        ) {
            val eldest = iter.next()
            currentBytes = (currentBytes - estimatedBytesOf(eldest.value)).coerceAtLeast(0L)
            evicted += eldest.key
            iter.remove()
        }
        return evicted
    }
}
