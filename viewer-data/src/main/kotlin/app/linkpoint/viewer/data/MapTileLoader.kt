package app.linkpoint.viewer.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** Decoded map tile image paired with its estimated heap byte footprint for LRU accounting. */
data class DecodedMapTile(
    val bitmap: Bitmap,
    val byteSize: Long,
)

/**
 * Typed outcome for a map tile request distinguishing live decoded bitmaps, expected HTTP 404
 * ocean/water tiles, and network/CDN/policy/decode failures.
 */
sealed interface MapTileLoadResult {
    data class Loaded(val bitmap: Bitmap) : MapTileLoadResult
    data object NotFound : MapTileLoadResult
    data object Unavailable : MapTileLoadResult
}

private sealed interface MapTileBytesResult {
    data class Bytes(val data: ByteArray) : MapTileBytesResult
    data object NotFound : MapTileBytesResult
    data object Unavailable : MapTileBytesResult
}

/**
 * Grid-aware world map and minimap tile loader backed by the session's [Http] client
 * (`OkHttpViewerHttp`), a bounded in-memory LRU cache, and an optional persistent [DiskByteCache]
 * managed by `AssetCacheManager`.
 *
 * Reuses the active session's [Http] transport directly (zero extra OkHttp clients) so map tile
 * requests automatically inherit the active `EndpointPolicy` (`PUBLIC_ONLY` with split-DNS HTTPS
 * proxy support on Second Life, or `ALLOW_LOCAL` on LocalGrid and LAN OpenSim grids), peer IP
 * verification, and redirect downgrade checks without conflicting with `ParcelMediaHttpGuard`.
 */
