package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class SharedTextureCacheInvalidationAndMediaProtectionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int = maxOf(width, height),
        val hasAlpha: Boolean? = null,
    )

    private class FakeBackend(
        private val supportedFormats: Set<TexturePixelFormat> = setOf(TexturePixelFormat.RGBA8),
    ) : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension

        override fun hasAlpha(texture: FakeHandle): Boolean? = texture.hasAlpha

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format in supportedFormats

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeHandle = FakeHandle(nextId.getAndIncrement(), data.isPreviewMip, data.width, data.height, data.targetMaxDimension)

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeHandle = FakeHandle(nextId.getAndIncrement(), isPreview = false, width = width, height = height)

        override fun uploadMediaSubRect(
            texture: FakeHandle,
            frame: MediaFrame,
        ) = Unit

        override fun destroyPromotedPreview(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) = Unit

        override fun destroyReplacedMedia(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) = Unit

        override fun destroyPrunedMedia(
            id: UUID,
            oldTexture: FakeHandle,
        ) = Unit

        override fun destroyEvictedTexture(
            id: UUID,
            oldTexture: FakeHandle,
        ) = Unit

        override fun destroyOnTeardown(texture: FakeHandle) = Unit
    }

    private fun dummyHttp(): Http = object : Http {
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

    private fun sampleTexture(
        size: Int,
        isPreviewMip: Boolean = false,
        targetMaxDimension: Int = size,
        pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
        hasAlpha: Boolean = false,
    ): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = hasAlpha,
        levels = listOf(ByteArray(pixelFormat.mipLevelBytes(size, size).toInt()) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = isPreviewMip,
        targetMaxDimension = targetMaxDimension,
        pixelFormat = pixelFormat,
    )

    private fun mediaFrame(
        width: Int,
        height: Int,
    ): MediaFrame = MediaFrame(
        textureWidth = width,
        textureHeight = height,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = width,
        dirtyHeight = height,
        rgba = ByteArray(width * height * 4) { 0x40 },
    )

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
