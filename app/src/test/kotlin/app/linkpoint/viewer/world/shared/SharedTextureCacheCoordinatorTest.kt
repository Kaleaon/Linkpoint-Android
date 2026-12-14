package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.TextureUploadBudget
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
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class SharedTextureCacheCoordinatorTest {
    private data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
    )

    private data class DestroyEvent(
        val kind: String,
        val id: UUID?,
        val oldHandle: FakeHandle,
        val replacement: FakeHandle? = null,
    )

    private open class FakeBackend : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        var failNextUpload: Boolean = false
        var failNextMediaCreate: Boolean = false
        val destroyEvents = ArrayList<DestroyEvent>()
        val mediaSubRectUploads = ArrayList<Pair<FakeHandle, MediaFrame>>()

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeHandle {
            if (failNextUpload) {
                failNextUpload = false
                return FakeHandle(0, data.isPreviewMip, data.width, data.height)
            }
            return FakeHandle(nextId.getAndIncrement(), data.isPreviewMip, data.width, data.height)
        }

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeHandle {
            if (failNextMediaCreate) {
                failNextMediaCreate = false
                return FakeHandle(0, isPreview = false, width = width, height = height)
            }
            return FakeHandle(nextId.getAndIncrement(), isPreview = false, width = width, height = height)
        }

        override fun uploadMediaSubRect(
            texture: FakeHandle,
            frame: MediaFrame,
        ) {
            mediaSubRectUploads += texture to frame
        }

        override fun destroyPromotedPreview(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("promoted", id, oldTexture, replacement)
        }

        override fun destroyReplacedMedia(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("replaced_media", id, oldTexture, replacement)
        }

        override fun destroyPrunedMedia(
            id: UUID,
            oldTexture: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("pruned_media", id, oldTexture)
        }

        override fun destroyEvictedTexture(
            id: UUID,
            oldTexture: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("evicted", id, oldTexture)
        }

        override fun destroyOnTeardown(texture: FakeHandle) {
            destroyEvents += DestroyEvent("teardown", null, texture)
        }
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
    ): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = false,
        levels = listOf(ByteArray(size * size * 4) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = isPreviewMip,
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
    fun `upload budgeting defers excess textures and resets on beginFrameBudget`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
                        startLatch.await()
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
                            startLatch.await()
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
    fun `same uuid bound as srgb and linear stores separate handles without destroying live handle`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
    fun `live budget reduction evicts oldest eligible entries on next upload`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
}
