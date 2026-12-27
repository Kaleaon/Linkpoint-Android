package app.linkpoint.viewer.world.shared

/**
 * Manages the lifecycle of a single cached GPU morph target buffer (Filament `MorphTargetBuffer`)
 * with deferred retirement so an evicted buffer is never destroyed while live renderables still
 * reference it.
 */
internal class SharedMorphTargetBufferCache<T : Any> {
    internal class RetiredEntry<T : Any>(
        val buffer: T,
        val estimatedBytes: Long,
    )

    internal var cached: T? = null
    internal var cachedBytes: Long = 0L
    internal val pendingRetirement = ArrayList<RetiredEntry<T>>()
    internal var pendingRetirementBytes: Long = 0L

    val current: T?
        get() = cached

    val pendingRetirementCount: Int
        get() = pendingRetirement.size

    /** Total estimated GPU bytes across the active cached buffer and any retired-but-still-referenced buffers. */
    val estimatedGpuBytes: Long
        get() = (cachedBytes + pendingRetirementBytes).coerceAtLeast(0L)

    /** Return the cached buffer or allocate and cache one via [create]. */
    inline fun getOrCreate(
        estimatedBytes: Long = 0L,
        create: () -> T,
    ): T {
        val existing = cached
        if (existing != null) return existing
        val created = create()
        cached = created
        cachedBytes = estimatedBytes.coerceAtLeast(0L)
        return created
    }

    /**
     * Evict the currently cached buffer into the deferred retirement queue so it can be destroyed
     * once no active renderable references it.
     */
    fun evict(): Boolean {
        val existing = cached ?: return false
        val bytes = cachedBytes
        cached = null
        cachedBytes = 0L
        if (pendingRetirement.none { it.buffer === existing }) {
            val _ = pendingRetirement.add(RetiredEntry(existing, bytes))
            pendingRetirementBytes += bytes
        }
        return true
    }

    /**
     * Destroy any retired buffers not present in [activeBuffers] (identity-compared by callers
     * supplying an `IdentityHashMap`-backed set).
     */
    inline fun sweepPending(
        activeBuffers: Set<T>,
        destroy: (T) -> Unit,
    ): Int {
        if (pendingRetirement.isEmpty()) return 0
        var destroyedCount = 0
        var i = pendingRetirement.lastIndex
        while (i >= 0) {
            val entry = pendingRetirement[i]
            if (entry.buffer !in activeBuffers) {
                val _ = pendingRetirement.removeAt(i)
                pendingRetirementBytes = (pendingRetirementBytes - entry.estimatedBytes).coerceAtLeast(0L)
                destroy(entry.buffer)
                destroyedCount++
            }
            i--
        }
        return destroyedCount
    }

    /**
     * Destroy both the cached buffer and any pending retired buffers during renderer teardown
     * (after all referencing renderables have been destroyed).
     */
    inline fun destroyAll(destroy: (T) -> Unit) {
        val currentBuf = cached
        cached = null
        cachedBytes = 0L
        pendingRetirementBytes = 0L
        if (currentBuf != null) {
            destroy(currentBuf)
        }
        if (pendingRetirement.isNotEmpty()) {
            val snapshot = ArrayList(pendingRetirement)
            pendingRetirement.clear()
            for (entry in snapshot) {
                if (entry.buffer !== currentBuf) {
                    destroy(entry.buffer)
                }
            }
        }
    }
}
