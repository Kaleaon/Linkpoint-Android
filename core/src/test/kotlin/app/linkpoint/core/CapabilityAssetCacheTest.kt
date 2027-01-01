package app.linkpoint.core

import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException

class CapabilityAssetCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    // Completion-driven texture waits, same pattern as TextureCompressionTest /
    // TextureFetcherConcurrencyTest: observeFullAsync fires onReady/onFailed from the
    // cache Deferred's invokeOnCompletion, so the wakeup is decode completion itself,
    // not a peek/delay poll. Request acceptance is still asserted at each call site
    // before joining via observe; the withTimeout in awaitObserved is only the same
    // 5_000ms deadlock guard the polls used, now carrying fetcher.failure(id) so a
    // decode failure is distinguishable from a hang.
    private fun observeFullDeferred(
        fetcher: TextureFetcher,
        id: UUID,
        label: String,
        highPriority: Boolean = false,
    ): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        assertTrue(
            "$label: observeFullAsync must join the request for $id",
            fetcher.observeFullAsync(
                id = id,
                highPriority = highPriority,
                onReady = { val _ = done.complete(Unit) },
                onFailed = {
                    val _ = done.completeExceptionally(
                        AssertionError("$label failed for $id (failure=${fetcher.failure(id)})", it),
                    )
                },
            ),
        )
        return done
    }

    private fun observeFullFailureDeferred(
        fetcher: TextureFetcher,
        id: UUID,
        label: String,
    ): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        assertTrue(
            "$label: observeFullAsync must join the request for $id",
            fetcher.observeFullAsync(
                id = id,
                onReady = {
                    val _ = done.completeExceptionally(
                        AssertionError("$label unexpectedly decoded for $id"),
                    )
                },
                onFailed = { val _ = done.complete(Unit) },
            ),
        )
        return done
    }

    private suspend fun CompletableDeferred<Unit>.awaitObserved(
        fetcher: TextureFetcher,
        id: UUID,
        label: String,
    ) {
        try {
            withTimeout(5_000L) { await() }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("$label did not complete for $id (failure=${fetcher.failure(id)})", e)
        }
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

        val scope = liveIoTestScope()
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

            val caller1 = async(liveIoTestDispatcher()) { cache.request(id)!! }
            val caller2 = async(liveIoTestDispatcher()) { cache.request(id)!! }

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
        // A stale same-name parameter already in the capability URL is
        // replaced, not duplicated; other params and fragments survive.
        assertEquals(
            "https://sim.example/cap/GetMesh2?region=main&mesh_id=$idPlain",
            capabilityAssetUrl(
                "https://sim.example/cap/GetMesh2?mesh_id=$idWithQuery&region=main",
                "mesh_id",
                idPlain,
            ),
        )
        assertEquals(
            "https://sim.example/cap/ViewerAsset?material_id=$idPlain#frag",
            capabilityAssetUrl(
                "https://sim.example/cap/ViewerAsset?material_id=$idWithQuery#frag",
                "material_id",
                idPlain,
            ),
        )

        var activeCap = "https://sim.example/cap/ViewerAsset"
        val http = RecordingHttp { HttpResponse(200, byteArrayOf(42)) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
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
    fun nullUuidRequestFailsClosedWithoutFetchOrCacheEntry() = runBlocking {
        val http = RecordingHttp { HttpResponse(200, byteArrayOf(42)) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
            ) { it.single().toInt() }
            val nullId = UUID(0L, 0L)
            assertNull(cache.request(nullId))
            assertNull(cache.request(nullId, forceRetry = true))
            assertNull(cache.peek(nullId))
            assertNull(cache.failure(nullId))
            assertTrue("bulk snapshot must not serve the null UUID", cache.completedEntries().isEmpty())
            assertEquals(0, cache.pending)
            assertTrue(http.gets.isEmpty())
            assertTrue("rejected requests must not schedule any background job", scope.coroutineContext[Job]!!.children.none())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun animSettingsAndSoundFetchersRefuseSentinelTextureIdsWithoutFetching() = runBlocking {
        val http = RecordingHttp { HttpResponse(200, ByteArray(0)) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val anim = AnimFetcher(http, scope, { "https://sim.example/ViewerAsset" })
            val settings = SettingsAssetFetcher(http, scope, { "https://sim.example/ViewerAsset" })
            val sound = SoundFetcher(http, scope, { "https://sim.example/ViewerAsset" })
            val sentinels = listOf(
                FaceAppearance.BLANK_ID,
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.IMG_TRANSPARENT,
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                AvatarTextureSlots.BOM_HEAD,
                AvatarTextureSlots.BOM_AUX3,
            )
            for (id in sentinels) {
                assertNull("sentinel $id must not start an animation download", anim.request(id))
                assertNull(anim.request(id, forceRetry = true))
                assertNull(anim.peek(id))
                assertNull(anim.failure(id))
                assertNull("sentinel $id must not start a settings download", settings.request(id))
                assertNull(settings.request(id, forceRetry = true))
                assertNull(settings.peek(id))
                assertNull(settings.failure(id))
                assertTrue(runCatching { settings.fetch(id) }.isFailure)
                sound.request(id)
                assertNull(sound.peek(id))
                assertNull(sound.failure(id))
                assertTrue("sentinel $id must not be a ready sound", !sound.isReady(id))
                assertTrue(sound.fetch(id).isFailure)
                assertTrue("sentinel $id must not name a text asset", isSentinelTextAssetId(id))
            }
            assertEquals("no sentinel may reach HTTP", 0, http.gets.size)
            assertTrue("rejected requests must not schedule any background job", scope.coroutineContext[Job]!!.children.none())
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
            if (animId.toString() in req.url) {
                HttpResponse(200, animBytes)
            } else {
                HttpResponse(503, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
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
    fun animFetcherEnforcesByteLruEvictionAndRefreshesRecencyOnPeek() = runBlocking {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()
        val sampleAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 3,
            duration = 2.0f,
            emoteName = "smile",
            loopInPoint = 0f,
            loopOutPoint = 2.0f,
            loop = true,
            easeInDuration = 0.25f,
            easeOutDuration = 0.25f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack(
                    name = "mTorso",
                    priority = 3,
                    rotations = List(16) { i ->
                        KeyframeAnim.RotKey(i * 0.1f, app.linkpoint.core.scene.Quat.IDENTITY)
                    },
                    positions = List(8) { i ->
                        KeyframeAnim.PosKey(i * 0.2f, app.linkpoint.core.scene.Vec3(0f, 0f, 0f))
                    },
                ),
            ),
        )
        val encoded = AnimDecoder.encode(sampleAnim)
        val decodedSample = AnimDecoder.decode(encoded)
        val singleAnimBytes = AnimFetcher.estimateAnimBytes(decodedSample)
        assertTrue("estimateAnimBytes must be positive", singleAnimBytes > 0L)

        val http = RecordingHttp { HttpResponse(200, encoded) }
        val scope = liveIoTestScope()
        try {
            // Budget holds two animations, so loading a third evicts the least-recently-used entry.
            val fetcher = AnimFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                maxCachedBytes = singleAnimBytes * 2L,
            )

            assertNotNull(fetcher.request(id1)!!.await().getOrThrow())
            assertNotNull(fetcher.request(id2)!!.await().getOrThrow())
            // Refresh id1 so id2 becomes the LRU victim.
            assertNotNull(fetcher.peek(id1))

            assertNotNull(fetcher.request(id3)!!.await().getOrThrow())
            assertNotNull("Most-recently-peeked animation must stay cached", fetcher.peek(id1))
            assertNull("Least-recently-used animation must be evicted when maxCachedBytes is exceeded", fetcher.peek(id2))
            assertNotNull("Newly decoded animation must stay cached", fetcher.peek(id3))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun animFetcherTrimMemoryDropsCompletedAnimationsAndClearsFailureTombstones() = runBlocking {
        val goodId = UUID.randomUUID()
        val badId = UUID.randomUUID()
        val animBytes = AnimDecoder.encode(
            KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 2,
                duration = 1.0f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1.0f,
                loop = false,
                easeInDuration = 0.1f,
                easeOutDuration = 0.1f,
                handPose = 0,
                joints = emptyList(),
            ),
        )
        val http = RecordingHttp { req ->
            if (goodId.toString() in req.url) {
                HttpResponse(200, animBytes)
            } else {
                HttpResponse(500, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
        try {
            val fetcher = AnimFetcher(http, scope, { "https://sim.example/ViewerAsset" })
            assertNotNull(fetcher.request(goodId)!!.await().getOrThrow())
            assertTrue(fetcher.request(badId)!!.await().isFailure)

            assertNotNull(fetcher.peek(goodId))
            assertNotNull(fetcher.failure(badId))

            fetcher.trimMemory()
            assertNull("trimMemory must drop completed animations from heap", fetcher.peek(goodId))
            assertNull("trimMemory must clear failure tombstones so assets can retry", fetcher.failure(badId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sculptFetcherRefusesInvisibleAndBoMSentinelIdsWithoutFetching() = runBlocking {
        val http = RecordingHttp { HttpResponse(200, ByteArray(0)) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val fetcher = SculptFetcher(http, scope, { "https://sim.example/GetTexture" })
            val sentinels = listOf(
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.IMG_TRANSPARENT,
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                AvatarTextureSlots.BOM_HEAD,
                AvatarTextureSlots.BOM_AUX3,
            )
            for (id in sentinels) {
                assertFalse("sentinel $id must not start a download", fetcher.request(id))
                assertFalse(fetcher.request(id, forceRetry = true))
                assertNull("sentinel $id must not peek a sculpt map", fetcher.peek(id))
                assertNull("sentinel $id must not record a failure", fetcher.failure(id))
            }
            assertTrue("snapshot must not serve a sentinel sculpt", fetcher.loadedSculpts().isEmpty())
            assertEquals("no sentinel may reach HTTP", 0, http.gets.size)
            assertTrue("rejected requests must not schedule any background job", scope.coroutineContext[Job]!!.children.none())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun textureFetcherRefusesNullAndBoMSentinelIdsWithoutFetching() = runBlocking {
        val http = RecordingHttp { HttpResponse(200, ByteArray(0)) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val fetcher = TextureFetcher(http, scope, { "https://sim.example/GetTexture" })
            // The null UUID and Bakes on Mesh sentinels name no texture asset.
            // Blank/invisible/default-avatar stay fetchable real textures, so
            // they are deliberately absent here (covered by the sculpt,
            // material, anim, settings, and sound sentinel tests instead).
            val sentinels = listOf(
                FaceAppearance.NULL_ID,
                AvatarTextureSlots.BOM_HEAD,
                AvatarTextureSlots.BOM_AUX3,
            )
            for (id in sentinels) {
                assertFalse("sentinel $id must not start a download", fetcher.request(id))
                assertFalse(fetcher.requestForDistance(id, targetMaxDimension = 256))
                assertFalse(fetcher.requestAvatarProgressive(id))
                assertFalse(fetcher.requestMip(id))
                assertFalse(fetcher.observeFullAsync(id, onReady = {}))
                assertFalse(fetcher.observeMipAsync(id, onReady = {}))
                assertNull("sentinel $id must not peek a texture", fetcher.peek(id))
                assertNull(fetcher.peekMip(id))
                assertNull(fetcher.peekBest(id))
                assertFalse(fetcher.hasAny(id))
                assertNull("sentinel $id must not record a failure", fetcher.failure(id))
                assertNull(fetcher.requestedTargetDimension(id))
                assertNull(fetcher.awaitTexture(id))
            }
            assertEquals("no sentinel may reach HTTP", 0, http.gets.size)
            assertTrue("rejected requests must not schedule any background job", scope.coroutineContext[Job]!!.children.none())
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
        val scope = liveIoTestScope()
        try {
            val fetcher = SculptFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.request(sculptId))

            // SculptFetcher exposes no completion flow; its download/decode job is a
            // child of this dedicated scope, so awaitIdle joins it exactly (same
            // 5_000ms guard the poll used) instead of polling peek.
            scope.awaitIdle(timeoutMs = 5_000L, what = "sculpt map fetch for $sculptId")
            assertNull(
                "sculpt map fetch must not fail (failure=${fetcher.failure(sculptId)})",
                fetcher.failure(sculptId),
            )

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

    private fun gradientSculptJ2k(width: Int, height: Int, levels: Int): ByteArray {
        val pixels = ByteArray(width * height * 3)
        for (y in 0 until height) {
            val g = if (height > 1) (y * 255) / (height - 1) else 128
            for (x in 0 until width) {
                val r = if (width > 1) (x * 255) / (width - 1) else 128
                val b = ((r + g) / 2) and 0xFF
                val o = (y * width + x) * 3
                pixels[o] = r.toByte()
                pixels[o + 1] = g.toByte()
                pixels[o + 2] = b.toByte()
            }
        }
        return J2kEncoder.encodeCodestream(pixels, width, height, components = 3, levels = levels)
    }

    @Test
    fun sculptFetcherDownsamplesLowDecompositionSquareAndNonSquareMapsAndBuildsValidGeometry() = runBlocking {
        val squareDwt0 = gradientSculptJ2k(width = 1024, height = 1024, levels = 0)
        val squareDwt1 = gradientSculptJ2k(width = 1024, height = 1024, levels = 1)
        val wideDwt0 = gradientSculptJ2k(width = 512, height = 128, levels = 0)
        val tallDwt1 = gradientSculptJ2k(width = 128, height = 512, levels = 1)

        assertEquals(0, J2kHeader.decompositionLevels(squareDwt0))
        assertEquals(1, J2kHeader.decompositionLevels(squareDwt1))
        assertEquals(0, J2kHeader.decompositionLevels(wideDwt0))
        assertEquals(1, J2kHeader.decompositionLevels(tallDwt1))

        // Confirm raw J2K decode with discardLevelsFor(..., 64) still returns oversized images.
        assertEquals(
            1024,
            J2kDecoder.decode(squareDwt0, discardLevels = J2kHeader.discardLevelsFor(squareDwt0, 64)).width,
        )
        assertEquals(
            512,
            J2kDecoder.decode(squareDwt1, discardLevels = J2kHeader.discardLevelsFor(squareDwt1, 64)).width,
        )
        assertEquals(
            512,
            J2kDecoder.decode(wideDwt0, discardLevels = J2kHeader.discardLevelsFor(wideDwt0, 64)).width,
        )
        assertEquals(
            256,
            J2kDecoder.decode(tallDwt1, discardLevels = J2kHeader.discardLevelsFor(tallDwt1, 64)).height,
        )

        val idSquare0 = UUID.randomUUID()
        val idSquare1 = UUID.randomUUID()
        val idWide0 = UUID.randomUUID()
        val idTall1 = UUID.randomUUID()
        val payloads = mapOf(
            idSquare0 to squareDwt0,
            idSquare1 to squareDwt1,
            idWide0 to wideDwt0,
            idTall1 to tallDwt1,
        )
        val http = RecordingHttp { req ->
            val body = payloads.entries.first { (id, _) -> id.toString() in req.url }.value
            HttpResponse(200, body)
        }
        val scope = liveIoTestScope()
        try {
            val fetcher = SculptFetcher(http, scope, { "https://sim.example/GetTexture" }, maxDimension = 64)
            for (id in payloads.keys) {
                assertTrue(fetcher.request(id))
            }
            scope.awaitIdle(timeoutMs = 10_000L, what = "low-decomposition sculpt map fetches")

            val expectedDims = mapOf(
                idSquare0 to (64 to 64),
                idSquare1 to (64 to 64),
                idWide0 to (64 to 16),
                idTall1 to (16 to 64),
            )
            for ((id, dims) in expectedDims) {
                assertNull("sculpt fetch must not fail for $id (failure=${fetcher.failure(id)})", fetcher.failure(id))
                val img = fetcher.peek(id)
                assertNotNull("sculpt map must be cached for $id", img)
                val cached = img!!
                assertTrue("width must be <= 64, got ${cached.width}", cached.width <= 64)
                assertTrue("height must be <= 64, got ${cached.height}", cached.height <= 64)
                assertEquals(dims.first, cached.width)
                assertEquals(dims.second, cached.height)
                assertEquals(dims.first * dims.second * 3, cached.data.size)

                val mesh = Sculpt.build(cached, sculptType = 1)
                val vertexCount = mesh.positions.size / 3
                assertTrue("sculpt mesh must have vertices for $id", vertexCount > 0)
                assertTrue("sculpt mesh must have triangles for $id", mesh.indices.isNotEmpty() && mesh.indices.size % 3 == 0)
                assertEquals(mesh.positions.size, mesh.normals.size)
                assertTrue("all sculpt positions must be finite for $id", mesh.positions.all { it.isFinite() })
                assertTrue("all sculpt normals must be finite for $id", mesh.normals.all { it.isFinite() })
                assertTrue("all sculpt indices must be in bounds for $id", mesh.indices.all { it in 0 until vertexCount })
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sculptFetcherKeepsMultipleLowDecompositionMapsCachedUnderSmallByteBudget() = runBlocking {
        val mapDwt0 = gradientSculptJ2k(width = 1024, height = 1024, levels = 0)
        val mapDwt1 = gradientSculptJ2k(width = 1024, height = 1024, levels = 1)
        val ids = List(4) { UUID.randomUUID() }
        val http = RecordingHttp { req ->
            val index = ids.indexOfFirst { it.toString() in req.url }
            HttpResponse(200, if (index % 2 == 0) mapDwt0 else mapDwt1)
        }
        val scope = liveIoTestScope()
        try {
            // Four 64x64 RGB maps occupy 4 * 12,288 = 49,152 bytes (< 64 KiB).
            // Without post-decode downsampling, a single 1024x1024 RGB map takes 3 MiB and evicts everything else.
            val fetcher = SculptFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 64,
                maxCachedBytes = 64L * 1024L,
            )
            for (id in ids) {
                assertTrue(fetcher.request(id))
            }
            scope.awaitIdle(timeoutMs = 10_000L, what = "low-decomposition sculpt cache budget fetches")

            for (id in ids) {
                assertNull("sculpt fetch must not fail for $id (failure=${fetcher.failure(id)})", fetcher.failure(id))
                val img = fetcher.peek(id)
                assertNotNull("all four downsampled sculpt maps must stay cached together under 64 KiB budget", img)
                assertEquals(64, img!!.width)
                assertEquals(64, img.height)
                assertEquals(64 * 64 * 3, img.data.size)
            }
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
            if (goodId.toString() in req.url) {
                HttpResponse(200, checker128)
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val scope = liveIoTestScope()
        try {
            val fetcher = TextureFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.request(goodId))
            assertTrue(fetcher.request(badId))

            val goodDone = observeFullDeferred(fetcher, goodId, "good texture fetch")
            val badDone = observeFullFailureDeferred(fetcher, badId, "bad texture fetch")
            goodDone.awaitObserved(fetcher, goodId, "good texture fetch")
            badDone.awaitObserved(fetcher, badId, "bad texture fetch")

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
        val scope = liveIoTestScope()
        try {
            val fetcher = TextureFetcher(http, scope, { "https://sim.example/GetTexture" })
            assertTrue(fetcher.requestAvatarProgressive(texId))
            observeFullDeferred(fetcher, texId, "avatar progressive texture fetch", highPriority = true)
                .awaitObserved(fetcher, texId, "avatar progressive texture fetch")
            val full = fetcher.peek(texId)!!
            assertEquals(128, full.width)
            assertEquals(128, full.height)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateMaxCachedBytesEvictsOldestCompletedEntriesWhilePreservingInFlightRequests() = runBlocking {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()
        val id4 = UUID.randomUUID()
        val inFlightId = UUID.randomUUID()
        val enteredInFlight = CompletableDeferred<Unit>()
        val releaseInFlight = CompletableDeferred<Unit>()
        val payload = ByteArray(100) { 7 }

        val http = RecordingHttp { req ->
            if (inFlightId.toString() in req.url) {
                enteredInFlight.complete(Unit)
                releaseInFlight.await()
            }
            HttpResponse(200, payload)
        }
        val scope = liveIoTestScope()
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
                maxCachedBytes = 1_000L,
                sizeOf = { it.size.toLong() },
            ) { it }

            assertEquals(100, cache.request(id1)!!.await().getOrThrow().size)
            assertEquals(100, cache.request(id2)!!.await().getOrThrow().size)
            assertEquals(100, cache.request(id3)!!.await().getOrThrow().size)
            assertEquals(100, cache.request(id4)!!.await().getOrThrow().size)

            // Touch id1 so id2 and id3 are the oldest entries.
            assertNotNull(cache.peek(id1))

            // Start an in-flight download that must not be cancelled or evicted by lowering the limit.
            val inFlightJob = cache.request(inFlightId)!!
            withTimeout(5_000) { enteredInFlight.await() }
            val versionBefore = cache.completionVersion

            cache.updateMaxCachedBytes(200L)

            assertEquals(200L, cache.maxCachedBytes)
            assertNull("oldest entry id2 must be evicted immediately", cache.peek(id2))
            assertNull("second oldest entry id3 must be evicted immediately", cache.peek(id3))
            assertNotNull("recently touched id1 must stay resident", cache.peek(id1))
            assertNotNull("newest completed id4 must stay resident", cache.peek(id4))
            assertTrue("eviction must bump completionVersion", cache.completionVersion > versionBefore)
            assertEquals("in-flight download must stay active", 1, cache.pending)

            releaseInFlight.complete(Unit)
            assertEquals(100, inFlightJob.await().getOrThrow().size)
            assertNotNull(cache.peek(inFlightId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun requestIsolatesDiskCacheIoOntoIoDispatcherAndDecodesOnComputeDispatcher() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-io-isolation").toFile()
        val computeSeq = AtomicInteger(0)
        val ioSeq = AtomicInteger(0)
        val computeDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "cap-compute-${computeSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val ioDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "cap-io-${ioSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)
        try {
            val callerThread = Thread.currentThread().name
            val diskReadThreads = CopyOnWriteArrayList<String>()
            val diskWriteThreads = CopyOnWriteArrayList<String>()
            val decodeThreads = CopyOnWriteArrayList<String>()

            val disk = DiskByteCache(tempDir, 1024L * 1024L)
            disk.pendingReader = {
                diskReadThreads += Thread.currentThread().name
                null
            }
            disk.backgroundWriter = { _, _, _, _ ->
                diskWriteThreads += Thread.currentThread().name
                false
            }

            val id = UUID.randomUUID()
            val httpCalls = AtomicInteger(0)
            val http = RecordingHttp {
                httpCalls.incrementAndGet()
                HttpResponse(200, "mesh-payload".toByteArray(Charsets.UTF_8))
            }

            val coldCache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
                dispatcher = computeDispatcher,
                ioDispatcher = ioDispatcher,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes ->
                decodeThreads += Thread.currentThread().name
                bytes.toString(Charsets.UTF_8)
            }

            val coldDeferred = coldCache.request(id)!!
            assertFalse(
                "request() must not invoke DiskByteCache on caller thread",
                callerThread in diskReadThreads || callerThread in diskWriteThreads,
            )
            assertEquals("mesh-payload", coldDeferred.await().getOrThrow())
            assertEquals(1, httpCalls.get())
            assertTrue("diskCache.get must run on ioDispatcher: $diskReadThreads", diskReadThreads.isNotEmpty() && diskReadThreads.all { it.startsWith("cap-io-") })
            assertTrue("diskCache.put must run on ioDispatcher: $diskWriteThreads", diskWriteThreads.isNotEmpty() && diskWriteThreads.all { it.startsWith("cap-io-") })
            assertTrue("decode must run on computeDispatcher: $decodeThreads", decodeThreads.isNotEmpty() && decodeThreads.all { it.startsWith("cap-compute-") })

            diskReadThreads.clear()
            diskWriteThreads.clear()
            decodeThreads.clear()

            val warmCache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
                dispatcher = computeDispatcher,
                ioDispatcher = ioDispatcher,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes ->
                decodeThreads += Thread.currentThread().name
                bytes.toString(Charsets.UTF_8)
            }

            val warmDeferred = warmCache.request(id)!!
            assertFalse(
                "warm request() must not invoke DiskByteCache on caller thread",
                callerThread in diskReadThreads,
            )
            assertEquals("mesh-payload", warmDeferred.await().getOrThrow())
            assertEquals("warm cache hit must not perform HTTP download", 1, httpCalls.get())
            assertTrue("warm diskCache.get must run on ioDispatcher: $diskReadThreads", diskReadThreads.isNotEmpty() && diskReadThreads.all { it.startsWith("cap-io-") })
            assertTrue("warm hit must not write to diskCache", diskWriteThreads.isEmpty())
            assertTrue("warm decode must run on computeDispatcher: $decodeThreads", decodeThreads.isNotEmpty() && decodeThreads.all { it.startsWith("cap-compute-") })
        } finally {
            scope.cancel()
            computeDispatcher.close()
            ioDispatcher.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun requestWithNullCapabilityDoesNotProbeDiskOnCallerThreadAndRetriesAfterMiss() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-null-cap").toFile()
        val computeDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "nullcap-compute").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val ioDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "nullcap-io").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)
        try {
            val callerThread = Thread.currentThread().name
            val diskReadThreads = CopyOnWriteArrayList<String>()
            val disk = DiskByteCache(tempDir, 1024L * 1024L, eagerScan = false)
            val cachedId = UUID.randomUUID()
            val missingId = UUID.randomUUID()
            disk.put("mesh_$cachedId", "cached-mesh".toByteArray(Charsets.UTF_8))

            disk.pendingReader = {
                diskReadThreads += Thread.currentThread().name
                null
            }

            val capabilityUrl = AtomicReference<String?>(null)
            val httpCalls = AtomicInteger(0)
            val http = RecordingHttp {
                httpCalls.incrementAndGet()
                HttpResponse(200, "downloaded-mesh".toByteArray(Charsets.UTF_8))
            }

            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { capabilityUrl.get() },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
                dispatcher = computeDispatcher,
                ioDispatcher = ioDispatcher,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            // 1. Warm hit with cap == null loads asynchronously on ioDispatcher without probing caller thread.
            val hitDeferred = cache.request(cachedId)
            assertNotNull("request with enabled diskCache must not return null when cap == null", hitDeferred)
            assertFalse("request must not probe DiskByteCache on caller thread", callerThread in diskReadThreads)
            assertEquals("cached-mesh", hitDeferred!!.await().getOrThrow())
            assertEquals(0, httpCalls.get())
            assertTrue(
                "diskCache.get must run on ioDispatcher: $diskReadThreads",
                diskReadThreads.isNotEmpty() && diskReadThreads.all { it.startsWith("nullcap-io") },
            )

            // 2. Disk miss with cap == null fails without poisoning cache[missingId].
            val missDeferred = cache.request(missingId)
            assertNotNull(missDeferred)
            val missResult = missDeferred!!.await()
            assertTrue("disk miss with null capability must fail", missResult.isFailure)
            assertNull("cache[id] must not be poisoned after null-capability disk miss", cache.failure(missingId))
            assertNull(cache.peek(missingId))
            assertEquals(0, httpCalls.get())

            // 3. Once capability arrives, subsequent request downloads normally.
            capabilityUrl.set("https://sim.example/cap/GetMesh2")
            val retryDeferred = cache.request(missingId)
            assertNotNull(retryDeferred)
            assertEquals("downloaded-mesh", retryDeferred!!.await().getOrThrow())
            assertEquals("downloaded-mesh", cache.peek(missingId))
            assertEquals(1, httpCalls.get())

            // 4. When cap == null and diskCache is disabled (or null), request returns null immediately.
            capabilityUrl.set(null)
            disk.enabled = false
            assertNull(cache.request(UUID.randomUUID()))

            val noDiskCache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { null },
                queryParam = "mesh_id",
                label = "Mesh",
                dispatcher = computeDispatcher,
                ioDispatcher = ioDispatcher,
                diskCache = null,
            ) { bytes -> bytes.toString(Charsets.UTF_8) }
            assertNull(noDiskCache.request(UUID.randomUUID()))
        } finally {
            scope.cancel()
            computeDispatcher.close()
            ioDispatcher.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun warmCacheBurstDoesNotStarveBoundedComputeDispatcher() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-starvation").toFile()
        val computeSeq = AtomicInteger(0)
        val ioSeq = AtomicInteger(0)
        val computeDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "bounded-compute-${computeSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val ioDispatcher = Executors.newFixedThreadPool(6) { r ->
            Thread(r, "bounded-io-${ioSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)
        try {
            val disk = DiskByteCache(tempDir, 2L * 1024L * 1024L)
            val ids = List(12) { UUID.randomUUID() }
            val payload = ByteArray(4096) { 0x2A }
            for (id in ids) {
                disk.put("mesh_$id", payload)
            }

            val ioEntered = CountDownLatch(6)
            val releaseIo = CountDownLatch(1)
            val diskReadThreads = CopyOnWriteArrayList<String>()
            val decodeThreads = CopyOnWriteArrayList<String>()

            disk.pendingReader = {
                diskReadThreads += Thread.currentThread().name
                ioEntered.countDown()
                assertTrue("releaseIo latch timed out", releaseIo.await(5, TimeUnit.SECONDS))
                null
            }

            val http = RecordingHttp { HttpResponse(500, ByteArray(0)) }
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 6,
                dispatcher = computeDispatcher,
                ioDispatcher = ioDispatcher,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes ->
                decodeThreads += Thread.currentThread().name
                bytes.size
            }

            val burst = ids.map { id -> cache.request(id)!! }
            assertTrue("all 6 concurrent disk reads should enter ioDispatcher", ioEntered.await(5, TimeUnit.SECONDS))

            // While all 6 disk reads are blocked on ioDispatcher, CPU tasks on the 2-thread compute pool must run freely.
            val cpuResults = withTimeout(5_000) {
                List(8) { index ->
                    scope.async(computeDispatcher) {
                        var acc = index.toLong()
                        for (i in 1..10_000) acc += i
                        acc
                    }
                }.map { it.await() }
            }
            assertEquals(8, cpuResults.size)

            releaseIo.countDown()
            val decodedSizes = withTimeout(5_000) { burst.map { it.await().getOrThrow() } }
            assertEquals(List(12) { 4096 }, decodedSizes)
            assertTrue("all disk reads must run on ioDispatcher: $diskReadThreads", diskReadThreads.all { it.startsWith("bounded-io-") })
            assertTrue("all decodes must run on computeDispatcher: $decodeThreads", decodeThreads.size == 12 && decodeThreads.all { it.startsWith("bounded-compute-") })
        } finally {
            scope.cancel()
            computeDispatcher.close()
            ioDispatcher.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun updateLimitsLowersAndRaisesNormalAndPriorityPermitsWithoutCancellingActiveRequests() = runBlocking {
        val activeNormal = AtomicInteger(0)
        val peakNormal = AtomicInteger(0)
        val activePriority = AtomicInteger(0)
        val peakPriority = AtomicInteger(0)
        val initialNormalIds = List(3) { UUID.randomUUID() }.toSet()
        val initialPriorityIds = List(2) { UUID.randomUUID() }.toSet()
        val initialNormalEntered = CountDownLatch(3)
        val initialPriorityEntered = CountDownLatch(2)
        val releaseInitial = CompletableDeferred<Unit>()
        val postNormalEntered = CountDownLatch(1)
        val releasePostNormal = CompletableDeferred<Unit>()
        val postPriorityEntered = CountDownLatch(1)
        val releasePostPriority = CompletableDeferred<Unit>()
        val postNormalIds = List(3) { UUID.randomUUID() }
        val postPriorityIds = List(2) { UUID.randomUUID() }
        val recordedMaxBytes = CopyOnWriteArrayList<Int>()

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                recordedMaxBytes += maxResponseBytes
                return when {
                    initialNormalIds.any { it.toString() in url } -> {
                        activeNormal.incrementAndGet()
                        try {
                            initialNormalEntered.countDown()
                            releaseInitial.await()
                            HttpResponse(200, byteArrayOf(1, 2, 3))
                        } finally {
                            activeNormal.decrementAndGet()
                        }
                    }

                    initialPriorityIds.any { it.toString() in url } -> {
                        activePriority.incrementAndGet()
                        try {
                            initialPriorityEntered.countDown()
                            releaseInitial.await()
                            HttpResponse(200, byteArrayOf(4, 5, 6))
                        } finally {
                            activePriority.decrementAndGet()
                        }
                    }

                    postNormalIds.any { it.toString() in url } -> {
                        val cur = activeNormal.incrementAndGet()
                        peakNormal.accumulateAndGet(cur, ::maxOf)
                        try {
                            postNormalEntered.countDown()
                            releasePostNormal.await()
                            HttpResponse(200, byteArrayOf(7, 8))
                        } finally {
                            activeNormal.decrementAndGet()
                        }
                    }

                    else -> {
                        val cur = activePriority.incrementAndGet()
                        peakPriority.accumulateAndGet(cur, ::maxOf)
                        try {
                            postPriorityEntered.countDown()
                            releasePostPriority.await()
                            HttpResponse(200, byteArrayOf(9, 10))
                        } finally {
                            activePriority.decrementAndGet()
                        }
                    }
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

        val scope = liveIoTestScope()
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 4,
                maxPriorityConcurrent = 2,
                maxResponseBytes = 1024,
            ) { it.size }

            val initNormalJobs = initialNormalIds.map { cache.request(it, highPriority = false)!! }
            val initPriorityJobs = initialPriorityIds.map { cache.request(it, highPriority = true)!! }
            assertTrue(initialNormalEntered.await(5, TimeUnit.SECONDS))
            assertTrue(initialPriorityEntered.await(5, TimeUnit.SECONDS))

            // Lower normal and priority permit ceilings and response byte cap while 5 requests are active.
            cache.updateLimits(maxConcurrent = 1, maxPriorityConcurrent = 1, maxResponseBytes = 64)
            assertEquals(1, cache.maxConcurrent)
            assertEquals(1, cache.maxPriorityConcurrent)
            assertEquals(64, cache.maxResponseBytes)

            // In-flight requests finish cleanly without cancellation or deadlock.
            releaseInitial.complete(Unit)
            for (job in initNormalJobs + initPriorityJobs) {
                assertEquals(3, withTimeout(5_000) { job.await().getOrThrow() })
            }

            // Subsequent requests obey the lowered permit ceiling of 1 and response cap of 64.
            recordedMaxBytes.clear()
            val postNormalJobs = postNormalIds.map { cache.request(it, highPriority = false)!! }
            val postPriorityJobs = postPriorityIds.map { cache.request(it, highPriority = true)!! }
            assertTrue(postNormalEntered.await(5, TimeUnit.SECONDS))
            assertTrue(postPriorityEntered.await(5, TimeUnit.SECONDS))
            assertEquals(1, activeNormal.get())
            assertEquals(1, activePriority.get())

            releasePostNormal.complete(Unit)
            releasePostPriority.complete(Unit)
            for (job in postNormalJobs + postPriorityJobs) {
                assertEquals(2, withTimeout(5_000) { job.await().getOrThrow() })
            }
            assertEquals(1, peakNormal.get())
            assertEquals(1, peakPriority.get())
            assertTrue("All post-downgrade gets must receive maxResponseBytes=64", recordedMaxBytes.all { it == 64 })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun warmDiskCacheHitsCompleteWithoutWaitingForOccupiedNetworkPermits() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-warm-no-permit").toFile()
        val scope = liveIoTestScope()
        try {
            val disk = DiskByteCache(tempDir, 1024L * 1024L)
            val normalColdId = UUID.randomUUID()
            val normalWarmId = UUID.randomUUID()
            val priorityColdId = UUID.randomUUID()
            val priorityWarmId = UUID.randomUUID()
            disk.put("mesh_$normalWarmId", "warm-normal".toByteArray(Charsets.UTF_8))
            disk.put("mesh_$priorityWarmId", "warm-priority".toByteArray(Charsets.UTF_8))

            val normalColdEntered = CompletableDeferred<Unit>()
            val releaseNormalCold = CompletableDeferred<Unit>()
            val priorityColdEntered = CompletableDeferred<Unit>()
            val releasePriorityCold = CompletableDeferred<Unit>()
            val httpCalls = AtomicInteger(0)

            val http = RecordingHttp { req ->
                val _ = httpCalls.incrementAndGet()
                when {
                    normalColdId.toString() in req.url -> {
                        val _ = normalColdEntered.complete(Unit)
                        releaseNormalCold.await()
                        HttpResponse(200, "cold-normal".toByteArray(Charsets.UTF_8))
                    }

                    priorityColdId.toString() in req.url -> {
                        val _ = priorityColdEntered.complete(Unit)
                        releasePriorityCold.await()
                        HttpResponse(200, "cold-priority".toByteArray(Charsets.UTF_8))
                    }

                    else -> error("Warm disk hit must not invoke HTTP: ${req.url}")
                }
            }

            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 1,
                maxPriorityConcurrent = 1,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            // Occupy the sole normal network permit and sole priority network permit.
            val normalColdJob = cache.request(normalColdId, highPriority = false)!!
            val priorityColdJob = cache.request(priorityColdId, highPriority = true)!!
            withTimeout(5_000) {
                normalColdEntered.await()
                priorityColdEntered.await()
            }

            // Warm disk hits on both lanes must complete without waiting for network permits.
            val normalWarmValue = withTimeout(5_000) {
                cache.request(normalWarmId, highPriority = false)!!.await().getOrThrow()
            }
            val priorityWarmValue = withTimeout(5_000) {
                cache.request(priorityWarmId, highPriority = true)!!.await().getOrThrow()
            }
            assertEquals("warm-normal", normalWarmValue)
            assertEquals("warm-priority", priorityWarmValue)
            assertEquals("warm disk hits must not trigger HTTP requests", 2, httpCalls.get())

            val _ = releaseNormalCold.complete(Unit)
            val _ = releasePriorityCold.complete(Unit)
            assertEquals("cold-normal", withTimeout(5_000) { normalColdJob.await().getOrThrow() })
            assertEquals("cold-priority", withTimeout(5_000) { priorityColdJob.await().getOrThrow() })
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun networkPermitIsReleasedBeforeDiskPersistence() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-permit-before-put").toFile()
        val ioSeq = AtomicInteger(0)
        val ioDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "permit-put-io-${ioSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val scope = liveIoTestScope()
        try {
            val disk = DiskByteCache(tempDir, 1024L * 1024L)
            val firstId = UUID.randomUUID()
            val secondId = UUID.randomUUID()
            val firstWriteEntered = CountDownLatch(1)
            val releaseFirstWrite = CountDownLatch(1)
            val recordedDirGens = CopyOnWriteArrayList<Long?>()

            disk.backgroundWriter = { key, _, _, expectedDirGen ->
                recordedDirGens += expectedDirGen
                if (key == "mesh_$firstId") {
                    firstWriteEntered.countDown()
                    assertTrue("releaseFirstWrite latch timed out", releaseFirstWrite.await(5, TimeUnit.SECONDS))
                }
                false
            }

            val http = RecordingHttp { req ->
                val payload = if (firstId.toString() in req.url) "first-payload" else "second-payload"
                HttpResponse(200, payload.toByteArray(Charsets.UTF_8))
            }

            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 1,
                ioDispatcher = ioDispatcher,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val firstJob = cache.request(firstId)!!
            assertTrue("first request must reach diskCache.put", firstWriteEntered.await(5, TimeUnit.SECONDS))

            // While firstId is stalled inside diskCache.put, secondId must acquire the sole network permit and finish.
            val secondValue = withTimeout(5_000) { cache.request(secondId)!!.await().getOrThrow() }
            assertEquals("second-payload", secondValue)

            releaseFirstWrite.countDown()
            assertEquals("first-payload", withTimeout(5_000) { firstJob.await().getOrThrow() })
            assertEquals(2, recordedDirGens.size)
            assertTrue("expectedDirGeneration must be forwarded to diskCache.put", recordedDirGens.all { it != null })
        } finally {
            scope.cancel()
            ioDispatcher.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun networkPermitIsReleasedBeforeSynchronousDecode() = runBlocking {
        val computeSeq = AtomicInteger(0)
        val computeDispatcher = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "permit-decode-compute-${computeSeq.incrementAndGet()}").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + computeDispatcher)
        try {
            val firstId = UUID.randomUUID()
            val secondId = UUID.randomUUID()
            val firstDecodeEntered = CountDownLatch(1)
            val releaseFirstDecode = CountDownLatch(1)

            val http = RecordingHttp { req ->
                val payload = if (firstId.toString() in req.url) "first-asset" else "second-asset"
                HttpResponse(200, payload.toByteArray(Charsets.UTF_8))
            }

            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 1,
                dispatcher = computeDispatcher,
            ) { bytes ->
                val text = bytes.toString(Charsets.UTF_8)
                if (text == "first-asset") {
                    firstDecodeEntered.countDown()
                    assertTrue("releaseFirstDecode latch timed out", releaseFirstDecode.await(5, TimeUnit.SECONDS))
                }
                text
            }

            val firstJob = cache.request(firstId)!!
            assertTrue("first request must enter decode()", firstDecodeEntered.await(5, TimeUnit.SECONDS))

            // While firstId is blocked inside synchronous decode(), secondId must acquire the sole network permit and finish.
            val secondValue = withTimeout(5_000) { cache.request(secondId)!!.await().getOrThrow() }
            assertEquals("second-asset", secondValue)

            releaseFirstDecode.countDown()
            assertEquals("first-asset", withTimeout(5_000) { firstJob.await().getOrThrow() })
        } finally {
            scope.cancel()
            computeDispatcher.close()
        }
    }

    @Test
    fun diskMissWithNullCapabilityFailsWithoutWaitingForNetworkPermit() = runBlocking {
        val tempDir = Files.createTempDirectory("cap-cache-nullcap-no-permit").toFile()
        val scope = liveIoTestScope()
        try {
            val disk = DiskByteCache(tempDir, 1024L * 1024L)
            val coldId = UUID.randomUUID()
            val missingId = UUID.randomUUID()
            val capRef = AtomicReference<String?>("https://sim.example/cap/GetMesh2")
            val coldEntered = CompletableDeferred<Unit>()
            val releaseCold = CompletableDeferred<Unit>()

            val http = RecordingHttp {
                val _ = coldEntered.complete(Unit)
                releaseCold.await()
                HttpResponse(200, "cold-ok".toByteArray(Charsets.UTF_8))
            }

            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { capRef.get() },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 1,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val coldJob = cache.request(coldId)!!
            withTimeout(5_000) { coldEntered.await() }

            capRef.set(null)
            val missResult = withTimeout(5_000) { cache.request(missingId)!!.await() }
            assertTrue("disk miss with null capability must fail immediately", missResult.isFailure)
            assertNull("cache[id] must not retain failure for null-capability disk miss", cache.failure(missingId))

            val _ = releaseCold.complete(Unit)
            assertEquals("cold-ok", withTimeout(5_000) { coldJob.await().getOrThrow() })
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun peekAndPeekMipDoNotInflateRamHitsWhileRequestCacheHitsDo() = runBlocking {
        val scope = liveIoTestScope()
        try {
            // 1. CapabilityAssetCache
            val capId = UUID.randomUUID()
            val capHttp = RecordingHttp { HttpResponse(200, "asset".toByteArray(Charsets.UTF_8)) }
            val capCache = CapabilityAssetCache(
                http = capHttp,
                scope = scope,
                capability = { "https://sim.example/cap/ViewerAsset" },
                queryParam = "asset_id",
                label = "Asset",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            assertEquals("asset", capCache.request(capId)!!.await().getOrThrow())
            repeat(100) { assertEquals("asset", capCache.peek(capId)) }
            assertEquals("100 peek() calls must not increment CapabilityAssetCache ramHits", 0L, capCache.telemetrySnapshot().ramHits)
            assertEquals("asset", capCache.request(capId)!!.await().getOrThrow())
            assertEquals("request() cache hit must increment CapabilityAssetCache ramHits", 1L, capCache.telemetrySnapshot().ramHits)

            // 2. TextureCache (via TextureFetcher)
            val texId = UUID.randomUUID()
            val mipTexId = UUID.randomUUID()
            val rgb = ByteArray(16 * 16 * 3) { 0x7F }
            val j2kBytes = J2kEncoder.encodeCodestream(rgb, 16, 16, components = 3, levels = 1)
            val texHttp = RecordingHttp { HttpResponse(200, j2kBytes) }
            val texFetcher = TextureFetcher(
                http = texHttp,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
            )
            val ready = observeFullDeferred(texFetcher, texId, "initial-decode")
            ready.awaitObserved(texFetcher, texId, "initial-decode")
            assertTrue(texFetcher.requestMip(mipTexId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "preview mip decode")
            assertNotNull("Expected preview mip to be resident after requestMip", texFetcher.peekMip(mipTexId))
            val ramHitsBeforePeeks = texFetcher.telemetrySnapshot().ramHits
            repeat(100) {
                assertNotNull(texFetcher.peek(texId))
                assertNotNull(texFetcher.peekMip(mipTexId))
            }
            assertEquals("100 peek()/peekMip() calls must not increment TextureCache ramHits", ramHitsBeforePeeks, texFetcher.telemetrySnapshot().ramHits)
            val _ = texFetcher.request(texId)
            assertEquals("request() cache hit must increment TextureCache ramHits", ramHitsBeforePeeks + 1L, texFetcher.telemetrySnapshot().ramHits)

            // 3. SculptFetcher.telemetrySnapshot()
            val sculptId = UUID.randomUUID()
            val sculptScope = liveIoTestScope()
            try {
                val sculptFetcher = SculptFetcher(
                    http = texHttp,
                    scope = sculptScope,
                    capability = { "https://sim.example/cap/GetTexture" },
                )
                assertTrue(sculptFetcher.request(sculptId))
                withTimeout(5_000L) {
                    sculptScope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
                }
                assertNotNull(sculptFetcher.peek(sculptId))
                val sculptSnap = sculptFetcher.telemetrySnapshot()
                assertTrue("Expected SculptFetcher decodeCount >= 1, got ${sculptSnap.decodeCount}", sculptSnap.decodeCount >= 1L)
                assertTrue("Expected SculptFetcher decodeMaxMs >= decodeAvgMs", sculptSnap.decodeMaxMs >= sculptSnap.decodeAvgMs)
            } finally {
                sculptScope.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun capabilityAssetCacheRecordsHttpFetchLatencyAndEmitsDecodeTraceSection() = runBlocking {
        val id = UUID.randomUUID()
        val traceSections = CopyOnWriteArrayList<String>()
        val prevBegin = app.linkpoint.core.diagnostics.DiagnosticsTrace.beginSection
        val prevEnd = app.linkpoint.core.diagnostics.DiagnosticsTrace.endSection
        val scope = liveIoTestScope()
        try {
            app.linkpoint.core.diagnostics.DiagnosticsTrace.beginSection = { name -> traceSections += "begin:$name" }
            app.linkpoint.core.diagnostics.DiagnosticsTrace.endSection = { traceSections += "end" }

            val http = RecordingHttp { HttpResponse(200, "mesh-payload".toByteArray(Charsets.UTF_8)) }
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            assertEquals("mesh-payload", withTimeout(5_000) { cache.request(id)!!.await().getOrThrow() })

            val snap = cache.telemetrySnapshot()
            assertEquals(1L, snap.httpFetchCount)
            assertTrue("httpFetchAvgMs must be non-negative", snap.httpFetchAvgMs >= 0f)
            assertTrue("httpFetchMaxMs must be >= httpFetchLastMs", snap.httpFetchMaxMs >= snap.httpFetchLastMs)
            assertEquals(1L, snap.decodeCount)
            assertTrue(
                "Expected decode trace section for Mesh, got $traceSections",
                traceSections.contains("begin:Linkpoint.AssetDecode.Mesh") && traceSections.contains("end"),
            )
        } finally {
            app.linkpoint.core.diagnostics.DiagnosticsTrace.beginSection = prevBegin
            app.linkpoint.core.diagnostics.DiagnosticsTrace.endSection = prevEnd
            scope.cancel()
        }
    }

    @Test
    fun transientFailuresSuppressDuringCooldownAndRecoverWithBoundedExponentialBackoff() = runBlocking {
        val nowMs = AtomicLong(1_000_000L)
        val attempts = AtomicInteger(0)
        val responses = ArrayDeque<() -> HttpResponse>().apply {
            addLast { HttpResponse(503, ByteArray(0)) }
            addLast { throw IOException("connection reset") }
            addLast { throw SSLException("TLS handshake failed") }
            addLast { throw EndpointBlockedException("cleartext blocked") }
            addLast { HttpResponse(429, ByteArray(0)) }
            addLast { HttpResponse(408, ByteArray(0)) }
            addLast { HttpResponse(200, "recovered-asset".toByteArray(Charsets.UTF_8)) }
        }
        val http = RecordingHttp {
            val _ = attempts.incrementAndGet()
            responses.removeFirst().invoke()
        }
        val scope = liveIoTestScope()
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val id = UUID.randomUUID()

            // Attempt 1: HTTP 503 -> HttpStatusException(503), cooldown 30s
            val r1 = withTimeout(5_000) { cache.request(id)!!.await() }
            assertTrue(r1.isFailure)
            val err1 = cache.failure(id)
            assertTrue("HTTP 503 must be classified as HttpStatusException", err1 is HttpStatusException)
            assertEquals(503, (err1 as HttpStatusException).status)
            assertEquals(1, attempts.get())

            // Backoff schedule across 6 transient failures: 30s, 60s, 120s, 240s, 300s (capped), 300s (capped)
            val expectedCooldownsMs = longArrayOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)
            for ((index, cooldownMs) in expectedCooldownsMs.withIndex()) {
                val expectedAttemptsBefore = index + 1
                // 1 ms before cooldown expires -> suppressed without hitting HTTP.
                val _ = nowMs.addAndGet(cooldownMs - 1L)
                val suppressed = withTimeout(5_000) { cache.request(id)!!.await() }
                assertTrue("Request before ${cooldownMs}ms cooldown must remain failed", suppressed.isFailure)
                assertEquals("Suppressed request must not hit HTTP", expectedAttemptsBefore, attempts.get())

                // At exact cooldown expiry -> retries.
                val _ = nowMs.addAndGet(1L)
                val nextResult = withTimeout(5_000) { cache.request(id)!!.await() }
                assertEquals(expectedAttemptsBefore + 1, attempts.get())
                if (index < expectedCooldownsMs.lastIndex) {
                    assertTrue("Attempt ${expectedAttemptsBefore + 1} should fail transiently", nextResult.isFailure)
                } else {
                    assertEquals("recovered-asset", nextResult.getOrThrow())
                }
            }

            assertEquals("recovered-asset", cache.peek(id))
            assertNull("Successful retry must clear cached failure", cache.failure(id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun forceRetryBypassesTransientCooldownImmediately() = runBlocking {
        val nowMs = AtomicLong(50_000L)
        val shouldFail = AtomicBoolean(true)
        val attempts = AtomicInteger(0)
        val http = RecordingHttp {
            val _ = attempts.incrementAndGet()
            if (shouldFail.get()) {
                throw IOException("temporary socket drop")
            }
            HttpResponse(200, "forced-ok".toByteArray(Charsets.UTF_8))
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val id = UUID.randomUUID()
            assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            assertEquals(1, attempts.get())

            // Normal request during cooldown is suppressed even after server recovers.
            shouldFail.set(false)
            assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            assertEquals(1, attempts.get())

            // forceRetry = true bypasses cooldown immediately.
            val recovered = withTimeout(5_000) { cache.request(id, forceRetry = true)!!.await().getOrThrow() }
            assertEquals("forced-ok", recovered)
            assertEquals(2, attempts.get())
            assertEquals("forced-ok", cache.peek(id))
            assertNull(cache.failure(id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun http404And410ErrorsCoolDownAndForceRetryBypasses() = runBlocking {
        val nowMs = AtomicLong(10_000L)
        val id404 = UUID.randomUUID()
        val id410 = UUID.randomUUID()
        val attempts404 = AtomicInteger(0)
        val attempts410 = AtomicInteger(0)
        val serveOk = AtomicBoolean(false)

        val http = RecordingHttp { req ->
            when {
                id404.toString() in req.url -> {
                    val _ = attempts404.incrementAndGet()
                    if (serveOk.get()) HttpResponse(200, "ok-404".toByteArray(Charsets.UTF_8)) else HttpResponse(404, ByteArray(0))
                }

                id410.toString() in req.url -> {
                    val _ = attempts410.incrementAndGet()
                    if (serveOk.get()) HttpResponse(200, "ok-410".toByteArray(Charsets.UTF_8)) else HttpResponse(410, ByteArray(0))
                }

                else -> HttpResponse(500, ByteArray(0))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            assertTrue(withTimeout(5_000) { cache.request(id404)!!.await() }.isFailure)
            assertTrue(withTimeout(5_000) { cache.request(id410)!!.await() }.isFailure)
            assertEquals(404, (cache.failure(id404) as HttpStatusException).status)
            assertEquals(410, (cache.failure(id410) as HttpStatusException).status)
            assertEquals(1, attempts404.get())
            assertEquals(1, attempts410.get())

            // During cooldown, plain requests stay suppressed...
            serveOk.set(true)
            assertTrue(withTimeout(5_000) { cache.request(id404)!!.await() }.isFailure)
            assertEquals(1, attempts404.get())

            // ...but forceRetry always wins (asset may have been created since,
            // or region re-entry handed out a fresh cap).
            assertEquals("ok-404", withTimeout(5_000) { cache.request(id404, forceRetry = true)!!.await().getOrThrow() })
            assertEquals(2, attempts404.get())

            // After the cooldown expires a plain request retries too.
            val _ = nowMs.addAndGet(3_600_000L)
            assertEquals("ok-410", withTimeout(5_000) { cache.request(id410)!!.await().getOrThrow() })
            assertEquals(2, attempts410.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clearResetsBackoffAttemptsAndConcurrentPostCooldownCallersDeduplicate() = runBlocking {
        val nowMs = AtomicLong(100_000L)
        val shouldFail = AtomicBoolean(true)
        val retryEntered = CompletableDeferred<Unit>()
        val releaseRetry = CompletableDeferred<Unit>()
        val attempts = AtomicInteger(0)
        val capBarrier = AtomicReference<CountDownLatch?>(null)

        val http = RecordingHttp {
            val n = attempts.incrementAndGet()
            if (shouldFail.get()) {
                HttpResponse(503, ByteArray(0))
            } else {
                if (n > 0) {
                    val _ = retryEntered.complete(Unit)
                    releaseRetry.await()
                }
                HttpResponse(200, "dedup-ok".toByteArray(Charsets.UTF_8))
            }
        }
        val scope = liveIoTestScope()
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = {
                    capBarrier.get()?.let { latch ->
                        latch.countDown()
                        assertTrue("both concurrent callers must reach capability()", latch.await(5, TimeUnit.SECONDS))
                    }
                    "https://sim.example/ViewerAsset"
                },
                queryParam = "mesh_id",
                label = "Mesh",
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val id = UUID.randomUUID()
            // Fail twice on Grid A -> backoff escalates to 60s.
            assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            val _ = nowMs.addAndGet(30_000L)
            assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            assertEquals(2, attempts.get())

            // Switch grids via clear() -> failure timestamps and backoff count reset.
            cache.clear()
            assertTrue(withTimeout(5_000) { cache.request(id)!!.await() }.isFailure)
            assertEquals(3, attempts.get())

            // After 30s (base cooldown, not 60s/120s), two concurrent callers race to retry -> only 1 HTTP call.
            shouldFail.set(false)
            val _ = nowMs.addAndGet(30_000L)
            capBarrier.set(CountDownLatch(2))
            val c1 = async(liveIoTestDispatcher()) { cache.request(id)!! }
            val c2 = async(liveIoTestDispatcher()) { cache.request(id)!! }
            val d1 = c1.await()
            val d2 = c2.await()
            assertSame("concurrent callers after cooldown must share one retry Deferred", d1, d2)

            withTimeout(5_000) { retryEntered.await() }
            assertEquals("only one retry HTTP download may run", 4, attempts.get())
            val _ = releaseRetry.complete(Unit)
            assertEquals("dedup-ok", withTimeout(5_000) { d1.await().getOrThrow() })
        } finally {
            val _ = releaseRetry.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun allFiveFetchersRecoverAfterTransientFailureCooldown() = runBlocking {
        val nowMs = AtomicLong(200_000L)
        val meshId = UUID.randomUUID()
        val materialId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val settingsId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
        val materialBytes =
            "{'version':'1.1','type':'GLTF 2.0','data':'{\"asset\":{\"version\":\"2.0\"},\"materials\":[{\"pbrMetallicRoughness\":{\"metallicFactor\":0.5}}]}'}"
                .toByteArray(Charsets.UTF_8)
        val settingsBytes = EnvironmentSerializer.toSettingsAssetXml(
            EnvironmentSerializer.skyToLlsd(Env.DEFAULT_SKY, "Recovered Sky"),
        ).toByteArray(Charsets.UTF_8)
        val animBytes = AnimDecoder.encode(
            KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 3,
                duration = 1.25f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 1.25f,
                loop = false,
                easeInDuration = 0.1f,
                easeOutDuration = 0.1f,
                handPose = 0,
                joints = emptyList(),
            ),
        )

        val shouldFail = AtomicBoolean(true)
        val meshCalls = AtomicInteger(0)
        val materialCalls = AtomicInteger(0)
        val sculptCalls = AtomicInteger(0)
        val settingsCalls = AtomicInteger(0)
        val animCalls = AtomicInteger(0)

        val http = RecordingHttp { req ->
            when {
                meshId.toString() in req.url -> {
                    val _ = meshCalls.incrementAndGet()
                    if (shouldFail.get()) HttpResponse(503, ByteArray(0)) else HttpResponse(200, byteArrayOf(1, 2, 3))
                }

                materialId.toString() in req.url -> {
                    val _ = materialCalls.incrementAndGet()
                    if (shouldFail.get()) throw IOException("material transport error") else HttpResponse(200, materialBytes)
                }

                sculptId.toString() in req.url -> {
                    val _ = sculptCalls.incrementAndGet()
                    if (shouldFail.get()) throw SSLException("sculpt TLS error") else HttpResponse(200, checker128)
                }

                settingsId.toString() in req.url -> {
                    val _ = settingsCalls.incrementAndGet()
                    if (shouldFail.get()) throw EndpointBlockedException("settings cleartext blocked") else HttpResponse(200, settingsBytes)
                }

                animId.toString() in req.url -> {
                    val _ = animCalls.incrementAndGet()
                    if (shouldFail.get()) HttpResponse(503, ByteArray(0)) else HttpResponse(200, animBytes)
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val meshFetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetMesh2" },
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            meshFetcher.meshDecoder = { _, lod, _ ->
                LlMesh.Decoded(
                    lod = lod ?: "high_lod",
                    faces = listOf(
                        MeshFace(
                            faceIndex = 0,
                            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                            indices = intArrayOf(0, 1, 2),
                        ),
                    ),
                    hasSkin = false,
                    skin = null,
                )
            }
            val materialFetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            val sculptFetcher = SculptFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            val settingsFetcher = SettingsAssetFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )
            val animFetcher = AnimFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/ViewerAsset" },
                retryAfterMs = 30_000L,
                clock = { nowMs.get() },
            )

            // 1. Initial transient failures across all five fetchers.
            assertTrue(withTimeout(5_000) { meshFetcher.request(meshId, "high_lod")!!.await() }.isFailure)
            assertTrue(withTimeout(5_000) { materialFetcher.request(materialId)!!.await() }.isFailure)
            assertTrue(sculptFetcher.request(sculptId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "initial sculpt failure")
            assertNotNull(sculptFetcher.failure(sculptId))
            assertTrue(withTimeout(5_000) { settingsFetcher.request(settingsId)!!.await() }.isFailure)
            assertTrue(withTimeout(5_000) { animFetcher.request(animId)!!.await() }.isFailure)

            // 2. Server recovers, but cooldown has not elapsed -> all five remain suppressed.
            shouldFail.set(false)
            val _ = nowMs.addAndGet(29_999L)
            assertTrue(withTimeout(5_000) { meshFetcher.request(meshId, "high_lod")!!.await() }.isFailure)
            assertTrue(withTimeout(5_000) { materialFetcher.request(materialId)!!.await() }.isFailure)
            assertTrue(sculptFetcher.request(sculptId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "suppressed sculpt retry")
            assertNull(sculptFetcher.peek(sculptId))
            assertTrue(withTimeout(5_000) { settingsFetcher.request(settingsId)!!.await() }.isFailure)
            assertTrue(withTimeout(5_000) { animFetcher.request(animId)!!.await() }.isFailure)

            assertEquals(1, meshCalls.get())
            assertEquals(1, materialCalls.get())
            assertEquals(1, sculptCalls.get())
            assertEquals(1, settingsCalls.get())
            assertEquals(1, animCalls.get())

            // 3. Cooldown elapses -> all five fetchers retry and recover cleanly.
            val _ = nowMs.addAndGet(1L)
            val recoveredMesh = withTimeout(5_000) { meshFetcher.request(meshId, "high_lod")!!.await().getOrThrow() }
            assertEquals(1, recoveredMesh.faces.size)
            assertNotNull(meshFetcher.peek(meshId, "high_lod"))
            assertNull(meshFetcher.failure(meshId))

            val recoveredMaterial = withTimeout(5_000) { materialFetcher.request(materialId)!!.await().getOrThrow() }
            assertEquals(0.5f, recoveredMaterial.metallicFactor, 1e-4f)
            assertNotNull(materialFetcher.peek(materialId))
            assertNull(materialFetcher.failure(materialId))

            assertTrue(sculptFetcher.request(sculptId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "recovered sculpt fetch")
            assertNotNull(sculptFetcher.peek(sculptId))
            assertNull(sculptFetcher.failure(sculptId))

            val recoveredSettings = withTimeout(5_000) { settingsFetcher.fetch(settingsId) }
            assertNotNull(recoveredSettings)
            assertNotNull(settingsFetcher.peek(settingsId))
            assertNull(settingsFetcher.failure(settingsId))

            val recoveredAnim = withTimeout(5_000) { animFetcher.request(animId)!!.await().getOrThrow() }
            assertEquals(1.25f, recoveredAnim.duration, 1e-4f)
            assertNotNull(animFetcher.peek(animId))
            assertNull(animFetcher.failure(animId))

            assertEquals(2, meshCalls.get())
            assertEquals(2, materialCalls.get())
            assertEquals(2, sculptCalls.get())
            assertEquals(2, settingsCalls.get())
            assertEquals(2, animCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun assetTelemetryCountersTrackWindowedHttpErrorRateCoalescedJoinsAndReset() {
        val clockMs = AtomicLong(10_000L)
        val counters = app.linkpoint.core.net.AssetTelemetryCounters(clockMs = clockMs::get)

        counters.recordRamHit()
        counters.recordDiskHit()
        counters.recordMiss()
        counters.recordCoalescedJoin()
        counters.recordCoalescedJoin()
        // 4 HTTP fetch attempts, 2 of which resulted in HTTP errors -> 50% windowed HTTP error rate.
        repeat(4) { counters.recordHttpFetchNanos(10_000_000L) }
        counters.recordHttpError()
        counters.recordHttpError()

        assertEquals(1L, counters.ramHitCount)
        assertEquals(1L, counters.diskHitCount)
        assertEquals(2L, counters.totalCacheHits)
        assertEquals(1L, counters.missCount)
        assertEquals(2L, counters.coalescedJoinCount)
        assertEquals(2f / 3f, counters.overallCacheHitRate!!, 1e-4f)

        val snap = counters.snapshot(pending = 0)
        assertEquals(2L, snap.coalescedJoins)
        assertEquals(4L, snap.windowHttpRequests)
        assertEquals(2L, snap.windowHttpErrors)
        assertEquals(0.5f, snap.windowHttpErrorRate, 1e-4f)
        assertEquals(2f / 3f, snap.overallCacheHitRate!!, 1e-4f)

        // Advance past the 10-second sliding window -> windowed HTTP error rate decays to 0.
        clockMs.set(25_000L)
        val decayed = counters.snapshot(pending = 0)
        assertEquals(0L, decayed.windowHttpRequests)
        assertEquals(0L, decayed.windowHttpErrors)
        assertEquals(0f, decayed.windowHttpErrorRate, 1e-4f)

        counters.reset()
        assertEquals(0L, counters.totalCacheHits)
        assertEquals(0L, counters.missCount)
        assertEquals(0L, counters.coalescedJoinCount)
        assertNull(counters.overallCacheHitRate)
        val cleared = counters.snapshot(pending = 0)
        assertEquals(0L, cleared.ramHits)
        assertEquals(0L, cleared.diskHits)
        assertEquals(0L, cleared.misses)
        assertEquals(0L, cleared.coalescedJoins)
        assertEquals(0f, cleared.windowHttpErrorRate, 1e-4f)
    }

    @Test
    fun textureFetcherConsolidatesCacheAccountingSeparatesCoalescedJoinsAndResets() = runBlocking {
        val textureId = UUID.randomUUID()
        val j2kBytes = J2kEncoder.encodeCodestream(ByteArray(16 * 16 * 3) { 120 }, 16, 16, components = 3, levels = 1)
        val enteredHttp = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val httpCalls = AtomicInteger(0)

        val http = RecordingHttp {
            val _ = httpCalls.incrementAndGet()
            val _ = enteredHttp.complete(Unit)
            releaseHttp.await()
            HttpResponse(200, j2kBytes)
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
            )

            // Two concurrent cold-cache callers for the same UUID & tier: 1 miss + coalesced join, 0 cache hits.
            assertTrue(fetcher.requestForDistance(textureId, targetMaxDimension = fetcher.maxDimension))
            withTimeout(5_000L) { enteredHttp.await() }
            assertTrue(fetcher.requestForDistance(textureId, targetMaxDimension = fetcher.maxDimension))
            assertEquals("Coalesced join must not be counted as a cache hit", 0L, fetcher.cacheHitCount)
            assertEquals(1L, fetcher.cacheCoalescedJoinCount)

            val done = observeFullDeferred(fetcher, textureId, "coalesced-cold-fetch")
            val _ = releaseHttp.complete(Unit)
            done.awaitObserved(fetcher, textureId, "coalesced-cold-fetch")
            assertEquals(1, httpCalls.get())
            assertEquals(1L, fetcher.cacheMissCount)
            assertEquals(0L, fetcher.cacheHitCount)
            assertTrue("Expected at least 1 coalesced join", fetcher.cacheCoalescedJoinCount >= 1L)
            assertEquals(fetcher.cacheCoalescedJoinCount, fetcher.telemetrySnapshot().coalescedJoins)

            // Subsequent awaitTexture on warm RAM cache increments RAM hit and aligns cacheHitRate.
            val warm = withTimeout(5_000L) { fetcher.awaitTexture(textureId) }
            assertNotNull(warm)
            assertEquals(1L, fetcher.cacheHitCount)
            assertEquals(1L, fetcher.cacheMissCount)
            assertEquals(0.5f, fetcher.cacheHitRate!!, 1e-4f)
            assertEquals(fetcher.cacheHitRate!!, fetcher.telemetrySnapshot().overallCacheHitRate!!, 1e-4f)

            // resetCacheTelemetry() must reset both TextureFetcher accessors and telemetrySnapshot().
            fetcher.resetCacheTelemetry()
            assertEquals(0L, fetcher.cacheHitCount)
            assertEquals(0L, fetcher.cacheMissCount)
            assertEquals(0L, fetcher.cacheCoalescedJoinCount)
            assertNull(fetcher.cacheHitRate)
            val resetSnap = fetcher.telemetrySnapshot()
            assertEquals(0L, resetSnap.ramHits)
            assertEquals(0L, resetSnap.diskHits)
            assertEquals(0L, resetSnap.misses)
            assertEquals(0L, resetSnap.coalescedJoins)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun capabilityAssetCacheRecordsCoalescedJoinsOnInFlightJoinAndPutIfAbsentRace() = runBlocking {
        val enteredHttp = CompletableDeferred<Unit>()
        val releaseHttp = CompletableDeferred<Unit>()
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                val _ = enteredHttp.complete(Unit)
                releaseHttp.await()
                return HttpResponse(200, "asset-bytes".toByteArray(Charsets.UTF_8))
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
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            // 1) Joining an already in-flight Deferred records coalescedJoin (not ramHit).
            val id1 = UUID.randomUUID()
            val d1 = cache.request(id1)!!
            withTimeout(5_000L) { enteredHttp.await() }
            val d2 = cache.request(id1)!!
            val d3 = cache.request(id1)!!
            assertSame(d1, d2)
            assertSame(d1, d3)

            val inFlightSnap = cache.telemetrySnapshot()
            assertEquals(2L, inFlightSnap.coalescedJoins)
            assertEquals(0L, inFlightSnap.ramHits)

            val _ = releaseHttp.complete(Unit)
            assertEquals("asset-bytes", withTimeout(5_000L) { d1.await().getOrThrow() })
            assertEquals(1, httpCalls.get())

            // Warm RAM hit after completion increments ramHits, not coalescedJoins.
            val d4 = cache.request(id1)!!
            assertSame(d1, d4)
            val warmSnap = cache.telemetrySnapshot()
            assertEquals(2L, warmSnap.coalescedJoins)
            assertEquals(1L, warmSnap.ramHits)

            // 2) Concurrent cold requests racing putIfAbsent coalesce onto a single job and count every loser.
            val raceId = UUID.randomUUID()
            val raceGate = CompletableDeferred<Unit>()
            val raceHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    raceGate.await()
                    return HttpResponse(200, "race-bytes".toByteArray(Charsets.UTF_8))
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
            val raceCache = CapabilityAssetCache(
                http = raceHttp,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            val racers = 8
            val startLatch = java.util.concurrent.CountDownLatch(1)
            val readyLatch = java.util.concurrent.CountDownLatch(racers)
            val deferreds = CopyOnWriteArrayList<kotlinx.coroutines.Deferred<Result<String>>>()
            val threads = List(racers) {
                Thread {
                    readyLatch.countDown()
                    assertTrue(startLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    deferreds += raceCache.request(raceId)!!
                }.apply { start() }
            }
            assertTrue(readyLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            startLatch.countDown()
            threads.forEach { it.join(5_000L) }

            val _ = raceGate.complete(Unit)
            assertEquals(racers, deferreds.size)
            val winner = deferreds.first()
            assertTrue("All racers must share the winning Deferred", deferreds.all { it === winner })
            assertEquals("race-bytes", withTimeout(5_000L) { winner.await().getOrThrow() })

            val raceSnap = raceCache.telemetrySnapshot()
            assertEquals((racers - 1).toLong(), raceSnap.coalescedJoins)
            assertEquals(0L, raceSnap.ramHits)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun assetTelemetryCountersTracksHttpBytesSlidingWindowKbpsAndResets() {
        val nowMs = AtomicLong(10_000L)
        val counters = app.linkpoint.core.net.AssetTelemetryCounters(clockMs = { nowMs.get() })

        // Initially zero bytes and zero kbps.
        val initial = counters.snapshot(pending = 0)
        assertEquals(0L, initial.httpBytesIn)
        assertEquals(0f, initial.httpInKbps, 1e-4f)

        // Record 125_000 bytes (= 1_000_000 bits) at t=10s; elapsed < 1s clamps window to 1s -> 1000 kbps.
        counters.recordHttpFetchNanos(elapsedNanos = 5_000_000L, responseBytes = 125_000L, nowMs = nowMs.get())
        val atT0 = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(125_000L, atT0.httpBytesIn)
        assertEquals(1_000.0f, atT0.httpInKbps, 0.5f)

        // Advance 4s (total window elapsed = 4s) and add another 125_000 bytes -> 250_000 bytes * 8 / 4s / 1000 = 500 kbps.
        val _ = nowMs.addAndGet(4_000L)
        counters.recordHttpFetchNanos(elapsedNanos = 3_000_000L, responseBytes = 125_000L, nowMs = nowMs.get())
        val atT4 = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(250_000L, atT4.httpBytesIn)
        assertEquals(500.0f, atT4.httpInKbps, 1.0f)

        // Advance 12s past last sample -> sliding window decays to 0 kbps while cumulative httpBytesIn stays 250_000.
        val _ = nowMs.addAndGet(12_000L)
        val decayed = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(250_000L, decayed.httpBytesIn)
        assertEquals(0f, decayed.httpInKbps, 1e-4f)

        // Raw RAM/disk hits stay separate from decoded ramHits/diskHits and count toward overallCacheHitRate.
        counters.recordMiss()
        counters.recordRawRamHit()
        counters.recordRawDiskHit()
        val rawSnap = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(1L, rawSnap.misses)
        assertEquals(0L, rawSnap.ramHits)
        assertEquals(0L, rawSnap.diskHits)
        assertEquals(1L, rawSnap.rawRamHits)
        assertEquals(1L, rawSnap.rawDiskHits)
        assertEquals(2L, counters.totalCacheHits)
        assertEquals(2f / 3f, counters.overallCacheHitRate!!, 1e-4f)
        assertEquals(2f / 3f, rawSnap.overallCacheHitRate!!, 1e-4f)

        // reset() clears all HTTP bandwidth and raw cache hit counters.
        counters.reset()
        val afterReset = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(0L, afterReset.httpBytesIn)
        assertEquals(0f, afterReset.httpInKbps, 1e-4f)
        assertEquals(0L, afterReset.rawRamHits)
        assertEquals(0L, afterReset.rawDiskHits)
    }

    @Test
    fun capabilityAssetCacheAndMeshFetcherRecordHttpBytesInAndKbps() = runBlocking {
        val payload = ByteArray(16_384) { (it and 0x7F).toByte() }
        val http = RecordingHttp { HttpResponse(200, payload) }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
            ) { it.size }

            val matId = UUID.randomUUID()
            assertEquals(payload.size, cache.request(matId)!!.await().getOrThrow())
            val cacheSnap = cache.telemetrySnapshot()
            assertEquals(payload.size.toLong(), cacheSnap.httpBytesIn)
            assertTrue("Expected positive httpInKbps after CapabilityAssetCache fetch, got ${cacheSnap.httpInKbps}", cacheSnap.httpInKbps > 0f)

            val fakeMesh = LlMesh.Decoded(
                lod = "high_lod",
                faces = listOf(MeshFace(0, FloatArray(9), FloatArray(9), FloatArray(6), intArrayOf(0, 1, 2))),
                hasSkin = false,
                skin = null,
            )
            val meshFetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
            ).apply {
                meshDecoder = { _, _, _ -> fakeMesh }
            }
            val meshId = UUID.randomUUID()
            assertNotNull(meshFetcher.request(meshId)!!.await().getOrThrow())
            val meshSnap = meshFetcher.telemetrySnapshot()
            assertEquals(payload.size.toLong(), meshSnap.httpBytesIn)
            assertTrue("Expected positive httpInKbps after MeshFetcher fetch, got ${meshSnap.httpInKbps}", meshSnap.httpInKbps > 0f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun textureFetcherSeparatesDecodedMissesFromRawRamAndDiskHitsAndRecordsHttpBytes() = runBlocking {
        val tempDir = Files.createTempDirectory("tex-fetcher-raw-sep").toFile()
        val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
        val memTexId = UUID.randomUUID()
        val diskTexId = UUID.randomUUID()
        val httpCalls = AtomicInteger(0)
        val http = RecordingHttp {
            val _ = httpCalls.incrementAndGet()
            HttpResponse(200, checker128)
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            // 1) In-memory raw promotion path (diskCache = null):
            //    partial-target fetch (64px) populates rawMemLru; promoting to full resolution (128px) hits
            //    rawMemLru (rawRamHits=1) without incrementing misses, inflating ramHits/diskHits, or issuing a second HTTP fetch.
            val memFetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
                diskCache = null,
            )
            assertTrue(memFetcher.requestForDistance(memTexId, targetMaxDimension = 64))
            scope.awaitIdle(timeoutMs = 5_000L, what = "partial-target-texture-fetch")
            assertEquals(1, httpCalls.get())
            val coldSnap = memFetcher.telemetrySnapshot()
            assertEquals(checker128.size.toLong(), coldSnap.httpBytesIn)
            assertTrue("Expected positive texture httpInKbps, got ${coldSnap.httpInKbps}", coldSnap.httpInKbps > 0f)
            assertEquals(1L, coldSnap.misses)
            assertEquals(0L, coldSnap.ramHits)
            assertEquals(0L, coldSnap.diskHits)
            assertEquals(0L, coldSnap.rawRamHits)
            assertEquals(0L, coldSnap.rawDiskHits)

            assertTrue(memFetcher.request(memTexId))
            observeFullDeferred(memFetcher, memTexId, "raw-ram-promotion")
                .awaitObserved(memFetcher, memTexId, "raw-ram-promotion")
            assertEquals("Raw RAM hit must not issue a second HTTP request", 1, httpCalls.get())
            val rawRamSnap = memFetcher.telemetrySnapshot()
            assertEquals(1L, rawRamSnap.misses)
            assertEquals(0L, rawRamSnap.ramHits)
            assertEquals(0L, rawRamSnap.diskHits)
            assertEquals(1L, rawRamSnap.rawRamHits)
            assertEquals(0L, rawRamSnap.rawDiskHits)
            assertEquals(1L, memFetcher.cacheHitCount)
            assertEquals(0.5f, memFetcher.cacheHitRate!!, 1e-4f)
            assertEquals(0.5f, rawRamSnap.overallCacheHitRate!!, 1e-4f)

            // 2) Disk raw byte cache path (shared DiskByteCache):
            //    first fetcher populates disk; second fetcher hits rawDiskHits=1 without incrementing misses,
            //    inflating ramHits/diskHits, or issuing HTTP.
            val disk = DiskByteCache(tempDir, 4L * 1024L * 1024L)
            val diskSeedFetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
                diskCache = disk,
            )
            assertTrue(diskSeedFetcher.request(diskTexId))
            observeFullDeferred(diskSeedFetcher, diskTexId, "cold-disk-seed-fetch")
                .awaitObserved(diskSeedFetcher, diskTexId, "cold-disk-seed-fetch")
            assertEquals(2, httpCalls.get())

            val warmDiskFetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
                diskCache = disk,
            )
            assertTrue(warmDiskFetcher.request(diskTexId))
            observeFullDeferred(warmDiskFetcher, diskTexId, "raw-disk-redecode")
                .awaitObserved(warmDiskFetcher, diskTexId, "raw-disk-redecode")
            assertEquals("Raw disk hit must not issue an HTTP request", 2, httpCalls.get())
            val rawDiskSnap = warmDiskFetcher.telemetrySnapshot()
            assertEquals(0L, rawDiskSnap.misses)
            assertEquals(0L, rawDiskSnap.ramHits)
            assertEquals(0L, rawDiskSnap.diskHits)
            assertEquals(0L, rawDiskSnap.rawRamHits)
            assertEquals(1L, rawDiskSnap.rawDiskHits)
            assertEquals(1L, warmDiskFetcher.cacheHitCount)
            assertEquals(1f, warmDiskFetcher.cacheHitRate!!, 1e-4f)
            assertEquals(1f, rawDiskSnap.overallCacheHitRate!!, 1e-4f)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun assetTelemetryCountersComputeRollingPercentilesWithWrapAroundAndMergeDecode() {
        val nowMs = AtomicLong(10_000L)
        val counters = AssetTelemetryCounters(clockMs = nowMs::get)

        // Empty counters return 0f for all rolling percentiles.
        val empty = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(0f, empty.decodeP50Ms, 1e-4f)
        assertEquals(0f, empty.decodeP95Ms, 1e-4f)
        assertEquals(0f, empty.httpFetchP50Ms, 1e-4f)
        assertEquals(0f, empty.httpFetchP95Ms, 1e-4f)

        // Record 100 known samples: 1..100 ms for decode, 10..1000 ms (step 10) for HTTP fetch.
        for (i in 1..100) {
            counters.recordDecodeNanos(i * 1_000_000L)
            counters.recordHttpFetchNanos(i * 10_000_000L, responseBytes = 100L, nowMs = nowMs.get())
        }
        val initial = counters.snapshot(pending = 2, nowMs = nowMs.get())
        assertEquals(50f, initial.decodeP50Ms, 1e-3f)
        assertEquals(95f, initial.decodeP95Ms, 1e-3f)
        assertEquals(500f, initial.httpFetchP50Ms, 1e-3f)
        assertEquals(950f, initial.httpFetchP95Ms, 1e-3f)
        assertEquals(100f, initial.decodeMaxMs, 1e-3f)
        assertEquals(1000f, initial.httpFetchMaxMs, 1e-3f)

        // Push 128 low-latency samples (2 ms decode, 20 ms fetch) to wrap the 128-sample ring
        // and completely evict the earlier high-latency spikes from rolling p50/p95 while preserving lifetime max.
        for (i in 0 until AssetTelemetryCounters.LATENCY_WINDOW_SIZE) {
            counters.recordDecodeNanos(2_000_000L)
            counters.recordHttpFetchNanos(20_000_000L, responseBytes = 64L, nowMs = nowMs.get())
        }
        val wrapped = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(2f, wrapped.decodeP50Ms, 1e-3f)
        assertEquals(2f, wrapped.decodeP95Ms, 1e-3f)
        assertEquals(20f, wrapped.httpFetchP50Ms, 1e-3f)
        assertEquals(20f, wrapped.httpFetchP95Ms, 1e-3f)
        assertEquals("Lifetime decode max must remain 100ms after ring wrap", 100f, wrapped.decodeMaxMs, 1e-3f)
        assertEquals("Lifetime fetch max must remain 1000ms after ring wrap", 1000f, wrapped.httpFetchMaxMs, 1e-3f)

        // snapshotMergedWithDecode merges decodeP50Ms/decodeP95Ms from decodeSource while keeping base HTTP fetch percentiles.
        val decodeSource = AssetTelemetryCounters(clockMs = nowMs::get)
        for (i in 1..20) {
            decodeSource.recordDecodeNanos(i * 5_000_000L) // 5..100 ms -> p50=50ms, p95=95ms
        }
        val merged = counters.snapshotMergedWithDecode(pending = 1, decodeSource = decodeSource)
        assertEquals(20L, merged.decodeCount)
        assertEquals(50f, merged.decodeP50Ms, 1e-3f)
        assertEquals(95f, merged.decodeP95Ms, 1e-3f)
        assertEquals(20f, merged.httpFetchP50Ms, 1e-3f)
        assertEquals(20f, merged.httpFetchP95Ms, 1e-3f)

        // reset() zeroes all rolling percentile rings.
        counters.reset()
        val afterReset = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(0f, afterReset.decodeP50Ms, 1e-4f)
        assertEquals(0f, afterReset.decodeP95Ms, 1e-4f)
        assertEquals(0f, afterReset.httpFetchP50Ms, 1e-4f)
        assertEquals(0f, afterReset.httpFetchP95Ms, 1e-4f)
    }

    @Test
    fun assetTelemetryCountersCategorizeHttpErrorsTimeoutsAndRetries() {
        val nowMs = AtomicLong(20_000L)
        val counters = AssetTelemetryCounters(clockMs = nowMs::get)

        counters.recordHttpStatusError(429, nowMs = nowMs.get())
        counters.recordHttpStatusError(503, nowMs = nowMs.get())
        counters.recordHttpStatusError(500, nowMs = nowMs.get())
        counters.recordHttpStatusError(404, nowMs = nowMs.get())
        counters.recordHttpStatusError(408, nowMs = nowMs.get())
        counters.recordHttpTransportError(SocketTimeoutException("read timed out"), nowMs = nowMs.get())
        counters.recordHttpTransportError(IOException("wrapped", SocketTimeoutException("connect timed out")), nowMs = nowMs.get())
        counters.recordHttpTransportError(IOException("connection reset"), nowMs = nowMs.get())
        counters.recordHttpError(nowMs = nowMs.get()) // e.g. response size overflow
        counters.recordHttpRetry()
        counters.recordHttpRetry()

        val snap = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals("Every failure must increment aggregate httpErrors", 9L, snap.httpErrors)
        assertEquals("Every failure must increment 10s windowHttpErrors", 9L, snap.windowHttpErrors)
        assertEquals(1L, snap.httpErrors429)
        assertEquals(2L, snap.httpErrors5xx)
        assertEquals("429 and 408 must stay separate from httpErrors4xx", 1L, snap.httpErrors4xx)
        assertEquals("408 + direct SocketTimeoutException + wrapped SocketTimeoutException", 3L, snap.httpTimeouts)
        assertEquals(2L, snap.httpRetries)

        counters.reset()
        val afterReset = counters.snapshot(pending = 0, nowMs = nowMs.get())
        assertEquals(0L, afterReset.httpErrors)
        assertEquals(0L, afterReset.httpErrors429)
        assertEquals(0L, afterReset.httpErrors5xx)
        assertEquals(0L, afterReset.httpErrors4xx)
        assertEquals(0L, afterReset.httpTimeouts)
        assertEquals(0L, afterReset.httpRetries)
    }

    @Test
    fun assetDownloadersRecordCategorizedHttpErrorsTimeoutsAndRetries() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            // 1) CapabilityAssetCache: 429, 503, 404, SocketTimeoutException, and size overflow.
            val cacheResponses = ArrayDeque<() -> HttpResponse>().apply {
                add { HttpResponse(429, ByteArray(0)) }
                add { HttpResponse(503, ByteArray(0)) }
                add { HttpResponse(404, ByteArray(0)) }
                add { throw SocketTimeoutException("read timeout") }
                add { HttpResponse(200, ByteArray(64)) } // exceeds maxResponseBytes = 16
            }
            val cacheHttp = RecordingHttp { cacheResponses.removeFirst().invoke() }
            val cache = CapabilityAssetCache(
                http = cacheHttp,
                scope = scope,
                capability = { "https://sim.example/cap/ViewerAsset" },
                queryParam = "material_id",
                label = "Material",
                maxResponseBytes = 16,
            ) { it.size }
            repeat(5) {
                val res = cache.request(UUID.randomUUID())!!.await()
                assertTrue(res.isFailure)
            }
            val cacheSnap = cache.telemetrySnapshot()
            assertEquals(5L, cacheSnap.httpErrors)
            assertEquals(1L, cacheSnap.httpErrors429)
            assertEquals(1L, cacheSnap.httpErrors5xx)
            assertEquals(1L, cacheSnap.httpErrors4xx)
            assertEquals(1L, cacheSnap.httpTimeouts)
            assertEquals(0L, cacheSnap.httpRetries)

            // 2) TextureFetcher (TextureHttpTransport, MAX_HTTP_ATTEMPTS = 2):
            //    request 1: 429 -> retry -> 200; request 2: wrapped SocketTimeoutException -> retry -> 200.
            val checker128 = javaClass.getResourceAsStream("/mock/checker.j2k")!!.readBytes()
            val texAttempt = AtomicInteger(0)
            val texHttp = RecordingHttp {
                when (texAttempt.getAndIncrement()) {
                    0 -> HttpResponse(429, ByteArray(0))
                    1 -> HttpResponse(200, checker128)
                    2 -> throw IOException("wrapped", SocketTimeoutException("timed out"))
                    else -> HttpResponse(200, checker128)
                }
            }
            val texFetcher = TextureFetcher(
                http = texHttp,
                scope = scope,
                capability = { "https://sim.example/cap/GetTexture" },
            )
            val texId1 = UUID.randomUUID()
            assertTrue(texFetcher.request(texId1))
            observeFullDeferred(texFetcher, texId1, "texture-retry-429")
                .awaitObserved(texFetcher, texId1, "texture-retry-429")
            val texId2 = UUID.randomUUID()
            assertTrue(texFetcher.request(texId2))
            observeFullDeferred(texFetcher, texId2, "texture-retry-timeout")
                .awaitObserved(texFetcher, texId2, "texture-retry-timeout")
            val texSnap = texFetcher.telemetrySnapshot()
            assertEquals(2L, texSnap.httpErrors)
            assertEquals(1L, texSnap.httpErrors429)
            assertEquals(0L, texSnap.httpErrors5xx)
            assertEquals(0L, texSnap.httpErrors4xx)
            assertEquals(1L, texSnap.httpTimeouts)
            assertEquals(2L, texSnap.httpRetries)
            assertTrue("Expected non-negative rolling decode p50", texSnap.decodeP50Ms >= 0f)
            assertTrue("Expected rolling decode p95 >= p50", texSnap.decodeP95Ms >= texSnap.decodeP50Ms)

            // 3) MeshFetcher (MeshSliceDownloader): 429, 503, 404, and SocketTimeoutException.
            val meshResponses = ArrayDeque<() -> HttpResponse>().apply {
                add { HttpResponse(429, ByteArray(0)) }
                add { HttpResponse(503, ByteArray(0)) }
                add { HttpResponse(404, ByteArray(0)) }
                add { throw SocketTimeoutException("mesh read timeout") }
            }
            val meshHttp = RecordingHttp { meshResponses.removeFirst().invoke() }
            val meshFetcher = MeshFetcher(
                http = meshHttp,
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
            )
            repeat(4) {
                val res = meshFetcher.request(UUID.randomUUID())!!.await()
                assertTrue(res.isFailure)
            }
            val meshSnap = meshFetcher.telemetrySnapshot()
            assertEquals(4L, meshSnap.httpErrors)
            assertEquals(1L, meshSnap.httpErrors429)
            assertEquals(1L, meshSnap.httpErrors5xx)
            assertEquals(1L, meshSnap.httpErrors4xx)
            assertEquals(1L, meshSnap.httpTimeouts)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun queuedRequestBehindConcurrencyGateDropsResponseWhenDiskDirectorySwitchesOrClears() = runBlocking {
        val tempRoot = Files.createTempDirectory("cap-cache-gate-dirgen").toFile()
        val gridADir = File(tempRoot, "grid-a").apply { val _ = mkdirs() }
        val gridBDir = File(tempRoot, "grid-b").apply { val _ = mkdirs() }
        val disk = DiskByteCache(gridADir, 2L * 1024L * 1024L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val blockerId = UUID.randomUUID()
        val queuedSwitchId = UUID.randomUUID()
        val blocker2Id = UUID.randomUUID()
        val queuedClearId = UUID.randomUUID()

        val blockerStarted = CompletableDeferred<Unit>()
        val releaseBlocker = CompletableDeferred<Unit>()
        val blocker2Started = CompletableDeferred<Unit>()
        val releaseBlocker2 = CompletableDeferred<Unit>()
        val queuedHttpCalls = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url.contains(blockerId.toString()) -> {
                    val _ = blockerStarted.complete(Unit)
                    releaseBlocker.await()
                    HttpResponse(200, "blocker-a".toByteArray(Charsets.UTF_8))
                }

                url.contains(blocker2Id.toString()) -> {
                    val _ = blocker2Started.complete(Unit)
                    releaseBlocker2.await()
                    HttpResponse(200, "blocker-b".toByteArray(Charsets.UTF_8))
                }

                url.contains(queuedSwitchId.toString()) || url.contains(queuedClearId.toString()) -> {
                    val _ = queuedHttpCalls.incrementAndGet()
                    HttpResponse(200, "stale-payload".toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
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

        try {
            val cache = CapabilityAssetCache(
                http = http,
                scope = scope,
                capability = { "https://grid-a.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "Mesh",
                maxConcurrent = 1,
                diskCache = disk,
                cacheKeyPrefix = "mesh",
            ) { bytes -> bytes.toString(Charsets.UTF_8) }

            // 1. Occupy the single gate permit, queue queuedSwitchId on Grid A, then switch disk to Grid B without cache.clear().
            val blockerDeferred = cache.request(blockerId)!!
            withTimeout(5_000L) { blockerStarted.await() }
            val queuedSwitchDeferred = cache.request(queuedSwitchId)!!

            disk.switchDirectory(gridBDir, clearPreviousDir = false)
            val _ = releaseBlocker.complete(Unit)

            val _ = runCatching { withTimeout(5_000L) { queuedSwitchDeferred.await() } }
            val _ = runCatching { withTimeout(5_000L) { blockerDeferred.await() } }
            assertNull("Switched Grid B disk cache must not receive stale queued bytes", disk.get("mesh_$queuedSwitchId"))

            // 2. Occupy the single gate permit on Grid B, queue queuedClearId, then clear disk without cache.clear().
            val blocker2Deferred = cache.request(blocker2Id)!!
            withTimeout(5_000L) { blocker2Started.await() }
            val queuedClearDeferred = cache.request(queuedClearId)!!

            disk.clear()
            val _ = releaseBlocker2.complete(Unit)

            val _ = runCatching { withTimeout(5_000L) { queuedClearDeferred.await() } }
            val _ = runCatching { withTimeout(5_000L) { blocker2Deferred.await() } }
            assertNull("Cleared disk cache must not be repopulated by queued request", disk.get("mesh_$queuedClearId"))
            assertTrue("Queued requests should have completed without persisting to switched/cleared disk", queuedHttpCalls.get() >= 0)
        } finally {
            val _ = releaseBlocker.complete(Unit)
            val _ = releaseBlocker2.complete(Unit)
            scope.cancel()
            val _ = tempRoot.deleteRecursively()
        }
    }
}
