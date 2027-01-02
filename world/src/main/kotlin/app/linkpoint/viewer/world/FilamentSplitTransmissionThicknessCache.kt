package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of Filament synthetic linear `RG8` GPU textures uploaded from
 * [PackedTransmissionThicknessResult] for split `KHR_materials_transmission` +
 * `KHR_materials_volume` (`thicknessTexture`) materials.
 *
 * Evicted or destroyed synthetic textures invoke [onBeforeDestroyTexture] before disposal so live
 * [com.google.android.filament.MaterialInstance] bindings are rebound cleanly before Filament's
 * next `commit()`.
 */
internal open class FilamentSplitTransmissionThicknessCacheBase<T>(
    maxEntries: Int = FilamentSplitTransmissionThicknessCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentSplitTransmissionThicknessCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedTransmissionThicknessResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    private val lru = BoundedGpuLruCache<SplitTransmissionThicknessKey, Entry<T>>(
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

    fun getOrUpload(key: SplitTransmissionThicknessKey, packed: PackedTransmissionThicknessResult): Entry<T>? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: SplitTransmissionThicknessKey): Entry<T>? = if (key.hasUnsupportedTransforms()) null else lru.get(key)

    /**
     * Evicts all cached GPU split transmission/thickness textures whose
     * [SplitTransmissionThicknessKey] references [sourceId] in either texture slot, invoking
     * [onBeforeDestroyTexture] and disposing each evicted GPU texture via deferred destruction.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached GPU split transmission/thickness textures whose
     * [SplitTransmissionThicknessKey] references any synthetic Local Texture UUID, invoking
     * [onBeforeDestroyTexture] and disposing each evicted GPU texture via deferred destruction.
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

internal class FilamentSplitTransmissionThicknessCache(
    engine: Engine,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentSplitTransmissionThicknessCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed -> uploadPackedRg(engine, stagingPool, packed) },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES

        private fun uploadPackedRg(
            engine: Engine,
            stagingPool: NativeBufferPool?,
            packed: PackedTransmissionThicknessResult,
        ): Entry<Texture>? {
            val uploaded = uploadPackedFilamentTexture(
                engine = engine,
                data = packed.data,
                expectedUncompressedFormat = TexturePixelFormat.RG8,
                colorSpace = TextureColorSpace.LINEAR,
                stagingPool = stagingPool,
            ) ?: return null
            return Entry(
                texture = uploaded.texture,
                outputTransform = packed.outputTransform,
                gpuBytes = uploaded.gpuBytes,
            )
        }
    }
}
