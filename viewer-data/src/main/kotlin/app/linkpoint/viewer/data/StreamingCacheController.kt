package app.linkpoint.viewer.data

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.viewer.net.CoilImageHttpGuard
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.Path.Companion.toOkioPath
import okio.buffer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.withLock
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
    private val isMediaSessionActive: () -> Boolean = { false },
    private val isDiskPressureActive: () -> Boolean = { false },
    private val onExternalBytesWritten: (Long) -> Unit = {},
    initialImageHostPolicy: CoilImageHttpGuard.ImageHostPolicy = CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
) {
    private data class DownloadsReclaimSnapshot(
        val httpCache: Cache?,
        val coilCache: CoilDiskCache?,
        val httpDir: File,
        val coilDir: File,
        val httpWriteFence: OpenCacheWriteFence,
        val coilWriteFence: OpenCacheWriteFence,
    )

    private fun interface WriteFenceHandle {
        fun release()
    }

    /**
     * Non-blocking sweep fence built on [ReentrantReadWriteLock] + an [AtomicInteger] active-handle
     * counter. Active writers/readers call [enter] (briefly acquiring and releasing the shared read
     * lock on the calling thread so cross-thread coroutine or OkHttp body completion can never throw
     * [IllegalMonitorStateException]), while background open-cache age sweeps call [trySweep] with
     * non-blocking `writeLock().tryLock()` and skip the sweep whenever a writer is active.
     */
    private class OpenCacheWriteFence {
        private val rwLock = ReentrantReadWriteLock()
        private val activeHandles = AtomicInteger(0)

        fun enter(): WriteFenceHandle {
            rwLock.readLock().lock()
            try {
                val _ = activeHandles.incrementAndGet()
            } finally {
                rwLock.readLock().unlock()
            }
            val released = AtomicBoolean(false)
            return WriteFenceHandle {
                if (released.compareAndSet(false, true)) {
                    val _ = activeHandles.decrementAndGet()
                }
            }
        }

        fun trySweep(block: () -> PurgeResult): PurgeResult {
            if (!rwLock.writeLock().tryLock()) return PurgeResult()
            return try {
                if (activeHandles.get() > 0) return PurgeResult()
                block()
            } finally {
                rwLock.writeLock().unlock()
            }
        }
    }

    private class WriteFencedCoilDiskCache(
        private val delegate: CoilDiskCache,
        private val writeFence: OpenCacheWriteFence,
    ) : CoilDiskCache {
        override val size: Long
            get() = delegate.size

        override val maxSize: Long
            get() = delegate.maxSize

        override val directory: okio.Path
            get() = delegate.directory

        override val fileSystem: okio.FileSystem
            get() = delegate.fileSystem

        override fun openSnapshot(key: String): CoilDiskCache.Snapshot? {
            val handle = writeFence.enter()
            val snapshot = try {
                delegate.openSnapshot(key)
            } catch (t: Throwable) {
                handle.release()
                throw t
            }
            if (snapshot == null) {
                handle.release()
                return null
            }
            return FencedSnapshot(snapshot, handle)
        }

        override fun openEditor(key: String): CoilDiskCache.Editor? {
            val handle = writeFence.enter()
            val editor = try {
                delegate.openEditor(key)
            } catch (t: Throwable) {
                handle.release()
                throw t
            }
            if (editor == null) {
                handle.release()
                return null
            }
            return FencedEditor(editor, handle)
        }

        override fun remove(key: String): Boolean = delegate.remove(key)

        override fun clear() {
            delegate.clear()
        }

        override fun shutdown() {
            delegate.shutdown()
        }

        private inner class FencedSnapshot(
            private val delegate: CoilDiskCache.Snapshot,
            private val handle: WriteFenceHandle,
        ) : CoilDiskCache.Snapshot {
            override val metadata: okio.Path
                get() = delegate.metadata

            override val data: okio.Path
                get() = delegate.data

            override fun close() {
                try {
                    delegate.close()
                } finally {
                    handle.release()
                }
            }

            override fun closeAndOpenEditor(): CoilDiskCache.Editor? {
                val editorHandle = writeFence.enter()
                val editor = try {
                    delegate.closeAndOpenEditor()
                } catch (t: Throwable) {
                    editorHandle.release()
                    handle.release()
                    throw t
                }
                handle.release()
                if (editor == null) {
                    editorHandle.release()
                    return null
                }
                return FencedEditor(editor, editorHandle)
            }
        }

        private inner class FencedEditor(
            private val delegate: CoilDiskCache.Editor,
            private val handle: WriteFenceHandle,
        ) : CoilDiskCache.Editor {
            override val metadata: okio.Path
                get() = delegate.metadata

            override val data: okio.Path
                get() = delegate.data

            override fun commit() {
                try {
                    delegate.commit()
                } finally {
                    handle.release()
                }
            }

            override fun commitAndOpenSnapshot(): CoilDiskCache.Snapshot? {
                val snapshotHandle = writeFence.enter()
                val snapshot = try {
                    delegate.commitAndOpenSnapshot()
                } catch (t: Throwable) {
                    snapshotHandle.release()
                    handle.release()
                    throw t
                }
                handle.release()
                if (snapshot == null) {
                    snapshotHandle.release()
                    return null
                }
                return FencedSnapshot(snapshot, snapshotHandle)
            }

            override fun abort() {
                try {
                    delegate.abort()
                } finally {
                    handle.release()
                }
            }
        }
    }
    private data class DetachedSimpleCache(
        val cache: SimpleCache?,
        val dir: File,
        val canonicalPath: String,
    )

    private data class DetachedDownloads(
        val httpCache: Cache?,
        val coilDiskCache: CoilDiskCache?,
        val coilImageLoader: ImageLoader?,
    )

    private val lock = ReentrantLock()
    private val reclaimIdleCondition = lock.newCondition()
    private val streamingMaintenanceLock = ReentrantLock()
    private val downloadsMaintenanceLock = ReentrantLock()
    private val busyStreamingDirPaths = HashMap<String, Int>()
    private val trashDirSequence = AtomicLong(0L)
    private var rootGeneration: Long = 0L
    private var streamingResetDepth: Int = 0
    private var activeSimpleCacheReclaimers: Int = 0
    private var activeDownloadsReclaimers: Int = 0
    private val dbProvider by lazy { StandaloneDatabaseProvider(context.applicationContext) }

    private var rootDir: File = initialRootDir
    private var streamingLimitBytes: Long = initialStreamingLimitBytes.coerceAtLeast(0L)
    private var downloadsLimitBytes: Long = initialDownloadsLimitBytes.coerceAtLeast(0L)
    private var streamingEnabled: Boolean = initialStreamingEnabled
    private var downloadsEnabled: Boolean = initialDownloadsEnabled

    @Volatile
    private var memoryCacheLimitBytes: Long = initialMemoryCacheBytes.coerceAtLeast(MIN_MEMORY_CACHE_BYTES)

    private var simpleCache: SimpleCache? = null
    private var simpleCacheLimit: Long = -1L
    private var simpleCacheDir: File? = null
    private var cachedStreamingFallbackBytes: Long? = null

    @Volatile
    var directorySizeScanner: (File) -> Long = ::directorySizeBytes

    @Volatile
    internal var coilImageLoaderShutdownAction: (ImageLoader) -> Unit = { loader ->
        loader.shutdown()
    }

    @Volatile
    internal var simpleCacheDeleteAction: (File) -> Unit = { dir ->
        SimpleCache.delete(dir, dbProvider)
    }

    @Volatile
    internal var directoryRenameAction: (File, File) -> Boolean = { source, target ->
        source.renameTo(target)
    }

    @Volatile
    internal var directoryDeleteAction: (File) -> Unit = { dir ->
        DiskByteCache.deleteDirectoryContents(dir)
    }

    @Volatile
    var onBeforeSimpleCacheReleaseForTesting: (() -> Unit)? = null

    private var okHttpCache: Cache? = null
    private var coilDiskCache: CoilDiskCache? = null
    private var httpCacheWriteFence: OpenCacheWriteFence = OpenCacheWriteFence()
    private var coilCacheWriteFence: OpenCacheWriteFence = OpenCacheWriteFence()
    private var activeCoilImageLoader: ImageLoader? = null
    private var coilInstalled: Boolean = false
    private var downloadsTeardownInProgress: Boolean = false

    /** Direct OkHttp client for live parcel audio/video transport (no double HTTP body caching on media chunks). */
    val directOkHttpClient: OkHttpClient = ParcelMediaHttpGuard.newMediaOkHttpClientBuilder().build()

    /** OkHttp client with optional persistent HTTP response cache for parcel media playlists/downloads. */
    @Volatile
    var cachingOkHttpClient: OkHttpClient = directOkHttpClient
        private set

    private var imageHostPolicy: CoilImageHttpGuard.ImageHostPolicy = initialImageHostPolicy
    private val imageConnectionPool: ConnectionPool = ConnectionPool()
    private val imageDispatcher: Dispatcher = Dispatcher()

    /**
     * Dedicated HTTPS-first OkHttp client for Coil web images and map tiles.
     * Isolated from [ParcelMediaHttpGuard] with `ConnectionSpec.MODERN_TLS`, public-only DNS/IP
     * validation, no HTTPS-to-HTTP redirects, and an explicit narrow [CoilImageHttpGuard.ImageHostPolicy]
     * hook for local or OpenSim map tile hosts when required by the active grid.
     */
    @Volatile
    var imageOkHttpClient: OkHttpClient = buildImageOkHttpClient(initialImageHostPolicy)
        private set

    init {
        val _ = installDownloadClientsLocked()
    }

    private fun buildImageOkHttpClient(policy: CoilImageHttpGuard.ImageHostPolicy): OkHttpClient = CoilImageHttpGuard.newImageOkHttpClientBuilder(policy)
        .connectionPool(imageConnectionPool)
        .dispatcher(imageDispatcher)
        .build()

    /** Current narrow host policy applied to [imageOkHttpClient]. */
    fun currentImageHostPolicy(): CoilImageHttpGuard.ImageHostPolicy = lock.withLock { imageHostPolicy }

    /**
     * Updates the narrow [CoilImageHttpGuard.ImageHostPolicy] on [imageOkHttpClient] (e.g. when
     * switching to or from `LocalGrid` or an OpenSim grid with an HTTP map tile server) and
     * refreshes the active Coil [ImageLoader] if installed.
     */
    fun updateImageHostPolicy(policy: CoilImageHttpGuard.ImageHostPolicy) {
        val previousLoader = lock.withLock {
            if (imageHostPolicy == policy) return
            imageHostPolicy = policy
            imageOkHttpClient = buildImageOkHttpClient(policy)
            if (coilInstalled && !downloadsTeardownInProgress) {
                swapCoilImageLoaderLocked()
            } else {
                null
            }
        }
        val _ = runCatching { imageConnectionPool.evictAll() }
        shutdownCoilImageLoader(previousLoader)
    }

    /** Current Coil in-memory image cache ceiling in bytes. */
    fun memoryCacheLimitBytes(): Long = memoryCacheLimitBytes

    /** Update Coil's in-memory image cache ceiling in place and rebuild the active ImageLoader if installed. */
    fun updateCacheLimits(maxMemoryCacheBytes: Long) {
        val clamped = maxMemoryCacheBytes.coerceAtLeast(MIN_MEMORY_CACHE_BYTES)
        val previousLoader = lock.withLock {
            if (memoryCacheLimitBytes == clamped) return
            memoryCacheLimitBytes = clamped
            if (coilInstalled && !downloadsTeardownInProgress) {
                swapCoilImageLoaderLocked()
            } else {
                null
            }
        }
        shutdownCoilImageLoader(previousLoader)
    }

    /**
     * Marks a streaming cache reset as in progress, blocking new external reclaimers from starting
     * and waiting for any in-flight `SimpleCache` or downloads-cache reclaimer to release its open
     * cache references before teardown begins.
     */
    fun beginStreamingReset() {
        lock.withLock {
            streamingResetDepth++
            while (activeSimpleCacheReclaimers > 0 || activeDownloadsReclaimers > 0) {
                reclaimIdleCondition.awaitUninterruptibly()
            }
        }
    }

    /** Completes a streaming cache reset previously started with [beginStreamingReset]. */
    fun endStreamingReset() {
        lock.withLock {
            streamingResetDepth = (streamingResetDepth - 1).coerceAtLeast(0)
            if (streamingResetDepth == 0) {
                reclaimIdleCondition.signalAll()
            }
        }
    }

    /**
     * Returns true when [reconfigure] with these streaming parameters would release the active
     * Media3 [SimpleCache]. Uses the exact same comparison as [reconfigure].
     */
    fun willResetStreamingCache(
        newRootDir: File,
        newStreamingLimitBytes: Long,
        newStreamingEnabled: Boolean,
    ): Boolean = lock.withLock {
        willResetStreamingCacheLocked(
            newRootDir = newRootDir,
            newStreamingLimitBytes = newStreamingLimitBytes,
            newStreamingEnabled = newStreamingEnabled,
        )
    }

    private fun willResetStreamingCacheLocked(
        newRootDir: File,
        newStreamingLimitBytes: Long,
        newStreamingEnabled: Boolean,
    ): Boolean {
        val rootChanged = rootDir.absolutePath != newRootDir.absolutePath
        return rootChanged ||
            streamingLimitBytes != newStreamingLimitBytes.coerceAtLeast(0L) ||
            streamingEnabled != newStreamingEnabled
    }

    fun reconfigure(
        newRootDir: File,
        newStreamingLimitBytes: Long,
        newDownloadsLimitBytes: Long,
        newStreamingEnabled: Boolean,
        newDownloadsEnabled: Boolean,
    ) {
        streamingMaintenanceLock.withLock {
            downloadsMaintenanceLock.withLock {
                val clampedStreaming = newStreamingLimitBytes.coerceAtLeast(0L)
                val clampedDownloads = newDownloadsLimitBytes.coerceAtLeast(0L)
                var invokeBeforeSimpleRelease = false
                var detachedSimple: DetachedSimpleCache? = null
                var detachedDownloads: DetachedDownloads? = null
                var needReinstallDownloads = false

                lock.withLock {
                    val rootChanged = rootDir.absolutePath != newRootDir.absolutePath
                    val streamingChanged = willResetStreamingCacheLocked(
                        newRootDir = newRootDir,
                        newStreamingLimitBytes = clampedStreaming,
                        newStreamingEnabled = newStreamingEnabled,
                    )
                    val downloadsChanged = rootChanged ||
                        downloadsLimitBytes != clampedDownloads ||
                        downloadsEnabled != newDownloadsEnabled

                    rootDir = newRootDir
                    rootGeneration++
                    streamingLimitBytes = clampedStreaming
                    downloadsLimitBytes = clampedDownloads
                    streamingEnabled = newStreamingEnabled
                    downloadsEnabled = newDownloadsEnabled
                    cachedStreamingFallbackBytes = null

                    if (streamingChanged) {
                        while (activeSimpleCacheReclaimers > 0) {
                            reclaimIdleCondition.awaitUninterruptibly()
                        }
                        invokeBeforeSimpleRelease = true
                        val activeCache = simpleCache
                        val activeDir = simpleCacheDir
                        simpleCache = null
                        simpleCacheDir = null
                        simpleCacheLimit = -1L
                        if (activeCache != null && activeDir != null) {
                            val activePath = canonicalPath(activeDir)
                            markStreamingDirBusyLocked(activePath)
                            detachedSimple = DetachedSimpleCache(
                                cache = activeCache,
                                dir = activeDir,
                                canonicalPath = activePath,
                            )
                        }
                    }
                    if (downloadsChanged) {
                        while (activeDownloadsReclaimers > 0) {
                            reclaimIdleCondition.awaitUninterruptibly()
                        }
                        if (!rootChanged && (okHttpCache != null || coilDiskCache != null)) {
                            detachedDownloads = detachDownloadClientsLocked()
                            needReinstallDownloads = true
                        } else {
                            val replaced = installDownloadClientsLocked()
                            val previousLoader = if (coilInstalled) swapCoilImageLoaderLocked() else null
                            detachedDownloads = DetachedDownloads(
                                httpCache = replaced.httpCache,
                                coilDiskCache = replaced.coilDiskCache,
                                coilImageLoader = previousLoader,
                            )
                        }
                    }
                }

                if (invokeBeforeSimpleRelease) {
                    onBeforeSimpleCacheReleaseForTesting?.invoke()
                }
                val toReleaseSimple = detachedSimple
                if (toReleaseSimple != null) {
                    try {
                        toReleaseSimple.cache?.let { cache ->
                            val _ = runCatching { cache.release() }
                        }
                    } finally {
                        lock.withLock {
                            unmarkStreamingDirBusyLocked(toReleaseSimple.canonicalPath)
                        }
                    }
                }

                val toTeardownDownloads = detachedDownloads
                if (toTeardownDownloads != null) {
                    toTeardownDownloads.httpCache?.let { cache ->
                        val _ = runCatching { cache.close() }
                    }
                    shutdownCoilImageLoader(toTeardownDownloads.coilImageLoader)
                    toTeardownDownloads.coilDiskCache?.let { cache ->
                        val _ = runCatching { cache.shutdown() }
                    }
                    if (needReinstallDownloads) {
                        val superseded = lock.withLock {
                            while (activeDownloadsReclaimers > 0) {
                                reclaimIdleCondition.awaitUninterruptibly()
                            }
                            val replaced = installDownloadClientsLocked()
                            val previousLoader = if (coilInstalled) swapCoilImageLoaderLocked() else null
                            DetachedDownloads(
                                httpCache = replaced.httpCache,
                                coilDiskCache = replaced.coilDiskCache,
                                coilImageLoader = previousLoader,
                            )
                        }
                        superseded.httpCache?.let { cache ->
                            val _ = runCatching { cache.close() }
                        }
                        if (superseded.coilImageLoader !== toTeardownDownloads.coilImageLoader) {
                            shutdownCoilImageLoader(superseded.coilImageLoader)
                        }
                        superseded.coilDiskCache?.let { cache ->
                            val _ = runCatching { cache.shutdown() }
                        }
                    }
                }
            }
        }
    }

    fun buildMediaDataSourceFactory(
        userAgent: String,
        transferListener: androidx.media3.datasource.TransferListener? = null,
    ): DataSource.Factory {
        val upstream = OkHttpDataSource.Factory(directOkHttpClient)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(mapOf("Icy-MetaData" to "1"))
            .apply {
                if (transferListener != null) {
                    setTransferListener(transferListener)
                }
            }
        val cache = ensureSimpleCache() ?: return upstream

        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheWriteDataSinkFactory(
                createWriteGatedDataSinkFactory(
                    CacheDataSink.Factory()
                        .setCache(cache)
                        .setFragmentSize(2L * 1024L * 1024L),
                ),
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    internal fun createWriteGatedDataSinkFactory(delegateFactory: DataSink.Factory): DataSink.Factory = DataSink.Factory {
        PressureGatedDataSink(
            delegateFactory = delegateFactory,
            isDiskPressureActive = isDiskPressureActive,
            onBytesWritten = onExternalBytesWritten,
        )
    }

    fun installCoilImageLoader() {
        lock.withLock {
            coilInstalled = true
        }
        purgeLegacyCoilDiskCache()
        SingletonImageLoader.setSafe { appCtx ->
            lock.withLock {
                buildCoilImageLoaderLocked(appCtx).also { created ->
                    activeCoilImageLoader = created
                }
            }
        }
    }

    /** Clear Coil's in-memory image cache (e.g. map tiles & web images) on grid switch or cache clear. */
    fun clearMemoryCache() {
        val _ = runCatching {
            SingletonImageLoader.get(context.applicationContext).memoryCache?.clear()
        }
    }

    /**
     * Releases evictable in-memory image caches and idle OkHttp connections under memory pressure
     * without closing persistent disk caches or interrupting active transfers.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val _ = tier
        clearMemoryCache()
        evictConnectionPoolsOffMainThread(directOkHttpClient.connectionPool, imageConnectionPool)
    }

    private fun evictConnectionPoolsOffMainThread(vararg pools: ConnectionPool) {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        val currentLooper = runCatching { Looper.myLooper() }.getOrNull()
        if (mainLooper != null && currentLooper === mainLooper) {
            val _ = trimPoolEvictionScope.launch(Dispatchers.IO) {
                for (pool in pools) {
                    val _ = runCatching { pool.evictAll() }
                }
            }
        } else {
            for (pool in pools) {
                val _ = runCatching { pool.evictAll() }
            }
        }
    }

    fun buildImageLoaderForTesting(appCtx: Context): ImageLoader = lock.withLock {
        buildCoilImageLoaderLocked(appCtx)
    }

    fun currentRootDir(): File = lock.withLock { rootDir }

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
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = {
                            Call.Factory { request -> imageOkHttpClient.newCall(request) }
                        },
                    ),
                )
            }
            .apply {
                if (disk != null) {
                    diskCache { disk }
                } else {
                    diskCache(null)
                }
            }
            .build()
    }

    @kotlin.OptIn(coil3.annotation.DelicateCoilApi::class)
    private fun swapCoilImageLoaderLocked(): ImageLoader? {
        val appCtx = runCatching { context.applicationContext }.getOrNull() ?: context
        val previousLoader = activeCoilImageLoader
        val nextLoader = runCatching { buildCoilImageLoaderLocked(appCtx) }.getOrNull() ?: return null
        activeCoilImageLoader = nextLoader
        val _ = runCatching {
            SingletonImageLoader.setUnsafe(nextLoader)
        }
        return if (previousLoader != null && previousLoader !== nextLoader) {
            previousLoader
        } else {
            null
        }
    }

    private fun shutdownCoilImageLoader(loader: ImageLoader?) {
        if (loader == null) return
        val _ = runCatching { loader.memoryCache?.clear() }
        val _ = runCatching { coilImageLoaderShutdownAction(loader) }
    }

    fun httpCacheLimitBytes(): Long = lock.withLock {
        if (!downloadsEnabled) return 0L
        val share = (downloadsLimitBytes / 4L).coerceAtLeast(0L)
        if (share >= AssetCacheManager.MIN_DOWNLOAD_CACHE_BYTES) share else 0L
    }

    fun coilCacheLimitBytes(): Long = lock.withLock {
        if (!downloadsEnabled) return 0L
        val share = (downloadsLimitBytes / 4L).coerceAtLeast(0L)
        if (share >= AssetCacheManager.MIN_DOWNLOAD_CACHE_BYTES) share else 0L
    }

    fun streamingBytesUsed(): Long {
        val (fastResult, scanDir, expectedGeneration) = lock.withLock {
            val fast = simpleCache?.cacheSpace ?: cachedStreamingFallbackBytes
            Triple(fast, File(rootDir, STREAMING_DIR), rootGeneration)
        }
        if (fastResult != null) return fastResult
        val scanned = directorySizeScanner(scanDir)
        lock.withLock {
            if (rootGeneration == expectedGeneration && simpleCache == null && cachedStreamingFallbackBytes == null) {
                cachedStreamingFallbackBytes = scanned
            }
        }
        return scanned
    }

    fun downloadsExtraBytesUsed(): Long {
        val snapshot = lock.withLock {
            DownloadsReclaimSnapshot(
                httpCache = okHttpCache,
                coilCache = coilDiskCache,
                httpDir = File(rootDir, HTTP_CACHE_DIR),
                coilDir = File(rootDir, COIL_CACHE_DIR),
                httpWriteFence = httpCacheWriteFence,
                coilWriteFence = coilCacheWriteFence,
            )
        }
        val httpBytes = snapshot.httpCache?.let { cache ->
            runCatching { cache.size() }.getOrNull()
        } ?: directorySizeScanner(snapshot.httpDir)
        val coilBytes = snapshot.coilCache?.let { cache ->
            runCatching { cache.size }.getOrNull()
        } ?: directorySizeScanner(snapshot.coilDir)
        return httpBytes + coilBytes
    }

    /**
     * Reclaim up to [bytesToFree] bytes from active OkHttp HTTP response cache and Coil disk cache
     * (evicting oldest entries first) without holding [AssetCacheManager] locks.
     */
    fun reclaimDownloadsExtraBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val snapshot = lock.withLock {
            if (streamingResetDepth > 0) return PurgeResult()
            activeDownloadsReclaimers++
            DownloadsReclaimSnapshot(
                httpCache = okHttpCache,
                coilCache = coilDiskCache,
                httpDir = File(rootDir, HTTP_CACHE_DIR),
                coilDir = File(rootDir, COIL_CACHE_DIR),
                httpWriteFence = httpCacheWriteFence,
                coilWriteFence = coilCacheWriteFence,
            )
        }
        return try {
            var remaining = bytesToFree
            var total = PurgeResult()

            if (remaining > 0L) {
                val httpRes = if (snapshot.httpCache != null) {
                    evictOldestFromOkHttpCache(snapshot.httpCache, remaining)
                } else {
                    deleteOldestFilesInDirectory(snapshot.httpDir, remaining)
                }
                total += httpRes
                remaining = (remaining - httpRes.bytesFreed).coerceAtLeast(0L)
            }

            if (remaining > 0L) {
                val coilRes = if (snapshot.coilCache != null) {
                    evictFromCoilDiskCache(snapshot.coilCache, snapshot.coilDir)
                } else {
                    deleteOldestFilesInDirectory(snapshot.coilDir, remaining)
                }
                total += coilRes
            }
            total
        } finally {
            lock.withLock {
                activeDownloadsReclaimers = (activeDownloadsReclaimers - 1).coerceAtLeast(0)
                if (activeDownloadsReclaimers == 0) {
                    reclaimIdleCondition.signalAll()
                }
            }
        }
    }

    /**
     * Purge stale entries older than [cutoffEpochMs] from OkHttp HTTP response cache and Coil disk
     * cache without holding [lock] across disk I/O. When a cache instance is closed, deletes
     * individual files older than [cutoffEpochMs]; when open, clears the cache via its public API
     * only if every non-journal data file is older than [cutoffEpochMs].
     */
    fun purgeDownloadsExtraOlderThan(cutoffEpochMs: Long): PurgeResult {
        if (cutoffEpochMs <= 0L) return PurgeResult()
        val snapshot = lock.withLock {
            if (streamingResetDepth > 0) return PurgeResult()
            activeDownloadsReclaimers++
            DownloadsReclaimSnapshot(
                httpCache = okHttpCache,
                coilCache = coilDiskCache,
                httpDir = File(rootDir, HTTP_CACHE_DIR),
                coilDir = File(rootDir, COIL_CACHE_DIR),
                httpWriteFence = httpCacheWriteFence,
                coilWriteFence = coilCacheWriteFence,
            )
        }
        return try {
            val httpRes = if (snapshot.httpCache != null) {
                purgeOpenOkHttpCacheIfAllOlderThan(
                    cache = snapshot.httpCache,
                    httpDir = snapshot.httpDir,
                    cutoffEpochMs = cutoffEpochMs,
                    writeFence = snapshot.httpWriteFence,
                )
            } else {
                deleteFilesOlderThanInDirectory(snapshot.httpDir, cutoffEpochMs)
            }
            val coilRes = if (snapshot.coilCache != null) {
                purgeOpenCoilDiskCacheIfAllOlderThan(
                    cache = snapshot.coilCache,
                    coilDir = snapshot.coilDir,
                    cutoffEpochMs = cutoffEpochMs,
                    writeFence = snapshot.coilWriteFence,
                )
            } else {
                deleteFilesOlderThanInDirectory(snapshot.coilDir, cutoffEpochMs)
            }
            httpRes + coilRes
        } finally {
            lock.withLock {
                activeDownloadsReclaimers = (activeDownloadsReclaimers - 1).coerceAtLeast(0)
                if (activeDownloadsReclaimers == 0) {
                    reclaimIdleCondition.signalAll()
                }
            }
        }
    }

    /**
     * Reclaim up to [bytesToFree] bytes from the streaming cache without disrupting active parcel
     * audio streams. Uses key-level removal when [SimpleCache] is active, and trims oldest files in
     * `streaming/` when [SimpleCache] is inactive and no media session is active.
     */
    fun reclaimStreamingBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val (activeCache, streamingDir) = lock.withLock {
            if (streamingResetDepth > 0) return PurgeResult()
            val cache = simpleCache
            if (cache != null) {
                activeSimpleCacheReclaimers++
            }
            cache to File(rootDir, STREAMING_DIR)
        }
        if (activeCache != null) {
            return try {
                evictOldestFromSimpleCache(activeCache, bytesToFree)
            } finally {
                lock.withLock {
                    activeSimpleCacheReclaimers = (activeSimpleCacheReclaimers - 1).coerceAtLeast(0)
                    if (activeSimpleCacheReclaimers == 0) {
                        reclaimIdleCondition.signalAll()
                    }
                }
            }
        }
        if (isMediaSessionActive()) {
            return PurgeResult()
        }
        val result = deleteOldestFilesInDirectory(
            dir = streamingDir,
            bytesToFree = bytesToFree,
            exclude = ::isMedia3MetadataFile,
        )
        if (result.filesRemoved > 0) {
            lock.withLock {
                cachedStreamingFallbackBytes = null
            }
        }
        return result
    }

    /**
     * Purge stale streaming cache entries older than [cutoffEpochMs]. When [SimpleCache] is open,
     * removes keys whose newest [androidx.media3.datasource.cache.CacheSpan.lastTouchTimestamp] is
     * strictly less than [cutoffEpochMs]; when closed and no media session is active, deletes files
     * in `streaming/` older than [cutoffEpochMs] and clears the cached fallback byte count.
     */
    fun purgeStreamingOlderThan(cutoffEpochMs: Long): PurgeResult {
        if (cutoffEpochMs <= 0L) return PurgeResult()
        val (activeCache, streamingDir) = lock.withLock {
            if (streamingResetDepth > 0) return PurgeResult()
            val cache = simpleCache
            if (cache != null) {
                activeSimpleCacheReclaimers++
            }
            cache to File(rootDir, STREAMING_DIR)
        }
        if (activeCache != null) {
            return try {
                purgeOlderFromSimpleCache(activeCache, cutoffEpochMs)
            } finally {
                lock.withLock {
                    activeSimpleCacheReclaimers = (activeSimpleCacheReclaimers - 1).coerceAtLeast(0)
                    if (activeSimpleCacheReclaimers == 0) {
                        reclaimIdleCondition.signalAll()
                    }
                }
            }
        }
        if (isMediaSessionActive()) {
            return PurgeResult()
        }
        val result = deleteFilesOlderThanInDirectory(
            dir = streamingDir,
            cutoffEpochMs = cutoffEpochMs,
            exclude = ::isMedia3MetadataFile,
        )
        if (result.filesRemoved > 0) {
            lock.withLock {
                cachedStreamingFallbackBytes = null
            }
        }
        return result
    }

    fun clearStreamingCache() {
        streamingMaintenanceLock.withLock {
            val detached = lock.withLock {
                while (activeSimpleCacheReclaimers > 0) {
                    reclaimIdleCondition.awaitUninterruptibly()
                }
                rootGeneration++
                cachedStreamingFallbackBytes = null
                val cache = simpleCache
                val dir = simpleCacheDir ?: File(rootDir, STREAMING_DIR)
                simpleCache = null
                simpleCacheDir = null
                simpleCacheLimit = -1L
                val dirPath = canonicalPath(dir)
                markStreamingDirBusyLocked(dirPath)
                DetachedSimpleCache(cache = cache, dir = dir, canonicalPath = dirPath)
            }

            var releasedBusyEarly = false
            try {
                onBeforeSimpleCacheReleaseForTesting?.invoke()
                detached.cache?.let { cache ->
                    val _ = runCatching { cache.release() }
                }

                if (detached.dir.exists()) {
                    val trashDir = stageDirectoryToTrash(detached.dir, STREAMING_TRASH_PREFIX)
                    if (trashDir != null) {
                        val _ = detached.dir.mkdirs()
                        lock.withLock {
                            unmarkStreamingDirBusyLocked(detached.canonicalPath)
                            releasedBusyEarly = true
                        }
                        deleteSimpleCacheAndDirectory(trashDir, removeRootDir = true)
                    } else {
                        deleteSimpleCacheAndDirectory(detached.dir, removeRootDir = false)
                    }
                }

                sweepOrphanTrashDirectories(
                    parentDir = detached.dir.parentFile,
                    trashPrefix = STREAMING_TRASH_PREFIX,
                    runSimpleCacheDelete = true,
                )
            } finally {
                if (!releasedBusyEarly) {
                    lock.withLock {
                        unmarkStreamingDirBusyLocked(detached.canonicalPath)
                        if (canonicalPath(File(rootDir, STREAMING_DIR)) == detached.canonicalPath) {
                            rootGeneration++
                            cachedStreamingFallbackBytes = null
                        }
                    }
                }
            }
        }
    }

    /**
     * Drop Media3 SQLite metadata tables and delete files for a streaming cache directory [dir]
     * (for example an inactive grid's `streaming/` directory before tree deletion). If [dir]
     * matches the currently open [SimpleCache] directory, releases the active cache first so
     * Media3 does not reject deletion of an open cache instance.
     */
    fun deleteStreamingDirectory(dir: File) {
        streamingMaintenanceLock.withLock {
            val targetPath = canonicalPath(dir)
            var matchedActiveCache = false
            val detachedCache = lock.withLock {
                val activeCachePath = simpleCacheDir?.let(::canonicalPath)
                val currentStreamingPath = canonicalPath(File(rootDir, STREAMING_DIR))
                val matchesActive = activeCachePath != null && activeCachePath == targetPath
                val matchesCurrent = currentStreamingPath == targetPath
                val cache = if (matchesActive) {
                    while (activeSimpleCacheReclaimers > 0) {
                        reclaimIdleCondition.awaitUninterruptibly()
                    }
                    matchedActiveCache = true
                    val active = simpleCache
                    simpleCache = null
                    simpleCacheDir = null
                    simpleCacheLimit = -1L
                    active
                } else {
                    null
                }
                if (matchesCurrent) {
                    rootGeneration++
                    cachedStreamingFallbackBytes = null
                }
                markStreamingDirBusyLocked(targetPath)
                cache
            }

            try {
                if (matchedActiveCache) {
                    onBeforeSimpleCacheReleaseForTesting?.invoke()
                    detachedCache?.let { cache ->
                        val _ = runCatching { cache.release() }
                    }
                }
                if (dir.exists()) {
                    deleteSimpleCacheAndDirectory(dir, removeRootDir = false)
                }
                if (dir.name == STREAMING_DIR) {
                    sweepOrphanTrashDirectories(
                        parentDir = dir.parentFile,
                        trashPrefix = STREAMING_TRASH_PREFIX,
                        runSimpleCacheDelete = true,
                    )
                }
            } finally {
                lock.withLock {
                    unmarkStreamingDirBusyLocked(targetPath)
                    if (canonicalPath(File(rootDir, STREAMING_DIR)) == targetPath) {
                        rootGeneration++
                        cachedStreamingFallbackBytes = null
                    }
                }
            }
        }
    }

    fun clearDownloadsExtraCache() {
        downloadsMaintenanceLock.withLock {
            val (detached, httpDir, coilDir) = lock.withLock {
                while (activeDownloadsReclaimers > 0) {
                    reclaimIdleCondition.awaitUninterruptibly()
                }
                Triple(
                    detachDownloadClientsLocked(),
                    File(rootDir, HTTP_CACHE_DIR),
                    File(rootDir, COIL_CACHE_DIR),
                )
            }

            detached.httpCache?.let { cache ->
                val _ = runCatching { cache.close() }
            }
            shutdownCoilImageLoader(detached.coilImageLoader)
            detached.coilDiskCache?.let { cache ->
                val _ = runCatching { cache.shutdown() }
            }

            val httpTrashDir = if (httpDir.exists()) {
                stageDirectoryToTrash(httpDir, HTTP_TRASH_PREFIX).also { staged ->
                    if (staged != null) {
                        val _ = httpDir.mkdirs()
                    } else {
                        directoryDeleteAction(httpDir)
                    }
                }
            } else {
                null
            }
            val coilTrashDir = if (coilDir.exists()) {
                stageDirectoryToTrash(coilDir, COIL_TRASH_PREFIX).also { staged ->
                    if (staged != null) {
                        val _ = coilDir.mkdirs()
                    } else {
                        directoryDeleteAction(coilDir)
                    }
                }
            } else {
                null
            }

            val superseded = lock.withLock {
                while (activeDownloadsReclaimers > 0) {
                    reclaimIdleCondition.awaitUninterruptibly()
                }
                val replaced = installDownloadClientsLocked()
                val previousLoader = if (coilInstalled) swapCoilImageLoaderLocked() else null
                DetachedDownloads(
                    httpCache = replaced.httpCache,
                    coilDiskCache = replaced.coilDiskCache,
                    coilImageLoader = previousLoader,
                )
            }

            superseded.httpCache?.let { cache ->
                val _ = runCatching { cache.close() }
            }
            if (superseded.coilImageLoader !== detached.coilImageLoader) {
                shutdownCoilImageLoader(superseded.coilImageLoader)
            }
            superseded.coilDiskCache?.let { cache ->
                val _ = runCatching { cache.shutdown() }
            }

            if (httpTrashDir != null) {
                deleteDirectoryAndRoot(httpTrashDir)
            }
            if (coilTrashDir != null) {
                deleteDirectoryAndRoot(coilTrashDir)
            }
            sweepOrphanTrashDirectories(
                parentDir = httpDir.parentFile,
                trashPrefix = HTTP_TRASH_PREFIX,
                runSimpleCacheDelete = false,
            )
            sweepOrphanTrashDirectories(
                parentDir = coilDir.parentFile,
                trashPrefix = COIL_TRASH_PREFIX,
                runSimpleCacheDelete = false,
            )
            purgeLegacyCoilDiskCache()
        }
    }

    fun release() {
        streamingMaintenanceLock.withLock {
            val detachedSimple = lock.withLock {
                while (activeSimpleCacheReclaimers > 0) {
                    reclaimIdleCondition.awaitUninterruptibly()
                }
                val cache = simpleCache
                val dir = simpleCacheDir
                simpleCache = null
                simpleCacheDir = null
                simpleCacheLimit = -1L
                if (cache != null && dir != null) {
                    val dirPath = canonicalPath(dir)
                    markStreamingDirBusyLocked(dirPath)
                    DetachedSimpleCache(cache = cache, dir = dir, canonicalPath = dirPath)
                } else {
                    null
                }
            }
            onBeforeSimpleCacheReleaseForTesting?.invoke()
            if (detachedSimple != null) {
                try {
                    detachedSimple.cache?.let { cache ->
                        val _ = runCatching { cache.release() }
                    }
                } finally {
                    lock.withLock {
                        unmarkStreamingDirBusyLocked(detachedSimple.canonicalPath)
                    }
                }
            }
        }

        downloadsMaintenanceLock.withLock {
            val detachedDownloads = lock.withLock {
                while (activeDownloadsReclaimers > 0) {
                    reclaimIdleCondition.awaitUninterruptibly()
                }
                detachDownloadClientsLocked()
            }
            detachedDownloads.httpCache?.let { cache ->
                val _ = runCatching { cache.close() }
            }
            shutdownCoilImageLoader(detachedDownloads.coilImageLoader)
            detachedDownloads.coilDiskCache?.let { cache ->
                val _ = runCatching { cache.shutdown() }
            }
        }

        val _ = runCatching { directOkHttpClient.connectionPool.evictAll() }
        val _ = runCatching { directOkHttpClient.dispatcher.executorService.shutdown() }
        val _ = runCatching { imageConnectionPool.evictAll() }
        val _ = runCatching { imageDispatcher.executorService.shutdown() }
    }

    private fun purgeLegacyCoilDiskCache() {
        val _ = runCatching {
            val appCtx = runCatching { context.applicationContext }.getOrNull() ?: context
            val cacheDir = appCtx.cacheDir ?: return@runCatching
            val legacyDir = File(cacheDir, LEGACY_COIL_CACHE_DIR)
            if (legacyDir.exists()) {
                val _ = legacyDir.deleteRecursively()
            }
        }
    }

    private fun ensureSimpleCache(): SimpleCache? {
        while (true) {
            var detachedToRelease: DetachedSimpleCache? = null
            val result = lock.withLock {
                if (!streamingEnabled || streamingLimitBytes <= 0L) return null
                cachedStreamingFallbackBytes = null
                val targetDir = File(rootDir, STREAMING_DIR)
                val targetPath = canonicalPath(targetDir)
                if (busyStreamingDirPaths.containsKey(targetPath)) return null
                val existing = simpleCache
                if (existing != null && simpleCacheDir?.absolutePath == targetDir.absolutePath && simpleCacheLimit == streamingLimitBytes) {
                    return existing
                }
                if (existing != null) {
                    while (activeSimpleCacheReclaimers > 0) {
                        reclaimIdleCondition.awaitUninterruptibly()
                    }
                    val existingDir = simpleCacheDir ?: targetDir
                    val existingPath = canonicalPath(existingDir)
                    simpleCache = null
                    simpleCacheDir = null
                    simpleCacheLimit = -1L
                    markStreamingDirBusyLocked(existingPath)
                    detachedToRelease = DetachedSimpleCache(
                        cache = existing,
                        dir = existingDir,
                        canonicalPath = existingPath,
                    )
                    null
                } else {
                    val _ = targetDir.mkdirs()
                    runCatching {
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
            }
            val toRelease = detachedToRelease ?: return result
            try {
                onBeforeSimpleCacheReleaseForTesting?.invoke()
                toRelease.cache?.let { cache ->
                    val _ = runCatching { cache.release() }
                }
            } finally {
                lock.withLock {
                    unmarkStreamingDirBusyLocked(toRelease.canonicalPath)
                }
            }
        }
    }

    private fun detachDownloadClientsLocked(): DetachedDownloads {
        downloadsTeardownInProgress = true
        val previousHttpCache = okHttpCache
        okHttpCache = null
        val previousCoilDiskCache = coilDiskCache
        coilDiskCache = null
        httpCacheWriteFence = OpenCacheWriteFence()
        coilCacheWriteFence = OpenCacheWriteFence()
        cachingOkHttpClient = directOkHttpClient
        val previousLoader = if (coilInstalled) {
            val priorLoader = activeCoilImageLoader
            val swappedOut = swapCoilImageLoaderLocked()
            if (swappedOut != null) {
                swappedOut
            } else if (activeCoilImageLoader === priorLoader) {
                activeCoilImageLoader = null
                priorLoader
            } else {
                null
            }
        } else {
            val priorLoader = activeCoilImageLoader
            activeCoilImageLoader = null
            priorLoader
        }
        return DetachedDownloads(
            httpCache = previousHttpCache,
            coilDiskCache = previousCoilDiskCache,
            coilImageLoader = previousLoader,
        )
    }

    private fun installDownloadClientsLocked(): DetachedDownloads {
        val previousHttpCache = okHttpCache
        okHttpCache = null
        val previousCoilDiskCache = coilDiskCache
        val nextHttpWriteFence = OpenCacheWriteFence()
        val nextCoilWriteFence = OpenCacheWriteFence()
        httpCacheWriteFence = nextHttpWriteFence
        coilCacheWriteFence = nextCoilWriteFence

        val httpBytes = if (downloadsEnabled) (downloadsLimitBytes / 4L).coerceAtLeast(0L) else 0L
        val coilBytes = if (downloadsEnabled) (downloadsLimitBytes / 4L).coerceAtLeast(0L) else 0L

        if (httpBytes >= AssetCacheManager.MIN_DOWNLOAD_CACHE_BYTES) {
            val httpDir = File(rootDir, HTTP_CACHE_DIR).apply { val _ = mkdirs() }
            okHttpCache = runCatching { Cache(httpDir, httpBytes) }.getOrNull()
        }

        coilDiskCache = if (coilBytes >= AssetCacheManager.MIN_DOWNLOAD_CACHE_BYTES) {
            val coilDir = File(rootDir, COIL_CACHE_DIR).apply { val _ = mkdirs() }
            runCatching {
                val rawDiskCache = CoilDiskCache.Builder()
                    .directory(coilDir.toOkioPath())
                    .maxSizeBytes(coilBytes)
                    .build()
                WriteFencedCoilDiskCache(rawDiskCache, nextCoilWriteFence)
            }.getOrNull()
        } else {
            null
        }

        val activeHttpCache = okHttpCache
        val clientBuilder = directOkHttpClient.newBuilder()
            .cache(activeHttpCache)
        if (activeHttpCache != null) {
            val _ = attachOkHttpCacheInterceptors(clientBuilder, activeHttpCache, nextHttpWriteFence)
        }
        cachingOkHttpClient = clientBuilder.build()
        downloadsTeardownInProgress = false
        return DetachedDownloads(
            httpCache = previousHttpCache,
            coilDiskCache = previousCoilDiskCache,
            coilImageLoader = null,
        )
    }

    private fun markStreamingDirBusyLocked(canonicalPath: String) {
        busyStreamingDirPaths[canonicalPath] = (busyStreamingDirPaths[canonicalPath] ?: 0) + 1
    }

    private fun unmarkStreamingDirBusyLocked(canonicalPath: String) {
        val remaining = (busyStreamingDirPaths[canonicalPath] ?: 0) - 1
        if (remaining <= 0) {
            val _ = busyStreamingDirPaths.remove(canonicalPath)
        } else {
            busyStreamingDirPaths[canonicalPath] = remaining
        }
    }

    private fun canonicalPath(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    private fun stageDirectoryToTrash(dir: File, trashPrefix: String): File? {
        if (!dir.exists()) return null
        val parent = dir.parentFile ?: return null
        val trashDir = File(parent, "$trashPrefix${System.nanoTime()}_${trashDirSequence.incrementAndGet()}")
        return if (runCatching { directoryRenameAction(dir, trashDir) }.getOrDefault(false)) {
            trashDir
        } else {
            null
        }
    }

    private fun deleteSimpleCacheAndDirectory(dir: File, removeRootDir: Boolean) {
        val _ = runCatching {
            simpleCacheDeleteAction(dir)
        }.onFailure { err ->
            Log.w(TAG, "SimpleCache.delete failed for $dir: ${err.message}")
        }
        if (removeRootDir) {
            deleteDirectoryAndRoot(dir)
        } else {
            directoryDeleteAction(dir)
        }
    }

    private fun deleteDirectoryAndRoot(dir: File) {
        directoryDeleteAction(dir)
        if (dir.exists()) {
            val _ = dir.deleteRecursively()
        }
    }

    private fun sweepOrphanTrashDirectories(
        parentDir: File?,
        trashPrefix: String,
        runSimpleCacheDelete: Boolean,
    ) {
        if (parentDir == null || !parentDir.isDirectory) return
        val orphans = parentDir.listFiles { file ->
            file.isDirectory && file.name.startsWith(trashPrefix)
        }.orEmpty()
        for (orphan in orphans) {
            if (runSimpleCacheDelete && hasUidFile(orphan)) {
                deleteSimpleCacheAndDirectory(orphan, removeRootDir = true)
            } else {
                deleteDirectoryAndRoot(orphan)
            }
        }
    }

    private fun hasUidFile(dir: File): Boolean = dir.listFiles { file ->
        file.isFile && file.name.endsWith(".uid")
    }.orEmpty().isNotEmpty()

    internal fun attachOkHttpCacheInterceptors(
        builder: OkHttpClient.Builder,
        cache: Cache,
    ): OkHttpClient.Builder = attachOkHttpCacheInterceptors(builder, cache, httpCacheWriteFence)

    private fun attachOkHttpCacheInterceptors(
        builder: OkHttpClient.Builder,
        cache: Cache,
        writeFence: OpenCacheWriteFence,
    ): OkHttpClient.Builder {
        // Network interceptor runs right before OkHttp's CacheInterceptor stores a network response.
        // Marking the response no-store under disk pressure skips disk writes while still allowing
        // CacheInterceptor to serve already-cached entries on cache hits.
        val pressureWriteGateNetworkInterceptor = Interceptor { chain ->
            val response = chain.proceed(chain.request())
            if (isDiskPressureActive()) {
                response.newBuilder()
                    .header("Cache-Control", "no-store")
                    .build()
            } else {
                response
            }
        }

        // Application interceptor fences active cached network writes against open-cache age sweeps
        // and reports committed OkHttp cache writes to onExternalBytesWritten once the body reaches
        // EOF or closes.
        val writeReportingInterceptor = Interceptor { chain ->
            val writeHandle = writeFence.enter()
            val writesBefore = cache.writeSuccessCount()
            val response = try {
                chain.proceed(chain.request())
            } catch (t: Throwable) {
                writeHandle.release()
                throw t
            }
            if (response.networkResponse == null) {
                writeHandle.release()
                return@Interceptor response
            }
            val body = response.body
            val reported = AtomicBoolean(false)
            val wrappedBody = object : ResponseBody() {
                private var bytesRead = 0L
                private val wrappedSource: BufferedSource = object : ForwardingSource(body.source()) {
                    override fun read(sink: Buffer, byteCount: Long): Long = try {
                        val n = super.read(sink, byteCount)
                        if (n > 0L) {
                            bytesRead += n
                        } else if (n == -1L) {
                            reportIfCommitted()
                            writeHandle.release()
                        }
                        n
                    } catch (t: Throwable) {
                        writeHandle.release()
                        throw t
                    }

                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            reportIfCommitted()
                            writeHandle.release()
                        }
                    }

                    private fun reportIfCommitted() {
                        if (bytesRead <= 0L) return
                        if (cache.writeSuccessCount() > writesBefore && reported.compareAndSet(false, true)) {
                            onExternalBytesWritten(bytesRead)
                        }
                    }
                }.buffer()

                override fun contentType(): MediaType? = body.contentType()

                override fun contentLength(): Long = body.contentLength()

                override fun source(): BufferedSource = wrappedSource
            }
            response.newBuilder()
                .body(wrappedBody)
                .build()
        }

        return builder
            .addInterceptor(writeReportingInterceptor)
            .addNetworkInterceptor(pressureWriteGateNetworkInterceptor)
    }

    private class PressureGatedDataSink(
        private val delegateFactory: DataSink.Factory,
        private val isDiskPressureActive: () -> Boolean,
        private val onBytesWritten: (Long) -> Unit,
    ) : DataSink {
        private var delegate: DataSink? = null

        override fun open(dataSpec: DataSpec) {
            if (isDiskPressureActive()) {
                delegate = null
                return
            }
            val sink = delegateFactory.createDataSink()
            sink.open(dataSpec)
            delegate = sink
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            val active = delegate ?: return
            active.write(buffer, offset, length)
            if (length > 0) {
                onBytesWritten(length.toLong())
            }
        }

        override fun close() {
            val active = delegate ?: return
            delegate = null
            active.close()
        }
    }

    private fun evictOldestFromOkHttpCache(cache: Cache, bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return runCatching {
            val initialSize = cache.size().coerceAtLeast(0L)
            if (initialSize <= 0L) return PurgeResult()
            val targetSize = (initialSize - bytesToFree).coerceAtLeast(0L)
            var removed = 0
            val it = cache.urls()
            while (it.hasNext() && cache.size() > targetSize) {
                val _ = it.next()
                it.remove()
                removed++
            }
            val finalSize = cache.size().coerceAtLeast(0L)
            val freed = (initialSize - finalSize).coerceAtLeast(0L)
            PurgeResult(filesRemoved = removed, bytesFreed = freed)
        }.getOrDefault(PurgeResult())
    }

    private fun evictFromCoilDiskCache(cache: CoilDiskCache, coilDir: File): PurgeResult = runCatching {
        val before = cache.size.coerceAtLeast(0L)
        if (before <= 0L) return PurgeResult()
        val filesBefore = countRegularFiles(coilDir)
        cache.clear()
        val after = cache.size.coerceAtLeast(0L)
        val freed = (before - after).coerceAtLeast(0L)
        val filesAfter = countRegularFiles(coilDir)
        val removed = (filesBefore - filesAfter).coerceAtLeast(if (freed > 0L) 1 else 0)
        PurgeResult(filesRemoved = removed, bytesFreed = freed)
    }.getOrDefault(PurgeResult())

    private fun evictOldestFromSimpleCache(cache: SimpleCache, bytesToFree: Long): PurgeResult = runCatching {
        val keys = cache.keys.toList()
        if (keys.isEmpty()) return PurgeResult()
        val orderedKeys = keys.map { key ->
            val spans = runCatching { cache.getCachedSpans(key) }.getOrNull().orEmpty()
            val oldestTouch = spans.minOfOrNull { it.lastTouchTimestamp } ?: Long.MAX_VALUE
            Triple(key, oldestTouch, spans.size)
        }.sortedBy { it.second }

        var remaining = bytesToFree
        var removed = 0
        var freed = 0L
        for ((key, _, spanCount) in orderedKeys) {
            if (remaining <= 0L) break
            val before = cache.cacheSpace.coerceAtLeast(0L)
            val _ = runCatching { cache.removeResource(key) }
            val after = cache.cacheSpace.coerceAtLeast(0L)
            val delta = (before - after).coerceAtLeast(0L)
            if (delta > 0L) {
                removed += spanCount.coerceAtLeast(1)
                freed += delta
                remaining = (remaining - delta).coerceAtLeast(0L)
            }
        }
        PurgeResult(filesRemoved = removed, bytesFreed = freed)
    }.getOrDefault(PurgeResult())

    private fun deleteOldestFilesInDirectory(
        dir: File,
        bytesToFree: Long,
        exclude: (File) -> Boolean = { false },
    ): PurgeResult {
        if (bytesToFree <= 0L || !dir.exists()) return PurgeResult()
        val files = ArrayList<File>()
        dir.walkTopDown().forEach { f ->
            if (f.isFile && !exclude(f)) {
                val _ = files.add(f)
            }
        }
        if (files.isEmpty()) return PurgeResult()
        files.sortBy { it.lastModified() }
        var remaining = bytesToFree
        var removed = 0
        var freed = 0L
        for (file in files) {
            if (remaining <= 0L) break
            val len = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                removed++
                freed += len
                remaining = (remaining - len).coerceAtLeast(0L)
            }
        }
        return PurgeResult(filesRemoved = removed, bytesFreed = freed)
    }

    private fun purgeOpenOkHttpCacheIfAllOlderThan(
        cache: Cache,
        httpDir: File,
        cutoffEpochMs: Long,
        writeFence: OpenCacheWriteFence,
    ): PurgeResult = writeFence.trySweep {
        runCatching {
            if (!allNonJournalFilesOlderThan(httpDir, cutoffEpochMs)) return@trySweep PurgeResult()
            val before = cache.size().coerceAtLeast(0L)
            if (before <= 0L) return@trySweep PurgeResult()
            val filesBefore = countNonJournalFiles(httpDir)
            cache.evictAll()
            val after = cache.size().coerceAtLeast(0L)
            val freed = (before - after).coerceAtLeast(0L)
            val filesAfter = countNonJournalFiles(httpDir)
            val removed = (filesBefore - filesAfter).coerceAtLeast(if (freed > 0L) 1 else 0)
            PurgeResult(filesRemoved = removed, bytesFreed = freed)
        }.getOrDefault(PurgeResult())
    }

    private fun purgeOpenCoilDiskCacheIfAllOlderThan(
        cache: CoilDiskCache,
        coilDir: File,
        cutoffEpochMs: Long,
        writeFence: OpenCacheWriteFence,
    ): PurgeResult = writeFence.trySweep {
        runCatching {
            if (!allNonJournalFilesOlderThan(coilDir, cutoffEpochMs)) return@trySweep PurgeResult()
            evictFromCoilDiskCache(cache, coilDir)
        }.getOrDefault(PurgeResult())
    }

    private fun purgeOlderFromSimpleCache(cache: SimpleCache, cutoffEpochMs: Long): PurgeResult = runCatching {
        val keys = cache.keys.toList()
        if (keys.isEmpty()) return PurgeResult()
        var removed = 0
        var freed = 0L
        for (key in keys) {
            val spans = runCatching { cache.getCachedSpans(key) }.getOrNull().orEmpty()
            val newestTouch = spans.maxOfOrNull { it.lastTouchTimestamp } ?: continue
            if (newestTouch >= cutoffEpochMs) continue
            val before = cache.cacheSpace.coerceAtLeast(0L)
            val _ = runCatching { cache.removeResource(key) }
            val after = cache.cacheSpace.coerceAtLeast(0L)
            val delta = (before - after).coerceAtLeast(0L)
            if (delta > 0L) {
                removed += spans.size.coerceAtLeast(1)
                freed += delta
            }
        }
        PurgeResult(filesRemoved = removed, bytesFreed = freed)
    }.getOrDefault(PurgeResult())

    private fun deleteFilesOlderThanInDirectory(
        dir: File,
        cutoffEpochMs: Long,
        exclude: (File) -> Boolean = { false },
    ): PurgeResult {
        if (cutoffEpochMs <= 0L || !dir.exists()) return PurgeResult()
        val files = ArrayList<File>()
        dir.walkTopDown().forEach { f ->
            if (f.isFile && !exclude(f) && f.lastModified() < cutoffEpochMs) {
                val _ = files.add(f)
            }
        }
        if (files.isEmpty()) return PurgeResult()
        var removed = 0
        var freed = 0L
        for (file in files) {
            val len = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                removed++
                freed += len
            }
        }
        return PurgeResult(filesRemoved = removed, bytesFreed = freed)
    }

    private fun isMedia3MetadataFile(file: File): Boolean {
        val name = file.name
        return name.endsWith(".uid") || name == "cached_content_index.exi"
    }

    private fun isJournalFile(file: File): Boolean {
        val name = file.name
        return name == "journal" || name.startsWith("journal.")
    }

    private fun allNonJournalFilesOlderThan(dir: File, cutoffEpochMs: Long): Boolean {
        if (cutoffEpochMs <= 0L || !dir.isDirectory) return false
        var foundDataFile = false
        for (file in dir.walkTopDown()) {
            if (!file.isFile || isJournalFile(file)) continue
            foundDataFile = true
            if (file.lastModified() >= cutoffEpochMs) {
                return false
            }
        }
        return foundDataFile
    }

    private fun countNonJournalFiles(dir: File): Int {
        if (!dir.exists()) return 0
        var count = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile && !isJournalFile(f)) count++
        }
        return count
    }

    private fun countRegularFiles(dir: File): Int {
        if (!dir.exists()) return 0
        var count = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile) count++
        }
        return count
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
        const val DEFAULT_MEMORY_CACHE_BYTES = app.linkpoint.viewer.MemoryBudgetProfile.DEFAULT_COIL_MEMORY_CACHE_BYTES
        private const val MIN_MEMORY_CACHE_BYTES = 1L * 1024L * 1024L
        private const val TAG = "StreamingCacheCtrl"
        private const val STREAMING_DIR = "streaming"
        private const val HTTP_CACHE_DIR = "downloads_http"
        private const val COIL_CACHE_DIR = "downloads_coil"
        private const val STREAMING_TRASH_PREFIX = ".streaming_trash_"
        private const val HTTP_TRASH_PREFIX = ".downloads_http_trash_"
        private const val COIL_TRASH_PREFIX = ".downloads_coil_trash_"
        private const val LEGACY_COIL_CACHE_DIR = "image_cache"
        private const val MIN_SIMPLE_CACHE_BYTES = 1L * 1024L * 1024L
        private val trimPoolEvictionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        suspend fun awaitPendingTrimPoolEvictionsForTesting() {
            val job = trimPoolEvictionScope.coroutineContext[kotlinx.coroutines.Job] ?: return
            for (child in job.children.toList()) {
                child.join()
            }
        }
    }
}
