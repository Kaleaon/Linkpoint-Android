package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of Filament synthetic `SRGB8_A8` (or `RGBA8` fallback with shader
 * sRGB decode) GPU textures uploaded from [PackedSheenResult] for split `KHR_materials_sheen`
 * (`sheenColorTexture` + `sheenRoughnessTexture`) materials.
 *
 * Evicted or destroyed synthetic textures invoke [onBeforeDestroyTexture] before disposal so live
 * [com.google.android.filament.MaterialInstance] bindings are rebound cleanly before Filament's
 * next `commit()`.
 */
internal open class FilamentSplitSheenCacheBase<T>(
    maxEntries: Int = FilamentSplitSheenCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentSplitSheenCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedSheenResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val requiresShaderSrgbDecode: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    private val lru = BoundedGpuLruCache<SplitSheenKey, Entry<T>>(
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

    fun getOrUpload(key: SplitSheenKey, packed: PackedSheenResult): Entry<T>? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: SplitSheenKey): Entry<T>? = if (key.hasUnsupportedTransforms()) null else lru.get(key)

    /**
     * Evicts all cached GPU split-sheen textures whose [SplitSheenKey] references [sourceId] in
     * either texture slot, invoking [onBeforeDestroyTexture] and disposing each evicted GPU
     * texture via deferred destruction.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached GPU split-sheen textures whose [SplitSheenKey] references any synthetic
     * Local Texture UUID, invoking [onBeforeDestroyTexture] and disposing each evicted GPU texture
     * via deferred destruction.
     */
    fun evictLocalTextures(): Int = lru.evictWhere { it.referencesLocalTexture() }

    fun clear() {
        val entries = lru.drainAll()
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, false)
        }
    }

    fun clearCpuOnly() {
        val _ = lru.drainAll()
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

internal class FilamentSplitSheenCache(
    engine: Engine,
    supportsSrgb8A8: Boolean,
    supportsSrgbAstc4x4: Boolean = false,
    supportsSrgbEtc2Rgba8: Boolean = false,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentSplitSheenCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed ->
        uploadPackedSheen(
            engine = engine,
            supportsSrgb8A8 = supportsSrgb8A8,
            supportsSrgbAstc4x4 = supportsSrgbAstc4x4,
            supportsSrgbEtc2Rgba8 = supportsSrgbEtc2Rgba8,
            stagingPool = stagingPool,
            packed = packed,
        )
    },
    destroyTextureFn = { tex, immediate -> destroyFilamentTexture(engine, textureDestroyer, tex, immediate) },
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SHEEN_BYTES

        private fun uploadPackedSheen(
            engine: Engine,
            supportsSrgb8A8: Boolean,
            supportsSrgbAstc4x4: Boolean,
            supportsSrgbEtc2Rgba8: Boolean,
            stagingPool: NativeBufferPool?,
            packed: PackedSheenResult,
        ): Entry<Texture>? {
            val uploaded = uploadPackedFilamentTexture(
                engine = engine,
                data = packed.data,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
                colorSpace = TextureColorSpace.SRGB,
                isSrgbSupported = { format ->
                    when (format) {
                        TexturePixelFormat.ASTC_4X4 -> supportsSrgbAstc4x4
                        TexturePixelFormat.ETC2_EAC_RGBA8 -> supportsSrgbEtc2Rgba8
                        TexturePixelFormat.RGBA8 -> supportsSrgb8A8
                        else -> false
                    }
                },
                stagingPool = stagingPool,
            ) ?: return null
            return Entry(
                texture = uploaded.texture,
                requiresShaderSrgbDecode = uploaded.requiresShaderSrgbDecode,
                outputTransform = packed.outputTransform,
                gpuBytes = uploaded.gpuBytes,
            )
        }
    }
}
