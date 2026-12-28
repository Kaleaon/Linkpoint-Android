package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import java.util.UUID

/**
 * Per-renderer OpenGL ES cache of tangent-space normal maps for legacy Second Life
 * `FaceAppearance.bumpiness` presets (`1..17`):
 * - Presets `3..17` (Woodgrain..Weave) are generated lazily once per GL context lifecycle as small
 *   tileable 64x64 `GL_RGBA` mipmapped textures (<= 320 KB total across all 15 presets).
 * - Presets `1` (`BRIGHTNESS`) and `2` (`DARKNESS`) are derived asynchronously on background
 *   decode workers via [GlesTextureCache] / `TextureFetcher` at `<= 128 px` and uploaded as
 *   top-down normal mip chains managed by `SharedTextureCacheCoordinator`.
 */
internal class GlesLegacyBumpCache(
    private val uploadNormalTexture: ((TextureData) -> Entry?)? = null,
    private val deleteGlTextures: ((IntArray) -> Unit)? = null,
    private val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    private val stagingPool: NativeBufferPool? = null,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
    )

    private val procedural = HashMap<Int, Entry>()
    private val anisotropicEligibleGlIds = HashSet<Int>()

    /** Maximum hardware anisotropy ceiling reported by the active GLES context (`>= 1.0f`). */
    var maxTextureAnisotropy: Float = sanitizeMaxAnisotropy(maxTextureAnisotropy)
        private set

    /** Whether the active GLES context supports `GL_EXT_texture_filter_anisotropic` (> 1.0x). */
    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    /** Active hardware anisotropic filtering level applied to mipmapped procedural bump textures (`>= 1.0f`). */
    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    /** Total GPU texture bytes currently resident for procedural legacy bump normal maps. */
    @Volatile
    var estimatedGpuBytes: Long = 0L
        private set

    /**
     * Invoked immediately before a cached procedural GL texture handle is deleted on [destroy] so
     * callers holding cached GL texture IDs can clear stale normal-map bindings before deletion.
     * Luminance-derived normal maps are owned by [GlesTextureCache] and scrubbed via
     * [GlesTextureCache.onBeforeDestroyTexture].
     */
    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    /** Configures the active GLES context hardware anisotropy ceiling (`GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT`). */
    fun configureAnisotropy(maxHardwareAnisotropy: Float) {
        maxTextureAnisotropy = sanitizeMaxAnisotropy(maxHardwareAnisotropy)
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(currentAnisotropy, maxTextureAnisotropy)
        if (clamped != currentAnisotropy) {
            currentAnisotropy = clamped
            applyAnisotropyToResidentTextures(clamped)
        }
    }

    /**
     * Update hardware anisotropic filtering on all resident mipmapped procedural bump textures
     * when the effective clamped level changes (mirroring [GlesTextureCache.setAnisotropy]),
     * without reloading textures or recreating the GL context.
     *
     * Returns `true` when the active anisotropy level changed.
     */
    fun setAnisotropy(requestedLevel: Float): Boolean {
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(requestedLevel, maxTextureAnisotropy)
        if (clamped == currentAnisotropy) return false
        currentAnisotropy = clamped
        applyAnisotropyToResidentTextures(clamped)
        return true
    }

    private fun applyAnisotropyToResidentTextures(clamped: Float) {
        if (!supportsAnisotropy || anisotropicEligibleGlIds.isEmpty()) return
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        try {
            for (glId in anisotropicEligibleGlIds) {
                glOps.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    clamped,
                )
            }
        } finally {
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }

    fun getOrCreate(
        bumpiness: Int,
        diffuseTextureId: UUID?,
        textures: GlesTextureCache? = null,
        priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
        distanceSq: Float = 0f,
    ): Entry? {
        val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
        if (LegacySurfaceMaterial.isProceduralBump(masked)) {
            procedural[masked]?.let { return it }
            val data = LegacySurfaceMaterial.generateProceduralBumpNormalMap(masked) ?: return null
            val uploaded = uploadNormalTexture?.invoke(data) ?: uploadRgba8NormalGl(data) ?: return null
            procedural[masked] = uploaded
            estimatedGpuBytes += estimateUploadedRgba8Bytes(data)
            return uploaded
        }
        val usage = LegacySurfaceMaterial.luminanceBumpUsage(masked)
        if (usage != null && diffuseTextureId != null &&
            !isDisallowedLuminanceBumpDiffuseId(diffuseTextureId) && textures != null
        ) {
            val glesTex = textures.get(
                id = diffuseTextureId,
                highPriority = false,
                targetMaxDimension = LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM,
                allowCompactRgb565 = false,
                usage = usage,
            )
            if (glesTex == null) {
                textures.enqueuePriority(
                    id = diffuseTextureId,
                    priorityTier = priorityTier,
                    distanceSq = distanceSq,
                    targetMaxDimension = LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM,
                    highPriority = false,
                    allowCompactRgb565 = false,
                    usage = usage,
                )
                return null
            }
            return Entry(glId = glesTex.glId, isTopDown = glesTex.isTopDown)
        }
        return null
    }

    /** Deletes all procedural GL textures on renderer teardown / context loss. */
    fun destroy() {
        if (procedural.isEmpty()) {
            anisotropicEligibleGlIds.clear()
            estimatedGpuBytes = 0L
            return
        }
        val ids = IntArray(procedural.size)
        var idx = 0
        for (entry in procedural.values) {
            ids[idx++] = entry.glId
        }
        procedural.clear()
        anisotropicEligibleGlIds.clear()
        estimatedGpuBytes = 0L
        for (oldGlId in ids) {
            if (oldGlId != 0) {
                onBeforeDestroyTexture?.invoke(oldGlId)
            }
        }
        val deleteOverride = deleteGlTextures
        if (deleteOverride != null) {
            deleteOverride(ids)
        } else {
            for (id in ids) {
                if (id != 0) {
                    glOps.glDeleteTexture(id)
                }
            }
        }
    }

    /** Clears procedural map and anisotropy state without GL calls after an EGL context loss. */
    fun resetAfterContextLoss() {
        procedural.clear()
        anisotropicEligibleGlIds.clear()
        estimatedGpuBytes = 0L
        maxTextureAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        currentAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
    }

    private fun drainGlErrors() {
        var drained = 0
        while (drained < MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
            drained++
        }
    }

    private fun deleteTexture(id: Int) {
        val deleteOverride = deleteGlTextures
        if (deleteOverride != null) {
            deleteOverride(intArrayOf(id))
        } else {
            glOps.glDeleteTexture(id)
        }
    }

    internal fun uploadRgba8NormalGl(data: TextureData): Entry? {
        if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
        val w = data.width
        val h = data.height
        if (w <= 0 || h <= 0) return null
        val base = data.levels.firstOrNull() ?: return null
        if (base.size < w * h * 4) return null

        val isPot = GlesTextureCache.isPowerOfTwo(w) && GlesTextureCache.isPowerOfTwo(h)
        val expectedLevels = GlesTextureCache.fullMipLevelCount(w, h)
        val hasCompletePotMipChain = isPot &&
            expectedLevels > 1 &&
            data.levels.size >= expectedLevels &&
            hasValidRgba8MipSizes(data.levels, w, h, expectedLevels)
        val useMipmapFilter = hasCompletePotMipChain
        val levelsToUpload = if (useMipmapFilter) expectedLevels else 1
        val wrapMode = if (isPot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE

        val id = glOps.glGenTexture()
        if (id == 0) return null
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        glOps.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        val uploadError = try {
            drainGlErrors()
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
            if (useMipmapFilter && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            var mipW = w
            var mipH = h
            for (level in 0 until levelsToUpload) {
                val levelBytes = data.levels[level]
                val byteCount = mipW * mipH * 4
                GlesSplitSpecularCache.stageMipWithScratch(
                    src = levelBytes,
                    byteCount = byteCount,
                    stagingPool = stagingPool,
                ) { buf ->
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        level,
                        GLES20.GL_RGBA,
                        mipW,
                        mipH,
                        0,
                        GLES20.GL_RGBA,
                        GLES20.GL_UNSIGNED_BYTE,
                        buf,
                    )
                }
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            glOps.glGetError()
        } finally {
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteTexture(id)
            return null
        }
        if (useMipmapFilter) {
            val _ = anisotropicEligibleGlIds.add(id)
        }
        return Entry(glId = id, isTopDown = data.isTopDown)
    }

    companion object {
        private const val MAX_GL_ERROR_DRAIN_COUNT = 8
        internal fun isDisallowedLuminanceBumpDiffuseId(diffuseTextureId: UUID): Boolean = (diffuseTextureId.mostSignificantBits == 0L && diffuseTextureId.leastSignificantBits == 0L) ||
            AvatarTextureSlots.isBomSentinel(diffuseTextureId) ||
            AvatarTextureSlots.isInvisibleTexture(diffuseTextureId)

        private fun sanitizeMaxAnisotropy(maxHardwareAnisotropy: Float): Float = if (maxHardwareAnisotropy.isFinite() &&
            maxHardwareAnisotropy >= GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        ) {
            maxHardwareAnisotropy
        } else {
            GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        }

        private fun hasValidRgba8MipSizes(
            levels: List<ByteArray>,
            width: Int,
            height: Int,
            expectedLevels: Int,
        ): Boolean {
            var mipW = width
            var mipH = height
            for (level in 0 until expectedLevels) {
                if (levels[level].size < mipW * mipH * 4) return false
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            return true
        }

        private fun estimateUploadedRgba8Bytes(data: TextureData): Long {
            val w = data.width
            val h = data.height
            if (w <= 0 || h <= 0) return 0L
            val isPot = GlesTextureCache.isPowerOfTwo(w) && GlesTextureCache.isPowerOfTwo(h)
            val expectedLevels = GlesTextureCache.fullMipLevelCount(w, h)
            val hasCompletePotMipChain = isPot &&
                expectedLevels > 1 &&
                data.levels.size >= expectedLevels &&
                hasValidRgba8MipSizes(data.levels, w, h, expectedLevels)
            val levelsToUpload = if (hasCompletePotMipChain) expectedLevels else 1
            var totalBytes = 0L
            var mipW = w
            var mipH = h
            for (level in 0 until levelsToUpload) {
                totalBytes += mipW.toLong() * mipH.toLong() * 4L
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            return totalBytes
        }
    }
}
