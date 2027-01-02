package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import kotlinx.coroutines.CompletableDeferred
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
import java.util.concurrent.CopyOnWriteArrayList

class SharedTextureCacheCoordinatorPart2Test : SharedTextureCacheCoordinatorTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `queuedHints prunes completed and evicted prefetch entries without unbounded growth`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    maxPreloadUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val previewData = sampleTexture(16, isPreviewMip = true)
            val fullData = sampleTexture(16, isPreviewMip = false)
            val oneTexBytes = TextureEviction.gpuBytes(previewData)
            coordinator.budgetBytes = oneTexBytes * 2L

            val idFullPrefetch = UUID.randomUUID()
            val idEvictedPreview = UUID.randomUUID()
            val idEvictor1 = UUID.randomUUID()
            val idEvictor2 = UUID.randomUUID()
            val _ = pool.putTexture(idFullPrefetch, fullData)
            val _ = pool.putTexture(idEvictedPreview, previewData)
            val _ = pool.putTexture(idEvictor1, fullData)
            val _ = pool.putTexture(idEvictor2, fullData)

            // 1. Full-resolution prefetch via warmPreviewMip(id, hint) prunes queuedHints immediately.
            coordinator.beginFrameBudget()
            assertTrue(coordinator.warmPreviewMip(idFullPrefetch, PredictiveTextureUsageHint.SRGB_COLOR))
            assertFalse("Full-res warmPreviewMip must prune queuedHints", coordinator.hasQueuedHints(idFullPrefetch))

            // 2. Preview-mip prefetch retains hint until evicted, then removes it so queuedHints stays bounded.
            assertTrue(coordinator.warmPreviewMip(idEvictedPreview, PredictiveTextureUsageHint.LINEAR_DATA))
            assertTrue("Preview mip retains hint while awaiting promotion", coordinator.hasQueuedHints(idEvictedPreview))

            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idEvictor1, colorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.get(idEvictor2, colorSpace = TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(idEvictedPreview, TextureColorSpace.LINEAR))
            assertFalse("Evicted preview mip must prune queuedHints", coordinator.hasQueuedHints(idEvictedPreview))
            assertEquals(0, coordinator.queuedHintCount)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `collectActiveTextureIds is skipped under budget and invoked once per over-budget eviction or protected trim`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeSceneTextures = LinkedHashSet<UUID>()
            var collectorInvocations = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    collectActiveTextureIds = {
                        collectorInvocations++
                        activeSceneTextures
                    },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 4L

            val primId = UUID.randomUUID()
            val attachmentId = UUID.randomUUID()
            val hudId = UUID.randomUUID()
            val terrainId = UUID.randomUUID()
            val offscreenId = UUID.randomUUID()
            val incomingId = UUID.randomUUID()
            for (id in listOf(primId, attachmentId, hudId, terrainId, offscreenId, incomingId)) {
                pool.putTexture(id, texData)
            }

            // Under-budget uploads must NOT invoke collectActiveTextureIds.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(primId, colorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.get(attachmentId, colorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.get(hudId, colorSpace = TextureColorSpace.LINEAR))
            assertNotNull(coordinator.get(terrainId, colorSpace = TextureColorSpace.LINEAR))
            assertEquals("Steady-state under-budget uploads must not invoke collector", 0, collectorInvocations)

            // Under-budget trimMemory (MODERATE = 3 tex, currently 4 tex -> over target; let's test <= target first).
            coordinator.budgetBytes = oneTexBytes * 8L
            coordinator.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = true) // target 6 >= 4
            assertEquals("Trim when already within target must not invoke collector", 0, collectorInvocations)

            // Mark prim, attachment, HUD, and terrain textures as actively bound in scene.
            activeSceneTextures += listOf(primId, attachmentId, hudId, terrainId)

            // Upload an offscreen texture, then advance two frames so none are in usedThisFrame/usedLastFrame.
            coordinator.budgetBytes = oneTexBytes * 5L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(offscreenId))
            assertEquals(0, collectorInvocations)
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()

            // Over-budget upload: collector invoked once; offscreenId is evicted while bound scene textures survive.
            assertNotNull(coordinator.get(incomingId))
            assertEquals(1, collectorInvocations)
            assertNull(coordinator.peekResident(offscreenId))
            assertNotNull(coordinator.peekResident(primId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(attachmentId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(hudId, TextureColorSpace.LINEAR))
            assertNotNull(coordinator.peekResident(terrainId, TextureColorSpace.LINEAR))
            assertEquals(1, backend.destroyEvents.size)
            assertEquals(offscreenId, backend.destroyEvents.single().id)

            // Foreground AGGRESSIVE trim: collector invoked once; incomingId (after aging out) is evicted,
            // while all 4 bound scene textures survive with zero destroyEvictedTexture callbacks on them.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals(2, collectorInvocations)
            assertNull(coordinator.peekResident(incomingId))
            assertNotNull(coordinator.peekResident(primId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(attachmentId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(hudId, TextureColorSpace.LINEAR))
            assertNotNull(coordinator.peekResident(terrainId, TextureColorSpace.LINEAR))
            assertEquals(oneTexBytes * 4L, coordinator.textureBytesUsed)

            // Stopped/background AGGRESSIVE trim (protectActiveFrame = false):
            // bypasses collector and evicts all textures to 0 bytes.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertEquals("Background aggressive trim must not invoke collector", 2, collectorInvocations)
            assertEquals(0L, coordinator.textureBytesUsed)
            assertNull(coordinator.peekResident(primId, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(attachmentId, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(hudId, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekResident(terrainId, TextureColorSpace.LINEAR))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `touch on unbind orders eviction by least-recently-unbound`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 2L

            val firstLoadedLastUnbound = UUID.randomUUID()
            val secondLoadedFirstUnbound = UUID.randomUUID()
            val incoming = UUID.randomUUID()
            pool.putTexture(firstLoadedLastUnbound, texData)
            pool.putTexture(secondLoadedFirstUnbound, texData)
            pool.putTexture(incoming, texData)

            // Frame 1: load A (SRGB). Frame 2: load B (LINEAR).
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(firstLoadedLastUnbound, colorSpace = TextureColorSpace.SRGB))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(secondLoadedFirstUnbound, colorSpace = TextureColorSpace.LINEAR))

            // Frame 5: B leaves the scene first -> touch(B).
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.touch(secondLoadedFirstUnbound)

            // Frame 6: A leaves the scene later -> touch(A) moves A behind B at the LRU tail.
            coordinator.beginFrameBudget()
            coordinator.touch(firstLoadedLastUnbound)

            // Advance past the 2-frame protection window and upload incoming -> B must evict before A.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(incoming))

            assertNull(coordinator.peekResident(secondLoadedFirstUnbound, TextureColorSpace.LINEAR))
            assertNotNull(coordinator.peekResident(firstLoadedLastUnbound, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(incoming))
            assertEquals(listOf(secondLoadedFirstUnbound), backend.destroyEvents.map { it.id })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `frame start drainPriorityQueue and foreground trim protect previous frame textures without collector`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            // No collectActiveTextureIds (mirrors GlesTextureCache / GlesWorldRenderer).
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 2L

            val oldId = UUID.randomUUID()
            val lastFrameId = UUID.randomUUID()
            val queuedId = UUID.randomUUID()
            pool.putTexture(oldId, texData)
            pool.putTexture(lastFrameId, texData)
            pool.putTexture(queuedId, texData)

            // Frame 1: upload oldId.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(oldId))
            // Frame 2: upload lastFrameId.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(lastFrameId))

            // Frame 3 start: beginFrameBudget() moves lastFrameId into usedLastFrame before drain/trim.
            pool.enqueueReadyForGpuIfPooled(queuedId, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, highPriority = false)
            coordinator.beginFrameBudget()
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertNull("Old texture outside 2-frame window should be trimmed", coordinator.peekResident(oldId))
            assertNotNull("Previous frame texture must survive frame-start trim", coordinator.peekResident(lastFrameId))

            // Drain priority queue at frame start: lastFrameId remains protected even if budget is tight.
            coordinator.budgetBytes = oneTexBytes
            assertEquals(setOf(queuedId), coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8))
            assertNotNull("Previous frame texture must survive frame-start priority drain", coordinator.peekResident(lastFrameId))
            assertNotNull("Incoming texture is still admitted when all residents are protected", coordinator.peekResident(queuedId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `warmReadyPrefetches with SRGB default uploads unhinted preview mip as SRGB and hits on viewport get without re-upload`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Triple<UUID, TextureColorSpace, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += Triple(id, colorSpace, allowCompactRgb565)
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val id = UUID.randomUUID()
            pool.putTexture(id, sampleTexture(32, isPreviewMip = true, targetMaxDimension = 32))
            val _ = pool.enqueueReadyForGpuIfPooled(
                id = id,
                priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                distanceSq = 100f,
                highPriority = false,
            )

            coordinator.beginFrameBudget()
            val warmed = coordinator.warmReadyPrefetches(maxItems = 2, defaultColorSpace = TextureColorSpace.SRGB)
            assertEquals(1, warmed)
            val preloadedHandle = coordinator.peekResident(id, TextureColorSpace.SRGB)
            assertNotNull("Unhinted TIER_PREVIEW_MIP should upload under SRGB default", preloadedHandle)
            assertNull("LINEAR slot must remain empty when defaultColorSpace is SRGB", coordinator.peekResident(id, TextureColorSpace.LINEAR))
            assertEquals(listOf(Triple(id, TextureColorSpace.SRGB, true)), uploads)

            // Object enters viewport and requests SRGB: must hit the resident preview mip with zero second upload.
            val viewportHandle = coordinator.get(id, targetMaxDimension = 32, colorSpace = TextureColorSpace.SRGB)
            assertSame(preloadedHandle, viewportHandle)
            assertEquals("Viewport get(SRGB) must not trigger a second GPU upload", 1, uploads.size)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `linear data prefetch hint uploads as LINEAR with allowCompactRgb565 false even when defaultColorSpace is SRGB`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Triple<UUID, TextureColorSpace, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += Triple(id, colorSpace, allowCompactRgb565)
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val normalId = UUID.randomUUID()
            pool.putTexture(normalId, sampleTexture(32, isPreviewMip = true, targetMaxDimension = 32))
            val _ = pool.enqueueReadyForGpuIfPooled(
                id = normalId,
                priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                distanceSq = 64f,
                highPriority = false,
            )

            // Record linear data hint and verify a subsequent permissive hint never relaxes allowCompactRgb565 = false.
            coordinator.recordHint(normalId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            coordinator.recordHint(normalId, TextureColorSpace.LINEAR, allowCompactRgb565 = true)

            coordinator.beginFrameBudget()
            val warmed = coordinator.warmReadyPrefetches(maxItems = 2, defaultColorSpace = TextureColorSpace.SRGB)
            assertEquals(1, warmed)
            assertNotNull(coordinator.peekResident(normalId, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekResident(normalId, TextureColorSpace.SRGB))
            assertEquals(listOf(Triple(normalId, TextureColorSpace.LINEAR, false)), uploads)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `warmReadyPrefetches marks preloads evictable same frame and prunes hints on eviction or full promotion`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val previewData = sampleTexture(16, isPreviewMip = true, targetMaxDimension = 16)
            val fullData = sampleTexture(16, isPreviewMip = false, targetMaxDimension = 16)
            val oneTexBytes = TextureEviction.gpuBytes(fullData)
            coordinator.budgetBytes = oneTexBytes

            // Case 1: Same-frame eviction under memory pressure prunes the preload hint.
            val evictedPreloadId = UUID.randomUUID()
            val foregroundId = UUID.randomUUID()
            pool.putTexture(evictedPreloadId, previewData)
            pool.putTexture(foregroundId, fullData)
            val _ = pool.enqueueReadyForGpuIfPooled(
                id = evictedPreloadId,
                priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                distanceSq = 100f,
                highPriority = false,
            )

            coordinator.beginFrameBudget()
            coordinator.recordHint(evictedPreloadId, TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertTrue(coordinator.hasQueuedHints(evictedPreloadId))
            assertEquals(1, coordinator.warmReadyPrefetches(maxItems = 2, defaultColorSpace = TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(evictedPreloadId, TextureColorSpace.SRGB))
            assertTrue("Hint should remain while preview mip awaits promotion", coordinator.hasQueuedHints(evictedPreloadId))

            // Foreground upload in the SAME frame must evict the speculative preload (markUsedThisFrame = false) and prune its hint.
            assertNotNull(coordinator.get(foregroundId, colorSpace = TextureColorSpace.SRGB))
            assertNull(
                "Speculative warmReadyPrefetches entry must be evictable in the same frame",
                coordinator.peekResident(evictedPreloadId, TextureColorSpace.SRGB),
            )
            assertFalse("Evicting the last resident variant must prune preload hint", coordinator.hasQueuedHints(evictedPreloadId))

            // Case 2: Full-resolution promotion via get() prunes the preload hint.
            coordinator.budgetBytes = oneTexBytes * 4L
            val promotedPreloadId = UUID.randomUUID()
            pool.putTexture(promotedPreloadId, previewData)
            val _ = pool.enqueueReadyForGpuIfPooled(
                id = promotedPreloadId,
                priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                distanceSq = 100f,
                highPriority = false,
            )

            coordinator.beginFrameBudget()
            coordinator.recordHint(promotedPreloadId, TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertEquals(1, coordinator.warmReadyPrefetches(maxItems = 2, defaultColorSpace = TextureColorSpace.SRGB))
            assertTrue(coordinator.hasQueuedHints(promotedPreloadId))

            // Full-res arrives and promotes via get(SRGB) -> hint must be pruned.
            pool.putTexture(promotedPreloadId, fullData)
            val promoted = coordinator.get(promotedPreloadId, highPriority = true, colorSpace = TextureColorSpace.SRGB)
            assertNotNull(promoted)
            assertFalse(promoted!!.isPreview)
            assertTrue(coordinator.isResidentFull(promotedPreloadId, TextureColorSpace.SRGB))
            assertFalse("Full-resolution promotion must prune preload hint", coordinator.hasQueuedHints(promotedPreloadId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `lowered cap evicts stale resident texture and requests compliant decode`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        val httpGate = CompletableDeferred<HttpResponse>()
        try {
            val fetcher = TextureFetcher(gatedHttp(httpGate), scope, { "https://sim.test/GetTexture" }, maxDimension = 512)
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            val id = UUID.randomUUID()
            val highRes = sampleTexture(512, isPreviewMip = false, targetMaxDimension = 512)
            val _ = pool.putTexture(id, highRes)

            coordinator.beginFrameBudget()
            val handle512 = coordinator.get(id)
            assertNotNull(handle512)
            assertEquals(512, handle512!!.targetMaxDimension)
            assertTrue(coordinator.isResidentFull(id))

            // Lower the active resolution cap to 256 and reconcile CPU pool.
            fetcher.updateMaxDimension(256)
            val _ = pool.onMaxTextureDimensionChanged(512, 256)

            coordinator.beginFrameBudget()
            assertNull("Oversized resident texture must be evicted while compliant decode is pending", coordinator.get(id))
            assertNull(coordinator.peekResident(id))
            assertFalse(coordinator.isResidentFull(id))
            assertEquals(0L, coordinator.textureBytesUsed)
            assertTrue("Compliant decode must be requested from fetcher", fetcher.hasAny(id))
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("evicted", backend.destroyEvents.single().kind)
            assertSame(handle512, backend.destroyEvents.single().oldHandle)

            // Once a compliant 256px decode arrives in the pool, get() uploads and returns it.
            val lowRes = sampleTexture(256, isPreviewMip = false, targetMaxDimension = 256)
            val _ = pool.putTexture(id, lowRes)
            coordinator.beginFrameBudget()
            val handle256 = coordinator.get(id)
            assertNotNull(handle256)
            assertEquals(256, handle256!!.targetMaxDimension)
            assertTrue(coordinator.isResidentFull(id))
            assertEquals(TextureEviction.gpuBytes(lowRes), coordinator.textureBytesUsed)
        } finally {
            httpGate.cancel()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `raised cap keeps rendering resident texture while requesting upgrade and promotes in place`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        val httpGate = CompletableDeferred<HttpResponse>()
        try {
            val fetcher = TextureFetcher(gatedHttp(httpGate), scope, { "https://sim.test/GetTexture" }, maxDimension = 256)
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            val id = UUID.randomUUID()
            val lowRes = sampleTexture(256, isPreviewMip = false, targetMaxDimension = 256)
            val _ = pool.putTexture(id, lowRes)

            coordinator.beginFrameBudget()
            val handle256 = coordinator.get(id)
            assertNotNull(handle256)
            assertEquals(256, handle256!!.targetMaxDimension)
            assertTrue(coordinator.isResidentFull(id))

            // Raise cap to 512: existing texture keeps rendering while higher-res decode is requested.
            fetcher.updateMaxDimension(512)
            val _ = pool.onMaxTextureDimensionChanged(256, 512)

            coordinator.beginFrameBudget()
            val stillRendering = coordinator.get(id)
            assertSame("Existing resident texture must keep rendering until upgrade arrives", handle256, stillRendering)
            assertTrue("No eviction should occur on cap raise", backend.destroyEvents.isEmpty())
            assertTrue("Higher-resolution decode must be requested from fetcher", fetcher.hasAny(id))

            // When 512px decode is ready in the pool, get() promotes in place via destroyPromotedPreview.
            val highRes = sampleTexture(512, isPreviewMip = false, targetMaxDimension = 512)
            val _ = pool.putTexture(id, highRes)
            coordinator.beginFrameBudget()
            val handle512 = coordinator.get(id)
            assertNotNull(handle512)
            assertEquals(512, handle512!!.targetMaxDimension)
            assertFalse(handle512.isPreview)
            assertTrue(coordinator.isResidentFull(id))
            assertEquals(1, coordinator.upgradedOnGpuCount)
            assertEquals(TextureEviction.gpuBytes(highRes), coordinator.textureBytesUsed)
            assertEquals(1, backend.destroyEvents.size)
            val event = backend.destroyEvents.single()
            assertEquals("promoted", event.kind)
            assertEquals(id, event.id)
            assertSame(handle256, event.oldHandle)
            assertSame(handle512, event.replacement)
        } finally {
            httpGate.cancel()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `no-op cap preserves naturally small resident texture without eviction or re-decode`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { "https://sim.test/GetTexture" }, maxDimension = 512)
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            val id = UUID.randomUUID()
            // Naturally small 64x64 SL texture decoded under a 512px cap carries targetMaxDimension = 512.
            val smallTexture = sampleTexture(64, isPreviewMip = false, targetMaxDimension = 512)
            val _ = pool.putTexture(id, smallTexture)

            coordinator.beginFrameBudget()
            val handle = coordinator.get(id)
            assertNotNull(handle)
            assertEquals(64, handle!!.width)
            assertEquals(512, handle.targetMaxDimension)

            // No-op cap update must keep the resident texture and avoid re-decode loops.
            fetcher.updateMaxDimension(512)
            coordinator.beginFrameBudget()
            assertSame(handle, coordinator.get(id))
            assertTrue(backend.destroyEvents.isEmpty())
            assertFalse("Naturally small texture matching active cap must not re-decode", fetcher.hasAny(id))
            assertEquals(0, coordinator.upgradedOnGpuCount)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `getResidentMedia returns null without HTTP fetch on miss, returns uploaded handle, and refreshes mediaLastUsed`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val trackingHttp =
                object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        requestedUrls.add(url)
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
            var nowMs = 1_000L
            val fetcher = TextureFetcher(trackingHttp, scope, { "https://sim.test/GetTexture" })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                )

            val syntheticMediaId = UUID.randomUUID()
            // Miss before any media frame arrives must return null without touching fetcher or HTTP.
            assertNull(coordinator.getResidentMedia(syntheticMediaId))
            assertFalse("getResidentMedia miss must not enqueue fetcher decode", fetcher.hasAny(syntheticMediaId))
            assertTrue("getResidentMedia miss must not trigger HTTP requests", requestedUrls.isEmpty())

            // Even if a non-media pooled entry existed under the same ID, getResidentMedia must only consult mediaTextures.
            val _ = pool.putTexture(syntheticMediaId, sampleTexture(16))
            assertNull(coordinator.getResidentMedia(syntheticMediaId))
            assertTrue("getResidentMedia must not trigger HTTP requests or upload pooled textures", requestedUrls.isEmpty())
            assertEquals(0L, coordinator.textureBytesUsed)

            // Upload a media frame and verify getResidentMedia returns the handle and refreshes mediaLastUsed.
            assertTrue(coordinator.updateMediaFrame(syntheticMediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            val uploadedHandle = coordinator.peekResident(syntheticMediaId)
            assertNotNull(uploadedHandle)

            // Access via getResidentMedia just before the initial MAX_INACTIVE_MS deadline.
            nowMs = 1_000L + ObjectMediaPlayback.MAX_INACTIVE_MS - 1_000L
            assertSame(uploadedHandle, coordinator.getResidentMedia(syntheticMediaId))

            // Past the original upload timestamp + MAX_INACTIVE_MS, the refreshed last-used timestamp keeps it alive.
            nowMs = 1_000L + ObjectMediaPlayback.MAX_INACTIVE_MS + 5_000L
            coordinator.pruneMediaTextures(nowMs)
            assertSame(uploadedHandle, coordinator.getResidentMedia(syntheticMediaId))

            // Once idle past MAX_INACTIVE_MS from the last getResidentMedia hit, pruning removes it
            // and subsequent getResidentMedia calls return null without issuing any HTTP fetch.
            nowMs += ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
            coordinator.pruneMediaTextures(nowMs)
            assertNull(coordinator.getResidentMedia(syntheticMediaId))
            assertFalse("Post-prune getResidentMedia miss must not enqueue fetcher decode", fetcher.hasAny(syntheticMediaId))
            assertTrue("Post-prune getResidentMedia miss must not trigger HTTP requests", requestedUrls.isEmpty())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `updateMediaFrame evicts LRU asset textures then oldest inactive media textures to stay within budget`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowMs = 1_000L
            val activeIds = HashSet<UUID>()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    clockMs = { nowMs },
                    collectActiveTextureIds = { activeIds.toSet() },
                )

            // 16x16 RGBA8 media texture = 1024 bytes.
            val mediaSize = 16
            val oneMediaBytes = mediaSize.toLong() * mediaSize.toLong() * 4L
            val assetData = sampleTexture(16)
            val oneAssetBytes = TextureEviction.gpuBytes(assetData)

            // Budget holds roughly 2 media textures (or 1 asset + 1 media).
            coordinator.budgetBytes = oneMediaBytes * 2L

            val assetId = UUID.randomUUID()
            val _ = pool.putTexture(assetId, assetData)
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(assetId))
            // Advance 2 frames so assetId is no longer protected by usedThisFrame/usedLastFrame.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            assertEquals(oneAssetBytes, coordinator.textureBytesUsed)

            // Upload media1 (1024 B): asset (1364 B) + media1 (1024 B) = 2388 B > 2048 B -> evicts assetId first.
            val media1 = UUID.randomUUID()
            nowMs = 2_000L
            assertTrue(coordinator.updateMediaFrame(media1, mediaFrame(mediaSize, mediaSize), 0xFF000000.toInt(), clearFirst = true))
            assertNull("Inactive asset texture must be evicted before media textures", coordinator.peekResident(assetId))
            assertNotNull(coordinator.peekResident(media1))
            assertEquals(0L, coordinator.textureBytesUsed)
            assertEquals(oneMediaBytes, coordinator.mediaTextureBytesUsed)
            assertTrue(coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed <= coordinator.budgetBytes)

            // Upload media2 (1024 B): total 2048 B <= 2048 B -> both media1 and media2 fit.
            val media2 = UUID.randomUUID()
            nowMs = 3_000L
            assertTrue(coordinator.updateMediaFrame(media2, mediaFrame(mediaSize, mediaSize), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(oneMediaBytes * 2L, coordinator.mediaTextureBytesUsed)

            // Mark media1 active so media2 (newer but inactive from a prior frame) must be evicted when media3 arrives.
            val _ = activeIds.add(media1)
            val media3 = UUID.randomUUID()
            nowMs = 4_000L
            coordinator.beginFrameBudget()
            assertTrue(coordinator.updateMediaFrame(media3, mediaFrame(mediaSize, mediaSize), 0xFF000000.toInt(), clearFirst = true))
            assertNotNull("Active media texture in collectActiveTextureIds must be preserved", coordinator.peekResident(media1))
            assertNull("Inactive media texture must be evicted to fit incoming media texture", coordinator.peekResident(media2))
            assertNotNull(coordinator.peekResident(media3))
            assertEquals(oneMediaBytes * 2L, coordinator.mediaTextureBytesUsed)
            assertTrue(coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed <= coordinator.budgetBytes)

            // Unmark media1 active; uploading media4 on the next frame must evict oldest inactive media1 (lastUsed = 2000) before media3 (lastUsed = 4000).
            activeIds.clear()
            val media4 = UUID.randomUUID()
            nowMs = 5_000L
            coordinator.beginFrameBudget()
            assertTrue(coordinator.updateMediaFrame(media4, mediaFrame(mediaSize, mediaSize), 0xFF000000.toInt(), clearFirst = true))
            assertNull("Oldest inactive media texture must be evicted first", coordinator.peekResident(media1))
            assertNotNull("Newer media texture must survive when oldest eviction suffices", coordinator.peekResident(media3))
            assertNotNull(coordinator.peekResident(media4))
            assertTrue(coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed <= coordinator.budgetBytes)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `updateMediaFrame enforces shared VRAM budget across world and media textures while protecting active IDs`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val nowMs = 1_000L
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            // 16x16 media texture = 1024 bytes; budget holds 2 media textures (2048 bytes).
            val mediaBytes = 16L * 16L * 4L
            coordinator.budgetBytes = mediaBytes * 2L

            val media1 = UUID.randomUUID()
            val media2 = UUID.randomUUID()
            val media3 = UUID.randomUUID()
            val activeIds = HashSet<UUID>()
            coordinator.collectActiveTextureIds = { activeIds }

            // Frame 1: upload media1 (1024 B)
            coordinator.beginFrameBudget()
            assertTrue(coordinator.updateMediaFrame(media1, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            // Frame 2: upload media2 (1024 B) -> total 2048 B == budget
            coordinator.beginFrameBudget()
            assertTrue(coordinator.updateMediaFrame(media2, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            // Frame 3 & 4: advance so media1 and media2 age out of usedThisFrame/usedLastFrame.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()

            // Protect media1 via collectActiveTextureIds; inserting media3 must evict media2 instead.
            val _ = activeIds.add(media1)
            assertTrue(coordinator.updateMediaFrame(media3, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))

            assertTrue(
                "Combined world + media VRAM must stay within budgetBytes",
                coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed <= coordinator.budgetBytes,
            )
            assertNotNull("Active-frame media1 must stay resident", coordinator.peekResident(media1))
            assertNull("Inactive media2 must be evicted to fit media3", coordinator.peekResident(media2))
            assertNotNull("Newly uploaded media3 must be resident", coordinator.peekResident(media3))
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == media2 })

            // Evicted synthetic media ID looked up via getResidentMedia must never trigger network fetches.
            assertNull(coordinator.getResidentMedia(media2))
            assertFalse(fetcher.hasAny(media2))

            // applyBudgetBytes / enforceBudget must evict non-active media textures down to new budget.
            activeIds.clear()
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.applyBudgetBytes(mediaBytes)
            assertEquals(mediaBytes, coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == media1 })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `srgb-capable media backend caches distinct srgb and linear variants across updates, resize, pruning, and teardown`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            var nowMs = 1_000L
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val createdColorSpaces = ArrayList<TextureColorSpace>()
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = true

                    override fun createMediaTexture(
                        width: Int,
                        height: Int,
                        backgroundColorArgb: Int,
                        colorSpace: TextureColorSpace,
                    ): FakeHandle {
                        createdColorSpaces += colorSpace
                        return super.createMediaTexture(width, height, backgroundColorArgb)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                )

            val mediaId = UUID.randomUUID()
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertEquals(listOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR), createdColorSpaces)

            val srgbHandle = coordinator.get(mediaId, colorSpace = TextureColorSpace.SRGB)
            val linearHandle = coordinator.get(mediaId, colorSpace = TextureColorSpace.LINEAR)
            assertNotNull(srgbHandle)
            assertNotNull(linearHandle)
            assertTrue("SRGB and LINEAR media variants must use distinct handles", srgbHandle !== linearHandle)
            assertSame(srgbHandle, coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR))
            assertSame(srgbHandle, coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertSame(srgbHandle, coordinator.peekAnyResident(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(mediaId, TextureColorSpace.LINEAR))
            assertEquals(2L * 8L * 8L * 4L, coordinator.mediaTextureBytesUsed)
            assertEquals(listOf(srgbHandle, linearHandle), backend.mediaSubRectUploads.map { it.first })

            // Same size without clearFirst reuses both handles and uploads sub-rect to each variant.
            nowMs += 5_000L
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertSame(srgbHandle, coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertEquals(4, backend.mediaSubRectUploads.size)
            assertTrue(backend.destroyEvents.isEmpty())

            // Resizing replaces both variants and fires destroyReplacedMedia per variant.
            nowMs += 5_000L
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF112233.toInt(), clearFirst = false))
            val resizedSrgb = coordinator.peekResident(mediaId, TextureColorSpace.SRGB)
            val resizedLinear = coordinator.peekResident(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(resizedSrgb)
            assertNotNull(resizedLinear)
            assertTrue(resizedSrgb !== srgbHandle)
            assertTrue(resizedLinear !== linearHandle)
            assertTrue(resizedSrgb !== resizedLinear)
            assertEquals(2L * 16L * 16L * 4L, coordinator.mediaTextureBytesUsed)
            assertEquals(2, backend.destroyEvents.size)
            assertEquals("replaced_media", backend.destroyEvents[0].kind)
            assertSame(srgbHandle, backend.destroyEvents[0].oldHandle)
            assertSame(resizedSrgb, backend.destroyEvents[0].replacement)
            assertEquals("replaced_media", backend.destroyEvents[1].kind)
            assertSame(linearHandle, backend.destroyEvents[1].oldHandle)
            assertSame(resizedLinear, backend.destroyEvents[1].replacement)

            // flushCachedTextures preserves active media variants and residency.
            coordinator.flushCachedTextures()
            assertTrue(coordinator.isResidentFull(mediaId))
            assertSame(resizedSrgb, coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertSame(resizedLinear, coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))

            // Idle past MAX_INACTIVE_MS prunes both variants and fires destroyPrunedMedia per variant.
            coordinator.pruneMediaTextures(nowMs + ObjectMediaPlayback.MAX_INACTIVE_MS + 1L)
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekAnyResident(mediaId))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertFalse(coordinator.isResidentFull(mediaId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(mediaId, TextureColorSpace.LINEAR))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(4, backend.destroyEvents.size)
            assertEquals("pruned_media", backend.destroyEvents[2].kind)
            assertSame(resizedSrgb, backend.destroyEvents[2].oldHandle)
            assertEquals("pruned_media", backend.destroyEvents[3].kind)
            assertSame(resizedLinear, backend.destroyEvents[3].oldHandle)

            // Re-add media variants and verify destroy() tears down both via destroyOnTeardown.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(4, 4), 0, clearFirst = false))
            val finalSrgb = coordinator.peekResident(mediaId, TextureColorSpace.SRGB)
            val finalLinear = coordinator.peekResident(mediaId, TextureColorSpace.LINEAR)
            coordinator.destroy()
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            val teardownEvents = backend.destroyEvents.filter { it.kind == "teardown" }
            assertEquals(2, teardownEvents.size)
            assertEquals(setOf(finalSrgb, finalLinear), teardownEvents.map { it.oldHandle }.toSet())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `non-srgb media backend preserves srgb decode intent on srgb lookups while sharing one texture`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val createdColorSpaces = ArrayList<TextureColorSpace>()
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = false

                    override fun createMediaTexture(
                        width: Int,
                        height: Int,
                        backgroundColorArgb: Int,
                        colorSpace: TextureColorSpace,
                    ): FakeHandle {
                        createdColorSpaces += colorSpace
                        return super.createMediaTexture(width, height, backgroundColorArgb).copy(
                            requiresShaderSrgbDecode = colorSpace == TextureColorSpace.SRGB,
                        )
                    }

                    override fun resolveMediaTextureView(
                        texture: FakeHandle,
                        colorSpace: TextureColorSpace,
                    ): FakeHandle = if (colorSpace == TextureColorSpace.LINEAR && texture.requiresShaderSrgbDecode) {
                        texture.copy(requiresShaderSrgbDecode = false)
                    } else {
                        texture
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    forceLinearColorSpace = false,
                )

            val mediaId = UUID.randomUUID()
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertEquals(listOf(TextureColorSpace.SRGB), createdColorSpaces)
            assertEquals(8L * 8L * 4L, coordinator.mediaTextureBytesUsed)

            val residentSrgb = coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB)
            assertNotNull(residentSrgb)
            assertTrue(residentSrgb!!.requiresShaderSrgbDecode)
            assertTrue(coordinator.get(mediaId, colorSpace = TextureColorSpace.SRGB)!!.requiresShaderSrgbDecode)
            assertTrue(coordinator.peekResident(mediaId, TextureColorSpace.SRGB)!!.requiresShaderSrgbDecode)

            val residentLinear = coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(residentLinear)
            assertFalse(residentLinear!!.requiresShaderSrgbDecode)
            assertEquals(residentSrgb.handleId, residentLinear.handleId)

            // Resizing replaces the single SRGB-fallback texture and preserves requiresShaderSrgbDecode on replacement.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF112233.toInt(), clearFirst = false))
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("replaced_media", backend.destroyEvents[0].kind)
            assertTrue(backend.destroyEvents[0].replacement!!.requiresShaderSrgbDecode)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applyBudgetBytes, enforceBudget, and foreground AGGRESSIVE trim reclaim unbound media while protecting active media`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowMs = 10_000L
            val activeIds = HashSet<UUID>()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    clockMs = { nowMs },
                    collectActiveTextureIds = { activeIds.toSet() },
                )

            val oneMediaBytes = 16L * 16L * 4L
            coordinator.budgetBytes = oneMediaBytes * 4L

            val activeMedia = UUID.randomUUID()
            val unboundMedia1 = UUID.randomUUID()
            val unboundMedia2 = UUID.randomUUID()

            nowMs = 10_000L
            assertTrue(coordinator.updateMediaFrame(activeMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            nowMs = 11_000L
            assertTrue(coordinator.updateMediaFrame(unboundMedia1, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            nowMs = 12_000L
            assertTrue(coordinator.updateMediaFrame(unboundMedia2, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            assertEquals(oneMediaBytes * 3L, coordinator.mediaTextureBytesUsed)

            val _ = activeIds.add(activeMedia)

            // Advance past the insertion frame so unboundMedia1/unboundMedia2 are no longer same-frame protected.
            coordinator.beginFrameBudget()

            // applyBudgetBytes lowers budget to 2 media textures -> evicts oldest unbound media (unboundMedia1).
            coordinator.applyBudgetBytes(oneMediaBytes * 2L)
            assertNotNull(coordinator.peekResident(activeMedia))
            assertNull("applyBudgetBytes must evict oldest unbound media texture", coordinator.peekResident(unboundMedia1))
            assertNotNull(coordinator.peekResident(unboundMedia2))
            assertEquals(oneMediaBytes * 2L, coordinator.mediaTextureBytesUsed)

            // Lower budgetBytes directly and call enforceBudget() -> evicts unboundMedia2 while keeping activeMedia.
            coordinator.budgetBytes = oneMediaBytes
            coordinator.enforceBudget()
            assertNotNull(coordinator.peekResident(activeMedia))
            assertNull("enforceBudget must evict remaining unbound media texture", coordinator.peekResident(unboundMedia2))
            assertEquals(oneMediaBytes, coordinator.mediaTextureBytesUsed)

            // Restore budget and add a fresh unbound media texture (age = 100 ms << MAX_INACTIVE_MS).
            coordinator.budgetBytes = oneMediaBytes * 4L
            val freshUnboundMedia = UUID.randomUUID()
            nowMs = 12_500L
            assertTrue(coordinator.updateMediaFrame(freshUnboundMedia, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            nowMs = 12_600L

            // Foreground AGGRESSIVE trim must immediately prune freshUnboundMedia regardless of MAX_INACTIVE_MS,
            // while protecting activeMedia which is present in collectActiveTextureIds.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertNotNull("Bound media texture in collectActiveTextureIds must survive foreground AGGRESSIVE trim", coordinator.peekResident(activeMedia))
            assertNull("Unbound media texture must be pruned immediately on foreground AGGRESSIVE trim", coordinator.peekResident(freshUnboundMedia))
            assertEquals(oneMediaBytes, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == freshUnboundMedia })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `trimMemory evicts non-active media textures to targetBytes across MODERATE NORMAL and foreground AGGRESSIVE`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val nowMs = 1_000L
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            // 4 fresh media textures (1024 B each = 4096 B total == budgetBytes).
            val oneMediaBytes = 16L * 16L * 4L
            coordinator.budgetBytes = oneMediaBytes * 4L
            val mediaIds = List(4) { UUID.randomUUID() }
            for (id in mediaIds) {
                coordinator.beginFrameBudget()
                assertTrue(coordinator.updateMediaFrame(id, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = true))
            }
            // Advance 2 frames so none are protected by usedThisFrame/usedLastFrame, then protect mediaIds[3] explicitly.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.collectActiveTextureIds = { setOf(mediaIds[3]) }

            // MODERATE (75% = 3072 B): evicts oldest fresh mediaIds[0] even though it is not 30s stale.
            coordinator.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = true)
            assertEquals(oneMediaBytes * 3L, coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed)
            assertNull(coordinator.peekResident(mediaIds[0]))
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == mediaIds[0] })

            // NORMAL (50% = 2048 B): evicts mediaIds[1].
            coordinator.trimMemory(MemoryTrimTier.NORMAL, protectActiveFrame = true)
            assertEquals(oneMediaBytes * 2L, coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed)
            assertNull(coordinator.peekResident(mediaIds[1]))
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == mediaIds[1] })

            // Foreground AGGRESSIVE (0 B target, protectActiveFrame = true): evicts mediaIds[2], preserves active mediaIds[3].
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals(oneMediaBytes, coordinator.textureBytesUsed + coordinator.mediaTextureBytesUsed)
            assertNull(coordinator.peekResident(mediaIds[2]))
            assertNotNull(coordinator.peekResident(mediaIds[3]))
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == mediaIds[2] })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `partial media variant creation failure destroys sibling handle without corrupting resident state`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            var failOnColorSpace: TextureColorSpace? = TextureColorSpace.LINEAR
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = true

                    override fun createMediaTexture(
                        width: Int,
                        height: Int,
                        backgroundColorArgb: Int,
                        colorSpace: TextureColorSpace,
                    ): FakeHandle {
                        if (colorSpace == failOnColorSpace) {
                            return FakeHandle(0, isPreview = false, width = width, height = height)
                        }
                        return super.createMediaTexture(width, height, backgroundColorArgb)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                )

            val mediaId = UUID.randomUUID()
            // Initial creation: SRGB succeeds, LINEAR fails -> SRGB sibling must be torn down.
            assertFalse(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF000000.toInt(), clearFirst = false))
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertTrue(backend.mediaSubRectUploads.isEmpty())
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("teardown", backend.destroyEvents[0].kind)

            // Allow creation to succeed for 8x8.
            failOnColorSpace = null
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF000000.toInt(), clearFirst = false))
            val origSrgb = coordinator.peekResident(mediaId, TextureColorSpace.SRGB)
            val origLinear = coordinator.peekResident(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(origSrgb)
            assertNotNull(origLinear)
            val expectedBytes = 2L * 8L * 8L * 4L
            assertEquals(expectedBytes, coordinator.mediaTextureBytesUsed)

            // Resize to 16x16 fails on LINEAR -> newly created 16x16 SRGB sibling is torn down,
            // existing 8x8 handles and byte accounting stay intact.
            failOnColorSpace = TextureColorSpace.LINEAR
            assertFalse(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF000000.toInt(), clearFirst = false))
            assertSame(origSrgb, coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertSame(origLinear, coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertEquals(expectedBytes, coordinator.mediaTextureBytesUsed)
            assertEquals(2, backend.destroyEvents.size)
            assertEquals("teardown", backend.destroyEvents[1].kind)
            assertEquals(16, backend.destroyEvents[1].oldHandle.width)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `forceLinearColorSpace allocates single linear media variant even when backend supports srgb media`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val createdColorSpaces = ArrayList<TextureColorSpace>()
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = true

                    override fun createMediaTexture(
                        width: Int,
                        height: Int,
                        backgroundColorArgb: Int,
                        colorSpace: TextureColorSpace,
                    ): FakeHandle {
                        createdColorSpaces += colorSpace
                        return super.createMediaTexture(width, height, backgroundColorArgb)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    forceLinearColorSpace = true,
                )

            val mediaId = UUID.randomUUID()
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertEquals(listOf(TextureColorSpace.LINEAR), createdColorSpaces)
            assertEquals(8L * 8L * 4L, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.mediaSubRectUploads.size)

            val fromSrgb = coordinator.get(mediaId, colorSpace = TextureColorSpace.SRGB)
            val fromLinear = coordinator.get(mediaId, colorSpace = TextureColorSpace.LINEAR)
            assertNotNull(fromLinear)
            assertSame(fromLinear, fromSrgb)
            assertSame(fromLinear, coordinator.peekResident(mediaId, TextureColorSpace.SRGB))
            assertSame(fromLinear, coordinator.peekResident(mediaId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(mediaId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(mediaId, TextureColorSpace.LINEAR))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `pruneMediaTextures preserves active paused media past MAX_INACTIVE_MS and honors forceAll`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            var nowMs = 1_000L
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val activeIds = HashSet<UUID>()
            var collectActiveCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                    collectActiveTextureIds = {
                        collectActiveCalls++
                        activeIds.toSet()
                    },
                )

            val mediaId = UUID.randomUUID()
            activeIds += mediaId
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            val handle = coordinator.peekResident(mediaId)
            assertNotNull(handle)

            // Before MAX_INACTIVE_MS elapses, pruneMediaTextures must not invoke collectActiveTextureIds.
            coordinator.pruneMediaTextures(nowMs + 10_000L)
            assertEquals("Active texture query must be skipped when no media entries are stale", 0, collectActiveCalls)
            assertSame(handle, coordinator.peekResident(mediaId))

            // Past MAX_INACTIVE_MS while still active: query once, refresh lastUsed, and keep resident.
            val staleNowMs = nowMs + ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
            coordinator.pruneMediaTextures(staleNowMs)
            assertEquals("Active texture query should run lazily once a media entry becomes stale", 1, collectActiveCalls)
            assertSame(handle, coordinator.peekResident(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId))
            assertEquals(8L * 8L * 4L, coordinator.mediaTextureBytesUsed)
            assertTrue(backend.destroyEvents.isEmpty())

            // Subsequent frame after refresh must not re-query collectActiveTextureIds.
            coordinator.pruneMediaTextures(staleNowMs + 16L)
            assertEquals("Refreshed active media must not re-query active IDs on the next frame", 1, collectActiveCalls)
            assertSame(handle, coordinator.peekResident(mediaId))

            // Once deactivated and idle past MAX_INACTIVE_MS again, the media texture is pruned.
            val _ = activeIds.remove(mediaId)
            val afterDeactivationMs = staleNowMs + ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
            coordinator.pruneMediaTextures(afterDeactivationMs)
            assertEquals(2, collectActiveCalls)
            assertNull(coordinator.peekResident(mediaId))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("pruned_media", backend.destroyEvents[0].kind)
            assertSame(handle, backend.destroyEvents[0].oldHandle)

            // Re-upload and mark active, then forceAll = true must still release it without querying active IDs.
            nowMs = afterDeactivationMs
            activeIds += mediaId
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            val forcedHandle = coordinator.peekResident(mediaId)
            assertNotNull(forcedHandle)
            coordinator.pruneMediaTextures(nowMs, forceAll = true)
            assertEquals("forceAll must bypass collectActiveTextureIds", 2, collectActiveCalls)
            assertNull(coordinator.peekResident(mediaId))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(2, backend.destroyEvents.size)
            assertEquals("pruned_media", backend.destroyEvents[1].kind)
            assertSame(forcedHandle, backend.destroyEvents[1].oldHandle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `forced media clear evicts active sRGB and linear media via destroyPrunedMedia while flushCachedTextures preserves media`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = object : FakeBackend() {
                override fun supportsSrgbMedia(): Boolean = true
            }
            val mediaId = UUID.randomUUID()
            val assetId = UUID.randomUUID()
            val activeIds = mutableSetOf(mediaId, assetId)
            var collectActiveCalls = 0
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { 5_000L },
                    collectActiveTextureIds = {
                        collectActiveCalls++
                        activeIds.toSet()
                    },
                )

            pool.putTexture(assetId, sampleTexture(16))
            coordinator.beginFrameBudget()
            val assetHandle = coordinator.get(assetId, colorSpace = TextureColorSpace.LINEAR)
            assertNotNull(assetHandle)
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF224466.toInt(), clearFirst = false))
            val srgbHandle = coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB)
            val linearHandle = coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR)
            assertNotNull(srgbHandle)
            assertNotNull(linearHandle)
            assertTrue(coordinator.isResidentFull(mediaId))
            assertTrue(coordinator.mediaTextureBytesUsed > 0L)

            // Standard flushCachedTextures() evicts asset textures but preserves active media textures.
            coordinator.flushCachedTextures()
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("evicted", backend.destroyEvents[0].kind)
            assertSame(assetHandle, backend.destroyEvents[0].oldHandle)
            assertSame(srgbHandle, coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(mediaId))

            // Forced media clear (clearMediaTextures -> pruneMediaTextures(nowMs = 0L, forceAll = true))
            // destroys every media variant via destroyPrunedMedia (triggering onBeforeDestroyTexture)
            // and clears residency even while the face is still active.
            backend.destroyEvents.clear()
            coordinator.pruneMediaTextures(nowMs = 0L, forceAll = true)
            assertEquals("Forced media clear must bypass collectActiveTextureIds", 0, collectActiveCalls)
            assertEquals(2, backend.destroyEvents.size)
            assertTrue(backend.destroyEvents.all { it.kind == "pruned_media" && it.replacement == null })
            assertEquals(setOf(srgbHandle, linearHandle), backend.destroyEvents.map { it.oldHandle }.toSet())
            assertNull(coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB))
            assertNull(coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)

            // Subsequent media frame re-uploads cleanly after forced eviction.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF224466.toInt(), clearFirst = false))
            assertNotNull(coordinator.getResidentMedia(mediaId, TextureColorSpace.SRGB))
            assertNotNull(coordinator.getResidentMedia(mediaId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(mediaId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `non-compact SRGB lookup does not receive resident compact RGB565 entry and preserves compact handle`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Triple<UUID, TextureColorSpace, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += Triple(id, colorSpace, allowCompactRgb565)
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val id = UUID.randomUUID()
            pool.putTexture(id, sampleTexture(32))

            coordinator.beginFrameBudget()
            val compactHandle = coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(compactHandle)
            assertSame(compactHandle, coordinator.peekResident(id, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertNull(coordinator.peekResident(id, TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertTrue(coordinator.isResidentFull(id, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertFalse(coordinator.isResidentFull(id, TextureColorSpace.SRGB, allowCompactRgb565 = false))

            // Non-compact caller (e.g., terrain detail or spot projector) must not receive the compact entry.
            val fullPrecisionHandle = coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(fullPrecisionHandle)
            assertFalse("Non-compact caller must receive a distinct full-precision handle", compactHandle === fullPrecisionHandle)
            assertSame(fullPrecisionHandle, coordinator.peekResident(id, TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertSame(fullPrecisionHandle, coordinator.peekResident(id, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertTrue(coordinator.isResidentFull(id, TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertEquals(
                listOf(
                    Triple(id, TextureColorSpace.SRGB, true),
                    Triple(id, TextureColorSpace.SRGB, false),
                ),
                uploads,
            )
            assertTrue("Uploading non-compact variant must not destroy existing compact handle", backend.destroyEvents.isEmpty())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `forceLinearColorSpace isolates GLES non-compact data maps from resident compact diffuse entries`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Pair<UUID, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += id to allowCompactRgb565
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val glesCoordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    forceLinearColorSpace = true,
                )

            val id = UUID.randomUUID()
            pool.putTexture(id, sampleTexture(32))

            glesCoordinator.beginFrameBudget()
            val diffuseHandle = glesCoordinator.get(id, allowCompactRgb565 = true)
            assertNotNull(diffuseHandle)
            assertNull(glesCoordinator.peekResident(id, allowCompactRgb565 = false))

            val mrOrWaterHandle = glesCoordinator.get(id, allowCompactRgb565 = false)
            assertNotNull(mrOrWaterHandle)
            assertFalse("GLES non-compact lookup must not reuse RGB565 diffuse handle", diffuseHandle === mrOrWaterHandle)
            assertSame(mrOrWaterHandle, glesCoordinator.peekResident(id, allowCompactRgb565 = false))
            assertEquals(listOf(id to true, id to false), uploads)
            assertTrue(backend.destroyEvents.isEmpty())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `compact caller reuses already-resident full-precision entry without duplicate upload`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Triple<UUID, TextureColorSpace, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += Triple(id, colorSpace, allowCompactRgb565)
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val id = UUID.randomUUID()
            pool.putTexture(id, sampleTexture(32))

            coordinator.beginFrameBudget()
            val fullPrecisionHandle = coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(fullPrecisionHandle)

            val compactLookupHandle = coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertSame("Compact caller must reuse resident full-precision entry", fullPrecisionHandle, compactLookupHandle)
            assertSame(fullPrecisionHandle, coordinator.peekResident(id, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertTrue(coordinator.isResidentFull(id, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertEquals(listOf(Triple(id, TextureColorSpace.SRGB, false)), uploads)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `touch and LRU eviction manage compact and non-compact variants independently and track residentFullIds`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    initialBudgetBytes = oneTexBytes * 3L,
                )

            val dualId = UUID.randomUUID()
            val otherId = UUID.randomUUID()
            val incomingId = UUID.randomUUID()
            pool.putTexture(dualId, texData)
            pool.putTexture(otherId, texData)
            pool.putTexture(incomingId, texData)

            // Frame 1: upload compact and non-compact variants of dualId.
            coordinator.beginFrameBudget()
            val compactDual = coordinator.get(dualId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            val nonCompactDual = coordinator.get(dualId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertNotNull(compactDual)
            assertNotNull(nonCompactDual)
            assertFalse(compactDual === nonCompactDual)
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)

            // Frame 2: upload otherId, then touch(dualId) so both variants of dualId are newer than otherId.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(otherId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true))
            coordinator.beginFrameBudget()
            coordinator.touch(dualId)

            // Frame 3: uploading incomingId must evict otherId (not dualId's touched variants).
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(incomingId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertNull("Untouched otherId should be evicted before touched dualId variants", coordinator.peekAnyResident(otherId))
            assertNotNull(coordinator.peekResident(dualId, TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertTrue(coordinator.isResidentFull(dualId))

            // Shrink budget to 2 textures: evicts oldest of dualId's two variants while keeping the other resident.
            coordinator.beginFrameBudget()
            coordinator.applyBudgetBytes(oneTexBytes * 2L)
            assertTrue("residentFullIds must stay true while one variant of dualId remains resident", coordinator.isResidentFull(dualId))
            assertNotNull(coordinator.peekAnyResident(dualId))

            // Aggressive trim evicts all remaining variants and clears residentFullIds.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertNull(coordinator.peekAnyResident(dualId))
            assertFalse("residentFullIds must be cleared once all variants are evicted", coordinator.isResidentFull(dualId))
            assertFalse(coordinator.isResidentFull(dualId, TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertFalse(coordinator.isResidentFull(dualId, TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertEquals(0L, coordinator.textureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `pruneCompletedHints retains non-compact hint until non-compact variant is resident full`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val id = UUID.randomUUID()
            pool.putTexture(id, sampleTexture(16))

            coordinator.recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = false)
            assertTrue(coordinator.hasQueuedHints(id))

            // Uploading compact variant must not prune a queued non-compact hint.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true))
            assertTrue("Non-compact hint must remain queued when only compact variant is resident", coordinator.hasQueuedHints(id))

            // Uploading non-compact variant satisfies and prunes the hint.
            assertNotNull(coordinator.get(id, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertFalse("Non-compact hint must be pruned once non-compact variant is resident full", coordinator.hasQueuedHints(id))

            // Conversely, a compact hint is pruned when a non-compact variant becomes resident full.
            val id2 = UUID.randomUUID()
            pool.putTexture(id2, sampleTexture(16))
            coordinator.recordHint(id2, TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertTrue(coordinator.hasQueuedHints(id2))
            assertNotNull(coordinator.get(id2, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false))
            assertFalse("Compact hint must be pruned when non-compact variant satisfies it", coordinator.hasQueuedHints(id2))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
