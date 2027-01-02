package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.PackedDiffuseTransmissionResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of Filament synthetic `SRGB8_A8` (or `RGBA8` fallback) GPU
 * textures uploaded from [PackedDiffuseTransmissionResult] (`RGB` = sRGB color, `A` = linear factor)
 * sharing the `uSheenMap` sampler on `prim_lit_ext*` / `prim_lit_ext_fl2*`.
 */
internal open class FilamentDiffuseTransmissionCacheBase<T>(
    maxEntries: Int = FilamentDiffuseTransmissionCache.DEFAULT_MAX_ENTRIES,
    maxBytes: Long = FilamentDiffuseTransmissionCache.DEFAULT_MAX_BYTES,
    private val uploadTexture: (PackedDiffuseTransmissionResult) -> Entry<T>?,
    private val destroyTextureFn: (texture: T, immediate: Boolean) -> Unit,
) {
    internal data class Entry<T>(
        val texture: T,
        val requiresShaderSrgbDecode: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
        val width: Int = 1,
        val height: Int = 1,
    )

    private val lru = BoundedGpuLruCache<DiffuseTransmissionPackKey, Entry<T>>(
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
        key: DiffuseTransmissionPackKey,
        packed: PackedDiffuseTransmissionResult,
    ): Entry<T>? {
        if (key.hasDisallowedTextureId()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: DiffuseTransmissionPackKey): Entry<T>? = if (key.hasDisallowedTextureId()) null else lru.get(key)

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

internal class FilamentDiffuseTransmissionCache(
    engine: Engine,
    supportsSrgb8A8: Boolean,
    supportsSrgbAstc4x4: Boolean = false,
    supportsSrgbEtc2Rgba8: Boolean = false,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentDiffuseTransmissionCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed ->
        uploadPackedDiffuseTransmission(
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
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES

        private fun uploadPackedDiffuseTransmission(
            engine: Engine,
            supportsSrgb8A8: Boolean,
            supportsSrgbAstc4x4: Boolean,
            supportsSrgbEtc2Rgba8: Boolean,
            stagingPool: NativeBufferPool?,
            packed: PackedDiffuseTransmissionResult,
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
                width = packed.data.width,
                height = packed.data.height,
            )
        }
    }
}