class MapTileLoader(
    private val http: Http,
    private val diskCacheProvider: () -> DiskByteCache? = { null },
    maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    maxMemoryBytes: Long = DEFAULT_MEMORY_CACHE_BYTES,
    private val maxTileResponseBytes: Int = DEFAULT_MAX_TILE_RESPONSE_BYTES,
    private val requestTimeoutMs: Int = DEFAULT_REQUEST_TIMEOUT_MS,
    maxTileDimensionPx: Int = DEFAULT_MAX_TILE_DIMENSION_PX,
    preferRgb565: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val bitmapDecoder: ((ByteArray, Int) -> DecodedMapTile?)? = null,
) {
    init {
        require(maxMemoryEntries > 0) { "maxMemoryEntries must be positive: $maxMemoryEntries" }
        require(maxMemoryBytes > 0L) { "maxMemoryBytes must be positive: $maxMemoryBytes" }
        require(maxTileResponseBytes > 0) { "maxTileResponseBytes must be positive: $maxTileResponseBytes" }
        require(requestTimeoutMs > 0) { "requestTimeoutMs must be positive: $requestTimeoutMs" }
        require(maxTileDimensionPx > 0) { "maxTileDimensionPx must be positive: $maxTileDimensionPx" }
    }

    private val cacheLock = Any()
    private var maxMemoryEntriesLimit: Int = maxMemoryEntries
    private var maxMemoryBytesLimit: Long = maxMemoryBytes
    private var maxTileDimensionPxLimit: Int = maxTileDimensionPx
    private var preferRgb565Decode: Boolean = preferRgb565
    private val memoryCache = LinkedHashMap<String, DecodedMapTile>(maxMemoryEntries + 1, 0.75f, true)
    private var memoryBytesUsed: Long = 0L
    private val cacheGeneration = AtomicLong(0L)

    /** Current maximum number of decoded map tiles retained in memory. */
    val maxMemoryEntries: Int
        get() = synchronized(cacheLock) { maxMemoryEntriesLimit }

    /** Current maximum estimated heap bytes retained in memory. */
    val maxMemoryBytes: Long
        get() = synchronized(cacheLock) { maxMemoryBytesLimit }

    /** Current maximum decoded tile width/height in pixels. */
    val maxTileDimensionPx: Int
        get() = synchronized(cacheLock) { maxTileDimensionPxLimit }

    /** Whether opaque map tiles prefer `Bitmap.Config.RGB_565` decoding (2 bytes/pixel). */
    val preferRgb565: Boolean
        get() = synchronized(cacheLock) { preferRgb565Decode }

    /**
     * Update in-memory cache limits and decode policy at runtime, immediately evicting
     * least-recently-used entries that exceed the updated entry or byte ceiling.
     */
    fun updateCacheLimits(
        maxMemoryEntries: Int? = null,
        maxMemoryBytes: Long? = null,
        maxTileDimensionPx: Int? = null,
        preferRgb565: Boolean? = null,
    ) {
        maxMemoryEntries?.let { require(it > 0) { "maxMemoryEntries must be positive: $it" } }
        maxMemoryBytes?.let { require(it > 0L) { "maxMemoryBytes must be positive: $it" } }
        maxTileDimensionPx?.let { require(it > 0) { "maxTileDimensionPx must be positive: $it" } }
        synchronized(cacheLock) {
            if (maxMemoryEntries != null) maxMemoryEntriesLimit = maxMemoryEntries
            if (maxMemoryBytes != null) maxMemoryBytesLimit = maxMemoryBytes
            if (maxTileDimensionPx != null) maxTileDimensionPxLimit = maxTileDimensionPx
            if (preferRgb565 != null) preferRgb565Decode = preferRgb565
            evictExcessLocked()
        }
    }

    /** Returns a cached [Bitmap] from memory without performing I/O, or `null` on miss. */
    fun peekMemory(url: String): Bitmap? = synchronized(cacheLock) {
        memoryCache[url]?.bitmap
    }

    /** Current number of decoded map tiles held in the in-memory LRU cache. */
    fun memoryEntryCount(): Int = synchronized(cacheLock) { memoryCache.size }

    /** Current estimated heap bytes held in the in-memory LRU cache. */
    fun memoryBytesUsed(): Long = synchronized(cacheLock) { memoryBytesUsed }

    /** Current memory cache generation, incremented atomically on every [clearMemoryCache]. */
    fun currentCacheGeneration(): Long = cacheGeneration.get()

    /**
     * Clear all decoded map tiles from memory and advance the generation counter so any in-flight
     * fetches started before a grid switch or cache clear cannot repopulate the cache.
     */
    fun clearMemoryCache() {
        synchronized(cacheLock) {
            val _ = cacheGeneration.incrementAndGet()
            memoryCache.clear()
            memoryBytesUsed = 0L
        }
    }

    /** Clear both the underlying disk cache (if configured) and the in-memory LRU cache. */
    fun clearAll() {
        clearMemoryCache()
        try {
            diskCacheProvider()?.clear()
        } finally {
            clearMemoryCache()
        }
    }

    private suspend fun loadTileBytesResult(url: String): MapTileBytesResult {
        if (url.isBlank()) return MapTileBytesResult.Unavailable
        val startGen = cacheGeneration.get()
        val diskKey = "$DISK_KEY_PREFIX$url"
        val diskCache = diskCacheProvider()
        val expectedDirGen = diskCache?.dirGeneration()

        if (diskCache != null) {
            val cached = withContext(ioDispatcher) { diskCache.get(diskKey) }
            if (cached != null && cached.isNotEmpty() && cached.size <= maxTileResponseBytes) {
                return MapTileBytesResult.Bytes(cached)
            }
        }

        val response = try {
            http.get(
                url = url,
                timeoutMs = requestTimeoutMs,
                maxResponseBytes = maxTileResponseBytes,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return MapTileBytesResult.Unavailable
        }

        if (response.status == HTTP_NOT_FOUND) {
            return MapTileBytesResult.NotFound
        }
        if (!response.ok || response.body.isEmpty() || response.body.size > maxTileResponseBytes) {
            return MapTileBytesResult.Unavailable
        }

        if (diskCache != null && cacheGeneration.get() == startGen) {
            withContext(ioDispatcher) {
                diskCache.put(diskKey, response.body, expectedDirGeneration = expectedDirGen)
            }
        }
        return MapTileBytesResult.Bytes(response.body)
    }

    /**
     * Fetch raw map tile bytes for [url], reading from the persistent [DiskByteCache] first and
     * falling back to [http] (`OkHttpViewerHttp`) with a bounded [maxTileResponseBytes] cap.
     *
     * Returns `null` on non-2xx responses (such as 404 water tiles), policy blocks, size-limit
     * violations, or network failures. Always rethrows [CancellationException].
     */
    suspend fun loadTileBytes(url: String): ByteArray? = (loadTileBytesResult(url) as? MapTileBytesResult.Bytes)?.data

    /**
     * Load and decode a map tile for [url], distinguishing [MapTileLoadResult.Loaded],
     * [MapTileLoadResult.NotFound] (HTTP 404 water tiles), and [MapTileLoadResult.Unavailable]
     * (network, timeout, non-404 HTTP, policy, or decode failure).
     */
    suspend fun loadTile(url: String): MapTileLoadResult {
        if (url.isBlank()) return MapTileLoadResult.Unavailable
        peekMemory(url)?.let { return MapTileLoadResult.Loaded(it) }

        val startGen = cacheGeneration.get()
        val bytes = when (val result = loadTileBytesResult(url)) {
            is MapTileBytesResult.Bytes -> result.data
            MapTileBytesResult.NotFound -> return MapTileLoadResult.NotFound
            MapTileBytesResult.Unavailable -> return MapTileLoadResult.Unavailable
        }
        val (decodeMaxDimensionPx, decodePreferRgb565) = synchronized(cacheLock) {
            maxTileDimensionPxLimit to preferRgb565Decode
        }
        val decoded = try {
            withContext(decodeDispatcher) {
                val customDecoder = bitmapDecoder
                if (customDecoder != null) {
                    customDecoder(bytes, decodeMaxDimensionPx)
                } else {
                    decodeAndroidMapTile(bytes, decodeMaxDimensionPx, decodePreferRgb565)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return MapTileLoadResult.Unavailable
        } ?: return MapTileLoadResult.Unavailable

        if (cacheGeneration.get() == startGen) {
            putMemory(url, decoded, expectedGeneration = startGen)
        }
        return MapTileLoadResult.Loaded(decoded.bitmap)
    }

    /**
     * Load and decode a map tile [Bitmap] for [url], serving from the bounded in-memory LRU
     * cache on hit, or loading bytes (disk -> `OkHttpViewerHttp`) and decoding off the main thread
     * on miss.
     */
    suspend fun loadBitmap(url: String): Bitmap? = (loadTile(url) as? MapTileLoadResult.Loaded)?.bitmap

    fun putMemory(url: String, tile: DecodedMapTile, expectedGeneration: Long) {
        val safeSize = tile.byteSize.coerceAtLeast(1L)
        synchronized(cacheLock) {
            if (safeSize > maxMemoryBytesLimit) return
            if (cacheGeneration.get() != expectedGeneration) return
            val previous = memoryCache.put(url, tile)
            if (previous != null) {
                memoryBytesUsed = (memoryBytesUsed - previous.byteSize.coerceAtLeast(1L)).coerceAtLeast(0L)
            }
            memoryBytesUsed += safeSize
            evictExcessLocked()
        }
    }

    private fun evictExcessLocked() {
        val iterator = memoryCache.entries.iterator()
        while (iterator.hasNext() && (memoryCache.size > maxMemoryEntriesLimit || memoryBytesUsed > maxMemoryBytesLimit)) {
            val eldest = iterator.next()
            iterator.remove()
            memoryBytesUsed = (memoryBytesUsed - eldest.value.byteSize.coerceAtLeast(1L)).coerceAtLeast(0L)
        }
    }

    companion object {
        const val DEFAULT_MAX_MEMORY_ENTRIES: Int = 128
        const val DEFAULT_MEMORY_CACHE_BYTES: Long = 16L * 1024L * 1024L
        const val DEFAULT_MAX_TILE_RESPONSE_BYTES: Int = 2 * 1024 * 1024
        const val DEFAULT_REQUEST_TIMEOUT_MS: Int = 15_000
        const val DEFAULT_MAX_TILE_DIMENSION_PX: Int = 512
        const val CONSTRAINED_MAX_TILE_DIMENSION_PX: Int = 256
        private const val DISK_KEY_PREFIX: String = "map_tile:"
        private const val HTTP_NOT_FOUND: Int = 404

        fun computeInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
            if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
            var sampleSize = 1
            while ((width / sampleSize) > maxDimensionPx || (height / sampleSize) > maxDimensionPx) {
                sampleSize *= 2
            }
            return sampleSize
        }

        fun decodeAndroidMapTile(
            bytes: ByteArray,
            maxDimensionPx: Int,
            preferRgb565: Boolean = false,
        ): DecodedMapTile? {
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            val fallbackBytes = bitmap.width.toLong() * bitmap.height.toLong() * bytesPerPixel(bitmap.config)
            val byteSize = bitmap.allocationByteCount.toLong().coerceAtLeast(fallbackBytes)
            return DecodedMapTile(bitmap = bitmap, byteSize = byteSize)
        }

        fun bytesPerPixel(config: Bitmap.Config?): Long = when (config) {
            Bitmap.Config.ALPHA_8 -> 1L
            Bitmap.Config.RGB_565 -> 2L
            Bitmap.Config.RGBA_F16 -> 8L
            else -> 4L
        }
    }
}
