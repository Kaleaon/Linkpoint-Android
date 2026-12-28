package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.net.BlockedMediaTargetException
import app.linkpoint.viewer.net.CoilImageHttpGuard
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class StreamingCacheControllerCoilPolicyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempRoot: File
    private lateinit var appContext: Context

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-coil-policy-robo").toFile()
        appContext = ApplicationProvider.getApplicationContext()
    }

    @OptIn(DelicateCoilApi::class)
    @After
    fun tearDown() {
        SingletonImageLoader.reset()
        val _ = tempRoot.deleteRecursively()
    }

    @OptIn(DelicateCoilApi::class)
    @Test
    fun updateImageHostPolicyRefreshesInstalledCoilLoaderAndTransitionsStrictToLocalAndBack() {
        SingletonImageLoader.reset()
        val cacheRoot = File(tempRoot, "grid-policy-transition").apply { mkdirs() }

        val tilePayload = ByteArray(128) { 0x5A }
        val tileHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tile") { ex ->
            val _ = tileHits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, tilePayload.size.toLong())
            ex.responseBody.use { it.write(tilePayload) }
        }
        server.start()

        val controller = StreamingCacheController(
            context = appContext,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val shutdownEvents = CopyOnWriteArrayList<Pair<ImageLoader, ImageLoader>>()
        val defaultShutdown = controller.coilImageLoaderShutdownAction
        controller.coilImageLoaderShutdownAction = { loader ->
            val _ = shutdownEvents.add(loader to SingletonImageLoader.get(appContext))
            defaultShutdown(loader)
        }

        fun executeTileRequest(loader: ImageLoader, url: String) = runBlocking {
            val request = ImageRequest.Builder(appContext)
                .data(url)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .decoderFactory { result, _, _ ->
                    Decoder {
                        val bytes = result.source.source().readByteArray()
                        assertEquals(tilePayload.size, bytes.size)
                        DecodeResult(image = ColorImage(), isSampled = false)
                    }
                }
                .build()
            loader.execute(request)
        }

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = baseUrl,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )

            controller.installCoilImageLoader()
            val strictLoader = SingletonImageLoader.get(appContext)

            // 1. Under STRICT_HTTPS_PUBLIC_ONLY, local HTTP fetch is blocked before touching the server.
            val initialResult = executeTileRequest(strictLoader, "$baseUrl/tile?step=1")
            assertTrue("Expected ErrorResult under strict policy, got $initialResult", initialResult is ErrorResult)
            assertTrue(
                "Expected BlockedMediaTargetException under strict policy, got ${(initialResult as ErrorResult).throwable}",
                initialResult.throwable is BlockedMediaTargetException,
            )
            assertEquals("Local server must not be contacted under strict policy", 0, tileHits.get())

            // 2. No-op update with the same policy must not swap or shut down the loader.
            val clientBeforeNoOp = controller.imageOkHttpClient
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            assertSame(clientBeforeNoOp, controller.imageOkHttpClient)
            assertSame(strictLoader, SingletonImageLoader.get(appContext))
            assertTrue("No-op policy update must not shut down the active loader", shutdownEvents.isEmpty())

            // 3. Switching to local HTTP policy swaps SingletonImageLoader, shuts down previous loader, and allows local fetch.
            controller.updateImageHostPolicy(localPolicy)
            val localLoader = SingletonImageLoader.get(appContext)
            assertNotSame(strictLoader, localLoader)
            assertEquals("Previous loader should be shut down on policy change", 1, shutdownEvents.size)
            assertSame(strictLoader, shutdownEvents[0].first)
            assertSame(
                "SingletonImageLoader must already point to localLoader before strictLoader shuts down",
                localLoader,
                shutdownEvents[0].second,
            )

            val localResult = executeTileRequest(localLoader, "$baseUrl/tile?step=2")
            assertTrue("Expected SuccessResult under local HTTP policy, got $localResult", localResult is SuccessResult)
            assertEquals(1, tileHits.get())

            // 4. Switching back to STRICT_HTTPS_PUBLIC_ONLY swaps loader again and blocks local HTTP again.
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            val restoredStrictLoader = SingletonImageLoader.get(appContext)
            assertNotSame(localLoader, restoredStrictLoader)
            assertEquals("Previous local loader should be shut down when returning to strict policy", 2, shutdownEvents.size)
            assertSame(localLoader, shutdownEvents[1].first)
            assertSame(restoredStrictLoader, shutdownEvents[1].second)

            val blockedAgainResult = executeTileRequest(restoredStrictLoader, "$baseUrl/tile?step=3")
            assertTrue("Expected ErrorResult after restoring strict policy, got $blockedAgainResult", blockedAgainResult is ErrorResult)
            assertTrue(
                "Expected BlockedMediaTargetException after restoring strict policy, got ${(blockedAgainResult as ErrorResult).throwable}",
                blockedAgainResult.throwable is BlockedMediaTargetException,
            )
            assertEquals("Local server must not be contacted after returning to strict policy", 1, tileHits.get())
        } finally {
            server.stop(0)
            controller.release()
        }
    }

    @Test
    fun retainedCoilImageLoaderDelegatesDynamicallyAcrossPolicyTransitionsWithoutRebuild() {
        val cacheRoot = File(tempRoot, "grid-retained-loader").apply { mkdirs() }

        val tilePayload = ByteArray(64) { 0x3C }
        val tileHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tile") { ex ->
            val _ = tileHits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, tilePayload.size.toLong())
            ex.responseBody.use { it.write(tilePayload) }
        }
        server.start()

        val controller = StreamingCacheController(
            context = appContext,
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        val retainedLoader = controller.buildImageLoaderForTesting(appContext)

        fun executeTileRequest(url: String) = runBlocking {
            val request = ImageRequest.Builder(appContext)
                .data(url)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .decoderFactory { result, _, _ ->
                    Decoder {
                        val bytes = result.source.source().readByteArray()
                        assertEquals(tilePayload.size, bytes.size)
                        DecodeResult(image = ColorImage(), isSampled = false)
                    }
                }
                .build()
            retainedLoader.execute(request)
        }

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = baseUrl,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )

            // 1. First request initializes Coil's cached Call.Factory under STRICT_HTTPS_PUBLIC_ONLY.
            val strictResult = executeTileRequest("$baseUrl/tile?step=1")
            assertTrue("Expected ErrorResult under strict policy, got $strictResult", strictResult is ErrorResult)
            assertTrue(
                "Expected BlockedMediaTargetException under strict policy, got ${(strictResult as ErrorResult).throwable}",
                strictResult.throwable is BlockedMediaTargetException,
            )
            assertEquals(0, tileHits.get())

            // 2. Updating policy routes subsequent requests on the SAME retained loader through the new client.
            controller.updateImageHostPolicy(localPolicy)
            val localResult = executeTileRequest("$baseUrl/tile?step=2")
            assertTrue("Expected SuccessResult on retained loader after policy switch, got $localResult", localResult is SuccessResult)
            assertEquals(1, tileHits.get())

            // 3. Restoring strict policy blocks subsequent requests on the SAME retained loader again.
            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            val blockedAgainResult = executeTileRequest("$baseUrl/tile?step=3")
            assertTrue("Expected ErrorResult on retained loader after restoring strict policy, got $blockedAgainResult", blockedAgainResult is ErrorResult)
            assertTrue(
                "Expected BlockedMediaTargetException after restoring strict policy, got ${(blockedAgainResult as ErrorResult).throwable}",
                blockedAgainResult.throwable is BlockedMediaTargetException,
            )
            assertEquals(1, tileHits.get())
        } finally {
            retainedLoader.shutdown()
            server.stop(0)
            controller.release()
        }
    }
}
