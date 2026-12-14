package app.linkpoint.viewer.data

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.Cache
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import coil3.disk.DiskCache as CoilDiskCache
import coil3.memory.MemoryCache as CoilMemoryCache

/**
 * Owns Android-native persistent caches for:
 *  - **Streaming Media** (`<root>/streaming`): singleton Jetpack Media3 [SimpleCache] backed by
 *    [LeastRecentlyUsedCacheEvictor] + [StandaloneDatabaseProvider]. Caches finite audio/video
 *    streams and HLS segments up to the Streaming budget while letting infinite SHOUTcast/Icecast
 *    streams bypass unbounded writes cleanly.
 *  - **Additional Downloads HTTP + Coil** (`<root>/downloads_http` & `<root>/downloads_coil`):
 *    OkHttp HTTP response cache for stream playlists/downloads and Coil 3 disk cache for map
 *    tiles (`map.secondlife.com`) and web images.
 */
@OptIn(UnstableApi::class)
class StreamingCacheController(
    private val context: Context,
    initialRootDir: File,
    initialStreamingLimitBytes: Long,
    initialDownloadsLimitBytes: Long,
    initialStreamingEnabled: Boolean = true,
    initialDownloadsEnabled: Boolean = true,
    initialMemoryCacheBytes: Long = DEFAULT_MEMORY_CACHE_BYTES,
) {
    private val lock = Any()
    private val dbProvider by lazy { StandaloneDatabaseProvider(context.applicationContext) }

    private var rootDir: File = initialRootDir
    private var streamingLimitBytes: Long = initialStreamingLimitBytes.coerceAtLeast(0L)
    private var downloadsLimitBytes: Long = initialDownloadsLimitBytes.coerceAtLeast(0L)
    private var streamingEnabled: Boolean = initialStreamingEnabled
    private var downloadsEnabled: Boolean = initialDownloadsEnabled
    private val memoryCacheLimitBytes: Long = initialMemoryCacheBytes.coerceAtLeast(MIN_MEMORY_CACHE_BYTES)

    private var simpleCache: SimpleCache? = null
    private var simpleCacheLimit: Long = -1L
    private var simpleCacheDir: File? = null
    private var cachedStreamingFallbackBytes: Long? = null

    @Volatile
    internal var directorySizeScanner: (File) -> Long = ::directorySizeBytes

    private var okHttpCache: Cache? = null
    private var coilDiskCache: CoilDiskCache? = null
    private var coilInstalled: Boolean = false

    /** Direct OkHttp client for live audio/video transport (no double HTTP body caching on media chunks). */
    val directOkHttpClient: OkHttpClient = ParcelMediaHttpGuard.newMediaOkHttpClientBuilder().build()

    /** OkHttp client with optional persistent HTTP response cache for playlists, downloads, and map tiles. */
    @Volatile
    var cachingOkHttpClient: OkHttpClient = directOkHttpClient
        private set

    init {
        rebuildDownloadClientsLocked()
    }

    fun reconfigure(
        newRootDir: File,
        newStreamingLimitBytes: Long,
        newDownloadsLimitBytes: Long,
        newStreamingEnabled: Boolean,
        newDownloadsEnabled: Boolean,
    ) {
        synchronized(lock) {
            val rootChanged = rootDir.absolutePath != newRootDir.absolutePath
            val streamingChanged = rootChanged ||
                streamingLimitBytes != newStreamingLimitBytes ||
                streamingEnabled != newStreamingEnabled
            val downloadsChanged = rootChanged ||
                downloadsLimitBytes != newDownloadsLimitBytes ||
                downloadsEnabled != newDownloadsEnabled

            rootDir = newRootDir
            streamingLimitBytes = newStreamingLimitBytes.coerceAtLeast(0L)
            downloadsLimitBytes = newDownloadsLimitBytes.coerceAtLeast(0L)
            streamingEnabled = newStreamingEnabled
            downloadsEnabled = newDownloadsEnabled
            cachedStreamingFallbackBytes = null

            if (streamingChanged) {
                releaseSimpleCacheLocked(deleteDir = false)
            }
            if (downloadsChanged) {
                rebuildDownloadClientsLocked()
                if (coilInstalled) {
                    refreshCoilImageLoaderLocked()
                }
            }
        }
    }

    fun buildMediaDataSourceFactory(userAgent: String): DataSource.Factory {
        val upstream = OkHttpDataSource.Factory(directOkHttpClient)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))
        val cache = synchronized(lock) {
            if (!streamingEnabled || streamingLimitBytes <= 0L) null else ensureSimpleCacheLocked()
        } ?: return upstream

        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(2L * 1024L * 1024L),
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun installCoilImageLoader() {
        synchronized(lock) {
            coilInstalled = true
        }
        SingletonImageLoader.setSafe { appCtx ->
            synchronized(lock) {
                buildCoilImageLoaderLocked(appCtx)
            }
        }
    }

    /** Clear Coil's in-memory image cache (e.g. map tiles & web images) on grid switch or cache clear. */
    fun clearMemoryCache() {
        val _ = runCatching {
            SingletonImageLoader.get(context.applicationContext).memoryCache?.clear()
        }
    }

    internal fun buildImageLoaderForTesting(appCtx: Context): ImageLoader = synchronized(lock) {
        buildCoilImageLoaderLocked(appCtx)
    }

    private fun buildCoilImageLoaderLocked(appCtx: Context): ImageLoader {
        val disk = coilDiskCache
        val memBytes = memoryCacheLimitBytes
        return ImageLoader.Builder(appCtx)
            .memoryCache {
                CoilMemoryCache.Builder()
                    .maxSizeBytes(memBytes)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { cachingOkHttpClient }))
            }
            .apply {
                if (disk != null) {
                    diskCache { disk }
                }
            }
            .build()
    }

    @kotlin.OptIn(coil3.annotation.DelicateCoilApi::class)
    private fun refreshCoilImageLoaderLocked() {
        val appCtx = context.applicationContext
        val _ = runCatching {
            SingletonImageLoader.get(appCtx).memoryCache?.clear()
        }
        val nextLoader = buildCoilImageLoaderLocked(appCtx)
        val _ = runCatching {
            SingletonImageLoader.setUnsafe(nextLoader)
        }
    }

    fun streamingBytesUsed(): Long = synchronized(lock) {
        simpleCache?.cacheSpace ?: cachedStreamingFallbackBytes ?: directorySizeScanner(File(rootDir, STREAMING_DIR)).also {
            cachedStreamingFallbackBytes = it
        }
    }

    fun downloadsExtraBytesUsed(): Long = synchronized(lock) {
        val httpBytes = runCatching { okHttpCache?.size() ?: directorySizeScanner(File(rootDir, HTTP_CACHE_DIR)) }
            .getOrElse { directorySizeScanner(File(rootDir, HTTP_CACHE_DIR)) }
        val coilBytes = runCatching { coilDiskCache?.size ?: directorySizeScanner(File(rootDir, COIL_CACHE_DIR)) }
            .getOrElse { directorySizeScanner(File(rootDir, COIL_CACHE_DIR)) }
        httpBytes + coilBytes
    }

    fun clearStreamingCache() {
        synchronized(lock) {
            cachedStreamingFallbackBytes = null
            releaseSimpleCacheLocked(deleteDir = true)
            DiskByteCache.deleteDirectoryContents(File(rootDir, STREAMING_DIR))
        }
    }

    fun clearDownloadsExtraCache() {
        synchronized(lock) {
            val _ = runCatching { okHttpCache?.evictAll() }
            val _ = runCatching { coilDiskCache?.clear() }
            DiskByteCache.deleteDirectoryContents(File(rootDir, HTTP_CACHE_DIR))
            DiskByteCache.deleteDirectoryContents(File(rootDir, COIL_CACHE_DIR))
            rebuildDownloadClientsLocked()
            if (coilInstalled) {
                refreshCoilImageLoaderLocked()
            }
        }
    }

    fun release() {
        synchronized(lock) {
            releaseSimpleCacheLocked(deleteDir = false)
            val _ = runCatching { okHttpCache?.close() }
            okHttpCache = null
        }
    }

    private fun ensureSimpleCacheLocked(): SimpleCache? {
        cachedStreamingFallbackBytes = null
        val targetDir = File(rootDir, STREAMING_DIR).apply { mkdirs() }
        val existing = simpleCache
        if (existing != null && simpleCacheDir?.absolutePath == targetDir.absolutePath && simpleCacheLimit == streamingLimitBytes) {
            return existing
        }
        releaseSimpleCacheLocked(deleteDir = false)
        return runCatching {
            val evictor = LeastRecentlyUsedCacheEvictor(streamingLimitBytes.coerceAtLeast(MIN_SIMPLE_CACHE_BYTES))
            SimpleCache(targetDir, evictor, dbProvider).also { created ->
                simpleCache = created
                simpleCacheDir = targetDir
                simpleCacheLimit = streamingLimitBytes
            }
        }.onFailure { err ->
            Log.w(TAG, "SimpleCache unavailable for $targetDir: ${err.message}")
        }.getOrNull()
    }

    private fun releaseSimpleCacheLocked(deleteDir: Boolean) {
        val dir = simpleCacheDir ?: File(rootDir, STREAMING_DIR)
        simpleCache?.let { cache ->
            val _ = runCatching { cache.release() }
        }
        simpleCache = null
        simpleCacheDir = null
        simpleCacheLimit = -1L
        if (deleteDir) {
            DiskByteCache.deleteDirectoryContents(dir)
        }
    }

    private fun rebuildDownloadClientsLocked() {
        val _ = runCatching { okHttpCache?.close() }
        okHttpCache = null

        val httpBytes = if (downloadsEnabled) (downloadsLimitBytes / 3L).coerceAtLeast(0L) else 0L
        val coilBytes = if (downloadsEnabled) (downloadsLimitBytes / 3L).coerceAtLeast(0L) else 0L

        if (httpBytes >= MIN_DOWNLOAD_CACHE_BYTES) {
            val httpDir = File(rootDir, HTTP_CACHE_DIR).apply { mkdirs() }
            okHttpCache = runCatching { Cache(httpDir, httpBytes) }.getOrNull()
        }

        coilDiskCache = if (coilBytes >= MIN_DOWNLOAD_CACHE_BYTES) {
            val coilDir = File(rootDir, COIL_CACHE_DIR).apply { mkdirs() }
            runCatching {
                CoilDiskCache.Builder()
                    .directory(coilDir.toOkioPath())
                    .maxSizeBytes(coilBytes)
                    .build()
            }.getOrNull()
        } else {
            null
        }

        cachingOkHttpClient = directOkHttpClient.newBuilder()
            .cache(okHttpCache)
            .build()
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length().coerceAtLeast(0L)
        }
        return total
    }

    companion object {
        const val DEFAULT_MEMORY_CACHE_BYTES = 32L * 1024L * 1024L
        private const val MIN_MEMORY_CACHE_BYTES = 1L * 1024L * 1024L
        private const val TAG = "StreamingCacheCtrl"
        private const val STREAMING_DIR = "streaming"
        private const val HTTP_CACHE_DIR = "downloads_http"
        private const val COIL_CACHE_DIR = "downloads_coil"
        private const val MIN_SIMPLE_CACHE_BYTES = 1L * 1024L * 1024L
        private const val MIN_DOWNLOAD_CACHE_BYTES = 1L * 1024L * 1024L
    }
}
