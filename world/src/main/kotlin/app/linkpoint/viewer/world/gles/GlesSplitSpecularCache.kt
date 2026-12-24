package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.LinkedHashMap

/**
 * Per-renderer bounded LRU cache of OpenGL ES 3.0 synthetic `GL_SRGB8_ALPHA8` GPU textures
 * uploaded from [PackedSpecularResult] for split `KHR_materials_specular` materials.
 *
 * Evicted or destroyed GL texture handles invoke [onBeforeDestroyTexture] before deletion so
 * retained draw caches scrub stale specular texture references cleanly.
 */
internal class GlesSplitSpecularCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    private val stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedSpecularResult, Boolean) -> Entry?)? = null,
    private val deleteGlTexture: ((Int) -> Unit)? = null,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
        val isSrgb: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    private val lru = LinkedHashMap<SplitSpecularKey, Entry>(16, 0.75f, true)
    private var currentBytes: Long = 0L

    /** Invoked immediately before a synthetic GL texture handle is deleted on eviction or teardown. */
    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = currentBytes

    fun getOrUpload(
        key: SplitSpecularKey,
        packed: PackedSpecularResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? {
        if (key.hasDisallowedTextureId()) return null
        lru[key]?.let { return it }
        val uploaded = uploadTexture?.invoke(packed, useSrgbInternalFormat)
            ?: uploadRgba8Gl(packed, useSrgbInternalFormat)
            ?: return null
        lru[key] = uploaded
        currentBytes += uploaded.gpuBytes
        evictIfNeeded(protectKey = key)
        return uploaded
    }

    fun peek(key: SplitSpecularKey): Entry? = lru[key]

    /** Updates entry and byte limits and immediately evicts eldest GL textures exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        maxEntries = newMaxEntries.coerceAtLeast(1)
        maxBytes = newMaxBytes.coerceAtLeast(1L)
        evictToLimits(targetEntries = maxEntries, targetBytes = maxBytes, protectKey = null, keepAtLeastOne = false)
    }

    /** Evicts cached synthetic GL specular textures under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            evictToLimits(targetEntries = 0, targetBytes = 0L, protectKey = null, keepAtLeastOne = false)
        } else {
            val targetEntries = minOf(maxEntries / 2, lru.size / 2)
            val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
            evictToLimits(targetEntries = targetEntries, targetBytes = targetBytes, protectKey = null, keepAtLeastOne = false)
        }
    }

    /**
     * Flushes all cached synthetic GL textures on active invalidation, memory trims, or region
     * changes. Must be called on the GL thread with a current EGL context.
     */
    fun clear() {
        val entries = lru.values.toList()
        lru.clear()
        currentBytes = 0L
        for (entry in entries) {
            if (entry.glId != 0) {
                onBeforeDestroyTexture?.invoke(entry.glId)
                deleteTexture(entry.glId)
            }
        }
    }

    /** Deletes all synthetic GL textures on renderer teardown. */
    fun destroy() {
        clear()
    }

    /** Clears cache state without GL calls after EGL context loss. */
    fun resetAfterContextLoss() {
        lru.clear()
        currentBytes = 0L
    }

    private fun evictIfNeeded(protectKey: SplitSpecularKey) {
        evictToLimits(targetEntries = maxEntries, targetBytes = maxBytes, protectKey = protectKey, keepAtLeastOne = true)
    }

    private fun evictToLimits(
        targetEntries: Int,
        targetBytes: Long,
        protectKey: SplitSpecularKey?,
        keepAtLeastOne: Boolean,
    ) {
        val iter = lru.entries.iterator()
        while (
            iter.hasNext() &&
            (lru.size > targetEntries || (currentBytes > targetBytes && (!keepAtLeastOne || lru.size > 1)))
        ) {
            val eldest = iter.next()
            if (protectKey != null && eldest.key == protectKey) continue
            currentBytes = (currentBytes - eldest.value.gpuBytes).coerceAtLeast(0L)
            iter.remove()
            if (eldest.value.glId != 0) {
                onBeforeDestroyTexture?.invoke(eldest.value.glId)
                deleteTexture(eldest.value.glId)
            }
        }
    }

    private fun uploadRgba8Gl(
        packed: PackedSpecularResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? {
        val data = packed.data
        if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
        val w = data.width
        val h = data.height
        if (w <= 0 || h <= 0 || data.levels.isEmpty()) return null
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val glId = ids[0]
        if (glId == 0) return null

        val internalFormat = if (useSrgbInternalFormat) GLES30.GL_SRGB8_ALPHA8 else GLES20.GL_RGBA
        val isPot = GlesTextureCache.isPowerOfTwo(w) && GlesTextureCache.isPowerOfTwo(h)
        val levelsToUpload = if (isPot && data.levels.size > 1) data.levels.size else 1
        var gpuBytes = 0L

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (levelsToUpload > 1) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val wrap = if (isPot || useSrgbInternalFormat) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)

        for (level in 0 until levelsToUpload) {
            val lw = data.levelWidth(level)
            val lh = data.levelHeight(level)
            val src = data.levels[level]
            val byteCount = lw * lh * 4
            if (src.size < byteCount) break
            stageMipWithScratch(
                src = src,
                byteCount = byteCount,
                stagingPool = stagingPool,
            ) { buf ->
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    level,
                    internalFormat,
                    lw,
                    lh,
                    0,
                    GLES20.GL_RGBA,
                    GLES20.GL_UNSIGNED_BYTE,
                    buf,
                )
            }
            gpuBytes += byteCount.toLong()
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return Entry(
            glId = glId,
            isTopDown = data.isTopDown,
            isSrgb = useSrgbInternalFormat,
            outputTransform = packed.outputTransform,
            gpuBytes = gpuBytes,
        )
    }

    private fun deleteTexture(glId: Int) {
        val override = deleteGlTexture
        if (override != null) {
            override(glId)
        } else {
            val ids = intArrayOf(glId)
            GLES20.glDeleteTextures(1, ids, 0)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES

        /**
         * Borrows a direct staging buffer via [NativeBufferPool.withScratch] (or allocates a direct
         * fallback when [stagingPool] is null), copies [byteCount] bytes from [src], flips it, and
         * invokes synchronous [upload].
         */
        internal inline fun stageMipWithScratch(
            src: ByteArray,
            byteCount: Int,
            stagingPool: NativeBufferPool?,
            upload: (ByteBuffer) -> Unit,
        ) {
            if (stagingPool != null) {
                stagingPool.withScratch(byteCount) { buf ->
                    val _ = buf.put(src, 0, byteCount)
                    val _ = buf.flip()
                    upload(buf)
                }
            } else {
                val buf = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
                val _ = buf.put(src, 0, byteCount)
                val _ = buf.flip()
                upload(buf)
            }
        }
    }
}
