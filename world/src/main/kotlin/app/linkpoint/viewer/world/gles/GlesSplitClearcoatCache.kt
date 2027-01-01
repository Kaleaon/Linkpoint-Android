package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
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
    private val stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedClearcoatResult) -> Entry?)? = null,
    private val deleteGlTexture: ((Int) -> Unit)? = null,
    private val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    private val anisotropicEligibleGlIds = HashSet<Int>()

    private val lru = BoundedGpuLruCache<SplitClearcoatKey, Entry>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        bytesOf = { it.gpuBytes },
        onEvict = { entry ->
            if (entry.glId != 0) {
                val _ = anisotropicEligibleGlIds.remove(entry.glId)
                onBeforeDestroyTexture?.invoke(entry.glId)
                deleteTexture(entry.glId)
            }
        },
    )

    val maxEntries: Int get() = lru.maxEntries
    val maxBytes: Long get() = lru.maxBytes

    var maxTextureSize: Int = sanitizeMaxTextureSize(maxTextureSize)
        private set

    var isEs3: Boolean = isEs3
        private set

    var maxTextureAnisotropy: Float = sanitizeMaxAnisotropy(maxTextureAnisotropy)
        private set

    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = lru.estimatedBytes

    fun configureContext(
        maxTextureSize: Int,
        isEs3: Boolean,
        maxHardwareAnisotropy: Float,
    ) {
        this.maxTextureSize = sanitizeMaxTextureSize(maxTextureSize)
        this.isEs3 = isEs3
        maxTextureAnisotropy = sanitizeMaxAnisotropy(maxHardwareAnisotropy)
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(currentAnisotropy, maxTextureAnisotropy)
        if (clamped != currentAnisotropy) {
            currentAnisotropy = clamped
            applyAnisotropyToResidentTextures(clamped)
        }
    }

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

    fun getOrUpload(
        key: SplitClearcoatKey,
        packed: PackedClearcoatResult,
    ): Entry? {
        if (key.hasDisallowedTextureId()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture?.invoke(packed)
            ?: uploadRg8Gl(packed)
            ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: SplitClearcoatKey): Entry? = lru.get(key)

    /**
     * Evicts all cached synthetic GL clearcoat textures whose [SplitClearcoatKey] references
     * [sourceId] in either slot, invoking [onBeforeDestroyTexture], removing from
     * [anisotropicEligibleGlIds], and deleting each GL texture. Must be called on the GL thread
     * with a current EGL context.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached synthetic GL clearcoat textures referencing any synthetic Local Texture
     * UUID. Must be called on the GL thread with a current EGL context.
     */
    fun evictLocalTextures(): Int = lru.evictWhere { it.referencesLocalTexture() }

    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        lru.resize(newMaxEntries, newMaxBytes)
    }

    fun trimMemory(aggressive: Boolean) {
        lru.trimMemory(aggressive)
    }

    fun clear() {
        val entries = lru.drainAll()
        anisotropicEligibleGlIds.clear()
        for (entry in entries) {
            if (entry.glId != 0) {
                onBeforeDestroyTexture?.invoke(entry.glId)
                deleteTexture(entry.glId)
            }
        }
    }

    fun destroy() {
        clear()
    }

    fun resetAfterContextLoss() {
        lru.clearWithoutEviction()
        anisotropicEligibleGlIds.clear()
        maxTextureAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        currentAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
    }

    private fun drainGlErrors() {
        var drained = 0
        while (drained < MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
            drained++
        }
    }

    internal fun uploadRg8Gl(packed: PackedClearcoatResult): Entry? {
        if (!isEs3) return null
        val data = packed.data
        if (data.pixelFormat != TexturePixelFormat.RG8) return null
        val rawW = data.width
        val rawH = data.height
        if (rawW <= 0 || rawH <= 0 || data.levels.isEmpty()) return null
        if (data.levels[0].size < rawW * rawH * 2) return null

        val safeLimit = maxTextureSize.coerceAtLeast(1)
        var uploadW = rawW
        var uploadH = rawH
        var startLevel = 0
        if (rawW > safeLimit || rawH > safeLimit) {
            while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < data.levels.size) {
                uploadW = (uploadW / 2).coerceAtLeast(1)
                uploadH = (uploadH / 2).coerceAtLeast(1)
                startLevel++
            }
            if (uploadW > safeLimit || uploadH > safeLimit || data.levels[startLevel].size < uploadW * uploadH * 2) {
                return null
            }
        }

        val expectedFull = GlesTextureCache.fullMipLevelCount(uploadW, uploadH)
        var validLevels = 0
        var checkW = uploadW
        var checkH = uploadH
        for (srcIdx in startLevel until data.levels.size) {
            if (validLevels >= expectedFull) break
            if (data.levels[srcIdx].size < checkW * checkH * 2) break
            validLevels++
            if (checkW == 1 && checkH == 1) break
            checkW = (checkW / 2).coerceAtLeast(1)
            checkH = (checkH / 2).coerceAtLeast(1)
        }
        if (validLevels <= 0) return null

        val useMipmapFilter = validLevels > 1
        val levelsToUpload = if (useMipmapFilter) validLevels else 1
        val maxLevelToSet = if (useMipmapFilter && levelsToUpload < expectedFull) {
            levelsToUpload - 1
        } else {
            null
        }
        val anisotropicEligible = useMipmapFilter

        val glId = glOps.glGenTexture()
        if (glId == 0) return null

        var gpuBytes = 0L
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        glOps.glBindTexture(GLES20.GL_TEXTURE_2D, glId)
        val uploadError = try {
            drainGlErrors()
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            if (maxLevelToSet != null) {
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, maxLevelToSet)
            }
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)

            var mipW = uploadW
            var mipH = uploadH
            for (dstLevel in 0 until levelsToUpload) {
                val src = data.levels[startLevel + dstLevel]
                val byteCount = mipW * mipH * 2
                GlesSplitSpecularCache.stageMipWithScratch(
                    src = src,
                    byteCount = byteCount,
                    stagingPool = stagingPool,
                ) { buf ->
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        GLES30.GL_RG8,
                        mipW,
                        mipH,
                        0,
                        GLES30.GL_RG,
                        GLES20.GL_UNSIGNED_BYTE,
                        buf,
                    )
                }
                gpuBytes += byteCount.toLong()
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            glOps.glGetError()
        } finally {
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }

        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteTexture(glId)
            return null
        }
        if (anisotropicEligible) {
            val _ = anisotropicEligibleGlIds.add(glId)
        }
        return Entry(
            glId = glId,
            isTopDown = data.isTopDown,
            outputTransform = packed.outputTransform,
            gpuBytes = gpuBytes,
        )
    }

    private fun deleteTexture(glId: Int) {
        val override = deleteGlTexture
        if (override != null) {
            override(glId)
        } else {
            glOps.glDeleteTexture(glId)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES / 2L
        private const val DEFAULT_MAX_TEXTURE_SIZE = 2048
        private const val MAX_GL_ERROR_DRAIN_COUNT = 8

        private fun sanitizeMaxTextureSize(maxTextureSize: Int): Int = if (maxTextureSize > 0) {
            maxTextureSize
        } else {
            DEFAULT_MAX_TEXTURE_SIZE
        }

        private fun sanitizeMaxAnisotropy(maxHardwareAnisotropy: Float): Float = if (maxHardwareAnisotropy.isFinite() &&
            maxHardwareAnisotropy >= GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        ) {
            maxHardwareAnisotropy
        } else {
            GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        }
    }
}
