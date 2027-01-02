package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DEFAULT_AWAIT_TIMEOUT_MS
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PredictiveTextureUsageHint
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SharedTextureCacheCoordinatorPart3Test : SharedTextureCacheCoordinatorTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `evictOversizedMediaTextures evicts active oversized media variants and retains compliant media and world textures`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            var mediaCap = 1024
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = true

                    override fun maxMediaDimension(): Int = mediaCap

                    override fun estimateMediaBytes(
                        texture: FakeHandle,
                        requestedWidth: Int,
                        requestedHeight: Int,
                    ): Long = texture.width.toLong() * texture.height.toLong() * 4L

                    override fun mediaTextureExceedsCap(texture: FakeHandle): Boolean = texture.width > mediaCap || texture.height > mediaCap
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val oversizedId = UUID.randomUUID()
            val compliantId = UUID.randomUUID()
            val worldAssetId = UUID.randomUUID()
            coordinator.collectActiveTextureIds = { setOf(oversizedId, compliantId, worldAssetId) }

            val worldData = sampleTexture(16)
            val worldBytes = TextureEviction.gpuBytes(worldData)
            pool.putTexture(worldAssetId, worldData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(worldAssetId))

            assertTrue(coordinator.updateMediaFrame(oversizedId, mediaFrame(512, 256), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(coordinator.updateMediaFrame(compliantId, mediaFrame(256, 256), 0xFF000000.toInt(), clearFirst = true))

            val oversizedBytes = 512L * 256L * 4L * 2L // SRGB + LINEAR variants
            val compliantBytes = 256L * 256L * 4L * 2L // SRGB + LINEAR variants
            assertEquals(oversizedBytes + compliantBytes, coordinator.mediaTextureBytesUsed)
            assertEquals(worldBytes, coordinator.textureBytesUsed)
            assertTrue(coordinator.isResidentFull(oversizedId))
            assertTrue(coordinator.isResidentFull(compliantId))

            // Lower cap to 256px and evict oversized media textures even though they are active/visible.
            mediaCap = 256
            coordinator.evictOversizedMediaTextures()

            assertNull(coordinator.getResidentMedia(oversizedId, TextureColorSpace.SRGB))
            assertNull(coordinator.getResidentMedia(oversizedId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(oversizedId))

            assertNotNull(coordinator.getResidentMedia(compliantId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.getResidentMedia(compliantId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(compliantId))
            assertTrue(coordinator.isResidentFull(worldAssetId))

            val prunedEvents = backend.destroyEvents.filter { it.kind == "pruned_media" }
            assertEquals("Both SRGB and LINEAR variants of oversized media must be destroyed", 2, prunedEvents.size)
            assertTrue(prunedEvents.all { it.id == oversizedId && it.replacement == null })
            assertEquals(compliantBytes, coordinator.mediaTextureBytesUsed)
            assertEquals(worldBytes, coordinator.textureBytesUsed)

            // Raising cap and calling evictOversizedMediaTextures again is a no-op.
            mediaCap = 2048
            coordinator.evictOversizedMediaTextures()
            assertEquals(2, backend.destroyEvents.size)
            assertNotNull(coordinator.getResidentMedia(compliantId, TextureColorSpace.SRGB))
            assertEquals(compliantBytes, coordinator.mediaTextureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun cumulativeGpuTextureEvictionsTrackAllEvictionTrimAndFlushPathsWithoutCountingDestroy() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            var nowNs = 1_000_000L
            val backend = object : FakeBackend() {
                override fun estimateMediaBytes(
                    texture: FakeHandle,
                    requestedWidth: Int,
                    requestedHeight: Int,
                ): Long = texture.width.toLong() * texture.height.toLong() * 4L
            }
            val texData = sampleTexture(16)
            val texBytes = TextureEviction.gpuBytes(texData)
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 16,
                clockNs = { nowNs },
            )
            coordinator.budgetBytes = texBytes * 8L

            // 1. evictTexture (explicit single asset eviction -> evictResident)
            val id1 = UUID.randomUUID()
            pool.putTexture(id1, texData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            coordinator.evictTexture(id1)
            assertEquals(1L, coordinator.gpuTextureEvictions)
            assertEquals(texBytes, coordinator.gpuTextureEvictedBytes)

            // 2. evictLocalTextures (explicit local texture eviction -> evictResident)
            val localId = UUID.fromString("4c504c54-4c54-4000-8000-000000000001")
            pool.putTexture(localId, texData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(localId))
            assertEquals(1, coordinator.evictLocalTextures())
            assertEquals(2L, coordinator.gpuTextureEvictions)
            assertEquals(texBytes * 2L, coordinator.gpuTextureEvictedBytes)

            // 3. evictMediaToBudget -> evictMedia (media LRU overflow when budgetBytes is tight)
            val media1 = UUID.randomUUID()
            val media2 = UUID.randomUUID()
            val media3 = UUID.randomUUID()
            val oneMediaBytes = 64L * 64L * 4L
            coordinator.budgetBytes = oneMediaBytes * 2L
            coordinator.beginFrameBudget()
            nowNs += 1_000_000L
            assertTrue(coordinator.updateMediaFrame(media1, mediaFrame(64, 64), 0xFF000000.toInt(), clearFirst = true))
            repeat(3) { coordinator.beginFrameBudget() }
            nowNs += 1_000_000L
            assertTrue(coordinator.updateMediaFrame(media2, mediaFrame(64, 64), 0xFF000000.toInt(), clearFirst = true))
            repeat(3) { coordinator.beginFrameBudget() }
            nowNs += 1_000_000L
            assertTrue(coordinator.updateMediaFrame(media3, mediaFrame(64, 64), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(3L, coordinator.gpuTextureEvictions)
            assertEquals(texBytes * 2L + oneMediaBytes, coordinator.gpuTextureEvictedBytes)

            // 4. handleLruEviction + evictFor via trimMemory
            coordinator.budgetBytes = texBytes * 8L + oneMediaBytes * 4L
            val trimId1 = UUID.randomUUID()
            val trimId2 = UUID.randomUUID()
            pool.putTexture(trimId1, texData)
            pool.putTexture(trimId2, texData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(trimId1))
            assertNotNull(coordinator.get(trimId2))
            coordinator.collectActiveTextureIds = { emptySet() }
            val beforeTrimCount = coordinator.gpuTextureEvictions
            val beforeTrimBytes = coordinator.gpuTextureEvictedBytes
            coordinator.trimMemory(tier = MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertTrue("trimMemory must record evicted textures", coordinator.gpuTextureEvictions > beforeTrimCount)
            assertTrue("trimMemory must record evicted bytes", coordinator.gpuTextureEvictedBytes > beforeTrimBytes)

            // 5. flushCachedTextures
            val flushId = UUID.randomUUID()
            pool.putTexture(flushId, texData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(flushId))
            val beforeFlushCount = coordinator.gpuTextureEvictions
            val beforeFlushBytes = coordinator.gpuTextureEvictedBytes
            coordinator.flushCachedTextures()
            assertTrue("flushCachedTextures must record evicted textures", coordinator.gpuTextureEvictions >= beforeFlushCount + 1L)
            assertTrue("flushCachedTextures must record evicted bytes", coordinator.gpuTextureEvictedBytes >= beforeFlushBytes + texBytes)

            // 6. destroy() teardown must NOT count as evictions
            val finalId = UUID.randomUUID()
            pool.putTexture(finalId, texData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(finalId))
            val countBeforeDestroy = coordinator.gpuTextureEvictions
            val bytesBeforeDestroy = coordinator.gpuTextureEvictedBytes
            coordinator.destroy()
            assertEquals("destroy() must not increment gpuTextureEvictions", countBeforeDestroy, coordinator.gpuTextureEvictions)
            assertEquals("destroy() must not increment gpuTextureEvictedBytes", bytesBeforeDestroy, coordinator.gpuTextureEvictedBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `500 pending hints including failures prune failed hints and skip peek probes on idle frames`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val failedIds = List(50) { UUID.randomUUID() }.toSet()
            val pendingIds = List(450) { UUID.randomUUID() }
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
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
            )
            val backend = FakeBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = backend,
                maxUploadsPerFrame = 8,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            // Populate 500 pending hints (450 never-ready + 50 that will fail with HTTP 404).
            for (id in pendingIds) {
                coordinator.recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = true, usage = TextureUsage.SRGB_COLOR)
            }
            for (id in failedIds) {
                coordinator.recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = true, usage = TextureUsage.SRGB_COLOR)
                assertTrue(fetcher.request(id, usage = TextureUsage.SRGB_COLOR))
            }
            assertEquals(500, coordinator.queuedHintCount)

            // Wait for all 50 failure tombstones to be recorded and delivered.
            scope.awaitIdle(timeoutMs = 10_000L, what = "failed texture fetches")
            assertEquals(failedIds.size, coordinator.failedEventQueueSizeForTest)

            // First drain prunes all 50 failed hints and leaves 450 pending hints, with 0 ready peeks.
            coordinator.beginFrameBudget()
            val firstUploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertTrue(firstUploaded.isEmpty())
            assertEquals(450, coordinator.queuedHintCount)
            for (id in failedIds) {
                assertFalse("Failed hint $id must be pruned from queuedHints", coordinator.hasQueuedHints(id))
            }
            assertEquals(0, coordinator.drainReadyPeekCountForTest)

            // Repeated idle-frame drains must perform zero fetcher.peek probes.
            repeat(20) {
                coordinator.beginFrameBudget()
                assertTrue(coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8).isEmpty())
            }
            assertEquals(450, coordinator.queuedHintCount)
            assertEquals(
                "Idle frames with 450 pending hints must perform zero fetcher.peek probes",
                0,
                coordinator.drainReadyPeekCountForTest,
            )

            // Recording a hint for an already-failed texture enqueues a failure event and prunes on next drain.
            val alreadyFailedId = failedIds.first()
            coordinator.recordHint(alreadyFailedId, TextureColorSpace.SRGB, allowCompactRgb565 = true, usage = TextureUsage.SRGB_COLOR)
            assertTrue(coordinator.hasQueuedHints(alreadyFailedId))
            coordinator.beginFrameBudget()
            assertTrue(coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8).isEmpty())
            assertFalse(coordinator.hasQueuedHints(alreadyFailedId))

            coordinator.destroy()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pre-decoded hint budget-deferred ready event and async local texture upload and report UUIDs`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val registry = LocalTextureRegistry()
        try {
            val j2k = J2kEncoder.encodeCodestream(ByteArray(16 * 16 * 3) { 0x60 }, 16, 16, components = 3, levels = 1)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, j2k)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val compressor = TextureBlockCompressor { _, width, height, _, _ ->
                listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
            }
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 64,
                blockCompressor = compressor,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                    alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
                ),
                localTextureResolver = registry::resolveTextureData,
            )
            var nowNs = 1_000_000L
            var deferNextEstimate = false
            val backend = object : FakeBackend(
                supportedFormats = setOf(TexturePixelFormat.RGBA8, TexturePixelFormat.ETC2_RGB8),
            ) {
                override fun estimateBytes(data: TextureData): Long {
                    if (deferNextEstimate) {
                        deferNextEstimate = false
                        nowNs += 10_000_000L
                    }
                    return super.estimateBytes(data)
                }

                override fun upload(
                    id: UUID,
                    data: TextureData,
                    entry: SharedTextureEntry?,
                ): FakeHandle {
                    val handle = super.upload(id, data, entry)
                    deferNextEstimate = true
                    return handle
                }
            }
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = backend,
                maxUploadsPerFrame = 8,
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 1_000_000L,
            )

            // 1. Decode a texture BEFORE recordHint is called.
            val preDecodedId = UUID.randomUUID()
            assertTrue(fetcher.request(preDecodedId, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "pre-decoded texture")
            assertNotNull(fetcher.peek(preDecodedId, TextureUsage.SRGB_COLOR))

            // Drain once to discard the earlier listener event before recordHint exists.
            coordinator.beginFrameBudget()
            assertTrue(coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8).isEmpty())

            // Record hint for the pre-decoded texture first, then decode a second texture that will hit the time budget.
            coordinator.recordHint(preDecodedId, TextureColorSpace.SRGB, allowCompactRgb565 = false, usage = TextureUsage.SRGB_COLOR)
            val deferredId = UUID.randomUUID()
            coordinator.recordHint(deferredId, TextureColorSpace.SRGB, allowCompactRgb565 = false, usage = TextureUsage.SRGB_COLOR)
            assertTrue(fetcher.request(deferredId, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "second texture")

            // Frame 1: first upload succeeds, second hits time budget mid-drain, marks deferredThisFrame,
            // and re-queues deferredId for Frame 2.
            coordinator.beginFrameBudget()
            val frame1Uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(preDecodedId), frame1Uploaded)
            assertTrue("Second texture must trigger uploadBudget.deferredThisFrame", coordinator.uploadsDeferredThisFrame)
            assertFalse(coordinator.hasQueuedHints(preDecodedId))
            assertTrue(coordinator.isResidentFull(preDecodedId, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR, allowCompactRgb565 = false))
            assertTrue("Budget-deferred hint must remain queued", coordinator.hasQueuedHints(deferredId))
            assertTrue("Budget-deferred ready event must be re-queued", coordinator.readyEventQueueSizeForTest >= 1)

            // Frame 2: budget-deferred texture uploads and is pruned.
            deferNextEstimate = false
            coordinator.beginFrameBudget()
            val frame2Uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(deferredId), frame2Uploaded)
            assertFalse(coordinator.hasQueuedHints(deferredId))
            assertTrue(coordinator.isResidentFull(deferredId, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR, allowCompactRgb565 = false))

            // 3. Async local texture preparation (needs compression on background thread).
            deferNextEstimate = false
            val (localEntry, _) = registry.register(
                displayName = "Async Local Brick",
                width = 128,
                height = 128,
                rgbaBottomUp = ByteArray(128 * 128 * 4) { 0x50 },
                hasAlpha = false,
            )
            val localReady = CompletableDeferred<Unit>()
            val localListener = object : TextureFetcher.CompletionListener {
                override fun onFullReady(id: UUID, usage: TextureUsage) {
                    if (id == localEntry.id && usage == TextureUsage.SRGB_COLOR) {
                        val _ = localReady.complete(Unit)
                    }
                }

                override fun onFailed(id: UUID, usage: TextureUsage) = Unit
            }
            fetcher.addCompletionListener(localListener)
            coordinator.recordHint(localEntry.id, TextureColorSpace.SRGB, allowCompactRgb565 = false, usage = TextureUsage.SRGB_COLOR)
            assertTrue(fetcher.request(localEntry.id, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "async local texture prep")
            withTimeout(5_000L) { localReady.await() }
            fetcher.removeCompletionListener(localListener)

            coordinator.beginFrameBudget()
            val frame3Uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(localEntry.id), frame3Uploaded)
            assertFalse(coordinator.hasQueuedHints(localEntry.id))
            assertTrue(coordinator.isResidentFull(localEntry.id, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR, allowCompactRgb565 = false))

            coordinator.destroy()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `destroy detaches completion listener and flushCachedTextures clears pending ready events`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val failId = UUID.randomUUID()
            val j2k = J2kEncoder.encodeCodestream(ByteArray(16 * 16 * 3) { 0x55 }, 16, 16, components = 3, levels = 1)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = if (url.contains(failId.toString())) {
                    HttpResponse(404, ByteArray(0))
                } else {
                    HttpResponse(200, j2k)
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
            )
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = FakeBackend(),
                maxUploadsPerFrame = 8,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            // Queue a ready event and verify flushCachedTextures clears it.
            val flushTestId = UUID.randomUUID()
            assertTrue(fetcher.request(flushTestId, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "flush test decode")
            assertTrue(coordinator.readyEventQueueSizeForTest >= 1)
            coordinator.flushCachedTextures()
            assertEquals(0, coordinator.readyEventQueueSizeForTest)
            assertEquals(0, coordinator.failedEventQueueSizeForTest)

            // Destroy coordinator, then trigger both a successful decode and a failure on TextureFetcher.
            coordinator.destroy()
            val postDestroyOkId = UUID.randomUUID()
            assertTrue(fetcher.request(postDestroyOkId, usage = TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.request(failId, usage = TextureUsage.LINEAR_DATA))
            scope.awaitIdle(timeoutMs = 10_000L, what = "post-destroy fetches")

            assertEquals(
                "Destroyed coordinator must receive zero ready events",
                0,
                coordinator.readyEventQueueSizeForTest,
            )
            assertEquals(
                "Destroyed coordinator must receive zero failed events",
                0,
                coordinator.failedEventQueueSizeForTest,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resetAfterContextLoss detaches completion listener and clears state without backend teardown`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val failId = UUID.randomUUID()
            val j2k = J2kEncoder.encodeCodestream(ByteArray(16 * 16 * 3) { 0x55 }, 16, 16, components = 3, levels = 1)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = if (url.contains(failId.toString())) {
                    HttpResponse(404, ByteArray(0))
                } else {
                    HttpResponse(200, j2k)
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
            )
            val backend = FakeBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = null,
                backend = backend,
                maxUploadsPerFrame = 8,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            // Populate resident asset texture, resident media texture, queued hint, and pending ready event.
            val assetId = UUID.randomUUID()
            val mediaId = UUID.randomUUID()
            val pendingId = UUID.randomUUID()
            coordinator.insertResidentAssetForTest(
                id = assetId,
                texture = FakeHandle(handleId = 10, isPreview = false, width = 16, height = 16),
                byteSize = 1024L,
            )
            assertTrue(
                coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true),
            )
            coordinator.recordHint(pendingId, TextureColorSpace.SRGB, allowCompactRgb565 = false, usage = TextureUsage.SRGB_COLOR)
            assertTrue(fetcher.request(pendingId, usage = TextureUsage.SRGB_COLOR))
            scope.awaitIdle(timeoutMs = 10_000L, what = "pre-reset decode")
            assertTrue(coordinator.readyEventQueueSizeForTest >= 1)
            assertTrue(coordinator.textureBytesUsed > 0L)
            assertTrue(coordinator.mediaTextureBytesUsed > 0L)

            coordinator.collectActiveTextureIds = { setOf(assetId) }
            assertEquals(1024L, coordinator.residentBytesForTexture(assetId))
            assertTrue((coordinator.residentBytesForTexture(mediaId) ?: 0L) > 0L)
            // Context-loss reset clears CPU-side maps and detaches listener without calling destroyOnTeardown.
            coordinator.resetAfterContextLoss()
            assertTrue(
                "resetAfterContextLoss must not invoke backend teardown callbacks",
                backend.destroyEvents.isEmpty(),
            )
            assertNull(coordinator.residentBytesForTexture(assetId))
            assertNull(coordinator.residentBytesForTexture(mediaId))
            assertEquals(0, coordinator.readyEventQueueSizeForTest)
            assertEquals(0, coordinator.failedEventQueueSizeForTest)
            assertEquals(0, coordinator.queuedHintCount)
            assertNull(coordinator.peekResident(assetId))
            assertNull(coordinator.getResidentMedia(mediaId))
            assertEquals(0L, coordinator.textureBytesUsed)
            assertEquals(0L, coordinator.mediaTextureBytesUsed)

            // Simulate completion callbacks that passed the outer destroyed check but were
            // delayed before enqueue. The admission check must be inside the queue lock.
            val ready = coordinator.javaClass.getDeclaredMethod("enqueueReadyEvent", UUID::class.java, TextureUsage::class.java)
            val failed = coordinator.javaClass.getDeclaredMethod("enqueueFailedEvent", UUID::class.java, TextureUsage::class.java)
            ready.isAccessible = true
            failed.isAccessible = true
            val _ = ready.invoke(coordinator, UUID.randomUUID(), TextureUsage.SRGB_COLOR)
            val _ = failed.invoke(coordinator, UUID.randomUUID(), TextureUsage.LINEAR_DATA)
            assertEquals("Delayed ready callback must not repopulate queue", 0, coordinator.readyEventQueueSizeForTest)
            assertEquals("Delayed failure callback must not repopulate queue", 0, coordinator.failedEventQueueSizeForTest)
            assertNull(coordinator.collectActiveTextureIds)

            // Trigger subsequent success and failure fetches and confirm listener was detached.
            val postResetOkId = UUID.randomUUID()
            assertTrue(fetcher.request(postResetOkId, usage = TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.request(failId, usage = TextureUsage.LINEAR_DATA))
            scope.awaitIdle(timeoutMs = 10_000L, what = "post-reset fetches")
            assertEquals(
                "Reset coordinator must receive zero ready events",
                0,
                coordinator.readyEventQueueSizeForTest,
            )
            assertEquals(
                "Reset coordinator must receive zero failed events",
                0,
                coordinator.failedEventQueueSizeForTest,
            )

            // Repeated resetAfterContextLoss and subsequent destroy remain idempotent with zero backend calls.
            coordinator.resetAfterContextLoss()
            coordinator.destroy()
            assertTrue(
                "Subsequent destroy after resetAfterContextLoss must not invoke backend teardown on cleared entries",
                backend.destroyEvents.isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `evictInactiveOnRegionChange reclaims departed textures below budget and in usedLastFrame while preserving active textures`() {
        val scope = CoroutineScope(SupervisorJob())
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000_000L
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 16,
                maxPreloadUploadsPerFrame = 8,
                maxUploadBytesPerFrame = 64L * 1024L * 1024L,
                initialBudgetBytes = 64L * 1024L * 1024L,
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
            )

            val departedSceneId = UUID.randomUUID()
            val departedMediaId = UUID.randomUUID()
            val selfAvatarId = UUID.randomUUID()
            val hudId = UUID.randomUUID()
            val terrainId = UUID.randomUUID()
            val activeMediaId = UUID.randomUUID()
            val newRegionSceneId = UUID.randomUUID()

            pool.putTexture(departedSceneId, sampleTexture(64))
            pool.putTexture(selfAvatarId, sampleTexture(64))
            pool.putTexture(hudId, sampleTexture(64))
            pool.putTexture(terrainId, sampleTexture(64))
            pool.putTexture(newRegionSceneId, sampleTexture(64))

            // Frame 1 (old region): upload departed scene, self-avatar, HUD, terrain, and both media textures.
            coordinator.beginFrameBudget()
            pool.enqueueReadyForGpuIfPooled(departedSceneId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, highPriority = false)
            pool.enqueueReadyForGpuIfPooled(selfAvatarId, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 0f, highPriority = true)
            pool.enqueueReadyForGpuIfPooled(hudId, PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD, 0f, highPriority = true)
            pool.enqueueReadyForGpuIfPooled(terrainId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 2f, highPriority = false)
            val uploadedFrame1 = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(departedSceneId, selfAvatarId, hudId, terrainId), uploadedFrame1)
            assertTrue(coordinator.updateMediaFrame(departedMediaId, mediaFrame(32, 32), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(coordinator.updateMediaFrame(activeMediaId, mediaFrame(32, 32), 0xFF000000.toInt(), clearFirst = true))

            val totalBeforeTeleport = coordinator.textureBytesUsed
            assertTrue("Total resident bytes must be well below 64 MiB budget", totalBeforeTeleport < coordinator.budgetBytes)

            // Frame 2 (teleport to new region): old-region textures are now in usedLastFrame.
            // Upload one new-region texture in usedThisFrame; collectActiveTextureIds reports active scene/avatar/terrain/HUD/media.
            nowNs += 16_000_000L
            coordinator.beginFrameBudget()
            pool.enqueueReadyForGpuIfPooled(newRegionSceneId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, highPriority = false)
            val uploadedFrame2 = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(newRegionSceneId), uploadedFrame2)

            coordinator.collectActiveTextureIds = {
                setOf(selfAvatarId, hudId, terrainId, activeMediaId)
            }

            coordinator.evictInactiveOnRegionChange()

            assertFalse("Departed-region asset texture in usedLastFrame must be evicted", coordinator.isResidentFull(departedSceneId))
            assertFalse("Departed-region unbound media texture must be evicted", coordinator.isResidentFull(departedMediaId))
            assertTrue("Self-avatar texture must stay resident", coordinator.isResidentFull(selfAvatarId))
            assertTrue("Worn HUD texture must stay resident", coordinator.isResidentFull(hudId))
            assertTrue("Active terrain texture must stay resident", coordinator.isResidentFull(terrainId))
            assertTrue("Active bound media texture must stay resident", coordinator.isResidentFull(activeMediaId))
            assertTrue("New-region texture uploaded this frame must stay resident", coordinator.isResidentFull(newRegionSceneId))
            assertEquals(
                setOf(departedSceneId, departedMediaId),
                backend.destroyEvents.mapNotNull { it.id }.toSet(),
            )
            assertEquals(1, backend.destroyEvents.count { it.kind == "evicted" && it.id == departedSceneId })
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == departedMediaId })
            assertEquals(2L, coordinator.gpuTextureEvictions)
            assertTrue(coordinator.gpuTextureEvictedBytes > 0L)

            coordinator.destroy()
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun nullUuidFailsClosedAcrossCoordinatorCaches() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val backend = FakeBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = TextureFetcher(dummyHttp(), scope, { null }),
                sharedPool = null,
                backend = backend,
                maxUploadsPerFrame = 4,
            )
            val nullId = FaceAppearance.NULL_ID
            coordinator.recordHint(nullId)
            coordinator.recordPrefetchHint(nullId, PredictiveTextureUsageHint.SRGB_COLOR)
            coordinator.enqueuePriorityLocal(
                id = nullId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 1f,
                targetMaxDimension = 512,
                highPriority = true,
            )
            assertFalse(coordinator.hasQueuedHints(nullId))
            assertEquals(0, coordinator.queuedHintCount)
            assertFalse(coordinator.warmPreviewMip(nullId, PredictiveTextureUsageHint.SRGB_COLOR))
            assertFalse(coordinator.warmPreviewMip(nullId))
            assertFalse(
                coordinator.updateMediaFrame(nullId, mediaFrame(32, 32), 0xFF000000.toInt(), clearFirst = true),
            )
            assertTrue(backend.mediaSubRectUploads.isEmpty())
            assertNull(coordinator.get(nullId))
            assertNull(coordinator.peekResident(nullId))
            assertNull(coordinator.peekAnyResident(nullId))
            assertNull(coordinator.getResidentMedia(nullId))
            assertFalse(coordinator.isResidentFull(nullId))
            assertFalse(coordinator.isResidentFull(nullId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.failed(nullId))
            coordinator.touch(nullId)
            assertTrue(coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 4).isEmpty())
            assertNull(coordinator.peekHasAlpha(nullId))
            coordinator.destroy()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun peekHasAlphaTracksUploadsPromotionEvictionFlushTeardownMediaAndSentinels() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val backend = FakeBackend()
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                initialBudgetBytes = 64L * 1024L,
                maxUploadTimeBudgetNs = 0L,
            )
            coordinator.beginFrameBudget()

            val opaqueId = UUID(0xA100L, 1L)
            val alphaId = UUID(0xA100L, 2L)
            val promotedId = UUID(0xA100L, 3L)
            val mediaId = UUID(0xA100L, 4L)
            val bomId = AvatarTextureSlots.BOM_HEAD

            assertNull(coordinator.peekHasAlpha(FaceAppearance.NULL_ID))
            assertNull(coordinator.peekHasAlpha(bomId))
            assertNull(coordinator.peekHasAlpha(opaqueId))

            // Opaque upload -> false
            val _ = pool.putTexture(opaqueId, sampleTexture(32, hasAlpha = false))
            assertNotNull(coordinator.get(opaqueId))
            assertEquals(false, coordinator.peekHasAlpha(opaqueId))

            // Alpha upload -> true
            val _ = pool.putTexture(alphaId, sampleTexture(32, hasAlpha = true))
            assertNotNull(coordinator.get(alphaId))
            assertEquals(true, coordinator.peekHasAlpha(alphaId))

            // Preview upload (opaque) promoted to full (alpha) -> updates to true
            val _ = pool.putTexture(promotedId, sampleTexture(16, isPreviewMip = true, targetMaxDimension = 64, hasAlpha = false))
            assertNotNull(coordinator.get(promotedId))
            assertEquals(false, coordinator.peekHasAlpha(promotedId))
            val _ = pool.putTexture(promotedId, sampleTexture(64, isPreviewMip = false, targetMaxDimension = 64, hasAlpha = true))
            assertNotNull(coordinator.get(promotedId))
            assertEquals(true, coordinator.peekHasAlpha(promotedId))

            // Media texture -> always true
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(32, 32), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(true, coordinator.peekHasAlpha(mediaId))

            // Explicit eviction clears alpha entry
            assertTrue(coordinator.evictTexture(opaqueId))
            assertNull(coordinator.peekHasAlpha(opaqueId))

            // LRU eviction clears alpha entry when budget shrinks after it ages out of recent-use protection
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.applyBudgetBytes(1L)
            assertNull(coordinator.peekHasAlpha(alphaId))

            // Flush clears resident asset alpha entries while preserving resident media
            val _ = pool.putTexture(opaqueId, sampleTexture(32, hasAlpha = false))
            coordinator.applyBudgetBytes(64L * 1024L)
            assertNotNull(coordinator.get(opaqueId))
            assertEquals(false, coordinator.peekHasAlpha(opaqueId))
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(32, 32), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(true, coordinator.peekHasAlpha(mediaId))
            coordinator.flushCachedTextures()
            assertNull(coordinator.peekHasAlpha(opaqueId))
            assertEquals(true, coordinator.peekHasAlpha(mediaId))

            // Teardown clears everything including media
            coordinator.destroy()
            assertNull(coordinator.peekHasAlpha(mediaId))
            assertNull(coordinator.peekHasAlpha(promotedId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun peekHasAlphaTracksAssetsPromotionMediaEvictionAndFlush() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val alphaById = java.util.concurrent.ConcurrentHashMap<UUID, Boolean>()
            val backend = object : FakeBackend() {
                override fun upload(
                    id: UUID,
                    data: TextureData,
                    entry: SharedTextureEntry?,
                ): FakeHandle = super.upload(id, data, entry).copy(
                    hasAlpha = alphaById[id] ?: data.hasAlpha,
                )

                override fun createMediaTexture(
                    width: Int,
                    height: Int,
                    backgroundColorArgb: Int,
                ): FakeHandle = super.createMediaTexture(width, height, backgroundColorArgb).copy(hasAlpha = true)
            }
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            var nowMs = 1_000L
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                clockMs = { nowMs },
                initialBudgetBytes = 4L * 1024L * 1024L,
            )

            val opaqueId = UUID(0xAA01L, 1L)
            val alphaId = UUID(0xAA01L, 2L)
            val promotedId = UUID(0xAA01L, 3L)
            val mediaId = UUID(0xAA01L, 4L)

            assertNull(coordinator.peekHasAlpha(FaceAppearance.NULL_ID))
            assertNull(coordinator.peekHasAlpha(opaqueId))

            val opaqueData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 0xFF.toByte() }),
                isPreviewMip = false,
                targetMaxDimension = 512,
            )
            val alphaData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
                isPreviewMip = false,
                targetMaxDimension = 512,
            )
            val previewOpaqueData = TextureData(
                width = 2,
                height = 2,
                hasAlpha = false,
                levels = listOf(ByteArray(2 * 2 * 4) { 0xFF.toByte() }),
                isPreviewMip = true,
                targetMaxDimension = 64,
            )

            pool.putTexture(opaqueId, opaqueData)
            pool.putTexture(alphaId, alphaData)
            pool.putTexture(promotedId, previewOpaqueData)

            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(opaqueId, colorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.get(alphaId, colorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.get(promotedId, colorSpace = TextureColorSpace.SRGB))
            assertEquals(false, coordinator.peekHasAlpha(opaqueId))
            assertEquals(true, coordinator.peekHasAlpha(alphaId))
            assertEquals(false, coordinator.peekHasAlpha(promotedId))

            // Promote preview mip (opaque) to full mip (alpha) and verify peekHasAlpha updates.
            pool.putTexture(promotedId, alphaData)
            assertNotNull(coordinator.get(promotedId, targetMaxDimension = 512, colorSpace = TextureColorSpace.SRGB))
            assertEquals(true, coordinator.peekHasAlpha(promotedId))

            // Media upload populates peekHasAlpha and pruneMediaTextures clears it.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(true, coordinator.peekHasAlpha(mediaId))

            // Explicit evictTexture removes alpha metadata.
            assertTrue(coordinator.evictTexture(alphaId))
            assertNull(coordinator.peekHasAlpha(alphaId))

            // flushCachedTextures clears asset alpha entries while preserving resident media.
            coordinator.flushCachedTextures()
            assertNull(coordinator.peekHasAlpha(opaqueId))
            assertNull(coordinator.peekHasAlpha(promotedId))
            assertEquals(true, coordinator.peekHasAlpha(mediaId))

            // Pruning media clears its alpha entry.
            nowMs += ObjectMediaPlayback.MAX_INACTIVE_MS + 1_000L
            coordinator.pruneMediaTextures(nowMs)
            assertNull(coordinator.peekHasAlpha(mediaId))

            // LRU eviction clears alpha entry.
            val lruIdA = UUID(0xAA02L, 1L)
            val lruIdB = UUID(0xAA02L, 2L)
            val bigOpaque = TextureData(
                width = 64,
                height = 64,
                hasAlpha = false,
                levels = listOf(ByteArray(64 * 64 * 4) { 0xFF.toByte() }),
                isPreviewMip = false,
                targetMaxDimension = 512,
            )
            coordinator.budgetBytes = TextureEviction.gpuBytes(bigOpaque)
            pool.putTexture(lruIdA, bigOpaque)
            pool.putTexture(lruIdB, bigOpaque)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(lruIdA, colorSpace = TextureColorSpace.SRGB))
            assertEquals(false, coordinator.peekHasAlpha(lruIdA))
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(lruIdB, colorSpace = TextureColorSpace.SRGB))
            assertNull("LRU-evicted texture must clear peekHasAlpha", coordinator.peekHasAlpha(lruIdA))
            assertEquals(false, coordinator.peekHasAlpha(lruIdB))

            coordinator.destroy()
            assertNull("destroy() must clear peekHasAlpha", coordinator.peekHasAlpha(lruIdB))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun peekHasAlphaIsThreadSafeUnderConcurrentUploadsAndEvictions() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val backend = FakeBackend()
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                initialBudgetBytes = 16L * 1024L,
                maxUploadTimeBudgetNs = 0L,
            )
            val ids = List(32) { i -> UUID(0xB200L, i.toLong() + 1L) }
            for ((idx, id) in ids.withIndex()) {
                val _ = pool.putTexture(id, sampleTexture(16, hasAlpha = (idx % 2 == 1)))
            }

            val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val start = CountDownLatch(1)
            val done = CountDownLatch(4)

            val writer = Thread {
                try {
                    assertTrue(
                        "Timed out waiting for start latch",
                        start.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                    )
                    for (iter in 0 until 250) {
                        val id = ids[iter % ids.size]
                        coordinator.beginFrameBudget()
                        val _ = coordinator.get(id)
                        if (iter % 11 == 0) {
                            val _ = coordinator.evictTexture(ids[(iter + 3) % ids.size])
                        }
                        if (iter % 40 == 39) {
                            coordinator.flushCachedTextures()
                        }
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
            val readers = List(3) { r ->
                Thread {
                    try {
                        assertTrue(
                            "Timed out waiting for start latch",
                            start.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        for (iter in 0 until 1000) {
                            val idx = (iter + r * 7) % ids.size
                            val expectedAlpha = idx % 2 == 1
                            val observed = coordinator.peekHasAlpha(ids[idx])
                            if (observed != null) {
                                assertEquals(expectedAlpha, observed)
                            }
                            assertNull(coordinator.peekHasAlpha(FaceAppearance.NULL_ID))
                            assertNull(coordinator.peekHasAlpha(AvatarTextureSlots.BOM_HEAD))
                        }
                    } catch (t: Throwable) {
                        val _ = failure.compareAndSet(null, t)
                    } finally {
                        done.countDown()
                    }
                }
            }

            writer.start()
            readers.forEach { it.start() }
            start.countDown()
            assertTrue(
                "Timed out waiting for concurrent workers to finish",
                done.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
            )
            assertNull("Concurrent peekHasAlpha must not throw", failure.get())
            coordinator.destroy()
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun peekHasAlphaIsThreadSafeUnderConcurrentReadsAndWrites() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val backend = object : FakeBackend() {
                override fun upload(
                    id: UUID,
                    data: TextureData,
                    entry: SharedTextureEntry?,
                ): FakeHandle = super.upload(id, data, entry).copy(hasAlpha = data.hasAlpha)
            }
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = TextureFetcher(dummyHttp(), scope, { null }),
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
            )
            val ids = List(32) { i -> UUID(0xBB01L, i.toLong()) }
            val opaqueData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 0xFF.toByte() }),
                isPreviewMip = false,
                targetMaxDimension = 512,
            )
            val alphaData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
                isPreviewMip = false,
                targetMaxDimension = 512,
            )

            val running = AtomicBoolean(true)
            val failure = CopyOnWriteArrayList<Throwable>()
            val started = CountDownLatch(2)
            val readers = List(2) {
                Thread {
                    started.countDown()
                    try {
                        while (running.get()) {
                            for (id in ids) {
                                val _ = coordinator.peekHasAlpha(id)
                            }
                        }
                    } catch (t: Throwable) {
                        failure += t
                    }
                }.apply { start() }
            }
            assertTrue(
                "Timed out waiting for reader threads to start",
                started.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
            )
            try {
                repeat(40) { round ->
                    coordinator.beginFrameBudget()
                    for ((idx, id) in ids.withIndex()) {
                        pool.putTexture(id, if ((idx + round) % 2 == 0) opaqueData else alphaData)
                        val _ = coordinator.get(id, colorSpace = TextureColorSpace.SRGB)
                    }
                    if (round % 3 == 0) {
                        coordinator.flushCachedTextures()
                    } else {
                        for (id in ids) {
                            val _ = coordinator.evictTexture(id)
                        }
                    }
                }
            } finally {
                running.set(false)
                readers.forEach { it.join(2_000L) }
                coordinator.destroy()
            }
            assertTrue("Concurrent peekHasAlpha threw: $failure", failure.isEmpty())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `over-budget uploads and media frame updates within one frame invoke active texture collector only once and reuse scratch set`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowMs = 10_000L
            val activeIds = LinkedHashSet<UUID>()
            var scratchCollectorCalls = 0
            val observedScratchSets = ArrayList<MutableSet<UUID>>()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 16,
                    clockMs = { nowMs },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        scratchCollectorCalls++
                        observedScratchSets += out
                        for (id in activeIds) {
                            out += id
                        }
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            // Start with generous budget so setup uploads stay under budget, then drop to 4 textures.
            coordinator.budgetBytes = oneTexBytes * 20L

            val activeAssetIds = List(4) { UUID.randomUUID() }
            val staleAssetIds = List(8) { UUID.randomUUID() }
            val incomingAssetIds = List(8) { UUID.randomUUID() }
            val mediaId = UUID.randomUUID()
            for (id in activeAssetIds + staleAssetIds + incomingAssetIds) {
                val _ = pool.putTexture(id, texData)
            }

            // Populate initial resident textures across frames so staleAssetIds age out of usedThisFrame/usedLastFrame.
            coordinator.beginFrameBudget()
            for (id in activeAssetIds) {
                assertNotNull(coordinator.get(id))
            }
            activeIds += activeAssetIds
            activeIds += mediaId
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))

            // Preload 8 evictable textures, then age them out.
            coordinator.beginFrameBudget()
            for (id in staleAssetIds) {
                assertNotNull(coordinator.get(id))
            }
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            assertEquals("Under-budget setup must not invoke collector", 0, scratchCollectorCalls)

            // Drop budget back so 8 uploads + 2 in-place media updates in one frame are all over budget.
            coordinator.budgetBytes = oneTexBytes * 4L
            coordinator.beginFrameBudget()
            for (id in incomingAssetIds) {
                assertNotNull(coordinator.get(id))
            }
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))

            assertEquals(
                "8 over-budget uploads and 2 in-place media updates in one frame must invoke collector once",
                1,
                scratchCollectorCalls,
            )

            // Foreground trimMemory must invalidate the cached active set and collect fresh active IDs.
            coordinator.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = true)
            assertEquals(
                "trimMemory must invalidate and re-collect fresh active texture IDs",
                2,
                scratchCollectorCalls,
            )
            for (id in activeAssetIds) {
                assertNotNull("Active asset $id must survive over-budget frame", coordinator.peekResident(id))
            }
            assertNotNull("Active media must survive over-budget frame", coordinator.peekResident(mediaId))

            // Next frame must invalidate the cache and reuse the exact same scratch MutableSet instance.
            nowMs += 16L
            coordinator.beginFrameBudget()
            coordinator.enforceBudget()
            assertEquals(3, scratchCollectorCalls)
            assertEquals(3, observedScratchSets.size)
            assertSame(
                "Coordinator must reuse a single scratch MutableSet across frames with zero new set allocations",
                observedScratchSets[0],
                observedScratchSets[1],
            )
            assertSame(
                "Coordinator must reuse a single scratch MutableSet across trimMemory and subsequent frames",
                observedScratchSets[0],
                observedScratchSets[2],
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `per-frame active texture cache invalidates on beginFrameBudget evictInactiveOnRegionChange teardown and collector reassignment`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = LinkedHashSet<UUID>()
            var calls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 16,
                    clockMs = { 5_000L },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        calls++
                        out.addAll(activeIds)
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            for (id in listOf(id1, id2, id3)) {
                val _ = pool.putTexture(id, texData)
            }

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            assertNotNull(coordinator.get(id2))
            assertNotNull(coordinator.get(id3))
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()

            // Protect all 3 so enforceBudget stays over budget after each call.
            activeIds += listOf(id1, id2, id3)
            coordinator.budgetBytes = oneTexBytes

            // 1. Multiple evictFor calls in same frame reuse cached active set.
            coordinator.beginFrameBudget()
            coordinator.evictFor(oneTexBytes)
            coordinator.evictFor(oneTexBytes)
            assertEquals("Same-frame evictFor calls must reuse cached active set", 1, calls)

            // 2. beginFrameBudget invalidates the cache.
            coordinator.beginFrameBudget()
            coordinator.evictFor(oneTexBytes)
            assertEquals("beginFrameBudget must invalidate cached active set", 2, calls)

            // 3. evictInactiveOnRegionChange invalidates before and after collecting.
            coordinator.evictInactiveOnRegionChange()
            assertEquals("evictInactiveOnRegionChange must collect fresh active set", 3, calls)
            coordinator.evictFor(oneTexBytes)
            assertEquals("evictFor after evictInactiveOnRegionChange must collect fresh active set", 4, calls)

            // 4. Reassigning collectActiveTextureIdsInto invalidates the cache.
            coordinator.collectActiveTextureIdsInto = { out ->
                calls++
                out.addAll(activeIds)
            }
            coordinator.evictFor(oneTexBytes)
            assertEquals("Reassigning collectActiveTextureIdsInto must invalidate cache", 5, calls)

            // 5. Reassigning collectActiveTextureIds clears scratch collector and invalidates the cache.
            var legacyCalls = 0
            coordinator.collectActiveTextureIds = {
                legacyCalls++
                activeIds
            }
            assertNull("Reassigning collectActiveTextureIds must clear collectActiveTextureIdsInto", coordinator.collectActiveTextureIdsInto)
            coordinator.evictFor(oneTexBytes)
            assertEquals(1, legacyCalls)
            assertEquals(5, calls)

            // 6. teardown / destroy clears both collectors and cached scratch state.
            coordinator.destroy()
            assertNull(coordinator.collectActiveTextureIds)
            assertNull(coordinator.collectActiveTextureIdsInto)
            assertFalse(coordinator.cachedFrameActiveTextureIdsValid)
            assertTrue(coordinator.activeTextureIdsScratch.isEmpty())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `in-place media updates skip redundant LRU scans once frame eviction is exhausted until texture is freed or next frame begins`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = LinkedHashSet<UUID>()
            var collectorCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { 20_000L },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        collectorCalls++
                        out.addAll(activeIds)
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val activeAsset = UUID.randomUUID()
            val removableAsset = UUID.randomUUID()
            val mediaId = UUID.randomUUID()
            val _ = pool.putTexture(activeAsset, texData)
            val _ = pool.putTexture(removableAsset, texData)

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(activeAsset))
            assertNotNull(coordinator.get(removableAsset))
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            activeIds += listOf(activeAsset, removableAsset, mediaId)

            // Age out and drop budget below resident bytes while all entries are protected.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.budgetBytes = oneTexBytes

            // First in-place media update scans LRU, finds nothing evictable, and marks frame exhaustion.
            coordinator.beginFrameBudget()
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertEquals(1, collectorCalls)
            assertEquals("First exhausted eviction must run LRU scan once", 1, coordinator.evictionLruScanCountForTest)
            assertTrue(coordinator.frameEvictionExhausted)

            // Second in-place media update in the same frame must short-circuit before touching lru.evictFor.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertEquals(1, collectorCalls)
            assertEquals(
                "Subsequent in-place media update after exhaustion must skip LRU scan",
                1,
                coordinator.evictionLruScanCountForTest,
            )

            // Freeing a texture mid-frame clears exhaustion so the next in-place update scans again (still reusing cached active IDs).
            assertTrue(coordinator.evictTexture(removableAsset))
            assertFalse(coordinator.frameEvictionExhausted)
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertEquals("Active IDs remain cached for the frame even after exhaustion resets", 1, collectorCalls)
            assertEquals("In-place update after texture free must rescan LRU", 2, coordinator.evictionLruScanCountForTest)

            // Next frame resets exhaustion and re-collects active IDs.
            coordinator.beginFrameBudget()
            assertFalse(coordinator.frameEvictionExhausted)
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertEquals(2, collectorCalls)
            assertEquals(3, coordinator.evictionLruScanCountForTest)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `trimMemory invalidates stale active texture cache so newly unbound neighbor textures are reclaimed`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = LinkedHashSet<UUID>()
            var collectorCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { 30_000L },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        collectorCalls++
                        out.addAll(activeIds)
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val mainAsset = UUID.randomUUID()
            val neighborAsset = UUID.randomUUID()
            val mainMedia = UUID.randomUUID()
            val neighborMedia = UUID.randomUUID()
            val _ = pool.putTexture(mainAsset, texData)
            val _ = pool.putTexture(neighborAsset, texData)

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(mainAsset))
            assertNotNull(coordinator.get(neighborAsset))
            assertTrue(coordinator.updateMediaFrame(mainMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(coordinator.updateMediaFrame(neighborMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            activeIds += listOf(mainAsset, neighborAsset, mainMedia, neighborMedia)

            // Age textures out of usedThisFrame/usedLastFrame.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()

            // Populate the per-frame active-ID cache earlier in the same frame (e.g. device-tier budget pass).
            coordinator.budgetBytes = oneTexBytes
            coordinator.beginFrameBudget()
            coordinator.evictFor(0L)
            assertEquals(1, collectorCalls)
            assertTrue(coordinator.cachedFrameActiveTextureIdsValid)

            // Simulate neighbor eviction destroying neighbor objects/terrains right before trimMemory.
            val _ = activeIds.remove(neighborAsset)
            val _ = activeIds.remove(neighborMedia)

            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals("trimMemory must collect fresh active IDs after neighbor eviction", 2, collectorCalls)
            assertFalse("trimMemory must invalidate active-ID cache in finally", coordinator.cachedFrameActiveTextureIdsValid)
            assertNotNull("Main-region active asset must survive foreground AGGRESSIVE trim", coordinator.peekResident(mainAsset))
            assertNotNull("Main-region active media must survive foreground AGGRESSIVE trim", coordinator.peekResident(mainMedia))
            assertNull("Newly unbound neighbor asset must be reclaimed by trimMemory", coordinator.peekResident(neighborAsset))
            assertNull("Newly unbound neighbor media must be reclaimed by trimMemory", coordinator.peekResident(neighborMedia))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `applyBudgetBytes and enforceBudget reset frameEvictionExhausted and enforce lower budgets`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = LinkedHashSet<UUID>()
            var collectorCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { 40_000L },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        collectorCalls++
                        out.addAll(activeIds)
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            for (id in listOf(id1, id2, id3)) {
                val _ = pool.putTexture(id, texData)
            }

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            assertNotNull(coordinator.get(id2))
            assertNotNull(coordinator.get(id3))
            activeIds += listOf(id1, id2, id3)

            // Age out of usedThisFrame/usedLastFrame.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()

            // Exhaust eviction within the frame while all 3 textures are protected.
            coordinator.budgetBytes = oneTexBytes * 2L
            coordinator.beginFrameBudget()
            coordinator.evictFor(0L)
            assertTrue(coordinator.frameEvictionExhausted)
            assertEquals(1, collectorCalls)

            // Unbind id3 and drop budget via applyBudgetBytes in the same frame -> must not short-circuit.
            val _ = activeIds.remove(id3)
            coordinator.applyBudgetBytes(oneTexBytes * 2L)
            assertEquals(2, collectorCalls)
            assertNull("applyBudgetBytes must evict newly unbound texture even after exhaustion", coordinator.peekResident(id3))
            assertNotNull(coordinator.peekResident(id1))
            assertNotNull(coordinator.peekResident(id2))
            assertFalse(coordinator.frameEvictionExhausted)

            // Exhaust eviction again with id1 and id2 protected under a 1-texture budget.
            coordinator.budgetBytes = oneTexBytes
            coordinator.evictFor(0L)
            assertTrue(coordinator.frameEvictionExhausted)

            // Unbind id2 and call enforceBudget() in the same frame -> must clear exhaustion and evict id2.
            val _ = activeIds.remove(id2)
            coordinator.enforceBudget()
            assertNull("enforceBudget must evict newly unbound texture even after exhaustion", coordinator.peekResident(id2))
            assertNotNull(coordinator.peekResident(id1))
            assertFalse(coordinator.frameEvictionExhausted)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `collector-less frameEvictionExhausted expires after cache max age and on backward clock jumps`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowMs = 50_000L
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                    clockNs = { 1_000_000L },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val _ = pool.putTexture(id1, texData)
            val _ = pool.putTexture(id2, texData)

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            assertNotNull(coordinator.get(id2))

            // Drop budget while both textures are protected by usedThisFrame -> exhausts without a collector.
            coordinator.budgetBytes = oneTexBytes
            coordinator.evictFor(0L)
            assertTrue(coordinator.frameEvictionExhausted)
            assertFalse(coordinator.cachedFrameActiveTextureIdsValid)
            assertEquals(1, coordinator.evictionLruScanCountForTest)

            // Within 500 ms, evictFor(0L) short-circuits without rescanning LRU.
            nowMs += SharedTextureCacheCoordinator.ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS - 1L
            coordinator.evictFor(0L)
            assertEquals(
                "Collector-less exhaustion must short-circuit within ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS",
                1,
                coordinator.evictionLruScanCountForTest,
            )

            // At 500 ms, collector-less exhaustion expires and rescans LRU.
            nowMs += 1L
            coordinator.evictFor(0L)
            assertEquals(
                "Collector-less exhaustion must expire after ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS",
                2,
                coordinator.evictionLruScanCountForTest,
            )

            // Backward clock jump >= 500 ms must also expire collector-less exhaustion safely.
            nowMs -= SharedTextureCacheCoordinator.ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS
            coordinator.evictFor(0L)
            assertEquals(
                "Backward clock jump must expire collector-less exhaustion",
                3,
                coordinator.evictionLruScanCountForTest,
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `same-frame media texture is protected from mid-frame eviction and invalidates active cache on insert`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = LinkedHashSet<UUID>()
            var collectorCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { 60_000L },
                    clockNs = { 1_000_000L },
                    collectActiveTextureIdsInto = { out ->
                        collectorCalls++
                        out.addAll(activeIds)
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val activeAsset = UUID.randomUUID()
            val incomingAsset = UUID.randomUUID()
            val oldMedia = UUID.randomUUID()
            val sameFrameMedia = UUID.randomUUID()
            val _ = pool.putTexture(activeAsset, texData)
            val _ = pool.putTexture(incomingAsset, texData)

            coordinator.budgetBytes = oneTexBytes * 10L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(activeAsset))
            assertTrue(coordinator.updateMediaFrame(oldMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            activeIds += activeAsset

            // Age out oldMedia so it is eligible for eviction, then populate active-ID cache in a new frame.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.budgetBytes = oneTexBytes
            coordinator.beginFrameBudget()
            coordinator.evictFor(0L)
            assertNull("Aged-out unbound oldMedia must be evicted when over budget", coordinator.peekResident(oldMedia))

            // Keep budget tight (2 textures) and re-populate active-ID cache before inserting new same-frame media.
            coordinator.budgetBytes = oneTexBytes * 2L
            coordinator.evictFor(oneTexBytes * 2L)
            assertTrue(coordinator.cachedFrameActiveTextureIdsValid)
            val callsBeforeInsert = collectorCalls

            // Insert brand-new media texture without adding it to activeIds yet.
            assertTrue(coordinator.updateMediaFrame(sameFrameMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            assertFalse(
                "Inserting a new media texture must invalidate cachedFrameActiveTextureIds",
                coordinator.cachedFrameActiveTextureIdsValid,
            )

            // Later same-frame asset upload exceeds budget (activeAsset + sameFrameMedia + incomingAsset > 2 textures).
            // sameFrameMedia must survive mid-frame eviction because it was used this frame.
            assertNotNull(coordinator.get(incomingAsset))
            assertTrue("Eviction after new media insert must re-collect active IDs", collectorCalls > callsBeforeInsert)
            assertNotNull(
                "Newly uploaded same-frame media texture must be protected from mid-frame eviction",
                coordinator.peekResident(sameFrameMedia),
            )
            assertNotNull(coordinator.peekResident(activeAsset))
            assertNotNull(coordinator.peekResident(incomingAsset))

            // On the next frame, sameFrameMedia is no longer usedThisFrame and can be evicted if still unbound.
            coordinator.beginFrameBudget()
            coordinator.enforceBudget()
            assertNull(
                "Unbound media texture must become evictable on subsequent frames once no longer usedThisFrame",
                coordinator.peekResident(sameFrameMedia),
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
