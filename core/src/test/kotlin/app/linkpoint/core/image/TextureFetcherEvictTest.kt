package app.linkpoint.core.image

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TextureFetcherEvictTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun solidJ2k(size: Int, r: Byte = 0x20, g: Byte = 0x40, b: Byte = 0x60): ByteArray {
        val rgb = ByteArray(size * size * 3)
        for (i in 0 until size * size) {
            rgb[i * 3] = r
            rgb[i * 3 + 1] = g
            rgb[i * 3 + 2] = b
        }
        return J2kEncoder.encodeCodestream(rgb, size, size, components = 3)
    }

    @Test
    fun evictTexturesDropsDecodedRawAndDiskEntriesWhilePreservingOthersAndSkippingNullAndLocal() = runBlocking {
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cacheDir = File(System.getProperty("java.io.tmpdir"), "tex-evict-${UUID.randomUUID()}")
        try {
            val j2k = solidJ2k(64)
            val targetId = UUID.randomUUID()
            val keepId = UUID.randomUUID()
            val localRegistry = LocalTextureRegistry()
            val localId = localRegistry.register(
                displayName = "local_test.png",
                width = 4,
                height = 4,
                rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
                hasAlpha = false,
            ).first.id

            val targetFetches = AtomicInteger(0)
            val keepFetches = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    when {
                        url.contains(targetId.toString()) -> targetFetches.incrementAndGet()
                        url.contains(keepId.toString()) -> keepFetches.incrementAndGet()
                    }
                    return HttpResponse(200, j2k)
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val diskCache = DiskByteCache(cacheDir, initialMaxBytes = 4L * 1024 * 1024)
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 256,
                diskCache = diskCache,
                generateCpuMipChain = false,
                localTextureResolver = { id -> localRegistry.resolveTextureData(id) },
            )

            // Seed target, keep, and a compressed disk cache variant for target.
            val _ = fetcher.request(targetId)
            val _ = fetcher.request(keepId)
            scope.awaitIdle(timeoutMs = 5_000L, what = "initial texture decodes")

            assertNotNull(fetcher.peek(targetId))
            assertNotNull(fetcher.peek(keepId))
            assertTrue(diskCache.contains("tex_$targetId"))
            assertTrue(diskCache.contains("tex_$keepId"))
            assertEquals(1, targetFetches.get())
            assertEquals(1, keepFetches.get())

            val compKey = fetcher.compressedCacheKeyFor(
                id = targetId,
                targetMaxDimension = 256,
                isPreview = false,
                profile = TextureCompressionProfile.UNCOMPRESSED,
                usage = TextureUsage.TANGENT_NORMAL,
            )
            diskCache.put(compKey, ByteArray(64) { 7 })
            assertTrue(diskCache.contains(compKey))

            // Evicting null UUID and synthetic local texture UUID should skip them cleanly.
            val skippedOnly = fetcher.evictTextures(listOf(FaceAppearance.NULL_ID, localId))
            assertEquals(0, skippedOnly)

            // Evict targetId alongside null and local IDs.
            val evicted = fetcher.evictTextures(listOf(FaceAppearance.NULL_ID, localId, targetId, targetId))
            assertEquals(1, evicted)

            assertNull(fetcher.peek(targetId))
            assertFalse(diskCache.contains("tex_$targetId"))
            assertFalse(diskCache.contains(compKey))

            // Unrelated texture stays intact in memory and on disk.
            assertNotNull(fetcher.peek(keepId))
            assertTrue(diskCache.contains("tex_$keepId"))

            // Next request for targetId must re-fetch from HTTP (not disk or memory).
            val _ = fetcher.request(targetId)
            scope.awaitIdle(timeoutMs = 5_000L, what = "re-fetch evicted texture")
            assertEquals(2, targetFetches.get())
            assertEquals(1, keepFetches.get())
            assertNotNull(fetcher.peek(targetId))
        } finally {
            scope.cancel()
            dispatcher.close()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun evictTexturesCancelsInFlightFetchJob() = runTest {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        try {
            val targetId = UUID.randomUUID()
            val requestStarted = CompletableDeferred<Unit>()
            val requestCancelled = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<ByteArray>()
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    val _ = requestStarted.complete(Unit)
                    return try {
                        HttpResponse(200, gate.await())
                    } finally {
                        val _ = requestCancelled.complete(Unit)
                    }
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 256,
                generateCpuMipChain = false,
            )

            val started = fetcher.request(targetId)
            assertTrue(started)
            requestStarted.await()

            val evicted = fetcher.evictTextures(listOf(targetId))
            assertEquals(1, evicted)
            requestCancelled.await()
            assertEquals(0, fetcher.fullCacheEntryCount)
            assertNull(fetcher.peek(targetId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nullUuidFailsClosedWithoutHttpOrCacheEntries() = runBlocking {
        val fetches = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                fetches.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob())
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 256,
                generateCpuMipChain = false,
            )
            val nullId = FaceAppearance.NULL_ID
            assertFalse(fetcher.request(nullId))
            assertFalse(fetcher.requestForDistance(nullId, targetMaxDimension = 256))
            assertFalse(fetcher.requestAvatarProgressive(nullId))
            assertFalse(fetcher.requestMip(nullId))
            assertFalse(fetcher.observeFullAsync(nullId, onReady = {}))
            assertFalse(fetcher.observeMipAsync(nullId, onReady = {}))
            assertNull(fetcher.awaitTexture(nullId))
            assertNull(fetcher.peek(nullId))
            assertNull(fetcher.peekMip(nullId))
            assertNull(fetcher.peekBest(nullId))
            assertFalse(fetcher.hasAny(nullId))
            assertNull(fetcher.failure(nullId))
            assertNull(fetcher.requestedTargetDimension(nullId))
            assertEquals(0, fetches.get())
            assertEquals(0, fetcher.fullCacheEntryCount)
            assertEquals(0, fetcher.mipCacheEntryCount)
            assertEquals(0, fetcher.requestedTargetsEntryCount)
        } finally {
            scope.cancel()
        }
    }
}
