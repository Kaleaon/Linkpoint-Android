package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared bounded LRU cache base for synthetic GLES split PBR textures (specular, sheen, clearcoat,
 * and transmission/thickness). Centralizes [BoundedGpuLruCache] lifecycle, anisotropy tracking,
 * context-loss handling, GL error draining, texture deletion, and RGBA8 / ES 3.0 RG8 uploads.
 */
internal abstract class GlesSplitTextureCacheBase<K : Any, E : Any>(
    maxEntries: Int,
    maxBytes: Long,
    private val entryGlId: (E) -> Int,
    entryGpuBytes: (E) -> Long,
    protected val stagingPool: NativeBufferPool? = null,
    private val deleteGlTexture: ((Int) -> Unit)? = null,
    protected val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
    isEs3: Boolean = false,
    maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
) {
    private class MipPlan(
        val levels: List<ByteArray>,
        val startLevel: Int,
        val width: Int,
        val height: Int,
        val expectedFull: Int,
        val validLevels: Int,
    )

    private val anisotropicEligibleGlIds = HashSet<Int>()

    private val lru = BoundedGpuLruCache<K, E>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        bytesOf = entryGpuBytes,
        onEvict = { entry ->
            val glId = entryGlId(entry)
            if (glId != 0) {
                val _ = anisotropicEligibleGlIds.remove(glId)
                onBeforeDestroyTexture?.invoke(glId)
                deleteTexture(glId)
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

    fun configureContext(maxTextureSize: Int, isEs3: Boolean, maxHardwareAnisotropy: Float) {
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

    open fun peek(key: K): E? = lru.get(key)
    protected fun getCached(key: K): E? = lru.get(key)
    protected fun putCached(key: K, entry: E) = lru.put(key, entry)
    protected fun evictWhere(predicate: (K) -> Boolean): Int = lru.evictWhere(predicate)
    fun resize(newMaxEntries: Int, newMaxBytes: Long) = lru.resize(newMaxEntries, newMaxBytes)
    fun trimMemory(aggressive: Boolean) = lru.trimMemory(aggressive)

    fun clear() {
        val entries = lru.drainAll()
        anisotropicEligibleGlIds.clear()
        for (entry in entries) {
            val glId = entryGlId(entry)
            if (glId != 0) {
                onBeforeDestroyTexture?.invoke(glId)
                deleteTexture(glId)
            }
        }
    }

    fun destroy() = clear()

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

    private fun deleteTexture(glId: Int) {
        val override = deleteGlTexture
        if (override != null) override(glId) else glOps.glDeleteTexture(glId)
    }

    internal fun uploadRgba8Texture(
        data: TextureData,
        useSrgbInternalFormat: Boolean,
        createEntry: (glId: Int, isTopDown: Boolean, isSrgb: Boolean, gpuBytes: Long) -> E,
    ): E? {
        val plan = prepareMipPlan(data, TexturePixelFormat.RGBA8, RGBA8_BYTES_PER_PIXEL) { safeLimit ->
            val clamped = clampTextureForUpload(data, safeLimit)
            Triple(clamped.width, clamped.height, clamped.rgba)
        } ?: return null

        val isPot = GlesTextureCache.isPowerOfTwo(plan.width) && GlesTextureCache.isPowerOfTwo(plan.height)
        val wrapMode = if (isEs3 || isPot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val useMipmapFilter = if (isEs3) plan.validLevels > 1 else isPot && plan.expectedFull > 1 && plan.validLevels >= plan.expectedFull
        val levelsToUpload = if (useMipmapFilter) {
            if (isEs3) plan.validLevels else plan.expectedFull
        } else {
            1
        }
        val maxLevelToSet = if (isEs3 && useMipmapFilter && levelsToUpload < plan.expectedFull) levelsToUpload - 1 else null
        val useHardwareSrgb = isEs3 && useSrgbInternalFormat
        val internalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES20.GL_RGBA
        return uploadMipChain(
            plan = plan,
            levelsToUpload = levelsToUpload,
            bytesPerPixel = RGBA8_BYTES_PER_PIXEL,
            internalFormat = internalFormat,
            format = GLES20.GL_RGBA,
            wrapMode = wrapMode,
            useMipmapFilter = useMipmapFilter,
            maxLevelToSet = maxLevelToSet,
            anisotropicEligible = useMipmapFilter && wrapMode == GLES20.GL_REPEAT,
        ) { glId, gpuBytes -> createEntry(glId, data.isTopDown, useHardwareSrgb, gpuBytes) }
    }

    internal fun uploadRg8Texture(
        data: TextureData,
        clampOversizedRg8: Boolean,
        createEntry: (glId: Int, isTopDown: Boolean, gpuBytes: Long) -> E,
    ): E? {
        if (!isEs3) return null
        val plan = prepareMipPlan(data, TexturePixelFormat.RG8, RG8_BYTES_PER_PIXEL) { safeLimit ->
            if (!clampOversizedRg8) return null
            clampRg8ForUpload(data.levels[0], data.width, data.height, safeLimit)
        } ?: return null

        val useMipmapFilter = plan.validLevels > 1
        val levelsToUpload = if (useMipmapFilter) plan.validLevels else 1
        val maxLevelToSet = if (useMipmapFilter && levelsToUpload < plan.expectedFull) levelsToUpload - 1 else null
        return uploadMipChain(
            plan = plan,
            levelsToUpload = levelsToUpload,
            bytesPerPixel = RG8_BYTES_PER_PIXEL,
            internalFormat = GLES30.GL_RG8,
            format = GLES30.GL_RG,
            wrapMode = GLES20.GL_REPEAT,
            useMipmapFilter = useMipmapFilter,
            maxLevelToSet = maxLevelToSet,
            anisotropicEligible = useMipmapFilter,
        ) { glId, gpuBytes -> createEntry(glId, data.isTopDown, gpuBytes) }
    }

    private inline fun prepareMipPlan(
        data: TextureData,
        expectedFormat: TexturePixelFormat,
        bytesPerPixel: Int,
        clampOversized: (safeLimit: Int) -> Triple<Int, Int, ByteArray>,
    ): MipPlan? {
        if (data.pixelFormat != expectedFormat) return null
        val rawW = data.width
        val rawH = data.height
        if (rawW <= 0 || rawH <= 0 || data.levels.isEmpty()) return null
        if (data.levels[0].size < rawW * rawH * bytesPerPixel) return null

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
                data.levels[startLevel].size >= uploadW * uploadH * bytesPerPixel
            if (canReuseLowerMip) {
                uploadLevels = data.levels
            } else {
                val (clampedW, clampedH, clampedBytes) = clampOversized(safeLimit)
                if (clampedW <= 0 || clampedH <= 0 || clampedBytes.size < clampedW * clampedH * bytesPerPixel) {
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
            if (uploadLevels[srcIdx].size < checkW * checkH * bytesPerPixel) break
            validLevels++
            if (checkW == 1 && checkH == 1) break
            checkW = (checkW / 2).coerceAtLeast(1)
            checkH = (checkH / 2).coerceAtLeast(1)
        }
        if (validLevels <= 0) return null
        return MipPlan(uploadLevels, startLevel, uploadW, uploadH, expectedFull, validLevels)
    }

    private fun uploadMipChain(
        plan: MipPlan,
        levelsToUpload: Int,
        bytesPerPixel: Int,
        internalFormat: Int,
        format: Int,
        wrapMode: Int,
        useMipmapFilter: Boolean,
        maxLevelToSet: Int?,
        anisotropicEligible: Boolean,
        createEntry: (glId: Int, gpuBytes: Long) -> E,
    ): E? {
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

            var mipW = plan.width
            var mipH = plan.height
            for (dstLevel in 0 until levelsToUpload) {
                val byteCount = mipW * mipH * bytesPerPixel
                stageMipWithScratch(plan.levels[plan.startLevel + dstLevel], byteCount, stagingPool) { buf ->
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        internalFormat,
                        mipW,
                        mipH,
                        0,
                        format,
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
        return createEntry(glId, gpuBytes)
    }

    companion object {
        internal const val DEFAULT_MAX_TEXTURE_SIZE = 2048
        private const val MAX_GL_ERROR_DRAIN_COUNT = 8
        private const val RG8_BYTES_PER_PIXEL = 2
        private const val RGBA8_BYTES_PER_PIXEL = 4

        internal fun sanitizeMaxTextureSize(maxTextureSize: Int): Int = if (maxTextureSize > 0) maxTextureSize else DEFAULT_MAX_TEXTURE_SIZE

        internal fun sanitizeMaxAnisotropy(maxHardwareAnisotropy: Float): Float = if (maxHardwareAnisotropy.isFinite() &&
            maxHardwareAnisotropy >= GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        ) {
            maxHardwareAnisotropy
        } else {
            GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        }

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

        internal fun clampRg8ForUpload(
            src: ByteArray,
            width: Int,
            height: Int,
            maxDimension: Int,
        ): Triple<Int, Int, ByteArray> {
            val limit = maxDimension.coerceAtLeast(1)
            val scale = limit.toDouble() / max(width, height).toDouble()
            val outW = max(1, (width * scale).roundToInt()).coerceAtMost(limit)
            val outH = max(1, (height * scale).roundToInt()).coerceAtMost(limit)
            val dst = ByteArray(outW * outH * RG8_BYTES_PER_PIXEL)
            for (y in 0 until outH) {
                val srcY = ((y.toLong() * height) / outH).toInt().coerceIn(0, height - 1)
                for (x in 0 until outW) {
                    val srcX = ((x.toLong() * width) / outW).toInt().coerceIn(0, width - 1)
                    val sOff = (srcY * width + srcX) * RG8_BYTES_PER_PIXEL
                    val dOff = (y * outW + x) * RG8_BYTES_PER_PIXEL
                    dst[dOff] = src[sOff]
                    dst[dOff + 1] = src[sOff + 1]
                }
            }
            return Triple(outW, outH, dst)
        }
    }
}
