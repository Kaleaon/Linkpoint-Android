package app.linkpoint.core.image

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import app.linkpoint.core.net.isCompletedSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max

/**
 * A texture ready for the GPU: mip levels (level 0 first).
 *
 * Uncompressed [TexturePixelFormat.RGBA8] levels store rows bottom-up (SL `v = 0` at row 0).
 * Hardware block-compressed levels ([TexturePixelFormat.ASTC_4X4], [TexturePixelFormat.ETC2_EAC_RGBA8],
 * [TexturePixelFormat.ETC2_RGB8]) store top-down 4x4 blocks matching Filament's `flipUV: true`
 * texture sampling orientation.
 */
class TextureData(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val levels: List<ByteArray>,
    /** True when the image carries an alpha channel and every single pixel has alpha == 0 (e.g. full-body avatar alpha mask). */
    val isFullyTransparent: Boolean = false,
    /** True when this decoded texture is a lower-resolution predictive preview mipmap awaiting full-res upgrade. */
    val isPreviewMip: Boolean = false,
    /** Target max dimension constraint under which this texture was decoded (used for distance-based upgrades). */
    val targetMaxDimension: Int = max(width, height),
    /** Pixel/block storage format of [levels]. */
    val pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
) {
    fun levelWidth(l: Int) = max(1, width shr l)
    fun levelHeight(l: Int) = max(1, height shr l)

    /** Full hardware mip-pyramid level count expected on the GPU (down to 1x1). */
    fun expectedGpuMipLevels(): Int {
        val m = max(width, height).coerceAtLeast(1)
        return (floor(log2(m.toDouble())).toInt() + 1).coerceAtLeast(1)
    }
}

object TextureOps {
    /**
     * Expand a decoded image to RGBA, flip it so row 0 is the bottom, and optionally build
     * the CPU mip chain. Pass [generateCpuMipChain] = false when the GPU generates hardware
     * mipmaps (`glGenerateMipmap` / `Texture.generateMipmaps`), saving CPU box-filtering & RAM.
     */
    fun fromImage(
        img: J2kImage,
        isPreviewMip: Boolean = false,
        generateCpuMipChain: Boolean = true,
        targetMaxDimension: Int = max(img.width, img.height),
    ): TextureData {
        val w = img.width
        val h = img.height
        val c = img.components
        val rgba = ByteArray(w * h * 4)
        var hasAlpha = false
        var hasOpaque = false
        for (y in 0 until h) {
            val srcRow = h - 1 - y // flip: SL texture space has v = 0 at the bottom
            for (x in 0 until w) {
                val s = (srcRow * w + x) * c
                val d = (y * w + x) * 4
                when (c) {
                    1 -> {
                        val g = img.data[s]
                        rgba[d] = g
                        rgba[d + 1] = g
                        rgba[d + 2] = g
                        rgba[d + 3] = -1
                    }

                    2 -> {
                        val g = img.data[s]
                        rgba[d] = g
                        rgba[d + 1] = g
                        rgba[d + 2] = g
                        rgba[d + 3] = img.data[s + 1]
                    }

                    3 -> {
                        rgba[d] = img.data[s]
                        rgba[d + 1] = img.data[s + 1]
                        rgba[d + 2] = img.data[s + 2]
                        rgba[d + 3] = -1
                    }

                    else -> {
                        rgba[d] = img.data[s]
                        rgba[d + 1] = img.data[s + 1]
                        rgba[d + 2] = img.data[s + 2]
                        rgba[d + 3] = img.data[s + 3]
                    }
                }
                if (c == 2 || c == 4) {
                    val a = rgba[d + 3]
                    if (a != (-1).toByte()) hasAlpha = true
                    if (a != 0.toByte()) hasOpaque = true
                }
            }
        }
        val fullyTransparent = (c == 2 || c == 4) && w > 0 && h > 0 && !hasOpaque
        val levels = if (generateCpuMipChain) mipChain(rgba, w, h) else listOf(rgba)
        return TextureData(w, h, hasAlpha, levels, fullyTransparent, isPreviewMip, targetMaxDimension)
    }

    /** Expanded top-down RGBA8 level-0 buffer ready for native ASTC/ETC2 block compression. */
    class TopDownRgba(
        val rgba: ByteArray,
        val hasAlpha: Boolean,
        val isFullyTransparent: Boolean,
    )

    /**
     * Expand a decoded [J2kImage] directly to top-row-first RGBA8 (no vertical flip) for
     * Filament-oriented block compression, computing alpha presence and full-transparency flags.
     */
    fun toTopDownRgba(img: J2kImage): TopDownRgba {
        val w = img.width
        val h = img.height
        val c = img.components
        val pixelCount = w * h
        val rgba = ByteArray(pixelCount * 4)
        var hasAlpha = false
        var hasOpaque = false
        for (i in 0 until pixelCount) {
            val s = i * c
            val d = i * 4
            when (c) {
                1 -> {
                    val g = img.data[s]
                    rgba[d] = g
                    rgba[d + 1] = g
                    rgba[d + 2] = g
                    rgba[d + 3] = -1
                }

                2 -> {
                    val g = img.data[s]
                    rgba[d] = g
                    rgba[d + 1] = g
                    rgba[d + 2] = g
                    rgba[d + 3] = img.data[s + 1]
                }

                3 -> {
                    rgba[d] = img.data[s]
                    rgba[d + 1] = img.data[s + 1]
                    rgba[d + 2] = img.data[s + 2]
                    rgba[d + 3] = -1
                }

                else -> {
                    rgba[d] = img.data[s]
                    rgba[d + 1] = img.data[s + 1]
                    rgba[d + 2] = img.data[s + 2]
                    rgba[d + 3] = img.data[s + 3]
                }
            }
            if (c == 2 || c == 4) {
                val a = rgba[d + 3]
                if (a != (-1).toByte()) hasAlpha = true
                if (a != 0.toByte()) hasOpaque = true
            }
        }
        val fullyTransparent = (c == 2 || c == 4) && w > 0 && h > 0 && !hasOpaque
        return TopDownRgba(rgba, hasAlpha, fullyTransparent)
    }

