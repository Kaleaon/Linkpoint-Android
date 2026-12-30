package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class MaterialFetcherCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeMaterialHttp(private val payloadForId: (UUID) -> ByteArray) : Http {
        var requestCount = 0

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requestCount++
            val idStr = url.substringAfter("material_id=").substringBefore('&')
            return HttpResponse(200, payloadForId(UUID.fromString(idStr)))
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

    private fun materialEnvelope(metallic: Float, withTextures: Boolean = false): ByteArray {
        val baseUuid = UUID(1L, 1L)
        val mrUuid = UUID(2L, 2L)
        val gltf = if (withTextures) {
            """{"asset":{"version":"2.0"},"materials":[{"pbrMetallicRoughness":{"metallicFactor":$metallic,"baseColorTexture":{"index":0,"extensions":{"KHR_texture_transform":{"offset":[0.1,0.2],"scale":[2.0,2.0]}}},"metallicRoughnessTexture":{"index":1}}}],"textures":[{"source":0},{"source":1}],"images":[{"uri":"$baseUuid"},{"uri":"$mrUuid"}]}"""
        } else {
            """{"asset":{"version":"2.0"},"materials":[{"pbrMetallicRoughness":{"metallicFactor":$metallic}}]}"""
        }
        return "{'version':'1.1','type':'GLTF 2.0','data':'$gltf'}".toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `default cap is 4 MiB and estimateMaterialBytes is deterministic`() {
        assertEquals(4L * 1024 * 1024, MaterialFetcher.DEFAULT_MAX_MATERIAL_CACHE_BYTES)

        val bare = GltfMaterial()
        val rich = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to UUID(1L, 1L),
                TextureSlot.NORMAL to UUID(2L, 2L),
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(offsetU = 0.25f, scaleU = 2f),
            ),
        )

        val bareBytes = MaterialFetcher.estimateMaterialBytes(bare)
        val richBytes = MaterialFetcher.estimateMaterialBytes(rich)
        assertEquals(bareBytes, MaterialFetcher.estimateMaterialBytes(bare))
        assertTrue("Base material estimate must be positive", bareBytes > 0L)
        assertTrue("Material with textures and transforms must weigh more than bare material", richBytes > bareBytes)
    }

    @Test
    fun `materialFetcher enforces maxCachedBytes and evicts least-recently-used entries`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val parsedSize = MaterialFetcher.estimateMaterialBytes(
                GltfMaterial.parseAsset(materialEnvelope(metallic = 0.5f)),
            )
            // Allow exactly 2 parsed materials in RAM.
            val capBytes = parsedSize * 2L
            val http = FakeMaterialHttp { materialEnvelope(metallic = 0.5f) }
            val fetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example.test/cap/asset" },
                maxCachedBytes = capBytes,
            )

            val id1 = UUID(0L, 1L)
            val id2 = UUID(0L, 2L)
            val id3 = UUID(0L, 3L)

            assertTrue(fetcher.request(id1)!!.await().isSuccess)
            assertTrue(fetcher.request(id2)!!.await().isSuccess)

            // Touch id1 via peek so id2 becomes the least-recently-used entry.
            assertNotNull(fetcher.peek(id1))

            // Fetching id3 pushes total bytes over capBytes -> id2 must be evicted while id1 & id3 stay.
            assertTrue(fetcher.request(id3)!!.await().isSuccess)

            assertNotNull("Recently accessed id1 must remain cached", fetcher.peek(id1))
            assertNull("Least-recently-used id2 must be evicted", fetcher.peek(id2))
            assertNotNull("Newly fetched id3 must remain cached", fetcher.peek(id3))

            // trimMemory clears remaining entries cleanly.
            fetcher.trimMemory()
            assertNull(fetcher.peek(id1))
            assertNull(fetcher.peek(id3))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `materialFetcher pending reflects in-flight downloads and clears on completion`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val blockingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                started.complete(Unit)
                gate.await()
                return HttpResponse(200, materialEnvelope(metallic = 0.25f))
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
        val scope = liveIoTestScope()
        try {
            val fetcher = MaterialFetcher(
                http = blockingHttp,
                scope = scope,
                capability = { "https://sim.example.test/cap/asset" },
            )
            assertEquals(0, fetcher.pending)
            val versionBefore = fetcher.completionVersion
            val id = UUID(0L, 42L)
            val deferred = fetcher.request(id)
            assertNotNull(deferred)
            started.await()
            assertEquals(1, fetcher.pending)
            gate.complete(Unit)
            assertTrue(deferred!!.await().isSuccess)
            assertEquals(0, fetcher.pending)
            assertTrue(
                "completionVersion must advance after material download finishes",
                fetcher.completionVersion > versionBefore,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `materialFetcher evict clears RAM, failure cooldown, and disk cache while keeping local materials intact`() = runBlocking {
        val tempDir = Files.createTempDirectory("linkpoint-mat-evict-test").toFile()
        val diskCache = DiskByteCache(tempDir, initialMaxBytes = 1024L * 1024L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var failTarget = true
        var httpCalls = 0
        val targetId = UUID(0x10L, 1L)
        val failedId = UUID(0x10L, 2L)
        val localRegistry = LocalTextureRegistry()
        val localMatId = localRegistry.register(
            displayName = "local-pbr-preview",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
            hasAlpha = false,
        ).first.id
        val localMaterial = GltfMaterial(metallicFactor = 0.75f)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls++
                val idStr = url.substringAfter("material_id=").substringBefore('&')
                val id = UUID.fromString(idStr)
                if (id == failedId && failTarget) {
                    return HttpResponse(503, ByteArray(0))
                }
                return HttpResponse(200, materialEnvelope(metallic = if (httpCalls > 2) 0.9f else 0.3f))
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
            val fetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example.test/cap/asset" },
                diskCache = diskCache,
                retryAfterMs = 60_000L,
                clock = { 1_000L },
                localMaterialResolver = { id -> if (id == localMatId) localMaterial else null },
            )

            // Populate RAM + disk for targetId and failure cooldown for failedId.
            assertTrue(fetcher.request(targetId)!!.await().isSuccess)
            assertNotNull(fetcher.peek(targetId))
            assertNotNull(diskCache.get("mat_$targetId"))

            assertTrue(fetcher.request(failedId)!!.await().isFailure)
            assertNotNull("Failed lookup must be recorded before eviction", fetcher.failure(failedId))
            assertEquals(2, httpCalls)

            // Without eviction, failedId stays in cooldown and does not hit HTTP again.
            assertTrue(fetcher.request(failedId)!!.await().isFailure)
            assertEquals(2, httpCalls)

            // Evicting localMatId / NULL_ID / BLANK_ID is a no-op and keeps local preview intact.
            assertEquals(0, fetcher.evict(listOf(localMatId, FaceAppearance.NULL_ID, FaceAppearance.BLANK_ID)))
            assertEquals(localMaterial, fetcher.peek(localMatId))

            val versionBeforeEvict = fetcher.completionVersion
            val evicted = fetcher.evict(listOf(targetId, failedId, localMatId))
            assertEquals(2, evicted)
            assertNull(fetcher.peek(targetId))
            assertNull(fetcher.failure(failedId))
            assertEquals(localMaterial, fetcher.peek(localMatId))
            assertTrue(
                "completionVersion must advance when materials are evicted",
                fetcher.completionVersion > versionBeforeEvict,
            )

            // Next requests must re-fetch from HTTP (both RAM/failure and disk cache were cleared).
            failTarget = false
            val refreshedFailed = fetcher.request(failedId)!!.await()
            assertTrue("Evicted failed material must retry immediately", refreshedFailed.isSuccess)
            assertEquals(3, httpCalls)

            // Wait for async disk removal on Dispatchers.IO to settle by requesting targetId after checking.
            val refreshedTarget = fetcher.request(targetId)!!.await()
            assertTrue(refreshedTarget.isSuccess)
            assertFalse(fetcher.evict(UUID.randomUUID()))
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `materialFetcher refuses null blank invisible and BoM sentinel material ids without fetching`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val http = FakeMaterialHttp { materialEnvelope(metallic = 0.5f) }
            val fetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example.test/cap/asset" },
            )
            val sentinels = listOf(
                FaceAppearance.NULL_ID,
                FaceAppearance.BLANK_ID,
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.IMG_TRANSPARENT,
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                AvatarTextureSlots.BOM_HEAD,
                AvatarTextureSlots.BOM_AUX3,
            )
            for (id in sentinels) {
                assertNull("sentinel $id must not start a download", fetcher.request(id))
                assertNull("sentinel $id must not peek a material", fetcher.peek(id))
                assertNull("sentinel $id must not record a failure", fetcher.failure(id))
            }
            assertEquals("no sentinel may reach HTTP", 0, http.requestCount)
            assertEquals(0, fetcher.pending)

            // An ordinary material id still fetches normally.
            val ordinary = UUID(0L, 7L)
            assertTrue(fetcher.request(ordinary)!!.await().isSuccess)
            assertNotNull(fetcher.peek(ordinary))
            assertEquals(1, http.requestCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `materialFetcher completionRevision reacts to both successes and failures without polling`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val startedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val allStarted = CompletableDeferred<Unit>()
        val okId = UUID(0L, 101L)
        val failId = UUID(0L, 102L)
        val ids = listOf(okId, failId)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (startedCount.incrementAndGet() == ids.size) {
                    val _ = allStarted.complete(Unit)
                }
                gate.await()
                val id = UUID.fromString(url.substringAfter("material_id=").substringBefore('&'))
                return if (id == okId) {
                    HttpResponse(200, materialEnvelope(metallic = 0.6f))
                } else {
                    HttpResponse(404, ByteArray(0))
                }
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

        val scope = liveIoTestScope()
        try {
            val fetcher = MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example.test/cap/asset" },
            )
            for (id in ids) {
                assertNotNull(fetcher.request(id))
            }
            allStarted.await()

            val releaser = scope.launch {
                val _ = gate.complete(Unit)
            }
            withTimeout(5_000) {
                val _ = fetcher.completionRevision.first {
                    ids.all { fetcher.peek(it) != null || fetcher.failure(it) != null }
                }
            }
            releaser.join()

            assertNotNull("Expected succeeding material to be cached", fetcher.peek(okId))
            assertNull("Expected succeeding material not to record failure", fetcher.failure(okId))
            assertNull("Expected 404 material not to be cached", fetcher.peek(failId))
            assertNotNull("Expected 404 material to record failure", fetcher.failure(failId))
            assertEquals(0, fetcher.pending)
        } finally {
            scope.cancel()
        }
    }
}
