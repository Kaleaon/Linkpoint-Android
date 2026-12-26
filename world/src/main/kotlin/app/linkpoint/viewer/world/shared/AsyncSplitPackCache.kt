package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe bounded LRU background cache helper for async CPU split-texture packing.
 *
 * Owns the synchronized access-order [LinkedHashMap], [inFlight] deduplication set,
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
    private val inFlight = HashSet<K>()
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
        var jobGeneration = 0L
        val shouldDispatch = synchronized(lock) {
            lru[key]?.let { return it }
            if (key in inFlight) {
                false
            } else {
                val _ = inFlight.add(key)
                jobGeneration = clearGeneration
                true
            }
        }
        if (!shouldDispatch) return null

        val _ = workerScope.launch {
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
            } finally {
                synchronized(lock) {
                    if (clearGeneration == jobGeneration) {
                        val _ = inFlight.remove(key)
                    }
                }
            }
        }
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

    fun clear() {
        synchronized(lock) {
            clearGeneration++
            lru.clear()
            inFlight.clear()
            currentBytes = 0L
        }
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
