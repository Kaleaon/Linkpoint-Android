package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.LinkedHashMap
import java.util.concurrent.Executor

/**
 * Per-renderer bounded LRU cache of Filament synthetic `SRGB8_A8` (or `RGBA8` fallback) GPU
 * textures uploaded from [PackedSpecularResult] for split `KHR_materials_specular` materials.
 *
 * Evicted or destroyed synthetic textures invoke [onBeforeDestroyTexture] before disposal so live
 * [com.google.android.filament.MaterialInstance] bindings are rebound cleanly before Filament's
 * next `commit()`.
 */
internal open class FilamentSplitSpecularCacheBase<T>(
    maxEntries: Int = FilamentSplitSpecularCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentSplitSpecularCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedSpecularResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val requiresShaderSrgbDecode: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    private val lru = LinkedHashMap<SplitSpecularKey, Entry<T>>(16, 0.75f, true)
    private var currentBytes: Long = 0L

    /** Invoked immediately before an evicted/cleared/destroyed synthetic texture is disposed. */
    var onBeforeDestroyTexture: ((oldTexture: T) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = currentBytes

    fun getOrUpload(key: SplitSpecularKey, packed: PackedSpecularResult): Entry<T>? {
        if (key.hasDisallowedTextureId()) return null
        lru[key]?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru[key] = uploaded
        currentBytes += uploaded.gpuBytes
        evictIfNeeded(protectKey = key)
        return uploaded
    }

    fun peek(key: SplitSpecularKey): Entry<T>? = lru[key]

    /**
     * Flushes all cached synthetic specular textures during active rendering (texture cache
     * invalidation, memory trims, or region changes), deferring disposal safely so in-flight
     * Filament frames are never invalidated mid-commit.
     */
    fun clear() {
        val entries = lru.values.toList()
        lru.clear()
        currentBytes = 0L
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, false)
        }
    }

    /** Updates entry and byte limits and immediately evicts eldest textures exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        maxEntries = newMaxEntries.coerceAtLeast(1)
        maxBytes = newMaxBytes.coerceAtLeast(1L)
        evictToLimits(targetEntries = maxEntries, targetBytes = maxBytes, protectKey = null, keepAtLeastOne = false)
    }

    /** Evicts cached synthetic specular textures under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            evictToLimits(targetEntries = 0, targetBytes = 0L, protectKey = null, keepAtLeastOne = false)
        } else {
            val targetEntries = minOf(maxEntries / 2, lru.size / 2)
            val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
            evictToLimits(targetEntries = targetEntries, targetBytes = targetBytes, protectKey = null, keepAtLeastOne = false)
        }
    }

    /** Destroys all cached synthetic specular textures immediately (renderer teardown). */
    fun destroy() {
        val entries = lru.values.toList()
        lru.clear()
        currentBytes = 0L
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, true)
        }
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
            onBeforeDestroyTexture?.invoke(eldest.value.texture)
            destroyTextureFn(eldest.value.texture, false)
        }
    }
}

internal class FilamentSplitSpecularCache(
    engine: Engine,
    supportsSrgb8A8: Boolean,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentSplitSpecularCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed -> uploadPackedSpecular(engine, supportsSrgb8A8, stagingPool, packed) },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES

        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

        /**
         * Copies a single RGBA8 mip level into a direct buffer borrowed from [stagingPool] (when
         * provided) and passes it to [upload] with a completion callback that returns the slab to
         * [stagingPool]. Releases the acquired slab immediately if [upload] throws before callback
         * registration.
         */
        internal inline fun stageAndUploadMipLevel(
            src: ByteArray,
            width: Int,
            height: Int,
            isTopDown: Boolean,
            stagingPool: NativeBufferPool?,
            upload: (buffer: ByteBuffer, callbackExecutor: Executor?, callback: Runnable?) -> Unit,
        ) {
            val byteCount = width * height * 4
            val raw = stagingPool?.acquire(byteCount)
                ?: ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
            try {
                val buf = if (isTopDown) {
                    raw.put(src, 0, byteCount)
                } else {
                    val rowBytes = width * 4
                    var cursor = raw
                    for (y in height - 1 downTo 0) {
                        cursor = cursor.put(src, y * rowBytes, rowBytes)
                    }
                    cursor
                }
                val _ = buf.flip()
                if (stagingPool != null) {
                    upload(buf, DIRECT_CALLBACK_EXECUTOR, Runnable { stagingPool.release(buf) })
                } else {
                    upload(buf, null, null)
                }
            } catch (err: Throwable) {
                stagingPool?.release(raw)
                throw err
            }
        }

        private fun uploadPackedSpecular(
            engine: Engine,
            supportsSrgb8A8: Boolean,
            stagingPool: NativeBufferPool?,
            packed: PackedSpecularResult,
        ): Entry<Texture>? {
            val data: TextureData = packed.data
            if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
            val w = data.width
            val h = data.height
            if (w <= 0 || h <= 0 || data.levels.isEmpty()) return null
            val internalFormat = if (supportsSrgb8A8) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8
            val levelsToUpload = data.levels.size.coerceAtLeast(1)
            val tex = Texture.Builder()
                .width(w)
                .height(h)
                .levels(levelsToUpload)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(internalFormat)
                .build(engine)
            var gpuBytes = 0L
            for (level in 0 until levelsToUpload) {
                val lw = data.levelWidth(level)
                val lh = data.levelHeight(level)
                val src = data.levels[level]
                val byteCount = lw * lh * 4
                if (src.size < byteCount) break
                stageAndUploadMipLevel(
                    src = src,
                    width = lw,
                    height = lh,
                    isTopDown = data.isTopDown,
                    stagingPool = stagingPool,
                ) { buf, callbackExecutor, callback ->
                    tex.uploadImage(
                        engine = engine,
                        level = level,
                        buffer = buf,
                        format = Texture.Format.RGBA,
                        type = Texture.Type.UBYTE,
                        callbackExecutor = callbackExecutor,
                        callback = callback,
                    )
                }
                gpuBytes += byteCount.toLong()
            }
            return Entry(
                texture = tex,
                requiresShaderSrgbDecode = !supportsSrgb8A8,
                outputTransform = packed.outputTransform,
                gpuBytes = gpuBytes,
            )
        }

        private fun destroyFilamentTexture(
            engine: Engine,
            textureDestroyer: FilamentTextureDestroyer?,
            tex: Texture,
            immediate: Boolean,
        ) {
            if (textureDestroyer != null) {
                if (immediate) {
                    textureDestroyer.destroyImmediately(tex)
                } else {
                    textureDestroyer.enqueue(tex)
                }
            } else {
                try {
                    engine.destroyTexture(tex)
                } catch (_: Throwable) {
                    // Ignore teardown errors when destroying textures directly.
                }
            }
        }
    }
}
