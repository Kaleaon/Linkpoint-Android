package app.linkpoint.viewer.update

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.resolveLocalBakedTextureData
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.net.CoilImageHttpGuard
import app.linkpoint.viewer.net.awaitPendingHttpPoolEvictionsForTesting
import app.linkpoint.viewer.net.evictConnectionPoolOffMainThread
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateAndViewerHostTrimMemoryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
    }

    private fun startReleaseServer(): Pair<HttpServer, String> {
        val body = """
            {
              "tag_name": "v2.0.0.999",
              "name": "Linkpoint 2.0.0.999",
              "body": "Test release",
              "html_url": "https://github.com/Kaleaon/Linkpoint-Android/releases/tag/v2.0.0.999",
              "assets": []
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/latest") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        return server to "http://127.0.0.1:${server.address.port}"
    }

    @Test
    fun updateCheckerAndControllerTrimMemoryEvictIdleConnections() = runTest {
        val (server, baseUrl) = startReleaseServer()
        val pool = ConnectionPool(5, 5, TimeUnit.MINUTES)
        val baseClient = OkHttpClient.Builder().connectionPool(pool).build()
        val checker = UpdateChecker(
            client = baseClient,
            latestUrl = "$baseUrl/latest",
            versionName = "2.0.0.1",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            allowedApiHosts = setOf("127.0.0.1"),
            requireHttps = false,
        )
        val sp = app.getSharedPreferences("update_trim_memory_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val controller = UpdateController(
            app = app,
            prefs = Prefs(sp),
            scope = backgroundScope,
            checker = checker,
        )
        try {
            // Direct UpdateChecker.evictIdleConnections()
            assertNotNull(checker.fetchLatest())
            assertTrue("Expected idle connection after fetchLatest()", pool.idleConnectionCount() >= 1)
            checker.evictIdleConnections()
            awaitPendingHttpPoolEvictionsForTesting()
            assertEquals("evictIdleConnections() must evict idle sockets", 0, pool.idleConnectionCount())

            // UpdateController.trimMemory(tier) across all tiers
            for (tier in MemoryTrimTier.entries) {
                assertNotNull(checker.fetchLatest())
                assertTrue("Expected idle connection before trimMemory($tier)", pool.idleConnectionCount() >= 1)
                controller.trimMemory(tier)
                awaitPendingHttpPoolEvictionsForTesting()
                assertEquals(
                    "UpdateController.trimMemory($tier) must evict idle sockets",
                    0,
                    pool.idleConnectionCount(),
                )
            }
        } finally {
            server.stop(0)
            baseClient.dispatcher.executorService.shutdown()
            pool.evictAll()
        }
    }

    @Test
    fun evictConnectionPoolOffMainThreadDispatchesToIoWhenCalledOnMainThread() {
        val mainThread = Thread.currentThread()
        val dispatched = AtomicBoolean(false)
        val ranOffMainThread = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-pool-evict-worker").apply { isDaemon = true }
        }
        val trackingIoDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                dispatched.set(true)
                worker.execute {
                    ranOffMainThread.set(Thread.currentThread() !== mainThread)
                    try {
                        block.run()
                    } finally {
                        latch.countDown()
                    }
                }
            }
        }
        val pool = ConnectionPool(5, 5, TimeUnit.MINUTES)
        try {
            evictConnectionPoolOffMainThread(pool, ioDispatcher = trackingIoDispatcher)
            assertTrue("Main-thread pool eviction must dispatch via ioDispatcher", dispatched.get())
            assertTrue("Timed out waiting for off-main-thread eviction", latch.await(2, TimeUnit.SECONDS))
            assertTrue("Pool eviction must execute on a non-main worker thread", ranOffMainThread.get())
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun viewerHostTrimMemoryEvictsHttpAndStreamingPoolsWithoutInitializingUpdatesDelegate() {
        val (server, baseUrl) = startReleaseServer()
        val httpEvictCalls = AtomicInteger(0)
        val spyHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))

            override fun evictIdleConnections() {
                val _ = httpEvictCalls.incrementAndGet()
            }
        }
        val sp = app.getSharedPreferences("viewer_host_trim_http_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(
            app = app,
            prefs = Prefs(sp),
            httpOverride = spyHttp,
        ).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        try {
            assertFalse("updatesDelegate must start uninitialized", host.updatesDelegate.isInitialized())

            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = baseUrl,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            host.streamingCache.updateImageHostPolicy(localPolicy)
            host.streamingCache.imageOkHttpClient
                .newCall(Request.Builder().url("$baseUrl/latest").build())
                .execute()
                .use { response ->
                    assertEquals(200, response.code)
                    val _ = response.body.bytes()
                }
            assertTrue(
                "Expected idle image connection before ViewerHost.trimMemory",
                host.streamingCache.imageOkHttpClient.connectionPool.idleConnectionCount() >= 1,
            )

            host.trimMemory(MemoryTrimTier.NORMAL)

            assertEquals(
                "ViewerHost.trimMemory must invoke evictAllHttpIdleConnections()",
                1,
                httpEvictCalls.get(),
            )
            runBlocking { StreamingCacheController.awaitPendingTrimPoolEvictionsForTesting() }
            assertEquals(
                "ViewerHost.trimMemory must evict idle streamingCache image connections",
                0,
                host.streamingCache.imageOkHttpClient.connectionPool.idleConnectionCount(),
            )
            assertFalse(
                "ViewerHost.trimMemory must not prematurely initialize updatesDelegate",
                host.updatesDelegate.isInitialized(),
            )

            // Once updatesDelegate is initialized, trimMemory trims it safely as well.
            val _ = host.updates
            assertTrue(host.updatesDelegate.isInitialized())
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(2, httpEvictCalls.get())
        } finally {
            server.stop(0)
            host.streamingCache.release()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedLegacyBakeEntry(
        session: ViewerSession,
        bakeIndex: Int,
        assetId: UUID,
        hashId: UUID,
    ): Pair<Map<Int, UUID>, Map<Int, UUID>> {
        val appearanceStateField = ViewerSession::class.java.getDeclaredField("appearanceState")
        appearanceStateField.isAccessible = true
        val appearanceState = requireNotNull(appearanceStateField.get(session))
        val cacheField = appearanceState.javaClass.getDeclaredField("legacyBakeCache")
        cacheField.isAccessible = true
        val cache = requireNotNull(cacheField.get(appearanceState))
        val lockField = cache.javaClass.getDeclaredField("lock")
        lockField.isAccessible = true
        val lock = requireNotNull(lockField.get(cache))
        val bakedField = cache.javaClass.getDeclaredField("bakedTextures")
        bakedField.isAccessible = true
        val bakedTextures = bakedField.get(cache) as MutableMap<Int, UUID>
        val hashesField = cache.javaClass.getDeclaredField("bakeCacheHashes")
        hashesField.isAccessible = true
        val bakeCacheHashes = hashesField.get(cache) as MutableMap<Int, UUID>
        val rgbaField = cache.javaClass.getDeclaredField("localBakedRgba")
        rgbaField.isAccessible = true
        val localBakedRgba = rgbaField.get(cache) as MutableMap<UUID, TextureData>
        synchronized(lock) {
            bakedTextures[bakeIndex] = assetId
            bakeCacheHashes[bakeIndex] = hashId
            localBakedRgba[assetId] = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 255.toByte() }),
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = 4,
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = true,
            )
        }
        return bakedTextures to bakeCacheHashes
    }

    @Test
    fun viewerHostTrimMemoryClearsLegacyBakeRgbaAcrossAllTiersWhilePreservingMetadata() {
        val spyHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }
        val sp = app.getSharedPreferences("viewer_host_trim_legacy_bake_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(
            app = app,
            prefs = Prefs(sp),
            httpOverride = spyHttp,
        ).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        try {
            for (tier in MemoryTrimTier.entries) {
                val assetId = UUID.randomUUID()
                val hashId = UUID.randomUUID()
                val (bakedTextures, bakeCacheHashes) = seedLegacyBakeEntry(
                    session = host.session,
                    bakeIndex = BakedTextureLayer.HEAD.bakeIndex,
                    assetId = assetId,
                    hashId = hashId,
                )
                assertNotNull(
                    "Expected local baked RGBA before trimMemory($tier)",
                    host.session.resolveLocalBakedTextureData(assetId),
                )

                host.trimMemory(tier)

                assertNull(
                    "ViewerHost.trimMemory($tier) must clear LegacyBakeCache RGBA buffers",
                    host.session.resolveLocalBakedTextureData(assetId),
                )
                assertEquals(
                    "ViewerHost.trimMemory($tier) must preserve bakedTextures metadata",
                    assetId,
                    bakedTextures[BakedTextureLayer.HEAD.bakeIndex],
                )
                assertEquals(
                    "ViewerHost.trimMemory($tier) must preserve bakeCacheHashes metadata",
                    hashId,
                    bakeCacheHashes[BakedTextureLayer.HEAD.bakeIndex],
                )
            }
        } finally {
            host.streamingCache.release()
        }
    }
}
