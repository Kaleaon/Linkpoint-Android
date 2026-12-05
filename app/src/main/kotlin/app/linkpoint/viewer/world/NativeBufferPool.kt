package app.linkpoint.viewer.world

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reusable pool of native-order direct [ByteBuffer] slabs designed to eliminate per-frame
 * native heap allocation churn during Filament vertex/tangent packing (`Geometry.packVertices`),
 * CPU skinning / flex prim updates, and texture staging uploads.
 *
 * Buffers are bucketed by power-of-two capacity (`minSlabBytes`..`maxRetainedSlabBytes`) and
 * bounded by [maxTotalRetainedBytes] so large one-off meshes or 1024×1024 textures never pin
 * excessive native RAM indefinitely.
 *
 * Callers must only return a buffer to [release] once no asynchronous GPU command still reads
 * from it (for example, synchronous `SurfaceOrientation` scratch inputs or inside a GPU upload
 * completion callback).
 */
class NativeBufferPool(
    private val minSlabBytes: Int = DEFAULT_MIN_SLAB_BYTES,
    private val maxRetainedSlabBytes: Int = DEFAULT_MAX_RETAINED_SLAB_BYTES,
    private val maxTotalRetainedBytes: Long = DEFAULT_MAX_TOTAL_RETAINED_BYTES,
) {
    private val buckets = HashMap<Int, ArrayDeque<ByteBuffer>>()
    private val lock = Any()

    var pooledBytes: Long = 0L
        private set
    var pooledCount: Int = 0
        private set
    var hitCount: Long = 0L
        private set
    var missCount: Long = 0L
        private set
    var oversizedAllocations: Long = 0L
        private set

    /**
     * Acquire a cleared native-order direct [ByteBuffer] whose capacity is at least [minBytes]
     * and whose `limit()` is set to [minBytes].
     */
    fun acquire(minBytes: Int): ByteBuffer {
        val needed = minBytes.coerceAtLeast(1)
        val bucketSize = bucketCapacityFor(needed)
        if (bucketSize > maxRetainedSlabBytes) {
            synchronized(lock) {
                missCount++
                oversizedAllocations++
            }
            return ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder()).also {
                it.clear()
                it.limit(needed)
            }
        }
        val reused: ByteBuffer? = synchronized(lock) {
            val deque = buckets[bucketSize]
            val buf = deque?.removeLastOrNull()
            if (buf != null) {
                pooledBytes = (pooledBytes - buf.capacity().toLong()).coerceAtLeast(0L)
                pooledCount = (pooledCount - 1).coerceAtLeast(0)
                hitCount++
            } else {
                missCount++
            }
            buf
        }
        val target = reused ?: ByteBuffer.allocateDirect(bucketSize).order(ByteOrder.nativeOrder())
        target.clear()
        target.limit(needed)
        return target
    }

    /**
     * Return [buffer] to the pool for reuse. Non-direct, oversized, or pool-overflow buffers are
     * silently dropped so native memory stays strictly bounded.
     */
    fun release(buffer: ByteBuffer?) {
        if (buffer == null || !buffer.isDirect) return
        val cap = buffer.capacity()
        if (cap < minSlabBytes || cap > maxRetainedSlabBytes) return
        if (cap and (cap - 1) != 0) return
        synchronized(lock) {
            if (pooledBytes + cap.toLong() > maxTotalRetainedBytes) {
                evictLargestLocked(cap.toLong())
            }
            if (pooledBytes + cap.toLong() > maxTotalRetainedBytes) return
            buffer.clear()
            buckets.getOrPut(cap) { ArrayDeque(4) }.addLast(buffer)
            pooledBytes += cap.toLong()
            pooledCount++
        }
    }

    /** Acquire a scratch buffer for [minBytes], execute [block], and always return it afterward. */
    inline fun <R> withScratch(minBytes: Int, block: (ByteBuffer) -> R): R {
        val buf = acquire(minBytes)
        return try {
            block(buf)
        } finally {
            release(buf)
        }
    }

    /** Release all retained native slabs (e.g., on renderer teardown or memory pressure). */
    fun clear() {
        synchronized(lock) {
            buckets.clear()
            pooledBytes = 0L
            pooledCount = 0
        }
    }

    private fun evictLargestLocked(bytesNeeded: Long) {
        while (pooledBytes + bytesNeeded > maxTotalRetainedBytes && pooledCount > 0) {
            val largestKey = buckets.entries.filter { it.value.isNotEmpty() }.maxByOrNull { it.key }?.key ?: break
            val deque = buckets[largestKey] ?: break
            val removed = deque.removeFirstOrNull() ?: break
            pooledBytes = (pooledBytes - removed.capacity().toLong()).coerceAtLeast(0L)
            pooledCount = (pooledCount - 1).coerceAtLeast(0)
            if (deque.isEmpty()) buckets.remove(largestKey)
        }
    }

    internal fun bucketCapacityFor(minBytes: Int): Int {
        var cap = minSlabBytes.coerceAtLeast(64)
        while (cap < minBytes && cap < (1 shl 30)) {
            cap = cap shl 1
        }
        return cap
    }

    companion object {
        const val DEFAULT_MIN_SLAB_BYTES = 4 * 1024
        const val DEFAULT_MAX_RETAINED_SLAB_BYTES = 4 * 1024 * 1024
        const val DEFAULT_MAX_TOTAL_RETAINED_BYTES = 16L * 1024L * 1024L
    }
}

