package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.NativeTextureCompressor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import java.nio.ByteBuffer
import java.util.UUID

/** Uploaded OpenGL ES 2D texture handle and metadata. */
class GlesTexture(
    val glId: Int,
    val hasAlpha: Boolean,
    val width: Int,
    val height: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
    val targetMaxDimension: Int = maxOf(width, height),
    val isTopDown: Boolean = false,
    val isSrgb: Boolean = false,
    val isAnisotropicEligible: Boolean = false,
)

/** Pure-JVM upload plan for a compressed GLES 2D texture mip chain. */
internal data class GlesCompressedUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Pure-JVM upload plan for a pre-renormalized tangent-space normal mip chain (RG8 or RGBA8). */
internal data class GlesNormalMipUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val isRg8: Boolean,
    val bytesPerPixel: Int,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Pure-JVM upload plan for an off-thread prepared top-down uncompressed GLES 2D texture (RGBA8 or RGB565). */
internal data class GlesPreparedUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val useRgb565: Boolean,
    val usePrebuiltMipChain: Boolean,
    val generateGpuMipmaps: Boolean,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Uncompressed RGBA8 level-0 slice peeked from the shared texture pool for ES 3.0 terrain resampling. */
internal class GlesPooledRgba8Level0(
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
    val isTopDown: Boolean,
)

/** Result of clamping a decoded RGBA8 texture to the active `GL_MAX_TEXTURE_SIZE` ceiling. */
data class GlesClampedUpload(
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
)

/**
 * Ensures RGBA8 pixel data passed to `GLES20.glTexImage2D` never exceeds [maxTextureSize] on either
 * axis. Reuses an existing lower mip level when present, or iteratively 2x2 box-downsamples level 0.
 */
fun clampTextureForUpload(
    data: TextureData,
    maxTextureSize: Int,
): GlesClampedUpload {
    val safeLimit = maxTextureSize.coerceAtLeast(1)
    if (data.width <= safeLimit && data.height <= safeLimit) {
        return GlesClampedUpload(data.levels[0], data.width, data.height)
    }
    var w = data.width
    var h = data.height
    for (levelIndex in 1 until data.levels.size) {
        w = maxOf(1, w / 2)
        h = maxOf(1, h / 2)
        if (w <= safeLimit && h <= safeLimit && data.levels[levelIndex].size == w * h * 4) {
            return GlesClampedUpload(data.levels[levelIndex], w, h)
        }
    }
    var cur = data.levels[0]
    w = data.width
    h = data.height
    while (w > safeLimit || h > safeLimit) {
        val nw = maxOf(1, w / 2)
        val nh = maxOf(1, h / 2)
        val next = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val sy0 = (y * 2).coerceAtMost(h - 1)
            val sy1 = (sy0 + 1).coerceAtMost(h - 1)
            for (x in 0 until nw) {
                val sx0 = (x * 2).coerceAtMost(w - 1)
                val sx1 = (sx0 + 1).coerceAtMost(w - 1)
                val p00 = (sy0 * w + sx0) * 4
                val p10 = (sy0 * w + sx1) * 4
                val p01 = (sy1 * w + sx0) * 4
                val p11 = (sy1 * w + sx1) * 4
                val dst = (y * nw + x) * 4
                for (c in 0..3) {
                    val sum = (cur[p00 + c].toInt() and 0xFF) +
                        (cur[p10 + c].toInt() and 0xFF) +
                        (cur[p01 + c].toInt() and 0xFF) +
                        (cur[p11 + c].toInt() and 0xFF)
                    next[dst + c] = (sum ushr 2).toByte()
                }
            }
        }
        cur = next
        w = nw
        h = nh
    }
    return GlesClampedUpload(cur, w, h)
}

/**
 * Validate that [frame]'s dirty rectangle fits inside a GL texture of dimensions
 * [textureWidth] x [textureHeight] (which may be clamped to `GL_MAX_TEXTURE_SIZE`) and that
 * [frame.rgba] contains at least `dirtyWidth * dirtyHeight * 4` bytes.
 */
internal fun mediaSubRectFitsTexture(
    textureWidth: Int,
    textureHeight: Int,
    frame: MediaFrame,
): Boolean = SharedTextureCacheCoordinator.mediaSubRectFitsTexture(textureWidth, textureHeight, frame)

/**
 * Populate [buf] directly with [width] x [height] RGBA8 pixels of [backgroundColorArgb] and flip
 * it for GL upload, avoiding an intermediate JVM heap `ByteArray`.
 */
internal fun fillMediaClearBuffer(
    buf: ByteBuffer,
    width: Int,
    height: Int,
    backgroundColorArgb: Int,
) = fillRgbaClearBuffer(buf, width, height, backgroundColorArgb)

/**
 * Fill [buf] directly with [width] x [height] RGBA8 pixels of [backgroundColorArgb] and flip it
 * for `glTexImage2D`, avoiding any intermediate JVM heap `ByteArray` allocation.
 */
internal fun fillRgbaClearBuffer(
    buf: ByteBuffer,
    width: Int,
    height: Int,
    backgroundColorArgb: Int,
) {
    val r = ((backgroundColorArgb shr 16) and 0xFF).toByte()
    val g = ((backgroundColorArgb shr 8) and 0xFF).toByte()
    val b = (backgroundColorArgb and 0xFF).toByte()
    val a = ((backgroundColorArgb ushr 24) and 0xFF).toByte()
    val pixelCount = width.coerceAtLeast(0) * height.coerceAtLeast(0)
    for (i in 0 until pixelCount) {
        val _ = buf.put(r)
        val _ = buf.put(g)
        val _ = buf.put(b)
        val _ = buf.put(a)
    }
    val _ = buf.flip()
}

/** Low-level OpenGL ES texture calls, injectable for pure-JVM upload failure testing. */
interface GlesTextureGlOps {
    val supportsEs3StorageAndPbo: Boolean
        get() = false

    fun glGenTexture(): Int
    fun glDeleteTexture(glId: Int)
    fun glActiveTexture(texture: Int)
    fun glBindTexture(target: Int, texture: Int)
    fun glTexParameteri(target: Int, pname: Int, param: Int)
    fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit
    fun glPixelStorei(pname: Int, param: Int)
    fun glTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    )
    fun glTexStorage2D(
        target: Int,
        levels: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
    ) = Unit
    fun glTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) = Unit
    fun glTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        offset: Int,
    ) = Unit
    fun glCompressedTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        imageSize: Int,
        data: ByteBuffer,
    )
    fun glCompressedTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) = Unit
    fun glCompressedTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        offset: Int,
    ) = Unit
    fun glGenBuffer(): Int = 0
    fun glDeleteBuffer(bufferId: Int) = Unit
    fun glBindBuffer(target: Int, buffer: Int) = Unit
    fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) = Unit
    fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) = Unit
    fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? = null
    fun glUnmapBuffer(target: Int): Boolean = false
    fun glGenerateMipmap(target: Int)
    fun glGetError(): Int
}

internal object DefaultGlesTextureGlOps : GlesTextureGlOps {
    override val supportsEs3StorageAndPbo: Boolean = true

    override fun glGenTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun glDeleteTexture(glId: Int) {
        GLES20.glDeleteTextures(1, intArrayOf(glId), 0)
    }

    override fun glActiveTexture(texture: Int) {
        GLES20.glActiveTexture(texture)
    }

    override fun glBindTexture(target: Int, texture: Int) {
        GLES20.glBindTexture(target, texture)
    }

    override fun glTexParameteri(target: Int, pname: Int, param: Int) {
        GLES20.glTexParameteri(target, pname, param)
    }

    override fun glTexParameterf(target: Int, pname: Int, param: Float) {
        GLES20.glTexParameterf(target, pname, param)
    }

    override fun glPixelStorei(pname: Int, param: Int) {
        GLES20.glPixelStorei(pname, param)
    }

    override fun glTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) {
        GLES20.glTexImage2D(target, level, internalFormat, width, height, border, format, type, pixels)
    }

    override fun glTexStorage2D(
        target: Int,
        levels: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
    ) {
        GLES30.glTexStorage2D(target, levels, internalFormat, width, height)
    }

    override fun glTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        pixels: ByteBuffer,
    ) {
        GLES20.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels)
    }

    override fun glTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        offset: Int,
    ) {
        check(offset == 0) { "Android GLES20.glTexSubImage2D Java binding only supports PBO offset 0" }
        GLES20.glTexSubImage2D(target, level, xoffset, yoffset, width, height, format, type, null)
    }

    override fun glCompressedTexImage2D(
        target: Int,
        level: Int,
        internalFormat: Int,
        width: Int,
        height: Int,
        border: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) {
        GLES20.glCompressedTexImage2D(target, level, internalFormat, width, height, border, imageSize, data)
    }

    override fun glCompressedTexSubImage2D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        data: ByteBuffer,
    ) {
        GLES20.glCompressedTexSubImage2D(target, level, xoffset, yoffset, width, height, format, imageSize, data)
    }

    override fun glCompressedTexSubImage2DOffset(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        imageSize: Int,
        offset: Int,
    ) {
        check(offset == 0) { "Android GLES20.glCompressedTexSubImage2D Java binding only supports PBO offset 0" }
        GLES20.glCompressedTexSubImage2D(target, level, xoffset, yoffset, width, height, format, imageSize, null)
    }

    override fun glGenBuffer(): Int {
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        return ids[0]
    }

    override fun glDeleteBuffer(bufferId: Int) {
        GLES20.glDeleteBuffers(1, intArrayOf(bufferId), 0)
    }

    override fun glBindBuffer(target: Int, buffer: Int) {
        GLES20.glBindBuffer(target, buffer)
    }

    override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
        GLES20.glBufferData(target, size, data, usage)
    }

    override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) {
        GLES20.glBufferSubData(target, offset, size, data)
    }

    override fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): ByteBuffer? = GLES30.glMapBufferRange(target, offset, length, access) as? ByteBuffer

    override fun glUnmapBuffer(target: Int): Boolean = GLES30.glUnmapBuffer(target)

    override fun glGenerateMipmap(target: Int) {
        GLES20.glGenerateMipmap(target)
    }

    override fun glGetError(): Int = GLES20.glGetError()
}

