package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.util.UUID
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

    private val lru = BoundedGpuLruCache<SplitSpecularKey, Entry<T>>(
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

    fun getOrUpload(key: SplitSpecularKey, packed: PackedSpecularResult): Entry<T>? {
        if (key.hasDisallowedTextureId()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture(packed) ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: SplitSpecularKey): Entry<T>? = lru.get(key)

    /**
     * Evicts all cached GPU split-specular textures whose [SplitSpecularKey] references [sourceId]
     * in either texture slot, invoking [onBeforeDestroyTexture] and disposing each evicted GPU
     * texture via deferred destruction.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached GPU split-specular textures whose [SplitSpecularKey] references any
     * synthetic Local Texture UUID, invoking [onBeforeDestroyTexture] and disposing each evicted
     * GPU texture via deferred destruction.
     */
    fun evictLocalTextures(): Int = lru.evictWhere { it.referencesLocalTexture() }

    /**
     * Flushes all cached synthetic specular textures during active rendering (texture cache
     * invalidation, memory trims, or region changes), deferring disposal safely so in-flight
     * Filament frames are never invalidated mid-commit.
     */
    fun clear() {
        val entries = lru.drainAll()
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, false)
        }
    }

    /** Updates entry and byte limits and immediately evicts eldest textures exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        lru.resize(newMaxEntries, newMaxBytes)
    }

    /** Evicts cached synthetic specular textures under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        lru.trimMemory(aggressive)
    }

    /** Destroys all cached synthetic specular textures immediately (renderer teardown). */
    fun destroy() {
        val entries = lru.drainAll()
        for (entry in entries) {
            onBeforeDestroyTexture?.invoke(entry.texture)
            destroyTextureFn(entry.texture, true)
        }
    }
}

internal class FilamentSplitSpecularCache(
    engine: Engine,
    supportsSrgb8A8: Boolean,
    supportsSrgbAstc4x4: Boolean = false,
    supportsSrgbEtc2Rgba8: Boolean = false,
    textureDestroyer: FilamentTextureDestroyer? = null,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
) : FilamentSplitSpecularCacheBase<Texture>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    uploadTexture = { packed ->
        uploadPackedSpecular(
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
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES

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
            app.linkpoint.viewer.world.stageAndUploadMipLevel(
                src = src,
                width = width,
                height = height,
                bytesPerPixel = 4,
                isTopDown = isTopDown,
                stagingPool = stagingPool,
                upload = upload,
            )
        }

        private fun uploadPackedSpecular(
            engine: Engine,
            supportsSrgb8A8: Boolean,
            supportsSrgbAstc4x4: Boolean,
            supportsSrgbEtc2Rgba8: Boolean,
            stagingPool: NativeBufferPool?,
            packed: PackedSpecularResult,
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
