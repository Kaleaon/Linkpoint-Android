package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic JVM benchmark for [SharedTextureCacheCoordinator] covering per-frame priority
 * upload draining with VRAM-bounded LRU eviction and steady-state resident cache lookups/touches.
 */
class SharedTextureCacheCoordinatorBenchmarkTest {

    private data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int = maxOf(width, height),
        val backingRgba: ByteArray? = null,
    )

    private class FakeBackend : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        var evictedCount = 0
            private set
        var uploadedMediaBytes = 0L
            private set

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.RGBA8

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeHandle = FakeHandle(
            handleId = nextId.getAndIncrement(),
            isPreview = data.isPreviewMip,
            width = data.width,
            height = data.height,
            targetMaxDimension = data.targetMaxDimension,
        )

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeHandle = FakeHandle(
            handleId = nextId.getAndIncrement(),
            isPreview = false,
            width = width,
            height = height,
            backingRgba = ByteArray(width * height * 4),
        )

        override fun uploadMediaSubRect(texture: FakeHandle, frame: MediaFrame) {
            val dst = texture.backingRgba ?: return
            val dstRowBytes = texture.width * 4
            val srcRowBytes = frame.dirtyWidth * 4
            if (frame.dirtyX == 0 && frame.dirtyY == 0 && frame.dirtyWidth == texture.width && frame.dirtyHeight == texture.height) {
                System.arraycopy(frame.rgba, 0, dst, 0, minOf(frame.rgba.size, dst.size))
                uploadedMediaBytes += frame.rgba.size.toLong()
                return
            }
            for (row in 0 until frame.dirtyHeight) {
                val srcOffset = row * srcRowBytes
                val dstOffset = ((frame.dirtyY + row) * dstRowBytes) + (frame.dirtyX * 4)
                if (dstOffset + srcRowBytes <= dst.size && srcOffset + srcRowBytes <= frame.rgba.size) {
                    System.arraycopy(frame.rgba, srcOffset, dst, dstOffset, srcRowBytes)
                    uploadedMediaBytes += srcRowBytes.toLong()
                }
            }
        }

        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeHandle, replacement: FakeHandle) = Unit

        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeHandle) = Unit

        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeHandle) {
            evictedCount++
        }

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

    private fun sampleTexture(size: Int): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = false,
        levels = listOf(ByteArray(size * size * 4) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = size,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    @Test
    fun benchmarkUploadDrainEvictionAndResidentLookup() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val textureCount = 256
            val textureIds = Array(textureCount) { idx -> UUID(0x7E00L, idx.toLong() + 1L) }
            val sharedData = sampleTexture(64)
            val perTexBytes = TextureEviction.gpuBytes(sharedData)
            for (id in textureIds) {
                pool.putTexture(id, sharedData)
            }

            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            var nowMs = 1_000L

            fun createCoordinator(budgetBytes: Long): SharedTextureCacheCoordinator<FakeHandle> = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                maxPreloadUploadsPerFrame = 16,
                maxUploadBytesPerFrame = 64L * 1024L * 1024L,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = budgetBytes,
            )

            // Steady-state resident coordinator for lookup/touch benchmark.
            val residentCoordinator = createCoordinator(budgetBytes = perTexBytes * textureCount * 2L)
            residentCoordinator.beginFrameBudget()
            for (i in 0 until textureCount) {
                val id = textureIds[i]
                residentCoordinator.enqueuePriorityLocal(
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = (i + 1).toFloat(),
                    targetMaxDimension = 64,
                    highPriority = false,
                    colorSpace = TextureColorSpace.SRGB,
                )
            }
            repeat(textureCount / 64 + 1) {
                nowNs += 16_000_000L
                residentCoordinator.beginFrameBudget()
                val _ = residentCoordinator.drainPriorityQueueAndCollectUploaded(maxItems = 64)
            }

            fun runUploadAndEvictCycle(blackhole: BenchmarkBlackhole): Int {
                // Budget holds half of the textures so enforceBudget() exercises LRU eviction.
                val coord = createCoordinator(budgetBytes = perTexBytes * (textureCount / 2))
                var uploadedTotal = 0
                for (i in 0 until textureCount) {
                    val id = textureIds[i]
                    val cs = if (i % 3 == 0) TextureColorSpace.LINEAR else TextureColorSpace.SRGB
                    coord.enqueuePriorityLocal(
                        id = id,
                        priorityTier = if (i < 16) PriorityTextureLoadQueue.TIER_SELF_AVATAR else PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                        distanceSq = (i + 1).toFloat(),
                        targetMaxDimension = 64,
                        highPriority = i < 16,
                        colorSpace = cs,
                    )
                }
                repeat(4) {
                    nowNs += 16_000_000L
                    nowMs += 16L
                    coord.beginFrameBudget()
                    val uploaded = coord.drainPriorityQueueAndCollectUploaded(maxItems = 64)
                    uploadedTotal += uploaded.size
                    coord.enforceBudget()
                }
                blackhole.consume(uploadedTotal)
                blackhole.consume(coord.gpuTextureEvictions)
                return uploadedTotal
            }

            fun runResidentLookupBatch(blackhole: BenchmarkBlackhole): Int {
                var hits = 0
                nowNs += 16_000_000L
                residentCoordinator.beginFrameBudget()
                for (i in 0 until 1_000) {
                    val id = textureIds[i % textureCount]
                    val handle = residentCoordinator.peekResident(id, colorSpace = TextureColorSpace.SRGB)
                    if (handle != null) {
                        residentCoordinator.touch(id)
                        hits++
                        blackhole.consume(handle.handleId)
                    }
                }
                return hits
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            val warmupRounds = 60
            repeat(warmupRounds) {
                val _ = runUploadAndEvictCycle(blackhole)
            }

            val samples = 40
            val uploadBatch = 8
            val lookupBatch = 30
            val uploadSamplesNs = LongArray(samples)
            val lookupSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                repeat(uploadBatch) {
                    val uploaded = runUploadAndEvictCycle(blackhole)
                    blackhole.consume(uploaded)
                }
                uploadSamplesNs[s] = (System.nanoTime() - t0) / uploadBatch
            }

            repeat(warmupRounds) {
                val _ = runResidentLookupBatch(blackhole)
            }

            for (s in 0 until samples) {
                val t1 = System.nanoTime()
                repeat(lookupBatch) {
                    val hits = runResidentLookupBatch(blackhole)
                    blackhole.consume(hits)
                }
                lookupSamplesNs[s] = (System.nanoTime() - t1) / lookupBatch
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected evictions during upload/evict benchmark", backend.evictedCount > 0)
            assertTrue("Expected blackhole to consume texture cache results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "upload_drain_and_eviction_256_textures",
                samplesNanos = uploadSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "resident_lookup_and_touch_1000_hits",
                samplesNanos = lookupSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun benchmarkMediaFrameUploads() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp(), scope, { null })
            val backend = FakeBackend()
            var nowNs = 1_000_000L
            var nowMs = 1_000L
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 64,
                maxPreloadUploadsPerFrame = 16,
                maxUploadBytesPerFrame = 64L * 1024L * 1024L,
                clockMs = { nowMs },
                clockNs = { nowNs },
                maxUploadTimeBudgetNs = 0L,
                initialBudgetBytes = 64L * 1024L * 1024L,
            )

            val mediaId = UUID(0x7E01L, 42L)
            val width = 512
            val height = 288
            val fullPixels = ByteArray(width * height * 4) { idx -> (idx and 0xFF).toByte() }
            val fullFrame = MediaFrame(
                textureWidth = width,
                textureHeight = height,
                dirtyX = 0,
                dirtyY = 0,
                dirtyWidth = width,
                dirtyHeight = height,
                rgba = fullPixels,
            )
            // Initial creation outside measured loop.
            assertTrue(
                coordinator.updateMediaFrame(
                    id = mediaId,
                    frameData = fullFrame,
                    backgroundColorArgb = 0xFF000000.toInt(),
                    clearFirst = true,
                ),
            )

            fun runMediaUploadBatch(blackhole: BenchmarkBlackhole): Long {
                var uploaded = 0L
                repeat(8) { frameIdx ->
                    nowNs += 16_000_000L
                    nowMs += 16L
                    fullPixels[0] = (frameIdx and 0xFF).toByte()
                    val ok = coordinator.updateMediaFrame(
                        id = mediaId,
                        frameData = fullFrame,
                        backgroundColorArgb = 0xFF000000.toInt(),
                        clearFirst = false,
                    )
                    if (ok) uploaded += fullPixels.size.toLong()
                }
                val handle = coordinator.peekResident(mediaId, colorSpace = TextureColorSpace.SRGB)
                blackhole.consume(uploaded)
                blackhole.consume(handle?.backingRgba?.get(0)?.toInt() ?: 0)
                return uploaded
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            repeat(30) {
                val _ = runMediaUploadBatch(blackhole)
            }

            val samples = 40
            val batch = 4
            val mediaSamplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                repeat(batch) {
                    val bytes = runMediaUploadBatch(blackhole)
                    blackhole.consume(bytes)
                }
                mediaSamplesNs[s] = (System.nanoTime() - t0) / batch
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected non-stubbed media uploads to copy bytes", backend.uploadedMediaBytes > 0L)
            assertTrue("Expected blackhole to consume media upload results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            BenchmarkReporter.recordNanos(
                suite = "SharedTextureCacheCoordinatorBenchmarkTest",
                metric = "update_media_frame_512x288_8_frames",
                samplesNanos = mediaSamplesNs,
                unit = "ms",
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }
}
