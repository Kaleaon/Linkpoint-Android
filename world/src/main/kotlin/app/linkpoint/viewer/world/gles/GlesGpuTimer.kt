package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator

/**
 * Pure-JVM policy for probing `GL_EXT_disjoint_timer_query` support from the GLES extension string.
 */
internal object GlesGpuTimerPolicy {
    const val EXT_DISJOINT_TIMER_QUERY: String = "GL_EXT_disjoint_timer_query"
    const val GL_TIME_ELAPSED_EXT: Int = 0x88BF
    const val GL_QUERY_RESULT_EXT: Int = 0x8866
    const val GL_QUERY_RESULT_AVAILABLE_EXT: Int = 0x8867
    const val GL_GPU_DISJOINT_EXT: Int = 0x8FBB

    fun supportsDisjointTimerQuery(extensions: String?): Boolean = GlesVersionPolicy.hasExtension(extensions, EXT_DISJOINT_TIMER_QUERY)
}

/**
 * Primitive callback for receiving completed `GL_TIME_ELAPSED_EXT` samples from
 * [GlesGpuTimerRing.pollCompleted] without boxing [Long] values on the render thread.
 */
internal fun interface GpuTimerSampleConsumer {
    fun onSample(elapsedNanos: Long)
}

/**
 * Low-level backend abstraction for `GL_EXT_disjoint_timer_query` operations so [GlesGpuTimerRing]
 * can be verified exhaustively in pure-JVM unit tests without an EGL context.
 */
internal interface GlesGpuTimerBackend {
    fun resolveEntryPoints(): Boolean
    fun genQuery(): Int
    fun deleteQuery(queryId: Int)
    fun beginTimeElapsedQuery(queryId: Int): Boolean
    fun endTimeElapsedQuery()
    fun pollQueryResultNanos(queryId: Int): Long
    fun checkAndClearDisjoint(): Boolean
}

/**
 * JNI bridge to `liblinkpoint_gles_timer.so` resolving `GL_EXT_disjoint_timer_query` entry points
 * through `eglGetProcAddress`. Gracefully degrades to unavailable on host JVM unit tests where
 * native Android `.so` libraries are not loaded.
 */
internal object NativeGlesGpuTimer : GlesGpuTimerBackend {
    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("linkpoint_gles_timer")
        true
    }.getOrDefault(false)

    override fun resolveEntryPoints(): Boolean = libraryLoaded && runCatching { nativeResolveEntryPoints() }.getOrDefault(false)

    override fun genQuery(): Int = if (libraryLoaded) nativeGenQuery() else 0

    override fun deleteQuery(queryId: Int) {
        if (libraryLoaded && queryId > 0) {
            nativeDeleteQuery(queryId)
        }
    }

    override fun beginTimeElapsedQuery(queryId: Int): Boolean = libraryLoaded && queryId > 0 && nativeBeginTimeElapsedQuery(queryId)

    override fun endTimeElapsedQuery() {
        if (libraryLoaded) {
            nativeEndTimeElapsedQuery()
        }
    }

    override fun pollQueryResultNanos(queryId: Int): Long = if (libraryLoaded && queryId > 0) nativePollQueryResultNanos(queryId) else -1L

    override fun checkAndClearDisjoint(): Boolean = libraryLoaded && nativeCheckAndClearDisjoint()

    @JvmStatic
    private external fun nativeResolveEntryPoints(): Boolean

    @JvmStatic
    private external fun nativeGenQuery(): Int

    @JvmStatic
    private external fun nativeDeleteQuery(queryId: Int)

    @JvmStatic
    private external fun nativeBeginTimeElapsedQuery(queryId: Int): Boolean

    @JvmStatic
    private external fun nativeEndTimeElapsedQuery()

    @JvmStatic
    private external fun nativePollQueryResultNanos(queryId: Int): Long

    @JvmStatic
    private external fun nativeCheckAndClearDisjoint(): Boolean
}

