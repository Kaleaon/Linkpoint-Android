package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.PackedClearcoatIridescenceResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of Filament synthetic linear `RG8` (split iridescence factor +
 * thickness) and `RGBA8` (clearcoat + iridescence) GPU textures uploaded from
 * [PackedClearcoatIridescenceResult].
 */
internal open class FilamentClearcoatIridescenceCacheBase<T>(
    maxEntries: Int = FilamentClearcoatIridescenceCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentClearcoatIridescenceCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedClearcoatIridescenceResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
        val width: Int = 1,
        val height: Int = 1,
    )

    private val lru = BoundedGpuLruCache<ClearcoatIridescencePackKey, Entry<T>>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        bytesOf = { it.gpuBytes },
        onEvict = { entry ->
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, false)
        },
    )

    val maxEntries: Int get() = lru.maxEntries
    val maxBytes: Long get() = lru.maxBytes
    var onBeforeDestroyTexture: ((oldTexture: T) -> Unit)? = null
    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = lru.estimatedBytes

    fun getOrUpload(
        key: ClearcoatIridescencePackKey,
        packed: PackedClearcoatIridescenceResult,
    ): Entry<T>? {
        if (key.hasDisallowedTextureId()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: ClearcoatIridescencePackKey): Entry<T>? = if (key.hasDisallowedTextureId()) null else lru.get(key)

    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    fun evictLocalTextures(): Int = lru.evictWhere { it.referencesLocalTexture() }

    fun clear() {
        val entries = lru.drainAll()
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, false)
        }
    }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        lru.resize(newMaxEntries, newMaxBytes)
    }

    fun trimMemory(aggressive: Boolean) {
        lru.trimMemory(aggressive)
    }

    fun destroy() {
        val entries = lru.drainAll()
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, true)
        }
    }
}

internal class FilamentClearcoatIridescenceCache(
    engine: Engine,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentClearcoatIridescenceCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed -> uploadPackedClearcoatIridescence(engine, stagingPool, packed) },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_BYTES

        private fun uploadPackedClearcoatIridescence(
            engine: Engine,
            stagingPool: NativeBufferPool?,
            packed: PackedClearcoatIridescenceResult,
        ): Entry<Texture>? {
            val expectedUncompressedFormat = if (packed.data.pixelFormat == TexturePixelFormat.RGBA8) {
                TexturePixelFormat.RGBA8
            } else {
                TexturePixelFormat.RG8
            }
            val uploaded = uploadPackedFilamentTexture(
                engine = engine,
                data = packed.data,
                expectedUncompressedFormat = expectedUncompressedFormat,
                colorSpace = TextureColorSpace.LINEAR,
                stagingPool = stagingPool,
            ) ?: return null
            return Entry(
                texture = uploaded.texture,
                outputTransform = packed.outputTransform,
                gpuBytes = uploaded.gpuBytes,
                width = packed.data.width,
                height = packed.data.height,
            )
        }
    }
}