/**
 * VRAM-bounded LRU OpenGL ES texture cache mirroring [app.linkpoint.viewer.world.GpuTextures].
 *
 * Supports hardware block-compressed ASTC 4x4 and ETC2 mip chains (shared with Filament via
 * [SharedRenderResourcePool]), predictive preview mipmaps (with in-place full-resolution promotion),
 * dynamic media textures (dirty-rect sub-uploads via `glTexSubImage2D`), and ES 2.0 NPOT texture
 * parameter safety (`GL_CLAMP_TO_EDGE` + non-mipmapped filtering when required).
 */
class GlesTextureCache(
    private val fetcher: TextureFetcher,
    private val isEs3: Boolean,
    private val sharedPool: SharedRenderResourcePool? = null,
    maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
    val compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    blockCompressor: TextureBlockCompressor? = NativeTextureCompressor.takeIf { it.isAvailable },
    private val uploadOverride: ((UUID, TextureData) -> GlesTexture)? = null,
    private val deleteOverride: ((Int) -> Unit)? = null,
    private val clockNs: () -> Long = System::nanoTime,
    private val createMediaTextureIdOverride: ((width: Int, height: Int, backgroundColorArgb: Int) -> Int)? = null,
    private val uploadMediaSubRectOverride: ((GlesTexture, MediaFrame) -> Unit)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    val maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    private val uploadWithColorSpaceOverride: ((UUID, TextureData, TextureColorSpace, Boolean) -> GlesTexture)? = null,
    private val applyAnisotropyOverride: ((glId: Int, level: Float) -> Unit)? = null,
    private val glOps: GlesTextureGlOps = DefaultGlesTextureGlOps,
    private val allowGpuMipmapGeneration: Boolean = true,
    private val strictPerTextureGlErrorCheck: Boolean = true,
) {
    val maxTextureSize: Int =
        if (maxTextureSize > 0) {
            maxTextureSize.coerceAtLeast(TextureFetcher.MIN_PRELOAD_MIP_DIM)
        } else {
            DEFAULT_MAX_TEXTURE_SIZE
        }

    /** Active tier media texture dimension cap (px), updated via [updateDeviceTier]. */
    @Volatile
    var maxMediaTextureDimension: Int = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
        private set

    val effectiveMediaMaxDimension: Int
        get() = minOf(maxMediaTextureDimension.coerceAtLeast(1), maxTextureSize)

    /** Update the active [DeviceTier] media texture ceiling on the GL render thread. */
    fun updateDeviceTier(tier: DeviceTier) {
        val previousCap = effectiveMediaMaxDimension
        maxMediaTextureDimension = RenderTierPolicy.forTier(tier).maxMediaTextureDimension
        if (effectiveMediaMaxDimension < previousCap) {
            coordinator.evictOversizedMediaTextures()
        }
    }
    private val uploadPool = sharedPool?.textureStagingPool ?: NativeBufferPool(maxTotalRetainedBytes = 8L * 1024L * 1024L)
    private var preferCompactOpaqueRgb565: Boolean = false
    private val useEs3StorageAndPbo: Boolean = isEs3 && glOps.supportsEs3StorageAndPbo
    private val pboIds = IntArray(PBO_RING_SIZE)
    private val pboCapacities = IntArray(PBO_RING_SIZE)
    private var pboRingCursor: Int = 0
    private var strictErrorCheckRemainingUploads: Int = 0
    private var pendingBatchedGlErrorCheck: Boolean = false
    private val topDownGlIds = HashSet<Int>()
    private val srgbGlIds = HashSet<Int>()
    private val anisotropicEligibleGlIds = HashSet<Int>()
    private val widthByGlId = HashMap<Int, Int>()

    /** Whether the active GLES context supports `GL_EXT_texture_filter_anisotropic` (> 1.0x). */
    val supportsAnisotropy: Boolean
        get() = maxTextureAnisotropy.isFinite() && maxTextureAnisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

    /** Active hardware anisotropic filtering level applied to repeating mipmapped textures (`>= 1.0f`). */
    var currentAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY
        private set

    /**
     * Update hardware anisotropic filtering on all resident repeating mipmapped textures when the
     * effective clamped level changes (matching Filament `Materials.setAnisotropy`), without
     * reloading textures or recreating the GL context.
     *
     * Returns `true` when the active anisotropy level changed.
     */
    fun setAnisotropy(requestedLevel: Float): Boolean {
        val clamped = GlesAnisotropyPolicy.clampAnisotropy(requestedLevel, maxTextureAnisotropy)
        if (clamped == currentAnisotropy) return false
        currentAnisotropy = clamped
        if (!supportsAnisotropy || anisotropicEligibleGlIds.isEmpty()) return true
        val override = applyAnisotropyOverride
        if (override != null) {
            for (glId in anisotropicEligibleGlIds) {
                override(glId, clamped)
            }
            return true
        }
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
        return true
    }

    /**
     * Invoked immediately before [deleteGlTexture] is called for a live GL texture (preview-mip
     * promotion, LRU eviction, or media texture replacement/pruning) so passes holding cached
     * GL texture IDs can rebind or clear them before deletion.
     */
    var onBeforeDestroyTexture: ((textureId: UUID, oldGlId: Int, replacementGlId: Int?) -> Unit)? = null

    /**
     * Called on the GL thread for every successful asset texture upload or promotion, including
     * direct gets, prewarming and priority-queue drains outside the main scene draw-list pass.
     */
    var onAssetTextureUploaded: ((UUID) -> Unit)? = null

    init {
        val prevCap = fetcher.maxDimension
        fetcher.updateHardwareMaxDimension(this.maxTextureSize)
        if (compressionProfile.isEnabled && blockCompressor != null) {
            fetcher.configureCompression(compressionProfile, blockCompressor)
        } else {
            fetcher.configureCompression(TextureCompressionProfile.UNCOMPRESSED, null)
        }
        val effectiveCap = fetcher.maxDimension
        val _ = sharedPool?.purgeTexturesWhere {
            !supportsFormat(compressionProfile, it.pixelFormat, isEs3 = isEs3) ||
                maxOf(it.width, it.height) > this.maxTextureSize ||
                (effectiveCap < prevCap && (maxOf(it.width, it.height) > effectiveCap || it.targetMaxDimension > effectiveCap))
        }
        sharedPool?.textureStreamer?.updateFilamentPreparationConfig(
            preferCompactOpaqueRgb565 = preferCompactOpaqueRgb565,
            supportsSrgb8A8 = isEs3,
            supportsRgb565 = true,
            enabled = true,
        )
    }

    internal val textureFetcher: TextureFetcher
        get() = fetcher

    internal fun peekUncompressedPoolTexture(id: UUID): TextureData? = sharedPool?.peekTexture(id)?.data?.takeIf { !it.pixelFormat.isCompressed }

    /**
     * Peek a lossless `RGBA8` level-0 pixel buffer for [id] from [sharedPool], falling back to
     * [SharedTextureEntry.currentFilamentPrepared] when `SharedTextureStreamer` stripped raw
     * `data.levels` after off-thread preparation. Lossy `RGB565` prepared buffers are rejected.
     */
    internal fun peekPooledRgba8Level0(id: UUID): GlesPooledRgba8Level0? {
        val entry = sharedPool?.peekTexture(id) ?: return null
        val data = entry.data
        if (data.pixelFormat != TexturePixelFormat.RGBA8 || data.width <= 0 || data.height <= 0) return null
        val expectedBytes = data.width.toLong() * data.height.toLong() * 4L
        val rawLevel0 = data.levels.firstOrNull()
        if (rawLevel0 != null && rawLevel0.size.toLong() == expectedBytes) {
            return GlesPooledRgba8Level0(
                rgba = rawLevel0,
                width = data.width,
                height = data.height,
                isTopDown = data.isTopDown,
            )
        }
        val preparedLevel0 = extractLosslessPreparedRgbaLevel0(data, entry.currentFilamentPrepared()) ?: return null
        return GlesPooledRgba8Level0(
            rgba = preparedLevel0,
            width = data.width,
            height = data.height,
            isTopDown = true,
        )
    }

    internal fun isUploadCompatible(
        data: TextureData,
        entry: SharedTextureEntry?,
        colorSpace: TextureColorSpace,
        allowCompactRgb565: Boolean,
    ): Boolean = backend.isUploadCompatible(data, entry, colorSpace, allowCompactRgb565)

    private fun effectivePreparedColorSpace(
        data: TextureData,
        colorSpace: TextureColorSpace,
    ): TextureColorSpace = if (!isEs3 && colorSpace == TextureColorSpace.LINEAR && data.usage == TextureUsage.SRGB_COLOR) {
        TextureColorSpace.SRGB
    } else {
        colorSpace
    }

    internal fun supportsFormat(format: TexturePixelFormat): Boolean = supportsFormat(compressionProfile, format, isEs3 = isEs3)

    internal fun isTopDownGlId(glId: Int): Boolean = glId != 0 && glId in topDownGlIds

    internal fun isSrgbGlId(glId: Int): Boolean = glId != 0 && glId in srgbGlIds

    internal fun widthOfGlId(glId: Int): Int? = if (glId != 0) widthByGlId[glId] else null

    private fun trackUploadedTextureMetadata(uploaded: GlesTexture) {
        if (uploaded.glId == 0) return
        if (uploaded.width > 0) {
            widthByGlId[uploaded.glId] = uploaded.width
        }
        if (uploaded.isTopDown) {
            val _ = topDownGlIds.add(uploaded.glId)
        }
        if (uploaded.isSrgb) {
            val _ = srgbGlIds.add(uploaded.glId)
        }
        if (uploaded.isAnisotropicEligible) {
            val _ = anisotropicEligibleGlIds.add(uploaded.glId)
        }
    }

    private val backend = object : TextureCacheBackend<GlesTexture> {
        override fun isPreviewMip(texture: GlesTexture): Boolean = texture.isPreviewMip
        override fun targetMaxDimension(texture: GlesTexture): Int = texture.targetMaxDimension
        override fun supportsFormat(format: TexturePixelFormat): Boolean = supportsFormat(compressionProfile, format, isEs3 = isEs3)

        override fun isUploadCompatible(
            data: TextureData,
            entry: SharedTextureEntry?,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): Boolean {
            if (!supportsFormat(data.pixelFormat)) return false
            if (data.levels.isNotEmpty()) return true
            if (data.pixelFormat.isCompressed ||
                data.pixelFormat == TexturePixelFormat.RG8 ||
                data.usage.isTangentNormalMap
            ) {
                return false
            }
            val prepared = entry?.currentFilamentPrepared()
            val useRgb565 = shouldUseCompactRgb565(data, allowCompactRgb565, prepared)
            val effectiveColorSpace = effectivePreparedColorSpace(data, colorSpace)
            if (planPreparedUncompressedUpload(
                    data = data,
                    prepared = prepared,
                    useRgb565 = useRgb565,
                    maxTextureSize = maxTextureSize,
                    isEs3 = isEs3,
                    allowGpuMipmapGeneration = allowGpuMipmapGeneration,
                    colorSpace = effectiveColorSpace,
                ) != null
            ) {
                return true
            }
            return canFallbackToLosslessPreparedRgbaLevel0(
                data = data,
                prepared = prepared,
                useRgb565 = useRgb565,
            )
        }

        override fun isValid(texture: GlesTexture): Boolean = texture.glId != 0
        override fun estimateBytes(data: TextureData): Long = estimatedGlBytes(data)
        override fun estimateBytes(
            data: TextureData,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): Long = estimatedGlBytes(data, allowCompactRgb565)

        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): GlesTexture {
            val uploaded = uploadWithColorSpaceOverride?.invoke(id, data, TextureColorSpace.LINEAR, true)
                ?: uploadOverride?.invoke(id, data)
                ?: uploadTexture(
                    id = id,
                    d = data,
                    entry = entry,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = true,
                )
            trackUploadedTextureMetadata(uploaded)
            if (uploaded.glId != 0) onAssetTextureUploaded?.invoke(id)
            return uploaded
        }

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): GlesTexture {
            val uploaded = uploadWithColorSpaceOverride?.invoke(id, data, colorSpace, allowCompactRgb565)
                ?: uploadOverride?.invoke(id, data)
                ?: uploadTexture(
                    id = id,
                    d = data,
                    entry = entry,
                    colorSpace = colorSpace,
                    allowCompactRgb565 = allowCompactRgb565,
                )
            trackUploadedTextureMetadata(uploaded)
            if (uploaded.glId != 0) onAssetTextureUploaded?.invoke(id)
            return uploaded
        }

        override fun maxMediaDimension(): Int = effectiveMediaMaxDimension

        override fun supportsSrgbMedia(): Boolean = isEs3

        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GlesTexture = createGlMediaTexture(width, height, backgroundColorArgb, TextureColorSpace.LINEAR)

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
            colorSpace: TextureColorSpace,
        ): GlesTexture = createGlMediaTexture(width, height, backgroundColorArgb, colorSpace)

        override fun estimateMediaBytes(texture: GlesTexture, requestedWidth: Int, requestedHeight: Int): Long = texture.width.toLong() * texture.height.toLong() * 4L

        override fun mediaTextureExceedsCap(texture: GlesTexture): Boolean {
            val cap = effectiveMediaMaxDimension
            return texture.width > cap || texture.height > cap
        }

        override fun uploadMediaSubRect(texture: GlesTexture, frame: MediaFrame) {
            if (texture.glId == 0 || !mediaSubRectFitsTexture(texture.width, texture.height, frame)) {
                return
            }
            val subRectOverride = uploadMediaSubRectOverride
            if (subRectOverride != null) {
                subRectOverride(texture, frame)
                return
            }
            glOps.glActiveTexture(GLES20.GL_TEXTURE0)
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, texture.glId)
            try {
                glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                uploadSubImage2D(
                    level = 0,
                    xoffset = frame.dirtyX,
                    yoffset = frame.dirtyY,
                    width = frame.dirtyWidth,
                    height = frame.dirtyHeight,
                    format = GLES20.GL_RGBA,
                    type = GLES20.GL_UNSIGNED_BYTE,
                    sizeBytes = frame.rgba.size,
                    writePixels = { buf ->
                        val _ = buf.put(frame.rgba).flip()
                    },
                )
            } finally {
                glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            }
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: GlesTexture, replacement: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, replacement.glId.takeIf { it != 0 })
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyReplacedMedia(id: UUID, oldTexture: GlesTexture, replacement: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, replacement.glId.takeIf { it != 0 })
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyPrunedMedia(id: UUID, oldTexture: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, null)
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyEvictedTexture(id: UUID, oldTexture: GlesTexture) {
            onBeforeDestroyTexture?.invoke(id, oldTexture.glId, null)
            deleteGlTexture(oldTexture.glId)
        }

        override fun destroyOnTeardown(texture: GlesTexture) = deleteGlTexture(texture.glId)
    }

    private val coordinator = SharedTextureCacheCoordinator(
        fetcher = fetcher,
        sharedPool = sharedPool,
        backend = backend,
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxUploadBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
        clockNs = clockNs,
        forceLinearColorSpace = !isEs3,
    )
    val uploadsDeferredThisFrame: Boolean
        get() = coordinator.uploadsDeferredThisFrame

    var budgetBytes: Long
        get() = coordinator.budgetBytes
        set(value) {
            coordinator.budgetBytes = value
        }

    /**
     * Lazy on-demand collector of texture UUIDs currently bound to active scene surfaces.
     * Invoked only when an upload exceeds [budgetBytes] or during a foreground [trimMemory] pass.
     */
    var collectActiveTextureIds: (() -> Set<UUID>)?
        get() = coordinator.collectActiveTextureIds
        set(value) {
            coordinator.collectActiveTextureIds = value
        }

    /** Update GPU texture budget and immediately evict non-active textures on the GL render thread. */
    fun applyBudgetBytes(newBudgetBytes: Long) {
        coordinator.applyBudgetBytes(newBudgetBytes)
    }

    /** Enforce the current [budgetBytes] by immediately evicting non-active textures on the GL render thread. */
    fun enforceBudget() {
        coordinator.enforceBudget()
    }

    var whiteTextureId: Int = 0
        private set
    var transparentTextureId: Int = 0
        private set

    val textureBytesUsed: Long get() = coordinator.textureBytesUsed
    val mediaTextureBytesUsed: Long get() = coordinator.mediaTextureBytesUsed
    val gpuTextureEvictions: Long get() = coordinator.gpuTextureEvictions
    val gpuTextureEvictedBytes: Long get() = coordinator.gpuTextureEvictedBytes
    val previewMipCount: Int get() = coordinator.previewMipCount
    val upgradedOnGpuCount: Int get() = coordinator.upgradedOnGpuCount

    internal val localUploadPoolPooledBytes: Long
        get() = if (sharedPool == null) uploadPool.pooledBytes else 0L

    internal val readyEventQueueSizeForTest: Int
        get() = coordinator.readyEventQueueSizeForTest

    internal val failedEventQueueSizeForTest: Int
        get() = coordinator.failedEventQueueSizeForTest

    fun trimMemory(
        tier: MemoryTrimTier,
        protectActiveFrame: Boolean = true,
    ) {
        coordinator.trimMemory(tier, protectActiveFrame = protectActiveFrame)
        if (tier.isAggressive) {
            if (sharedPool == null) {
                uploadPool.clear()
            }
            releaseOversizedPbos()
        }
    }

    /** Evict inactive GPU textures on a region change while preserving active scene textures. */
    fun evictInactiveOnRegionChange() {
        coordinator.evictInactiveOnRegionChange()
    }

    fun initFallbacks() {
        if (whiteTextureId == 0) {
            whiteTextureId = createSolidTexture(255, 255, 255, 255)
        }
        if (transparentTextureId == 0) {
            transparentTextureId = createSolidTexture(0, 0, 0, 0)
        }
    }

    fun beginFrame(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        preferCompactOpaqueRgb565 = budget?.preferCompactOpaqueRgb565 ?: false
        sharedPool?.textureStreamer?.updateFilamentPreparationConfig(
            preferCompactOpaqueRgb565 = preferCompactOpaqueRgb565,
            supportsSrgb8A8 = isEs3,
            supportsRgb565 = true,
            enabled = true,
        )
        coordinator.beginFrameBudget(budget)
        sharedPool?.pumpAsyncStreams(fetcher)
    }

    /** Flush all cached asset textures on the GL thread while preserving active media textures. */
    fun flushCachedTextures() = coordinator.flushCachedTextures()

    /** Evict all resident GPU variants of [id] on the GL thread. */
    fun evictTexture(id: UUID): Boolean = coordinator.evictTexture(id)

    /** Evict all resident GPU allocations for synthetic Local Texture UUIDs on the GL thread. */
    fun evictLocalTextures(): Int = coordinator.evictLocalTextures()

    fun canAcceptForegroundUpload(): Boolean = coordinator.canAcceptForegroundUpload()

    fun enqueuePriority(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int = fetcher.maxDimension,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) {
        coordinator.enqueuePriorityLocal(
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
        sharedPool?.requestTextureAsync(
            fetcher = fetcher,
            id = id,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            enqueueGpuUploadIfPooled = false,
            usage = usage,
            allowCompactRgb565 = allowCompactRgb565,
        )
    }

    fun drainPriorityQueue(maxItems: Int = MAX_UPLOADS_PER_FRAME): Int = drainPriorityQueueAndCollectUploaded(maxItems).size

    /**
     * Drain ready decoded visible textures from the shared async streamer and local priority queue
     * into GL textures before issuing draw calls, returning newly uploaded/upgraded UUIDs.
     */
    fun drainPriorityQueueAndCollectUploaded(
        maxItems: Int = MAX_UPLOADS_PER_FRAME,
        maxPriorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_DISTANT,
    ): Set<UUID> {
        val uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems, maxPriorityTier)
        if (!strictPerTextureGlErrorCheck && (pendingBatchedGlErrorCheck || uploaded.isNotEmpty())) {
            pendingBatchedGlErrorCheck = false
            val err = glOps.glGetError()
            if (err != GLES20.GL_NO_ERROR) {
                drainGlErrors()
                strictErrorCheckRemainingUploads = STRICT_ERROR_CHECK_COOLDOWN_UPLOADS
            }
        }
        return uploaded
    }

    /** Record a predictive preload hint on the GL render thread (normalized to LINEAR on ES 2.0). */
    fun recordPrefetchHint(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) = coordinator.recordHint(id, colorSpace, allowCompactRgb565, usage)

    /** Warm already-decoded predictive preview mipmaps onto GL strictly within spare preload budget. */
    fun warmReadyPrefetches(
        maxItems: Int = MAX_PRELOAD_UPLOADS_PER_FRAME,
        defaultColorSpace: TextureColorSpace = if (isEs3) TextureColorSpace.SRGB else TextureColorSpace.LINEAR,
    ): Int = coordinator.warmReadyPrefetches(maxItems, defaultColorSpace)

    fun peekResident(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): GlesTexture? = coordinator.peekResident(id, colorSpace, usage, allowCompactRgb565)

    /** True when this texture is already resident on GL at full resolution (not a preview mip). Thread-safe. */
    fun isResidentFull(id: UUID): Boolean = coordinator.isResidentFull(id)

    fun isResidentFull(
        id: UUID,
        colorSpace: TextureColorSpace,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): Boolean = coordinator.isResidentFull(id, colorSpace, usage, allowCompactRgb565)

    /** Test helper for concurrent [isResidentFull] verification on JVM without an active GLES context. */
    internal fun markResidentFullForTest(
        id: UUID,
        resident: Boolean,
    ) = coordinator.markResidentFullForTest(id, resident)

    /** Record a predictive prefetch hint (normalized to [TextureColorSpace.LINEAR] on OpenGL ES 2.0). */
    fun recordPrefetchHint(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ) = coordinator.recordPrefetchHint(id, usageHint)

    fun warmPreviewMip(id: UUID): Boolean = coordinator.warmPreviewMip(id)

    fun warmPreviewMip(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ): Boolean = coordinator.warmPreviewMip(id, usageHint)

    fun get(
        id: UUID,
        highPriority: Boolean = false,
        targetMaxDimension: Int = fetcher.maxDimension,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ): GlesTexture? = coordinator.get(
        id = id,
        highPriority = highPriority,
        targetMaxDimension = targetMaxDimension,
        colorSpace = colorSpace,
        allowCompactRgb565 = allowCompactRgb565,
        usage = usage,
    )

    private fun shouldUseCompactRgb565(
        d: TextureData,
        allowCompactRgb565: Boolean = true,
        prepared: PreparedFilamentTexture? = null,
    ): Boolean {
        if (!preferCompactOpaqueRgb565 ||
            !allowCompactRgb565 ||
            d.hasAlpha ||
            d.isPreviewMip ||
            d.isFullyTransparent ||
            d.pixelFormat != TexturePixelFormat.RGBA8 ||
            d.usage.isTangentNormalMap ||
            d.width <= 0 ||
            d.height <= 0
        ) {
            return false
        }
        if (d.levels.isNotEmpty()) {
            return d.levels[0].size == d.width * d.height * 4
        }
        if (prepared != null) {
            val expectedBytes = d.width * d.height * (if (prepared.isCompactedRgb565) 2 else 4)
            return prepared.levels.isNotEmpty() && prepared.levels[0].size == expectedBytes
        }
        return true
    }

    internal fun estimatedGlBytes(
        d: TextureData,
        allowCompactRgb565: Boolean = true,
    ): Long = if (shouldUseCompactRgb565(d, allowCompactRgb565)) {
        TextureEviction.gpuBytesRgb565(d)
    } else {
        TextureEviction.gpuBytes(d)
    }

    fun failed(id: UUID): Boolean = coordinator.failed(id)

    /**
     * Refresh the LRU position of [id] to the current frame when a surface unbinds it or leaves
     * the scene so newly unbound textures age out in least-recently-unbound order.
     */
    fun touch(id: UUID) {
        coordinator.touch(id)
    }

    /**
     * Return a resident media texture for [id] in [colorSpace] without triggering asset fetches or
     * priority queueing when no media frame has arrived yet. Refreshes media last-used timestamp
     * and LRU recency on hit.
     */
    fun getResidentMedia(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): GlesTexture? = coordinator.getResidentMedia(id, colorSpace)

    fun updateMediaFrame(
        id: UUID,
        frameData: MediaFrame,
        backgroundColorArgb: Int,
        clearFirst: Boolean,
    ): Boolean = coordinator.updateMediaFrame(id, frameData, backgroundColorArgb, clearFirst)

    fun pruneMediaTextures(nowMs: Long) = coordinator.pruneMediaTextures(nowMs)

    /** Force-evict all resident media textures on the GL thread (e.g. explicit cache clear or grid switch). */
    fun clearMediaTextures() = coordinator.pruneMediaTextures(nowMs = 0L, forceAll = true)

    private val shouldRunStrictPerTextureErrorCheck: Boolean
        get() = strictPerTextureGlErrorCheck || strictErrorCheckRemainingUploads > 0

    private fun drainGlErrors() {
        var drained = 0
        while (drained < MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
            drained++
        }
    }

    // In debug/test builds (or while cooling down after a batched GL error), drain stale errors
    // and check glGetError after every upload so failing handles are never published. In release
    // builds, defer the GL error flush to one batched check at the end of drainPriorityQueueAndCollectUploaded.
    private inline fun runCheckedTextureUpload(
        texId: Int,
        restoreUnpackAlignment: Boolean = false,
        block: () -> Unit,
    ): Int {
        val strictCheck = shouldRunStrictPerTextureErrorCheck
        glOps.glActiveTexture(GLES20.GL_TEXTURE0)
        glOps.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        return try {
            if (strictCheck) {
                drainGlErrors()
            }
            block()
            if (strictCheck) {
                val err = glOps.glGetError()
                if (!strictPerTextureGlErrorCheck) {
                    if (err != GLES20.GL_NO_ERROR) {
                        drainGlErrors()
                        strictErrorCheckRemainingUploads = STRICT_ERROR_CHECK_COOLDOWN_UPLOADS
                    } else if (strictErrorCheckRemainingUploads > 0) {
                        strictErrorCheckRemainingUploads--
                    }
                }
                err
            } else {
                pendingBatchedGlErrorCheck = true
                GLES20.GL_NO_ERROR
            }
        } finally {
            if (restoreUnpackAlignment) {
                glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            }
            glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }

    private inline fun stageToPboAndUpload(
        sizeBytes: Int,
        writePixels: (ByteBuffer) -> Unit,
        uploadFromBoundPbo: () -> Unit,
        uploadDirectCpu: () -> Unit,
    ) {
        if (!useEs3StorageAndPbo || sizeBytes <= 0) {
            uploadDirectCpu()
            return
        }
        val slot = pboRingCursor
        pboRingCursor = (pboRingCursor + 1) % pboIds.size
        var pboId = pboIds[slot]
        if (pboId == 0) {
            pboId = glOps.glGenBuffer()
            if (pboId == 0) {
                uploadDirectCpu()
                return
            }
            pboIds[slot] = pboId
        }
        glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, pboId)
        var pboBound = true
        try {
            glOps.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER, sizeBytes, null, GLES20.GL_STREAM_DRAW)
            pboCapacities[slot] = sizeBytes
            val mapped = glOps.glMapBufferRange(
                GLES30.GL_PIXEL_UNPACK_BUFFER,
                0,
                sizeBytes,
                GLES30.GL_MAP_WRITE_BIT or GLES30.GL_MAP_INVALIDATE_BUFFER_BIT,
            )
            if (mapped != null && mapped.capacity() >= sizeBytes) {
                val _ = mapped.clear()
                writePixels(mapped)
                val unmapped = glOps.glUnmapBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER)
                if (unmapped) {
                    uploadFromBoundPbo()
                    return
                }
            } else if (mapped != null) {
                val _ = glOps.glUnmapBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER)
            }
            glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
            pboBound = false
            uploadDirectCpu()
        } finally {
            if (pboBound) {
                glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
            }
        }
    }

    private inline fun uploadSubImage2D(
        level: Int,
        xoffset: Int,
        yoffset: Int,
        width: Int,
        height: Int,
        format: Int,
        type: Int,
        sizeBytes: Int,
        writePixels: (ByteBuffer) -> Unit,
    ) {
        stageToPboAndUpload(
            sizeBytes = sizeBytes,
            writePixels = writePixels,
            uploadFromBoundPbo = {
                glOps.glTexSubImage2DOffset(
                    GLES20.GL_TEXTURE_2D,
                    level,
                    xoffset,
                    yoffset,
                    width,
                    height,
                    format,
                    type,
                    0,
                )
            },
            uploadDirectCpu = {
                uploadPool.withScratch(sizeBytes) { buf ->
                    writePixels(buf)
                    glOps.glTexSubImage2D(
                        GLES20.GL_TEXTURE_2D,
                        level,
                        xoffset,
                        yoffset,
                        width,
                        height,
                        format,
                        type,
                        buf,
                    )
                }
            },
        )
    }

    private fun uploadCompressedSubImage2D(
        level: Int,
        width: Int,
        height: Int,
        glFormat: Int,
        levelBytes: ByteArray,
    ) {
        stageToPboAndUpload(
            sizeBytes = levelBytes.size,
            writePixels = { buf ->
                val _ = buf.put(levelBytes).flip()
            },
            uploadFromBoundPbo = {
                glOps.glCompressedTexSubImage2DOffset(
                    GLES20.GL_TEXTURE_2D,
                    level,
                    0,
                    0,
                    width,
                    height,
                    glFormat,
                    levelBytes.size,
                    0,
                )
            },
            uploadDirectCpu = {
                uploadPool.withScratch(levelBytes.size) { buf ->
                    val _ = buf.put(levelBytes).flip()
                    glOps.glCompressedTexSubImage2D(
                        GLES20.GL_TEXTURE_2D,
                        level,
                        0,
                        0,
                        width,
                        height,
                        glFormat,
                        levelBytes.size,
                        buf,
                    )
                }
            },
        )
    }

    private fun releaseOversizedPbos() {
        for (i in pboIds.indices) {
            val id = pboIds[i]
            if (id != 0 && pboCapacities[i] > PBO_RETAIN_THRESHOLD_BYTES) {
                glOps.glDeleteBuffer(id)
                pboIds[i] = 0
                pboCapacities[i] = 0
            }
        }
    }

    private fun destroyPbos() {
        for (i in pboIds.indices) {
            val id = pboIds[i]
            if (id != 0) {
                glOps.glDeleteBuffer(id)
                pboIds[i] = 0
                pboCapacities[i] = 0
            }
        }
        pboRingCursor = 0
    }

    private fun createGlMediaTexture(
        width: Int,
        height: Int,
        backgroundColorArgb: Int,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): GlesTexture {
        val cap = effectiveMediaMaxDimension
        val safeW = width.coerceIn(1, cap)
        val safeH = height.coerceIn(1, cap)
        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
        val internalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES20.GL_RGBA
        val sizedInternalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES30.GL_RGBA8
        val override = createMediaTextureIdOverride
        val texId = if (override != null) {
            override(safeW, safeH, backgroundColorArgb)
        } else {
            val generated = glOps.glGenTexture()
            if (generated != 0) {
                val totalBytes = safeW * safeH * 4
                val uploadError = if (useEs3StorageAndPbo) {
                    runCheckedTextureUpload(generated) {
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                        glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                        glOps.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, sizedInternalFormat, safeW, safeH)
                        uploadSubImage2D(
                            level = 0,
                            xoffset = 0,
                            yoffset = 0,
                            width = safeW,
                            height = safeH,
                            format = GLES20.GL_RGBA,
                            type = GLES20.GL_UNSIGNED_BYTE,
                            sizeBytes = totalBytes,
                            writePixels = { buf -> fillRgbaClearBuffer(buf, safeW, safeH, backgroundColorArgb) },
                        )
                    }
                } else {
                    uploadPool.withScratch(totalBytes) { buf ->
                        fillRgbaClearBuffer(buf, safeW, safeH, backgroundColorArgb)
                        runCheckedTextureUpload(generated) {
                            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                            glOps.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, internalFormat, safeW, safeH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                        }
                    }
                }
                if (uploadError != GLES20.GL_NO_ERROR) {
                    deleteGlTexture(generated)
                    0
                } else {
                    generated
                }
            } else {
                0
            }
        }
        if (texId == 0) return GlesTexture(0, true, safeW, safeH)
        val created = GlesTexture(texId, hasAlpha = true, width = safeW, height = safeH, isTopDown = true, isSrgb = useHardwareSrgb)
        trackUploadedTextureMetadata(created)
        return created
    }

    private fun uploadTexture(
        id: UUID,
        d: TextureData,
        entry: SharedTextureEntry? = null,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
    ): GlesTexture {
        if (d.width <= 0 || d.height <= 0) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        if (d.pixelFormat.isCompressed) {
            if (d.levels.isEmpty()) {
                return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
            }
            return uploadCompressedTexture(id, d, colorSpace)
        }
        if (d.pixelFormat == TexturePixelFormat.RG8 || (d.usage.isTangentNormalMap && d.isTopDown)) {
            if (d.levels.isEmpty()) {
                return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
            }
            return uploadNormalMipChainTexture(id, d)
        }

        val prepared = entry?.currentFilamentPrepared()
        val preparedUseRgb565 = shouldUseCompactRgb565(d, allowCompactRgb565, prepared)
        val effectiveColorSpace = effectivePreparedColorSpace(d, colorSpace)
        val preparedPlan = planPreparedUncompressedUpload(
            data = d,
            prepared = prepared,
            useRgb565 = preparedUseRgb565,
            maxTextureSize = maxTextureSize,
            isEs3 = isEs3,
            allowGpuMipmapGeneration = allowGpuMipmapGeneration,
            colorSpace = effectiveColorSpace,
        )
        if (prepared != null && preparedPlan != null) {
            return uploadPreparedUncompressedTexture(
                id = id,
                d = d,
                prepared = prepared,
                plan = preparedPlan,
                colorSpace = effectiveColorSpace,
            )
        }
        if (d.levels.isEmpty() && canFallbackToLosslessPreparedRgbaLevel0(d, prepared, preparedUseRgb565)) {
            val fallbackRgba = extractLosslessPreparedRgbaLevel0(d, prepared)
            if (fallbackRgba != null) {
                return uploadFallbackRgb565FromTopDownRgba(
                    id = id,
                    d = d,
                    topDownRgbaLevel0 = fallbackRgba,
                    colorSpace = effectiveColorSpace,
                )
            }
        }

        if (d.levels.isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        val texId = glOps.glGenTexture()
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        // TextureOps stores rows bottom-up for legacy GL, matching OpenGL ES's bottom-left (0,0) UV origin.
        val clamped = clampTextureForUpload(d, maxTextureSize)
        val uploadW = clamped.width
        val uploadH = clamped.height
        val base = clamped.rgba
        val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
        val canMipmap = allowGpuMipmapGeneration && (isEs3 || pot) && uploadW > 1 && uploadH > 1
        val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val useRgb565 = shouldUseCompactRgb565(d, allowCompactRgb565) && base.size == uploadW * uploadH * 4
        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !useRgb565
        val internalFormat = when {
            useRgb565 -> GLES20.GL_RGB
            useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
            else -> GLES20.GL_RGBA
        }
        val sizedInternalFormat = when {
            useRgb565 -> GLES20.GL_RGB565
            useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
            else -> GLES30.GL_RGBA8
        }
        val pixelFormat = if (useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA
        val pixelType = if (useRgb565) GLES20.GL_UNSIGNED_SHORT_5_6_5 else GLES20.GL_UNSIGNED_BYTE
        val anisotropicEligible = canMipmap && wrapMode == GLES20.GL_REPEAT
        val payload = if (useRgb565) TextureOps.packRgb565(base, uploadW * uploadH) else base

        val uploadError = if (useEs3StorageAndPbo) {
            val storageLevels = if (canMipmap) fullMipLevelCount(uploadW, uploadH) else 1
            runCheckedTextureUpload(texId, restoreUnpackAlignment = useRgb565) {
                glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (useRgb565) 2 else 1)
                glOps.glTexStorage2D(GLES20.GL_TEXTURE_2D, storageLevels, sizedInternalFormat, uploadW, uploadH)
                uploadSubImage2D(
                    level = 0,
                    xoffset = 0,
                    yoffset = 0,
                    width = uploadW,
                    height = uploadH,
                    format = pixelFormat,
                    type = pixelType,
                    sizeBytes = payload.size,
                    writePixels = { buf ->
                        val _ = buf.put(payload).flip()
                    },
                )
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                if (canMipmap) {
                    glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                } else {
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                }
                if (anisotropicEligible && supportsAnisotropy) {
                    glOps.glTexParameterf(
                        GLES20.GL_TEXTURE_2D,
                        GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                        currentAnisotropy,
                    )
                }
            }
        } else {
            uploadPool.withScratch(payload.size) { buf ->
                val _ = buf.put(payload).flip()
                runCheckedTextureUpload(texId, restoreUnpackAlignment = useRgb565) {
                    glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (useRgb565) 2 else 1)
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        0,
                        internalFormat,
                        uploadW,
                        uploadH,
                        0,
                        pixelFormat,
                        pixelType,
                        buf,
                    )
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    if (canMipmap) {
                        glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                    } else {
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    }
                    if (anisotropicEligible && supportsAnisotropy) {
                        glOps.glTexParameterf(
                            GLES20.GL_TEXTURE_2D,
                            GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                            currentAnisotropy,
                        )
                    }
                }
            }
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteGlTexture(texId)
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = uploadW,
            height = uploadH,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
            isTopDown = false,
            isSrgb = useHardwareSrgb,
            isAnisotropicEligible = anisotropicEligible,
        )
    }

    private fun uploadPreparedUncompressedTexture(
        id: UUID,
        d: TextureData,
        prepared: PreparedFilamentTexture,
        plan: GlesPreparedUploadPlan,
        colorSpace: TextureColorSpace,
    ): GlesTexture {
        val texId = glOps.glGenTexture()
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !plan.useRgb565
        val internalFormat = when {
            plan.useRgb565 -> GLES20.GL_RGB
            useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
            else -> GLES20.GL_RGBA
        }
        val sizedInternalFormat = when {
            plan.useRgb565 -> GLES20.GL_RGB565
            useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
            else -> GLES30.GL_RGBA8
        }
        val pixelFormat = if (plan.useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA
        val pixelType = if (plan.useRgb565) GLES20.GL_UNSIGNED_SHORT_5_6_5 else GLES20.GL_UNSIGNED_BYTE
        val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GL_REPEAT_ENUM

        val uploadError = runCheckedTextureUpload(texId, restoreUnpackAlignment = plan.useRgb565) {
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (plan.useRgb565) 2 else 1)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            if (isEs3 && plan.maxLevelToSet != null) {
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
            }
            if (useEs3StorageAndPbo) {
                val storageLevels = if (plan.generateGpuMipmaps) {
                    fullMipLevelCount(plan.uploadWidth, plan.uploadHeight)
                } else {
                    plan.levelsToUpload
                }
                glOps.glTexStorage2D(
                    GLES20.GL_TEXTURE_2D,
                    storageLevels,
                    sizedInternalFormat,
                    plan.uploadWidth,
                    plan.uploadHeight,
                )
            }
            var mipW = plan.uploadWidth
            var mipH = plan.uploadHeight
            for (dstLevel in 0 until plan.levelsToUpload) {
                val levelBytes = prepared.levels[plan.startLevel + dstLevel]
                if (useEs3StorageAndPbo) {
                    uploadSubImage2D(
                        level = dstLevel,
                        xoffset = 0,
                        yoffset = 0,
                        width = mipW,
                        height = mipH,
                        format = pixelFormat,
                        type = pixelType,
                        sizeBytes = levelBytes.size,
                        writePixels = { buf ->
                            val _ = buf.put(levelBytes).flip()
                        },
                    )
                } else {
                    uploadPool.withScratch(levelBytes.size) { buf ->
                        val _ = buf.put(levelBytes).flip()
                        glOps.glTexImage2D(
                            GLES20.GL_TEXTURE_2D,
                            dstLevel,
                            internalFormat,
                            mipW,
                            mipH,
                            0,
                            pixelFormat,
                            pixelType,
                            buf,
                        )
                    }
                }
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            if (plan.generateGpuMipmaps) {
                glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            }
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteGlTexture(texId)
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = plan.uploadWidth,
            height = plan.uploadHeight,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
            isTopDown = true,
            isSrgb = useHardwareSrgb,
            isAnisotropicEligible = anisotropicEligible,
        )
    }

    /**
     * Fallback upload when `preferCompactOpaqueRgb565` toggled from `false` to `true` on a
     * stripped pool entry that still holds lossless top-down `RGBA8` level-0 pixels. Packs to
     * `RGB565` (building a CPU sRGB mip chain when an sRGB slot requires mipmaps) without
     * triggering a JPEG2000 re-decode.
     */
    private fun uploadFallbackRgb565FromTopDownRgba(
        id: UUID,
        d: TextureData,
        topDownRgbaLevel0: ByteArray,
        colorSpace: TextureColorSpace,
    ): GlesTexture {
        val clamped = clampTextureForUpload(
            TextureData(
                width = d.width,
                height = d.height,
                hasAlpha = d.hasAlpha,
                levels = listOf(topDownRgbaLevel0),
                isFullyTransparent = d.isFullyTransparent,
                isPreviewMip = d.isPreviewMip,
                targetMaxDimension = d.targetMaxDimension,
                pixelFormat = d.pixelFormat,
                usage = d.usage,
                isTopDown = true,
            ),
            maxTextureSize,
        )
        val uploadW = clamped.width
        val uploadH = clamped.height
        val base = clamped.rgba
        val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
        val expectedFull = fullMipLevelCount(uploadW, uploadH)
        val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val canMipmap = (isEs3 || pot) && expectedFull > 1
        val useCpuSrgbMipChain = colorSpace == TextureColorSpace.SRGB && canMipmap
        val levelsToUpload: List<ByteArray>
        val generateGpuMipmaps: Boolean
        val useMipmapFilter: Boolean
        if (useCpuSrgbMipChain) {
            levelsToUpload = TextureOps.buildSrgbMipChain(
                rgba = base,
                w = uploadW,
                h = uploadH,
                flipSourceVertically = false,
                packRgb565 = true,
            )
            if (levelsToUpload.isEmpty()) {
                return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
            }
            generateGpuMipmaps = false
            useMipmapFilter = levelsToUpload.size > 1
        } else {
            val packed = TextureOps.packRgb565NativeOrder(base, uploadW * uploadH)
            if (packed.size != uploadW * uploadH * 2) {
                return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
            }
            levelsToUpload = listOf(packed)
            generateGpuMipmaps = allowGpuMipmapGeneration && canMipmap
            useMipmapFilter = generateGpuMipmaps
        }

        val texId = glOps.glGenTexture()
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        val anisotropicEligible = useMipmapFilter && wrapMode == GLES20.GL_REPEAT

        val uploadError = runCheckedTextureUpload(texId, restoreUnpackAlignment = true) {
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 2)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            if (useEs3StorageAndPbo) {
                val storageLevels = if (generateGpuMipmaps) {
                    fullMipLevelCount(uploadW, uploadH)
                } else {
                    levelsToUpload.size
                }
                glOps.glTexStorage2D(
                    GLES20.GL_TEXTURE_2D,
                    storageLevels,
                    GLES20.GL_RGB565,
                    uploadW,
                    uploadH,
                )
            }
            var mipW = uploadW
            var mipH = uploadH
            for (dstLevel in levelsToUpload.indices) {
                val levelBytes = levelsToUpload[dstLevel]
                if (useEs3StorageAndPbo) {
                    uploadSubImage2D(
                        level = dstLevel,
                        xoffset = 0,
                        yoffset = 0,
                        width = mipW,
                        height = mipH,
                        format = GLES20.GL_RGB,
                        type = GLES20.GL_UNSIGNED_SHORT_5_6_5,
                        sizeBytes = levelBytes.size,
                        writePixels = { buf ->
                            val _ = buf.put(levelBytes).flip()
                        },
                    )
                } else {
                    uploadPool.withScratch(levelBytes.size) { buf ->
                        val _ = buf.put(levelBytes).flip()
                        glOps.glTexImage2D(
                            GLES20.GL_TEXTURE_2D,
                            dstLevel,
                            GLES20.GL_RGB,
                            mipW,
                            mipH,
                            0,
                            GLES20.GL_RGB,
                            GLES20.GL_UNSIGNED_SHORT_5_6_5,
                            buf,
                        )
                    }
                }
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            if (generateGpuMipmaps) {
                glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            }
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteGlTexture(texId)
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = uploadW,
            height = uploadH,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
            isTopDown = true,
            isSrgb = false,
            isAnisotropicEligible = anisotropicEligible,
        )
    }

    private fun uploadNormalMipChainTexture(
        id: UUID,
        d: TextureData,
    ): GlesTexture {
        val plan = planNormalMipChainUpload(
            data = d,
            maxTextureSize = maxTextureSize,
            isEs3 = isEs3,
        ) ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        val texId = glOps.glGenTexture()
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        val internalFormat = when {
            plan.isRg8 -> GLES30.GL_RG8
            isEs3 -> GLES30.GL_RGBA8
            else -> GLES20.GL_RGBA
        }
        val pixelFormat = if (plan.isRg8) GLES30.GL_RG else GLES20.GL_RGBA
        val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GL_REPEAT_ENUM

        val uploadError = runCheckedTextureUpload(texId) {
            // Pre-renormalized top-down normal mip chain (RG8 for opaque normals, RGBA8 for
            // alpha-bearing legacy specular glossiness normals). Upload every mip level directly
            // without glGenerateMipmap so hardware box filtering never corrupts unit-length normals.
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
            if (isEs3 && plan.maxLevelToSet != null) {
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
            }
            if (useEs3StorageAndPbo) {
                glOps.glTexStorage2D(
                    GLES20.GL_TEXTURE_2D,
                    plan.levelsToUpload,
                    internalFormat,
                    plan.uploadWidth,
                    plan.uploadHeight,
                )
            }
            var mipW = plan.uploadWidth
            var mipH = plan.uploadHeight
            for (dstLevel in 0 until plan.levelsToUpload) {
                val levelBytes = d.levels[plan.startLevel + dstLevel]
                if (useEs3StorageAndPbo) {
                    uploadSubImage2D(
                        level = dstLevel,
                        xoffset = 0,
                        yoffset = 0,
                        width = mipW,
                        height = mipH,
                        format = pixelFormat,
                        type = GLES20.GL_UNSIGNED_BYTE,
                        sizeBytes = levelBytes.size,
                        writePixels = { buf ->
                            val _ = buf.put(levelBytes).flip()
                        },
                    )
                } else {
                    uploadPool.withScratch(levelBytes.size) { buf ->
                        val _ = buf.put(levelBytes).flip()
                        glOps.glTexImage2D(
                            GLES20.GL_TEXTURE_2D,
                            dstLevel,
                            internalFormat,
                            mipW,
                            mipH,
                            0,
                            pixelFormat,
                            GLES20.GL_UNSIGNED_BYTE,
                            buf,
                        )
                    }
                }
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteGlTexture(texId)
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        if (d.isTopDown) {
            val _ = topDownGlIds.add(texId)
        }
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = plan.uploadWidth,
            height = plan.uploadHeight,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
            isTopDown = d.isTopDown,
            isSrgb = false,
            isAnisotropicEligible = anisotropicEligible,
        )
    }

    private fun uploadCompressedTexture(
        id: UUID,
        d: TextureData,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): GlesTexture {
        if (!supportsFormat(compressionProfile, d.pixelFormat, isEs3 = isEs3)) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
        val glFormat = GlesTextureCompressionPolicy.glCompressedInternalFormat(
            format = d.pixelFormat,
            colorSpace = colorSpace,
            isEs3 = isEs3,
        )
            ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        val plan = planCompressedUpload(d.width, d.height, d.levels.size, isEs3, maxTextureSize)
            ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        for (dstLevel in 0 until plan.levelsToUpload) {
            if (d.levels[plan.startLevel + dstLevel].isEmpty()) {
                return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
            }
        }
        val texId = glOps.glGenTexture()
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GL_REPEAT_ENUM
        val uploadError = runCheckedTextureUpload(texId) {
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            glOps.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
            )
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
            if (isEs3 && plan.maxLevelToSet != null) {
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
            }
            if (useEs3StorageAndPbo) {
                glOps.glTexStorage2D(
                    GLES20.GL_TEXTURE_2D,
                    plan.levelsToUpload,
                    glFormat,
                    plan.uploadWidth,
                    plan.uploadHeight,
                )
            }
            var mipW = plan.uploadWidth
            var mipH = plan.uploadHeight
            for (dstLevel in 0 until plan.levelsToUpload) {
                val levelBytes = d.levels[plan.startLevel + dstLevel]
                if (useEs3StorageAndPbo) {
                    uploadCompressedSubImage2D(
                        level = dstLevel,
                        width = mipW,
                        height = mipH,
                        glFormat = glFormat,
                        levelBytes = levelBytes,
                    )
                } else {
                    uploadPool.withScratch(levelBytes.size) { buf ->
                        val _ = buf.put(levelBytes).flip()
                        glOps.glCompressedTexImage2D(
                            GLES20.GL_TEXTURE_2D,
                            dstLevel,
                            glFormat,
                            mipW,
                            mipH,
                            0,
                            levelBytes.size,
                            buf,
                        )
                    }
                }
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
        }
        if (uploadError != GLES20.GL_NO_ERROR) {
            deleteGlTexture(texId)
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        val _ = topDownGlIds.add(texId)
        if (!d.isPreviewMip) {
            sharedPool?.consumeAfterGpuUpload(id)
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = plan.uploadWidth,
            height = plan.uploadHeight,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
            isTopDown = true,
            isSrgb = useHardwareSrgb,
            isAnisotropicEligible = anisotropicEligible,
        )
    }

    private fun createSolidTexture(
        r: Int,
        g: Int,
        b: Int,
        a: Int,
    ): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        uploadPool.withScratch(4) { buf ->
            buf
                .put(r.toByte())
                .put(g.toByte())
                .put(b.toByte())
                .put(a.toByte())
                .flip()
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            try {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            } finally {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            }
        }
        return texId
    }

    private fun deleteGlTexture(glId: Int) {
        if (glId != 0) {
            val _ = topDownGlIds.remove(glId)
            val _ = srgbGlIds.remove(glId)
            val _ = anisotropicEligibleGlIds.remove(glId)
            val _ = widthByGlId.remove(glId)
            val override = deleteOverride
            if (override != null) {
                override(glId)
            } else {
                glOps.glDeleteTexture(glId)
            }
        }
    }

    fun destroy() {
        onAssetTextureUploaded = null
        coordinator.destroy()
        deleteGlTexture(whiteTextureId)
        whiteTextureId = 0
        deleteGlTexture(transparentTextureId)
        transparentTextureId = 0
        destroyPbos()
        pendingBatchedGlErrorCheck = false
        strictErrorCheckRemainingUploads = 0
        topDownGlIds.clear()
        srgbGlIds.clear()
        anisotropicEligibleGlIds.clear()
        widthByGlId.clear()
        if (sharedPool == null) uploadPool.clear()
    }

    /**
     * Detaches the [TextureFetcher] completion listener and resets CPU-side cache, callback, and
     * PBO tracking state after an EGL context loss without issuing OpenGL calls.
     */
    fun resetAfterContextLoss() {
        collectActiveTextureIds = null
        onBeforeDestroyTexture = null
        onAssetTextureUploaded = null
        coordinator.resetAfterContextLoss()
        whiteTextureId = 0
        transparentTextureId = 0
        pboIds.fill(0)
        pboCapacities.fill(0)
        pboRingCursor = 0
        pendingBatchedGlErrorCheck = false
        strictErrorCheckRemainingUploads = 0
        topDownGlIds.clear()
        srgbGlIds.clear()
        anisotropicEligibleGlIds.clear()
        widthByGlId.clear()
        if (sharedPool == null) uploadPool.clear()
    }

    companion object {
        private const val DEFAULT_MAX_TEXTURE_SIZE = 2048
        private const val MAX_UPLOADS_PER_FRAME = 6
        private const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        private const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
        private const val MAX_GL_ERROR_DRAIN_COUNT = 8
        internal const val PBO_RING_SIZE: Int = 4
        internal const val PBO_RETAIN_THRESHOLD_BYTES: Int = 256 * 1024
        internal const val STRICT_ERROR_CHECK_COOLDOWN_UPLOADS: Int = 16
        internal const val GL_REPEAT_ENUM: Int = 0x2901
        internal const val GL_CLAMP_TO_EDGE_ENUM: Int = 0x812F

        internal fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

        internal fun supportsFormat(
            profile: TextureCompressionProfile,
            format: TexturePixelFormat,
            isEs3: Boolean = false,
        ): Boolean = format == TexturePixelFormat.RGBA8 ||
            (isEs3 && format == TexturePixelFormat.RG8) ||
            format == profile.opaqueFormat ||
            format == profile.alphaFormat

        /**
         * Extract a lossless top-down `RGBA8` level-0 buffer from [prepared], or `null` if
         * [prepared] is absent, compacted to lossy `RGB565`, or has mismatched dimensions.
         */
        internal fun extractLosslessPreparedRgbaLevel0(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
        ): ByteArray? {
            if (prepared == null || data.width <= 0 || data.height <= 0) return null
            if (prepared.isCompactedRgb565 || prepared.format != PreparedFilamentPixelFormat.RGBA8) return null
            val level0 = prepared.levels.firstOrNull() ?: return null
            val expectedBytes = data.width.toLong() * data.height.toLong() * 4L
            return if (level0.size.toLong() == expectedBytes) level0 else null
        }

        /**
         * Whether a stripped pool entry holding lossless top-down `RGBA8` prepared level-0 pixels
         * can satisfy an `RGB565` upload via level-0 conversion instead of re-decoding.
         */
        internal fun canFallbackToLosslessPreparedRgbaLevel0(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
            useRgb565: Boolean,
        ): Boolean = useRgb565 &&
            prepared != null &&
            !prepared.isCompactedRgb565 &&
            extractLosslessPreparedRgbaLevel0(data, prepared) != null

        /**
         * Plan direct upload of an off-thread prepared top-down uncompressed texture (`RGBA8` or
         * `RGB565`), either as a pre-built multi-level sRGB mip chain (no `glGenerateMipmap`) or as
         * a single prepared level-0 buffer (with optional `glGenerateMipmap`).
         *
         * Enforces Filament color-space parity: never uploads a CPU-built sRGB mip chain into a
         * [TextureColorSpace.LINEAR] slot, and requires `prepared.hasFullMipChain &&
         * prepared.isSrgbMipped` when a [TextureColorSpace.SRGB] upload cannot use hardware
         * `GL_SRGB8_ALPHA8` and needs mipmaps.
         *
         * Returns `null` when [prepared] is absent, mismatched with [useRgb565] or [colorSpace],
         * oversized without a fitting mip level, or has malformed level byte counts so callers fall
         * back safely.
         */
        internal fun planPreparedUncompressedUpload(
            data: TextureData,
            prepared: PreparedFilamentTexture?,
            useRgb565: Boolean,
            maxTextureSize: Int,
            isEs3: Boolean,
            allowGpuMipmapGeneration: Boolean = true,
            colorSpace: TextureColorSpace = TextureColorSpace.SRGB,
        ): GlesPreparedUploadPlan? {
            if (prepared == null) return null
            if (data.width <= 0 || data.height <= 0 || prepared.levels.isEmpty()) return null
            if (prepared.isCompactedRgb565 != useRgb565) return null
            val expectedFormat = if (useRgb565) PreparedFilamentPixelFormat.RGB565 else PreparedFilamentPixelFormat.RGBA8
            if (prepared.format != expectedFormat) return null
            val bytesPerPixel = if (useRgb565) 2 else 4
            val safeLimit = maxTextureSize.coerceAtLeast(1)

            var startLevel = 0
            var uploadW = data.width
            var uploadH = data.height
            while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < prepared.levels.size) {
                uploadW = (uploadW / 2).coerceAtLeast(1)
                uploadH = (uploadH / 2).coerceAtLeast(1)
                startLevel++
            }
            if (uploadW > safeLimit || uploadH > safeLimit) return null

            val availableLevels = prepared.levels.size - startLevel
            if (availableLevels <= 0) return null
            val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
            val expectedFull = fullMipLevelCount(uploadW, uploadH)
            val wrapMode = if (isEs3 || pot) GL_REPEAT_ENUM else GL_CLAMP_TO_EDGE_ENUM
            val usePrebuiltMipChain = prepared.hasFullMipChain && availableLevels > 1

            // Filament color-space parity: never upload a CPU-built sRGB mip chain into a linear
            // slot, and require a CPU-built sRGB mip chain when an sRGB upload cannot use hardware
            // GL_SRGB8_ALPHA8 (ES 2.0 or RGB565) and needs mipmaps.
            if (colorSpace == TextureColorSpace.LINEAR && usePrebuiltMipChain && prepared.isSrgbMipped) {
                return null
            }
            val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !useRgb565
            val needsCpuSrgbMipChain = colorSpace == TextureColorSpace.SRGB &&
                !useHardwareSrgb &&
                (isEs3 || pot) &&
                expectedFull > 1
            if (needsCpuSrgbMipChain && !(usePrebuiltMipChain && prepared.isSrgbMipped)) {
                return null
            }
            val levelsToUpload: Int
            val useMipmapFilter: Boolean
            val generateGpuMipmaps: Boolean
            val maxLevelToSet: Int?
            if (usePrebuiltMipChain) {
                if (!isEs3) {
                    val canMipmap = pot && availableLevels >= expectedFull
                    levelsToUpload = if (canMipmap) availableLevels else 1
                    useMipmapFilter = canMipmap
                    maxLevelToSet = null
                } else {
                    levelsToUpload = availableLevels
                    useMipmapFilter = levelsToUpload > 1
                    maxLevelToSet = if (levelsToUpload < expectedFull) levelsToUpload - 1 else null
                }
                generateGpuMipmaps = false
            } else {
                levelsToUpload = 1
                generateGpuMipmaps = allowGpuMipmapGeneration && (isEs3 || pot) && uploadW > 1 && uploadH > 1
                useMipmapFilter = generateGpuMipmaps
                maxLevelToSet = null
            }

            var mipW = uploadW
            var mipH = uploadH
            for (dstLevel in 0 until levelsToUpload) {
                val expectedBytes = mipW.toLong() * mipH.toLong() * bytesPerPixel.toLong()
                if (prepared.levels[startLevel + dstLevel].size.toLong() != expectedBytes) return null
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            return GlesPreparedUploadPlan(
                startLevel = startLevel,
                levelsToUpload = levelsToUpload,
                uploadWidth = uploadW,
                uploadHeight = uploadH,
                useRgb565 = useRgb565,
                usePrebuiltMipChain = usePrebuiltMipChain,
                generateGpuMipmaps = generateGpuMipmaps,
                wrapMode = wrapMode,
                useMipmapFilter = useMipmapFilter,
                maxLevelToSet = maxLevelToSet,
            )
        }

        /**
         * Plan direct upload of a pre-renormalized tangent-space normal mip chain (`RG8` or `RGBA8`).
         * Returns `null` if [data] uses `RG8` on an OpenGL ES 2.0 context or has malformed mip buffers.
         */
        internal fun planNormalMipChainUpload(
            data: TextureData,
            maxTextureSize: Int,
            isEs3: Boolean,
        ): GlesNormalMipUploadPlan? {
            if (data.width <= 0 || data.height <= 0 || data.levels.isEmpty()) return null
            val isRg8 = data.pixelFormat == TexturePixelFormat.RG8
            if (isRg8 && !isEs3) return null
            if (!isRg8 && data.pixelFormat != TexturePixelFormat.RGBA8) return null
            val bytesPerPixel = if (isRg8) 2 else 4
            val safeLimit = maxTextureSize.coerceAtLeast(1)

            var startLevel = 0
            var uploadW = data.width
            var uploadH = data.height
            while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < data.levels.size) {
                uploadW = (uploadW / 2).coerceAtLeast(1)
                uploadH = (uploadH / 2).coerceAtLeast(1)
                startLevel++
            }
            if (uploadW > safeLimit || uploadH > safeLimit) return null

            val availableLevels = data.levels.size - startLevel
            if (availableLevels <= 0) return null
            val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
            val expectedFull = fullMipLevelCount(uploadW, uploadH)
            val wrapMode = if (isEs3 || pot) GL_REPEAT_ENUM else GL_CLAMP_TO_EDGE_ENUM
            val levelsToUpload: Int
            val useMipmapFilter: Boolean
            val maxLevelToSet: Int?
            if (!isEs3) {
                val canMipmap = pot && availableLevels >= expectedFull && availableLevels > 1
                levelsToUpload = if (canMipmap) availableLevels else 1
                useMipmapFilter = canMipmap
                maxLevelToSet = null
            } else {
                levelsToUpload = availableLevels
                useMipmapFilter = levelsToUpload > 1
                maxLevelToSet = if (levelsToUpload < expectedFull) levelsToUpload - 1 else null
            }

            var mipW = uploadW
            var mipH = uploadH
            for (dstLevel in 0 until levelsToUpload) {
                val expectedBytes = mipW.toLong() * mipH.toLong() * bytesPerPixel.toLong()
                if (data.levels[startLevel + dstLevel].size.toLong() != expectedBytes) return null
                mipW = (mipW / 2).coerceAtLeast(1)
                mipH = (mipH / 2).coerceAtLeast(1)
            }
            return GlesNormalMipUploadPlan(
                startLevel = startLevel,
                levelsToUpload = levelsToUpload,
                uploadWidth = uploadW,
                uploadHeight = uploadH,
                isRg8 = isRg8,
                bytesPerPixel = bytesPerPixel,
                wrapMode = wrapMode,
                useMipmapFilter = useMipmapFilter,
                maxLevelToSet = maxLevelToSet,
            )
        }

        internal fun fullMipLevelCount(width: Int, height: Int): Int {
            var levels = 1
            var w = width.coerceAtLeast(1)
            var h = height.coerceAtLeast(1)
            while (w > 1 || h > 1) {
                w = (w / 2).coerceAtLeast(1)
                h = (h / 2).coerceAtLeast(1)
                levels++
            }
            return levels
        }

        /**
         * Plan GLES compressed texture upload parameters:
         * - Skips oversized top mip levels exceeding [maxTextureSize] and returns `null` if no available mip fits.
         * - On ES 2.0 with NPOT dimensions, enforce `GL_CLAMP_TO_EDGE` and non-mipmapped single-level upload.
         * - On ES 2.0 with partial mip chains, fall back to level 0 with `GL_LINEAR` (ES 2.0 lacks `GL_TEXTURE_MAX_LEVEL`).
         * - On ES 3.0 with partial mip chains, upload all available levels and set `GL_TEXTURE_MAX_LEVEL = levels - 1`.
         */
        internal fun planCompressedUpload(
            width: Int,
            height: Int,
            availableLevels: Int,
            isEs3: Boolean,
            maxTextureSize: Int = DEFAULT_MAX_TEXTURE_SIZE,
        ): GlesCompressedUploadPlan? {
            if (width <= 0 || height <= 0 || availableLevels <= 0) return null
            val safeLimit = maxTextureSize.coerceAtLeast(1)
            var startLevel = 0
            var uploadW = width
            var uploadH = height
            while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < availableLevels) {
                uploadW = (uploadW / 2).coerceAtLeast(1)
                uploadH = (uploadH / 2).coerceAtLeast(1)
                startLevel++
            }
            if (uploadW > safeLimit || uploadH > safeLimit) return null

            val remainingLevels = availableLevels - startLevel
            val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
            val expectedFull = fullMipLevelCount(uploadW, uploadH)
            val wrapMode = if (isEs3 || pot) GL_REPEAT_ENUM else GL_CLAMP_TO_EDGE_ENUM
            if (!isEs3) {
                val canMipmap = pot && remainingLevels >= expectedFull && remainingLevels > 1
                val levelsToUpload = if (canMipmap) remainingLevels else 1
                return GlesCompressedUploadPlan(
                    startLevel = startLevel,
                    levelsToUpload = levelsToUpload,
                    uploadWidth = uploadW,
                    uploadHeight = uploadH,
                    wrapMode = wrapMode,
                    useMipmapFilter = canMipmap,
                    maxLevelToSet = null,
                )
            }
            val useMipmap = remainingLevels > 1
            val maxLevel = if (remainingLevels < expectedFull) remainingLevels - 1 else null
            return GlesCompressedUploadPlan(
                startLevel = startLevel,
                levelsToUpload = remainingLevels,
                uploadWidth = uploadW,
                uploadHeight = uploadH,
                wrapMode = wrapMode,
                useMipmapFilter = useMipmap,
                maxLevelToSet = maxLevel,
            )
        }
    }
}

