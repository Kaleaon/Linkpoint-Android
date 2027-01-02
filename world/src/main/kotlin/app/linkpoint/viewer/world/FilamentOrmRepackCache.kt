package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of Filament synthetic linear `RGBA8` ORM GPU textures uploaded
 * from [OrmRepackResult] (`R = occlusion.r`, `G = mr.g`, `B = mr.b`, `A = 255`).
 *
 * Evicted or destroyed synthetic textures invoke [onBeforeDestroyTexture] before disposal so live
 * [com.google.android.filament.MaterialInstance] bindings are rebound cleanly before Filament's
 * next `commit()`.
 */
internal open class FilamentOrmRepackCacheBase<T>(
    maxEntries: Int = FilamentOrmRepackCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentOrmRepackCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (OrmRepackResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
        val width: Int = 1,
        val height: Int = 1,
    )

    private val lru = BoundedGpuLruCache<OrmRepackKey, Entry<T>>(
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

    /** Invoked immediately before an evicted/cleared/destroyed synthetic texture is disposed. */
    var onBeforeDestroyTexture: ((oldTexture: T) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = lru.estimatedBytes

    fun getOrUpload(key: OrmRepackKey, packed: OrmRepackResult): Entry<T>? {
        if (key.hasDisallowedTextureId()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: OrmRepackKey): Entry<T>? = if (key.hasDisallowedTextureId()) null else lru.get(key)

    /**
     * Evicts all cached GPU ORM textures whose [OrmRepackKey] references [sourceId] as either
     * its metallic-roughness or occlusion source texture, invoking [onBeforeDestroyTexture] and
     * disposing each evicted GPU texture.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached GPU ORM textures whose [OrmRepackKey] references any synthetic Local
     * Texture UUID, invoking [onBeforeDestroyTexture] and disposing each evicted GPU texture.
     */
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

internal class FilamentOrmRepackCache(
    engine: Engine,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentOrmRepackCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed -> uploadPackedOrmRgba(engine, stagingPool, packed) },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_ORM_REPACK_BYTES

        private fun uploadPackedOrmRgba(
            engine: Engine,
            stagingPool: NativeBufferPool?,
            packed: OrmRepackResult,
        ): Entry<Texture>? {
            val uploaded = uploadPackedFilamentTexture(
                engine = engine,
                data = packed.data,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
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
