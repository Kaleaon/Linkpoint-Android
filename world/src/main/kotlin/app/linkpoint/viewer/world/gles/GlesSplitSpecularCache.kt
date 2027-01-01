package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Per-renderer bounded LRU cache of OpenGL ES 3.0 synthetic `GL_SRGB8_ALPHA8` GPU textures
 * uploaded from [PackedSpecularResult] for split `KHR_materials_specular` materials.
 *
 * Evicted or destroyed GL texture handles invoke [onBeforeDestroyTexture] before deletion so
 * retained draw caches scrub stale specular texture references cleanly.
 */
internal class GlesSplitSpecularCache(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedSpecularResult, Boolean) -> Entry?)? = null,
    deleteGlTexture: ((Int) -> Unit)? = null,
    glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = GlesSplitTextureCacheBase.DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) : GlesSplitTextureCacheBase<SplitSpecularKey, GlesSplitSpecularCache.Entry>(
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
        key: SplitSpecularKey,
        packed: PackedSpecularResult,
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

    /**
     * Evicts all cached synthetic GL specular textures whose [SplitSpecularKey] references
     * [sourceId] in either slot, invoking [onBeforeDestroyTexture], removing from
     * anisotropic tracking, and deleting each GL texture. Must be called on the GL thread
     * with a current EGL context.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached synthetic GL specular textures referencing any synthetic Local Texture
     * UUID. Must be called on the GL thread with a current EGL context.
     */
    fun evictLocalTextures(): Int = evictWhere { it.referencesLocalTexture() }

    internal fun uploadRgba8Gl(
        packed: PackedSpecularResult,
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

        /**
         * Borrows a direct staging buffer via [NativeBufferPool.withScratch] (or allocates a direct
         * fallback when [stagingPool] is null), copies [byteCount] bytes from [src], flips it, and
         * invokes synchronous [upload].
         */
        internal inline fun stageMipWithScratch(
            src: ByteArray,
            byteCount: Int,
            stagingPool: NativeBufferPool?,
            upload: (ByteBuffer) -> Unit,
        ) {
            GlesSplitTextureCacheBase.stageMipWithScratch(
                src = src,
                byteCount = byteCount,
                stagingPool = stagingPool,
                upload = upload,
            )
        }
    }
}
