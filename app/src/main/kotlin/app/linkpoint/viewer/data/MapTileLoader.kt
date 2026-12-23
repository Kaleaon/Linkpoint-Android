package app.linkpoint.viewer.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/** Decoded map tile image paired with its estimated heap byte footprint for LRU accounting. */
data class DecodedMapTile(
    val bitmap: ImageBitmap,
    val byteSize: Long,
)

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
    private val maxMemoryEntries: Int = DEFAULT_MAX_MEMORY_ENTRIES,
    private val maxMemoryBytes: Long = DEFAULT_MEMORY_CACHE_BYTES,
    private val maxTileResponseBytes: Int = DEFAULT_MAX_TILE_RESPONSE_BYTES,
    private val requestTimeoutMs: Int = DEFAULT_REQUEST_TIMEOUT_MS,
    private val maxTileDimensionPx: Int = DEFAULT_MAX_TILE_DIMENSION_PX,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val bitmapDecoder: (ByteArray, Int) -> DecodedMapTile? = ::decodeAndroidMapTile,
) {
    init {
        require(maxMemoryEntries > 0) { "maxMemoryEntries must be positive: $maxMemoryEntries" }
        require(maxMemoryBytes > 0L) { "maxMemoryBytes must be positive: $maxMemoryBytes" }
        require(maxTileResponseBytes > 0) { "maxTileResponseBytes must be positive: $maxTileResponseBytes" }
        require(requestTimeoutMs > 0) { "requestTimeoutMs must be positive: $requestTimeoutMs" }
        require(maxTileDimensionPx > 0) { "maxTileDimensionPx must be positive: $maxTileDimensionPx" }
    }

    private val cacheLock = Any()
    private val memoryCache = LinkedHashMap<String, DecodedMapTile>(maxMemoryEntries + 1, 0.75f, true)
    private var memoryBytesUsed: Long = 0L
    private val cacheGeneration = AtomicLong(0L)

    /** Returns a cached [ImageBitmap] from memory without performing I/O, or `null` on miss. */
    fun peekMemory(url: String): ImageBitmap? = synchronized(cacheLock) {
        memoryCache[url]?.bitmap
    }

    /** Current number of decoded map tiles held in the in-memory LRU cache. */
    fun memoryEntryCount(): Int = synchronized(cacheLock) { memoryCache.size }

    /** Current estimated heap bytes held in the in-memory LRU cache. */
    fun memoryBytesUsed(): Long = synchronized(cacheLock) { memoryBytesUsed }

    /** Current memory cache generation, incremented atomically on every [clearMemoryCache]. */
    internal fun currentCacheGeneration(): Long = cacheGeneration.get()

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
        try {
            diskCacheProvider()?.clear()
        } finally {
            clearMemoryCache()
        }
    }

    /**
     * Fetch raw map tile bytes for [url], reading from the persistent [DiskByteCache] first and
     * falling back to [http] (`OkHttpViewerHttp`) with a bounded [maxTileResponseBytes] cap.
     *
     * Returns `null` on non-2xx responses (such as 404 water tiles), policy blocks, size-limit
     * violations, or network failures. Always rethrows [CancellationException].
     */
    suspend fun loadTileBytes(url: String): ByteArray? {
        if (url.isBlank()) return null
        val startGen = cacheGeneration.get()
        val diskKey = "$DISK_KEY_PREFIX$url"
        val diskCache = diskCacheProvider()
        val expectedDirGen = diskCache?.dirGeneration()

        if (diskCache != null) {
            val cached = withContext(ioDispatcher) { diskCache.get(diskKey) }
            if (cached != null && cached.isNotEmpty() && cached.size <= maxTileResponseBytes) {
                return cached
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
            return null
        }

        if (!response.ok || response.body.isEmpty() || response.body.size > maxTileResponseBytes) {
            return null
        }

        if (diskCache != null && cacheGeneration.get() == startGen) {
            withContext(ioDispatcher) {
                diskCache.put(diskKey, response.body, expectedDirGeneration = expectedDirGen)
            }
        }
        return response.body
    }

    /**
     * Load and decode a map tile [ImageBitmap] for [url], serving from the bounded in-memory LRU
     * cache on hit, or loading bytes (disk -> `OkHttpViewerHttp`) and decoding off the main thread
     * on miss.
     */
    suspend fun loadBitmap(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        peekMemory(url)?.let { return it }

        val startGen = cacheGeneration.get()
        val bytes = loadTileBytes(url) ?: return null
        val decoded = try {
            withContext(decodeDispatcher) {
                bitmapDecoder(bytes, maxTileDimensionPx)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            return null
        } ?: return null

        if (cacheGeneration.get() == startGen) {
            putMemory(url, decoded, expectedGeneration = startGen)
        }
        return decoded.bitmap
    }

    internal fun putMemory(url: String, tile: DecodedMapTile, expectedGeneration: Long) {
        val safeSize = tile.byteSize.coerceAtLeast(1L)
        if (safeSize > maxMemoryBytes) return
        synchronized(cacheLock) {
            if (cacheGeneration.get() != expectedGeneration) return
            val previous = memoryCache.put(url, tile)
            if (previous != null) {
                memoryBytesUsed = (memoryBytesUsed - previous.byteSize.coerceAtLeast(1L)).coerceAtLeast(0L)
            }
            memoryBytesUsed += safeSize
            val iterator = memoryCache.entries.iterator()
            while (iterator.hasNext() && (memoryCache.size > maxMemoryEntries || memoryBytesUsed > maxMemoryBytes)) {
                val eldest = iterator.next()
                iterator.remove()
                memoryBytesUsed = (memoryBytesUsed - eldest.value.byteSize.coerceAtLeast(1L)).coerceAtLeast(0L)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_MEMORY_ENTRIES: Int = 128
        const val DEFAULT_MEMORY_CACHE_BYTES: Long = 16L * 1024L * 1024L
        const val DEFAULT_MAX_TILE_RESPONSE_BYTES: Int = 2 * 1024 * 1024
        const val DEFAULT_REQUEST_TIMEOUT_MS: Int = 15_000
        const val DEFAULT_MAX_TILE_DIMENSION_PX: Int = 512
        private const val DISK_KEY_PREFIX: String = "map_tile:"

        internal fun computeInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
            if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
            var sampleSize = 1
            while ((width / sampleSize) > maxDimensionPx || (height / sampleSize) > maxDimensionPx) {
                sampleSize *= 2
            }
            return sampleSize
        }

        private fun decodeAndroidMapTile(bytes: ByteArray, maxDimensionPx: Int): DecodedMapTile? {
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            val byteSize = bitmap.allocationByteCount.toLong().coerceAtLeast(
                bitmap.width.toLong() * bitmap.height.toLong() * 4L,
            )
            return DecodedMapTile(bitmap = bitmap.asImageBitmap(), byteSize = byteSize)
        }
    }
}
