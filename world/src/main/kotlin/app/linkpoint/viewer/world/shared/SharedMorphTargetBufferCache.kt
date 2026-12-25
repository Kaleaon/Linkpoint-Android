package app.linkpoint.viewer.world.shared

/**
 * Manages the lifecycle of a single cached GPU morph target buffer (Filament `MorphTargetBuffer`)
 * with deferred retirement so an evicted buffer is never destroyed while live renderables still
 * reference it.
 */
internal class SharedMorphTargetBufferCache<T : Any> {
    private var cached: T? = null
    private val pendingRetirement = ArrayList<T>()

    val current: T?
        get() = cached

    val pendingRetirementCount: Int
        get() = pendingRetirement.size

    /** Return the cached buffer or allocate and cache one via [create]. */
    inline fun getOrCreate(create: () -> T): T {
        val existing = cached
        if (existing != null) return existing
        val created = create()
        cached = created
        return created
    }

    /**
     * Evict the currently cached buffer into the deferred retirement queue so it can be destroyed
     * once no active renderable references it.
     */
    fun evict(): Boolean {
        val existing = cached ?: return false
        cached = null
        if (pendingRetirement.none { it === existing }) {
            pendingRetirement.add(existing)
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
            val buf = pendingRetirement[i]
            if (buf !in activeBuffers) {
                val _ = pendingRetirement.removeAt(i)
                destroy(buf)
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
        if (currentBuf != null) {
            destroy(currentBuf)
        }
        if (pendingRetirement.isNotEmpty()) {
            val snapshot = ArrayList(pendingRetirement)
            pendingRetirement.clear()
            for (buf in snapshot) {
                if (buf !== currentBuf) {
                    destroy(buf)
                }
            }
        }
    }
}