    /** Pack bottom-up RGBA8 texels into tightly-packed little-endian RGB565 (2 bytes/pixel) for opaque GLES textures. */
    fun packRgb565(rgba: ByteArray, pixelCount: Int): ByteArray {
        val count = minOf(pixelCount, rgba.size / 4).coerceAtLeast(0)
        val out = ByteArray(count * 2)
        var s = 0
        var d = 0
        for (i in 0 until count) {
            val r = (rgba[s].toInt() and 0xFF) ushr 3
            val g = (rgba[s + 1].toInt() and 0xFF) ushr 2
            val b = (rgba[s + 2].toInt() and 0xFF) ushr 3
            val packed = (r shl 11) or (g shl 5) or b
            out[d] = (packed and 0xFF).toByte()
            out[d + 1] = ((packed ushr 8) and 0xFF).toByte()
            s += 4
            d += 2
        }
        return out
    }

    /** Box-filtered mip chain down to 1x1. */
    fun mipChain(base: ByteArray, w: Int, h: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        out += base
        var cw = w
        var ch = h
        var cur = base
        while (cw > 1 || ch > 1) {
            val nw = max(1, cw / 2)
            val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * 4)
            for (y in 0 until nh) {
                for (x in 0 until nw) {
                    val x0 = minOf(2 * x, cw - 1)
                    val x1 = minOf(2 * x + 1, cw - 1)
                    val y0 = minOf(2 * y, ch - 1)
                    val y1 = minOf(2 * y + 1, ch - 1)
                    for (k in 0..3) {
                        val s = (cur[(y0 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y0 * cw + x1) * 4 + k].toInt() and 0xFF) +
                            (cur[(y1 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y1 * cw + x1) * 4 + k].toInt() and 0xFF)
                        next[(y * nw + x) * 4 + k] = ((s + 2) / 4).toByte()
                    }
                }
            }
            out += next
            cur = next
            cw = nw
            ch = nh
        }
        return out
    }
}

/**
 * Downloads textures from the region's GetTexture capability and decodes them (JPEG 2000).
 *
 * Supports two-tier progressive decoding:
 *  1. **Predictive low-res mipmaps ([requestMip] / [peekMip]):** Quickly decodes only the
 *     coarse JPEG 2000 wavelet levels (e.g., 32–128 px) for objects in the player's immediate
 *     outer frustum before they enter the viewport, keeping CPU decode and RAM tiny.
 *  2. **Full-resolution viewport textures ([request] / [peek]):** Decodes up to [maxDimension]
 *     reusing the already-downloaded/disk-cached J2K codestream with zero duplicate HTTP fetches.
 */
class TextureFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    maxDimension: Int = DEFAULT_MAX_DIMENSION,
    val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val diskCache: DiskByteCache? = null,
    val maxPreloadConcurrent: Int = DEFAULT_MAX_PRELOAD_CONCURRENT,
    maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_CACHE_BYTES,
    maxMipCacheBytes: Long = DEFAULT_MAX_MIP_CACHE_BYTES,
    val maxAvatarConcurrent: Int = DEFAULT_MAX_AVATAR_CONCURRENT,
    private val generateCpuMipChain: Boolean = true,
    blockCompressor: TextureBlockCompressor? = null,
    initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
    maxHttpConcurrent: Int = DEFAULT_HTTP_CONCURRENCY,
    maxResponseBytes: Int = MAX_TEXTURE_RESPONSE_BYTES,
    maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
    tierMaxDimension: Int = MAX_SUPPORTED_DIMENSION,
) {
    private val capLock = Any()

    @Volatile
    private var _tierMaxDimension: Int = tierMaxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    /** Active memory-tier texture dimension ceiling (clamped to 1..1024px). */
    val tierMaxDimension: Int get() = _tierMaxDimension

    @Volatile
    private var _maxDecodedCacheBytes: Long = maxDecodedCacheBytes.coerceAtLeast(0L)

    /** Active decoded full-texture RAM cache budget in bytes. */
    val maxDecodedCacheBytes: Long get() = _maxDecodedCacheBytes

    @Volatile
    private var _maxMipCacheBytes: Long = maxMipCacheBytes.coerceAtLeast(0L)

    /** Active decoded preview-mip RAM cache budget in bytes. */
    val maxMipCacheBytes: Long get() = _maxMipCacheBytes

    @Volatile
    private var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    /** Active HTTP texture response size ceiling in bytes. */
    val maxResponseBytes: Int get() = _maxResponseBytes

    @Volatile
    private var _maxSourcePixels: Long = maxSourcePixels.coerceAtLeast(1L)

    /** Active JPEG 2000 source pixel ceiling. */
    val maxSourcePixels: Long get() = _maxSourcePixels

    @Volatile
    private var requestedMaxDimension: Int = maxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    @Volatile
    private var _hardwareMaxDimension: Int = MAX_SUPPORTED_DIMENSION

    @Volatile
    private var _maxDimension: Int = computeEffectiveMaxDimensionLocked()

    /** Currently active effective texture decode dimension ceiling (clamped to tier, hardware, and 1024px limits). */
    val maxDimension: Int get() = _maxDimension

    /** Active GPU hardware texture dimension ceiling (e.g. `GL_MAX_TEXTURE_SIZE`). */
    val hardwareMaxDimension: Int get() = _hardwareMaxDimension

    /**
     * Update the user/preset texture resolution cap safely across threads.
     *
     * Clamps the effective cap to `[MIN_PRELOAD_MIP_DIM, min(MAX_SUPPORTED_DIMENSION, hardwareMaxDimension)]`.
     * - When lowered, evicts in-memory `fullCache` and `mipCache` entries exceeding the new cap.
     * - When raised, clears `requestedTargets` for entries below the new cap so close surfaces
     *   re-decode from cached raw J2K bytes without extra HTTP fetches.
     */
    fun updateMaxDimension(dimension: Int) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            val clampedRequested = dimension.coerceIn(MIN_PRELOAD_MIP_DIM, MAX_SUPPORTED_DIMENSION)
            requestedMaxDimension = clampedRequested
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Apply the active GPU hardware texture size ceiling (such as `GL_MAX_TEXTURE_SIZE`).
     * Non-positive values are ignored. Effective [maxDimension] never exceeds `min(1024, hardwareMaxDimension)`.
     */
    fun updateHardwareMaxDimension(maxTextureSize: Int) {
        if (maxTextureSize <= 0) return
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _hardwareMaxDimension = maxTextureSize.coerceAtLeast(MIN_PRELOAD_MIP_DIM)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update memory-tier decode dimension, HTTP response size, and J2K source pixel ceilings
     * safely across threads after runtime device-tier reclassification.
     *
     * Evicts oversized in-memory `fullCache` and `mipCache` entries when the effective
     * [maxDimension] drops without clearing on-disk raw J2K caches.
     */
    fun updateTierLimits(tier: TextureMemoryTier) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _tierMaxDimension = tier.maxAllowedDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)
            _maxResponseBytes = tier.maxResponseBytes.coerceAtLeast(1)
            _maxSourcePixels = tier.maxSourcePixels.coerceAtLeast(1L)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update in-memory decoded texture, mip, and staged raw byte budgets safely across threads,
     * immediately evicting excess oldest LRU entries from `fullCache` and `mipCache` without
     * touching on-disk caches.
     */
    fun updateCacheLimits(
        maxDecodedCacheBytes: Long = this.maxDecodedCacheBytes,
        maxMipCacheBytes: Long = this.maxMipCacheBytes,
        maxStagedRawBytes: Long = this.maxStagedRawBytesLimit,
    ) {
        val evictedFull = ArrayList<UUID>()
        val evictedMip = ArrayList<UUID>()
        synchronized(decodedLock) {
            val nextDecodedCap = maxDecodedCacheBytes.coerceAtLeast(0L)
            val nextMipCap = maxMipCacheBytes.coerceAtLeast(0L)
            _maxDecodedCacheBytes = nextDecodedCap
            _maxMipCacheBytes = nextMipCap
            _maxStagedRawBytesLimit = maxStagedRawBytes.coerceAtLeast(0L)
            if (nextDecodedCap > 0L && fullDecodedBytes > nextDecodedCap) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > nextDecodedCap && it.hasNext()) {
                    val entry = it.next()
                    fullDecodedBytes -= entry.value
                    evictedFull += entry.key
                    it.remove()
                }
            }
            if (nextMipCap > 0L && mipDecodedBytes > nextMipCap) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > nextMipCap && it.hasNext()) {
                    val entry = it.next()
                    mipDecodedBytes -= entry.value
                    evictedMip += entry.key
                    it.remove()
                }
            }
        }
        for (victim in evictedFull) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess()) {
                val _ = fullCache.remove(victim, d)
            }
        }
        for (victim in evictedMip) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) {
                val _ = mipCache.remove(victim, m)
            }
        }
    }

    private fun computeEffectiveMaxDimensionLocked(): Int {
        val ceiling = minOf(MAX_SUPPORTED_DIMENSION, _tierMaxDimension, _hardwareMaxDimension)
        return requestedMaxDimension.coerceAtMost(ceiling).coerceAtLeast(1)
    }

    private fun reconcileCachesForCapChange(oldCap: Int, newCap: Int) {
        if (newCap == oldCap) return
        if (newCap < oldCap) {
            for ((id, deferred) in fullCache.entries.toList()) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (fullCache.remove(id, deferred)) {
                        untrackFullDecoded(id)
                        val _ = requestedTargets.remove(id)
                    }
                }
            }
            for ((id, deferred) in mipCache.entries.toList()) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (mipCache.remove(id, deferred)) {
                        untrackMipDecoded(id)
                    }
                }
            }
            for ((id, target) in requestedTargets.entries.toList()) {
                if (target > newCap) {
                    val _ = requestedTargets.remove(id, target)
                }
            }
        } else {
            for ((id, target) in requestedTargets.entries.toList()) {
                if (target < newCap) {
                    val _ = requestedTargets.remove(id, target)
                }
            }
        }
    }

    @Volatile
    private var _maxStagedRawBytesLimit: Long = maxStagedRawBytes.coerceAtLeast(0L)

    /** Active limit on in-flight staged raw J2K bytes held in memory. */
    val maxStagedRawBytesLimit: Long get() = _maxStagedRawBytesLimit

    @Volatile
    private var compressionProfile: TextureCompressionProfile = initialCompressionProfile

    @Volatile
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    /** Currently active GPU block-compression target profile. */
    val activeCompressionProfile: TextureCompressionProfile get() = compressionProfile

    /**
     * Configure hardware block compression for subsequent background texture decodes.
     * Called once at Filament [GpuTextures] startup after probing `Texture.isTextureFormatSupported`.
     */
    fun configureCompression(
        profile: TextureCompressionProfile,
        compressor: TextureBlockCompressor?,
    ) {
        compressionProfile = profile
        activeBlockCompressor = compressor
        val effectiveProfile = if (compressor != null) profile else TextureCompressionProfile.UNCOMPRESSED
        for ((id, deferred) in fullCache.entries.toList()) {
            val data = deferred.completedValueOrNull() ?: continue
            if (data.pixelFormat != effectiveProfile.formatFor(data.hasAlpha)) {
                if (fullCache.remove(id, deferred)) {
                    untrackFullDecoded(id)
                    val _ = requestedTargets.remove(id)
                }
            }
        }
        for ((id, deferred) in mipCache.entries.toList()) {
            val data = deferred.completedValueOrNull() ?: continue
            if (data.pixelFormat != effectiveProfile.formatFor(data.hasAlpha)) {
                if (mipCache.remove(id, deferred)) {
                    untrackMipDecoded(id)
                }
            }
        }
    }
    val httpConcurrencyLimit: Int =
        (maxConcurrent + maxPreloadConcurrent + maxAvatarConcurrent)
            .coerceAtLeast(maxHttpConcurrent)
            .coerceAtLeast(1)
    private val effectiveMaxResponseBytes: Int get() = _maxResponseBytes.coerceAtLeast(1)
    private val diskGate = Semaphore(DISK_CONCURRENCY)
    private val httpGate = Semaphore(httpConcurrencyLimit)
    private val preloadHttpGate = Semaphore(maxPreloadConcurrent.coerceAtLeast(1))
    private val worldDecodeGate = Semaphore(maxConcurrent.coerceAtLeast(1))
    private val avatarDecodeGate = Semaphore(maxAvatarConcurrent.coerceAtLeast(1))
    private val preloadDecodeGate = Semaphore(PRELOAD_DECODE_CONCURRENCY)
    private val stagedRawBytes = AtomicLong(0L)

    private val fullCache = ConcurrentHashMap<UUID, Deferred<Result<TextureData>>>()
    private val mipCache = ConcurrentHashMap<UUID, Deferred<Result<TextureData>>>()
    private val requestedTargets = ConcurrentHashMap<UUID, Int>()
    private val inFlightRaw = ConcurrentHashMap<UUID, Deferred<Result<ByteArray>>>()
    private val generation = AtomicLong(0L)

    /** Bounded LRU accounting for completed decoded pixels still awaiting GPU upload. */
    private val decodedLock = Any()
    private val fullDecodedLru = LinkedHashMap<UUID, Long>(32, 0.75f, true)
    private var fullDecodedBytes = 0L
    private val mipDecodedLru = LinkedHashMap<UUID, Long>(32, 0.75f, true)
    private var mipDecodedBytes = 0L

    /** Small bounded in-memory raw J2K ring for preview->full promotion when [diskCache] is null. */
    private val rawMemLock = Any()
    private val rawMemLru = object : LinkedHashMap<UUID, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ByteArray>?): Boolean = size > MAX_IN_MEMORY_RAW_PROMOTION
    }

    private val _preloadedMipCount = AtomicLong(0L)
    private val _upgradedToFullCount = AtomicLong(0L)

    /** Total number of predictive low-res preview mipmaps decoded since session start. */
    val preloadedMipCount: Long get() = _preloadedMipCount.get()

    /** Total number of textures promoted from a predictive preview mipmap to full resolution. */
    val upgradedToFullCount: Long get() = _upgradedToFullCount.get()

    /** Current JVM heap bytes held by completed full-res decoded textures awaiting GPU upload. */
    val decodedFullBytes: Long get() = synchronized(decodedLock) { fullDecodedBytes }

    /** Current JVM heap bytes held by completed preview mipmaps awaiting GPU upload. */
    val decodedMipBytes: Long get() = synchronized(decodedLock) { mipDecodedBytes }

    /** Full-resolution decoded texture, or null while downloading/decoding or failed. */
    fun peek(id: UUID): TextureData? {
        val value = fullCache[id]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { val _ = fullDecodedLru[id] }
        return value
    }

    /** Predictive low-resolution preview mipmap if decoded (and not yet released). */
    fun peekMip(id: UUID): TextureData? {
        val value = mipCache[id]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { val _ = mipDecodedLru[id] }
        return value
    }

    /** Returns full-resolution [TextureData] if ready, otherwise the predictive preview mipmap if ready. */
    fun peekBest(id: UUID): TextureData? = peek(id) ?: peekMip(id)

    /** True when either a full-resolution fetch or a predictive preview mip fetch is active or decoded. */
    fun hasAny(id: UUID): Boolean = fullCache.containsKey(id) || mipCache.containsKey(id)

    fun failure(id: UUID): Throwable? = fullCache[id]?.completedFailureOrNull() ?: mipCache[id]?.completedFailureOrNull()

    /**
     * Drop the decoded pixels of a finished full-resolution texture once uploaded to the GPU, so
     * they do not pile up on the heap. Failures are kept so bad textures are not re-requested.
     */
    fun release(id: UUID) {
        val d = fullCache[id]
        if (d != null && d.isCompletedSuccess()) {
            fullCache.remove(id, d)
            untrackFullDecoded(id)
        }
        releaseMip(id)
        synchronized(rawMemLock) { rawMemLru.remove(id) }
    }

    /** Drop decoded pixels of a completed predictive preview mipmap (e.g., after GPU upload). */
    fun releaseMip(id: UUID) {
        val m = mipCache[id]
        if (m != null && m.isCompletedSuccess()) {
            mipCache.remove(id, m)
            untrackMipDecoded(id)
        }
    }

    /**
     * Evict completed decoded pixel buffers under OS memory pressure. Raw J2K codestreams remain
     * in [diskCache], so any visible texture still needed can re-decode without hitting the network.
     */
    fun trimMemory() {
        val fullIds: List<UUID>
        val mipIds: List<UUID>
        synchronized(decodedLock) {
            fullIds = fullDecodedLru.keys.toList()
            mipIds = mipDecodedLru.keys.toList()
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
        }
        for (id in fullIds) {
            val d = fullCache[id]
            if (d != null && d.isCompletedSuccess()) fullCache.remove(id, d)
        }
        for (id in mipIds) {
            val m = mipCache[id]
            if (m != null && m.isCompletedSuccess()) mipCache.remove(id, m)
        }
        synchronized(rawMemLock) { rawMemLru.clear() }
    }

    /** Number of full-resolution texture jobs currently in flight. */
    val pending: Int get() = fullCache.values.count { !it.isCompleted }

    /** Number of predictive low-res mipmap preload jobs currently in flight. */
    val preloadPending: Int get() = mipCache.values.count { !it.isCompleted }

    /**
     * Start a full-resolution texture download/decode if not already started.
     * Reuses cached/in-flight raw J2K bytes if a predictive mip preload already downloaded them.
     * When [highPriority] is true (self/nearby avatars, BoM layers, worn attachments), decodes on
     * the dedicated [avatarDecodeGate] so avatars never stall behind distant scenery textures.
     * Returns false while no capability is known yet and nothing is cached.
     */
    fun request(id: UUID, highPriority: Boolean = false): Boolean = requestForDistance(id, targetMaxDimension = maxDimension, highPriority = highPriority)

    /**
     * Lumiya-inspired distance/screen-size targeted JPEG 2000 decode: decodes up to
     * [targetMaxDimension] (clamped to `[MIN_PRELOAD_MIP_DIM, maxDimension]`). If the camera
     * later approaches close enough that [targetMaxDimension] is at least 2x higher than the
     * currently queued/decoded target, upgrades seamlessly from the cached raw J2K codestream.
     */
    fun requestForDistance(
        id: UUID,
        targetMaxDimension: Int,
        highPriority: Boolean = false,
    ): Boolean {
        val safeMax = maxDimension.coerceAtLeast(1)
        val minTarget = minOf(MIN_PRELOAD_MIP_DIM, safeMax)
        val clampedTarget = targetMaxDimension.coerceIn(minTarget, safeMax)
        val prevTarget = requestedTargets[id]
        val existing = fullCache[id]
        if (existing != null) {
            if (existing.completedFailureOrNull() != null) return true
            val existingData = existing.completedValueOrNull()
            if (existingData != null && !existingData.isPreviewMip) {
                if (prevTarget == null || clampedTarget > prevTarget) {
                    requestedTargets[id] = clampedTarget
                }
                return true
            }
            if (prevTarget != null && prevTarget >= clampedTarget) {
                existing.start()
                return true
            }
            // Only replace an existing decode when significantly higher detail is needed (e.g. >= 2x).
            if (prevTarget != null && clampedTarget < prevTarget * 2 && clampedTarget < safeMax) {
                existing.start()
                return true
            }
            if (prevTarget != null && prevTarget == safeMax) {
                existing.start()
                return true
            }
        }
        val cacheKey = cacheKeyFor(id)
        val profile = compressionProfile
        val compressor = activeBlockCompressor
        val compCacheKey =
            if (profile.isEnabled && compressor != null) {
                compressedCacheKeyFor(id, clampedTarget, isPreview = false, profile = profile)
            } else {
                null
            }
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
            return false
        }

        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val existingMipJob = mipCache[id]
        val completedMipData = existingMipJob?.completedValueOrNull()
        val existingCompleted = existing?.completedValueOrNull() ?: completedMipData
        // Cancel any still-in-flight preview mip job superseded by this full-resolution request.
        if (existingMipJob != null && !existingMipJob.isCompleted && mipCache.remove(id, existingMipJob)) {
            existingMipJob.cancel()
        }
        val hadPreview = completedMipData != null || mipCache.containsKey(id)
        val decodeGate = if (highPriority) avatarDecodeGate else worldDecodeGate
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val cachedCompressed =
                    if (compCacheKey != null) {
                        readCompressedDiskCache(compCacheKey, clampedTarget, profile)
                    } else {
                        null
                    }
                var isPartialTarget = false
                var retainedForMemPromotion: ByteArray? = null
                val data = if (cachedCompressed != null) {
                    isPartialTarget = cachedCompressed.isPreviewMip
                    cachedCompressed
                } else {
                    var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                    var stagedBytes = 0L
                    if (diskCache != null && diskCache.enabled) {
                        val rawSize = rawBytes!!.size.toLong()
                        if (tryReserveStagedBytes(rawSize)) {
                            stagedBytes = rawSize
                        } else {
                            rawBytes = null
                        }
                    }
                    try {
                        decodeGate.withPermit {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            val bytesToDecode = rawBytes
                                ?: readDiskCachedRaw(cacheKey)
                                ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                            rawBytes = null
                            val effectiveMax = maxDimension.coerceAtLeast(1)
                            val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                            val discard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                            val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                            isPartialTarget = effectiveTarget < effectiveMax && discard > fullDiscard
                            val img = J2kDecoder.decode(
                                bytesToDecode,
                                discardLevels = discard,
                                maxSourcePixels = maxSourcePixels,
                            )
                            if (isPartialTarget && diskCache == null) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPartialTarget,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                existingCompressed = existingCompleted,
                                isSuperseded = { (requestedTargets[id] ?: 0) > clampedTarget },
                            )
                        }
                    } finally {
                        if (stagedBytes > 0L) {
                            stagedRawBytes.addAndGet(-stagedBytes)
                        }
                    }.also { built ->
                        if (compCacheKey != null && built.pixelFormat.isCompressed) {
                            writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                        }
                    }
                }
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                retainedForMemPromotion?.let { bytes ->
                    synchronized(rawMemLock) { rawMemLru[id] = bytes }
                }
                val removedMip = mipCache.remove(id)
                if (removedMip != null) untrackMipDecoded(id)
                if (hadPreview || removedMip != null) {
                    _upgradedToFullCount.incrementAndGet()
                }
                if (!isPartialTarget) {
                    synchronized(rawMemLock) { rawMemLru.remove(id) }
                }
                trackFullDecoded(id, TextureEviction.gpuBytes(data))
                data
            }
        }
        if (existing != null) {
            requestedTargets[id] = clampedTarget
            fullCache[id] = job
            if (!existing.isCompleted) {
                existing.cancel()
            }
            job.start()
            return true
        }
        val prior = fullCache.putIfAbsent(id, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return true
        }
        requestedTargets[id] = clampedTarget
        job.start()
        return true
    }

    /**
     * Progressive avatar texture request coalesced onto the dedicated high-priority avatar decode
     * lane. Avoids launching a redundant low-resolution preview decode alongside an immediate
     * full-resolution request for the same texture UUID.
     */
    fun requestAvatarProgressive(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
    ): Boolean = requestForDistance(id, targetMaxDimension = targetMaxDimension, highPriority = true)

    /**
     * Suspends until the texture for [id] is downloaded and decoded as uncompressed RGBA8
     * (or returns `null` if no capability is available or decoding fails). Intended for
     * lightweight 2D UI previews such as resident profile portraits and pick/classified snapshots.
     */
    suspend fun awaitTexture(id: UUID): TextureData? {
        peek(id)?.takeUnless { it.pixelFormat.isCompressed }?.let { return it }
        if (compressionProfile.isEnabled && activeBlockCompressor != null) {
            val cacheKey = cacheKeyFor(id)
            val cap = capability()
            if (cap == null && !hasLocalRaw(id, cacheKey)) return null
            val reqGen = generation.get()
            return runCatching {
                val rawBytes = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                withContext(Dispatchers.Default) {
                    val activeMax = maxDimension.coerceAtLeast(1)
                    val discard = J2kHeader.discardLevelsFor(rawBytes, activeMax)
                    val img = J2kDecoder.decode(
                        rawBytes,
                        discardLevels = discard,
                        maxSourcePixels = maxSourcePixels,
                    )
                    TextureOps.fromImage(
                        img = img,
                        isPreviewMip = false,
                        generateCpuMipChain = false,
                        targetMaxDimension = activeMax,
                    )
                }
            }.getOrNull()
        }
        if (!request(id)) return null
        return runCatching { fullCache[id]?.await()?.getOrNull() }.getOrNull()
    }

    /** Currently requested target max dimension for [id], or null if not yet requested. */
    fun requestedTargetDimension(id: UUID): Int? = requestedTargets[id]

    /**
     * Start (or join) a distance-targeted full-resolution async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Invokes immediately when already completed.
     * Returns `false` if no capability or local cached codestream is currently available.
     */
    fun observeFullAsync(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
        highPriority: Boolean = false,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        if (!requestForDistance(id, targetMaxDimension, highPriority)) return false
        val deferred = fullCache[id] ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Start (or join) a low-resolution preview mipmap async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Returns `false` if already present/queued or
     * when no capability/local cache is available.
     */
    fun observeMipAsync(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        requestMip(id, targetMaxDimension)
        val deferred = mipCache[id] ?: fullCache[id] ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Predictively preload a lower-resolution JPEG 2000 mipmap (bounded by [targetMaxDimension])
     * for an object approaching the player's viewport.
     *
     * Never duplicates an active full-resolution fetch or an already-queued preview mip, and runs
     * on its own preload concurrency gate so active viewport textures are never starved.
     *
     * Returns `true` if a new predictive mip preload was queued, or `false` if already present,
     * failed, or no capability is available.
     */
    fun requestMip(id: UUID, targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM): Boolean {
        if (fullCache.containsKey(id) || mipCache.containsKey(id)) return false
        val cacheKey = cacheKeyFor(id)
        val safeMax = maxDimension.coerceAtLeast(1)
        val minTarget = minOf(MIN_PRELOAD_MIP_DIM, safeMax)
        val clampedTarget = targetMaxDimension.coerceIn(minTarget, safeMax)
        val profile = compressionProfile
        val compressor = activeBlockCompressor
        val compCacheKey =
            if (profile.isEnabled && compressor != null) {
                compressedCacheKeyFor(id, clampedTarget, isPreview = true, profile = profile)
            } else {
                null
            }
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
            return false
        }

        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val cachedCompressed =
                    if (compCacheKey != null) {
                        readCompressedDiskCache(compCacheKey, clampedTarget, profile)
                    } else {
                        null
                    }
                var isPreview = false
                var retainedForMemPromotion: ByteArray? = null
                val data = if (cachedCompressed != null) {
                    isPreview = cachedCompressed.isPreviewMip
                    cachedCompressed
                } else {
                    var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                    var stagedBytes = 0L
                    if (diskCache != null && diskCache.enabled) {
                        val rawSize = rawBytes!!.size.toLong()
                        if (tryReserveStagedBytes(rawSize)) {
                            stagedBytes = rawSize
                        } else {
                            rawBytes = null
                        }
                    }
                    try {
                        preloadDecodeGate.withPermit {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            if (fullCache.containsKey(id)) {
                                throw CancellationException("Preview mip superseded by full-resolution request")
                            }
                            val bytesToDecode = rawBytes
                                ?: readDiskCachedRaw(cacheKey)
                                ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                            rawBytes = null
                            val effectiveMax = maxDimension.coerceAtLeast(1)
                            val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                            val mipDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                            val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                            isPreview = mipDiscard > fullDiscard
                            val img = J2kDecoder.decode(
                                bytesToDecode,
                                discardLevels = mipDiscard,
                                maxSourcePixels = maxSourcePixels,
                            )
                            if (isPreview && diskCache == null) {
                                retainedForMemPromotion = bytesToDecode
                            }
                            buildTextureData(
                                img = img,
                                isPreviewMip = isPreview,
                                targetMaxDimension = effectiveTarget,
                                profile = profile,
                                compressor = compressor,
                                isSuperseded = { fullCache.containsKey(id) },
                            )
                        }
                    } finally {
                        if (stagedBytes > 0L) {
                            stagedRawBytes.addAndGet(-stagedBytes)
                        }
                    }.also { built ->
                        if (compCacheKey != null && built.pixelFormat.isCompressed) {
                            writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                        }
                    }
                }
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val byteCount = TextureEviction.gpuBytes(data)
                if (isPreview) {
                    _preloadedMipCount.incrementAndGet()
                    retainedForMemPromotion?.let { bytes ->
                        synchronized(rawMemLock) { rawMemLru[id] = bytes }
                    }
                    trackMipDecoded(id, byteCount)
                } else {
                    // Source texture is already <= targetMaxDimension: promote directly to fullCache
                    // so entering the viewport never triggers a redundant second decode.
                    if (fullCache.putIfAbsent(id, kotlinx.coroutines.CompletableDeferred(Result.success(data))) == null) {
                        requestedTargets[id] = clampedTarget
                        trackFullDecoded(id, byteCount)
                    }
                    trackMipDecoded(id, byteCount)
                    _preloadedMipCount.incrementAndGet()
                }
                data
            }
        }
        val prior = mipCache.putIfAbsent(id, job)
        if (prior != null) {
            job.cancel()
            return false
        }
        job.start()
        return true
    }

    fun clear() {
        generation.incrementAndGet()
        val fullSnapshot = fullCache.values.toList()
        val mipSnapshot = mipCache.values.toList()
        val rawSnapshot = inFlightRaw.values.toList()
        fullCache.clear()
        mipCache.clear()
        requestedTargets.clear()
        inFlightRaw.clear()
        for (d in fullSnapshot) if (!d.isCompleted) d.cancel()
        for (d in mipSnapshot) if (!d.isCompleted) d.cancel()
        for (d in rawSnapshot) if (!d.isCompleted) d.cancel()
        synchronized(decodedLock) {
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
        }
        synchronized(rawMemLock) { rawMemLru.clear() }
    }

    private fun trackFullDecoded(id: UUID, byteCount: Long) {
        val evicted = ArrayList<UUID>()
        synchronized(decodedLock) {
            fullDecodedLru.remove(id)?.let { fullDecodedBytes -= it }
            fullDecodedLru[id] = byteCount
            fullDecodedBytes += byteCount
            if (maxDecodedCacheBytes > 0L && fullDecodedBytes > maxDecodedCacheBytes) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > maxDecodedCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == id) continue
                    fullDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        for (victim in evicted) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess()) fullCache.remove(victim, d)
        }
    }

    private fun trackMipDecoded(id: UUID, byteCount: Long) {
        val evicted = ArrayList<UUID>()
        synchronized(decodedLock) {
            mipDecodedLru.remove(id)?.let { mipDecodedBytes -= it }
            mipDecodedLru[id] = byteCount
            mipDecodedBytes += byteCount
            if (maxMipCacheBytes > 0L && mipDecodedBytes > maxMipCacheBytes) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > maxMipCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == id) continue
                    mipDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        for (victim in evicted) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) mipCache.remove(victim, m)
        }
    }

    private fun untrackFullDecoded(id: UUID) {
        synchronized(decodedLock) {
            fullDecodedLru.remove(id)?.let { fullDecodedBytes = (fullDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    private fun untrackMipDecoded(id: UUID) {
        synchronized(decodedLock) {
            mipDecodedLru.remove(id)?.let { mipDecodedBytes = (mipDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    private fun cacheKeyFor(id: UUID): String = "tex_$id"

    private fun compressedCacheKeyFor(
        id: UUID,
        targetMaxDimension: Int,
        isPreview: Boolean,
        profile: TextureCompressionProfile,
    ): String {
        val kind = if (isPreview) "texcm" else "texc"
        return "${kind}_${CompressedTextureCacheCodec.CACHE_VERSION_TAG}_${id}_${targetMaxDimension}_${profile.cacheKeySuffix}"
    }

    private fun buildTextureData(
        img: J2kImage,
        isPreviewMip: Boolean,
        targetMaxDimension: Int,
        profile: TextureCompressionProfile,
        compressor: TextureBlockCompressor?,
        existingCompressed: TextureData? = null,
        isSuperseded: () -> Boolean = { false },
    ): TextureData {
        if (profile.isEnabled && compressor != null && img.width > 0 && img.height > 0) {
            val topDown = TextureOps.toTopDownRgba(img)
            val targetFormat = profile.formatFor(topDown.hasAlpha)
            if (targetFormat.isCompressed) {
                if (existingCompressed != null &&
                    existingCompressed.pixelFormat == targetFormat &&
                    existingCompressed.width == img.width &&
                    existingCompressed.height == img.height &&
                    existingCompressed.hasAlpha == topDown.hasAlpha &&
                    existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
                    existingCompressed.levels.isNotEmpty()
                ) {
                    return TextureData(
                        width = img.width,
                        height = img.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = existingCompressed.levels,
                        isFullyTransparent = topDown.isFullyTransparent,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = targetMaxDimension,
                        pixelFormat = targetFormat,
                    )
                }
                if (isSuperseded()) {
                    throw CancellationException("Texture compression superseded by higher-resolution request")
                }
                val compressedLevels = compressor.compressMipChain(
                    rgbaTopDown = topDown.rgba,
                    width = img.width,
                    height = img.height,
                    format = targetFormat,
                )
                if (!compressedLevels.isNullOrEmpty()) {
                    return TextureData(
                        width = img.width,
                        height = img.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = compressedLevels,
                        isFullyTransparent = topDown.isFullyTransparent,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = targetMaxDimension,
                        pixelFormat = targetFormat,
                    )
                }
            }
        }
        return TextureOps.fromImage(
            img = img,
            isPreviewMip = isPreviewMip,
            generateCpuMipChain = generateCpuMipChain,
            targetMaxDimension = targetMaxDimension,
        )
    }

    private suspend fun readCompressedDiskCache(
        compCacheKey: String,
        targetMaxDimension: Int,
        profile: TextureCompressionProfile,
    ): TextureData? {
        val blob = readDiskCachedRaw(compCacheKey) ?: return null
        val decoded = CompressedTextureCacheCodec.decode(blob, targetMaxDimension) ?: return null
        if (decoded.pixelFormat != profile.formatFor(decoded.hasAlpha)) return null
        return decoded
    }

    private suspend fun writeCompressedDiskCache(
        compCacheKey: String,
        data: TextureData,
        expectedDirGeneration: Long? = null,
    ) {
        val blob = CompressedTextureCacheCodec.encode(data) ?: return
        writeDiskCachedRaw(compCacheKey, blob, expectedDirGeneration = expectedDirGeneration)
    }

    private fun hasLocalRaw(id: UUID, cacheKey: String): Boolean {
        if (diskCache?.contains(cacheKey) == true) return true
        if (inFlightRaw.containsKey(id)) return true
        return synchronized(rawMemLock) { rawMemLru.containsKey(id) }
    }

    private fun tryReserveStagedBytes(bytes: Long): Boolean {
        if (bytes <= 0L) return true
        while (true) {
            val current = stagedRawBytes.get()
            if (current + bytes > maxStagedRawBytesLimit) return false
            if (stagedRawBytes.compareAndSet(current, current + bytes)) return true
        }
    }

    private suspend fun readDiskCachedRaw(cacheKey: String): ByteArray? {
        val cache = diskCache ?: return null
        if (!cache.enabled) return null
        return withContext(Dispatchers.IO) {
            diskGate.withPermit {
                cache.get(cacheKey)
            }
        }
    }

    private suspend fun writeDiskCachedRaw(
        cacheKey: String,
        data: ByteArray,
        expectedDirGeneration: Long? = null,
    ) {
        val cache = diskCache ?: return
        if (!cache.enabled || data.isEmpty()) return
        withContext(Dispatchers.IO) {
            diskGate.withPermit {
                cache.put(cacheKey, data, expectedDirGeneration = expectedDirGeneration)
            }
        }
    }

    private suspend fun fetchFromHttpWithRetry(id: UUID, url: String, isPreload: Boolean): ByteArray {
        var lastError: Throwable? = null
        for (attempt in 0 until MAX_HTTP_ATTEMPTS) {
            try {
                val r = withContext(Dispatchers.IO) {
                    if (isPreload) {
                        preloadHttpGate.withPermit {
                            httpGate.withPermit {
                                http.get(url, HEADERS, TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes)
                            }
                        }
                    } else {
                        httpGate.withPermit {
                            http.get(url, HEADERS, TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes)
                        }
                    }
                }
                if (r.ok) return r.body
                val err = HttpStatusException(r.status, "Texture $id: HTTP ${r.status}")
                if (err.isPermanentClientError) throw err
                lastError = err
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.isPermanentClientError) throw e
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            if (attempt + 1 < MAX_HTTP_ATTEMPTS) {
                delay(HTTP_RETRY_DELAY_MS)
            }
        }
        throw lastError ?: IOException("Texture $id: HTTP download failed")
    }

    private suspend fun fetchRawBytes(
        id: UUID,
        cacheKey: String,
        capturedCap: String?,
        reqGen: Long,
        isPreload: Boolean = false,
    ): ByteArray {
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        synchronized(rawMemLock) { rawMemLru[id] }?.let { return it }
        readDiskCachedRaw(cacheKey)?.let { return it }

        val existing = inFlightRaw[id]
        if (existing != null) {
            existing.start()
            val bytes = existing.await().getOrThrow()
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            return bytes
        }

        val downloadJob = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val activeCap = capturedCap ?: capability()
                    ?: throw IOException("No capability for Texture $id")
                val expectedDirGen = diskCache?.dirGeneration()
                val url = capabilityAssetUrl(activeCap, "texture_id", id)
                val body = fetchFromHttpWithRetry(id, url, isPreload)
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                writeDiskCachedRaw(cacheKey, body, expectedDirGeneration = expectedDirGen)
                body
            }
        }
        val winner = inFlightRaw.putIfAbsent(id, downloadJob) ?: downloadJob
        if (winner === downloadJob) {
            downloadJob.invokeOnCompletion { inFlightRaw.remove(id, downloadJob) }
        } else {
            downloadJob.cancel()
        }
        winner.start()
        return winner.await().getOrThrow()
    }

    companion object {
        const val MIN_PRELOAD_MIP_DIM: Int = 32
        const val DEFAULT_PRELOAD_MIP_DIM: Int = 64
        const val AVATAR_PRELOAD_MIP_DIM: Int = 128
        const val DEFAULT_MAX_DIMENSION: Int = 512
        const val MAX_SUPPORTED_DIMENSION: Int = 1024
        const val DEFAULT_MAX_CONCURRENT: Int = 3
        const val DEFAULT_MAX_PRELOAD_CONCURRENT: Int = 2
        const val DEFAULT_MAX_AVATAR_CONCURRENT: Int = 3
        const val DEFAULT_MAX_DECODED_CACHE_BYTES: Long = 24L * 1024 * 1024
        const val MAX_TEXTURE_RESPONSE_BYTES: Int = 32 * 1024 * 1024
        const val DEFAULT_MAX_MIP_CACHE_BYTES: Long = 6L * 1024 * 1024
        private const val DISK_CONCURRENCY: Int = 4
        const val DEFAULT_HTTP_CONCURRENCY: Int = 8
        private const val PRELOAD_DECODE_CONCURRENCY: Int = 1
        const val DEFAULT_MAX_STAGED_RAW_BYTES: Long = 8L * 1024 * 1024
        private const val MAX_IN_MEMORY_RAW_PROMOTION: Int = 32
        private const val TIMEOUT_MS: Int = 15_000
        private const val MAX_HTTP_ATTEMPTS: Int = 2
        private const val HTTP_RETRY_DELAY_MS: Long = 100L
        private val HEADERS = mapOf("Accept" to "image/x-j2c")

        /** Construct a [TextureFetcher] configured with the limits of [tier]. */
        fun forMemoryTier(
            tier: TextureMemoryTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            diskCache: DiskByteCache? = null,
            maxDecodedCacheBytes: Long = tier.maxDecodedCacheBytes,
            maxMipCacheBytes: Long = tier.maxMipCacheBytes,
            generateCpuMipChain: Boolean = true,
            blockCompressor: TextureBlockCompressor? = null,
            initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
            maxDimension: Int = tier.maxDimension,
            maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
        ): TextureFetcher = TextureFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxDimension = maxDimension,
            maxConcurrent = tier.maxConcurrent,
            diskCache = diskCache,
            maxPreloadConcurrent = tier.maxPreloadConcurrent,
            maxDecodedCacheBytes = maxDecodedCacheBytes,
            maxMipCacheBytes = maxMipCacheBytes,
            maxAvatarConcurrent = tier.maxAvatarConcurrent,
            generateCpuMipChain = generateCpuMipChain,
            blockCompressor = blockCompressor,
            initialCompressionProfile = initialCompressionProfile,
            maxStagedRawBytes = maxStagedRawBytes,
            maxHttpConcurrent = tier.maxHttpConcurrent,
            maxResponseBytes = tier.maxResponseBytes,
            maxSourcePixels = tier.maxSourcePixels,
            tierMaxDimension = tier.maxAllowedDimension,
        )
    }
}

/** Reads just the image size from a codestream or JP2 file. */
object J2kHeader {
    /**
     * Lumiya-inspired screen-coverage & distance-based J2K decode dimension target.
     * Large distant objects or close objects decode full [maxDimension]; small distant scenery
     * steps down by wavelet power-of-two levels (especially when [discardBoost] > 0 under GPU load).
     */
    fun recommendedTargetDimension(
        distanceMeters: Float,
        boundingRadiusMeters: Float = 1.5f,
        maxDimension: Int = 512,
        discardBoost: Int = 0,
        isAvatarOrAttachment: Boolean = false,
    ): Int {
        val safeMax = maxDimension.coerceAtLeast(TextureFetcher.MIN_PRELOAD_MIP_DIM)
        val safeDist = if (distanceMeters.isFinite() && distanceMeters >= 0f) distanceMeters else 0f
        if (isAvatarOrAttachment && safeDist <= 28f) return safeMax
        val safeRadius = boundingRadiusMeters.coerceAtLeast(0.25f)
        // Apparent angular ratio: radius / distance. Close or huge objects get full resolution.
        val angular = safeRadius / max(safeDist, 1f)
        var shift = when {
            safeDist <= 14f || angular >= 0.30f -> 0
            safeDist <= 38f || angular >= 0.10f -> 1
            safeDist <= 85f || angular >= 0.04f -> 2
            else -> 3
        }
        if (safeDist > 16f && discardBoost > 0) {
            shift += discardBoost.coerceIn(0, 2)
        }
        return (safeMax shr shift).coerceIn(TextureFetcher.MIN_PRELOAD_MIP_DIM, safeMax)
    }

    /** How many resolution levels to drop so the larger side is at most [maxDimension]. */
    internal fun discardLevelsFor(b: ByteArray, maxDimension: Int): Int {
        val (w, h) = size(b) ?: return 0
        val target = max(1, maxDimension)
        var d = 0
        var m = max(w, h)
        while (m > target) {
            m = (m + 1) / 2
            d++
        }
        return d
    }

    fun size(b: ByteArray): Pair<Int, Int>? {
        fun u16(p: Int) = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
        fun u32(p: Int) = (u16(p) shl 16) or u16(p + 2)
        fun u32Long(p: Int) = u32(p).toLong() and 0xFFFFFFFFL
        var p = 0
        var end = b.size
        if (b.size > 4 && u16(0) != 0xFF4F) {
            // JP2: find the codestream box.
            var foundJp2c = false
            while (p + 8 <= b.size) {
                val remaining = (b.size - p).toLong()
                var len = u32Long(p)
                val type = u32(p + 4)
                var header = 8
                if (len == 1L) {
                    if (p + 16 > b.size) return null
                    len = (u32Long(p + 8) shl 32) or u32Long(p + 12)
                    header = 16
                } else if (len == 0L) {
                    len = remaining
                }
                if (len < header) return null
                if (type == 0x6A703263) {
                    end = p + minOf(len, remaining).toInt()
                    p += header
                    foundJp2c = true
                    break
                }
                if (len > remaining) return null
                p += len.toInt()
            }
            if (!foundJp2c) return null
        }
        if (p + 2 + 40 > end || u16(p) != 0xFF4F || u16(p + 2) != 0xFF51) return null
        val xsiz = u32Long(p + 8)
        val ysiz = u32Long(p + 12)
        val xo = u32Long(p + 16)
        val yo = u32Long(p + 20)
        val w = xsiz - xo
        val h = ysiz - yo
        return if (w in 1L..Int.MAX_VALUE.toLong() && h in 1L..Int.MAX_VALUE.toLong()) w.toInt() to h.toInt() else null
    }
}
