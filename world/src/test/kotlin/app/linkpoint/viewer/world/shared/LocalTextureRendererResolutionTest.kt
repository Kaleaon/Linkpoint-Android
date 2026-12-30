package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Verifies that [SharedTextureCacheCoordinator] (which backs both Filament [app.linkpoint.viewer.world.GpuTextures]
 * and GLES [app.linkpoint.viewer.world.gles.GlesTextureCache]) resolves synthetic Local Texture UUIDs
 * directly from [LocalTextureRegistry] with zero network requests and evicts GPU handles cleanly
 * on removal or session clear.
 */
class LocalTextureRendererResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class FakeGpuHandle(
        val id: Int,
        val width: Int,
        val height: Int,
    )

    private class RecordingBackend(
        private val supportedFormats: Set<TexturePixelFormat> = setOf(TexturePixelFormat.RGBA8),
    ) : TextureCacheBackend<FakeGpuHandle> {
        private val nextId = AtomicInteger(1)
        val uploadedIds = mutableListOf<UUID>()
        val uploadedFormats = mutableListOf<TexturePixelFormat>()
        val evictedIds = mutableListOf<UUID>()

        override fun isPreviewMip(texture: FakeGpuHandle): Boolean = false

        override fun targetMaxDimension(texture: FakeGpuHandle): Int = maxOf(texture.width, texture.height)

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format in supportedFormats

        override fun isValid(texture: FakeGpuHandle): Boolean = texture.id != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeGpuHandle {
            val _ = uploadedIds.add(id)
            val _ = uploadedFormats.add(data.pixelFormat)
            return FakeGpuHandle(nextId.getAndIncrement(), data.width, data.height)
        }

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeGpuHandle = FakeGpuHandle(nextId.getAndIncrement(), width, height)

        override fun uploadMediaSubRect(texture: FakeGpuHandle, frame: MediaFrame) = Unit

        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGpuHandle, replacement: FakeGpuHandle) = Unit

        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGpuHandle, replacement: FakeGpuHandle) = Unit

        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGpuHandle) = Unit

        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGpuHandle) {
            evictedIds += id
        }

        override fun destroyOnTeardown(texture: FakeGpuHandle) = Unit
    }

    @Test
    fun resolvesLocalTextureWithoutNetworkCallsAndEvictsCleanly() {
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        val registry = LocalTextureRegistry()
        try {
            val (localEntry, _) = registry.register(
                displayName = "Brick Wall",
                width = 64,
                height = 64,
                rgbaBottomUp = ByteArray(64 * 64 * 4) { 0x60 },
                hasAlpha = false,
                pngBytes = byteArrayOf(1, 2, 3, 4),
            )
            val serverTextureId = UUID.randomUUID()

            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/get_texture" },
                localTextureResolver = registry::resolveTextureData,
            )
            // Seed a regular server texture in the shared pool for contrast.
            pool.putTexture(
                serverTextureId,
                TextureData(
                    width = 32,
                    height = 32,
                    hasAlpha = false,
                    levels = listOf(ByteArray(32 * 32 * 4) { 0x44 }),
                    isFullyTransparent = false,
                ),
            )
            pool.enqueueReadyForGpuIfPooled(
                serverTextureId,
                PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                4f,
                highPriority = true,
            )

            val backend = RecordingBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 4,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            coordinator.beginFrameBudget()
            val _ = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 4)
            val localHandle = coordinator.get(localEntry.id)
            // Pin the request to the seeded 32px dimension: a default-target get()
            // legitimately queues a higher-resolution upgrade fetch for the server
            // texture, whose HTTP call would race the zero-HTTP assertion below.
            val serverHandle = coordinator.get(serverTextureId, targetMaxDimension = 32)

            assertNotNull("Synthetic Local Texture must resolve to a GPU handle", localHandle)
            assertEquals(64, localHandle!!.width)
            assertEquals(64, localHandle.height)
            assertNotNull("Server texture must resolve to a GPU handle", serverHandle)
            assertEquals("Zero HTTP calls should be made for local textures", 0, httpCalls.get())
            assertTrue(localEntry.id in backend.uploadedIds)

            // Evicting all local textures must destroy the local GPU handle while preserving server textures.
            val evictedCount = coordinator.evictLocalTextures()
            assertEquals(1, evictedCount)
            assertTrue(localEntry.id in backend.evictedIds)
            assertTrue(serverTextureId !in backend.evictedIds)

            // After removing from registry, re-requesting the synthetic ID returns null with zero HTTP calls.
            val _ = registry.removeTexture(localEntry.id)
            coordinator.beginFrameBudget()
            assertNull(coordinator.get(localEntry.id))
            assertEquals(0, httpCalls.get())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun preparesCompressedLocalTextureAsynchronouslyRespectsUploadBudgetAndReuploadsWithoutRecompressing() = runBlocking {
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }
        }
        val compressCalls = AtomicInteger(0)
        val compressThread = AtomicReference<Thread?>(null)
        val allowCompression = java.util.concurrent.CountDownLatch(1)
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            check(allowCompression.await(5L, java.util.concurrent.TimeUnit.SECONDS)) {
                "Timed out waiting to release local texture compression"
            }
            val _ = compressCalls.incrementAndGet()
            compressThread.set(Thread.currentThread())
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
        }
        val callerThread = Thread.currentThread()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        val registry = LocalTextureRegistry()
        try {
            val (localEntry, _) = registry.register(
                displayName = "Compressed Brick",
                width = 512,
                height = 512,
                rgbaBottomUp = ByteArray(512 * 512 * 4) { 0x55 },
                hasAlpha = false,
            )
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/get_texture" },
                maxDimension = 256,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                    alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
                ),
                blockCompressor = fakeCompressor,
                localTextureResolver = registry::resolveTextureData,
            )
            val backend = RecordingBackend(
                supportedFormats = setOf(TexturePixelFormat.RGBA8, TexturePixelFormat.ETC2_RGB8),
            )
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 1,
                maxUploadBytesPerFrame = 4L * 1024L * 1024L,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            // Frame 1: get() queues background prep and returns null without synchronous compression on render thread.
            coordinator.beginFrameBudget()
            assertNull(
                coordinator.get(
                    id = localEntry.id,
                    colorSpace = TextureColorSpace.SRGB,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertTrue(backend.uploadedIds.isEmpty())

            // Release and wait for background preparation to finish on Dispatchers.Default.
            allowCompression.countDown()
            withTimeout(5_000L) {
                scope.coroutineContext[Job]!!.children.toList().joinAll()
            }
            assertNotNull(fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR))
            assertEquals(1, compressCalls.get())
            assertNotEquals("Local compression must run off the render thread", callerThread, compressThread.get())
            assertEquals(0, httpCalls.get())

            // Frame 2: exhaust the 1-upload frame budget with a pooled texture, then verify local upload is deferred.
            val fillerTextureId = UUID.randomUUID()
            val _ = pool.putTexture(
                fillerTextureId,
                TextureData(
                    width = 16,
                    height = 16,
                    hasAlpha = false,
                    levels = listOf(ByteArray(16 * 16 * 4) { 0x33 }),
                    isFullyTransparent = false,
                ),
            )
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(fillerTextureId, targetMaxDimension = 16))
            assertNull(
                coordinator.get(
                    id = localEntry.id,
                    colorSpace = TextureColorSpace.SRGB,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertTrue(coordinator.uploadsDeferredThisFrame)
            assertTrue(localEntry.id !in backend.uploadedIds)

            // Frame 3: normal upload budget uploads the prepared ETC2 texture and retains prepared entry after release.
            coordinator.beginFrameBudget()
            val handle1 = coordinator.get(
                id = localEntry.id,
                colorSpace = TextureColorSpace.SRGB,
                usage = TextureUsage.SRGB_COLOR,
            )
            assertNotNull(handle1)
            assertEquals(256, handle1!!.width)
            assertEquals(256, handle1.height)
            assertEquals(TexturePixelFormat.ETC2_RGB8, backend.uploadedFormats.last())
            assertNotNull(
                "Prepared local texture must remain cached across post-upload release",
                fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR),
            )

            // Simulate GPU VRAM LRU eviction (not explicit removal).
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertTrue(localEntry.id in backend.evictedIds)

            // Frame 4: re-upload succeeds immediately from retained prepared cache without repeating compression.
            coordinator.beginFrameBudget()
            val handle2 = coordinator.get(
                id = localEntry.id,
                colorSpace = TextureColorSpace.SRGB,
                usage = TextureUsage.SRGB_COLOR,
            )
            assertNotNull(handle2)
            assertEquals(2, backend.uploadedIds.count { it == localEntry.id })
            assertEquals(1, compressCalls.get())
            assertEquals(0, httpCalls.get())

            // Explicit evictTexture removes both GPU handle and prepared local entry.
            assertTrue(coordinator.evictTexture(localEntry.id))
            assertNull(fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR))
            assertFalse(coordinator.evictTexture(localEntry.id))
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun localBomAppearanceRevisionInvalidatesRetainedGlesDrawCacheForStationaryCamera() {
        val scene = SceneStore()
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val identity = FloatArray(16)
        val avatarItem = GlesDrawItem(
            localId = 42L,
            mesh = "self_avatar",
            modelMatrix = identity,
            textureGlId = 7,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isTransparent = false,
        )

        val _ = cache.getOrRebuild(
            sceneVersion = scene.structuralVersion,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { listOf(avatarItem) }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(0L, cache.reuseHits)

        // Stationary camera with unchanged structuralVersion reuses cached draw buckets.
        val _ = cache.getOrRebuild(
            sceneVersion = scene.structuralVersion,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { listOf(avatarItem) }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)

        // Local BoM bind/clear/remove/trim/hot-reload signals notifyAppearanceRevision(),
        // advancing structuralVersion and forcing a full draw-item rebuild on the next frame.
        scene.notifyAppearanceRevision()
        val _ = cache.getOrRebuild(
            sceneVersion = scene.structuralVersion,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { listOf(avatarItem.copy(textureGlId = 8)) }
        assertEquals(2L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertTrue(cache.isTextureReferenced(8))
        assertFalse(cache.isTextureReferenced(7))
    }

    @Test
    fun hotReloadEvictingSameSyntheticUuidDestroysOldGpuHandleAndReuploadsUpdatedPixels() {
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        val registry = LocalTextureRegistry()
        try {
            val (initial, _) = registry.register(
                displayName = "BoM Skin",
                width = 32,
                height = 32,
                rgbaBottomUp = ByteArray(32 * 32 * 4) { 0x20 },
                hasAlpha = false,
                pngBytes = byteArrayOf(1),
            )
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/cap/get_texture" },
                localTextureResolver = registry::resolveTextureData,
            )
            val backend = RecordingBackend()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 4,
                clockNs = { 1_000_000L },
                maxUploadTimeBudgetNs = 0L,
            )

            coordinator.beginFrameBudget()
            val firstHandle = coordinator.get(initial.id)
            assertNotNull(firstHandle)
            assertEquals(32, firstHandle!!.width)
            assertEquals(1, backend.uploadedIds.count { it == initial.id })

            // In-place hot-reload preserves the synthetic UUID with new dimensions/pixels.
            val updated = registry.updatePixels(
                localTextureId = initial.id,
                width = 64,
                height = 64,
                rgbaBottomUp = ByteArray(64 * 64 * 4) { 0x70 },
                hasAlpha = true,
                pngBytes = byteArrayOf(2, 3),
            )
            assertNotNull(updated)
            assertEquals(initial.id, updated!!.first.id)

            // Evicting the synthetic UUID invokes destroyEvictedTexture (which triggers Filament
            // onBeforeDestroyTexture -> invalidateEvictedTexture for material rebinding).
            assertTrue(coordinator.evictTexture(initial.id))
            assertEquals(listOf(initial.id), backend.evictedIds)

            // Next frame re-uploads the updated pixels under the same UUID with a fresh GPU handle.
            coordinator.beginFrameBudget()
            val reloadedHandle = coordinator.get(initial.id)
            assertNotNull(reloadedHandle)
            assertNotEquals(firstHandle.id, reloadedHandle!!.id)
            assertEquals(64, reloadedHandle.width)
            assertEquals(64, reloadedHandle.height)
            assertEquals(2, backend.uploadedIds.count { it == initial.id })
            assertEquals(0, httpCalls.get())
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