/**
 * Bounded, zero-allocation non-blocking GPU timer query ring for OpenGL ES using
 * `GL_EXT_disjoint_timer_query`.
 *
 * Wraps each frame's GL draw work in `GL_TIME_ELAPSED_EXT` queries across up to [maxSlots]
 * (default 4) in-flight slots, polls completed queries non-blockingly via
 * `GL_QUERY_RESULT_AVAILABLE_EXT`, discards samples whenever `GL_GPU_DISJOINT_EXT` is signaled,
 * and recycles query object IDs to avoid per-frame allocations or driver churn.
 */
internal class GlesGpuTimerRing(
    maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val backend: GlesGpuTimerBackend = NativeGlesGpuTimer,
) {
    private val slotCount: Int = maxSlots.coerceIn(1, MAX_SLOTS)
    private val pendingQueryIds = IntArray(slotCount)
    private val freeQueryIds = IntArray(slotCount)
    private var head: Int = 0
    private var pendingCount: Int = 0
    private var freeCount: Int = 0
    private var activeQueryId: Int = 0

    var enabled: Boolean = false
        private set

    var lastMeasuredGpuNanos: Long = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        private set

    val activePendingCount: Int
        get() = pendingCount

    val isQueryOpen: Boolean
        get() = activeQueryId != 0

    /**
     * Enables or disables timer query instrumentation based on driver extension support and
     * resolved `eglGetProcAddress` entry points. When enabled, clears any stale driver
     * `GL_GPU_DISJOINT_EXT` flag.
     */
    fun configure(extensionSupported: Boolean): Boolean {
        val shouldEnable = extensionSupported && backend.resolveEntryPoints()
        if (!shouldEnable) {
            releaseQueries(contextValid = false)
            enabled = false
            return false
        }
        enabled = true
        val _ = backend.checkAndClearDisjoint()
        return true
    }

    /**
     * Drains all newly completed in-flight timer queries into [outDurationsNanos] in FIFO order
     * without blocking or heap allocations, returning the number of positive samples written (up
     * to `outDurationsNanos.size`).
     *
     * If `GL_GPU_DISJOINT_EXT` was raised by the GPU driver, discards all pending samples, clears
     * [lastMeasuredGpuNanos], and returns `0`.
     */
    fun drainCompleted(outDurationsNanos: LongArray): Int {
        if (!enabled || pendingCount <= 0) return 0

        if (backend.checkAndClearDisjoint()) {
            discardPendingQueries(deleteFromGl = true)
            lastMeasuredGpuNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            return 0
        }

        val maxOut = outDurationsNanos.size
        var written = 0
        var newestDurationNs = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        while (pendingCount > 0) {
            val queryId = pendingQueryIds[head]
            val elapsedNs = backend.pollQueryResultNanos(queryId)
            if (elapsedNs < 0L) {
                break
            }
            pendingQueryIds[head] = 0
            head = (head + 1) % slotCount
            pendingCount--
            recycleOrDeleteQuery(queryId)
            if (elapsedNs > 0L) {
                newestDurationNs = elapsedNs
                if (written < maxOut) {
                    outDurationsNanos[written] = elapsedNs
                    written++
                }
            }
        }
        if (newestDurationNs > 0L) {
            lastMeasuredGpuNanos = newestDurationNs
        }
        return written
    }

    /**
     * Polls completed in-flight timer queries without blocking.
     *
     * If `GL_GPU_DISJOINT_EXT` was raised by the GPU driver, discards all pending samples without
     * invoking [onSample] and returns [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS].
     * Otherwise drains every ready positive sample in FIFO order into [onSample] (when provided)
     * and returns the most recent newly completed GPU execution duration in nanoseconds at most
     * once, or [SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS] when unsupported,
     * before any query completes, or when no new query completed since the last poll. Performs
     * zero heap allocations.
     */
    fun pollCompleted(onSample: GpuTimerSampleConsumer? = null): Long {
        if (!enabled) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        if (pendingCount <= 0) return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS

        if (backend.checkAndClearDisjoint()) {
            discardPendingQueries(deleteFromGl = true)
            lastMeasuredGpuNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
            return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }

        var newestDurationNs = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        while (pendingCount > 0) {
            val queryId = pendingQueryIds[head]
            val elapsedNs = backend.pollQueryResultNanos(queryId)
            if (elapsedNs < 0L) {
                break
            }
            pendingQueryIds[head] = 0
            head = (head + 1) % slotCount
            pendingCount--
            recycleOrDeleteQuery(queryId)
            if (elapsedNs > 0L) {
                newestDurationNs = elapsedNs
                onSample?.onSample(elapsedNs)
            }
        }
        if (newestDurationNs > 0L) {
            lastMeasuredGpuNanos = newestDurationNs
            return newestDurationNs
        }
        return SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    }

    /**
     * Starts a `GL_TIME_ELAPSED_EXT` query for the current frame. If all [slotCount] slots are
     * occupied by uncompleted queries, evicts and deletes the oldest pending query first and
     * clears cached timing state. Performs zero heap allocations.
     */
    fun beginFrameQuery(): Boolean {
        if (!enabled || activeQueryId != 0) return false
        if (pendingCount >= slotCount) {
            val evictedId = pendingQueryIds[head]
            pendingQueryIds[head] = 0
            head = (head + 1) % slotCount
            pendingCount--
            if (evictedId > 0) {
                backend.deleteQuery(evictedId)
            }
            lastMeasuredGpuNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
        }
        val queryId = acquireQueryId()
        if (queryId <= 0) return false
        if (!backend.beginTimeElapsedQuery(queryId)) {
            backend.deleteQuery(queryId)
            return false
        }
        activeQueryId = queryId
        return true
    }

    /**
     * Ends the active `GL_TIME_ELAPSED_EXT` query and enqueues it in the pending ring.
     * Safe to call in a `finally` block even when [beginFrameQuery] was skipped or disabled.
     * Performs zero heap allocations.
     */
    fun endFrameQuery() {
        val queryId = activeQueryId
        if (queryId == 0) return
        activeQueryId = 0
        backend.endTimeElapsedQuery()
        val tail = (head + pendingCount) % slotCount
        pendingQueryIds[tail] = queryId
        pendingCount++
    }

    /**
     * Releases all active, pending, and pooled timer queries and resets cached timing state on
     * EGL context loss (`contextValid = false`), surface detach, pause, or renderer teardown.
     */
    fun releaseQueries(contextValid: Boolean) {
        if (activeQueryId != 0) {
            val id = activeQueryId
            activeQueryId = 0
            if (contextValid) {
                backend.endTimeElapsedQuery()
                backend.deleteQuery(id)
            }
        }
        discardPendingQueries(deleteFromGl = contextValid)
        for (i in 0 until freeCount) {
            val id = freeQueryIds[i]
            freeQueryIds[i] = 0
            if (contextValid && id > 0) {
                backend.deleteQuery(id)
            }
        }
        freeCount = 0
        lastMeasuredGpuNanos = SharedFramePacingCoordinator.UNMEASURED_GPU_EXECUTION_NANOS
    }

    private fun acquireQueryId(): Int {
        if (freeCount > 0) {
            freeCount--
            val id = freeQueryIds[freeCount]
            freeQueryIds[freeCount] = 0
            if (id > 0) return id
        }
        return backend.genQuery()
    }

    private fun recycleOrDeleteQuery(queryId: Int) {
        if (queryId <= 0) return
        if (freeCount < slotCount) {
            freeQueryIds[freeCount] = queryId
            freeCount++
        } else {
            backend.deleteQuery(queryId)
        }
    }

    private fun discardPendingQueries(deleteFromGl: Boolean) {
        while (pendingCount > 0) {
            val id = pendingQueryIds[head]
            pendingQueryIds[head] = 0
            head = (head + 1) % slotCount
            pendingCount--
            if (deleteFromGl && id > 0) {
                backend.deleteQuery(id)
            }
        }
        head = 0
    }

    companion object {
        const val DEFAULT_MAX_SLOTS: Int = 4
        private const val MAX_SLOTS: Int = 8
    }
}
