package app.linkpoint.core

import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.SculptFetcher
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityAssetCacheTest {
    private data class RecordedGet(
        val url: String,
        val headers: Map<String, String>,
        val timeoutMs: Int,
    )

    private class RecordingHttp(
        private val handler: suspend (RecordedGet) -> HttpResponse,
    ) : Http {
        val gets = CopyOnWriteArrayList<RecordedGet>()

        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
            val req = RecordedGet(url, headers, timeoutMs)
            gets += req
            return handler(req)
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

    @Test
    fun raceDeduplicatesDownloadAndCancelsLosingJob() = runBlocking {
        val id = UUID.randomUUID()
        val capBarrier = CountDownLatch(2)
        val enteredHttp = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val httpCalls = AtomicInteger(0)

        val http = RecordingHttp {
            httpCalls.incrementAndGet()
            enteredHttp.complete(Unit)
            releaseHttp.await()
            HttpResponse(200, "mesh-bytes".toByteArray(Charsets.UTF_8))
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = {
                    capBarrier.countDown()
                    assertTrue("both callers must reach capability()", capBarrier.await(5, TimeUnit.SECONDS))
                    "https://sim.example/cap/GetMesh2"
                },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val caller1 = async(Dispatchers.IO) { cache.request(id)!! }
            val caller2 = async(Dispatchers.IO) { cache.request(id)!! }

            val d1 = caller1.await()
            val d2 = caller2.await()
            assertSame("losing putIfAbsent caller must join the winning Deferred", d1, d2)

            withTimeout(5_000) { enteredHttp.await() }
            assertEquals("only the winning job may perform the HTTP download", 1, httpCalls.get())
            assertEquals(1, cache.pending)
            assertEquals(
                "losing race job must be cancelled and detached from parent scope",
                1,
                scope.coroutineContext[Job]!!.children.count(),
            )

            releaseHttp.complete(Unit)
            assertEquals("mesh-bytes", d1.await().getOrThrow())
            assertEquals("mesh-bytes", cache.peek(id))
            assertEquals(0, cache.pending)
            assertEquals(1, httpCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun querySeparatorSelectsQuestionMarkOrAmpersandFromCapabilityUrl() = runBlocking {
        val idPlain = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val idWithQuery = UUID.fromString("22222222-2222-2222-2222-222222222222")

        assertEquals(
            "https://sim.example/cap/GetMesh2?mesh_id=$idPlain",
            capabilityAssetUrl("https://sim.example/cap/GetMesh2", "mesh_id", idPlain),
        )
        assertEquals(
            "https://sim.example/cap/GetMesh2?region=main&mesh_id=$idWithQuery",
            capabilityAssetUrl("https://sim.example/cap/GetMesh2?region=main", "mesh_id", idWithQuery),
        )

        var activeCap = "https://sim.example/cap/ViewerAsset"
        val http = RecordingHttp { HttpResponse(200, byteArrayOf(42)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { activeCap },
                queryParam = "material_id",
                label = "Material",
            ) { it.single().toInt() }

            assertEquals(42, cache.request(idPlain)!!.await().getOrThrow())
            activeCap = "https://sim.example/cap/ViewerAsset?region_id=abc"
            assertEquals(42, cache.request(idWithQuery)!!.await().getOrThrow())

            assertEquals(
                listOf(
                    "https://sim.example/cap/ViewerAsset?material_id=$idPlain",
                    "https://sim.example/cap/ViewerAsset?region_id=abc&material_id=$idWithQuery",
                ),
                http.gets.map { it.url },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun animFetcherDownloadsWith30SecondTimeoutAndCachesResultsAndFailures() = runBlocking {
        val animId = UUID.randomUUID()
        val failedId = UUID.randomUUID()
        val animBytes = AnimDecoder.encode(
            KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 4,
                duration = 1.5f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1.5f,
                loop = true,
                easeInDuration = 0.2f,
                easeOutDuration = 0.2f,
                handPose = 1,
                joints = emptyList(),
            ),
        )

        val http = RecordingHttp { req ->
            if (animId.toString() in req.url) HttpResponse(200, animBytes)
            else HttpResponse(503, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = AnimFetcher(http, scope, { "https://sim.example/ViewerAsset?cap=1" })

            val first = fetcher.request(animId)!!
            val decoded = first.await().getOrThrow()
            assertEquals(1.5f, decoded.duration, 1e-4f)
            assertEquals(4, decoded.basePriority)
            assertSame(decoded, fetcher.peek(animId))
            assertSame(first, fetcher.request(animId))

            val recorded = http.gets.single()
            assertEquals("https://sim.example/ViewerAsset?cap=1&animation_id=$animId", recorded.url)
            assertTrue(recorded.headers.isEmpty())
            assertEquals(30_000, recorded.timeoutMs)

            val failed = fetcher.request(failedId)!!.await()
            assertTrue(failed.isFailure)
            assertNull(fetcher.peek(failedId))
            assertTrue(fetcher.failure(failedId)?.message?.contains("HTTP 503") == true)

            fetcher.clear()
            assertNull(fetcher.peek(animId))
            assertNull(fetcher.failure(failedId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sculptFetcherDownscales128PxMapTo64PxUsingSharedJ2kDiscardHelper() = runBlocking {
        val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
        assertEquals(128 to 128, J2kHeader.size(checker128))
        assertEquals(0, J2kHeader.discardLevelsFor(checker128, 128))
        assertEquals(1, J2kHeader.discardLevelsFor(checker128, 64))
        assertEquals(2, J2kHeader.discardLevelsFor(checker128, 32))
        assertEquals(0, J2kHeader.discardLevelsFor(byteArrayOf(1, 2, 3), 64))

        val sculptId = UUID.randomUUID()
        val http = RecordingHttp { HttpResponse(200, checker128) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = SculptFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.request(sculptId))

            withTimeout(5_000) {
                while (fetcher.peek(sculptId) == null) delay(10)
            }

            val img = fetcher.peek(sculptId)!!
            assertEquals(64, img.width)
            assertEquals(64, img.height)

            val recorded = http.gets.single()
            assertEquals("https://sim.example/GetTexture?texture_id=$sculptId", recorded.url)
            assertEquals(mapOf("Accept" to "image/x-j2c"), recorded.headers)
            assertEquals(60_000, recorded.timeoutMs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun textureFetcherReleaseDropsCompletedPixelsButKeepsFailures() = runBlocking {
        val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
        val goodId = UUID.randomUUID()
        val badId = UUID.randomUUID()
        val http = RecordingHttp { req ->
            if (goodId.toString() in req.url) HttpResponse(200, checker128)
            else HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.request(goodId))
            assertTrue(fetcher.request(badId))

            withTimeout(5_000) {
                while (fetcher.peek(goodId) == null || fetcher.failure(badId) == null) delay(10)
            }

            assertNotNull(fetcher.peek(goodId))
            fetcher.release(goodId)
            assertNull("released texture pixels must be dropped from session heap", fetcher.peek(goodId))

            fetcher.release(badId)
            assertNotNull("failed texture entry must be retained after release", fetcher.failure(badId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun textureFetcherRequestAvatarProgressivePromotesToFullTexture() = runBlocking {
        val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
        val texId = UUID.randomUUID()
        val http = RecordingHttp { HttpResponse(200, checker128) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.requestAvatarProgressive(texId))
            withTimeout(5_000) {
                while (fetcher.peek(texId) == null) delay(10)
            }
            val full = fetcher.peek(texId)!!
            assertEquals(128, full.width)
            assertEquals(128, full.height)
        } finally {
            scope.cancel()
        }
    }
}
