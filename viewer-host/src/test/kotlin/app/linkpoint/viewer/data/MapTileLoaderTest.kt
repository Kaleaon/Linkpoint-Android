package app.linkpoint.viewer.data

import android.graphics.Bitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MapTileLoaderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-map-tile-loader-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    private fun fakeBitmap(): Bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

    private fun testPngBytes(): ByteArray = MapTiles.encodePng(
        width = 16,
        height = 16,
        argb = IntArray(16 * 16) { 0xFF3A5A46.toInt() },
    )

    @Test
    fun okHttpViewerHttpFetchesLocalTilesUnderAllowLocalAndBlocksUnderPublicOnly() = runBlocking {
        val tileBytes = testPngBytes()
        val serverHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/map/") { ex ->
            val _ = serverHits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, tileBytes.size.toLong())
            ex.responseBody.use { it.write(tileBytes) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/map"
            val tileUrl = MapTiles.tileUrl(1000, 1000, baseUrl)!!

            val activePolicy = AtomicReference(EndpointPolicy.PUBLIC_ONLY)
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.dynamic { activePolicy.get() })
            val loader = MapTileLoader(
                http = http,
                bitmapDecoder = { _, _ ->
                    DecodedMapTile(fakeBitmap(), byteSize = 1024L)
                },
            )

            // Under PUBLIC_ONLY, OkHttpViewerHttp blocks loopback before any network hit.
            assertNull(loader.loadTileBytes(tileUrl))
            assertNull(loader.loadBitmap(tileUrl))
            assertEquals("Loopback map server must not be contacted under PUBLIC_ONLY", 0, serverHits.get())

            // Switching the session EndpointPolicy to ALLOW_LOCAL allows LocalGrid tile fetches.
            activePolicy.set(EndpointPolicy.ALLOW_LOCAL)
            val loaded = loader.loadBitmap(tileUrl)
            assertNotNull("Expected map tile bitmap under ALLOW_LOCAL", loaded)
            assertEquals(1, serverHits.get())
            assertSame(loaded, loader.peekMemory(tileUrl))

            // Second fetch hits in-memory LRU cache without another HTTP call.
            val cached = loader.loadBitmap(tileUrl)
            assertSame(loaded, cached)
            assertEquals(1, serverHits.get())

            // ParcelMediaHttpGuard remains strictly public-only and blocks loopback + cleartext SL.
            assertFalse(ParcelMediaHttpGuard.isAllowedParcelMediaUrl(tileUrl))
            assertFalse(ParcelMediaHttpGuard.isAllowedParcelMediaUrl("http://192.168.1.50:8002/map/map-1-1000-1000-objects.jpg"))
            assertFalse(ParcelMediaHttpGuard.isAllowedParcelMediaUrl("http://map.secondlife.com/map-1-1000-1000-objects.jpg"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun enforcesMaxTileResponseBytesCap() = runBlocking {
        val oversized = ByteArray(8192) { 0x5A }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/map/") { ex ->
            ex.sendResponseHeaders(200, oversized.size.toLong())
            ex.responseBody.use { it.write(oversized) }
        }
        server.start()
        try {
            val tileUrl = MapTiles.tileUrl(1000, 1000, "http://127.0.0.1:${server.address.port}/map")!!
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val loader = MapTileLoader(
                http = http,
                maxTileResponseBytes = 1024,
                bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 512L) },
            )

            assertNull(loader.loadTileBytes(tileUrl))
            assertNull(loader.loadBitmap(tileUrl))
            assertEquals(0, loader.memoryEntryCount())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun memoryLruEvictsByEntryCountAndByteBudget() = runBlocking {
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, url.toByteArray())

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val entryBounded = MapTileLoader(
            http = http,
            maxMemoryEntries = 2,
            maxMemoryBytes = 1024L * 1024L,
            bitmapDecoder = { _, _ ->
                DecodedMapTile(fakeBitmap(), byteSize = 100L)
            },
        )
        val a = entryBounded.loadBitmap("https://map.secondlife.com/map-1-1000-1000-objects.jpg")
        val b = entryBounded.loadBitmap("https://map.secondlife.com/map-1-1001-1000-objects.jpg")
        // Touch `a` so `b` becomes least-recently used.
        assertSame(a, entryBounded.peekMemory("https://map.secondlife.com/map-1-1000-1000-objects.jpg"))
        val c = entryBounded.loadBitmap("https://map.secondlife.com/map-1-1002-1000-objects.jpg")

        assertNotNull(a)
        assertNotNull(b)
        assertNotNull(c)
        assertEquals(2, entryBounded.memoryEntryCount())
        assertSame(a, entryBounded.peekMemory("https://map.secondlife.com/map-1-1000-1000-objects.jpg"))
        assertNull(entryBounded.peekMemory("https://map.secondlife.com/map-1-1001-1000-objects.jpg"))
        assertSame(c, entryBounded.peekMemory("https://map.secondlife.com/map-1-1002-1000-objects.jpg"))

        // Byte-budget eviction caps memory even when entry count is below maxMemoryEntries.
        val byteBounded = MapTileLoader(
            http = http,
            maxMemoryEntries = 10,
            maxMemoryBytes = 250L,
            bitmapDecoder = { _, _ ->
                DecodedMapTile(fakeBitmap(), byteSize = 100L)
            },
        )
        val _ = byteBounded.loadBitmap("https://map.secondlife.com/t1.jpg")
        val _ = byteBounded.loadBitmap("https://map.secondlife.com/t2.jpg")
        val _ = byteBounded.loadBitmap("https://map.secondlife.com/t3.jpg")
        assertEquals(2, byteBounded.memoryEntryCount())
        assertEquals(200L, byteBounded.memoryBytesUsed())
        assertNull(byteBounded.peekMemory("https://map.secondlife.com/t1.jpg"))
    }

    @Test
    fun diskCacheServesTilesAfterMemoryClearAndClearsOnGridSwitchAndDownloadsClear() = runBlocking {
        val tileBytes = testPngBytes()
        val serverHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/map/") { ex ->
            val _ = serverHits.incrementAndGet()
            ex.sendResponseHeaders(200, tileBytes.size.toLong())
            ex.responseBody.use { it.write(tileBytes) }
        }
        server.start()

        val cacheBaseRoot = File(tempRoot, "asset-cache").apply { val _ = mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheBaseRoot,
            initialTotalLimitBytes = 128L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = "grid-a",
        )
        try {
            val tileUrl = MapTiles.tileUrl(1000, 1000, "http://127.0.0.1:${server.address.port}/map")!!
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val loader = MapTileLoader(
                http = http,
                diskCacheProvider = manager::activeMapTileDiskCache,
                bitmapDecoder = { bytes, _ ->
                    assertArrayEquals(tileBytes, bytes)
                    DecodedMapTile(fakeBitmap(), byteSize = 1024L)
                },
            )

            // 1. Cold fetch hits HTTP and populates both memory and AssetCacheManager.mapTiles disk cache.
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals(1, serverHits.get())
            assertTrue("Map tile disk cache should record stored bytes", manager.mapTiles.bytesUsed() > 0L)
            assertEquals(
                manager.mapTiles.bytesUsed(),
                manager.overview().buckets.first { it.bucket == CacheBucket.DOWNLOADS }.bytesUsed,
            )

            // 2. Clearing memory only still serves from AssetCacheManager.mapTiles with zero HTTP calls.
            loader.clearMemoryCache()
            assertNull(loader.peekMemory(tileUrl))
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Disk cache hit must avoid repeat HTTP fetch", 1, serverHits.get())

            // 3. Clearing DOWNLOADS bucket + memory forces a fresh HTTP fetch.
            loader.clearMemoryCache()
            manager.clearBucket(CacheBucket.DOWNLOADS)
            assertEquals(0L, manager.mapTiles.bytesUsed())
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Clearing DOWNLOADS bucket must evict persisted map tiles", 2, serverHits.get())

            // 4. Switching grids isolates mapTiles to grid-b and re-indexes grid-a when switching back.
            loader.clearMemoryCache()
            assertTrue(manager.switchGrid("grid-b"))
            assertEquals(0L, manager.mapTiles.bytesUsed())
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Grid switch must isolate map tile disk cache to new grid", 3, serverHits.get())

            loader.clearMemoryCache()
            assertTrue(manager.switchGrid("grid-a"))
            assertTrue("Switching back to grid-a must re-index persisted map tiles", manager.mapTiles.bytesUsed() > 0L)
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Re-indexed grid-a map tile must serve from disk without HTTP fetch", 3, serverHits.get())

            // 5. Disabling DOWNLOADS or dropping quarter share below MIN_DOWNLOAD_CACHE_BYTES disables disk caching.
            loader.clearMemoryCache()
            manager.setBucketEnabled(CacheBucket.DOWNLOADS, false)
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Disabled DOWNLOADS bucket must bypass disk cache", 4, serverHits.get())

            manager.setBucketEnabled(CacheBucket.DOWNLOADS, true)
            manager.setTotalLimitBytes(32L * AssetCacheManager.BYTES_PER_MIB)
            assertTrue(manager.mapTiles.maxBytes() < AssetCacheManager.MIN_DOWNLOAD_CACHE_BYTES)
            loader.clearMemoryCache()
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Quarter share below MIN_DOWNLOAD_CACHE_BYTES must bypass disk cache", 5, serverHits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun clearMemoryCachePreventsInFlightFetchFromPopulatingNewGridCache() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val slowHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                val _ = started.complete(Unit)
                release.await()
                return HttpResponse(200, byteArrayOf(1, 2, 3, 4))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val loader = MapTileLoader(
            http = slowHttp,
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 128L) },
        )
        val url = "https://map.secondlife.com/map-1-1000-1000-objects.jpg"
        val fetchJob = async { loader.loadBitmap(url) }
        started.await()
        loader.clearMemoryCache()
        val _ = release.complete(Unit)
        val _ = fetchJob.await()

        assertNull("Stale in-flight fetch must not populate cache after grid switch clear", loader.peekMemory(url))
        assertEquals(0, loader.memoryEntryCount())
    }

    @Test
    fun clearMemoryCacheAfterDecodeAndBeforePutMemoryRejectsStaleTile() = runBlocking {
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, byteArrayOf(1, 2, 3, 4))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val decodeStarted = CompletableDeferred<Unit>()
        val allowDecodeReturn = CompletableDeferred<Unit>()
        val decodedBitmap = fakeBitmap()
        val loader = MapTileLoader(
            http = http,
            bitmapDecoder = { _, _ ->
                val _ = decodeStarted.complete(Unit)
                runBlocking { allowDecodeReturn.await() }
                DecodedMapTile(decodedBitmap, byteSize = 256L)
            },
        )
        val url = "https://map.secondlife.com/map-1-1000-1000-objects.jpg"

        // 1. Clear memory after HTTP fetch completes and decode finishes, before loadBitmap inserts.
        val loadJob = async { loader.loadBitmap(url) }
        decodeStarted.await()
        val staleGen = loader.currentCacheGeneration()
        loader.clearMemoryCache()
        val _ = allowDecodeReturn.complete(Unit)
        val returned = loadJob.await()

        assertSame("Active caller still receives decoded bitmap on clear race", decodedBitmap, returned)
        assertNull("Post-decode clear must prevent stale tile from entering memory cache", loader.peekMemory(url))
        assertEquals(0, loader.memoryEntryCount())
        assertEquals(0L, loader.memoryBytesUsed())

        // 2. Direct pre-insert race window: putMemory re-checks expectedGeneration under cacheLock.
        loader.putMemory(
            url = url,
            tile = DecodedMapTile(fakeBitmap(), byteSize = 512L),
            expectedGeneration = staleGen,
        )
        assertNull("putMemory must reject stale expectedGeneration", loader.peekMemory(url))
        assertEquals(0, loader.memoryEntryCount())
        assertEquals(0L, loader.memoryBytesUsed())

        // 3. Matching current generation still inserts normally.
        val freshBitmap = fakeBitmap()
        loader.putMemory(
            url = url,
            tile = DecodedMapTile(freshBitmap, byteSize = 512L),
            expectedGeneration = loader.currentCacheGeneration(),
        )
        assertSame(freshBitmap, loader.peekMemory(url))
        assertEquals(1, loader.memoryEntryCount())
        assertEquals(512L, loader.memoryBytesUsed())
    }

    @Test
    fun clearAllClearsDiskBeforeMemoryAndStillClearsMemoryWhenDiskDeletionThrows() = runBlocking {
        val tileBytes = testPngBytes()
        val cacheBaseRoot = File(tempRoot, "map-clear-all-ioe").apply { val _ = mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheBaseRoot,
            initialTotalLimitBytes = 128L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = "grid-a",
        )
        val noNetHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val url = "https://map.secondlife.com/map-1-1000-1000-objects.jpg"
        assertTrue(manager.mapTiles.putImmediate("map_tile:$url", tileBytes))

        val loader = MapTileLoader(
            http = noNetHttp,
            diskCacheProvider = manager::activeMapTileDiskCache,
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 256L) },
        )
        assertNotNull("Tile should load from disk into memory", loader.loadBitmap(url))
        assertNotNull(loader.peekMemory(url))

        // Force DiskByteCache.clear() to throw IOException during file deletion while still
        // emptying its in-memory index and bumping dirGeneration.
        val deleteActionField = app.linkpoint.core.cache.DiskByteCache::class.java.getDeclaredField("deleteFileAction")
        deleteActionField.isAccessible = true
        val originalDeleteAction = deleteActionField.get(manager.mapTiles)
        deleteActionField.set(manager.mapTiles, { _: File -> false })
        var caughtIoException: java.io.IOException? = null
        try {
            loader.clearAll()
        } catch (e: java.io.IOException) {
            caughtIoException = e
        } finally {
            deleteActionField.set(manager.mapTiles, originalDeleteAction)
        }

        assertNotNull("Expected IOException from disk deletion failure to propagate", caughtIoException)
        assertNull("Memory cache must still be cleared in finally block on disk IOException", loader.peekMemory(url))
        assertEquals(0, loader.memoryEntryCount())
        assertNull("Disk cache index must be cleared", manager.mapTiles.get("map_tile:$url"))
    }

    @Test
    fun clearAllPreventsConcurrentLoadBitmapFromRepopulatingMemoryFromPreClearDisk() = runBlocking {
        val tileBytes = testPngBytes()
        val cacheBaseRoot = File(tempRoot, "map-clear-all-concurrent").apply { val _ = mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheBaseRoot,
            initialTotalLimitBytes = 128L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = "grid-a",
        )
        val noNetHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val url = "https://map.secondlife.com/map-1-1001-1002-objects.jpg"
        assertTrue(manager.mapTiles.putImmediate("map_tile:$url", tileBytes))

        val loader = MapTileLoader(
            http = noNetHttp,
            diskCacheProvider = manager::activeMapTileDiskCache,
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 256L) },
        )
        assertNotNull(loader.loadBitmap(url))

        val stopReaders = java.util.concurrent.atomic.AtomicBoolean(false)
        java.util.concurrent.Executors.newFixedThreadPool(4).asCoroutineDispatcher().use { pool ->
            val readers = List(4) {
                async(pool) {
                    while (!stopReaders.get()) {
                        val _ = loader.loadBitmap(url)
                    }
                }
            }
            loader.clearAll()
            stopReaders.set(true)
            readers.forEach { it.await() }
        }

        assertNull("Concurrent loadBitmap during clearAll must not repopulate memory from pre-clear disk bytes", loader.peekMemory(url))
        assertEquals(0, loader.memoryEntryCount())
    }

    @Test
    fun computeInSampleSizeBoundsLargeTiles() {
        assertEquals(1, MapTileLoader.computeInSampleSize(256, 256, 512))
        assertEquals(1, MapTileLoader.computeInSampleSize(512, 512, 512))
        assertEquals(2, MapTileLoader.computeInSampleSize(1024, 1024, 512))
        assertEquals(4, MapTileLoader.computeInSampleSize(2048, 512, 512))
    }

    @Test
    fun updateCacheLimitsEvictsExcessLruEntriesImmediatelyAndSkipsOversizeTiles() = runBlocking {
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, url.toByteArray())

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val observedDimensions = mutableListOf<Int>()
        val loader = MapTileLoader(
            http = http,
            maxMemoryEntries = 8,
            maxMemoryBytes = 1024L,
            maxTileDimensionPx = 512,
            preferRgb565 = false,
            bitmapDecoder = { _, maxDim ->
                observedDimensions += maxDim
                DecodedMapTile(fakeBitmap(), byteSize = 100L)
            },
        )
        val u1 = "https://map.secondlife.com/t1.jpg"
        val u2 = "https://map.secondlife.com/t2.jpg"
        val u3 = "https://map.secondlife.com/t3.jpg"
        val u4 = "https://map.secondlife.com/t4.jpg"

        assertNotNull(loader.loadBitmap(u1))
        assertNotNull(loader.loadBitmap(u2))
        assertNotNull(loader.loadBitmap(u3))
        assertNotNull(loader.loadBitmap(u4))
        // Touch u1 so LRU order becomes u2 (oldest), u3, u4, u1 (newest).
        assertNotNull(loader.peekMemory(u1))
        assertEquals(4, loader.memoryEntryCount())
        assertEquals(400L, loader.memoryBytesUsed())

        // Reducing maxMemoryEntries immediately evicts oldest entries (u2, u3).
        loader.updateCacheLimits(maxMemoryEntries = 2)
        assertEquals(2, loader.maxMemoryEntries)
        assertEquals(2, loader.memoryEntryCount())
        assertEquals(200L, loader.memoryBytesUsed())
        assertNull(loader.peekMemory(u2))
        assertNull(loader.peekMemory(u3))
        assertNotNull(loader.peekMemory(u4))
        assertNotNull(loader.peekMemory(u1))

        // Reducing maxMemoryBytes immediately evicts oldest remaining entry (u4).
        loader.updateCacheLimits(
            maxMemoryBytes = 150L,
            maxTileDimensionPx = MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX,
            preferRgb565 = true,
        )
        assertEquals(150L, loader.maxMemoryBytes)
        assertEquals(MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX, loader.maxTileDimensionPx)
        assertTrue(loader.preferRgb565)
        assertEquals(1, loader.memoryEntryCount())
        assertEquals(100L, loader.memoryBytesUsed())
        assertNull(loader.peekMemory(u4))
        assertNotNull(loader.peekMemory(u1))

        // Oversize tile exceeding the reduced maxMemoryBytes is skipped without throwing.
        val oversizeUrl = "https://map.secondlife.com/oversize.jpg"
        loader.putMemory(
            url = oversizeUrl,
            tile = DecodedMapTile(fakeBitmap(), byteSize = 200L),
            expectedGeneration = loader.currentCacheGeneration(),
        )
        assertNull(loader.peekMemory(oversizeUrl))
        assertEquals(1, loader.memoryEntryCount())
        assertEquals(100L, loader.memoryBytesUsed())

        // Subsequent decode uses the updated maxTileDimensionPx.
        val u5 = "https://map.secondlife.com/t5.jpg"
        assertNotNull(loader.loadBitmap(u5))
        assertEquals(MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX, observedDimensions.last())

        // Invalid non-positive limits are rejected without mutating existing state.
        for (invalidUpdate in listOf<() -> Unit>(
            { loader.updateCacheLimits(maxMemoryEntries = 0) },
            { loader.updateCacheLimits(maxMemoryBytes = 0L) },
            { loader.updateCacheLimits(maxTileDimensionPx = -1) },
        )) {
            var threw = false
            try {
                invalidUpdate()
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for non-positive cache limit", threw)
        }
        assertEquals(2, loader.maxMemoryEntries)
        assertEquals(150L, loader.maxMemoryBytes)
        assertEquals(MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX, loader.maxTileDimensionPx)
    }

    @Test
    fun decodeAndroidMapTileUsesRgb565ByteAccountingForOpaqueTilesAndPreservesAlphaPng() {
        val opaqueBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFF3A5A46.toInt())
        }
        val opaqueJpeg = java.io.ByteArrayOutputStream().use { out ->
            assertTrue(opaqueBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
            out.toByteArray()
        }

        val argbDecoded = MapTileLoader.decodeAndroidMapTile(
            bytes = opaqueJpeg,
            maxDimensionPx = 512,
            preferRgb565 = false,
        )
        assertNotNull(argbDecoded)
        assertEquals(Bitmap.Config.ARGB_8888, argbDecoded!!.bitmap.config)
        assertEquals(16L * 16L * 4L, argbDecoded.byteSize)

        val rgb565Decoded = MapTileLoader.decodeAndroidMapTile(
            bytes = opaqueJpeg,
            maxDimensionPx = 512,
            preferRgb565 = true,
        )
        assertNotNull(rgb565Decoded)
        assertEquals(Bitmap.Config.RGB_565, rgb565Decoded!!.bitmap.config)
        assertEquals(16L * 16L * 2L, rgb565Decoded.byteSize)
        assertEquals(argbDecoded.byteSize / 2L, rgb565Decoded.byteSize)

        // Config-driven byte accounting inspects bitmap.config (so transparent PNGs that Android
        // preserves as ARGB_8888 under preferRgb565=true are accounted at 4 Bpp, not 2 Bpp).
        assertEquals(1L, MapTileLoader.bytesPerPixel(Bitmap.Config.ALPHA_8))
        assertEquals(2L, MapTileLoader.bytesPerPixel(Bitmap.Config.RGB_565))
        assertEquals(4L, MapTileLoader.bytesPerPixel(Bitmap.Config.ARGB_8888))
        assertEquals(8L, MapTileLoader.bytesPerPixel(Bitmap.Config.RGBA_F16))
        assertEquals(4L, MapTileLoader.bytesPerPixel(null))

        val alphaBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0x803A5A46.toInt())
        }
        val alphaPng = java.io.ByteArrayOutputStream().use { out ->
            assertTrue(alphaBitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        val alphaDecoded = MapTileLoader.decodeAndroidMapTile(
            bytes = alphaPng,
            maxDimensionPx = 512,
            preferRgb565 = true,
        )
        assertNotNull(alphaDecoded)
        val expectedAlphaBytes = alphaDecoded!!.bitmap.width.toLong() *
            alphaDecoded.bitmap.height.toLong() *
            MapTileLoader.bytesPerPixel(alphaDecoded.bitmap.config)
        assertEquals(expectedAlphaBytes, alphaDecoded.byteSize)
    }

    @Test
    fun loadTileDistinguishesLoadedNotFoundAndUnavailableWithoutNegativeCaching() = runBlocking {
        val tileBytes = testPngBytes()
        val requestCounts = mutableMapOf<String, Int>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                requestCounts[url] = (requestCounts[url] ?: 0) + 1
                return when {
                    url.endsWith("/ok.jpg") -> HttpResponse(200, tileBytes)
                    url.endsWith("/water.jpg") -> HttpResponse(404, ByteArray(0))
                    url.endsWith("/server-error.jpg") -> HttpResponse(503, ByteArray(0))
                    url.endsWith("/io-error.jpg") -> throw java.io.IOException("simulated network outage")
                    else -> HttpResponse(500, ByteArray(0))
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val cacheBaseRoot = File(tempRoot, "typed-result-cache").apply { val _ = mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheBaseRoot,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = "grid-typed",
        )
        val loader = MapTileLoader(
            http = http,
            diskCacheProvider = manager::activeMapTileDiskCache,
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 512L) },
        )

        val loaded = loader.loadTile("https://map.secondlife.com/ok.jpg")
        assertTrue("Expected HTTP 200 to map to Loaded", loaded is MapTileLoadResult.Loaded)
        assertSame((loaded as MapTileLoadResult.Loaded).bitmap, loader.peekMemory("https://map.secondlife.com/ok.jpg"))

        val notFound = loader.loadTile("https://map.secondlife.com/water.jpg")
        assertEquals(MapTileLoadResult.NotFound, notFound)
        // 404 water tiles must not be negatively cached and remain retryable.
        assertEquals(MapTileLoadResult.NotFound, loader.loadTile("https://map.secondlife.com/water.jpg"))
        assertEquals(2, requestCounts["https://map.secondlife.com/water.jpg"])

        assertEquals(
            MapTileLoadResult.Unavailable,
            loader.loadTile("https://map.secondlife.com/server-error.jpg"),
        )
        assertEquals(
            MapTileLoadResult.Unavailable,
            loader.loadTile("https://map.secondlife.com/io-error.jpg"),
        )
        assertEquals(MapTileLoadResult.Unavailable, loader.loadTile(""))
    }

    @Test
    fun clearAllIncrementsCacheGenerationBeforeClearingDiskCache() = runBlocking {
        val tileBytes = testPngBytes()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, tileBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }

        val cacheBaseRoot = File(tempRoot, "clear-all-order-cache").apply { val _ = mkdirs() }
        val manager = AssetCacheManager(
            initialRootDir = cacheBaseRoot,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = "grid-order",
        )
        var genObservedAtDiskClear: Long? = null
        lateinit var loader: MapTileLoader
        loader = MapTileLoader(
            http = http,
            diskCacheProvider = {
                genObservedAtDiskClear = loader.currentCacheGeneration()
                manager.activeMapTileDiskCache()
            },
            bitmapDecoder = { _, _ -> DecodedMapTile(fakeBitmap(), byteSize = 512L) },
        )

        val tileUrl = "https://map.secondlife.com/map-1-1000-1000-objects.jpg"
        assertTrue(loader.loadTile(tileUrl) is MapTileLoadResult.Loaded)
        assertTrue(manager.mapTiles.bytesUsed() > 0L)

        val genBefore = loader.currentCacheGeneration()
        genObservedAtDiskClear = null
        loader.clearAll()

        assertNotNull("clearAll() must consult diskCacheProvider", genObservedAtDiskClear)
        assertTrue(
            "cacheGeneration must increment before diskCache.clear() (before=$genBefore, during=$genObservedAtDiskClear)",
            genObservedAtDiskClear!! > genBefore,
        )
        assertTrue(
            "clearAll() must also retain post-clear invalidation in finally (during=$genObservedAtDiskClear, after=${loader.currentCacheGeneration()})",
            loader.currentCacheGeneration() > genObservedAtDiskClear!!,
        )
        assertNull(loader.peekMemory(tileUrl))
        assertEquals(0L, manager.mapTiles.bytesUsed())
    }
}
