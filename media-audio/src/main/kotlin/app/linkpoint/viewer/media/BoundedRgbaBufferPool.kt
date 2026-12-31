package app.linkpoint.viewer.media

/**
 * Thread-safe, strictly bounded pool of RGBA8 [ByteArray] buffers owned by a single offscreen
 * Shared Media surface.
 *
 * The Android main thread calls [acquire] when rasterizing a changed frame, while either the
 * render thread (after uploading a drained frame) or the main thread (when a stale frame is
 * dropped on queue overflow) calls [release] to return the buffer. Buffers are never shared
 * between in-flight frames and the idle pool, and [clear] / [close] immediately drop all idle
 * buffers while bumping the pool generation so stale in-flight buffers are discarded on return.
 */
class BoundedRgbaBufferPool(
    maxPooledBuffers: Int = DEFAULT_MAX_POOLED_BUFFERS,
) {
    /** A leased RGBA [ByteArray] tagged with the pool [generation] active when it was acquired. */
    class Lease(
        val bytes: ByteArray,
        val generation: Long,
    )

    val maxPooledBuffers: Int = maxPooledBuffers.coerceAtLeast(1)

    private val lock = Any()
    private val idleBuffers = ArrayDeque<ByteArray>(this.maxPooledBuffers)
    private var currentByteCount: Int = 0
    private var generation: Long = 0L
    private var closed: Boolean = false

    val idleCount: Int
        get() = synchronized(lock) { idleBuffers.size }

    /**
     * Acquires an idle [ByteArray] of exact length [byteCount], or allocates a new one if the pool
     * has no idle buffer available. Returns `null` if [byteCount] is non-positive, the pool is
     * closed, or allocation fails.
     */
    fun acquire(byteCount: Int): Lease? {
        if (byteCount <= 0) return null
        val leaseGen: Long
        val reused: ByteArray?
        synchronized(lock) {
            if (closed) return null
            if (byteCount != currentByteCount) {
                idleBuffers.clear()
                currentByteCount = byteCount
                generation++
            }
            leaseGen = generation
            reused = idleBuffers.removeLastOrNull()
        }
        val bytes = reused ?: runCatching { ByteArray(byteCount) }.getOrNull() ?: return null
        return Lease(bytes = bytes, generation = leaseGen)
    }

    /**
     * Returns a previously leased [buffer] to the pool if the pool is still open, [leaseGeneration]
     * matches the current generation, [buffer] matches the current byte size, it is not already
     * pooled, and the pool is below [maxPooledBuffers]. Otherwise the buffer is discarded for GC.
     */
    fun release(buffer: ByteArray, leaseGeneration: Long) {
        synchronized(lock) {
            if (closed) return
            if (leaseGeneration != generation) return
            if (buffer.size != currentByteCount) return
            if (idleBuffers.size >= maxPooledBuffers) return
            if (idleBuffers.any { it === buffer }) return
            idleBuffers.addLast(buffer)
        }
    }

    /**
     * Releases all idle pooled arrays and invalidates in-flight leases (e.g., on surface resize).
     */
    fun clear() {
        synchronized(lock) {
            idleBuffers.clear()
            currentByteCount = 0
            generation++
        }
    }

    /**
     * Permanently closes the pool, releases all idle pooled arrays, and prevents any in-flight
     * buffers from being retained on return (e.g., on surface clear or dispose).
     */
    fun close() {
        synchronized(lock) {
            closed = true
            idleBuffers.clear()
            currentByteCount = 0
            generation++
        }
    }

    companion object {
        const val DEFAULT_MAX_POOLED_BUFFERS: Int = 3
    }
}
