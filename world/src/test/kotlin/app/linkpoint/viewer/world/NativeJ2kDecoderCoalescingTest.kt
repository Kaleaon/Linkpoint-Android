package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.TextureStreamState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class NativeJ2kDecoderCoalescingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @After
    fun tearDown() {
        NativeJ2kDecoder.resetTelemetry()
        J2kDecoder.resetTelemetry()
    }

    @Test
    fun nativeJ2kDecoderDegradesGracefullyOnHostJvm() {
        assertFalse("liblinkpoint_j2k.so must report unavailable on host JVM", NativeJ2kDecoder.isAvailable)
        assertFalse("installIfAvailable must return false on host JVM", NativeJ2kDecoder.installIfAvailable())
        val j2k = J2kEncoder.encodeCodestream(
            pixels = ByteArray(16 * 16 * 3) { 0x55 },
            width = 16,
            height = 16,
            components = 3,
        )
        assertNull(
            NativeJ2kDecoder.decode(
                bytes = j2k,
                discardLevels = 0,
                maxSourcePixels = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
            ),
        )
    }

    @Test
    fun sharedTextureStreamerCoalescesHighPriorityAvatarDecodeAndCompression() = runBlocking {
        val j2kBytes = J2kEncoder.encodeCodestream(
            pixels = ByteArray(64 * 64 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else (idx and 0xFF).toByte() },
            width = 64,
            height = 64,
            components = 4,
        )
        val fetchEntered = CompletableDeferred<Unit>()
        val allowFetch = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = fetchEntered.complete(Unit)
                allowFetch.await()
                return HttpResponse(200, j2kBytes)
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
        val compressCalls = AtomicInteger(0)
        val compressor = TextureBlockCompressor { _, width, height, format, _ ->
            compressCalls.incrementAndGet()
            if (!format.isCompressed) return@TextureBlockCompressor null
            val out = ArrayList<ByteArray>()
            var w = width.coerceAtLeast(1)
            var h = height.coerceAtLeast(1)
            while (true) {
                out += ByteArray(format.mipLevelBytes(w, h).toInt())
                if (w <= 1 && h <= 1) break
                w = (w / 2).coerceAtLeast(1)
                h = (h / 2).coerceAtLeast(1)
            }
            out
        }
        val profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.test/GetTexture" },
                maxDimension = 512,
                diskCache = null,
                generateCpuMipChain = false,
                blockCompressor = compressor,
                initialCompressionProfile = profile,
            )
            val texId = UUID.randomUUID()
            val done = CompletableDeferred<app.linkpoint.core.image.TextureData>()
            pool.textureStreamer.onTexturePooled = { id, entry ->
                if (id == texId) {
                    val _ = done.complete(entry.data)
                }
            }
            fun requestAvatarTexture() = pool.textureStreamer.requestStreamAsync(
                fetcher = fetcher,
                id = texId,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 1.0f,
                targetMaxDimension = 512,
                highPriority = true,
            )

            assertNull(requestAvatarTexture())
            assertEquals(1, pool.textureStreamer.pumpAsyncStreams(fetcher, maxDispatches = 4))
            withTimeout(5_000L) { fetchEntered.await() }

            // A repeated render demand joins the in-flight full stream; no preview dispatch.
            assertNull(requestAvatarTexture())
            assertEquals(0, pool.textureStreamer.pumpAsyncStreams(fetcher, maxDispatches = 4))
            val _ = allowFetch.complete(Unit)

            // Observe the pool's real completion, not a new fetcher request after the
            // streamer has transferred ownership and released its decoded fetcher cache.
            val decoded = withTimeout(5_000L) { done.await() }
            assertEquals(64, decoded.width)
            assertEquals(64, decoded.height)
            assertFalse(decoded.isPreviewMip)
            assertEquals(TexturePixelFormat.ASTC_4X4, decoded.pixelFormat)
            assertEquals(TextureStreamState.POOLED_FULL, pool.textureStreamer.streamState(texId))
            assertEquals(decoded, requestAvatarTexture()?.data)
            assertEquals(0, pool.textureStreamer.pumpAsyncStreams(fetcher, maxDispatches = 4))
            assertEquals(
                "High-priority SharedTextureStreamer dispatch must not duplicate preview + full compression",
                1,
                compressCalls.get(),
            )
        } finally {
            scope.cancel()
            pool.shutdown()
        }
    }

    @Test
    fun j2kDecodersAndTextureFetcherRecordAtomicTelemetryAndExportViaSharedSceneDiagnostics() = runBlocking {
        NativeJ2kDecoder.resetTelemetry()
        J2kDecoder.resetTelemetry()

        val syntheticPixels = byteArrayOf(10, 20, 30, 40)
        val timed = NativeJ2kDecoder.decodeWithTiming(
            bytes = byteArrayOf(1),
            discardLevels = 0,
            maxSourcePixels = 1024L,
        ) { _, _, _, outMeta ->
            outMeta[0] = 0
            outMeta[1] = 1
            outMeta[2] = 1
            outMeta[3] = 4
            syntheticPixels
        }
        assertEquals(1, timed?.width)
        assertEquals(10.toByte(), timed?.data?.get(0))
        val nativeSnap = NativeJ2kDecoder.telemetrySnapshot()
        assertEquals(1L, nativeSnap.decodeCount)
        assertEquals(0L, nativeSnap.failureCount)
        assertTrue(nativeSnap.meanDecodeMs != null && nativeSnap.meanDecodeMs >= 0f)

        val j2kBytes = J2kEncoder.encodeCodestream(
            pixels = ByteArray(16 * 16 * 3) { 0x66 },
            width = 16,
            height = 16,
            components = 3,
        )
        val decodedDirect = J2kDecoder.decode(j2kBytes)
        assertEquals(16, decodedDirect.width)
        val j2kSnap = J2kDecoder.telemetrySnapshot()
        assertEquals(1L, j2kSnap.decodeCount)
        assertEquals(0L, j2kSnap.nativeDecodeCount)
        val j2kMeanMs = j2kSnap.meanDecodeMs
        val j2kP95Ms = j2kSnap.p95DecodeMs
        assertTrue(j2kMeanMs != null && j2kMeanMs >= 0f)
        assertTrue(j2kP95Ms != null && j2kP95Ms >= 0f)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, j2kBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(405, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.test/GetTexture" },
                maxDimension = 64,
                diskCache = null,
                generateCpuMipChain = false,
            )
            fetcher.resetCacheTelemetry()
            val texId = UUID.randomUUID()
            val first = fetcher.awaitTexture(texId)
            assertEquals(16, first?.width)
            assertEquals(1L, fetcher.cacheMissCount)
            assertEquals(0L, fetcher.cacheHitCount)

            val second = fetcher.awaitTexture(texId)
            assertEquals(16, second?.width)
            assertEquals(1L, fetcher.cacheMissCount)
            assertEquals(1L, fetcher.cacheHitCount)
            assertEquals(0.5f, fetcher.cacheHitRate!!, 0.001f)

            val decodeTelemetry = app.linkpoint.viewer.world.shared.SharedSceneDiagnostics.buildTextureDecodeTelemetry(fetcher)
            assertTrue(decodeTelemetry.j2kDecodeCount >= 2L)
            assertEquals(1L, decodeTelemetry.textureCacheHits)
            assertEquals(1L, decodeTelemetry.textureCacheMisses)
            assertEquals(0.5f, decodeTelemetry.textureCacheHitRate!!, 0.001f)

            val session = app.linkpoint.core.ViewerSession(http = http, scope = scope)
            val netTelemetry = app.linkpoint.viewer.world.shared.SharedSceneDiagnostics.buildNetworkTelemetry(session)
            assertNull(netTelemetry.simFps)
            assertNull(netTelemetry.pingRttMs)
            assertNull(netTelemetry.packetsSentCount)
            assertNull(netTelemetry.eventQueueLatencyMs)
        } finally {
            scope.cancel()
        }
    }
}
