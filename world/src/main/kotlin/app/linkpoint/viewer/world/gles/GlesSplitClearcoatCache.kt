package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of OpenGL ES 3.0 synthetic linear `GL_RG8` GPU textures
 * uploaded from [PackedClearcoatResult] for split `KHR_materials_clearcoat` materials.
 *
 * Evicted or destroyed GL texture handles invoke [onBeforeDestroyTexture] before deletion so
 * retained draw caches scrub stale clearcoat texture references cleanly.
 */
internal class GlesSplitClearcoatCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedClearcoatResult) -> Entry?)? = null,
    deleteGlTexture: ((Int) -> Unit)? = null,
    glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = GlesSplitTextureCacheBase.DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) : GlesSplitTextureCacheBase<SplitClearcoatKey, GlesSplitClearcoatCache.Entry>(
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
        key: SplitClearcoatKey,
        packed: PackedClearcoatResult,
    ): Entry? {
        if (key.hasDisallowedTextureId()) return null
        getCached(key)?.let { return it }
        val uploaded = uploadTexture?.invoke(packed)
            ?: uploadRg8Gl(packed)
            ?: return null
        putCached(key, uploaded)
        return uploaded
    }

    /**
     * Evicts all cached synthetic GL clearcoat textures whose [SplitClearcoatKey] references
     * [sourceId] in either slot, invoking [onBeforeDestroyTexture], removing from
     * anisotropic tracking, and deleting each GL texture. Must be called on the GL thread
     * with a current EGL context.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached synthetic GL clearcoat textures referencing any synthetic Local Texture
     * UUID. Must be called on the GL thread with a current EGL context.
     */
    fun evictLocalTextures(): Int = evictWhere { it.referencesLocalTexture() }

    internal fun uploadRg8Gl(packed: PackedClearcoatResult): Entry? = uploadRg8Texture(
        data = packed.data,
        clampOversizedRg8 = false,
    ) { glId, isTopDown, gpuBytes ->
        Entry(
            glId = glId,
            isTopDown = isTopDown,
            outputTransform = packed.outputTransform,
            gpuBytes = gpuBytes,
        )
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_CLEARCOAT_BYTES

        fun fromBudget(
            budget: MemoryBudgetProfile,
            stagingPool: NativeBufferPool? = null,
        ): GlesSplitClearcoatCache = GlesSplitClearcoatCache(
            maxEntries = budget.gpuSplitClearcoatCacheEntries,
            maxBytes = budget.gpuSplitClearcoatCacheBytes,
            stagingPool = stagingPool,
        )
    }
}
