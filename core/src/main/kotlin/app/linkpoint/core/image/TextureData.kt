package app.linkpoint.core.image

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import app.linkpoint.core.net.isCompletedSuccess
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A texture ready for the GPU: RGBA8 mip levels, level 0 first, each level's first row being the *bottom* of the image (v = 0). */
class TextureData(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val levels: List<ByteArray>,
    /** True when the image carries an alpha channel and every single pixel has alpha == 0 (e.g. full-body avatar alpha mask). */
    val isFullyTransparent: Boolean = false,
    /** True when this decoded texture is a lower-resolution predictive preview mipmap awaiting full-res upgrade. */
    val isPreviewMip: Boolean = false,
) {
    fun levelWidth(l: Int) = max(1, width shr l)
    fun levelHeight(l: Int) = max(1, height shr l)
}

object TextureOps {
    /** Expand a decoded image to RGBA, flip it so row 0 is the bottom, and build the full mip chain. */
    fun fromImage(img: J2kImage, isPreviewMip: Boolean = false): TextureData {
        val w = img.width; val h = img.height; val c = img.components
        val rgba = ByteArray(w * h * 4)
        var hasAlpha = false
        var hasOpaque = false
        for (y in 0 until h) {
            val srcRow = h - 1 - y // flip: SL texture space has v = 0 at the bottom
            for (x in 0 until w) {
                val s = (srcRow * w + x) * c
                val d = (y * w + x) * 4
                when (c) {
                    1 -> { val g = img.data[s]; rgba[d] = g; rgba[d + 1] = g; rgba[d + 2] = g; rgba[d + 3] = -1 }
                    2 -> { val g = img.data[s]; rgba[d] = g; rgba[d + 1] = g; rgba[d + 2] = g; rgba[d + 3] = img.data[s + 1] }
                    3 -> { rgba[d] = img.data[s]; rgba[d + 1] = img.data[s + 1]; rgba[d + 2] = img.data[s + 2]; rgba[d + 3] = -1 }
                    else -> { rgba[d] = img.data[s]; rgba[d + 1] = img.data[s + 1]; rgba[d + 2] = img.data[s + 2]; rgba[d + 3] = img.data[s + 3] }
                }
                if (c == 2 || c == 4) {
                    val a = rgba[d + 3]
                    if (a != (-1).toByte()) hasAlpha = true
                    if (a != 0.toByte()) hasOpaque = true
                }
            }
        }
        val fullyTransparent = (c == 2 || c == 4) && w > 0 && h > 0 && !hasOpaque
        return TextureData(w, h, hasAlpha, mipChain(rgba, w, h), fullyTransparent, isPreviewMip)
    }

