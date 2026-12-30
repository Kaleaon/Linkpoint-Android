package app.linkpoint.core

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshRequestPriority
import app.linkpoint.core.scene.MeshSliceDownloader
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicsOverlayDataBatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater

class WireframeAndPhysicsOverlayCoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun renderDebugFilterTracksWireframeAndPhysicsShapesAndClearsAllOverlays() {
        val defaultFilter = RenderDebugFilter()
        assertFalse(defaultFilter.showWireframe)
        assertFalse(defaultFilter.showPhysicsShapes)
        assertFalse(defaultFilter.showObjectUpdates)
        assertEquals(RenderDebugFilter.DEFAULT_PHYSICS_OVERLAY_RANGE_METERS, defaultFilter.physicsOverlayRangeMeters, 0.001f)
        assertEquals(RenderDebugFilter.DEFAULT_PHYSICS_OVERLAY_OPACITY, defaultFilter.physicsOverlayOpacity, 0.001f)
        assertFalse(defaultFilter.hasActiveDiagnosticOverlays)
        assertFalse(defaultFilter.hasActiveOverrides)

        val wireframeOnly = defaultFilter.copy(showWireframe = true)
        assertTrue(wireframeOnly.hasActiveDiagnosticOverlays)
        assertTrue(wireframeOnly.hasActiveOverrides)

        val physicsOnly = defaultFilter.copy(showPhysicsShapes = true)
        assertTrue(physicsOnly.hasActiveDiagnosticOverlays)
        assertTrue(physicsOnly.hasActiveOverrides)

        val objectUpdatesOnly = defaultFilter.copy(showObjectUpdates = true)
        assertTrue(objectUpdatesOnly.hasActiveDiagnosticOverlays)
        assertTrue(objectUpdatesOnly.hasActiveOverrides)

        val cleared = defaultFilter.copy(
            showWireframe = true,
            showPhysicsShapes = true,
            showObjectUpdates = true,
            highlightTransparent = true,
            physicsOverlayRangeMeters = 96f,
            physicsOverlayOpacity = 0.60f,
        ).clearDiagnosticOverlays()