/**
 * Dual count + byte upload budget tracker for per-frame GPU texture streaming.
 *
 * Prevents multi-megabyte frame hitches when several 1024×1024 textures finish decoding in the
 * same frame while still allowing many tiny icons and low-res preview mipmaps to upload rapidly.
 */
class TextureUploadBudget(
    private val maxUploadsPerFrame: Int = DEFAULT_MAX_UPLOADS_PER_FRAME,
    private val maxPreloadUploadsPerFrame: Int = DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME,
    private val maxBytesPerFrame: Long = DEFAULT_MAX_BYTES_PER_FRAME,
) {
    var uploadsThisFrame: Int = 0
        private set
    var bytesUploadedThisFrame: Long = 0L
        private set
    var deferredThisFrame: Boolean = false
        private set

    fun beginFrame() {
        uploadsThisFrame = 0
        bytesUploadedThisFrame = 0L
        deferredThisFrame = false
    }

    /**
     * Returns true when a foreground texture of [estimatedBytes] fits within this frame's budget.
     * Always admits at least one texture per frame even if a single texture exceeds [maxBytesPerFrame]
     * so large textures can never starve indefinitely.
     */
    fun canUpload(estimatedBytes: Long): Boolean {
        if (uploadsThisFrame == 0) return true
        if (uploadsThisFrame >= maxUploadsPerFrame) return false
        return bytesUploadedThisFrame + estimatedBytes.coerceAtLeast(0L) <= maxBytesPerFrame
    }

    /** Returns true when a background predictive preview-mip upload fits within spare frame budget. */
    fun canPreload(estimatedBytes: Long): Boolean {
        if (uploadsThisFrame >= maxPreloadUploadsPerFrame) return false
        return bytesUploadedThisFrame + estimatedBytes.coerceAtLeast(0L) <= maxBytesPerFrame
    }

    fun recordUpload(estimatedBytes: Long) {
        uploadsThisFrame++
        bytesUploadedThisFrame += estimatedBytes.coerceAtLeast(0L)
    }

    fun markDeferred() {
        deferredThisFrame = true
    }

    companion object {
        const val DEFAULT_MAX_UPLOADS_PER_FRAME = 8
        const val DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val DEFAULT_MAX_BYTES_PER_FRAME = 4L * 1024L * 1024L
    }
}