    /** Box-filtered mip chain down to 1x1. */
    fun mipChain(base: ByteArray, w: Int, h: Int): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        out += base
        var cw = w; var ch = h; var cur = base
        while (cw > 1 || ch > 1) {
            val nw = max(1, cw / 2); val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * 4)
            for (y in 0 until nh) for (x in 0 until nw) {
                val x0 = minOf(2 * x, cw - 1); val x1 = minOf(2 * x + 1, cw - 1)
                val y0 = minOf(2 * y, ch - 1); val y1 = minOf(2 * y + 1, ch - 1)
                for (k in 0..3) {
                    val s = (cur[(y0 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y0 * cw + x1) * 4 + k].toInt() and 0xFF) +
                        (cur[(y1 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y1 * cw + x1) * 4 + k].toInt() and 0xFF)
                    next[(y * nw + x) * 4 + k] = ((s + 2) / 4).toByte()
                }
            }
            out += next; cur = next; cw = nw; ch = nh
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
    val maxDimension: Int = 512,
    maxConcurrent: Int = 2,
    private val diskCache: DiskByteCache? = null,
    maxPreloadConcurrent: Int = 2,
    private val maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_CACHE_BYTES,
    private val maxMipCacheBytes: Long = DEFAULT_MAX_MIP_CACHE_BYTES,
) {
    private val fullGate = Semaphore(maxConcurrent.coerceAtLeast(1))
    private val preloadGate = Semaphore(maxPreloadConcurrent.coerceAtLeast(1))
    private val httpGate = Semaphore((maxConcurrent + maxPreloadConcurrent).coerceAtLeast(2))

    private val fullCache = ConcurrentHashMap<UUID, Deferred<Result<TextureData>>>()
    private val mipCache = ConcurrentHashMap<UUID, Deferred<Result<TextureData>>>()
    private val inFlightRaw = ConcurrentHashMap<UUID, Deferred<Result<ByteArray>>>()

    /** Bounded LRU accounting for completed decoded pixels still awaiting GPU upload. */
    private val decodedLock = Any()
    private val fullDecodedLru = LinkedHashMap<UUID, Long>(32, 0.75f, true)
    private var fullDecodedBytes = 0L
    private val mipDecodedLru = LinkedHashMap<UUID, Long>(32, 0.75f, true)
    private var mipDecodedBytes = 0L

    /** Small bounded in-memory raw J2K ring for preview->full promotion when [diskCache] is null. */
    private val rawMemLock = Any()
    private val rawMemLru = object : LinkedHashMap<UUID, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ByteArray>?): Boolean =
            size > MAX_IN_MEMORY_RAW_PROMOTION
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
        synchronized(decodedLock) { fullDecodedLru[id] }
        return value
    }

    /** Predictive low-resolution preview mipmap if decoded (and not yet released). */
    fun peekMip(id: UUID): TextureData? {
        val value = mipCache[id]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { mipDecodedLru[id] }
        return value
    }

    /** Returns full-resolution [TextureData] if ready, otherwise the predictive preview mipmap if ready. */
    fun peekBest(id: UUID): TextureData? = peek(id) ?: peekMip(id)

    /** True when either a full-resolution fetch or a predictive preview mip fetch is active or decoded. */
    fun hasAny(id: UUID): Boolean = fullCache.containsKey(id) || mipCache.containsKey(id)

    fun failure(id: UUID): Throwable? =
        fullCache[id]?.completedFailureOrNull() ?: mipCache[id]?.completedFailureOrNull()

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
     * Returns false while no capability is known yet and nothing is cached.
     */
    fun request(id: UUID): Boolean {
        fullCache[id]?.let {
            it.start()
            return true
        }
        val cacheKey = cacheKeyFor(id)
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey)) return false

        val hadPreview = mipCache.containsKey(id)
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            fullGate.withPermit {
                runCatching {
                    val rawBytes = fetchRawBytes(id, cacheKey, cap)
                    val discard = J2kHeader.discardLevelsFor(rawBytes, maxDimension)
                    val img = J2kDecoder.decode(rawBytes, discardLevels = discard)
                    val data = TextureOps.fromImage(img, isPreviewMip = false)
                    val removedMip = mipCache.remove(id)
                    if (removedMip != null) untrackMipDecoded(id)
                    if (hadPreview || removedMip != null) {
                        _upgradedToFullCount.incrementAndGet()
                    }
                    synchronized(rawMemLock) { rawMemLru.remove(id) }
                    trackFullDecoded(id, TextureEviction.gpuBytes(data))
                    data
                }
            }
        }
        val prior = fullCache.putIfAbsent(id, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return true
        }
        job.start()
        return true
    }

    /**
     * Suspends until the texture for [id] is downloaded and decoded (or returns `null` if no
     * capability is available or decoding fails). Intended for lightweight 2D UI previews such
     * as resident profile portraits and pick/classified snapshots.
     */
    suspend fun awaitTexture(id: UUID): TextureData? {
        peek(id)?.let { return it }
        if (!request(id)) return null
        return runCatching { fullCache[id]?.await()?.getOrNull() }.getOrNull()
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
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey)) return false

        val clampedTarget = targetMaxDimension.coerceIn(MIN_PRELOAD_MIP_DIM, maxDimension)
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            preloadGate.withPermit {
                runCatching {
                    val rawBytes = fetchRawBytes(id, cacheKey, cap)
                    val mipDiscard = J2kHeader.discardLevelsFor(rawBytes, clampedTarget)
                    val fullDiscard = J2kHeader.discardLevelsFor(rawBytes, maxDimension)
                    val isPreview = mipDiscard > fullDiscard
                    val img = J2kDecoder.decode(rawBytes, discardLevels = mipDiscard)
                    val data = TextureOps.fromImage(img, isPreviewMip = isPreview)
                    val byteCount = TextureEviction.gpuBytes(data)
                    if (isPreview) {
                        _preloadedMipCount.incrementAndGet()
                        if (diskCache == null) {
                            synchronized(rawMemLock) { rawMemLru[id] = rawBytes }
                        }
                        trackMipDecoded(id, byteCount)
                    } else {
                        // Source texture is already <= targetMaxDimension: promote directly to fullCache
                        // so entering the viewport never triggers a redundant second decode.
                        if (fullCache.putIfAbsent(id, kotlinx.coroutines.CompletableDeferred(Result.success(data))) == null) {
                            trackFullDecoded(id, byteCount)
                        }
                        trackMipDecoded(id, byteCount)
                        _preloadedMipCount.incrementAndGet()
                    }
                    data
                }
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
        fullCache.clear()
        mipCache.clear()
        inFlightRaw.clear()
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

    private fun hasLocalRaw(id: UUID, cacheKey: String): Boolean {
        if (diskCache?.contains(cacheKey) == true) return true
        if (inFlightRaw.containsKey(id)) return true
        return synchronized(rawMemLock) { rawMemLru.containsKey(id) }
    }

    private suspend fun fetchRawBytes(id: UUID, cacheKey: String, capturedCap: String?): ByteArray {
        synchronized(rawMemLock) { rawMemLru[id] }?.let { return it }
        diskCache?.get(cacheKey)?.let { return it }

        val existing = inFlightRaw[id]
        if (existing != null) {
            existing.start()
            return existing.await().getOrThrow()
        }

        val downloadJob = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            httpGate.withPermit {
                runCatching {
                    diskCache?.get(cacheKey) ?: run {
                        val activeCap = capturedCap ?: capability()
                            ?: throw IOException("No capability for Texture $id")
                        val url = capabilityAssetUrl(activeCap, "texture_id", id)
                        val r = http.get(url, HEADERS, TIMEOUT_MS)
                        if (!r.ok) throw IOException("Texture $id: HTTP ${r.status}")
                        diskCache?.put(cacheKey, r.body)
                        r.body
                    }
                }
            }
        }
        val winner = inFlightRaw.putIfAbsent(id, downloadJob) ?: downloadJob
        if (winner !== downloadJob) {
            downloadJob.cancel()
        }
        winner.start()
        return try {
            winner.await().getOrThrow()
        } finally {
            inFlightRaw.remove(id, winner)
        }
    }

    companion object {
        const val MIN_PRELOAD_MIP_DIM: Int = 32
        const val DEFAULT_PRELOAD_MIP_DIM: Int = 64
        const val AVATAR_PRELOAD_MIP_DIM: Int = 128
        const val DEFAULT_MAX_DECODED_CACHE_BYTES: Long = 24L * 1024 * 1024
        const val DEFAULT_MAX_MIP_CACHE_BYTES: Long = 6L * 1024 * 1024
        private const val MAX_IN_MEMORY_RAW_PROMOTION: Int = 32
        private const val TIMEOUT_MS: Int = 60_000
        private val HEADERS = mapOf("Accept" to "image/x-j2c")
    }
}

/** Reads just the image size from a codestream or JP2 file. */
object J2kHeader {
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
        var p = 0
        if (b.size > 4 && u16(0) != 0xFF4F) {
            // JP2: find the codestream box.
            while (p + 8 <= b.size) {
                var len = u32(p).toLong() and 0xFFFFFFFFL
                val type = u32(p + 4)
                val header = if (len == 1L) 16 else 8
                if (len == 1L) len = ((u32(p + 8).toLong() and 0xFFFFFFFFL) shl 32) or (u32(p + 12).toLong() and 0xFFFFFFFFL)
                if (len == 0L) len = (b.size - p).toLong()
                if (len < header) return null
                if (type == 0x6A703263) { p += header; break }
                p += len.toInt()
            }
        }
        if (p + 2 + 40 > b.size || u16(p) != 0xFF4F || u16(p + 2) != 0xFF51) return null
        val xsiz = u32(p + 8); val ysiz = u32(p + 12); val xo = u32(p + 16); val yo = u32(p + 20)
        val w = xsiz - xo; val h = ysiz - yo
        return if (w > 0 && h > 0) w to h else null
    }
}
