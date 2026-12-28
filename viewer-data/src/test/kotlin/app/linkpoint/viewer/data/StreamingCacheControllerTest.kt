package app.linkpoint.viewer.data

import android.content.Context
import android.content.ContextWrapper
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.net.CoilImageHttpGuard
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.sun.net.httpserver.HttpServer
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class StreamingCacheControllerTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-streaming-cache-test").toFile()
    }

    @OptIn(DelicateCoilApi::class)
    @After
    fun tearDown() {
        SingletonImageLoader.reset()
        val _ = tempRoot.deleteRecursively()
    }

    private fun testCacheContext(cacheDir: File): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = cacheDir
    }

    @Test
    fun downloadsExtraBytesUsedSkipsDirectoryWalksWhenOkHttpAndCoilCachesAreActive() {
        val cacheRoot = File(tempRoot, "downloads-active").apply { mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http").apply { mkdirs() }
        val coilDir = File(cacheRoot, "downloads_coil").apply { mkdirs() }
        File(httpDir, "stale-http.bin").writeBytes(ByteArray(2048) { 1 })
        File(coilDir, "stale-coil.bin").writeBytes(ByteArray(3072) { 2 })

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val walkedDirs = CopyOnWriteArrayList<String>()
            val defaultScanner = controller.directorySizeScanner
            controller.directorySizeScanner = { dir ->
                walkedDirs.add(dir.name)
                defaultScanner(dir)
            }

            // OkHttp Cache and Coil DiskCache are both active and return valid sizes without walking disk.
            repeat(4) {
                val bytes = controller.downloadsExtraBytesUsed()
                assertTrue("Reported bytes should be non-negative", bytes >= 0L)
            }
            assertTrue(
                "downloadsExtraBytesUsed() must not walk downloads_http or downloads_coil when caches are active, " +
                    "but walked: $walkedDirs",
                walkedDirs.isEmpty(),
            )

            // Disabling downloads nulls out OkHttp & Coil caches so fallback walks disk.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            val fallbackBytes = controller.downloadsExtraBytesUsed()
            assertTrue(fallbackBytes >= 2048L + 3072L)
            assertEquals(listOf("downloads_http", "downloads_coil"), walkedDirs)
        } finally {
            controller.release()
        }
    }

    @Test
    fun streamingBytesUsedCachesFallbackSizeWhileSimpleCacheIsNullAndInvalidatesOnReset() {
        val cacheRoot = File(tempRoot, "streaming-fallback").apply { mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { mkdirs() }
        File(streamingDir, "chunk1.bin").writeBytes(ByteArray(4096) { 0x11 })

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val walkCount = AtomicInteger(0)
            val defaultScanner = controller.directorySizeScanner
            controller.directorySizeScanner = { dir ->
                if (dir.name == "streaming") {
                    walkCount.incrementAndGet()
                }
                defaultScanner(dir)
            }

            // Repeated calls while simpleCache is null reuse the cached fallback size.
            repeat(5) {
                assertEquals(4096L, controller.streamingBytesUsed())
            }
            assertEquals("streaming directory should be walked once while cached", 1, walkCount.get())

            // Adding another file without invalidation still serves the cached fallback size.
            File(streamingDir, "chunk2.bin").writeBytes(ByteArray(2048) { 0x22 })
            assertEquals(4096L, controller.streamingBytesUsed())
            assertEquals(1, walkCount.get())

            // reconfigure() invalidates the cached fallback size so the next call rescans once.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            assertEquals(6144L, controller.streamingBytesUsed())
            assertEquals(6144L, controller.streamingBytesUsed())
            assertEquals("reconfigure() should cause exactly one rescan", 2, walkCount.get())

            // clearStreamingCache() invalidates the cached fallback size and clears the directory.
            controller.clearStreamingCache()
            assertEquals(0L, controller.streamingBytesUsed())
            assertEquals(0L, controller.streamingBytesUsed())
            assertEquals("clearStreamingCache() should cause exactly one rescan", 3, walkCount.get())
        } finally {
            controller.release()
        }
    }

    @Test
    fun willResetStreamingCacheMatchesReconfigureAcrossRootLimitEnabledAndNoOpChanges() {
        val rootA = File(tempRoot, "will-reset-a").apply { mkdirs() }
        val rootB = File(tempRoot, "will-reset-b").apply { mkdirs() }
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = rootA,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val releaseCallbacks = AtomicInteger(0)
            controller.onBeforeSimpleCacheReleaseForTesting = {
                val _ = releaseCallbacks.incrementAndGet()
            }

            // Identical streaming settings must not trigger a reset.
            assertFalse(
                controller.willResetStreamingCache(
                    newRootDir = rootA,
                    newStreamingLimitBytes = 16L * 1024L * 1024L,
                    newStreamingEnabled = true,
                ),
            )
            controller.reconfigure(
                newRootDir = rootA,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 24L * 1024L * 1024L, // downloads-only change
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            assertEquals("Downloads-only reconfigure must not release SimpleCache", 0, releaseCallbacks.get())

            // Limit change must predict and trigger reset.
            assertTrue(
                controller.willResetStreamingCache(
                    newRootDir = rootA,
                    newStreamingLimitBytes = 32L * 1024L * 1024L,
                    newStreamingEnabled = true,
                ),
            )
            controller.reconfigure(
                newRootDir = rootA,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 24L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            assertEquals(1, releaseCallbacks.get())

            // Enabled flag change must predict and trigger reset.
            assertTrue(
                controller.willResetStreamingCache(
                    newRootDir = rootA,
                    newStreamingLimitBytes = 32L * 1024L * 1024L,
                    newStreamingEnabled = false,
                ),
            )
            controller.reconfigure(
                newRootDir = rootA,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 24L * 1024L * 1024L,
                newStreamingEnabled = false,
                newDownloadsEnabled = false,
            )
            assertEquals(2, releaseCallbacks.get())

            // Root directory change must predict and trigger reset.
            assertTrue(
                controller.willResetStreamingCache(
                    newRootDir = rootB,
                    newStreamingLimitBytes = 32L * 1024L * 1024L,
                    newStreamingEnabled = false,
                ),
            )
            controller.reconfigure(
                newRootDir = rootB,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 24L * 1024L * 1024L,
                newStreamingEnabled = false,
                newDownloadsEnabled = false,
            )
            assertEquals(3, releaseCallbacks.get())
        } finally {
            controller.release()
        }
    }

    @Test
    fun combinedDownloadsCapsDoNotExceedDownloadsBucketLimit() {
        val cacheRoot = File(tempRoot, "downloads-budget").apply { mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheRoot,
            initialTotalLimitBytes = 2048L * AssetCacheManager.BYTES_PER_MIB, // 2 GiB default
        )
        val downloadsBudget = manager.bucketLimitBytes(CacheBucket.DOWNLOADS)
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = manager.rootDirectory(),
            initialStreamingLimitBytes = manager.bucketLimitBytes(CacheBucket.STREAMING),
            initialDownloadsLimitBytes = downloadsBudget,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val diskCap = manager.downloads.maxBytes()
            val mapTilesCap = manager.mapTiles.maxBytes()
            val httpCap = controller.httpCacheLimitBytes()
            val coilCap = controller.coilCacheLimitBytes()
            assertTrue("Disk downloads cap must be positive", diskCap > 0L)
            assertTrue("Map tiles cap must be positive", mapTilesCap > 0L)
            assertTrue("HTTP downloads cap must be positive", httpCap > 0L)
            assertTrue("Coil downloads cap must be positive", coilCap > 0L)
            assertEquals(downloadsBudget / 4L, mapTilesCap)
            assertEquals(downloadsBudget / 4L, httpCap)
            assertEquals(downloadsBudget / 4L, coilCap)
            val combined = diskCap + mapTilesCap + httpCap + coilCap
            assertTrue(
                "Combined DOWNLOADS caps ($diskCap + $mapTilesCap + $httpCap + $coilCap) must not exceed $downloadsBudget",
                combined <= downloadsBudget,
            )
            assertEquals(downloadsBudget, combined)

            // Non-divisible-by-4 budget assigns remainder (0..3 bytes) to downloads so total equals exactly 100%.
            manager.setTotalLimitBytes(100L * AssetCacheManager.BYTES_PER_MIB + 13L)
            val oddBudget = manager.bucketLimitBytes(CacheBucket.DOWNLOADS)
            controller.reconfigure(
                newRootDir = manager.rootDirectory(),
                newStreamingLimitBytes = manager.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = oddBudget,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            val oddCombined = manager.downloads.maxBytes() +
                manager.mapTiles.maxBytes() +
                controller.httpCacheLimitBytes() +
                controller.coilCacheLimitBytes()
            assertEquals(oddBudget, oddCombined)

            // Below MIN_DOWNLOAD_CACHE_BYTES quarter threshold, http/coil drop to 0 and combined never exceeds 100%.
            manager.setTotalLimitBytes(32L * AssetCacheManager.BYTES_PER_MIB)
            val smallBudget = manager.bucketLimitBytes(CacheBucket.DOWNLOADS)
            controller.reconfigure(
                newRootDir = manager.rootDirectory(),
                newStreamingLimitBytes = manager.bucketLimitBytes(CacheBucket.STREAMING),
                newDownloadsLimitBytes = smallBudget,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            assertEquals(0L, controller.httpCacheLimitBytes())
            assertEquals(0L, controller.coilCacheLimitBytes())
            val smallCombined = manager.downloads.maxBytes() +
                manager.mapTiles.maxBytes() +
                controller.httpCacheLimitBytes() +
                controller.coilCacheLimitBytes()
            assertTrue("Below-threshold combined caps ($smallCombined) must not exceed $smallBudget", smallCombined <= smallBudget)
        } finally {
            controller.release()
        }
    }

    @Test
    fun reclaimDownloadsExtraBytesAndReclaimStreamingBytesRespectActiveMediaSession() {
        val cacheRoot = File(tempRoot, "reclaim-media").apply { mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http").apply { mkdirs() }
        val coilDir = File(cacheRoot, "downloads_coil").apply { mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { mkdirs() }

        val oldHttp = File(httpDir, "old.bin").apply {
            writeBytes(ByteArray(4096) { 1 })
            val _ = setLastModified(1_000L)
        }
        val oldCoil = File(coilDir, "old.bin").apply {
            writeBytes(ByteArray(4096) { 2 })
            val _ = setLastModified(2_000L)
        }
        val oldStream = File(streamingDir, "old_seg.bin").apply {
            writeBytes(ByteArray(4096) { 3 })
            val _ = setLastModified(1_000L)
        }
        val newStream = File(streamingDir, "new_seg.bin").apply {
            writeBytes(ByteArray(4096) { 4 })
            val _ = setLastModified(5_000L)
        }

        val mediaActive = AtomicBoolean(true)
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false, // Exercise directory fallback for downloads_http & downloads_coil
            isMediaSessionActive = { mediaActive.get() },
        )
        try {
            // 1. Reclaim downloads_http and downloads_coil files.
            val dlResult = controller.reclaimDownloadsExtraBytes(6000L)
            assertEquals(2, dlResult.filesRemoved)
            assertEquals(8192L, dlResult.bytesFreed)
            assertFalse(oldHttp.exists())
            assertFalse(oldCoil.exists())

            // 2. While a media session is active and SimpleCache is inactive, streaming/ reclamation defers safely.
            val deferred = controller.reclaimStreamingBytes(4096L)
            assertEquals(0, deferred.filesRemoved)
            assertEquals(0L, deferred.bytesFreed)
            assertTrue(oldStream.exists())
            assertTrue(newStream.exists())

            // 3. Once media playback stops, oldest streaming/ files are reclaimed and fallback cache is invalidated.
            mediaActive.set(false)
            assertEquals(8192L, controller.streamingBytesUsed())
            val reclaimed = controller.reclaimStreamingBytes(4096L)
            assertEquals(1, reclaimed.filesRemoved)
            assertEquals(4096L, reclaimed.bytesFreed)
            assertFalse("Oldest streaming file should be deleted first", oldStream.exists())
            assertTrue("Newer streaming file should survive", newStream.exists())
            assertEquals(4096L, controller.streamingBytesUsed())
        } finally {
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun coilImageLoaderDisablesDiskCacheWhenDownloadsDisabledOrBelowThreshold() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "app-cache-disk-policy").apply { mkdirs() }
        val cacheRoot = File(tempRoot, "grid-disk-policy").apply { mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        try {
            controller.installCoilImageLoader()

            // 1. Downloads disabled -> diskCache must be null (no fallback to cacheDir/image_cache).
            val disabledLoader = SingletonImageLoader.get(ctx)
            assertNull("Coil diskCache must be null when downloads are disabled", disabledLoader.diskCache)
            assertFalse(File(appCacheDir, "image_cache").exists())

            // 2. Downloads enabled but budget < 3 MiB (share < 1 MiB) -> diskCache must remain null.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 2L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            val belowThresholdLoader = SingletonImageLoader.get(ctx)
            assertNotSame(disabledLoader, belowThresholdLoader)
            assertNull(
                "Coil diskCache must be null when downloadsLimitBytes is below 3 MiB",
                belowThresholdLoader.diskCache,
            )
            assertFalse(File(appCacheDir, "image_cache").exists())

            // 3. Downloads enabled with budget >= 3 MiB -> diskCache points to <rootDir>/downloads_coil.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            val enabledLoader = SingletonImageLoader.get(ctx)
            val enabledDiskCache = enabledLoader.diskCache
            assertNotNull("Coil diskCache must be enabled when budget >= 3 MiB", enabledDiskCache)
            assertEquals(
                File(cacheRoot, "downloads_coil").canonicalFile,
                enabledDiskCache!!.directory.toFile().canonicalFile,
            )
            assertFalse(File(appCacheDir, "image_cache").exists())
        } finally {
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun coilImageLoaderShutsDownPreviousLoaderAfterSwapOnReconfigureAndOnRelease() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "app-cache-shutdown").apply { mkdirs() }
        val gridA = File(tempRoot, "grid-a").apply { mkdirs() }
        val gridB = File(tempRoot, "grid-b").apply { mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = gridA,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val shutdownEvents = CopyOnWriteArrayList<Pair<ImageLoader, ImageLoader>>()
        val defaultShutdown = controller.coilImageLoaderShutdownAction
        controller.coilImageLoaderShutdownAction = { loader ->
            shutdownEvents.add(loader to SingletonImageLoader.get(ctx))
            defaultShutdown(loader)
        }

        controller.installCoilImageLoader()
        val firstLoader = SingletonImageLoader.get(ctx)
        assertEquals(
            File(gridA, "downloads_coil").canonicalFile,
            firstLoader.diskCache!!.directory.toFile().canonicalFile,
        )

        // Reconfigure to another grid -> installs next loader first, then shuts down previous loader.
        controller.reconfigure(
            newRootDir = gridB,
            newStreamingLimitBytes = 16L * 1024L * 1024L,
            newDownloadsLimitBytes = 12L * 1024L * 1024L,
            newStreamingEnabled = true,
            newDownloadsEnabled = true,
        )
        val secondLoader = SingletonImageLoader.get(ctx)
        assertNotSame(firstLoader, secondLoader)
        assertEquals(
            File(gridB, "downloads_coil").canonicalFile,
            secondLoader.diskCache!!.directory.toFile().canonicalFile,
        )
        assertEquals("Previous loader should be shut down on reconfigure", 1, shutdownEvents.size)
        assertSame(firstLoader, shutdownEvents[0].first)
        assertSame(
            "SingletonImageLoader must already point to nextLoader before previousLoader shuts down",
            secondLoader,
            shutdownEvents[0].second,
        )

        // Release -> shuts down the active tracked loader.
        controller.release()
        assertEquals("Active loader should be shut down on release", 2, shutdownEvents.size)
        assertSame(secondLoader, shutdownEvents[1].first)
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun legacyGlobalCoilImageCacheIsPurgedOnInstallAndClearDownloadsExtraCache() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "app-cache-legacy").apply { mkdirs() }
        val cacheRoot = File(tempRoot, "grid-legacy").apply { mkdirs() }
        val legacyDir = File(appCacheDir, "image_cache").apply { mkdirs() }
        val leakedTileOnInstall = File(legacyDir, "leaked-tile-1.bin").apply {
            writeBytes(ByteArray(1024) { 7 })
        }
        assertTrue(leakedTileOnInstall.exists())

        val ctx = testCacheContext(appCacheDir)
        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            controller.installCoilImageLoader()
            assertFalse(
                "installCoilImageLoader() should purge pre-existing cacheDir/image_cache",
                legacyDir.exists(),
            )

            // Recreate stale legacy image_cache and verify clearDownloadsExtraCache() purges it.
            val _ = legacyDir.mkdirs()
            val leakedTileOnClear = File(legacyDir, "leaked-tile-2.bin").apply {
                writeBytes(ByteArray(2048) { 9 })
            }
            assertTrue(leakedTileOnClear.exists())

            controller.clearDownloadsExtraCache()
            assertFalse(
                "clearDownloadsExtraCache() should purge cacheDir/image_cache",
                legacyDir.exists(),
            )
        } finally {
            controller.release()
        }
    }

    @Test
    fun okHttpCacheInterceptorsReportBytesWrittenAndSkipDiskWritesUnderDiskPressure() {
        val cacheRoot = File(tempRoot, "okhttp-write-gate").apply { mkdirs() }
        val httpCacheDir = File(tempRoot, "okhttp-local-cache").apply { mkdirs() }
        val pressureActive = AtomicBoolean(false)
        val reportedBytes = AtomicLong(0L)
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
            isDiskPressureActive = { pressureActive.get() },
            onExternalBytesWritten = { bytes -> reportedBytes.addAndGet(bytes) },
        )

        val payload1 = ByteArray(2048) { 0x41 }
        val payload2 = ByteArray(3072) { 0x42 }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tile1") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, payload1.size.toLong())
            ex.responseBody.use { it.write(payload1) }
        }
        server.createContext("/tile2") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, payload2.size.toLong())
            ex.responseBody.use { it.write(payload2) }
        }
        server.start()

        val httpCache = Cache(httpCacheDir, 4L * 1024L * 1024L)
        val client = controller.attachOkHttpCacheInterceptors(
            OkHttpClient.Builder().cache(httpCache),
            httpCache,
        ).build()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"

            // 1. Healthy disk: cacheable response is written to OkHttp cache and reported via callback.
            client.newCall(Request.Builder().url("$baseUrl/tile1").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(payload1.size, resp.body.bytes().size)
            }
            assertEquals("Expected OkHttp cache write to be committed", 1, httpCache.writeSuccessCount())
            assertEquals("Expected reported bytes to match written payload", payload1.size.toLong(), reportedBytes.get())

            // 2. Disk pressure active: new cacheable response bypasses disk cache writes, while existing
            //    cached entry (/tile1) remains readable from cache.
            pressureActive.set(true)
            client.newCall(Request.Builder().url("$baseUrl/tile2").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals(payload2.size, resp.body.bytes().size)
            }
            assertEquals("OkHttp must not write new entries during disk pressure", 1, httpCache.writeSuccessCount())
            assertEquals("onExternalBytesWritten must not advance during disk pressure", payload1.size.toLong(), reportedBytes.get())

            // Existing cached /tile1 still serves from cache with zero network/write activity.
            client.newCall(Request.Builder().url("$baseUrl/tile1").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertNotNull("Cached response should remain readable during disk pressure", resp.cacheResponse)
                assertNull("Cached hit should not hit network", resp.networkResponse)
                assertEquals(payload1.size, resp.body.bytes().size)
            }
            assertEquals(1, httpCache.writeSuccessCount())
            assertEquals(payload1.size.toLong(), reportedBytes.get())
        } finally {
            httpCache.close()
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun clearStreamingCacheAndDeleteStreamingDirectoryInvokeSimpleCacheDeleteBeforeFallback() {
        val activeRoot = File(tempRoot, "streaming-delete-active").apply { mkdirs() }
        val activeStreamingDir = File(activeRoot, "streaming").apply { mkdirs() }
        val activeUid = File(activeStreamingDir, "0001.uid").apply { writeBytes(ByteArray(16) { 0x10 }) }
        val activeChunk = File(activeStreamingDir, "chunk.exo").apply { writeBytes(ByteArray(2048) { 0x11 }) }

        val inactiveStreamingDir = File(tempRoot, "streaming-delete-inactive/streaming").apply { mkdirs() }
        val inactiveUid = File(inactiveStreamingDir, "0002.uid").apply { writeBytes(ByteArray(16) { 0x20 }) }
        val inactiveChunk = File(inactiveStreamingDir, "chunk.exo").apply { writeBytes(ByteArray(1024) { 0x22 }) }

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = activeRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        try {
            val recorded = CopyOnWriteArrayList<Pair<File, Boolean>>()
            var throwOnDelete = false
            controller.simpleCacheDeleteAction = { dir ->
                val uidExists = dir.listFiles()?.any { it.name.endsWith(".uid") } == true
                val _ = recorded.add(dir.canonicalFile to uidExists)
                if (throwOnDelete) {
                    throw IllegalStateException("Simulated SQLite deletion failure")
                }
            }

            // 1. clearStreamingCache() stages streaming/ to a sibling trash folder, invokes SimpleCache.delete while UID file still exists, and deletes the trash folder.
            assertTrue(controller.streamingBytesUsed() >= 2048L)
            controller.clearStreamingCache()
            assertEquals(1, recorded.size)
            assertEquals(activeRoot.canonicalFile, recorded[0].first.parentFile)
            assertTrue(
                "clearStreamingCache must stage streaming/ to a sibling trash dir before SimpleCache.delete, got ${recorded[0].first.name}",
                recorded[0].first.name.startsWith(".streaming_trash_"),
            )
            assertTrue("SimpleCache.delete must run before UID file is removed", recorded[0].second)
            assertFalse("Staged trash directory must be deleted after clearStreamingCache", recorded[0].first.exists())
            assertFalse("Fallback must delete active UID file", activeUid.exists())
            assertFalse("Fallback must delete active chunk file", activeChunk.exists())
            assertEquals(0L, controller.streamingBytesUsed())

            // 2. deleteStreamingDirectory() invokes SimpleCache.delete and falls back cleanly even when SimpleCache.delete throws.
            throwOnDelete = true
            controller.deleteStreamingDirectory(inactiveStreamingDir)
            assertEquals(2, recorded.size)
            assertEquals(inactiveStreamingDir.canonicalFile, recorded[1].first)
            assertTrue("SimpleCache.delete must run before inactive UID file is removed", recorded[1].second)
            assertFalse("Fallback must delete inactive UID file after exception", inactiveUid.exists())
            assertFalse("Fallback must delete inactive chunk file after exception", inactiveChunk.exists())

            // 3. deleteStreamingDirectory() on active streaming dir invalidates cached fallback bytes.
            File(activeStreamingDir, "0003.uid").writeBytes(ByteArray(16) { 0x30 })
            File(activeStreamingDir, "chunk2.exo").writeBytes(ByteArray(4096) { 0x33 })
            controller.reconfigure(
                newRootDir = activeRoot,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            assertEquals(4112L, controller.streamingBytesUsed())
            controller.deleteStreamingDirectory(activeStreamingDir)
            assertEquals(3, recorded.size)
            assertEquals(activeStreamingDir.canonicalFile, recorded[2].first)
            assertTrue(recorded[2].second)
            assertEquals(0L, controller.streamingBytesUsed())
        } finally {
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun reconfigureToNewRootOpensFreshCachesStrictlyUnderNewRoot() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "app-cache-relocate").apply { mkdirs() }
        val oldRoot = File(tempRoot, "old-grid-root").apply { mkdirs() }
        val newRoot = File(tempRoot, "new-grid-root").apply { mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = oldRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            controller.installCoilImageLoader()
            val oldLoader = SingletonImageLoader.get(ctx)
            assertEquals(
                File(oldRoot, "downloads_coil").canonicalFile,
                oldLoader.diskCache!!.directory.toFile().canonicalFile,
            )

            // Remove old extra dirs before reconfiguring so we verify reconfigure never recreates them in oldRoot.
            val oldHttpDir = File(oldRoot, "downloads_http")
            val oldCoilDir = File(oldRoot, "downloads_coil")
            val _ = oldHttpDir.deleteRecursively()
            val _ = oldCoilDir.deleteRecursively()

            controller.reconfigure(
                newRootDir = newRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )

            assertEquals(newRoot.canonicalFile, controller.currentRootDir().canonicalFile)
            assertFalse("reconfigure must not recreate downloads_http in oldRoot", oldHttpDir.exists())
            assertFalse("reconfigure must not recreate downloads_coil in oldRoot", oldCoilDir.exists())
            assertTrue("reconfigure must create downloads_http in newRoot", File(newRoot, "downloads_http").isDirectory)
            assertTrue("reconfigure must create downloads_coil in newRoot", File(newRoot, "downloads_coil").isDirectory)

            val newLoader = SingletonImageLoader.get(ctx)
            assertNotSame(oldLoader, newLoader)
            assertEquals(
                File(newRoot, "downloads_coil").canonicalFile,
                newLoader.diskCache!!.directory.toFile().canonicalFile,
            )
            assertTrue("oldRoot should delete cleanly after reconfigure", oldRoot.deleteRecursively())
        } finally {
            controller.release()
        }
    }

    @Test
    fun directorySizeScannerRunsOffLockAndStreamingResetSkipsReclaimers() {
        val oldRoot = File(tempRoot, "scan-off-lock-old").apply { mkdirs() }
        val newRoot = File(tempRoot, "scan-off-lock-new").apply { mkdirs() }
        val streamingDir = File(oldRoot, "streaming").apply { mkdirs() }
        val streamFile = File(streamingDir, "seg.bin").apply {
            writeBytes(ByteArray(4096) { 7 })
            val _ = setLastModified(1_000L)
        }
        val httpDir = File(oldRoot, "downloads_http").apply { mkdirs() }
        val httpFile = File(httpDir, "http.bin").apply {
            writeBytes(ByteArray(4096) { 8 })
            val _ = setLastModified(1_000L)
        }

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = oldRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        try {
            val scanEntered = java.util.concurrent.CountDownLatch(1)
            val scanRelease = java.util.concurrent.CountDownLatch(1)
            val originalScanner = controller.directorySizeScanner
            controller.directorySizeScanner = { dir ->
                if (scanEntered.count > 0L) {
                    scanEntered.countDown()
                    val _ = scanRelease.await(5, java.util.concurrent.TimeUnit.SECONDS)
                }
                originalScanner(dir)
            }

            val scanThread = Thread {
                val _ = controller.streamingBytesUsed()
            }
            scanThread.start()
            assertTrue(
                "streamingBytesUsed must enter directorySizeScanner",
                scanEntered.await(5, java.util.concurrent.TimeUnit.SECONDS),
            )

            // reconfigure must complete immediately without waiting for the paused directorySizeScanner.
            controller.reconfigure(
                newRootDir = newRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            assertEquals(newRoot.canonicalFile, controller.currentRootDir().canonicalFile)

            scanRelease.countDown()
            scanThread.join(5_000L)
            controller.directorySizeScanner = originalScanner

            // Point back to oldRoot and verify beginStreamingReset skips reclaimers cleanly.
            controller.reconfigure(
                newRootDir = oldRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            controller.beginStreamingReset()
            try {
                val skippedStream = controller.reclaimStreamingBytes(4096L)
                val skippedDownloads = controller.reclaimDownloadsExtraBytes(4096L)
                assertEquals(0, skippedStream.filesRemoved)
                assertEquals(0L, skippedStream.bytesFreed)
                assertEquals(0, skippedDownloads.filesRemoved)
                assertEquals(0L, skippedDownloads.bytesFreed)
                assertTrue("Streaming file must survive during active streaming reset", streamFile.exists())
                assertTrue("HTTP cache file must survive during active streaming reset", httpFile.exists())
            } finally {
                controller.endStreamingReset()
            }

            // Once reset ends, reclamation works normally again.
            val reclaimedStream = controller.reclaimStreamingBytes(4096L)
            val reclaimedDownloads = controller.reclaimDownloadsExtraBytes(4096L)
            assertEquals(1, reclaimedStream.filesRemoved)
            assertEquals(1, reclaimedDownloads.filesRemoved)
            assertFalse(streamFile.exists())
            assertFalse(httpFile.exists())
        } finally {
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun updateImageHostPolicySwapsSingletonLoaderAndShutsDownPreviousOnlyOnChangeWhenInstalled() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "app-cache-policy-swap").apply { mkdirs() }
        val cacheRoot = File(tempRoot, "grid-policy-swap").apply { mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val shutdownEvents = CopyOnWriteArrayList<Pair<ImageLoader, ImageLoader>>()
        val defaultShutdown = controller.coilImageLoaderShutdownAction
        controller.coilImageLoaderShutdownAction = { loader ->
            val _ = shutdownEvents.add(loader to SingletonImageLoader.get(ctx))
            defaultShutdown(loader)
        }

        try {
            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://127.0.0.1:9000",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )

            // Before installCoilImageLoader(), policy updates rebuild imageOkHttpClient without shutting down any loader.
            val initialClient = controller.imageOkHttpClient
            controller.updateImageHostPolicy(localPolicy)
            assertNotSame(initialClient, controller.imageOkHttpClient)
            assertTrue("Policy update before Coil install must not shut down loaders", shutdownEvents.isEmpty())

            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            assertTrue(shutdownEvents.isEmpty())

            // Install Coil and verify no-op policy update leaves client and SingletonImageLoader untouched.
            controller.installCoilImageLoader()
            val strictLoader = SingletonImageLoader.get(ctx)
            val strictClient = controller.imageOkHttpClient
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            assertSame(strictClient, controller.imageOkHttpClient)
            assertSame(strictLoader, SingletonImageLoader.get(ctx))
            assertTrue("No-op policy update must not shut down active loader", shutdownEvents.isEmpty())

            // Switching to local policy swaps SingletonImageLoader first, then shuts down previous loader.
            controller.updateImageHostPolicy(localPolicy)
            val localLoader = SingletonImageLoader.get(ctx)
            assertNotSame(strictLoader, localLoader)
            assertEquals(1, shutdownEvents.size)
            assertSame(strictLoader, shutdownEvents[0].first)
            assertSame(
                "SingletonImageLoader must already point to localLoader before strictLoader shuts down",
                localLoader,
                shutdownEvents[0].second,
            )

            // Repeating the same local policy is a no-op.
            controller.updateImageHostPolicy(localPolicy)
            assertSame(localLoader, SingletonImageLoader.get(ctx))
            assertEquals(1, shutdownEvents.size)

            // Switching back to strict policy swaps SingletonImageLoader again and shuts down localLoader.
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            val restoredStrictLoader = SingletonImageLoader.get(ctx)
            assertNotSame(localLoader, restoredStrictLoader)
            assertEquals(2, shutdownEvents.size)
            assertSame(localLoader, shutdownEvents[1].first)
            assertSame(restoredStrictLoader, shutdownEvents[1].second)
        } finally {
            controller.release()
        }
    }

    @Test
    fun purgeStreamingOlderThanClosedCacheRemovesOnlyStaleFilesAndRespectsGuards() {
        val cacheRoot = File(tempRoot, "streaming-age-closed").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
        val staleFile = File(streamingDir, "stale.exo").apply {
            writeBytes(ByteArray(3072) { 0x11 })
            val _ = setLastModified(1_000L)
        }
        val freshFile = File(streamingDir, "fresh.exo").apply {
            writeBytes(ByteArray(2048) { 0x22 })
            val _ = setLastModified(10_000L)
        }
        val mediaActive = AtomicBoolean(true)
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
            isMediaSessionActive = { mediaActive.get() },
        )
        try {
            // Prime cachedStreamingFallbackBytes.
            assertEquals(5120L, controller.streamingBytesUsed())

            // Active media session must skip closed-cache file deletion.
            val skippedActive = controller.purgeStreamingOlderThan(5_000L)
            assertEquals(0, skippedActive.filesRemoved)
            assertEquals(0L, skippedActive.bytesFreed)
            assertTrue(staleFile.exists())

            // Active streaming reset must also skip deletion.
            mediaActive.set(false)
            controller.beginStreamingReset()
            try {
                val skippedReset = controller.purgeStreamingOlderThan(5_000L)
                assertEquals(0, skippedReset.filesRemoved)
                assertEquals(0L, skippedReset.bytesFreed)
                assertTrue(staleFile.exists())
            } finally {
                controller.endStreamingReset()
            }

            // Inactive & not resetting: deletes only staleFile and invalidates cachedStreamingFallbackBytes.
            val purged = controller.purgeStreamingOlderThan(5_000L)
            assertEquals(1, purged.filesRemoved)
            assertEquals(3072L, purged.bytesFreed)
            assertFalse(staleFile.exists())
            assertTrue(freshFile.exists())
            assertEquals(2048L, controller.streamingBytesUsed())
        } finally {
            controller.release()
        }
    }

    @Test
    fun purgeDownloadsExtraOlderThanClosedCacheRemovesOnlyStaleFiles() {
        val cacheRoot = File(tempRoot, "downloads-age-closed").apply { val _ = mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http").apply { val _ = mkdirs() }
        val coilDir = File(cacheRoot, "downloads_coil").apply { val _ = mkdirs() }
        val staleHttp = File(httpDir, "stale-http.bin").apply {
            writeBytes(ByteArray(2048) { 0x01 })
            val _ = setLastModified(1_000L)
        }
        val freshHttp = File(httpDir, "fresh-http.bin").apply {
            writeBytes(ByteArray(1024) { 0x02 })
            val _ = setLastModified(10_000L)
        }
        val staleCoil = File(coilDir, "stale-coil.bin").apply {
            writeBytes(ByteArray(4096) { 0x03 })
            val _ = setLastModified(2_000L)
        }
        val freshCoil = File(coilDir, "fresh-coil.bin").apply {
            writeBytes(ByteArray(1536) { 0x04 })
            val _ = setLastModified(10_000L)
        }

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        try {
            controller.beginStreamingReset()
            try {
                val skipped = controller.purgeDownloadsExtraOlderThan(5_000L)
                assertEquals(0, skipped.filesRemoved)
                assertEquals(0L, skipped.bytesFreed)
            } finally {
                controller.endStreamingReset()
            }

            val purged = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertEquals(2, purged.filesRemoved)
            assertEquals(2048L + 4096L, purged.bytesFreed)
            assertFalse(staleHttp.exists())
            assertTrue(freshHttp.exists())
            assertFalse(staleCoil.exists())
            assertTrue(freshCoil.exists())
        } finally {
            controller.release()
        }
    }

    @Test
    fun purgeDownloadsExtraOlderThanOpenCachesClearOnlyWhenAllDataFilesPredateCutoff() {
        val appCacheDir = File(tempRoot, "app-cache-open-age").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "downloads-age-open").apply { val _ = mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http")
        val coilDir = File(cacheRoot, "downloads_coil")
        val ctx = testCacheContext(appCacheDir)

        val payload1 = ByteArray(2048) { 0x31 }
        val payload2 = ByteArray(3072) { 0x32 }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/entry1") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, payload1.size.toLong())
            ex.responseBody.use { it.write(payload1) }
        }
        server.createContext("/entry2") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, payload2.size.toLong())
            ex.responseBody.use { it.write(payload2) }
        }
        server.start()

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val httpCache = controller.cachingOkHttpClient.cache!!
            val directCacheClient = OkHttpClient.Builder().cache(httpCache).build()
            directCacheClient.newCall(Request.Builder().url("$baseUrl/entry1").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val _ = resp.body.bytes()
            }
            directCacheClient.newCall(Request.Builder().url("$baseUrl/entry2").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val _ = resp.body.bytes()
            }
            assertTrue("Expected OkHttp cache to contain entries", httpCache.size() > 0L)

            val coilDiskCache = controller.buildImageLoaderForTesting(ctx).diskCache!!
            coilDiskCache.openEditor("img-1")!!.also { editor ->
                editor.data.toFile().writeBytes(ByteArray(2048) { 0x41 })
                editor.metadata.toFile().writeBytes(ByteArray(64) { 0x42 })
                editor.commit()
            }
            coilDiskCache.openEditor("img-2")!!.also { editor ->
                editor.data.toFile().writeBytes(ByteArray(3072) { 0x43 })
                editor.metadata.toFile().writeBytes(ByteArray(64) { 0x44 })
                editor.commit()
            }
            assertTrue("Expected Coil DiskCache to contain entries", coilDiskCache.size > 0L)

            // Mark only half of the non-journal files stale; open caches must NOT be cleared.
            val httpDataFiles = httpDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }.orEmpty()
            val coilDataFiles = coilDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }.orEmpty()
            assertTrue(httpDataFiles.size >= 2)
            assertTrue(coilDataFiles.size >= 2)
            val _ = httpDataFiles.first().setLastModified(1_000L)
            httpDataFiles.drop(1).forEach { val _ = it.setLastModified(10_000L) }
            val _ = coilDataFiles.first().setLastModified(1_000L)
            coilDataFiles.drop(1).forEach { val _ = it.setLastModified(10_000L) }

            val mixedResult = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertEquals(0, mixedResult.filesRemoved)
            assertEquals(0L, mixedResult.bytesFreed)
            assertTrue("Open OkHttp cache must remain intact when any entry is fresh", httpCache.size() > 0L)
            assertTrue("Open Coil cache must remain intact when any entry is fresh", coilDiskCache.size > 0L)

            // Mark ALL non-journal data files older than cutoff while keeping journal files recent.
            httpDataFiles.forEach { val _ = it.setLastModified(1_000L) }
            coilDataFiles.forEach { val _ = it.setLastModified(1_000L) }
            httpDir.listFiles { f -> f.isFile && (f.name == "journal" || f.name.startsWith("journal.")) }
                .orEmpty()
                .forEach { val _ = it.setLastModified(10_000L) }
            coilDir.listFiles { f -> f.isFile && (f.name == "journal" || f.name.startsWith("journal.")) }
                .orEmpty()
                .forEach { val _ = it.setLastModified(10_000L) }

            val bytesBeforeClear = httpCache.size() + coilDiskCache.size
            val clearedResult = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertTrue("Expected open stale caches to report removed files", clearedResult.filesRemoved > 0)
            assertEquals(bytesBeforeClear, clearedResult.bytesFreed)
            assertEquals(0L, httpCache.size())
            assertEquals(0L, coilDiskCache.size)
        } finally {
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun closedStreamingSweepsPreserveMedia3MetadataFilesWhileRemovingStaleExoSpans() {
        val cacheRoot = File(tempRoot, "streaming-uid-preserve").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
        val uidFile = File(streamingDir, "0123456789abcdef.uid").apply {
            writeBytes(ByteArray(16) { 0x01 })
            val _ = setLastModified(500L)
        }
        val exiFile = File(streamingDir, "cached_content_index.exi").apply {
            writeBytes(ByteArray(64) { 0x02 })
            val _ = setLastModified(500L)
        }
        val staleExo = File(streamingDir, "1.0.1000.v3.exo").apply {
            writeBytes(ByteArray(3072) { 0x11 })
            val _ = setLastModified(1_000L)
        }
        val freshExo = File(streamingDir, "2.0.10000.v3.exo").apply {
            writeBytes(ByteArray(2048) { 0x22 })
            val _ = setLastModified(10_000L)
        }
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
            isMediaSessionActive = { false },
        )
        try {
            val metadataBytes = uidFile.length() + exiFile.length()
            // Prime cachedStreamingFallbackBytes.
            assertEquals(metadataBytes + 3072L + 2048L, controller.streamingBytesUsed())

            // Age sweep deletes only stale .exo span, leaving .uid, .exi, and fresh .exo intact.
            val agePurged = controller.purgeStreamingOlderThan(5_000L)
            assertEquals(1, agePurged.filesRemoved)
            assertEquals(3072L, agePurged.bytesFreed)
            assertFalse("Stale .exo span should be removed", staleExo.exists())
            assertTrue("Fresh .exo span must survive age sweep", freshExo.exists())
            assertTrue("Media3 .uid metadata file must survive age sweep", uidFile.exists())
            assertTrue("Media3 .exi metadata file must survive age sweep", exiFile.exists())
            assertEquals(metadataBytes + 2048L, controller.streamingBytesUsed())

            // Byte reclamation deletes remaining .exo span, still preserving .uid and .exi.
            val reclaimed = controller.reclaimStreamingBytes(1_000_000L)
            assertEquals(1, reclaimed.filesRemoved)
            assertEquals(2048L, reclaimed.bytesFreed)
            assertFalse("Remaining .exo span should be reclaimed", freshExo.exists())
            assertTrue("Media3 .uid metadata file must survive byte reclamation", uidFile.exists())
            assertTrue("Media3 .exi metadata file must survive byte reclamation", exiFile.exists())
            assertEquals(metadataBytes, controller.streamingBytesUsed())
        } finally {
            controller.release()
        }
    }

    @Test
    fun purgeDownloadsExtraOlderThanSkipsOpenOkHttpSweepDuringActiveCachedResponseWrite() {
        val appCacheDir = File(tempRoot, "app-cache-okhttp-fence").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "downloads-okhttp-fence").apply { val _ = mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http")
        val ctx = testCacheContext(appCacheDir)

        val stalePayload = ByteArray(2048) { 0x51 }
        val freshPayload = ByteArray(4096) { 0x52 }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stale") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, stalePayload.size.toLong())
            ex.responseBody.use { it.write(stalePayload) }
        }
        server.createContext("/fresh") { ex ->
            ex.responseHeaders.add("Cache-Control", "public, max-age=3600")
            ex.sendResponseHeaders(200, freshPayload.size.toLong())
            ex.responseBody.use { it.write(freshPayload) }
        }
        server.start()

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val httpCache = controller.cachingOkHttpClient.cache!!
            val fencedClient = controller.attachOkHttpCacheInterceptors(
                OkHttpClient.Builder().cache(httpCache),
                httpCache,
            ).build()

            // Seed one stale cached entry and backdate its data files.
            fencedClient.newCall(Request.Builder().url("$baseUrl/stale").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val _ = resp.body.bytes()
            }
            httpDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }
                .orEmpty()
                .forEach { val _ = it.setLastModified(1_000L) }
            val sizeBeforeInflight = httpCache.size()
            assertTrue(sizeBeforeInflight > 0L)

            // Open a fresh cacheable response without draining EOF yet (write handle active).
            fencedClient.newCall(Request.Builder().url("$baseUrl/fresh").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val skipped = controller.purgeDownloadsExtraOlderThan(5_000L)
                assertEquals("Sweep must skip while OkHttp cached write is active", 0, skipped.filesRemoved)
                assertEquals(0L, skipped.bytesFreed)
                assertTrue("Existing cache must not be evicted mid-write", httpCache.size() >= sizeBeforeInflight)
                // Now finish reading body so the fresh entry commits cleanly.
                assertEquals(freshPayload.size, resp.body.bytes().size)
            }
            assertTrue("Newly committed entry must be present in OkHttp cache", httpCache.size() > sizeBeforeInflight)

            // Once no writes are active and all files predate cutoff, open sweep evicts cleanly.
            httpDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }
                .orEmpty()
                .forEach { val _ = it.setLastModified(1_000L) }
            val bytesBeforeClear = httpCache.size()
            val cleared = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertTrue(cleared.filesRemoved > 0)
            assertEquals(bytesBeforeClear, cleared.bytesFreed)
            assertEquals(0L, httpCache.size())
        } finally {
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun purgeDownloadsExtraOlderThanSkipsOpenCoilSweepDuringActiveEditorAndSnapshot() {
        val appCacheDir = File(tempRoot, "app-cache-coil-fence").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "downloads-coil-fence").apply { val _ = mkdirs() }
        val coilDir = File(cacheRoot, "downloads_coil")
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val coilDiskCache = controller.buildImageLoaderForTesting(ctx).diskCache!!
            coilDiskCache.openEditor("img-stale")!!.also { editor ->
                editor.data.toFile().writeBytes(ByteArray(2048) { 0x61 })
                editor.metadata.toFile().writeBytes(ByteArray(64) { 0x62 })
                editor.commit()
            }
            coilDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }
                .orEmpty()
                .forEach { val _ = it.setLastModified(1_000L) }
            val sizeBeforeEditor = coilDiskCache.size
            assertTrue(sizeBeforeEditor > 0L)

            // Open an editor and verify sweep yields without evicting while edit is in progress.
            val editor = coilDiskCache.openEditor("img-fresh")!!
            editor.data.toFile().writeBytes(ByteArray(3072) { 0x63 })
            editor.metadata.toFile().writeBytes(ByteArray(64) { 0x64 })
            val skippedDuringEdit = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertEquals(0, skippedDuringEdit.filesRemoved)
            assertEquals(0L, skippedDuringEdit.bytesFreed)
            assertEquals(sizeBeforeEditor, coilDiskCache.size)

            // Transition atomically to snapshot; sweep must still yield while snapshot is open.
            val snapshot = editor.commitAndOpenSnapshot()!!
            try {
                // Even if data files were backdated, active snapshot holds the fence.
                coilDir.listFiles { f -> f.isFile && f.name != "journal" && !f.name.startsWith("journal.") }
                    .orEmpty()
                    .forEach { val _ = it.setLastModified(1_000L) }
                val skippedDuringSnapshot = controller.purgeDownloadsExtraOlderThan(5_000L)
                assertEquals(0, skippedDuringSnapshot.filesRemoved)
                assertEquals(0L, skippedDuringSnapshot.bytesFreed)
                assertTrue(coilDiskCache.size > sizeBeforeEditor)
            } finally {
                snapshot.close()
            }

            // After snapshot closes and all files predate cutoff, sweep evicts cleanly.
            val bytesBeforeClear = coilDiskCache.size
            val cleared = controller.purgeDownloadsExtraOlderThan(5_000L)
            assertTrue(cleared.filesRemoved > 0)
            assertEquals(bytesBeforeClear, cleared.bytesFreed)
            assertEquals(0L, coilDiskCache.size)
        } finally {
            controller.release()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun clearStreamingCacheRunsOffLockWithoutBlockingFastReadersOrPolicyUpdates() {
        val cacheRoot = File(tempRoot, "off-lock-clear-streaming").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
        File(streamingDir, "0001.uid").writeBytes(ByteArray(16) { 0x10 })
        File(streamingDir, "seg.exo").writeBytes(ByteArray(4096) { 0x11 })

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        val deleteEntered = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        var stagedTrashDir: File? = null
        controller.simpleCacheDeleteAction = { dir ->
            stagedTrashDir = dir
            deleteEntered.countDown()
            val _ = releaseDelete.await(5, TimeUnit.SECONDS)
        }

        val clearThread = Thread {
            controller.clearStreamingCache()
        }
        try {
            clearThread.start()
            assertTrue(
                "clearStreamingCache must enter simpleCacheDeleteAction",
                deleteEntered.await(5, TimeUnit.SECONDS),
            )

            // Fast state reads, policy updates, and media factory creation must not block behind stalled disk delete.
            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://127.0.0.1:9000",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            assertEquals(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY, controller.currentImageHostPolicy())
            controller.updateImageHostPolicy(localPolicy)
            assertEquals(localPolicy, controller.currentImageHostPolicy())
            assertEquals(0L, controller.streamingBytesUsed())
            assertNotNull(controller.buildMediaDataSourceFactory("TestAgent"))
        } finally {
            releaseDelete.countDown()
            clearThread.join(5_000L)
            controller.release()
        }

        assertFalse("clearStreamingCache thread must finish cleanly", clearThread.isAlive)
        assertNotNull("Expected streaming directory to be staged to trash", stagedTrashDir)
        assertFalse("Staged trash directory must be deleted", stagedTrashDir!!.exists())
        assertEquals(0L, controller.streamingBytesUsed())
    }

    @Test
    fun deleteStreamingDirectoryOnInactiveGridRunsOffLockWithoutBlockingActivePlaybackOrDownloads() {
        val activeRoot = File(tempRoot, "off-lock-active-grid").apply { val _ = mkdirs() }
        val activeStreamingDir = File(activeRoot, "streaming").apply { val _ = mkdirs() }
        File(activeStreamingDir, "active.exo").writeBytes(ByteArray(2048) { 0x01 })

        val inactiveStreamingDir = File(tempRoot, "off-lock-inactive-grid/streaming").apply { val _ = mkdirs() }
        val inactiveFile = File(inactiveStreamingDir, "inactive.exo").apply { writeBytes(ByteArray(4096) { 0x02 }) }

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = activeRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val deleteEntered = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        controller.simpleCacheDeleteAction = { _ ->
            deleteEntered.countDown()
            val _ = releaseDelete.await(5, TimeUnit.SECONDS)
        }

        val deleteThread = Thread {
            controller.deleteStreamingDirectory(inactiveStreamingDir)
        }
        try {
            deleteThread.start()
            assertTrue(
                "deleteStreamingDirectory must enter simpleCacheDeleteAction",
                deleteEntered.await(5, TimeUnit.SECONDS),
            )

            // Active playback setup, policy reads, streaming byte queries, and downloads cache clear must not block.
            assertEquals(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY, controller.currentImageHostPolicy())
            assertEquals(2048L, controller.streamingBytesUsed())
            assertNotNull(controller.buildMediaDataSourceFactory("TestAgent"))
            controller.clearDownloadsExtraCache()
        } finally {
            releaseDelete.countDown()
            deleteThread.join(5_000L)
            controller.release()
        }

        assertFalse("deleteStreamingDirectory thread must finish cleanly", deleteThread.isAlive)
        assertFalse("Inactive streaming file must be deleted", inactiveFile.exists())
    }

    @Test
    fun clearDownloadsExtraCacheRunsOffLockWithoutBlockingStreamingOrPolicyReads() {
        val appCacheDir = File(tempRoot, "off-lock-dl-app-cache").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "off-lock-dl-root").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        File(File(cacheRoot, "downloads_http"), "cached.bin").writeBytes(ByteArray(2048) { 0x33 })
        File(File(cacheRoot, "downloads_coil"), "tile.bin").writeBytes(ByteArray(2048) { 0x44 })

        val deleteEntered = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val defaultDelete = controller.directoryDeleteAction
        controller.directoryDeleteAction = { dir ->
            if (dir.name.startsWith(".downloads_http_trash_")) {
                deleteEntered.countDown()
                val _ = releaseDelete.await(5, TimeUnit.SECONDS)
            }
            defaultDelete(dir)
        }

        val clearThread = Thread {
            controller.clearDownloadsExtraCache()
        }
        try {
            clearThread.start()
            assertTrue(
                "clearDownloadsExtraCache must enter directoryDeleteAction for staged trash",
                deleteEntered.await(5, TimeUnit.SECONDS),
            )

            assertEquals(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY, controller.currentImageHostPolicy())
            assertEquals(0L, controller.streamingBytesUsed())
            assertNotNull(controller.buildMediaDataSourceFactory("TestAgent"))
        } finally {
            releaseDelete.countDown()
            clearThread.join(5_000L)
            controller.release()
        }

        assertFalse("clearDownloadsExtraCache thread must finish cleanly", clearThread.isAlive)
        assertEquals(0L, controller.downloadsExtraBytesUsed())
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun clearDownloadsExtraCacheSwapsSingletonImageLoaderBeforeOffLockDiskShutdown() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "teardown-swap-app-cache").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "teardown-swap-root").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        controller.installCoilImageLoader()
        val initialLoader = SingletonImageLoader.get(ctx)
        assertNotNull("Initial loader must have a disk cache", initialLoader.diskCache)

        val events = CopyOnWriteArrayList<String>()
        val shutdownLoaders = CopyOnWriteArrayList<ImageLoader>()
        val renameEntered = CountDownLatch(1)
        val releaseRename = CountDownLatch(1)
        var loaderDuringInitialShutdown: ImageLoader? = null
        var loaderDuringDiskTeardown: ImageLoader? = null

        val defaultShutdown = controller.coilImageLoaderShutdownAction
        controller.coilImageLoaderShutdownAction = { loader ->
            val _ = shutdownLoaders.add(loader)
            if (loader === initialLoader) {
                loaderDuringInitialShutdown = SingletonImageLoader.get(ctx)
                val _ = events.add("shutdown_initial_loader")
            } else {
                val _ = events.add("shutdown_temp_loader")
            }
            defaultShutdown(loader)
        }
        val defaultRename = controller.directoryRenameAction
        controller.directoryRenameAction = { source, target ->
            if (source.name == "downloads_coil") {
                val _ = events.add("rename_coil_dir")
                loaderDuringDiskTeardown = SingletonImageLoader.get(ctx)
                renameEntered.countDown()
                val _ = releaseRename.await(5, TimeUnit.SECONDS)
            }
            defaultRename(source, target)
        }

        val clearThread = Thread {
            controller.clearDownloadsExtraCache()
        }
        try {
            clearThread.start()
            assertTrue(
                "clearDownloadsExtraCache must stage downloads_coil directory",
                renameEntered.await(5, TimeUnit.SECONDS),
            )
            assertNotSame(
                "SingletonImageLoader must swap away from initial loader before off-lock disk teardown",
                initialLoader,
                loaderDuringDiskTeardown,
            )
            assertNull(
                "Temporary loader during off-lock disk teardown must be diskless",
                loaderDuringDiskTeardown?.diskCache,
            )
            releaseRename.countDown()
            clearThread.join(5_000L)
            controller.coilImageLoaderShutdownAction = defaultShutdown
            controller.directoryRenameAction = defaultRename

            assertFalse("clearDownloadsExtraCache thread must finish cleanly", clearThread.isAlive)
            assertNotNull("Expected initial loader shutdown to observe swapped SingletonImageLoader", loaderDuringInitialShutdown)
            assertNotSame(
                "SingletonImageLoader must already be swapped before shutting down initial loader",
                initialLoader,
                loaderDuringInitialShutdown,
            )
            assertNull(
                "Temporary loader observed during initial loader shutdown must be diskless",
                loaderDuringInitialShutdown?.diskCache,
            )
            assertEquals(
                "Initial loader must shut down before off-lock disk teardown, followed by temp loader after reinstall",
                listOf("shutdown_initial_loader", "rename_coil_dir", "shutdown_temp_loader"),
                events.toList(),
            )
            assertEquals(
                "Initial loader must be shut down exactly once",
                1,
                shutdownLoaders.count { it === initialLoader },
            )
            assertEquals(
                "Temporary diskless loader must be shut down after reinstall",
                1,
                shutdownLoaders.count { it === loaderDuringDiskTeardown },
            )

            val finalLoader = SingletonImageLoader.get(ctx)
            assertNotSame(initialLoader, finalLoader)
            assertNotSame(loaderDuringDiskTeardown, finalLoader)
            assertNotNull("Reinstalled SingletonImageLoader must have a disk cache", finalLoader.diskCache)
        } finally {
            releaseRename.countDown()
            clearThread.join(5_000L)
            controller.coilImageLoaderShutdownAction = defaultShutdown
            controller.directoryRenameAction = defaultRename
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun concurrentPolicyAndLimitUpdatesDuringDownloadsClearApplyCleanlyWithoutLeavingDisklessLoader() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "concurrent-updates-app-cache").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "concurrent-updates-root").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        controller.installCoilImageLoader()
        val initialLoader = SingletonImageLoader.get(ctx)
        assertNotNull("Initial loader must have a disk cache", initialLoader.diskCache)

        val renameEntered = CountDownLatch(1)
        val releaseRename = CountDownLatch(1)
        val defaultRename = controller.directoryRenameAction
        controller.directoryRenameAction = { source, target ->
            if (source.name == "downloads_coil") {
                renameEntered.countDown()
                val _ = releaseRename.await(5, TimeUnit.SECONDS)
            }
            defaultRename(source, target)
        }

        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://127.0.0.1:9000",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val updatedMemoryLimitBytes = 10L * 1024L * 1024L
        var tempLoaderBeforeUpdates: ImageLoader? = null
        var tempLoaderAfterUpdates: ImageLoader? = null

        val clearThread = Thread {
            controller.clearDownloadsExtraCache()
        }
        try {
            clearThread.start()
            assertTrue(
                "clearDownloadsExtraCache must pause mid-teardown",
                renameEntered.await(5, TimeUnit.SECONDS),
            )

            tempLoaderBeforeUpdates = SingletonImageLoader.get(ctx)
            assertNull("Temporary loader during teardown must be diskless", tempLoaderBeforeUpdates.diskCache)

            // Concurrent policy and memory limit updates must not block on downloadsMaintenanceLock
            // and must defer loader swaps until reinstall completes.
            controller.updateImageHostPolicy(localPolicy)
            controller.updateCacheLimits(updatedMemoryLimitBytes)

            assertEquals(localPolicy, controller.currentImageHostPolicy())
            assertEquals(updatedMemoryLimitBytes, controller.memoryCacheLimitBytes())
            tempLoaderAfterUpdates = SingletonImageLoader.get(ctx)
            assertSame(
                "Policy and limit updates during teardown must not trigger intermediate loader swaps",
                tempLoaderBeforeUpdates,
                tempLoaderAfterUpdates,
            )

            releaseRename.countDown()
            clearThread.join(5_000L)
            controller.directoryRenameAction = defaultRename

            assertFalse("clearDownloadsExtraCache thread must finish cleanly", clearThread.isAlive)
            assertEquals(localPolicy, controller.currentImageHostPolicy())
            assertEquals(updatedMemoryLimitBytes, controller.memoryCacheLimitBytes())

            val finalLoader = SingletonImageLoader.get(ctx)
            assertNotSame(initialLoader, finalLoader)
            assertNotSame(tempLoaderBeforeUpdates, finalLoader)
            assertNotNull("Final reinstalled loader must retain its disk cache", finalLoader.diskCache)
            assertEquals(
                "Final reinstalled loader must pick up the updated memory cache ceiling",
                updatedMemoryLimitBytes,
                finalLoader.memoryCache?.maxSize,
            )
        } finally {
            releaseRename.countDown()
            clearThread.join(5_000L)
            controller.directoryRenameAction = defaultRename
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun reconfigureSerializesAgainstClearDownloadsExtraCache() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "reconfigure-serialize-app-cache").apply { val _ = mkdirs() }
        val initialRoot = File(tempRoot, "reconfigure-serialize-root-a").apply { val _ = mkdirs() }
        val nextRoot = File(tempRoot, "reconfigure-serialize-root-b").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = initialRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        controller.installCoilImageLoader()
        val initialLoader = SingletonImageLoader.get(ctx)
        assertNotNull(initialLoader.diskCache)

        val renameEntered = CountDownLatch(1)
        val releaseRename = CountDownLatch(1)
        val defaultRename = controller.directoryRenameAction
        controller.directoryRenameAction = { source, target ->
            if (source.name == "downloads_coil") {
                renameEntered.countDown()
                val _ = releaseRename.await(5, TimeUnit.SECONDS)
            }
            defaultRename(source, target)
        }

        val reconfigureStarted = CountDownLatch(1)
        val reconfigureFinished = CountDownLatch(1)

        val clearThread = Thread {
            controller.clearDownloadsExtraCache()
        }
        val reconfigureThread = Thread {
            reconfigureStarted.countDown()
            controller.reconfigure(
                newRootDir = nextRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 16L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            reconfigureFinished.countDown()
        }
        try {
            clearThread.start()
            assertTrue(
                "clearDownloadsExtraCache must enter downloads_coil staging",
                renameEntered.await(5, TimeUnit.SECONDS),
            )

            reconfigureThread.start()
            assertTrue(
                "reconfigure thread must start",
                reconfigureStarted.await(5, TimeUnit.SECONDS),
            )
            assertFalse(
                "reconfigure must wait for active clearDownloadsExtraCache to release downloadsMaintenanceLock",
                reconfigureFinished.await(150, TimeUnit.MILLISECONDS),
            )
            assertEquals(
                "Root dir must not change while clearDownloadsExtraCache holds downloadsMaintenanceLock",
                initialRoot.absolutePath,
                controller.currentRootDir().absolutePath,
            )

            releaseRename.countDown()
            clearThread.join(5_000L)
            reconfigureThread.join(5_000L)
            controller.directoryRenameAction = defaultRename

            assertFalse("clearDownloadsExtraCache thread must finish cleanly", clearThread.isAlive)
            assertFalse("reconfigure thread must finish cleanly", reconfigureThread.isAlive)
            assertEquals(0L, reconfigureFinished.count)
            assertEquals(nextRoot.absolutePath, controller.currentRootDir().absolutePath)
            val finalLoader = SingletonImageLoader.get(ctx)
            assertNotNull("Loader after serialized reconfigure must have a disk cache", finalLoader.diskCache)
            assertEquals(
                File(nextRoot, "downloads_coil").absolutePath,
                finalLoader.diskCache?.directory?.toFile()?.absolutePath,
            )
        } finally {
            releaseRename.countDown()
            clearThread.join(5_000L)
            reconfigureThread.join(5_000L)
            controller.directoryRenameAction = defaultRename
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun latePolicyAndLimitUpdatesAfterReleaseDoNotReinstallLoader() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "release-late-updates-app-cache").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "release-late-updates-root").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        controller.installCoilImageLoader()
        val initialLoader = SingletonImageLoader.get(ctx)
        assertNotNull("Initial loader must have a disk cache", initialLoader.diskCache)

        controller.release()

        val loaderAfterRelease = SingletonImageLoader.get(ctx)
        assertNotSame("release() must swap SingletonImageLoader away from the closing disk cache", initialLoader, loaderAfterRelease)
        assertNull("Loader installed on release() must be diskless", loaderAfterRelease.diskCache)

        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://127.0.0.1:9000",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        controller.updateImageHostPolicy(localPolicy)
        controller.updateCacheLimits(10L * 1024L * 1024L)

        assertSame(
            "Late policy and limit updates after release() must not reinstall a new ImageLoader",
            loaderAfterRelease,
            SingletonImageLoader.get(ctx),
        )
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun clearStreamingCacheFallsBackToInPlaceDeleteOffLockWhenRenameFailsAndUsesUpstreamFallback() {
        val cacheRoot = File(tempRoot, "rename-fallback-streaming").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
        val uidFile = File(streamingDir, "0009.uid").apply { writeBytes(ByteArray(16) { 0x19 }) }
        val exoFile = File(streamingDir, "seg.exo").apply { writeBytes(ByteArray(4096) { 0x29 }) }

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = false,
        )
        val deleteEntered = CountDownLatch(1)
        val releaseDelete = CountDownLatch(1)
        val defaultDelete = controller.directoryDeleteAction
        controller.directoryRenameAction = { _, _ -> false }
        controller.simpleCacheDeleteAction = { _ -> }
        controller.directoryDeleteAction = { dir ->
            deleteEntered.countDown()
            val _ = releaseDelete.await(5, TimeUnit.SECONDS)
            defaultDelete(dir)
        }

        val clearThread = Thread {
            controller.clearStreamingCache()
        }
        try {
            clearThread.start()
            assertTrue(
                "Rename fallback must enter in-place directoryDeleteAction",
                deleteEntered.await(5, TimeUnit.SECONDS),
            )

            // While in-place deletion is running, buildMediaDataSourceFactory must not block and must fall back to direct upstream.
            val factoryDuringDelete = controller.buildMediaDataSourceFactory("TestAgent")
            assertTrue(
                "Expected direct OkHttpDataSource.Factory upstream fallback while in-place delete is active, got ${factoryDuringDelete::class.java.simpleName}",
                factoryDuringDelete is OkHttpDataSource.Factory,
            )
            assertEquals(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY, controller.currentImageHostPolicy())
        } finally {
            releaseDelete.countDown()
            clearThread.join(5_000L)
            controller.release()
        }

        assertFalse("clearStreamingCache thread must finish cleanly", clearThread.isAlive)
        assertFalse("In-place fallback must delete .uid file", uidFile.exists())
        assertFalse("In-place fallback must delete .exo file", exoFile.exists())
        assertEquals(0L, controller.streamingBytesUsed())
    }

    @Test
    fun clearCachesSweepOrphanSiblingTrashDirectories() {
        val appCacheDir = File(tempRoot, "orphan-trash-app-cache").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "orphan-trash-root").apply { val _ = mkdirs() }
        val streamingOrphan = File(cacheRoot, ".streaming_trash_interrupted_1").apply { val _ = mkdirs() }
        File(streamingOrphan, "abcd.uid").writeBytes(ByteArray(16) { 0x01 })
        File(streamingOrphan, "stale.exo").writeBytes(ByteArray(1024) { 0x02 })
        val httpOrphan = File(cacheRoot, ".downloads_http_trash_interrupted_2").apply { val _ = mkdirs() }
        File(httpOrphan, "old.bin").writeBytes(ByteArray(512) { 0x03 })
        val coilOrphan = File(cacheRoot, ".downloads_coil_trash_interrupted_3").apply { val _ = mkdirs() }
        File(coilOrphan, "old-tile.bin").writeBytes(ByteArray(512) { 0x04 })

        val controller = StreamingCacheController(
            context = testCacheContext(appCacheDir),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val simpleDeleteTargets = CopyOnWriteArrayList<File>()
        controller.simpleCacheDeleteAction = { dir ->
            val _ = simpleDeleteTargets.add(dir.canonicalFile)
        }
        try {
            controller.clearStreamingCache()
            assertFalse("Orphan streaming trash dir must be swept", streamingOrphan.exists())
            assertTrue(
                "Orphan streaming trash dir with .uid must run simpleCacheDeleteAction",
                simpleDeleteTargets.contains(streamingOrphan.canonicalFile),
            )

            controller.clearDownloadsExtraCache()
            assertFalse("Orphan HTTP trash dir must be swept", httpOrphan.exists())
            assertFalse("Orphan Coil trash dir must be swept", coilOrphan.exists())
        } finally {
            controller.release()
        }
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun coilImageLoaderShutdownRunsOffLockDuringPolicyUpdate() {
        SingletonImageLoader.reset()
        val appCacheDir = File(tempRoot, "off-lock-coil-shutdown-app").apply { val _ = mkdirs() }
        val cacheRoot = File(tempRoot, "off-lock-coil-shutdown-root").apply { val _ = mkdirs() }
        val ctx = testCacheContext(appCacheDir)

        val controller = StreamingCacheController(
            context = ctx,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val shutdownEntered = CountDownLatch(1)
        val releaseShutdown = CountDownLatch(1)
        val defaultShutdown = controller.coilImageLoaderShutdownAction
        controller.coilImageLoaderShutdownAction = { loader ->
            shutdownEntered.countDown()
            val _ = releaseShutdown.await(5, TimeUnit.SECONDS)
            defaultShutdown(loader)
        }

        controller.installCoilImageLoader()
        val _ = SingletonImageLoader.get(ctx)

        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://127.0.0.1:9000",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val updateThread = Thread {
            controller.updateImageHostPolicy(localPolicy)
        }
        try {
            updateThread.start()
            assertTrue(
                "updateImageHostPolicy must invoke coilImageLoaderShutdownAction",
                shutdownEntered.await(5, TimeUnit.SECONDS),
            )

            // Fast state readers must not block while previous Coil ImageLoader shuts down.
            assertEquals(localPolicy, controller.currentImageHostPolicy())
            assertEquals(0L, controller.streamingBytesUsed())
        } finally {
            releaseShutdown.countDown()
            updateThread.join(5_000L)
            controller.coilImageLoaderShutdownAction = defaultShutdown
            controller.release()
        }

        assertFalse("updateImageHostPolicy thread must finish cleanly", updateThread.isAlive)
    }
}
