package app.linkpoint.viewer.data

import android.content.Context
import android.content.ContextWrapper
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.net.CoilImageHttpGuard
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.sun.net.httpserver.HttpServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

class StreamingCacheControllerPoolLifecycleTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-streaming-pool-lifecycle-test").toFile()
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

    private fun startTileServer(): Pair<HttpServer, String> {
        val payload = ByteArray(64) { 0x42 }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tile") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        return server to "http://127.0.0.1:${server.address.port}"
    }

    @Test
    fun updateImageHostPolicyReusesImagePoolAndDispatcherAndEvictsIdleSockets() {
        val cacheRoot = File(tempRoot, "policy-pool-reuse").apply { val _ = mkdirs() }
        val (server, baseUrl) = startTileServer()
        val controller = StreamingCacheController(
            context = testCacheContext(cacheRoot),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            // Preserve strict isolation between ParcelMediaHttpGuard and CoilImageHttpGuard pools/dispatchers.
            assertNotSame(controller.directOkHttpClient.connectionPool, controller.imageOkHttpClient.connectionPool)
            assertNotSame(controller.directOkHttpClient.dispatcher, controller.imageOkHttpClient.dispatcher)

            val initialClient = controller.imageOkHttpClient
            val imagePool = initialClient.connectionPool
            val imageDispatcher = initialClient.dispatcher

            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = baseUrl,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            controller.updateImageHostPolicy(localPolicy)
            val localClient = controller.imageOkHttpClient
            assertNotSame(initialClient, localClient)
            assertSame(imagePool, localClient.connectionPool)
            assertSame(imageDispatcher, localClient.dispatcher)

            // Populate an idle keep-alive socket under the local policy.
            localClient.newCall(Request.Builder().url("$baseUrl/tile").build()).execute().use { response ->
                assertEquals(200, response.code)
                val _ = response.body.bytes()
            }
            assertTrue(
                "Expected at least 1 idle image connection after keep-alive fetch",
                imagePool.idleConnectionCount() >= 1,
            )

            // No-op policy update must not swap client or evict idle sockets.
            controller.updateImageHostPolicy(localPolicy)
            assertSame(localClient, controller.imageOkHttpClient)
            assertTrue(
                "No-op policy update should preserve idle image connections",
                imagePool.idleConnectionCount() >= 1,
            )

            // Switching back to strict policy rebuilds the client, reuses pool/dispatcher, and evicts idle sockets.
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            val restoredClient = controller.imageOkHttpClient
            assertNotSame(localClient, restoredClient)
            assertSame(imagePool, restoredClient.connectionPool)
            assertSame(imageDispatcher, restoredClient.dispatcher)
            assertEquals(
                "Policy change must evict idle sockets from the previous policy",
                0,
                imagePool.idleConnectionCount(),
            )
        } finally {
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun trimMemoryEvictsIdleConnectionsWithoutShuttingDownDispatchers() {
        val cacheRoot = File(tempRoot, "trim-memory").apply { val _ = mkdirs() }
        val (server, baseUrl) = startTileServer()
        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = baseUrl,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val controller = StreamingCacheController(
            context = testCacheContext(cacheRoot),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
            initialImageHostPolicy = localPolicy,
        )
        try {
            for (tier in MemoryTrimTier.entries) {
                controller.imageOkHttpClient.newCall(Request.Builder().url("$baseUrl/tile").build()).execute().use { response ->
                    assertEquals(200, response.code)
                    val _ = response.body.bytes()
                }
                assertTrue(
                    "Expected idle image connection before trimMemory($tier)",
                    controller.imageOkHttpClient.connectionPool.idleConnectionCount() >= 1,
                )

                controller.trimMemory(tier)

                assertEquals(
                    "trimMemory($tier) must evict idle image connections",
                    0,
                    controller.imageOkHttpClient.connectionPool.idleConnectionCount(),
                )
                assertEquals(
                    "trimMemory($tier) must leave direct pool with zero idle connections",
                    0,
                    controller.directOkHttpClient.connectionPool.idleConnectionCount(),
                )
                assertFalse(
                    "trimMemory($tier) must not shut down direct dispatcher",
                    controller.directOkHttpClient.dispatcher.executorService.isShutdown,
                )
                assertFalse(
                    "trimMemory($tier) must not shut down image dispatcher",
                    controller.imageOkHttpClient.dispatcher.executorService.isShutdown,
                )
            }
        } finally {
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun releaseEvictsIdleConnectionsAndShutsDownBothClientDispatchers() {
        val cacheRoot = File(tempRoot, "release-teardown").apply { val _ = mkdirs() }
        val (server, baseUrl) = startTileServer()
        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = baseUrl,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val controller = StreamingCacheController(
            context = testCacheContext(cacheRoot),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
            initialImageHostPolicy = localPolicy,
        )
        try {
            controller.imageOkHttpClient.newCall(Request.Builder().url("$baseUrl/tile").build()).execute().use { response ->
                assertEquals(200, response.code)
                val _ = response.body.bytes()
            }
            assertTrue(
                "Expected idle image connection before release()",
                controller.imageOkHttpClient.connectionPool.idleConnectionCount() >= 1,
            )

            controller.release()

            assertEquals(0, controller.imageOkHttpClient.connectionPool.idleConnectionCount())
            assertEquals(0, controller.directOkHttpClient.connectionPool.idleConnectionCount())
            assertTrue(
                "release() must shut down directOkHttpClient dispatcher executor",
                controller.directOkHttpClient.dispatcher.executorService.isShutdown,
            )
            assertTrue(
                "release() must shut down imageOkHttpClient dispatcher executor",
                controller.imageOkHttpClient.dispatcher.executorService.isShutdown,
            )
        } finally {
            server.stop(0)
            controller.release()
        }
    }
}
