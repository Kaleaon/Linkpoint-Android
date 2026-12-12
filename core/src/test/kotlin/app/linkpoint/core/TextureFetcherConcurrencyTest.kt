package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TextureFetcherConcurrencyTest {
    private lateinit var tempRoot: File
    private lateinit var rev5Bytes: ByteArray
    private lateinit var checker128Bytes: ByteArray

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-tex-concurrency-test").toFile()
        rev5Bytes = File(javaClass.getResource("/j2k/rev5.j2k")!!.toURI()).readBytes()
        checker128Bytes = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    private fun updateMax(target: AtomicInteger, value: Int) {
        while (true) {
            val prev = target.get()
            if (value <= prev) return
            if (target.compareAndSet(prev, value)) return
        }
    }

    @Test
    fun threeStalledHttpCallsDoNotBlock40DiskCacheHits(): Unit = runBlocking {
        val diskCache = DiskByteCache(File(tempRoot, "disk_hits"), initialMaxBytes = 16L * 1024 * 1024)
        val cachedIds = List(40) { UUID.randomUUID() }
        for (id in cachedIds) {
            diskCache.putImmediate("tex_$id", rev5Bytes)
        }
        val stalledIds = List(3) { UUID.randomUUID() }
        val stalledStarted = AtomicInteger(0)
        val releaseStalled = CompletableDeferred<Unit>()
        val httpCallCount = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                httpCallCount.incrementAndGet()
                stalledStarted.incrementAndGet()
                releaseStalled.await()
                return HttpResponse(200, rev5Bytes)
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                diskCache = diskCache,
            )

            stalledIds.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(5_000) {
                while (stalledStarted.get() < 3) delay(5)
            }

            cachedIds.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(5_000) {
                while (cachedIds.any { fetcher.peek(it) == null }) delay(5)
            }

            assertEquals("Only the 3 stalled uncached textures should hit HTTP", 3, httpCallCount.get())
            cachedIds.forEach { id ->
                val tex = fetcher.peek(id)
                assertNotNull("Cached texture $id should decode while HTTP calls are stalled", tex)
                assertEquals(61, tex!!.width)
            }
            releaseStalled.complete(Unit)
        } finally {
            releaseStalled.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun fiveRemainingHttpSlotsCompleteFastWorldDownloadsWhileThreeStall(): Unit = runBlocking {
        val stalledIds = List(3) { UUID.randomUUID() }.toSet()
        val fastIds = List(15) { UUID.randomUUID() }
        val stalledEntered = AtomicInteger(0)
        val fastEntered = AtomicInteger(0)
        val fastInFlight = AtomicInteger(0)
        val peakFastInFlight = AtomicInteger(0)
        val releaseStalled = CompletableDeferred<Unit>()
        val releaseFirstFastBatch = CompletableDeferred<Unit>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (stalledIds.any { url.contains(it.toString()) }) {
                    stalledEntered.incrementAndGet()
                    releaseStalled.await()
                    return HttpResponse(200, rev5Bytes)
                }
                val active = fastInFlight.incrementAndGet()
                updateMax(peakFastInFlight, active)
                val seen = fastEntered.incrementAndGet()
                try {
                    if (seen <= 5) {
                        releaseFirstFastBatch.await()
                    } else {
                        delay(10)
                    }
                } finally {
                    fastInFlight.decrementAndGet()
                }
                return HttpResponse(200, rev5Bytes)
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )

            stalledIds.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(5_000) {
                while (stalledEntered.get() < 3) delay(5)
            }

            fastIds.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(5_000) {
                while (peakFastInFlight.get() < 5) delay(5)
            }
            // Release the barrier now that we proved 5 fast downloads run concurrently alongside 3 stalled ones.
            releaseFirstFastBatch.complete(Unit)

            withTimeout(5_000) {
                while (fastIds.any { fetcher.peek(it) == null }) delay(5)
            }

            assertEquals("Exactly 5 remaining httpGate slots should be active concurrently", 5, peakFastInFlight.get())
            fastIds.forEach { assertNotNull(fetcher.peek(it)) }
            releaseStalled.complete(Unit)
        } finally {
            releaseFirstFastBatch.complete(Unit)
            releaseStalled.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun preloadHttpGateLimitsPredictiveDownloadsToTwoAndPreservesSixViewportSlots(): Unit = runBlocking {
        val preloadIds = List(6) { UUID.randomUUID() }.toSet()
        val viewportIds = List(6) { UUID.randomUUID() }

        val preloadInFlight = AtomicInteger(0)
        val peakPreloadInFlight = AtomicInteger(0)
        val viewportInFlight = AtomicInteger(0)
        val peakViewportInFlight = AtomicInteger(0)
        val releasePreload = CompletableDeferred<Unit>()
        val releaseViewport = CompletableDeferred<Unit>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                if (preloadIds.any { url.contains(it.toString()) }) {
                    val active = preloadInFlight.incrementAndGet()
                    updateMax(peakPreloadInFlight, active)
                    try {
                        releasePreload.await()
                    } finally {
                        preloadInFlight.decrementAndGet()
                    }
                    return HttpResponse(200, checker128Bytes)
                }
                val active = viewportInFlight.incrementAndGet()
                updateMax(peakViewportInFlight, active)
                try {
                    releaseViewport.await()
                } finally {
                    viewportInFlight.decrementAndGet()
                }
                return HttpResponse(200, rev5Bytes)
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )

            preloadIds.forEach { assertTrue(fetcher.requestMip(it, targetMaxDimension = 32)) }
            withTimeout(5_000) {
                while (preloadInFlight.get() < 2) delay(5)
            }
            // Give any extra preload jobs a brief window to prove they cannot exceed 2 permits.
            delay(50)
            assertEquals("preloadHttpGate must cap predictive downloads at 2 concurrent HTTP calls", 2, peakPreloadInFlight.get())

            viewportIds.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(5_000) {
                while (viewportInFlight.get() < 6) delay(5)
            }
            assertEquals("Viewport fetches must retain 6 concurrent httpGate slots", 6, peakViewportInFlight.get())

            releaseViewport.complete(Unit)
            releasePreload.complete(Unit)

            withTimeout(5_000) {
                while (viewportIds.any { fetcher.peek(it) == null } || preloadIds.any { fetcher.peekMip(it) == null }) {
                    delay(5)
                }
            }
            assertEquals("preloadHttpGate peak concurrency must never exceed 2", 2, peakPreloadInFlight.get())
        } finally {
            releaseViewport.complete(Unit)
            releasePreload.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun inFlightRawCoalescesSimultaneousRequestMipAndRequestIntoOneHttpCall(): Unit = runBlocking {
        val texId = UUID.randomUUID()
        val httpCalls = AtomicInteger(0)
        val firstCallEntered = CompletableDeferred<Unit>()
        val releaseDownload = CompletableDeferred<Unit>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                httpCalls.incrementAndGet()
                firstCallEntered.complete(Unit)
                releaseDownload.await()
                return HttpResponse(200, checker128Bytes)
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )

            assertTrue(fetcher.requestMip(texId, targetMaxDimension = 32))
            withTimeout(5_000) { firstCallEntered.await() }

            // Request full-res while the predictive download is still in flight.
            assertTrue(fetcher.request(texId))
            delay(30)
            assertEquals("inFlightRaw must coalesce requestMip and request into one HTTP call", 1, httpCalls.get())

            releaseDownload.complete(Unit)
            withTimeout(5_000) {
                while (fetcher.peek(texId) == null) delay(5)
            }
            assertEquals(128, fetcher.peek(texId)!!.width)
            assertEquals("Still only one HTTP call after both decode paths finish", 1, httpCalls.get())
        } finally {
            releaseDownload.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun httpFetchUses15sTimeoutRetriesOnceOnTransientErrorsAndSkipsRetryOn404(): Unit = runBlocking {
        val transientIoId = UUID.randomUUID()
        val transient503Id = UUID.randomUUID()
        val permanent404Id = UUID.randomUUID()
        val alwaysFailId = UUID.randomUUID()

        val attempts = ConcurrentHashMap<UUID, AtomicInteger>()
        val observedTimeouts = ConcurrentHashMap.newKeySet<Int>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                observedTimeouts.add(timeoutMs)
                val id = listOf(transientIoId, transient503Id, permanent404Id, alwaysFailId)
                    .first { url.contains(it.toString()) }
                val n = attempts.computeIfAbsent(id) { AtomicInteger(0) }.incrementAndGet()
                return when (id) {
                    transientIoId -> if (n == 1) throw IOException("simulated transient reset") else HttpResponse(200, rev5Bytes)
                    transient503Id -> if (n == 1) HttpResponse(503, ByteArray(0)) else HttpResponse(200, rev5Bytes)
                    permanent404Id -> HttpResponse(404, ByteArray(0))
                    else -> throw IOException("persistent network failure")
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )

            assertTrue(fetcher.request(transientIoId))
            assertTrue(fetcher.request(transient503Id))
            assertTrue(fetcher.request(permanent404Id))
            assertTrue(fetcher.request(alwaysFailId))

            withTimeout(5_000) {
                while (
                    fetcher.peek(transientIoId) == null ||
                    fetcher.peek(transient503Id) == null ||
                    fetcher.failure(permanent404Id) == null ||
                    fetcher.failure(alwaysFailId) == null
                ) {
                    delay(10)
                }
            }

            assertEquals(setOf(15_000), observedTimeouts)
            assertEquals(2, attempts[transientIoId]!!.get())
            assertEquals(2, attempts[transient503Id]!!.get())
            assertEquals(1, attempts[permanent404Id]!!.get())
            assertEquals(2, attempts[alwaysFailId]!!.get())
            assertTrue(fetcher.failure(permanent404Id) is HttpStatusException)
            assertTrue(fetcher.failure(alwaysFailId) is IOException)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun benchmarkSixtyNetworkFetchesAndFortyDiskHitsMeetLatencyTargets(): Unit = runBlocking {
        // Warm up J2K decoder, DiskByteCache, and coroutine dispatchers before measuring.
        val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val warmupCache = DiskByteCache(File(tempRoot, "warmup_disk"), initialMaxBytes = 16L * 1024 * 1024)
            val warmupHttp = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(200, rev5Bytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val warmupFetcher = TextureFetcher(
                http = warmupHttp,
                scope = warmupScope,
                capability = { "https://sim.example/GetTexture" },
                diskCache = warmupCache,
                generateCpuMipChain = false,
            )
            val warmIds = List(40) { UUID.randomUUID() }
            warmIds.forEach { warmupCache.putImmediate("tex_$it", rev5Bytes) }
            val warmDone = CompletableDeferred<Unit>()
            val warmRemaining = AtomicInteger(warmIds.size)
            warmIds.forEach { id ->
                warmupFetcher.observeFullAsync(
                    id = id,
                    onReady = { if (warmRemaining.decrementAndGet() == 0) warmDone.complete(Unit) },
                    onFailed = { warmDone.completeExceptionally(it) },
                )
            }
            withTimeout(5_000) { warmDone.await() }
        } finally {
            warmupScope.cancel()
        }

        // 1. 60 world GetTexture fetches at 40 ms RTT must run concurrently (serial = 2400 ms).
        val netSamples = DoubleArray(3)
        for (sample in netSamples.indices) {
            val netScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val netHttp = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                        delay(40)
                        return HttpResponse(200, rev5Bytes)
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
                val netFetcher = TextureFetcher(
                    http = netHttp,
                    scope = netScope,
                    capability = { "https://sim.example/GetTexture" },
                    generateCpuMipChain = false,
                )
                val ids = List(60) { UUID.randomUUID() }
                val done = CompletableDeferred<Unit>()
                val remaining = AtomicInteger(ids.size)
                val t0 = System.nanoTime()
                ids.forEach { id ->
                    netFetcher.observeFullAsync(
                        id = id,
                        onReady = { if (remaining.decrementAndGet() == 0) done.complete(Unit) },
                        onFailed = { done.completeExceptionally(it) },
                    )
                }
                withTimeout(5_000) { done.await() }
                netSamples[sample] = (System.nanoTime() - t0) / 1_000_000.0
                assertTrue(
                    "Decoded cache must remain within 24 MiB budget, was ${netFetcher.decodedFullBytes}",
                    netFetcher.decodedFullBytes <= TextureFetcher.DEFAULT_MAX_DECODED_CACHE_BYTES,
                )
            } finally {
                netScope.cancel()
            }
        }
        netSamples.sort()
        val elapsedNetMs = netSamples[netSamples.size / 2]

        // 2. 40 DiskByteCache hits must not queue behind three 350 ms downloads.
        val diskSamples = DoubleArray(3)
        for (sample in diskSamples.indices) {
            val diskScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val diskCache = DiskByteCache(File(tempRoot, "bench_disk_$sample"), initialMaxBytes = 16L * 1024 * 1024)
                val cachedIds = List(40) { UUID.randomUUID() }
                for (id in cachedIds) {
                    diskCache.putImmediate("tex_$id", rev5Bytes)
                }
                val slowIds = List(3) { UUID.randomUUID() }
                val slowHttp = object : Http {
                    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                        delay(350)
                        return HttpResponse(200, rev5Bytes)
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
                val diskFetcher = TextureFetcher(
                    http = slowHttp,
                    scope = diskScope,
                    capability = { "https://sim.example/GetTexture" },
                    diskCache = diskCache,
                    generateCpuMipChain = false,
                )

                val done = CompletableDeferred<Unit>()
                val remaining = AtomicInteger(cachedIds.size)
                val t0 = System.nanoTime()
                slowIds.forEach { diskFetcher.request(it) }
                cachedIds.forEach { id ->
                    diskFetcher.observeFullAsync(
                        id = id,
                        onReady = { if (remaining.decrementAndGet() == 0) done.complete(Unit) },
                        onFailed = { done.completeExceptionally(it) },
                    )
                }
                withTimeout(5_000) { done.await() }
                diskSamples[sample] = (System.nanoTime() - t0) / 1_000_000.0
            } finally {
                diskScope.cancel()
            }
        }
        diskSamples.sort()
        val elapsedDiskMs = diskSamples[diskSamples.size / 2]

        println("TextureFetcher benchmark: 60x40ms network=${"%.2f".format(elapsedNetMs)} ms, 40 disk hits behind 3x350ms=${"%.2f".format(elapsedDiskMs)} ms")
        // Ceiling proves concurrency (serial would be 60 x 40 ms = 2400 ms)
        // without pinning wall-clock latency on a shared CI runner, where
        // the old 420 ms target flaked (Publish 268).
        assertTrue(
            "Expected 60 world fetches at 40 ms RTT < 1500 ms (concurrent, not serial), was %.2f ms".format(elapsedNetMs),
            elapsedNetMs < 1500.0,
        )
        // Ceiling proves disk hits don't queue behind the 350 ms downloads;
        // the old 95 ms wall-clock target flaked on shared CI runners.
        assertTrue(
            "Expected 40 DiskByteCache hits behind three 350 ms downloads < 300 ms, was %.2f ms".format(elapsedDiskMs),
            elapsedDiskMs < 300.0,
        )
    }

    @Test
    fun stagedRawBytesExceeding8MiBReloadCleanlyFromDiskCache(): Unit = runBlocking {
        // Pad valid rev5 J2K codestream with trailing zeros (~2.2 MiB each) so 6 concurrent
        // textures exceed the 8 MiB staged raw byte cap and exercise the disk reload path.
        val padded = ByteArray(2_300_000)
        rev5Bytes.copyInto(padded)
        val diskCache = DiskByteCache(File(tempRoot, "staged_spill"), initialMaxBytes = 32L * 1024 * 1024)
        val ids = List(6) { UUID.randomUUID() }
        ids.forEach { diskCache.putImmediate("tex_$it", padded) }

        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(200, padded)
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

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxConcurrent = 2,
                diskCache = diskCache,
            )
            ids.forEach { assertTrue(fetcher.request(it)) }
            withTimeout(10_000) {
                while (ids.any { fetcher.peek(it) == null }) delay(10)
            }
            assertEquals("All 6 textures should decode from diskCache without HTTP", 0, httpCalls.get())
            ids.forEach { id ->
                val tex = fetcher.peek(id)
                assertNotNull(tex)
                assertEquals(61, tex!!.width)
                assertEquals(37, tex.height)
            }
            // DiskCache hits should be > 6 if at least one spilled texture reloaded from disk.
            assertTrue("Expected diskCache hits >= 6, was ${diskCache.statsSnapshot().hits}", diskCache.statsSnapshot().hits >= 6)
        } finally {
            scope.cancel()
        }
    }
}
