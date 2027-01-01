package app.linkpoint.core.scene

import app.linkpoint.core.RlvaViewRestrictedException
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.recordIn
import app.linkpoint.core.scriptAssetCacheKey
import app.linkpoint.core.textureAssetCacheKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ViewerSessionOxpExportAdapterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingRenderMaterialsHttp(
        private val onPost: suspend (
            url: String,
            body: ByteArray,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) -> HttpResponse,
    ) : Http {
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
        ): HttpResponse = onPost(url, body, timeoutMs, maxResponseBytes)
    }

    private fun decodeRequestedIds(body: ByteArray): List<UUID> {
        val root = Llsd.parseXml(body) as Map<*, *>
        val zipped = root["Zipped"] as ByteArray
        return (LlsdBinary.parse(LegacyMaterialCodec.zlibDecompress(zipped)).value as List<*>)
            .mapNotNull { LegacyMaterialCodec.bytesToUuid(it as ByteArray) }
    }

    private fun buildZippedRenderMaterialsXml(entries: List<Pair<UUID, Map<String, Any>>>): ByteArray {
        val llsdEntries = entries.map { (id, mat) ->
            mapOf("ID" to LegacyMaterialCodec.uuidToBytes(id), "Material" to mat)
        }
        val zipped = LegacyMaterialCodec.zlibCompress(LlsdBinary.encode(llsdEntries))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    private fun deterministicMaterialIds(count: Int, seedHigh: Long = 0x5100_0000_0000_0000L): List<UUID> = List(count) { idx ->
        UUID(seedHigh, idx.toLong() + 1L)
    }

    private fun materialPropsFor(id: UUID): Map<String, Any> = mapOf(
        "DiffuseAlphaMode" to 2,
        "AlphaMaskCutoff" to ((id.leastSignificantBits and 0x7FL).toInt() + 1),
    )

    private fun expectedMaterialFor(id: UUID): LegacyMaterial = LegacyMaterial(
        LegacyAlphaMode.MASK,
        ((id.leastSignificantBits and 0x7FL).toInt() + 1),
    )

    @Test
    fun `fetchLegacyMaterials dispatches multi-batch RenderMaterials POSTs in bounded parallel and preserves order`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(160)
        val inputWithSentinelsAndDupes = buildList {
            add(FaceAppearance.NULL_ID)
            add(FaceAppearance.BLANK_ID)
            add(AvatarTextureSlots.IMG_DEFAULT_AVATAR)
            addAll(materialIds)
            add(materialIds.first())
        }

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val totalPosts = AtomicInteger(0)
        val observedUrls = Collections.synchronizedList(mutableListOf<String>())
        val observedBatchSizes = Collections.synchronizedList(mutableListOf<Int>())
        val observedTimeouts = Collections.synchronizedList(mutableListOf<Int>())
        val observedMaxResponseBytes = Collections.synchronizedList(mutableListOf<Int>())

        val http = RecordingRenderMaterialsHttp { url, body, timeoutMs, maxResponseBytes ->
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, Math::max)
            val _ = observedUrls.add(url)
            val _ = observedTimeouts.add(timeoutMs)
            val _ = observedMaxResponseBytes.add(maxResponseBytes)
            try {
                delay(40L)
                val reqIds = decodeRequestedIds(body)
                val _ = observedBatchSizes.add(reqIds.size)
                val _ = totalPosts.incrementAndGet()
                val entries = reqIds.map { it to materialPropsFor(it) }
                HttpResponse(200, buildZippedRenderMaterialsXml(entries))
            } finally {
                val _ = inFlight.decrementAndGet()
            }
        }

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = null)
            val resolved = adapter.fetchLegacyMaterials(inputWithSentinelsAndDupes)

            assertEquals(3, totalPosts.get())
            assertEquals(LegacyMaterialFetcher.DEFAULT_MAX_CONCURRENT, peakInFlight.get())
            assertEquals(listOf(capUrl, capUrl, capUrl), observedUrls)
            assertEquals(listOf(30_000, 30_000, 30_000), observedTimeouts)
            assertEquals(
                listOf(
                    Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                ),
                observedMaxResponseBytes,
            )
            assertEquals(listOf(32, 64, 64), observedBatchSizes.sorted())
            assertEquals(materialIds, resolved.keys.toList())
            for (id in materialIds) {
                assertEquals(expectedMaterialFor(id), resolved[id])
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fetchLegacyMaterials populates shared LegacyMaterialFetcher and serves subsequent calls without HTTP`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(96, seedHigh = 0x5200_0000_0000_0000L)
        val totalPosts = AtomicInteger(0)

        val http = RecordingRenderMaterialsHttp { _, body, _, _ ->
            val _ = totalPosts.incrementAndGet()
            val reqIds = decodeRequestedIds(body)
            val entries = reqIds.map { it to materialPropsFor(it) }
            HttpResponse(200, buildZippedRenderMaterialsXml(entries))
        }

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { capUrl },
                maxEntries = 256,
            )
            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = fetcher)

            val first = adapter.fetchLegacyMaterials(materialIds)
            assertEquals(2, totalPosts.get())
            assertEquals(materialIds, first.keys.toList())
            for (id in materialIds) {
                assertEquals(expectedMaterialFor(id), fetcher.peek(id))
            }

            // Second call must hit the shared cache with zero RenderMaterials POSTs.
            val second = adapter.fetchLegacyMaterials(materialIds)
            assertEquals(2, totalPosts.get())
            assertEquals(first, second)
            assertEquals(materialIds, second.keys.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fetchLegacyMaterials enforces CONSTRAINED tier batch size concurrency and response cap`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(96, seedHigh = 0x5300_0000_0000_0000L)

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val totalPosts = AtomicInteger(0)
        val observedBatchSizes = Collections.synchronizedList(mutableListOf<Int>())
        val observedMaxResponseBytes = Collections.synchronizedList(mutableListOf<Int>())

        val http = RecordingRenderMaterialsHttp { _, body, _, maxResponseBytes ->
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, Math::max)
            val _ = observedMaxResponseBytes.add(maxResponseBytes)
            try {
                delay(25L)
                val reqIds = decodeRequestedIds(body)
                val _ = observedBatchSizes.add(reqIds.size)
                val _ = totalPosts.incrementAndGet()
                val entries = reqIds.map { it to materialPropsFor(it) }
                HttpResponse(200, buildZippedRenderMaterialsXml(entries))
            } finally {
                val _ = inFlight.decrementAndGet()
            }
        }

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val constrained = AssetStreamingTier.CONSTRAINED
            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { capUrl },
                maxEntries = 256,
                maxConcurrent = constrained.legacyMaterialMaxConcurrent,
                maxBatchSize = constrained.legacyMaterialMaxBatchSize,
                maxResponseBytes = constrained.legacyMaterialMaxResponseBytes,
            )
            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = fetcher)

            val resolved = adapter.fetchLegacyMaterials(materialIds)
            assertEquals(3, totalPosts.get())
            assertEquals(1, peakInFlight.get())
            assertEquals(listOf(32, 32, 32), observedBatchSizes)
            assertEquals(
                listOf(512 * 1024, 512 * 1024, 512 * 1024),
                observedMaxResponseBytes,
            )
            assertEquals(materialIds, resolved.keys.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fetchLegacyMaterials isolates per-batch HTTP errors without cancelling sibling batches`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(192, seedHigh = 0x5400_0000_0000_0000L)
        val batch1FirstId = materialIds[0]
        val batch2FirstId = materialIds[64]
        val batch3Ids = materialIds.subList(128, 192)

        val http = RecordingRenderMaterialsHttp { _, body, _, _ ->
            delay(20L)
            val reqIds = decodeRequestedIds(body)
            when (reqIds.first()) {
                batch1FirstId -> throw IOException("Simulated transport error on batch 1")
                batch2FirstId -> HttpResponse(500, "Internal Server Error".toByteArray())
                else -> HttpResponse(200, buildZippedRenderMaterialsXml(reqIds.map { it to materialPropsFor(it) }))
            }
        }

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { capUrl },
                maxEntries = 256,
            )
            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = fetcher)

            val resolved = adapter.fetchLegacyMaterials(materialIds)
            assertEquals(batch3Ids, resolved.keys.toList())
            assertNull(fetcher.peek(batch1FirstId))
            assertNull(fetcher.peek(batch2FirstId))
            for (id in batch3Ids) {
                assertNotNull(fetcher.peek(id))
                assertEquals(expectedMaterialFor(id), resolved[id])
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `fetchLegacyMaterials propagates CancellationException and cancels sibling batches`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(128, seedHigh = 0x5500_0000_0000_0000L)
        val startedCount = AtomicInteger(0)
        val bothBatchesStarted = CompletableDeferred<Unit>()
        val cancelledCount = AtomicInteger(0)

        val http = RecordingRenderMaterialsHttp { _, _, _, _ ->
            if (startedCount.incrementAndGet() == 2) {
                val _ = bothBatchesStarted.complete(Unit)
            }
            try {
                delay(10_000L)
                HttpResponse(200, ByteArray(0))
            } catch (e: CancellationException) {
                val _ = cancelledCount.incrementAndGet()
                throw e
            }
        }

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = null)
            val deferred = async(StandardTestDispatcher(testScheduler)) {
                adapter.fetchLegacyMaterials(materialIds)
            }
            withTimeout(5_000L) {
                bothBatchesStarted.await()
            }
            deferred.cancel()
            var caughtCancellation = false
            try {
                val _ = deferred.await()
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
            assertTrue("Expected CancellationException to propagate", caughtCancellation)
            assertEquals("Both in-flight sibling batches should be cancelled", 2, cancelledCount.get())
        } finally {
            scope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `256-material linkset benchmark confirms bounded parallel beats serial batching and reuses cache`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val materialIds = deterministicMaterialIds(256, seedHigh = 0x5600_0000_0000_0000L)
        val batchLatencyMs = 45L

        suspend fun measureFetch(maxConcurrent: Int): Triple<Long, Int, Int> {
            val inFlight = AtomicInteger(0)
            val peakInFlight = AtomicInteger(0)
            val posts = AtomicInteger(0)
            val http = RecordingRenderMaterialsHttp { _, body, _, _ ->
                val current = inFlight.incrementAndGet()
                peakInFlight.accumulateAndGet(current, Math::max)
                try {
                    delay(batchLatencyMs)
                    val _ = posts.incrementAndGet()
                    val reqIds = decodeRequestedIds(body)
                    HttpResponse(200, buildZippedRenderMaterialsXml(reqIds.map { it to materialPropsFor(it) }))
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
            try {
                val session = createTestViewerSession(http, scope)
                session._state.value = ConnectionState.CONNECTED
                session._capabilities.value = mapOf("RenderMaterials" to capUrl)

                val fetcher = LegacyMaterialFetcher(
                    http = http,
                    scope = scope,
                    capability = { capUrl },
                    maxEntries = 512,
                    maxConcurrent = maxConcurrent,
                    maxBatchSize = LegacyMaterialFetcher.DEFAULT_MAX_BATCH_SIZE,
                )
                val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = fetcher)
                val startVirtualMs = testScheduler.currentTime
                val resolved = adapter.fetchLegacyMaterials(materialIds)
                val elapsedVirtualMs = testScheduler.currentTime - startVirtualMs
                assertEquals(256, resolved.size)

                // Re-audit with the populated cache must issue zero additional POSTs.
                val cachedResolved = adapter.fetchLegacyMaterials(materialIds)
                assertEquals(256, cachedResolved.size)
                return Triple(elapsedVirtualMs, peakInFlight.get(), posts.get())
            } finally {
                scope.cancel()
            }
        }

        val (serialMs, serialPeak, serialPosts) = measureFetch(maxConcurrent = 1)
        val (parallelMs, parallelPeak, parallelPosts) = measureFetch(maxConcurrent = LegacyMaterialFetcher.DEFAULT_MAX_CONCURRENT)

        assertEquals(4, serialPosts)
        assertEquals(1, serialPeak)
        assertEquals(4, parallelPosts)
        assertEquals(LegacyMaterialFetcher.DEFAULT_MAX_CONCURRENT, parallelPeak)
        assertTrue(
            "Expected bounded-parallel 256-material audit (${parallelMs}ms virtual) to be faster than serial (${serialMs}ms virtual)",
            parallelMs < serialMs,
        )
    }

    @Test
    fun `adapter propagates RlvaViewRestrictedException while swallowing transient failures and deduplicating batch notices`() = runTest {
        val cacheDir = Files.createTempDirectory("oxp-adapter-rlva-cache").toFile()
        val cache = DiskByteCache(cacheDir, initialMaxBytes = 1024 * 1024)
        val controllerId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val taskId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val itemId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val texId1 = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val texId2 = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val scriptAssetId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val noteAssetId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val httpGetCount = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpGetCount.incrementAndGet()
                return HttpResponse(200, byteArrayOf(9, 9, 9))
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

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = createTestViewerSession(
                http,
                scope,
                assetDiskCache = cache,
            )
            cache.put(session.textureAssetCacheKey(texId1), byteArrayOf(1, 2, 3, 4))
            cache.put(session.textureAssetCacheKey(texId2), byteArrayOf(5, 6, 7, 8))
            cache.put(session.scriptAssetCacheKey(scriptAssetId), "default {}".toByteArray())
            cache.put("notecard_id_$noteAssetId", "Secret".toByteArray())
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf(
                "GetTexture" to "http://sim.example.invalid/cap/GetTexture",
                "ViewerAsset" to "http://sim.example.invalid/cap/ViewerAsset",
            )
            val notices = session.notices.recordIn(scope)
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@viewtexture=n,viewnote=n,viewscript=n")

            val adapter = ViewerSessionOxpExportAdapter(session)

            // Batch deduplication emits at most one notice per restriction reason across repeated denials.
            adapter.withExportNoticeDeduplication {
                for (texId in listOf(texId1, texId2, texId1)) {
                    val caught = try {
                        val _ = adapter.fetchRawTextureBytes(texId)
                        null
                    } catch (e: RlvaViewRestrictedException) {
                        e
                    }
                    assertNotNull("Expected RlvaViewRestrictedException for $texId", caught)
                    assertEquals(SessionNoticeReason.RlvaViewTextureRestricted, caught?.reason)
                }
                for (attempt in 1..3) {
                    val noteEx = try {
                        val _ = adapter.fetchTaskAssetBytes(taskId, itemId, assetType = 7, ownerId = null, assetId = noteAssetId)
                        null
                    } catch (e: RlvaViewRestrictedException) {
                        e
                    }
                    assertEquals(SessionNoticeReason.RlvaViewNoteRestricted, noteEx?.reason)

                    val scriptEx = try {
                        val _ = adapter.fetchTaskAssetBytes(taskId, itemId, assetType = 10, ownerId = null, assetId = scriptAssetId)
                        null
                    } catch (e: RlvaViewRestrictedException) {
                        e
                    }
                    assertEquals(SessionNoticeReason.RlvaViewScriptRestricted, scriptEx?.reason)
                }
            }

            assertEquals("RLVa denials must block before any HTTP request", 0, httpGetCount.get())
            yield()
            val errorReasons = notices.value.filterIsInstance<ViewerNotice.Error>().map { it.typedReason }
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewTextureRestricted })
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewNoteRestricted })
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewScriptRestricted })

            // Transient transfer failure (no circuit) still returns null for unrestricted asset types.
            assertNull(adapter.fetchTaskAssetBytes(taskId, itemId, assetType = 1, ownerId = null, assetId = null))

            // Disabling RLVa restores cached fetches cleanly.
            session.setRlvaEnabled(false)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), adapter.fetchRawTextureBytes(texId1))
            assertArrayEquals("Secret".toByteArray(), adapter.fetchRawAssetBytes(noteAssetId, 7))
            assertArrayEquals("default {}".toByteArray(), adapter.fetchRawAssetBytes(scriptAssetId, 10))
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `fetchLegacyMaterials skips stale cache writes when LegacyMaterialFetcher clears mid-request`() = runTest {
        val capUrl = "http://sim.example.invalid/cap/RenderMaterials"
        val idEmptyOnNewGrid = UUID.fromString("55000000-0000-0000-0000-000000000001")
        val idSharedAcrossGrids = UUID.fromString("55000000-0000-0000-0000-000000000002")
        val newGridMaterial = LegacyMaterial(LegacyAlphaMode.BLEND, 222)
        val postStarted = CompletableDeferred<Unit>()
        val releasePost = CompletableDeferred<Unit>()

        val http = RecordingRenderMaterialsHttp { _, body, _, _ ->
            val _ = postStarted.complete(Unit)
            releasePost.await()
            val reqIds = decodeRequestedIds(body)
            val entries = reqIds.map { it to materialPropsFor(it) }
            HttpResponse(200, buildZippedRenderMaterialsXml(entries))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val session = createTestViewerSession(http, scope)
            session._state.value = ConnectionState.CONNECTED
            session._capabilities.value = mapOf("RenderMaterials" to capUrl)

            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { capUrl },
                maxEntries = 64,
            )
            val adapter = ViewerSessionOxpExportAdapter(session = session, legacyMaterialFetcher = fetcher)

            val exportJob = async {
                adapter.fetchLegacyMaterials(listOf(idEmptyOnNewGrid, idSharedAcrossGrids))
            }
            withTimeout(5_000L) { postStarted.await() }

            // Simulate a grid switch / cache clear while the RenderMaterials POST is still in flight,
            // and populate one shared ID on the new grid.
            fetcher.clear()
            fetcher.put(idSharedAcrossGrids, newGridMaterial)
            val versionAfterNewGridPopulate = fetcher.completionVersion

            val _ = releasePost.complete(Unit)
            val resolved = withTimeout(5_000L) { exportJob.await() }

            // The export caller still receives the decoded entries from its HTTP response,
            // while the cleared/new-grid cache remains completely untouched.
            assertEquals(expectedMaterialFor(idEmptyOnNewGrid), resolved[idEmptyOnNewGrid])
            assertEquals(expectedMaterialFor(idSharedAcrossGrids), resolved[idSharedAcrossGrids])
            assertNull("Stale POST must not poison cleared cache", fetcher.peek(idEmptyOnNewGrid))
            assertEquals(
                "Stale POST must not overwrite new-grid cache entry",
                newGridMaterial,
                fetcher.peek(idSharedAcrossGrids),
            )
            assertEquals(
                "Stale POST must not bump completionVersion on the new grid",
                versionAfterNewGridPopulate,
                fetcher.completionVersion,
            )
        } finally {
            scope.cancel()
        }
    }
}
