package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms
import app.linkpoint.viewer.world.shared.referencesLocalTexture
import app.linkpoint.viewer.world.shared.referencesSourceTexture
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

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
    private val stagingPool: NativeBufferPool? = null,
    private val uploadTexture: ((PackedTransmissionThicknessResult) -> Entry?)? = null,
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

    private val lru = BoundedGpuLruCache<SplitTransmissionThicknessKey, Entry>(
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

    /** Maximum hardware anisotropy ceiling reported by the active GLES context (`>= 1.0f`). */
    var maxTextureAnisotropy: Float = sanitizeMaxAnisotropy(maxTextureAnisotropy)
        private set

    /** Whether the active GLES context supports `GL_EXT_texture_filter_anisotropic` (> 1.0x). */
    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    /** Active hardware anisotropic filtering level applied to mipmapped split transmission/thickness textures (`>= 1.0f`). */
    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    /** Invoked immediately before a synthetic GL texture handle is deleted on eviction or teardown. */
    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    val size: Int get() = lru.size
    val estimatedGpuBytes: Long get() = lru.estimatedBytes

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
     * Updates hardware anisotropic filtering on all resident mipmapped split transmission/thickness
     * textures when the effective clamped level changes, without reloading textures or recreating
     * the GL context.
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
        key: SplitTransmissionThicknessKey,
        packed: PackedTransmissionThicknessResult,
    ): Entry? {
        if (key.hasDisallowedTextureId() || key.hasUnsupportedTransforms()) return null
        lru.get(key)?.let { return it }
        val uploaded = uploadTexture?.invoke(packed)
            ?: uploadRg8Gl(packed)
            ?: return null
        lru.put(key, uploaded)
        return uploaded
    }

    fun peek(key: SplitTransmissionThicknessKey): Entry? = if (key.hasUnsupportedTransforms()) null else lru.get(key)

    /**
     * Evicts all cached synthetic GL transmission/thickness textures whose
     * [SplitTransmissionThicknessKey] references [sourceId] in either slot, invoking
     * [onBeforeDestroyTexture], removing from [anisotropicEligibleGlIds], and deleting each GL
     * texture. Must be called on the GL thread with a current EGL context.
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = lru.evictWhere { it.referencesSourceTexture(sourceId) }

    /**
     * Evicts all cached synthetic GL transmission/thickness textures referencing any synthetic
     * Local Texture UUID. Must be called on the GL thread with a current EGL context.
     */
    fun evictLocalTextures(): Int = lru.evictWhere { it.referencesLocalTexture() }

    /** Updates entry and byte limits and immediately evicts eldest GL textures exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        lru.resize(newMaxEntries, newMaxBytes)
    }

    /** Evicts cached synthetic GL transmission/thickness textures under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        lru.trimMemory(aggressive)
    }

    /**
     * Flushes all cached synthetic GL textures on active invalidation, memory trims, or region
     * changes. Must be called on the GL thread with a current EGL context.
     */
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

    /** Deletes all synthetic GL textures on renderer teardown. */
    fun destroy() {
        clear()
    }

    /** Clears cache state without GL calls after EGL context loss. */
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

    internal fun uploadRg8Gl(packed: PackedTransmissionThicknessResult): Entry? {
        if (!isEs3) return null
        val data = packed.data
        if (data.pixelFormat != TexturePixelFormat.RG8) return null
        val rawW = data.width
        val rawH = data.height
        if (rawW <= 0 || rawH <= 0 || data.levels.isEmpty()) return null
        if (data.levels[0].size < rawW * rawH * BYTES_PER_PIXEL) return null

        val safeLimit = maxTextureSize.coerceAtLeast(1)
        val uploadLevels: List<ByteArray>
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
                data.levels[startLevel].size >= uploadW * uploadH * BYTES_PER_PIXEL
            if (canReuseLowerMip) {
                uploadLevels = data.levels
            } else {
                val (clampedW, clampedH, clampedBytes) = clampRg8ForUpload(
                    src = data.levels[0],
                    width = rawW,
                    height = rawH,
                    maxDimension = safeLimit,
                )
                if (clampedW <= 0 || clampedH <= 0 || clampedBytes.size < clampedW * clampedH * BYTES_PER_PIXEL) {
                    return null
                }
                uploadW = clampedW
                uploadH = clampedH
                startLevel = 0
                uploadLevels = listOf(clampedBytes)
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
            if (uploadLevels[srcIdx].size < checkW * checkH * BYTES_PER_PIXEL) break
            validLevels++
            if (checkW == 1 && checkH == 1) break
            checkW = (checkW / 2).coerceAtLeast(1)
            checkH = (checkH / 2).coerceAtLeast(1)
        }
        if (validLevels <= 0) return null

        val wrapMode = GLES20.GL_REPEAT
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
                val byteCount = mipW * mipH * BYTES_PER_PIXEL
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
        const val DEFAULT_MAX_ENTRIES: Int =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_ENTRIES
        const val DEFAULT_MAX_BYTES: Long =
            RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_TRANSMISSION_THICKNESS_BYTES
        private const val BYTES_PER_PIXEL = 2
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

        private fun clampRg8ForUpload(
            src: ByteArray,
            width: Int,
            height: Int,
            maxDimension: Int,
        ): Triple<Int, Int, ByteArray> {
            val limit = maxDimension.coerceAtLeast(1)
            val maxRaw = max(width, height)
            val scale = limit.toDouble() / maxRaw.toDouble()
            val outW = max(1, (width * scale).roundToInt()).coerceAtMost(limit)
            val outH = max(1, (height * scale).roundToInt()).coerceAtMost(limit)
            val dst = ByteArray(outW * outH * BYTES_PER_PIXEL)
            for (y in 0 until outH) {
                val srcY = ((y.toLong() * height) / outH).toInt().coerceIn(0, height - 1)
                for (x in 0 until outW) {
                    val srcX = ((x.toLong() * width) / outW).toInt().coerceIn(0, width - 1)
                    val sOff = (srcY * width + srcX) * BYTES_PER_PIXEL
                    val dOff = (y * outW + x) * BYTES_PER_PIXEL
                    dst[dOff] = src[sOff]
                    dst[dOff + 1] = src[sOff + 1]
                }
            }
            return Triple(outW, outH, dst)
        }
    }
}
