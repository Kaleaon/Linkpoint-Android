package app.linkpoint.core

import app.linkpoint.core.image.J2kException
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class BoundedFailureAndMetadataCacheTest {
    private val rev5Bytes: ByteArray =
        File(javaClass.getResource("/j2k/rev5.j2k")!!.toURI()).readBytes()

    @Test
    fun boundedFailureCachePreservesExceptionTypesDropsStackTracesRejectsTransientAndEvictsLru() {
        val cache = BoundedFailureCache<UUID>(maxEntries = 3)
        val k1 = UUID.randomUUID()
        val k2 = UUID.randomUUID()
        val k3 = UUID.randomUUID()
        val k4 = UUID.randomUUID()

        assertNull(cache.record(k1, CancellationException("cancelled")))
        assertNull(cache.record(k1, NoCapabilityException("no cap")))
        assertEquals(0, cache.size)

        assertNotNull(cache.record(k1, HttpStatusException(404, "missing 404")))
        assertNotNull(cache.record(k2, IOException("broken pipe")))
        assertNotNull(cache.record(k3, J2kException("bad codestream")))
        assertEquals(3, cache.size)

        val err1 = cache.get(k1)
        assertTrue(err1 is HttpStatusException)
        assertEquals(404, (err1 as HttpStatusException).status)
        assertEquals("missing 404", err1.message)
        assertEquals("Tombstone must discard stack trace", 0, err1.stackTrace.size)

        val err2 = cache.get(k2)
        assertTrue(err2 is IOException)
        assertEquals("broken pipe", err2!!.message)
        assertEquals(0, err2.stackTrace.size)

        val err3 = cache.get(k3)
        assertTrue(err3 is J2kException)
        assertEquals("bad codestream", err3!!.message)
        assertEquals(0, err3.stackTrace.size)

        // Touch k1 so k2 becomes least-recently-used.
        assertNotNull(cache.get(k1))
        assertNotNull(cache.record(k4, IOException("fourth")))
        assertEquals(3, cache.size)
        assertNotNull("Recently accessed k1 must remain", cache.get(k1))
        assertNull("Oldest LRU entry k2 must be evicted", cache.get(k2))
        assertNotNull(cache.get(k3))
        assertNotNull(cache.get(k4))

        cache.clear()
        assertEquals(0, cache.size)
        assertNull(cache.get(k1))
    }

    @Test
    fun boundedFailureCacheTombstonesExpireAfterCooldownWithBackoff() {
        var nowMs = 1_000L
        val cache = BoundedFailureCache<UUID>(maxEntries = 4, clock = { nowMs }, retryAfterMs = 30_000L)
        val key = UUID.randomUUID()
        assertNotNull(cache.record(key, IOException("transient")))
        assertNotNull(cache.get(key))
        assertTrue(cache.contains(key))

        // Still cooling down just before the base delay.
        nowMs += 29_999L
        assertNotNull(cache.get(key))

        // Cooldown expired: retry allowed (tombstones must not be permanent).
        nowMs += 1L
        assertNull(cache.get(key))
        assertFalse(cache.contains(key))

        // A second failure backs off to double the base delay.
        assertNotNull(cache.record(key, IOException("again")))
        nowMs += 30_000L
        assertNotNull("second failure must still cool down at base delay", cache.get(key))
        nowMs += 30_000L
        assertNull(cache.get(key))
    }

    @Test
    fun capabilityAssetCacheEvictsFailedDeferredsShortCircuitsAndClearsOnTrimAndLimitUpdate() = runBlocking {
        val httpCalls = AtomicInteger(0)
        val shouldFail = AtomicBoolean(true)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                return if (shouldFail.get()) {
                    HttpResponse(404, ByteArray(0))
                } else {
                    HttpResponse(200, "ok".toByteArray(Charsets.UTF_8))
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
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                maxFailureEntries = 4,
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val badId = UUID.randomUUID()
            val first = withTimeout(5_000) { cache.request(badId)!!.await() }
            assertTrue(first.isFailure)
            assertEquals("Failed Deferred must not remain in active cache map", 0, cache.cacheEntryCount)
            assertEquals(1, cache.failureEntryCount)
            assertTrue(cache.failure(badId) is IOException)
            assertEquals(1, httpCalls.get())

            // Repeated request short-circuits via tombstone without hitting HTTP.
            val second = withTimeout(5_000) { cache.request(badId)!!.await() }
            assertTrue(second.isFailure)
            assertEquals("Tombstone must prevent duplicate HTTP call", 1, httpCalls.get())
            assertEquals(0, cache.cacheEntryCount)

            // Exceed tombstone ceiling -> oldest tombstone evicted.
            val extraIds = List(6) { UUID.randomUUID() }
            for (id in extraIds) {
                assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            }
            assertEquals("Active cache map must hold zero failed Deferreds", 0, cache.cacheEntryCount)
            assertTrue("Tombstones must stay at or below ceiling", cache.failureEntryCount <= 4)
            assertNull("Oldest tombstone must be evicted", cache.failure(badId))

            // updateMaxCachedBytes clears failure tombstones.
            cache.updateMaxCachedBytes(1024L * 1024L)
            assertEquals(0, cache.failureEntryCount)
            assertNull(cache.failure(extraIds.last()))

            // Re-fail, then trimMemory clears tombstones so retry succeeds once server recovers.
            assertTrue(withTimeout(5_000) { cache.request(badId)!!.await() }.isFailure)
            assertNotNull(cache.failure(badId))
            cache.trimMemory()
            assertNull(cache.failure(badId))
            assertEquals(0, cache.failureEntryCount)

            shouldFail.set(false)
            val recovered = withTimeout(5_000) { cache.request(badId)!!.await().getOrThrow() }
            assertEquals("ok", recovered)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun meshFetcherBoundsDecodeFailuresAndConsolidatedMetadataAcrossTrimAndLimits() = runBlocking {
        val decodeCalls = AtomicInteger(0)
        val failDecode = AtomicBoolean(true)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, byteArrayOf(1, 2, 3, 4))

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
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetMesh2" },
                maxDecodedEntries = 10,
                maxFailureEntries = 3,
                maxMetadataEntries = 4,
            )
            fetcher.meshDecoder = { _, _, _ ->
                val _ = decodeCalls.incrementAndGet()
                if (failDecode.get()) {
                    throw IOException("corrupt mesh")
                }
                syntheticDecodedMesh(triangles = 2, headRigged = true)
            }

            // Failed decodes must not remain in `decoded` and must short-circuit retries.
            val badIds = List(5) { UUID.randomUUID() }
            for (id in badIds) {
                assertTrue(withTimeout(5_000) { fetcher.request(id, "high_lod")!!.await() }.isFailure)
            }
            assertEquals("Failed decode Deferreds must be evicted from decoded", 0, fetcher.decodedMapEntryCount)
            assertEquals("Decode tombstones must be bounded by ceiling", 3, fetcher.decodeFailureEntryCount)
            assertNull("Oldest decode tombstone must be evicted", fetcher.failure(badIds.first()))
            assertTrue(fetcher.failure(badIds.last()) is IOException)

            val callsBeforeRetry = decodeCalls.get()
            assertTrue(withTimeout(5_000) { fetcher.request(badIds.last(), "high_lod")!!.await() }.isFailure)
            assertNull(fetcher.peek(badIds.last(), "high_lod"))
            assertNull(fetcher.peekNonBlocking(badIds.last(), "high_lod"))
            assertEquals("Tombstone must short-circuit repeated decode attempts", callsBeforeRetry, decodeCalls.get())

            // trimMemory clears failure tombstones.
            fetcher.trimMemory()
            assertEquals(0, fetcher.decodeFailureEntryCount)
            assertNull(fetcher.failure(badIds.last()))

            // Sustained mesh decoding bounds consolidated metadata to maxMetadataEntries.
            failDecode.set(false)
            val goodIds = List(7) { UUID.randomUUID() }
            for (id in goodIds) {
                val decoded = withTimeout(5_000) { fetcher.request(id, "high_lod")!!.await().getOrThrow() }
                assertEquals(2, decoded.faces.single().indices.size / 3)
            }
            assertEquals("Metadata map must be capped by maxMetadataEntries", 4, fetcher.metadataEntryCount)
            assertNull("Oldest metadata entry must be evicted", fetcher.peekTriangleCount(goodIds.first()))
            assertFalse(fetcher.peekIsHeadRigged(goodIds.first()))
            assertEquals(2, fetcher.peekTriangleCount(goodIds.last()))
            assertTrue(fetcher.peekIsHeadRigged(goodIds.last()))

            // updateCacheLimits prunes inactive metadata entries.
            fetcher.updateCacheLimits(maxRawCacheBytes = 1024L * 1024L, maxDecodedEntries = 2)
            assertTrue("updateCacheLimits must prune inactive metadata", fetcher.metadataEntryCount <= 2)
            assertEquals(2, fetcher.peekTriangleCount(goodIds.last()))

            // trimMemory clears metadata completely.
            fetcher.trimMemory()
            assertEquals(0, fetcher.metadataEntryCount)
            assertNull(fetcher.peekTriangleCount(goodIds.last()))
            assertFalse(fetcher.peekIsHeadRigged(goodIds.last()))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun textureFetcherBoundsFailuresPrunesRequestedTargetsAndPreservesInFlightOnTrim() = runBlocking {
        val httpCalls = AtomicInteger(0)
        val inFlightId = UUID.randomUUID()
        val inFlightEntered = CompletableDeferred<Unit>()
        val releaseInFlight = CompletableDeferred<Unit>()
        val bad404Ids = List(5) { UUID.randomUUID() }
        val bad404Set = bad404Ids.map { it.toString() }.toSet()

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                if (inFlightId.toString() in url) {
                    val _ = inFlightEntered.complete(Unit)
                    releaseInFlight.await()
                    return HttpResponse(200, rev5Bytes)
                }
                if (bad404Set.any { it in url }) {
                    return HttpResponse(404, ByteArray(0))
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
                maxDecodedCacheBytes = 16_000L, // fits 1 rev5 decoded texture (~12 KB)
                maxFailureEntries = 3,
                maxRequestedTargets = 3,
            )

            // 1. Failed fetches evict Deferreds from fullCache, record bounded HttpStatusException tombstones,
            //    and short-circuit duplicate HTTP requests.
            for (id in bad404Ids) {
                assertTrue(fetcher.request(id))
                scope.awaitIdle(timeoutMs = 5_000L, what = "404 texture fetch $id")
            }
            assertEquals("Failed Deferreds must not stay in fullCache", 0, fetcher.fullCacheEntryCount)
            assertEquals("Full failure tombstones must respect ceiling", 3, fetcher.fullFailureEntryCount)
            assertNull("Oldest tombstone must be evicted", fetcher.failure(bad404Ids.first()))
            assertTrue(fetcher.failure(bad404Ids.last()) is HttpStatusException)

            val callsBeforeRetry = httpCalls.get()
            assertTrue(fetcher.request(bad404Ids.last()))
            assertFalse(fetcher.requestMip(bad404Ids.last()))
            scope.awaitIdle(timeoutMs = 5_000L, what = "short-circuited 404 retry")
            assertEquals("Tombstone must prevent duplicate HTTP fetch", callsBeforeRetry, httpCalls.get())

            // 1b. Failed mip fetches evict Deferreds from mipCache into mipFailures and short-circuit retries.
            val badMipId = bad404Ids.first()
            assertTrue(fetcher.requestMip(badMipId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "404 mip fetch")
            assertEquals("Failed mip Deferred must not stay in mipCache", 0, fetcher.mipCacheEntryCount)
            assertEquals(1, fetcher.mipFailureEntryCount)
            assertTrue(fetcher.failure(badMipId) is HttpStatusException)
            val callsBeforeMipRetry = httpCalls.get()
            assertFalse("Mip tombstone must prevent duplicate mip request", fetcher.requestMip(badMipId))
            assertEquals("Mip tombstone must prevent duplicate HTTP fetch", callsBeforeMipRetry, httpCalls.get())

            // 2. LRU eviction in trackFullDecoded() prunes requestedTargets.
            val tex1 = UUID.randomUUID()
            val tex2 = UUID.randomUUID()
            assertTrue(fetcher.request(tex1))
            scope.awaitIdle(timeoutMs = 5_000L, what = "tex1 decode")
            assertNotNull(fetcher.requestedTargetDimension(tex1))

            assertTrue(fetcher.request(tex2))
            scope.awaitIdle(timeoutMs = 5_000L, what = "tex2 decode")
            assertNull("Evicted tex1 must be pruned from requestedTargets", fetcher.requestedTargetDimension(tex1))
            assertNotNull(fetcher.requestedTargetDimension(tex2))

            // 3. release() prunes requestedTargets.
            fetcher.release(tex2)
            assertNull("release() must prune requestedTargets", fetcher.requestedTargetDimension(tex2))

            // 4. trimMemory() clears failure tombstones and prunes inactive requestedTargets
            //    while preserving in-flight Deferreds and their requestedTargets.
            assertTrue(fetcher.request(inFlightId))
            withTimeout(5_000) { inFlightEntered.await() }
            assertNotNull(fetcher.requestedTargetDimension(inFlightId))

            fetcher.trimMemory()
            assertEquals("trimMemory must clear failure tombstones", 0, fetcher.fullFailureEntryCount)
            assertEquals("trimMemory must clear mip failure tombstones", 0, fetcher.mipFailureEntryCount)
            assertNull(fetcher.failure(bad404Ids.last()))
            assertNotNull("trimMemory must preserve in-flight requestedTargets", fetcher.requestedTargetDimension(inFlightId))
            assertEquals("In-flight job must remain in fullCache", 1, fetcher.fullCacheEntryCount)

            val _ = releaseInFlight.complete(Unit)
            scope.awaitIdle(timeoutMs = 5_000L, what = "in-flight texture decode")
            assertNotNull("In-flight texture must finish cleanly after trimMemory", fetcher.peek(inFlightId))

            // 5. requestedTargets enforces its LRU ceiling even when decoded byte budget allows more entries.
            fetcher.updateCacheLimits(maxDecodedCacheBytes = 4L * 1024 * 1024)
            val manyIds = List(6) { UUID.randomUUID() }
            for (id in manyIds) {
                assertTrue(fetcher.request(id))
                scope.awaitIdle(timeoutMs = 5_000L, what = "requestedTargets ceiling decode $id")
            }
            assertEquals("requestedTargets must stay capped at maxRequestedTargets", 3, fetcher.requestedTargetsEntryCount)
            assertNull("Oldest requestedTargets entry must be evicted", fetcher.requestedTargetDimension(manyIds.first()))
            assertNotNull("Most recent requestedTargets entry must remain", fetcher.requestedTargetDimension(manyIds.last()))
        } finally {
            val _ = releaseInFlight.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun tenThousandAssetStreamingSimulationKeepsTombstonesAndMetadataBelowCeilings() = runBlocking {
        val totalAssets = 10_000
        val failureCeiling = 64
        val metadataCeiling = 128
        val targetsCeiling = 128

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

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
            val capCache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                maxConcurrent = 32,
                maxFailureEntries = failureCeiling,
            ) { it }

            val meshFetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetMesh2" },
                maxConcurrent = 32,
                maxDecodedEntries = 32,
                maxFailureEntries = failureCeiling,
                maxMetadataEntries = metadataCeiling,
            )

            val texFetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxHttpConcurrent = 32,
                maxFailureEntries = failureCeiling,
                maxRequestedTargets = targetsCeiling,
            )

            // Drive 10,000 failed assets in batches through CapabilityAssetCache, MeshFetcher, and TextureFetcher.
            val batchSize = 200
            for (batchStart in 0 until totalAssets step batchSize) {
                val capJobs = ArrayList<kotlinx.coroutines.Deferred<Result<ByteArray>>>(batchSize)
                for (i in 0 until batchSize) {
                    // Start at 1: the all-zero UUID is the no-asset sentinel, not a failed fetch.
                    val id = UUID(0L, (batchStart + i + 1).toLong())
                    capJobs += capCache.request(id)!!
                }
                for (job in capJobs) {
                    val _ = job.await()
                }
                assertEquals(0, capCache.cacheEntryCount)
                assertTrue(capCache.failureEntryCount <= failureCeiling)
            }

            // Drive 10,000 failed textures through TextureFetcher in batches.
            for (batchStart in 0 until totalAssets step batchSize) {
                for (i in 0 until batchSize) {
                    val id = UUID(1L, (batchStart + i).toLong())
                    val _ = texFetcher.request(id)
                }
                scope.awaitIdle(timeoutMs = 15_000L, what = "texture batch $batchStart")
                assertEquals(0, texFetcher.fullCacheEntryCount)
                assertEquals(0, texFetcher.mipCacheEntryCount)
                assertTrue(texFetcher.fullFailureEntryCount <= failureCeiling)
                assertTrue(texFetcher.requestedTargetsEntryCount <= targetsCeiling)
            }

            // Drive 10,000 decoded meshes through MeshFetcher to confirm metadata stays bounded.
            val okHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, byteArrayOf(1))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val okMeshFetcher = MeshFetcher(
                http = okHttp,
                scope = scope,
                capability = { "https://sim.example/GetMesh2" },
                maxConcurrent = 32,
                maxDecodeConcurrent = 32,
                maxDecodedEntries = 32,
                maxFailureEntries = failureCeiling,
                maxMetadataEntries = metadataCeiling,
            )
            val stubMesh = syntheticDecodedMesh(triangles = 1, headRigged = false)
            okMeshFetcher.meshDecoder = { _, _, _ -> stubMesh }

            for (batchStart in 0 until totalAssets step batchSize) {
                val jobs = ArrayList<kotlinx.coroutines.Deferred<Result<LlMesh.Decoded>>>(batchSize)
                for (i in 0 until batchSize) {
                    val id = UUID(2L, (batchStart + i).toLong())
                    jobs += okMeshFetcher.request(id, "high_lod")!!
                }
                for (job in jobs) {
                    val _ = job.await()
                }
                assertTrue(okMeshFetcher.metadataEntryCount <= metadataCeiling)
                assertTrue(okMeshFetcher.decodedCacheEntryCount <= 32)
            }
            assertEquals(0, meshFetcher.decodedMapEntryCount)
        } finally {
            scope.cancel()
        }
    }

    private fun syntheticDecodedMesh(triangles: Int, headRigged: Boolean): LlMesh.Decoded {
        val indices = IntArray(triangles * 3) { it % 3 }
        val face = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = indices,
            skinJoints = if (headRigged) intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) else null,
            skinWeights = if (headRigged) floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f) else null,
        )
        val skin = if (headRigged) {
            LlMesh.MeshSkin(
                jointNames = listOf("mHead"),
                bindShape = FloatArray(16),
                inverseBind = listOf(FloatArray(16)),
                altInverseBind = null,
                pelvisOffset = null,
            )
        } else {
            null
        }
        return LlMesh.Decoded(lod = "high_lod", faces = listOf(face), hasSkin = headRigged, skin = skin)
    }
}
