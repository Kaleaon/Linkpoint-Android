package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DEFAULT_AWAIT_TIMEOUT_MS
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.viewer.world.TextureUploadBudget
import kotlinx.coroutines.CompletableDeferred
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SharedTextureCacheCoordinatorTest : SharedTextureCacheCoordinatorTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `bom sentinel fails closed across coordinator asset paths but media still works`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                )
            for (bomId in listOf(AvatarTextureSlots.BOM_HEAD, AvatarTextureSlots.BOM_UPPER)) {
                // Even a stale residency mark must not make a sentinel look live.
                coordinator.markResidentFullForTest(bomId, resident = true)
                assertFalse(coordinator.isResidentFull(bomId))
                assertFalse(coordinator.isResidentFull(bomId, TextureColorSpace.SRGB))
                assertNull(coordinator.get(bomId))
                assertNull(coordinator.peekResident(bomId))
                assertNull(coordinator.peekAnyResident(bomId))
                assertFalse(coordinator.warmPreviewMip(bomId))
                assertFalse(coordinator.failed(bomId))
                coordinator.recordHint(bomId)
                coordinator.enqueuePriorityLocal(
                    id = bomId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                    targetMaxDimension = 128,
                    highPriority = false,
                )
                assertFalse(coordinator.hasQueuedHints(bomId))
                // Unbind touch must not resurrect/protect a sentinel asset entry.
                coordinator.touch(bomId)
                assertNull(coordinator.peekResident(bomId))
                assertFalse(coordinator.isResidentFull(bomId))
                coordinator.markResidentFullForTest(bomId, resident = false)
            }
            assertEquals(0, coordinator.queuedHintCount)
            // Ordinary ids are unaffected.
            val ordinaryId = UUID.randomUUID()
            coordinator.markResidentFullForTest(ordinaryId, resident = true)
            assertTrue(coordinator.isResidentFull(ordinaryId))
            // Media keyed by a sentinel id keeps working (null-only media rule).
            val mediaId = AvatarTextureSlots.BOM_HEAD
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertNotNull(coordinator.peekResident(mediaId))
            assertNotNull(coordinator.getResidentMedia(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId))
            // Touching a sentinel-keyed media surface keeps the media resident.
            coordinator.touch(mediaId)
            assertNotNull(coordinator.peekResident(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `active ids do not protect stale bom asset entries but protect bom media and ordinary assets`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            val bomId = AvatarTextureSlots.BOM_HEAD
            val ordinaryId = UUID.randomUUID()
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    collectActiveTextureIds = { setOf(bomId, ordinaryId) },
                )
            // Stale sentinel asset entry (pre-guard/race residue) plus a live
            // sentinel-keyed media texture and an ordinary active asset.
            coordinator.insertResidentAssetForTest(ordinaryId, FakeHandle(100, false, 16, 16), 4096L)
            assertTrue(coordinator.updateMediaFrame(bomId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))

            fun evictedBomAssets(): Int = backend.destroyEvents.count { it.kind == "evicted" && it.id == bomId }
            fun assertProtectedSurvive() {
                assertNotNull(coordinator.peekResident(ordinaryId))
                assertNotNull(coordinator.getResidentMedia(bomId))
                assertEquals(0, backend.destroyEvents.count { it.kind == "evicted" && it.id == ordinaryId })
                assertEquals(0, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == bomId })
            }

            coordinator.insertResidentAssetForTest(bomId, FakeHandle(101, false, 16, 16), 4096L)
            coordinator.evictInactiveOnRegionChange()
            assertEquals(1, evictedBomAssets())
            assertProtectedSurvive()

            coordinator.insertResidentAssetForTest(bomId, FakeHandle(102, false, 16, 16), 4096L)
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals(2, evictedBomAssets())
            assertProtectedSurvive()

            coordinator.insertResidentAssetForTest(bomId, FakeHandle(103, false, 16, 16), 4096L)
            coordinator.applyBudgetBytes(1L)
            assertEquals(3, evictedBomAssets())
            assertProtectedSurvive()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `upload budgeting defers excess textures and resets on beginFrameBudget`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 2,
                    maxPreloadUploadsPerFrame = 1,
                    maxUploadBytesPerFrame = 4L * 1024L * 1024L,
                    clockNs = { nowNs },
                    maxUploadTimeBudgetNs = 0L,
                )

            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            pool.putTexture(id1, sampleTexture(16))
            pool.putTexture(id2, sampleTexture(16))
            pool.putTexture(id3, sampleTexture(16))
            pool.enqueueReadyForGpuIfPooled(id1, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 1f, highPriority = true)
            pool.enqueueReadyForGpuIfPooled(id2, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, highPriority = false)
            pool.enqueueReadyForGpuIfPooled(id3, PriorityTextureLoadQueue.TIER_WORLD_DISTANT, 16f, highPriority = false)

            coordinator.beginFrameBudget()
            val firstFrame = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(id1, id2), firstFrame)
            assertTrue(coordinator.isResidentFull(id1))
            assertTrue(coordinator.isResidentFull(id2))
            assertFalse(coordinator.isResidentFull(id3))
            assertFalse(coordinator.canAcceptForegroundUpload())

            // Next frame resets the budget and uploads the deferred texture.
            nowNs += 16_000_000L
            coordinator.beginFrameBudget()
            assertTrue(coordinator.canAcceptForegroundUpload())
            val secondFrame = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(id3), secondFrame)
            assertTrue(coordinator.isResidentFull(id3))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `upload time budget defers subsequent textures within same frame and resets on beginFrameBudget`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            var nowNs = 1_000_000L
            val slowBackend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                    ): FakeHandle {
                        // Exceeds 4ms DEFAULT_MAX_TIME_BUDGET_NS after first upload.
                        nowNs += TextureUploadBudget.DEFAULT_MAX_TIME_BUDGET_NS + 1L
                        return super.upload(id, data, entry)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = slowBackend,
                    maxUploadsPerFrame = 4,
                    clockNs = { nowNs },
                )

            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            pool.putTexture(id1, sampleTexture(16))
            pool.putTexture(id2, sampleTexture(16))
            pool.enqueueReadyForGpuIfPooled(id1, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 1f, highPriority = true)
            pool.enqueueReadyForGpuIfPooled(id2, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, highPriority = false)

            coordinator.beginFrameBudget()
            val firstFrame = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(id1), firstFrame)
            assertTrue(coordinator.isResidentFull(id1))
            assertFalse(coordinator.isResidentFull(id2))
            assertFalse(coordinator.canAcceptForegroundUpload())

            // Next frame resets the time budget and uploads the deferred texture.
            nowNs += 16_000_000L
            coordinator.beginFrameBudget()
            assertTrue(coordinator.canAcceptForegroundUpload())
            val secondFrame = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(id2), secondFrame)
            assertTrue(coordinator.isResidentFull(id2))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `preview mip warms and promotes in place with destroyPromotedPreview hook`() {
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
            val previewData = sampleTexture(8, isPreviewMip = true)
            val fullData = sampleTexture(32, isPreviewMip = false)
            pool.putTexture(id, previewData)

            coordinator.beginFrameBudget()
            assertTrue(coordinator.warmPreviewMip(id))
            val previewHandle = coordinator.peekResident(id)
            assertNotNull(previewHandle)
            assertTrue(previewHandle!!.isPreview)
            assertFalse(coordinator.isResidentFull(id))
            assertEquals(1, coordinator.previewMipCount)
            assertEquals(TextureEviction.gpuBytes(previewData), coordinator.textureBytesUsed)

            // Replace pool entry with full-res texture and request via get() to trigger in-place promotion.
            pool.putTexture(id, fullData)
            val upgraded = coordinator.get(id, highPriority = true)
            assertNotNull(upgraded)
            assertFalse(upgraded!!.isPreview)
            assertTrue(coordinator.isResidentFull(id))
            assertEquals(0, coordinator.previewMipCount)
            assertEquals(1, coordinator.upgradedOnGpuCount)
            assertEquals(TextureEviction.gpuBytes(fullData), coordinator.textureBytesUsed)

            assertEquals(1, backend.destroyEvents.size)
            val event = backend.destroyEvents.single()
            assertEquals("promoted", event.kind)
            assertEquals(id, event.id)
            assertSame(previewHandle, event.oldHandle)
            assertSame(upgraded, event.replacement)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `invalid backend handle aborts upload and media creation without corrupting state`() {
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

            val texId = UUID.randomUUID()
            pool.putTexture(texId, sampleTexture(16))
            coordinator.beginFrameBudget()

            backend.failNextUpload = true
            assertNull(coordinator.get(texId))
            assertNull(coordinator.peekResident(texId))
            assertFalse(coordinator.isResidentFull(texId))
            assertEquals(0L, coordinator.textureBytesUsed)

            val mediaId = UUID.randomUUID()
            backend.failNextMediaCreate = true
            assertFalse(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF000000.toInt(), clearFirst = false))
            assertNull(coordinator.peekResident(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `lru eviction evicts oldest unused texture and spares current-frame textures`() {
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

            val texData = sampleTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            // Budget fits at most 2 textures.
            coordinator.budgetBytes = oneTexBytes * 2L

            val idOldest = UUID.randomUUID()
            val idKept = UUID.randomUUID()
            val idIncoming = UUID.randomUUID()
            pool.putTexture(idOldest, texData)
            pool.putTexture(idKept, texData)
            pool.putTexture(idIncoming, texData)

            // Frame 1: upload oldest.
            coordinator.beginFrameBudget()
            val oldestHandle = coordinator.get(idOldest)
            assertNotNull(oldestHandle)

            // Frame 2: upload kept.
            coordinator.beginFrameBudget()
            val keptHandle = coordinator.get(idKept)
            assertNotNull(keptHandle)

            // Frame 3: touch kept (so it is in usedThisFrame), then upload incoming -> oldest must be evicted.
            coordinator.beginFrameBudget()
            assertSame(keptHandle, coordinator.get(idKept))
            val incomingHandle = coordinator.get(idIncoming)
            assertNotNull(incomingHandle)

            assertNull(coordinator.peekResident(idOldest))
            assertFalse(coordinator.isResidentFull(idOldest))
            assertSame(keptHandle, coordinator.peekResident(idKept))
            assertSame(incomingHandle, coordinator.peekResident(idIncoming))
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)

            assertEquals(1, backend.destroyEvents.size)
            val event = backend.destroyEvents.single()
            assertEquals("evicted", event.kind)
            assertEquals(idOldest, event.id)
            assertSame(oldestHandle, event.oldHandle)
            assertNull(event.replacement)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `media textures support dirty-rect updates, resize replacement, idle pruning, and teardown`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            var nowMs = 1_000L
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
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
            val firstHandle = coordinator.peekResident(mediaId)
            assertNotNull(firstHandle)
            assertTrue(coordinator.isResidentFull(mediaId))
            assertEquals(8L * 8L * 4L, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.mediaSubRectUploads.size)

            // Same size without clearFirst reuses handle and uploads sub-rect only.
            nowMs += 5_000L
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            assertSame(firstHandle, coordinator.peekResident(mediaId))
            assertEquals(2, backend.mediaSubRectUploads.size)
            assertTrue(backend.destroyEvents.isEmpty())

            // Resizing replaces the media texture and fires destroyReplacedMedia.
            nowMs += 5_000L
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(16, 16), 0xFF112233.toInt(), clearFirst = false))
            val resizedHandle = coordinator.peekResident(mediaId)
            assertNotNull(resizedHandle)
            assertEquals(16L * 16L * 4L, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("replaced_media", backend.destroyEvents[0].kind)
            assertSame(firstHandle, backend.destroyEvents[0].oldHandle)
            assertSame(resizedHandle, backend.destroyEvents[0].replacement)

            // Idle past MAX_INACTIVE_MS prunes the media texture and fires destroyPrunedMedia.
            coordinator.pruneMediaTextures(nowMs + ObjectMediaPlayback.MAX_INACTIVE_MS + 1L)
            assertNull(coordinator.peekResident(mediaId))
            assertFalse(coordinator.isResidentFull(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(2, backend.destroyEvents.size)
            assertEquals("pruned_media", backend.destroyEvents[1].kind)
            assertSame(resizedHandle, backend.destroyEvents[1].oldHandle)

            // Re-add media texture and verify destroy() tears it down via destroyOnTeardown.
            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(4, 4), 0, clearFirst = false))
            val finalHandle = coordinator.peekResident(mediaId)
            coordinator.destroy()
            assertNull(coordinator.peekResident(mediaId))
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals("teardown", backend.destroyEvents.last().kind)
            assertSame(finalHandle, backend.destroyEvents.last().oldHandle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `concurrent isResidentFull and markResidentFullForTest are thread-safe`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = FakeBackend(),
                    maxUploadsPerFrame = 8,
                )

            val ids = List(256) { UUID.randomUUID() }
            val errors = CopyOnWriteArrayList<Throwable>()
            val startLatch = CountDownLatch(1)

            val writer =
                Thread {
                    try {
                        assertTrue(
                            "Timed out waiting for startLatch",
                            startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        repeat(50) { round ->
                            val add = round % 2 == 0
                            for (id in ids) {
                                coordinator.markResidentFullForTest(id, add)
                            }
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    }
                }
            val readers =
                (0 until 4).map {
                    Thread {
                        try {
                            assertTrue(
                                "Timed out waiting for startLatch",
                                startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                            )
                            repeat(50) {
                                for (id in ids) {
                                    coordinator.isResidentFull(id)
                                }
                            }
                        } catch (t: Throwable) {
                            errors.add(t)
                        }
                    }
                }

            writer.start()
            readers.forEach { it.start() }
            startLatch.countDown()
            writer.join(5_000L)
            readers.forEach { it.join(5_000L) }

            assertTrue("Expected zero thread races on isResidentFull, got: $errors", errors.isEmpty())
            val id = ids.first()
            coordinator.markResidentFullForTest(id, true)
            assertTrue(coordinator.isResidentFull(id))
            coordinator.markResidentFullForTest(id, false)
            assertFalse(coordinator.isResidentFull(id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `concurrent isResidentFull with colorSpace and media texture mutations are thread-safe`() {
        val scope = sharedTextureCoordinatorScope()
        try {
            var nowMs = 1_000L
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend =
                object : FakeBackend() {
                    override fun supportsSrgbMedia(): Boolean = true
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = null,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockMs = { nowMs },
                )

            val ids = List(64) { UUID.randomUUID() }
            val smallFrame = mediaFrame(8, 8)
            val largeFrame = mediaFrame(16, 16)
            val errors = CopyOnWriteArrayList<Throwable>()
            val startLatch = CountDownLatch(1)
            val writerDone = AtomicBoolean(false)

            val writer =
                Thread {
                    try {
                        assertTrue(
                            "Timed out waiting for startLatch",
                            startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        repeat(20) { round ->
                            val frame = if (round % 2 == 0) smallFrame else largeFrame
                            for (id in ids) {
                                val _ = coordinator.updateMediaFrame(id, frame, 0xFF112233.toInt(), clearFirst = false)
                            }
                            when (round % 3) {
                                0 -> {
                                    nowMs += ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
                                    coordinator.pruneMediaTextures(nowMs)
                                }

                                1 -> {
                                    coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
                                }

                                else -> {
                                    coordinator.destroy()
                                }
                            }
                        }
                        coordinator.destroy()
                    } catch (t: Throwable) {
                        errors.add(t)
                    } finally {
                        writerDone.set(true)
                    }
                }
            val readers =
                (0 until 4).map {
                    Thread {
                        try {
                            assertTrue(
                                "Timed out waiting for startLatch",
                                startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                            )
                            while (!writerDone.get()) {
                                for (id in ids) {
                                    val _ = coordinator.isResidentFull(id, TextureColorSpace.SRGB)
                                    val _ = coordinator.isResidentFull(id, TextureColorSpace.LINEAR)
                                    val _ = coordinator.isResidentFull(id)
                                }
                            }
                        } catch (t: Throwable) {
                            errors.add(t)
                        }
                    }
                }

            writer.start()
            readers.forEach { it.start() }
            startLatch.countDown()
            writer.join(10_000L)
            readers.forEach { it.join(10_000L) }

            assertFalse("Writer thread did not finish in time", writer.isAlive)
            assertTrue("Reader threads did not finish in time", readers.none { it.isAlive })
            assertTrue("Expected zero thread races on media isResidentFull, got: $errors", errors.isEmpty())

            // After destroy(), no media texture should report residency.
            for (id in ids) {
                assertFalse(coordinator.isResidentFull(id, TextureColorSpace.SRGB))
                assertFalse(coordinator.isResidentFull(id, TextureColorSpace.LINEAR))
                assertFalse(coordinator.isResidentFull(id))
            }

            val probeId = ids.first()
            // Failed allocation must not mark media residency.
            backend.failNextMediaCreate = true
            assertFalse(coordinator.updateMediaFrame(probeId, smallFrame, 0, clearFirst = false))
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(probeId))

            // Successful upload marks residency for both active media color spaces.
            assertTrue(coordinator.updateMediaFrame(probeId, smallFrame, 0, clearFirst = false))
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(probeId))

            // flushCachedTextures retains resident media textures.
            coordinator.flushCachedTextures()
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(probeId))

            // Stale pruning clears media residency.
            nowMs += ObjectMediaPlayback.MAX_INACTIVE_MS + 1L
            coordinator.pruneMediaTextures(nowMs)
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(probeId))

            // Aggressive trimMemory clears media residency.
            assertTrue(coordinator.updateMediaFrame(probeId, smallFrame, 0, clearFirst = false))
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))

            // Teardown destroy() clears media residency.
            assertTrue(coordinator.updateMediaFrame(probeId, smallFrame, 0, clearFirst = false))
            assertTrue(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
            coordinator.destroy()
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(probeId, TextureColorSpace.LINEAR))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `same uuid bound as srgb and linear stores separate handles without destroying live handle`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploadedSpaces = ArrayList<Pair<TextureColorSpace, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploadedSpaces += colorSpace to allowCompactRgb565
                        return super.upload(id, data, entry)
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

            val sharedId = UUID.randomUUID()
            val texData = sampleTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            pool.putTexture(sharedId, texData)

            // Frame 1: upload SRGB variant.
            coordinator.beginFrameBudget()
            val srgbHandle = coordinator.get(sharedId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = true)
            assertNotNull(srgbHandle)
            assertTrue(coordinator.isResidentFull(sharedId, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(sharedId, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(sharedId))

            // Frame 2: upload LINEAR variant of the SAME UUID (e.g. reused as normal/unlit).
            // Must NOT destroy the live SRGB handle.
            pool.putTexture(sharedId, texData)
            coordinator.beginFrameBudget()
            val linearHandle = coordinator.get(sharedId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            assertNotNull(linearHandle)
            assertTrue(srgbHandle !== linearHandle)
            assertTrue(coordinator.isResidentFull(sharedId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(sharedId, TextureColorSpace.LINEAR))
            assertSame(srgbHandle, coordinator.peekResident(sharedId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.peekResident(sharedId, TextureColorSpace.LINEAR))
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)
            assertTrue("Uploading second color space must not destroy the first handle", backend.destroyEvents.isEmpty())
            assertEquals(
                listOf(TextureColorSpace.SRGB to true, TextureColorSpace.LINEAR to false),
                uploadedSpaces,
            )

            // Frame 3: tight budget evicts only the older unused SRGB entry while keeping LINEAR alive.
            coordinator.budgetBytes = oneTexBytes * 2L
            val incomingId = UUID.randomUUID()
            pool.putTexture(incomingId, texData)
            coordinator.beginFrameBudget()
            assertSame(linearHandle, coordinator.get(sharedId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            val incomingHandle = coordinator.get(incomingId, colorSpace = TextureColorSpace.SRGB)
            assertNotNull(incomingHandle)

            assertNull(coordinator.peekResident(sharedId, TextureColorSpace.SRGB))
            assertSame(linearHandle, coordinator.peekResident(sharedId, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(sharedId, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(sharedId, TextureColorSpace.LINEAR))
            assertTrue("UUID remains resident via LINEAR variant", coordinator.isResidentFull(sharedId))
            assertEquals(1, backend.destroyEvents.size)
            assertEquals("evicted", backend.destroyEvents[0].kind)
            assertSame(srgbHandle, backend.destroyEvents[0].oldHandle)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `partial distance-targeted texture upgrades across intermediate step-ups and full resolution`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null }, maxDimension = 512)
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
            val coarse = sampleTexture(64, isPreviewMip = true, targetMaxDimension = 64)
            val medium = sampleTexture(128, isPreviewMip = true, targetMaxDimension = 128)
            val full = sampleTexture(512, isPreviewMip = false, targetMaxDimension = 512)

            pool.putTexture(id, coarse)
            coordinator.beginFrameBudget()
            val h64 = coordinator.get(id, targetMaxDimension = 64)
            assertNotNull(h64)
            assertTrue(h64!!.isPreview)
            assertEquals(64, h64.targetMaxDimension)
            assertFalse(coordinator.isResidentFull(id))

            // Intermediate step-up: 64 -> 128 (still partial, isPreviewMip = true).
            pool.putTexture(id, medium)
            val h128 = coordinator.get(id, targetMaxDimension = 128)
            assertNotNull(h128)
            assertTrue(h128!!.isPreview)
            assertEquals(128, h128.targetMaxDimension)
            assertFalse(coordinator.isResidentFull(id))
            assertEquals(1, coordinator.upgradedOnGpuCount)
            assertEquals(1, backend.destroyEvents.size)
            assertSame(h64, backend.destroyEvents[0].oldHandle)
            assertSame(h128, backend.destroyEvents[0].replacement)

            // Final promotion to full resolution: 128 -> 512.
            pool.putTexture(id, full)
            val h512 = coordinator.get(id, targetMaxDimension = 512)
            assertNotNull(h512)
            assertFalse(h512!!.isPreview)
            assertEquals(512, h512.targetMaxDimension)
            assertTrue(coordinator.isResidentFull(id))
            assertEquals(2, coordinator.upgradedOnGpuCount)
            assertEquals(2, backend.destroyEvents.size)
            assertSame(h128, backend.destroyEvents[1].oldHandle)
            assertSame(h512, backend.destroyEvents[1].replacement)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `gles backend rejects pooled compressed texture without charging budget or evicting resident textures`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        val httpGate = CompletableDeferred<HttpResponse>()
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val trackingHttp = gatedHttp(httpGate) { url ->
                requestedUrls.add(url)
            }
            val fetcher = TextureFetcher(trackingHttp, scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
            val glesBackend = FakeBackend(supportedFormats = setOf(TexturePixelFormat.RGBA8))
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = glesBackend,
                    maxUploadsPerFrame = 1,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            // Fill VRAM budget with one healthy resident RGBA8 texture on frame 1.
            val healthyId = UUID.randomUUID()
            val healthyData = sampleTexture(32, pixelFormat = TexturePixelFormat.RGBA8)
            val healthyBytes = TextureEviction.gpuBytes(healthyData)
            coordinator.budgetBytes = healthyBytes
            pool.putTexture(healthyId, healthyData)
            coordinator.beginFrameBudget()
            val healthyHandle = coordinator.get(healthyId)
            assertNotNull(healthyHandle)

            // Frame 2: encounter a pooled ASTC_4X4 texture (leftover from Filament).
            val compressedId = UUID.randomUUID()
            val compressedData = sampleTexture(64, pixelFormat = TexturePixelFormat.ASTC_4X4)
            pool.beginBackendSwapPin()
            pool.putTexture(compressedId, compressedData)

            coordinator.beginFrameBudget()
            assertNull(coordinator.get(compressedId))

            // Must NOT charge upload budget, must NOT evict healthyId, must purge compressedId from pool,
            // and must re-request an uncompressed decode via fetcher.
            assertTrue("Upload budget must remain available after rejecting incompatible format", coordinator.canAcceptForegroundUpload())
            assertTrue("Healthy resident texture must not be evicted", glesBackend.destroyEvents.isEmpty())
            assertSame(healthyHandle, coordinator.peekResident(healthyId))
            assertNull("Stale compressed entry must be removed from sharedPool even when pinned", pool.peekTexture(compressedId))
            assertTrue("Fetcher must have queued a replacement uncompressed decode", fetcher.hasAny(compressedId))
        } finally {
            httpGate.cancel()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `failed backend upload neither consumes upload budget nor evicts healthy resident textures`() {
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
                    maxUploadsPerFrame = 1,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            val healthyId = UUID.randomUUID()
            val failingId = UUID.randomUUID()
            val texData = sampleTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes

            pool.putTexture(healthyId, texData)
            pool.putTexture(failingId, texData)

            coordinator.beginFrameBudget()
            val healthyHandle = coordinator.get(healthyId)
            assertNotNull(healthyHandle)

            coordinator.beginFrameBudget()
            backend.failNextUpload = true
            assertNull(coordinator.get(failingId))
            assertTrue("Failed upload must not consume per-frame upload budget", coordinator.canAcceptForegroundUpload())
            assertTrue("Failed upload must not evict healthy resident textures", backend.destroyEvents.isEmpty())
            assertSame(healthyHandle, coordinator.peekResident(healthyId))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `live budget reduction evicts oldest eligible entries on next upload`() {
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

            val texData = sampleTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 4L

            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            val id4 = UUID.randomUUID()
            for (id in listOf(id1, id2, id3, id4)) pool.putTexture(id, texData)

            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id2))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id3))
            assertEquals(oneTexBytes * 3L, coordinator.textureBytesUsed)

            // Lower VRAM budget live to hold at most 2 textures; next upload must evict id1 and id2.
            coordinator.budgetBytes = oneTexBytes * 2L
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id4))

            assertNull(coordinator.peekResident(id1))
            assertNull(coordinator.peekResident(id2))
            assertNotNull(coordinator.peekResident(id3))
            assertNotNull(coordinator.peekResident(id4))
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `warmPreviewMip admission is eligible for same-frame eviction unless touched`() {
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

            val previewData = sampleTexture(16, isPreviewMip = true)
            val fullData = sampleTexture(16, isPreviewMip = false)
            val oneTexBytes = TextureEviction.gpuBytes(fullData)
            coordinator.budgetBytes = oneTexBytes

            val idPreview = UUID.randomUUID()
            val idForeground = UUID.randomUUID()
            pool.putTexture(idPreview, previewData)
            pool.putTexture(idForeground, fullData)

            coordinator.beginFrameBudget()
            assertTrue(coordinator.warmPreviewMip(idPreview))
            assertNotNull(coordinator.peekResident(idPreview))

            // In the same frame, foreground upload needs the budget and can evict the unwatched preview mip.
            assertNotNull(coordinator.get(idForeground))
            assertNull(coordinator.peekResident(idPreview))
            assertNotNull(coordinator.peekResident(idForeground))
            assertEquals(oneTexBytes, coordinator.textureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `applyBudgetBytes and enforceBudget evict non-active resident textures immediately without waiting for upload`() {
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

            val texData = sampleTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 4L

            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            val idActive = UUID.randomUUID()
            for (id in listOf(id1, id2, id3, idActive)) pool.putTexture(id, texData)

            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id1))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id2))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(id3))
            // Advance past the 2-frame protection window for id3 before touching idActive.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idActive))
            assertEquals(oneTexBytes * 4L, coordinator.textureBytesUsed)

            // idActive was touched in the current frame; applyBudgetBytes to 1 texture must evict
            // id1, id2, id3 immediately without any new upload while preserving idActive.
            coordinator.applyBudgetBytes(oneTexBytes)

            assertEquals(oneTexBytes, coordinator.budgetBytes)
            assertNull("oldest non-active texture id1 must be evicted immediately", coordinator.peekResident(id1))
            assertNull("non-active texture id2 must be evicted immediately", coordinator.peekResident(id2))
            assertNull("non-active texture id3 must be evicted immediately", coordinator.peekResident(id3))
            assertNotNull("texture touched this frame must stay protected", coordinator.peekResident(idActive))
            assertEquals(oneTexBytes, coordinator.textureBytesUsed)
            assertEquals(3, backend.destroyEvents.count { it.kind == "evicted" })

            // After aging past the 2-frame protection window, lowering budgetBytes + enforceBudget() evicts idActive too.
            coordinator.beginFrameBudget()
            coordinator.beginFrameBudget()
            coordinator.budgetBytes = 0L
            coordinator.enforceBudget()
            assertNull(coordinator.peekResident(idActive))
            assertEquals(0L, coordinator.textureBytesUsed)
            assertEquals(4, backend.destroyEvents.count { it.kind == "evicted" })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `flushCachedTextures evicts all asset textures via destroyEvictedTexture, preserves media, and resets residency`() {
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

            val assetId1 = UUID.randomUUID()
            val assetId2 = UUID.randomUUID()
            val queuedId = UUID.randomUUID()
            val mediaId = UUID.randomUUID()
            val texData = sampleTexture(32)
            pool.putTexture(assetId1, texData)
            pool.putTexture(assetId2, texData)
            pool.putTexture(queuedId, texData)

            coordinator.beginFrameBudget()
            val h1Linear = coordinator.get(assetId1, colorSpace = TextureColorSpace.LINEAR)
            val h1Srgb = coordinator.get(assetId1, colorSpace = TextureColorSpace.SRGB)
            val h2Linear = coordinator.get(assetId2, colorSpace = TextureColorSpace.LINEAR)
            assertNotNull(h1Linear)
            assertNotNull(h1Srgb)
            assertNotNull(h2Linear)

            assertTrue(coordinator.updateMediaFrame(mediaId, mediaFrame(8, 8), 0xFF112233.toInt(), clearFirst = false))
            val mediaHandle = coordinator.peekResident(mediaId)
            assertNotNull(mediaHandle)
            val expectedMediaBytes = 8L * 8L * 4L

            coordinator.enqueuePriorityLocal(
                id = queuedId,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 1f,
                targetMaxDimension = 512,
                highPriority = true,
            )

            assertTrue(coordinator.textureBytesUsed > 0L)
            assertTrue(coordinator.isResidentFull(assetId1, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(assetId1, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(assetId2, TextureColorSpace.LINEAR))
            assertTrue(coordinator.isResidentFull(mediaId))

            coordinator.flushCachedTextures()

            // Every cached asset texture (both color spaces) must be destroyed via destroyEvictedTexture.
            assertEquals(3, backend.destroyEvents.size)
            assertTrue(backend.destroyEvents.all { it.kind == "evicted" && it.replacement == null })
            val destroyedHandles = backend.destroyEvents.map { it.oldHandle }.toSet()
            assertEquals(setOf(h1Linear, h1Srgb, h2Linear), destroyedHandles)

            // Asset residency and byte accounting must be fully reset.
            assertEquals(0L, coordinator.textureBytesUsed)
            assertNull(coordinator.peekResident(assetId1, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekResident(assetId1, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(assetId2, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(assetId1))
            assertFalse(coordinator.isResidentFull(assetId1, TextureColorSpace.LINEAR))
            assertFalse(coordinator.isResidentFull(assetId1, TextureColorSpace.SRGB))
            assertFalse(coordinator.isResidentFull(assetId2))

            // Queued pre-flush uploads must be cleared.
            coordinator.beginFrameBudget()
            assertTrue(coordinator.drainPriorityQueueAndCollectUploaded().isEmpty())
            assertNull(coordinator.peekResident(queuedId))

            // Active media textures must stay intact.
            assertSame(mediaHandle, coordinator.peekResident(mediaId))
            assertTrue(coordinator.isResidentFull(mediaId))
            assertEquals(expectedMediaBytes, coordinator.mediaTextureBytesUsed)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `queuedHints pruned after full resolution upload via local queue and shared pool`() {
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

            val idShared = UUID.randomUUID()
            val idLocal = UUID.randomUUID()
            pool.putTexture(idShared, sampleTexture(16, isPreviewMip = false))
            pool.putTexture(idLocal, sampleTexture(16, isPreviewMip = false))

            coordinator.enqueuePriorityLocal(
                id = idShared,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 1f,
                targetMaxDimension = 16,
                highPriority = true,
                colorSpace = TextureColorSpace.SRGB,
                allowCompactRgb565 = false,
            )
            pool.enqueueReadyForGpuIfPooled(idShared, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 1f, highPriority = true)

            coordinator.enqueuePriorityLocal(
                id = idLocal,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 16,
                highPriority = false,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
            )

            assertTrue(coordinator.hasQueuedHints(idShared))
            assertTrue(coordinator.hasQueuedHints(idLocal))

            coordinator.beginFrameBudget()
            val uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
            assertEquals(setOf(idShared, idLocal), uploaded)
            assertTrue(coordinator.isResidentFull(idShared, TextureColorSpace.SRGB))
            assertTrue(coordinator.isResidentFull(idLocal, TextureColorSpace.LINEAR))
            assertFalse("Completed shared upload must prune queuedHints", coordinator.hasQueuedHints(idShared))
            assertFalse("Completed local queue upload must prune queuedHints", coordinator.hasQueuedHints(idLocal))
            assertEquals(0, coordinator.queuedHintCount)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `queuedHints retained while deferred or awaiting preview promotion preserving RGB565 restriction`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val recordedAllowRgb565 = ArrayList<Pair<UUID, Boolean>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        recordedAllowRgb565 += id to allowCompactRgb565
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 1,
                    clockNs = { 1_000_000L },
                    maxUploadTimeBudgetNs = 0L,
                )

            val idFirst = UUID.randomUUID()
            val idRestricted = UUID.randomUUID()
            pool.putTexture(idFirst, sampleTexture(16, isPreviewMip = false))
            pool.putTexture(idRestricted, sampleTexture(8, isPreviewMip = true))

            coordinator.enqueuePriorityLocal(
                id = idFirst,
                priorityTier = PriorityTextureLoadQueue.TIER_SELF_AVATAR,
                distanceSq = 1f,
                targetMaxDimension = 16,
                highPriority = true,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = true,
            )
            coordinator.enqueuePriorityLocal(
                id = idRestricted,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 32,
                highPriority = false,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
            )
            pool.enqueueReadyForGpuIfPooled(idFirst, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 1f, highPriority = true)
            pool.enqueueReadyForGpuIfPooled(idRestricted, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, highPriority = false)

            // Frame 1: idFirst uploads full-res and is pruned; idRestricted is deferred by budget and keeps its hint.
            coordinator.beginFrameBudget()
            assertEquals(setOf(idFirst), coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8))
            assertFalse(coordinator.hasQueuedHints(idFirst))
            assertTrue("Deferred upload must retain queuedHints", coordinator.hasQueuedHints(idRestricted))

            // Frame 2: idRestricted uploads preview mip with allowCompactRgb565=false; hint must stay until full-res promotion.
            coordinator.beginFrameBudget()
            assertEquals(setOf(idRestricted), coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8))
            assertTrue("Preview mip awaiting promotion must retain queuedHints", coordinator.hasQueuedHints(idRestricted))
            assertFalse(coordinator.isResidentFull(idRestricted, TextureColorSpace.LINEAR))
            assertEquals(false, recordedAllowRgb565.last { it.first == idRestricted }.second)

            // Frame 3: full-res texture arrives; promotion must still receive allowCompactRgb565=false and then prune hints.
            pool.putTexture(idRestricted, sampleTexture(32, isPreviewMip = false))
            pool.enqueueReadyForGpuIfPooled(idRestricted, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, highPriority = false)
            coordinator.beginFrameBudget()
            assertEquals(setOf(idRestricted), coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8))
            assertTrue(coordinator.isResidentFull(idRestricted, TextureColorSpace.LINEAR))
            assertEquals(false, recordedAllowRgb565.last { it.first == idRestricted }.second)
            assertFalse("Full-res promotion must prune queuedHints", coordinator.hasQueuedHints(idRestricted))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `queuedHints removed on eviction only when no resident variant remains`() {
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

            val previewData = sampleTexture(16, isPreviewMip = true)
            val fullData = sampleTexture(16, isPreviewMip = false)
            val oneTexBytes = TextureEviction.gpuBytes(previewData)
            coordinator.budgetBytes = oneTexBytes * 2L

            val idTarget = UUID.randomUUID()
            val idEvictor1 = UUID.randomUUID()
            val idEvictor2 = UUID.randomUUID()
            pool.putTexture(idTarget, previewData)
            pool.putTexture(idEvictor1, fullData)
            pool.putTexture(idEvictor2, fullData)

            // Queue hints for both SRGB and LINEAR variants on idTarget and upload preview mips in separate frames.
            coordinator.enqueuePriorityLocal(
                id = idTarget,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 1f,
                targetMaxDimension = 16,
                highPriority = false,
                colorSpace = TextureColorSpace.SRGB,
                allowCompactRgb565 = false,
            )
            coordinator.enqueuePriorityLocal(
                id = idTarget,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 1f,
                targetMaxDimension = 16,
                highPriority = false,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
            )

            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idTarget, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false))
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idTarget, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false))
            assertTrue(coordinator.hasQueuedHints(idTarget))

            // Frame 3: evict SRGB variant while LINEAR remains resident -> queuedHints must stay.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idEvictor1))
            assertNull(coordinator.peekResident(idTarget, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(idTarget, TextureColorSpace.LINEAR))
            assertTrue("queuedHints must remain while another variant is still resident", coordinator.hasQueuedHints(idTarget))

            // Frame 4: evict LINEAR variant -> no resident variant remains, so queuedHints must be removed.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(idEvictor2))
            assertNull(coordinator.peekResident(idTarget, TextureColorSpace.LINEAR))
            assertFalse("Evicting the last resident variant must remove queuedHints", coordinator.hasQueuedHints(idTarget))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `trimMemory evicts GPU textures to tiered budget fractions and prunes stale media`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowMs = 10_000L
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    clockMs = { nowMs },
                )

            val texData = sampleTexture(16)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            coordinator.budgetBytes = oneTexBytes * 4L

            val ids = List(4) { UUID.randomUUID() }
            for (id in ids) {
                pool.putTexture(id, texData)
                coordinator.beginFrameBudget()
                assertNotNull(coordinator.get(id))
            }
            assertEquals(oneTexBytes * 4L, coordinator.textureBytesUsed)

            // Add a media texture and advance clock past MAX_INACTIVE_MS so it becomes stale.
            val staleMediaId = UUID.randomUUID()
            assertTrue(coordinator.updateMediaFrame(staleMediaId, mediaFrame(8, 8), 0xFF000000.toInt(), clearFirst = true))
            assertTrue(coordinator.mediaTextureBytesUsed > 0L)
            nowMs += ObjectMediaPlayback.MAX_INACTIVE_MS + 1_000L

            // MODERATE (75% of 4 textures = 3 textures): evicts 1 oldest texture and prunes stale media.
            coordinator.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = true)
            assertEquals(oneTexBytes * 3L, coordinator.textureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "evicted" && it.id == ids[0] })
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == staleMediaId })

            // NORMAL (50% of 4 textures = 2 textures): evicts 1 more oldest texture.
            coordinator.trimMemory(MemoryTrimTier.NORMAL, protectActiveFrame = true)
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "evicted" && it.id == ids[1] })

            // AGGRESSIVE while foregrounded (protectActiveFrame = true):
            // ids[2] is still in usedLastFrame and ids[3] is in usedThisFrame, so both survive.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals(oneTexBytes * 2L, coordinator.textureBytesUsed)
            assertNotNull(coordinator.peekResident(ids[2]))
            assertNotNull(coordinator.peekResident(ids[3]))

            // Advance one frame: ids[3] moves into usedLastFrame and stays protected; ids[2] is evicted.
            coordinator.beginFrameBudget()
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertEquals(oneTexBytes, coordinator.textureBytesUsed)
            assertEquals(1, backend.destroyEvents.count { it.kind == "evicted" && it.id == ids[2] })
            assertNotNull(coordinator.peekResident(ids[3]))

            // AGGRESSIVE while stopped/backgrounded (protectActiveFrame = false): evicts all textures + fresh media.
            val freshMediaId = UUID.randomUUID()
            assertTrue(coordinator.updateMediaFrame(freshMediaId, mediaFrame(8, 8), 0xFF000000.toInt(), clearFirst = true))
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertEquals(0L, coordinator.textureBytesUsed)
            assertEquals(0L, coordinator.mediaTextureBytesUsed)
            assertEquals(4, backend.destroyEvents.count { it.kind == "evicted" })
            assertEquals(1, backend.destroyEvents.count { it.kind == "pruned_media" && it.id == freshMediaId })
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `warmReadyPrefetches uploads into hinted color spaces and respects PBR non-RGB565 restriction`() {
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
                    maxPreloadUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                )

            val idLit = UUID.randomUUID()
            val idFullbright = UUID.randomUUID()
            val idNormal = UUID.randomUUID()
            val idDualRole = UUID.randomUUID()
            val previewData = sampleTexture(16, isPreviewMip = true)
            for (id in listOf(idLit, idFullbright, idNormal, idDualRole)) {
                val _ = pool.putTexture(id, previewData)
            }

            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idLit,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 1f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.SRGB_COLOR,
                ),
            )
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idFullbright,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 2f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.LINEAR_COLOR,
                ),
            )
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idNormal,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 3f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.LINEAR_DATA,
                ),
            )
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idDualRole,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 4f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.SRGB_COLOR.merge(PredictiveTextureUsageHint.LINEAR_DATA),
                ),
            )

            coordinator.beginFrameBudget()
            assertEquals(4, coordinator.warmReadyPrefetches(maxItems = 8))

            // Lit texture warmed only in SRGB with RGB565 allowed (no orphaned LINEAR copy).
            assertNotNull(coordinator.peekResident(idLit, TextureColorSpace.SRGB))
            assertNull(coordinator.peekResident(idLit, TextureColorSpace.LINEAR))
            assertEquals(listOf(Triple(idLit, TextureColorSpace.SRGB, true)), uploads.filter { it.first == idLit })

            // Fullbright texture warmed only in LINEAR with RGB565 allowed.
            assertNotNull(coordinator.peekResident(idFullbright, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekResident(idFullbright, TextureColorSpace.SRGB))
            assertEquals(listOf(Triple(idFullbright, TextureColorSpace.LINEAR, true)), uploads.filter { it.first == idFullbright })

            // PBR normal/metallic-roughness warmed only in LINEAR with compact RGB565 disabled.
            assertNotNull(coordinator.peekResident(idNormal, TextureColorSpace.LINEAR))
            assertNull(coordinator.peekResident(idNormal, TextureColorSpace.SRGB))
            assertEquals(listOf(Triple(idNormal, TextureColorSpace.LINEAR, false)), uploads.filter { it.first == idNormal })

            // Dual-role texture warmed in both SRGB and non-RGB565 LINEAR from a single pooled entry.
            assertNotNull(coordinator.peekResident(idDualRole, TextureColorSpace.SRGB))
            assertNotNull(coordinator.peekResident(idDualRole, TextureColorSpace.LINEAR))
            assertEquals(
                listOf(
                    Triple(idDualRole, TextureColorSpace.SRGB, true),
                    Triple(idDualRole, TextureColorSpace.LINEAR, false),
                ),
                uploads.filter { it.first == idDualRole },
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `small full-resolution prefetched lit texture hits SRGB get on first viewport access without redundant decode`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val httpRequests = AtomicInteger(0)
            val countingHttp =
                object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        httpRequests.incrementAndGet()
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
            val fetcher = TextureFetcher(countingHttp, scope, { "https://sim.test/GetTexture" })
            val uploadCalls = AtomicInteger(0)
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploadCalls.incrementAndGet()
                        // Mirror GpuTextures.uploadTexture RAM eviction once full-res upload completes.
                        if (!data.isPreviewMip) {
                            val _ = pool.consumeAfterGpuUpload(id)
                        }
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val coordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    maxPreloadUploadsPerFrame = 4,
                    clockNs = { 1_000_000L },
                )

            val smallLitId = UUID.randomUUID()
            // Small textures decode at full resolution (isPreviewMip = false) for the active cap.
            val _ = pool.putTexture(
                smallLitId,
                sampleTexture(32, isPreviewMip = false, targetMaxDimension = fetcher.maxDimension),
            )
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = smallLitId,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 1f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.SRGB_COLOR,
                ),
            )

            coordinator.beginFrameBudget()
            assertEquals(1, coordinator.warmReadyPrefetches(maxItems = 2))
            assertEquals("Expected single GPU upload in SRGB", 1, uploadCalls.get())
            assertNull("RAM copy should be evicted after full-res GPU upload", pool.peekTexture(smallLitId))
            assertTrue(coordinator.isResidentFull(smallLitId, TextureColorSpace.SRGB))
            assertNull("No orphaned LINEAR variant should be uploaded", coordinator.peekResident(smallLitId, TextureColorSpace.LINEAR))
            assertFalse("Completed full-res prefetch hint must be pruned", coordinator.hasQueuedHints(smallLitId))

            // Viewport entry queries SRGB: must hit immediately without re-decoding or re-uploading.
            coordinator.beginFrameBudget()
            val handle = coordinator.get(smallLitId, colorSpace = TextureColorSpace.SRGB)
            assertNotNull("First viewport SRGB access must hit prefetched GPU texture", handle)
            assertEquals("No second GPU upload may occur on viewport entry", 1, uploadCalls.get())
            assertEquals("No redundant HTTP/decode request may occur", 0, httpRequests.get())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun `forceLinearColorSpace normalizes all propagated prefetch hints to LINEAR for OpenGL ES`() {
        val scope = sharedTextureCoordinatorScope()
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val uploads = ArrayList<Pair<UUID, TextureColorSpace>>()
            val backend =
                object : FakeBackend() {
                    override fun upload(
                        id: UUID,
                        data: TextureData,
                        entry: SharedTextureEntry?,
                        colorSpace: TextureColorSpace,
                        allowCompactRgb565: Boolean,
                    ): FakeHandle {
                        uploads += id to colorSpace
                        return super.upload(id, data, entry, colorSpace, allowCompactRgb565)
                    }
                }
            val glesCoordinator =
                SharedTextureCacheCoordinator(
                    fetcher = fetcher,
                    sharedPool = pool,
                    backend = backend,
                    maxUploadsPerFrame = 8,
                    maxPreloadUploadsPerFrame = 8,
                    clockNs = { 1_000_000L },
                    forceLinearColorSpace = true,
                )

            val idSrgb = UUID.randomUUID()
            val idDual = UUID.randomUUID()
            val idFallbackWarm = UUID.randomUUID()
            val fullData = sampleTexture(16, isPreviewMip = false)
            val previewData = sampleTexture(16, isPreviewMip = true)
            val _ = pool.putTexture(idSrgb, fullData)
            val _ = pool.putTexture(idDual, fullData)
            val _ = pool.putTexture(idFallbackWarm, previewData)

            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idSrgb,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 1f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.SRGB_COLOR,
                ),
            )
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = idDual,
                    priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
                    distanceSq = 2f,
                    highPriority = false,
                    usageHint = PredictiveTextureUsageHint.SRGB_COLOR.merge(PredictiveTextureUsageHint.LINEAR_DATA),
                ),
            )

            glesCoordinator.beginFrameBudget()
            assertEquals(2, glesCoordinator.warmReadyPrefetches(maxItems = 4))
            assertTrue(glesCoordinator.warmPreviewMip(idFallbackWarm, PredictiveTextureUsageHint.SRGB_COLOR))

            // Every single upload on GLES must use LINEAR (single-key residency).
            assertEquals(3, uploads.size)
            assertTrue("All GLES uploads must target LINEAR", uploads.all { it.second == TextureColorSpace.LINEAR })
            assertNotNull(glesCoordinator.peekResident(idSrgb, TextureColorSpace.LINEAR))
            assertNotNull(glesCoordinator.peekResident(idDual, TextureColorSpace.LINEAR))
            assertNotNull(glesCoordinator.peekResident(idFallbackWarm, TextureColorSpace.LINEAR))
            assertFalse("Completed GLES full-res hints must be pruned", glesCoordinator.hasQueuedHints(idSrgb))
            assertFalse("Completed GLES dual hints must be pruned", glesCoordinator.hasQueuedHints(idDual))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}

internal fun sharedTextureCoordinatorScope(): CoroutineScope =
    CoroutineScope(SupervisorJob() + Dispatchers.Default)