/**
 * Resolve the base-color [GlesTexture] for a world prim face.
 *
 * Synthetic media UUIDs from [SimObject.mediaTextureIds] are looked up via
 * [GlesTextureCache.getResidentMedia] and never call [GlesTextureCache.enqueuePriority] or trigger
 * network texture fetches when a media frame has not arrived yet.
 */
internal fun resolveGlesFaceBaseTexture(
    textures: GlesTextureCache,
    effectiveTexId: UUID?,
    mediaId: UUID?,
    isJelly: Boolean,
    isInvisibleTex: Boolean,
    priorityTier: Int,
    distanceSq: Float,
    targetMaxDimension: Int,
    highPriority: Boolean,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    allowCompactRgb565: Boolean = true,
    usage: TextureUsage = defaultTextureUsage(colorSpace),
    onPendingTexture: () -> Unit,
): GlesTexture? {
    if (isJelly || isInvisibleTex || effectiveTexId == null) return null
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID }
    if (sanitizedMediaId != null && effectiveTexId == sanitizedMediaId) {
        return textures.getResidentMedia(effectiveTexId, colorSpace)
    }
    val res =
        textures.get(
            id = effectiveTexId,
            highPriority = highPriority,
            targetMaxDimension = targetMaxDimension,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
    if (res == null || res.isPreviewMip) {
        textures.enqueuePriority(
            id = effectiveTexId,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
        onPendingTexture()
    }
    return res
}

/**
 * Resolve a non-base-color material slot [GlesTexture] (normal, metallic-roughness, or PBR
 * emissive) for a world prim face.
 *
 * When [slotTexId] matches the face's non-null, non-[FaceAppearance.NULL_ID] [mediaId] (for
 * example a PBR emissive slot overridden by `effectiveSlotTexture(..., TextureSlot.EMISSIVE,
 * mediaId)`), this resolves via [GlesTextureCache.getResidentMedia] and never enqueues a priority
 * asset fetch or marks pending textures.
 */
internal fun resolveGlesFaceSlotTexture(
    textures: GlesTextureCache,
    slotTexId: UUID?,
    mediaId: UUID?,
    isJelly: Boolean,
    priorityTier: Int,
    distanceSq: Float,
    targetMaxDimension: Int,
    highPriority: Boolean,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    allowCompactRgb565: Boolean = true,
    usage: TextureUsage = defaultTextureUsage(colorSpace),
    onPendingTexture: () -> Unit,
): GlesTexture? = resolveGlesFaceBaseTexture(
    textures = textures,
    effectiveTexId = slotTexId,
    mediaId = mediaId,
    isJelly = isJelly,
    isInvisibleTex = false,
    priorityTier = priorityTier,
    distanceSq = distanceSq,
    targetMaxDimension = targetMaxDimension,
    highPriority = highPriority,
    colorSpace = colorSpace,
    allowCompactRgb565 = allowCompactRgb565,
    usage = usage,
    onPendingTexture = onPendingTexture,
)