        assertFalse(cleared.showWireframe)
        assertFalse(cleared.showPhysicsShapes)
        assertFalse(cleared.showObjectUpdates)
        assertFalse(cleared.highlightTransparent)
        assertFalse(cleared.hasActiveDiagnosticOverlays)
        // User-tuned range/opacity preferences are preserved when clearing active overlays.
        assertEquals(96f, cleared.physicsOverlayRangeMeters, 0.001f)
        assertEquals(0.60f, cleared.physicsOverlayOpacity, 0.001f)
    }

    @Test
    fun llMeshParsesAndDecodesPhysicsMeshAndPhysicsConvexSlices() {
        val (meshBytes, expectedPhysicsMeshRange, expectedPhysicsConvexRange) = buildSyntheticLlMeshWithPhysics()

        val header = LlMesh.parseHeader(meshBytes)
        assertNotNull(header)
        assertEquals(expectedPhysicsMeshRange, header.physicsMeshRange)
        assertEquals(expectedPhysicsConvexRange, header.physicsConvexRange)

        val meshSlice = meshBytes.copyOfRange(
            header.headerEnd + header.physicsMeshRange!!.offset,
            header.headerEnd + header.physicsMeshRange.offset + header.physicsMeshRange.size,
        )
        val decodedMeshFaces = LlMesh.decodePhysicsMeshSlice(meshSlice)
        assertEquals(1, decodedMeshFaces.size)
        assertEquals(3, decodedMeshFaces[0].vertexCount)
        assertEquals(3, decodedMeshFaces[0].indices.size)

        val convexSlice = meshBytes.copyOfRange(
            header.headerEnd + header.physicsConvexRange!!.offset,
            header.headerEnd + header.physicsConvexRange.offset + header.physicsConvexRange.size,
        )
        val decodedConvexFaces = LlMesh.decodePhysicsConvexSlice(convexSlice)
        assertTrue("Expected non-empty convex hull geometry", decodedConvexFaces.isNotEmpty())
        assertTrue("Expected positive vertex count", decodedConvexFaces[0].vertexCount >= 4)
        assertTrue("Expected triangulated indices", decodedConvexFaces[0].indices.size >= 12)
    }

    @Test
    fun meshSliceDownloaderGatesPhysicsFetchesAndPreservesHttpCapabilityUrlAndDiskCache() = runTest {
        val (meshBytes, _, _) = buildSyntheticLlMeshWithPhysics()
        val meshId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val requestedUrls = CopyOnWriteArrayList<String>()
        val requestedRanges = CopyOnWriteArrayList<String?>()
        val httpCapUrl = "http://192.168.1.50:9000/CAPS/GetMesh2/opaque-token"

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                requestedUrls.add(url)
                val range = headers["Range"]
                requestedRanges.add(range)
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt().coerceIn(0, meshBytes.size)
                    val endInclusive = parts[1].toInt().coerceAtMost(meshBytes.lastIndex)
                    val slice = if (start <= endInclusive) {
                        meshBytes.copyOfRange(start, endInclusive + 1)
                    } else {
                        ByteArray(0)
                    }
                    return HttpResponse(206, slice)
                }
                return HttpResponse(200, meshBytes)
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

        val tempDir = Files.createTempDirectory("physics_slice_cache_test").toFile()
        val diskCache = DiskByteCache(initialDir = tempDir, initialMaxBytes = 2L * 1024L * 1024L)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val fetcher = MeshFetcher(
                http = fakeHttp,
                scope = scope,
                capability = { httpCapUrl },
                diskCache = diskCache,
            )

            // When Physics Shapes is OFF, requestPhysicsGeometry must issue zero HTTP requests.
            assertFalse(fetcher.physicsShapesOverlayEnabled)
            assertNull(fetcher.requestPhysicsGeometry(meshId, preferMesh = true))
            assertTrue(requestedUrls.isEmpty())

            // Enable Physics Shapes and request physics_mesh slice.
            fetcher.setPhysicsShapesOverlayEnabled(true)
            val deferred = fetcher.requestPhysicsGeometry(meshId, preferMesh = true)
            assertNotNull(deferred)
            val result = deferred!!.await()
            assertTrue("Expected physics_mesh fetch success", result.isSuccess)

            val decoded = fetcher.peekPhysicsGeometry(meshId, preferMesh = true)
            assertNotNull("Expected physics_mesh geometry to decode", decoded)
            assertEquals(1, decoded!!.size)
            assertTrue(
                "Expected verbatim http:// capability URL to be preserved",
                requestedUrls.all { it.startsWith("$httpCapUrl?mesh_id=$meshId") },
            )

            // Verify dedicated disk cache key was populated.
            val cachedBytes = diskCache.get("mesh_slice_${meshId}_physics_mesh")
            assertNotNull("Expected mesh_slice_<uuid>_physics_mesh disk cache entry", cachedBytes)

            // Disabling Physics Shapes clears in-memory physics geometry cache.
            fetcher.setPhysicsShapesOverlayEnabled(false)
            assertNull(fetcher.peekPhysicsGeometry(meshId, preferMesh = true))
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun objectPhysicsDataBatchParserAndBatcherThrottleAndCancelOnDisable() = runTest {
        val id1 = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val id2 = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002")
        val parsed = ObjectPhysicsData.parseBatchFromLlsdResponse(
            root = mapOf(
                id1.toString() to mapOf(
                    "PhysicsShapeType" to ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                    "Density" to 1000.0,
                    "Friction" to 0.6,
                    "Restitution" to 0.5,
                    "GravityMultiplier" to 1.0,
                ),
                id2.toString() to mapOf(
                    "PhysicsShapeType" to ObjectPhysicsData.PHYSICS_SHAPE_NONE,
                ),
            ),
            requestedIds = listOf(id1, id2),
        )
        assertEquals(2, parsed.size)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, parsed[id1]?.physicsShapeType)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_NONE, parsed[id2]?.physicsShapeType)

        val calls = AtomicInteger(0)
        val batchSizes = CopyOnWriteArrayList<Int>()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val batcher = PhysicsOverlayDataBatcher(
                scope = scope,
                fetchBatch = { batch ->
                    val _ = calls.incrementAndGet()
                    batchSizes.add(batch.size)
                    emptyMap()
                },
                maxBatchSize = 4,
                minBatchIntervalMs = 250L,
                maxInFlightBatches = 2,
                clock = { 1_000L },
            )

            // Disabled by default: enqueueing must not dispatch anything.
            batcher.enqueueAndMaybeDispatch(listOf(id1, id2))
            testScheduler.advanceUntilIdle()
            assertEquals(0, calls.get())

            // Enable and enqueue 6 UUIDs: first dispatch sends capped batch of 4.
            batcher.setEnabled(true)
            val sixIds = (1..6).map { UUID(0L, it.toLong()) }
            batcher.enqueueAndMaybeDispatch(sixIds)
            testScheduler.advanceUntilIdle()
            assertEquals(1, calls.get())
            assertEquals(listOf(4), batchSizes.toList())

            // Turning off immediately clears pending state and stops further dispatches.
            batcher.setEnabled(false)
            batcher.enqueueAndMaybeDispatch(listOf(id1, id2))
            testScheduler.advanceUntilIdle()
            assertEquals(1, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun physicsGeometryCacheEnforcesEntryAndByteLruLimitsAndUpdateCacheLimitsShrink() = runTest {
        val (meshBytes, _, _) = buildSyntheticLlMeshWithPhysics()
        val id1 = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val id2 = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val id3 = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val id4 = UUID.fromString("10000000-0000-0000-0000-000000000004")
        val fakeHttp = buildRangeMeshHttp(meshBytes)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val fetcher = MeshFetcher(
                http = fakeHttp,
                scope = scope,
                capability = { "http://sim.test/GetMesh2" },
                maxPhysicsEntries = 2,
                maxPhysicsCacheBytes = 8L * 1024L * 1024L,
            )
            fetcher.setPhysicsShapesOverlayEnabled(true)

            val res1 = fetcher.requestPhysicsGeometry(id1, preferMesh = true)!!.await()
            assertTrue(res1.isSuccess)
            val singleEntryBytes = MeshFetcher.estimateMeshFacesBytes(res1.getOrThrow())
            assertTrue("Estimated physics face bytes must be positive", singleEntryBytes > 0L)
            assertEquals(singleEntryBytes, fetcher.decodedPhysicsCacheBytes)

            assertTrue(fetcher.requestPhysicsGeometry(id2, preferMesh = true)!!.await().isSuccess)
            assertEquals(2, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(2, fetcher.decodedPhysicsMapEntryCount)

            // Touch id1 via peekPhysicsGeometry so id2 becomes LRU.
            assertNotNull(fetcher.peekPhysicsGeometry(id1, preferMesh = true))

            assertTrue(fetcher.requestPhysicsGeometry(id3, preferMesh = true)!!.await().isSuccess)
            assertEquals(2, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(2, fetcher.decodedPhysicsMapEntryCount)
            assertNotNull("Recently peeked id1 must be retained", fetcher.peekPhysicsGeometry(id1, preferMesh = true))
            assertNull("Least recently used id2 must be evicted", fetcher.peekPhysicsGeometry(id2, preferMesh = true))
            assertNotNull("Newly decoded id3 must be cached", fetcher.peekPhysicsGeometry(id3, preferMesh = true))

            // Touch id1 via requestPhysicsGeometry hit so id3 becomes LRU.
            assertTrue(fetcher.requestPhysicsGeometry(id1, preferMesh = true)!!.await().isSuccess)
            assertTrue(fetcher.requestPhysicsGeometry(id4, preferMesh = true)!!.await().isSuccess)
            assertNotNull("Recently requested id1 must be retained", fetcher.peekPhysicsGeometry(id1, preferMesh = true))
            assertNull("Least recently used id3 must be evicted", fetcher.peekPhysicsGeometry(id3, preferMesh = true))
            assertNotNull("Newly decoded id4 must be cached", fetcher.peekPhysicsGeometry(id4, preferMesh = true))

            // Enforce byte budget and verify updateCacheLimits shrinks immediately while preserving >= 1 entry.
            fetcher.updateCacheLimits(
                maxRawCacheBytes = fetcher.maxRawCacheBytes,
                maxDecodedEntries = fetcher.maxDecodedEntries,
                maxDecodedCacheBytes = fetcher.maxDecodedCacheBytes,
                maxPhysicsEntries = 10,
                maxPhysicsCacheBytes = singleEntryBytes * 2L,
            )
            assertEquals(10, fetcher.maxPhysicsEntries)
            assertEquals(singleEntryBytes * 2L, fetcher.maxPhysicsCacheBytes)
            assertTrue(fetcher.requestPhysicsGeometry(id2, preferMesh = true)!!.await().isSuccess)
            assertEquals(2, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(singleEntryBytes * 2L, fetcher.decodedPhysicsCacheBytes)

            // Shrinking below a single entry's footprint must preserve at least one active entry.
            fetcher.updateCacheLimits(
                maxRawCacheBytes = fetcher.maxRawCacheBytes,
                maxDecodedEntries = fetcher.maxDecodedEntries,
                maxDecodedCacheBytes = fetcher.maxDecodedCacheBytes,
                maxPhysicsEntries = 10,
                maxPhysicsCacheBytes = 1L,
            )
            assertEquals(1, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(1, fetcher.decodedPhysicsMapEntryCount)
            assertEquals(singleEntryBytes, fetcher.decodedPhysicsCacheBytes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun requestPhysicsGeometryGatesDecodeThroughDecodeGate() = runBlocking {
        val (meshBytes, _, _) = buildSyntheticLlMeshWithPhysics()
        val regularId = UUID.fromString("20000000-0000-0000-0000-000000000001")
        val physId = UUID.fromString("20000000-0000-0000-0000-000000000002")
        val decodeStarted = CountDownLatch(1)
        val releaseDecode = CountDownLatch(1)
        val physSliceFetched = CountDownLatch(1)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url.contains(regularId.toString())) {
                    return HttpResponse(200, byteArrayOf(1, 2, 3, 4))
                }
                val range = headers["Range"]
                val resp = if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt().coerceIn(0, meshBytes.size)
                    val endInclusive = parts[1].toInt().coerceAtMost(meshBytes.lastIndex)
                    val slice = if (start <= endInclusive) meshBytes.copyOfRange(start, endInclusive + 1) else ByteArray(0)
                    HttpResponse(206, slice)
                } else {
                    HttpResponse(200, meshBytes)
                }
                if (range != null && !range.startsWith("bytes=0-")) {
                    physSliceFetched.countDown()
                }
                return resp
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
            val fetcher = MeshFetcher(
                http = fakeHttp,
                scope = scope,
                capability = { "http://sim.test/GetMesh2" },
                maxDecodeConcurrent = 1,
                maxPriorityDecodeConcurrent = 1,
            )
            fetcher.meshDecoder = { _, _, _ ->
                decodeStarted.countDown()
                val _ = releaseDecode.await(5, TimeUnit.SECONDS)
                LlMesh.Decoded(lod = MeshFetcher.DEFAULT_LOD, faces = emptyList(), hasSkin = false)
            }
            fetcher.setPhysicsShapesOverlayEnabled(true)

            // Hold the single normal decodeGate permit with a standard mesh decode.
            val regularJob = fetcher.request(regularId, priority = MeshRequestPriority.WORLD_DISTANT_DEFAULT)!!
            assertTrue("Expected regular mesh decode to acquire decodeGate", decodeStarted.await(5, TimeUnit.SECONDS))

            // Request physics geometry; its HTTP slice fetch completes, but decode must block on decodeGate.
            val physicsJob = fetcher.requestPhysicsGeometry(physId, preferMesh = true)!!
            assertTrue("Expected physics slice HTTP fetch to finish", physSliceFetched.await(5, TimeUnit.SECONDS))
            // Deterministic gate sync instead of a wall-clock settle: the physics decode
            // is queued on decodeGate (sole permit held by the blocked regular decode),
            // so it cannot have completed yet.
            val _ =
                fetcher.decodeGateWaitingCount.awaitState(timeoutMs = 5_000, what = "physics decode queued on decodeGate") { it == 1 }
            assertFalse("Physics decode must wait for decodeGate permit", physicsJob.isCompleted)

            // Release the decodeGate permit; physics decode should now complete cleanly.
            releaseDecode.countDown()
            assertTrue(regularJob.await().isSuccess)
            assertTrue(physicsJob.await().isSuccess)
            assertNotNull(fetcher.peekPhysicsGeometry(physId, preferMesh = true))
        } finally {
            releaseDecode.countDown()
            scope.cancel()
        }
    }

    @Test
    fun requestPhysicsGeometryEvictsFailedDecodeWithCooldownAndClearsOnTrimAndLimitUpdate() = runTest {
        val (validMeshBytes, _, _) = buildSyntheticLlMeshWithPhysics()
        val corruptMeshBytes = corruptPhysicsMeshSlice(validMeshBytes)
        val meshId = UUID.fromString("30000000-0000-0000-0000-000000000001")
        val nowMs = AtomicLong(1_000L)
        val serveCorrupt = AtomicInteger(1)
        val httpCalls = AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                val payload = if (serveCorrupt.get() > 0) corruptMeshBytes else validMeshBytes
                val range = headers["Range"]
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt().coerceIn(0, payload.size)
                    val endInclusive = parts[1].toInt().coerceAtMost(payload.lastIndex)
                    val slice = if (start <= endInclusive) payload.copyOfRange(start, endInclusive + 1) else ByteArray(0)
                    return HttpResponse(206, slice)
                }
                return HttpResponse(200, payload)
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

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val fetcher = MeshFetcher(
                http = fakeHttp,
                scope = scope,
                capability = { "http://sim.test/GetMesh2" },
                retryAfterMs = 10_000L,
                clock = { nowMs.get() },
            )
            fetcher.setPhysicsShapesOverlayEnabled(true)

            // First attempt fails decode: failed Deferred is evicted from decodedPhysics and recorded in failure cache.
            val firstResult = fetcher.requestPhysicsGeometry(meshId, preferMesh = true)!!.await()
            assertTrue("Expected corrupt physics slice to fail decode", firstResult.isFailure)
            assertEquals(0, fetcher.decodedPhysicsMapEntryCount)
            assertEquals(0, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(1, fetcher.physicsDecodeFailureEntryCount)

            val callsAfterFailure = httpCalls.get()
            // Immediate retry during cooldown short-circuits without hitting the network.
            val cooldownResult = fetcher.requestPhysicsGeometry(meshId, preferMesh = true)!!.await()
            assertTrue(cooldownResult.isFailure)
            assertEquals(callsAfterFailure, httpCalls.get())

            // updateCacheLimits clears the failure cache so retries proceed immediately.
            fetcher.updateCacheLimits(
                maxRawCacheBytes = fetcher.maxRawCacheBytes,
                maxDecodedEntries = fetcher.maxDecodedEntries,
                maxDecodedCacheBytes = fetcher.maxDecodedCacheBytes,
            )
            assertEquals(0, fetcher.physicsDecodeFailureEntryCount)

            // Fail once more, then verify cooldown expiry allows recovery once valid bytes are served.
            assertTrue(fetcher.requestPhysicsGeometry(meshId, preferMesh = true)!!.await().isFailure)
            assertEquals(1, fetcher.physicsDecodeFailureEntryCount)
            serveCorrupt.set(0)
            nowMs.addAndGet(15_000L)

            val recovered = fetcher.requestPhysicsGeometry(meshId, preferMesh = true)!!.await()
            assertTrue("Expected recovery after cooldown expiry", recovered.isSuccess)
            assertNotNull(fetcher.peekPhysicsGeometry(meshId, preferMesh = true))

            // trimMemory clears cached physics geometry and resets byte accounting.
            fetcher.trimMemory()
            assertNull(fetcher.peekPhysicsGeometry(meshId, preferMesh = true))
            assertEquals(0, fetcher.decodedPhysicsCacheEntryCount)
            assertEquals(0L, fetcher.decodedPhysicsCacheBytes)
            assertEquals(0, fetcher.physicsDecodeFailureEntryCount)
        } finally {
            scope.cancel()
        }
    }

    private fun buildRangeMeshHttp(meshBytes: ByteArray): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val range = headers["Range"]
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                val start = parts[0].toInt().coerceIn(0, meshBytes.size)
                val endInclusive = parts[1].toInt().coerceAtMost(meshBytes.lastIndex)
                val slice = if (start <= endInclusive) meshBytes.copyOfRange(start, endInclusive + 1) else ByteArray(0)
                return HttpResponse(206, slice)
            }
            return HttpResponse(200, meshBytes)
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

    private fun corruptPhysicsMeshSlice(validMeshBytes: ByteArray): ByteArray {
        val header = checkNotNull(LlMesh.parseHeader(validMeshBytes))
        val range = checkNotNull(header.physicsMeshRange)
        val corrupted = validMeshBytes.copyOf()
        val start = header.headerEnd + range.offset
        for (i in start until (start + range.size).coerceAtMost(corrupted.size)) {
            corrupted[i] = (corrupted[i].toInt() xor 0xFF).toByte()
        }
        return corrupted
    }

    private fun buildSyntheticLlMeshWithPhysics(): Triple<ByteArray, LlMesh.BlockRange, LlMesh.BlockRange> {
        val physicsMeshLlsd = listOf(
            mapOf(
                "Position" to encodeQuantizedPositions(
                    floatArrayOf(
                        -0.5f, -0.5f, -0.5f,
                        0.5f, -0.5f, -0.5f,
                        0.0f, 0.5f, 0.5f,
                    ),
                ),
                "TriangleList" to encodeTriangleIndices(intArrayOf(0, 1, 2)),
            ),
        )
        val physicsMeshCompressed = zlibCompress(LlsdBinary.encode(physicsMeshLlsd, includeSentinel = false))

        val physicsConvexLlsd = mapOf(
            "BoundingVerts" to encodeQuantizedPositions(
                floatArrayOf(
                    -0.5f, -0.5f, -0.5f,
                    0.5f, -0.5f, -0.5f,
                    0.5f, 0.5f, -0.5f,
                    -0.5f, 0.5f, 0.5f,
                ),
            ),
        )
        val physicsConvexCompressed = zlibCompress(LlsdBinary.encode(physicsConvexLlsd, includeSentinel = false))

        val physicsMeshRange = LlMesh.BlockRange(offset = 0, size = physicsMeshCompressed.size)
        val physicsConvexRange = LlMesh.BlockRange(
            offset = physicsMeshCompressed.size,
            size = physicsConvexCompressed.size,
        )

        val headerMap = mapOf(
            "version" to 1,
            "physics_mesh" to mapOf("offset" to physicsMeshRange.offset, "size" to physicsMeshRange.size),
            "physics_convex" to mapOf("offset" to physicsConvexRange.offset, "size" to physicsConvexRange.size),
        )
        val headerBytes = LlsdBinary.encode(headerMap, includeSentinel = false)
        val out = ByteArrayOutputStream(headerBytes.size + physicsMeshCompressed.size + physicsConvexCompressed.size)
        out.write(headerBytes)
        out.write(physicsMeshCompressed)
        out.write(physicsConvexCompressed)
        return Triple(out.toByteArray(), physicsMeshRange, physicsConvexRange)
    }

    private fun encodeQuantizedPositions(xyz: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(xyz.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in xyz) {
            val u16 = (((v + 0.5f).coerceIn(0f, 1f)) * 65535f).toInt().coerceIn(0, 65535)
            val _ = buf.putShort(u16.toShort())
        }
        return buf.array()
    }

    private fun encodeTriangleIndices(indices: IntArray): ByteArray {
        val buf = ByteBuffer.allocate(indices.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (idx in indices) {
            val _ = buf.putShort(idx.toShort())
        }
        return buf.array()
    }

    private fun zlibCompress(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val tmp = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(tmp)
            if (n > 0) out.write(tmp, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }
}
