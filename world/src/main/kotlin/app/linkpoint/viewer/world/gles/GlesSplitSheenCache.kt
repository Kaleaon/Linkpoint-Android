package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId

/**
 * Per-renderer bounded LRU cache of OpenGL ES 3.0 synthetic `GL_SRGB8_ALPHA8` GPU textures
 * uploaded from [PackedSheenResult] for split `KHR_materials_sheen` materials.
 *
 * Evicted or destroyed GL texture handles invoke [onBeforeDestroyTexture] before deletion so
 * retained draw caches scrub stale sheen texture references cleanly.
 */
internal class GlesSplitSheenCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedSheenResult, Boolean) -> Entry?)? = null,
    deleteGlTexture: ((Int) -> Unit)? = null,
    glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = GlesSplitTextureCacheBase.DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) : GlesSplitTextureCacheBase<SplitSheenKey, GlesSplitSheenCache.Entry>(
    maxEntries = maxEntries,
    maxBytes = maxBytes,
    entryGlId = Entry::glId,
    entryGpuBytes = Entry::gpuBytes,
    stagingPool = stagingPool,
    deleteGlTexture = deleteGlTexture,
    glOps = glOps,
    maxTextureSize = maxTextureSize,
    isEs3 = isEs3,
    maxTextureAnisotropy = maxTextureAnisotropy,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
        val isSrgb: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    fun getOrUpload(
        key: SplitSheenKey,
        packed: PackedSheenResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? {
        if (key.hasDisallowedTextureId()) return null
        getCached(key)?.let { return it }
        val uploaded = uploadTexture?.invoke(packed, useSrgbInternalFormat)
            ?: uploadRgba8Gl(packed, useSrgbInternalFormat)
            ?: return null
        putCached(key, uploaded)
        return uploaded
    }

    internal fun uploadRgba8Gl(
        packed: PackedSheenResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? = uploadRgba8Texture(
        data = packed.data,
        useSrgbInternalFormat = useSrgbInternalFormat,
    ) { glId, isTopDown, isSrgb, gpuBytes ->
        Entry(
            glId = glId,
            isTopDown = isTopDown,
            isSrgb = isSrgb,
            outputTransform = packed.outputTransform,
            gpuBytes = gpuBytes,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES
    }
}
