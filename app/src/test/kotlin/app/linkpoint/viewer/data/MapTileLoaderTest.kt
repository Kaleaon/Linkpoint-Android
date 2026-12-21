package app.linkpoint.viewer.data

import android.content.ContextWrapper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class MapTileLoaderTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-map-tile-loader-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    private class FakeImageBitmap(
        override val width: Int = 256,
        override val height: Int = 256,
        val tag: String = "",
    ) : ImageBitmap {
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: androidx.compose.ui.graphics.colorspace.ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = true
        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int,
        ) = Unit

        override fun prepareToDraw() = Unit
    }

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
                bitmapDecoder = { bytes, _ ->
                    DecodedMapTile(FakeImageBitmap(tag = "size=${bytes.size}"), byteSize = 1024L)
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
                bitmapDecoder = { _, _ -> DecodedMapTile(FakeImageBitmap(), byteSize = 512L) },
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
            bitmapDecoder = { bytes, _ ->
                DecodedMapTile(FakeImageBitmap(tag = bytes.decodeToString()), byteSize = 100L)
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
            bitmapDecoder = { bytes, _ ->
                DecodedMapTile(FakeImageBitmap(tag = bytes.decodeToString()), byteSize = 100L)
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

        val gridARoot = File(tempRoot, "grid-a").apply { val _ = mkdirs() }
        val gridBRoot = File(tempRoot, "grid-b").apply { val _ = mkdirs() }
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = gridARoot,
            initialStreamingLimitBytes = 8L * 1024L * 1024L,
            initialDownloadsLimitBytes = 9L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val tileUrl = MapTiles.tileUrl(1000, 1000, "http://127.0.0.1:${server.address.port}/map")!!
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val loader = MapTileLoader(
                http = http,
                diskCacheProvider = controller::mapTileDiskCache,
                bitmapDecoder = { bytes, _ ->
                    assertArrayEquals(tileBytes, bytes)
                    DecodedMapTile(FakeImageBitmap(tag = "ok"), byteSize = 1024L)
                },
            )

            // 1. Cold fetch hits HTTP and populates both memory and disk cache.
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals(1, serverHits.get())
            assertTrue("Map tile disk cache should record stored bytes", controller.mapTileDiskCache()!!.bytesUsed() > 0L)

            // 2. Clearing memory only still serves from StreamingCacheController's disk cache with zero HTTP calls.
            loader.clearMemoryCache()
            assertNull(loader.peekMemory(tileUrl))
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Disk cache hit must avoid repeat HTTP fetch", 1, serverHits.get())

            // 3. Clearing downloads cache + memory forces a fresh HTTP fetch.
            loader.clearMemoryCache()
            controller.clearDownloadsExtraCache()
            assertEquals(0L, controller.mapTileDiskCache()!!.bytesUsed())
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Clearing downloads cache must evict persisted map tiles", 2, serverHits.get())

            // 4. Switching grids reconfigures StreamingCacheController to grid-b and clears memory cache.
            loader.clearMemoryCache()
            controller.reconfigure(
                newRootDir = gridBRoot,
                newStreamingLimitBytes = 8L * 1024L * 1024L,
                newDownloadsLimitBytes = 9L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            assertEquals(0L, controller.mapTileDiskCache()!!.bytesUsed())
            assertNotNull(loader.loadBitmap(tileUrl))
            assertEquals("Grid switch must isolate map tile disk cache to new grid", 3, serverHits.get())
        } finally {
            controller.release()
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
            bitmapDecoder = { _, _ -> DecodedMapTile(FakeImageBitmap(), byteSize = 128L) },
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
    fun computeInSampleSizeBoundsLargeTiles() {
        assertEquals(1, MapTileLoader.computeInSampleSize(256, 256, 512))
        assertEquals(1, MapTileLoader.computeInSampleSize(512, 512, 512))
        assertEquals(2, MapTileLoader.computeInSampleSize(1024, 1024, 512))
        assertEquals(4, MapTileLoader.computeInSampleSize(2048, 512, 512))
    }
}
