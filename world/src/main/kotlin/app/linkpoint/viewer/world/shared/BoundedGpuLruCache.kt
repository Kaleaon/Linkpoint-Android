package app.linkpoint.viewer.world.shared

import java.util.LinkedHashMap

/**
 * Unsynchronized access-order LRU cache with dual entry-count and estimated-byte caps for
 * single-threaded Filament and OpenGL ES GPU texture caches.
 *
 * Callers must invoke all methods on the owning render or GL thread.
 */
internal class BoundedGpuLruCache<K, E>(
    maxEntries: Int,
    maxBytes: Long,
    private val bytesOf: (E) -> Long,
    private val onEvict: (E) -> Unit,
) {
    var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    private val lru = LinkedHashMap<K, E>(16, 0.75f, true)
    private var currentBytes: Long = 0L

    val size: Int get() = lru.size
    val estimatedBytes: Long get() = currentBytes

    fun get(key: K): E? = lru[key]

    fun put(key: K, entry: E) {
        val previous = lru.put(key, entry)
        if (previous != null) {
            currentBytes = (currentBytes - bytesOf(previous)).coerceAtLeast(0L)
        }
        currentBytes += bytesOf(entry)
        evictToLimits(
            targetEntries = maxEntries,
            targetBytes = maxBytes,
            protectKey = key,
            keepAtLeastOne = true,
        )
    }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        maxEntries = newMaxEntries.coerceAtLeast(1)
        maxBytes = newMaxBytes.coerceAtLeast(1L)
        evictToLimits(
            targetEntries = maxEntries,
            targetBytes = maxBytes,
            protectKey = null,
            keepAtLeastOne = false,
        )
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            evictToLimits(
                targetEntries = 0,
                targetBytes = 0L,
                protectKey = null,
                keepAtLeastOne = false,
            )
        } else {
            val targetEntries = minOf(maxEntries / 2, lru.size / 2)
            val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
            evictToLimits(
                targetEntries = targetEntries,
                targetBytes = targetBytes,
                protectKey = null,
                keepAtLeastOne = false,
            )
        }
    }

    fun drainAll(): List<E> {
        val entries = lru.values.toList()
        lru.clear()
        currentBytes = 0L
        return entries
    }

    fun clearWithoutEviction() {
        lru.clear()
        currentBytes = 0L
    }

    /**
     * Evicts all entries whose key matches [predicate], invoking [onEvict] for each removed entry
     * and returning the number of evicted entries.
     */
    fun evictWhere(predicate: (K) -> Boolean): Int {
        var evicted = 0
        val iter = lru.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (predicate(entry.key)) {
                currentBytes = (currentBytes - bytesOf(entry.value)).coerceAtLeast(0L)
                iter.remove()
                onEvict(entry.value)
                evicted++
            }
        }
        return evicted
    }

    fun evictToLimits(
        targetEntries: Int,
        targetBytes: Long,
        protectKey: K?,
        keepAtLeastOne: Boolean,
    ) {
        val iter = lru.entries.iterator()
        while (
            iter.hasNext() &&
            (lru.size > targetEntries || (currentBytes > targetBytes && (!keepAtLeastOne || lru.size > 1)))
        ) {
            val eldest = iter.next()
            if (protectKey != null && eldest.key == protectKey) continue
            currentBytes = (currentBytes - bytesOf(eldest.value)).coerceAtLeast(0L)
            iter.remove()
            onEvict(eldest.value)
        }
    }
}
