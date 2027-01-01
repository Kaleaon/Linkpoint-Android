package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms

/**
 * Per-renderer bounded LRU cache of OpenGL ES 3.0 synthetic linear `GL_RG8` GPU textures
 * uploaded from [PackedTransmissionThicknessResult] for split `KHR_materials_transmission` +
 * `KHR_materials_volume` (`thicknessTexture`) materials.
 *
 * Evicted or destroyed GL texture handles invoke [onBeforeDestroyTexture] before deletion so
 * retained draw caches scrub stale transmission/thickness texture references cleanly.
 */
internal class GlesSplitTransmissionThicknessCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedTransmissionThicknessResult) -> Entry?)? = null,
    deleteGlTexture: ((Int) -> Unit)? = null,
    glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = GlesSplitTextureCacheBase.DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) : GlesSplitTextureCacheBase<SplitTransmissionThicknessKey, GlesSplitTransmissionThicknessCache.Entry>(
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
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    fun getOrUpload(
        key: SplitTransmissionThicknessKey,
        packed: PackedTransmissionThicknessResult,
    ): Entry? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        getCached(key)?.let { return it }
        val uploaded = uploadTexture?.invoke(packed)
            ?: uploadRg8Gl(packed)
            ?: return null
        putCached(key, uploaded)
        return uploaded
    }

    override fun peek(key: SplitTransmissionThicknessKey): Entry? = if (key.hasUnsupportedTransforms()) {
        null
    } else {
        super.peek(key)
    }

    internal fun uploadRg8Gl(packed: PackedTransmissionThicknessResult): Entry? = uploadRg8Texture(
        data = packed.data,
        clampOversizedRg8 = true,
    ) { glId, isTopDown, gpuBytes ->
        Entry(
            glId = glId,
            isTopDown = isTopDown,
            outputTransform = packed.outputTransform,
            gpuBytes = gpuBytes,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES
    }
}
