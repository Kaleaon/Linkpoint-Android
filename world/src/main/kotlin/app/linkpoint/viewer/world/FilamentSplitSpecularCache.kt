package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.LinkedHashMap

/**
 * Per-renderer bounded LRU cache of Filament synthetic `SRGB8_A8` (or `RGBA8` fallback) GPU
 * textures uploaded from [PackedSpecularResult] for split `KHR_materials_specular` materials.
 *
 * Evicted or destroyed synthetic textures invoke [onBeforeDestroyTexture] before disposal so live
 * [com.google.android.filament.MaterialInstance] bindings are rebound cleanly before Filament's
 * next `commit()`.
 */
internal open class FilamentSplitSpecularCacheBase<T>(
    private val maxEntries: Int = FilamentSplitSpecularCache.DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = FilamentSplitSpecularCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedSpecularResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val requiresShaderSrgbDecode: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    private val lru = LinkedHashMap<SplitSpecularKey, Entry<T>>(16, 0.75f, true)
    private var currentBytes: Long = 0L

    /** Invoked immediately before an evicted/cleared/destroyed synthetic texture is disposed. */
    var onBeforeDestroyTexture: ((oldTexture: T) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = currentBytes

    fun getOrUpload(key: SplitSpecularKey, packed: PackedSpecularResult): Entry<T>? {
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
        val iter = lru.entries.iterator()
        while (iter.hasNext() && (lru.size > maxEntries || (currentBytes > maxBytes && lru.size > 1))) {
            val eldest = iter.next()
            if (eldest.key == protectKey) continue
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
) : FilamentSplitSpecularCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed -> uploadPackedSpecular(engine, supportsSrgb8A8, packed) },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 32
        const val DEFAULT_MAX_BYTES: Long = 16L * 1024L * 1024L

        private fun uploadPackedSpecular(
            engine: Engine,
            supportsSrgb8A8: Boolean,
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
                val raw = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
                val buf = if (data.isTopDown) {
                    raw.put(src, 0, byteCount)
                } else {
                    val rowBytes = lw * 4
                    var cursor = raw
                    for (y in lh - 1 downTo 0) {
                        cursor = cursor.put(src, y * rowBytes, rowBytes)
                    }
                    cursor
                }
                val _ = buf.flip()
                tex.uploadImage(engine, level, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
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
