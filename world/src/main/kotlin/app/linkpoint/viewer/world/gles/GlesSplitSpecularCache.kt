package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.LinkedHashMap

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
    private val stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedSpecularResult, Boolean) -> Entry?)? = null,
    private val deleteGlTexture: ((Int) -> Unit)? = null,
    private val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
        val isSrgb: Boolean,
        val outputTransform: TextureTransform,
        val gpuBytes: Long,
    )

    var maxEntries: Int = maxEntries.coerceAtLeast(1)
        private set

    var maxBytes: Long = maxBytes.coerceAtLeast(1L)
        private set

    var maxTextureSize: Int = sanitizeMaxTextureSize(maxTextureSize)
        private set

    var isEs3: Boolean = isEs3
        private set

    /** Maximum hardware anisotropy ceiling reported by the active GLES context (`>= 1.0f`). */
    var maxTextureAnisotropy: Float = sanitizeMaxAnisotropy(maxTextureAnisotropy)
        private set

    /** Whether the active GLES context supports `GL_EXT_texture_filter_anisotropic` (> 1.0x). */
    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    /** Active hardware anisotropic filtering level applied to mipmapped split specular textures (`>= 1.0f`). */
    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    private val lru = LinkedHashMap<SplitSpecularKey, Entry>(16, 0.75f, true)
    private val anisotropicEligibleGlIds = HashSet<Int>()
    private var currentBytes: Long = 0L

    /** Invoked immediately before a synthetic GL texture handle is deleted on eviction or teardown. */
    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = currentBytes

    /**
     * Configures active GLES context capabilities (`GL_MAX_TEXTURE_SIZE`, ES 3.0 availability, and
     * `GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT`).
     */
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

    /**
     * Updates hardware anisotropic filtering on all resident mipmapped split specular textures when
     * the effective clamped level changes, without reloading textures or recreating the GL context.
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

    fun getOrUpload(
        key: SplitSpecularKey,
        packed: PackedSpecularResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? {
        if (key.hasDisallowedTextureId()) return null
        lru[key]?.let { return it }
        val uploaded = uploadTexture?.invoke(packed, useSrgbInternalFormat)
            ?: uploadRgba8Gl(packed, useSrgbInternalFormat)
            ?: return null
        lru[key] = uploaded
        currentBytes += uploaded.gpuBytes
        evictIfNeeded(protectKey = key)
        return uploaded
    }

    fun peek(key: SplitSpecularKey): Entry? = lru[key]

    /** Updates entry and byte limits and immediately evicts eldest GL textures exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        maxEntries = newMaxEntries.coerceAtLeast(1)
        maxBytes = newMaxBytes.coerceAtLeast(1L)
        evictToLimits(targetEntries = maxEntries, targetBytes = maxBytes, protectKey = null, keepAtLeastOne = false)
    }

    /** Evicts cached synthetic GL specular textures under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            evictToLimits(targetEntries = 0, targetBytes = 0L, protectKey = null, keepAtLeastOne = false)
        } else {
            val targetEntries = minOf(maxEntries / 2, lru.size / 2)
            val targetBytes = minOf(maxBytes / 2L, currentBytes / 2L)
            evictToLimits(targetEntries = targetEntries, targetBytes = targetBytes, protectKey = null, keepAtLeastOne = false)
        }
    }

    /**
     * Flushes all cached synthetic GL textures on active invalidation, memory trims, or region
     * changes. Must be called on the GL thread with a current EGL context.
     */
    fun clear() {
        val entries = lru.values.toList()
        lru.clear()
        anisotropicEligibleGlIds.clear()
        currentBytes = 0L
        for (entry in entries) {
            if (entry.glId != 0) {
                onBeforeDestroyTexture?.invoke(entry.glId)
                deleteTexture(entry.glId)
            }
        }
    }

    /** Deletes all synthetic GL textures on renderer teardown. */
    fun destroy() {
        clear()
    }

    /** Clears cache state without GL calls after EGL context loss. */
    fun resetAfterContextLoss() {
        lru.clear()
        anisotropicEligibleGlIds.clear()
        currentBytes = 0L
        maxTextureAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        currentAnisotropy = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
    }

    private fun evictIfNeeded(protectKey: SplitSpecularKey) {
        evictToLimits(targetEntries = maxEntries, targetBytes = maxBytes, protectKey = protectKey, keepAtLeastOne = true)
    }

    private fun evictToLimits(
        targetEntries: Int,
        targetBytes: Long,
        protectKey: SplitSpecularKey?,
        keepAtLeastOne: Boolean,
    ) {
        val iter = lru.entries.iterator()
        while (
            iter.hasNext() &&
            (lru.size > targetEntries || (currentBytes > targetBytes && (!keepAtLeastOne || lru.size > 1)))
        ) {
            val eldest = iter.next()
            if (protectKey != null && eldest.key == protectKey) continue
            currentBytes = (currentBytes - eldest.value.gpuBytes).coerceAtLeast(0L)
            iter.remove()
            if (eldest.value.glId != 0) {
                val _ = anisotropicEligibleGlIds.remove(eldest.value.glId)
                onBeforeDestroyTexture?.invoke(eldest.value.glId)
                deleteTexture(eldest.value.glId)
            }
        }
    }

    private fun drainGlErrors() {
        var drained = 0
        while (drained < MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
            drained++
        }
    }

    internal fun uploadRgba8Gl(
        packed: PackedSpecularResult,
        useSrgbInternalFormat: Boolean,
    ): Entry? {
        val data = packed.data
        if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
        val rawW = data.width
        val rawH = data.height
        if (rawW <= 0 || rawH <= 0 || data.levels.isEmpty()) return null
        if (data.levels[0].size < rawW * rawH * 4) return null

        val safeLimit = maxTextureSize.coerceAtLeast(1)
        var uploadLevels: List<ByteArray>
        var uploadW = rawW
        var uploadH = rawH
        var startLevel = 0

        if (rawW > safeLimit || rawH > safeLimit) {
            while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < data.levels.size) {
                uploadW = (uploadW / 2).coerceAtLeast(1)
                uploadH = (uploadH / 2).coerceAtLeast(1)
                startLevel++
            }
            val canReuseLowerMip = uploadW <= safeLimit &&
                uploadH <= safeLimit &&
                data.levels[startLevel].size >= uploadW * uploadH * 4
            if (canReuseLowerMip) {
                uploadLevels = data.levels
            } else {
                val clamped = clampTextureForUpload(data, safeLimit)
                if (clamped.width <= 0 || clamped.height <= 0 || clamped.rgba.size < clamped.width * clamped.height * 4) {
                    return null
                }
                uploadW = clamped.width
                uploadH = clamped.height
                startLevel = 0
                uploadLevels = listOf(clamped.rgba)
            }
        } else {
            uploadLevels = data.levels
        }

        val expectedFull = GlesTextureCache.fullMipLevelCount(uploadW, uploadH)
        var validLevels = 0
        var checkW = uploadW
        var checkH = uploadH
        for (srcIdx in startLevel until uploadLevels.size) {
            if (validLevels >= expectedFull) break
            if (uploadLevels[srcIdx].size < checkW * checkH * 4) break
            validLevels++
            if (checkW == 1 && checkH == 1) break
            checkW = (checkW / 2).coerceAtLeast(1)
            checkH = (checkH / 2).coerceAtLeast(1)
        }
        if (validLevels <= 0) return null

        val isPot = GlesTextureCache.isPowerOfTwo(uploadW) && GlesTextureCache.isPowerOfTwo(uploadH)
        val wrapMode = if (isEs3 || isPot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val useMipmapFilter = if (isEs3) {
            validLevels > 1
        } else {
            isPot && expectedFull > 1 && validLevels >= expectedFull
        }
        val levelsToUpload = if (useMipmapFilter) {
            if (isEs3) validLevels else expectedFull
        } else {
            1
        }
        val maxLevelToSet = if (isEs3 && useMipmapFilter && levelsToUpload < expectedFull) {
            levelsToUpload - 1
        } else {
            null
        }
        val useHardwareSrgb = isEs3 && useSrgbInternalFormat
        val internalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES20.GL_RGBA
        val anisotropicEligible = useMipmapFilter && wrapMode == GLES20.GL_REPEAT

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
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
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
                val src = uploadLevels[startLevel + dstLevel]
                val byteCount = mipW * mipH * 4
                stageMipWithScratch(
                    src = src,
                    byteCount = byteCount,
                    stagingPool = stagingPool,
                ) { buf ->
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        internalFormat,
                        mipW,
                        mipH,
                        0,
                        GLES20.GL_RGBA,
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
            isSrgb = useHardwareSrgb,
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
        const val DEFAULT_MAX_BYTES: Long = RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES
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
            if (stagingPool != null) {
                stagingPool.withScratch(byteCount) { buf ->
                    val _ = buf.put(src, 0, byteCount)
                    val _ = buf.flip()
                    upload(buf)
                }
            } else {
                val buf = ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder())
                val _ = buf.put(src, 0, byteCount)
                val _ = buf.flip()
                upload(buf)
            }
        }
    }
}
