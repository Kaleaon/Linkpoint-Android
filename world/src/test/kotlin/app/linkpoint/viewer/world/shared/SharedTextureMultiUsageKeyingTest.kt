@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests verifying composite `(UUID, TextureUsage)` keying across [PriorityTextureLoadQueue],
 * [SharedRenderResourcePool], [SharedTextureStreamer], and [SharedTextureCacheCoordinator].
 */
class SharedTextureMultiUsageKeyingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class DirectExecutorService : AbstractExecutorService() {
        @Volatile
        private var shutDown = false

        override fun shutdown() {
            shutDown = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            shutDown = true
            return mutableListOf()
        }

        override fun isShutdown(): Boolean = shutDown

        override fun isTerminated(): Boolean = shutDown

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true

        override fun execute(command: Runnable) {
            if (!shutDown) command.run()
        }
    }

    private fun sampleTexture(
        dim: Int,
        usage: TextureUsage,
        fill: Byte = 0x55,
        isPreviewMip: Boolean = false,
        targetMaxDimension: Int = dim,
        pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
        isTopDown: Boolean = usage.isTangentNormalMap,
        hasAlpha: Boolean = false,
    ): TextureData {
        val bytes = ByteArray(pixelFormat.mipLevelBytes(dim, dim).toInt()) { fill }
        return TextureData(
            width = dim,
            height = dim,
            hasAlpha = hasAlpha,
            levels = listOf(bytes),
            isFullyTransparent = false,
            isPreviewMip = isPreviewMip,
            targetMaxDimension = targetMaxDimension,
            pixelFormat = pixelFormat,
            usage = usage,
            isTopDown = isTopDown,
        )
    }

    private fun rampJ2k(size: Int): ByteArray {
        val pixels = ByteArray(size * size * 3)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val lum = ((x * 255) / (size - 1).coerceAtLeast(1)).coerceIn(0, 255).toByte()
                val o = (y * size + x) * 3
                pixels[o] = lum
                pixels[o + 1] = lum
                pixels[o + 2] = lum
            }
        }
        return J2kEncoder.encodeCodestream(pixels, size, size, components = 3, levels = 2)
    }

    private fun countingHttp(bytes: ByteArray, getCount: AtomicInteger = AtomicInteger(0)): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val _ = getCount.incrementAndGet()
            return HttpResponse(200, bytes)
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

    private data class FakeGpuTex(
        val id: UUID,
        val usage: TextureUsage,
        val colorSpace: TextureColorSpace,
        val isPreview: Boolean,
        val dim: Int,
    )

    private class ConsumingFakeBackend(
        private val sharedPool: SharedRenderResourcePool,
        private val supportedFormats: Set<TexturePixelFormat> = setOf(
            TexturePixelFormat.RGBA8,
            TexturePixelFormat.RG8,
        ),
    ) : TextureCacheBackend<FakeGpuTex> {
        val uploads = CopyOnWriteArrayList<Pair<UUID, TextureUsage>>()

        override fun isPreviewMip(texture: FakeGpuTex): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeGpuTex): Int = texture.dim

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format in supportedFormats

        override fun estimateBytes(data: TextureData): Long = data.width.toLong() * data.height.toLong() * 4L

        override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeGpuTex = upload(
            id = id,
            data = data,
            entry = entry,
            colorSpace = TextureColorSpace.LINEAR,
            allowCompactRgb565 = true,
        )

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
            colorSpace: TextureColorSpace,
            allowCompactRgb565: Boolean,
        ): FakeGpuTex {
            val _ = uploads.add(id to data.usage)
            if (!data.isPreviewMip) {
                val _ = sharedPool.consumeAfterGpuUpload(id, data.usage)
            }
            return FakeGpuTex(
                id = id,
                usage = data.usage,
                colorSpace = colorSpace,
                isPreview = data.isPreviewMip,
                dim = data.targetMaxDimension,
            )
        }

        override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeGpuTex = FakeGpuTex(
            FaceAppearance.NULL_ID,
            TextureUsage.SRGB_COLOR,
            TextureColorSpace.SRGB,
            false,
            maxOf(width, height),
        )

        override fun uploadMediaSubRect(texture: FakeGpuTex, frame: MediaFrame) {}

        override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGpuTex, replacement: FakeGpuTex) {}

        override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGpuTex, replacement: FakeGpuTex) {}

        override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGpuTex) {}

        override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGpuTex) {}

        override fun destroyOnTeardown(texture: FakeGpuTex) {}
    }

    @Test
    fun priorityQueueDeduplicatesByUuidAndUsageAndRejectsSentinels() {
        val queue = PriorityTextureLoadQueue()
        val id = UUID.randomUUID()

        // Null and BoM sentinels fail closed for every usage.
        for (usage in TextureUsage.entries) {
            queue.enqueue(FaceAppearance.NULL_ID, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, 128, usage = usage)
            queue.enqueue(AvatarTextureSlots.BOM_HEAD, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 1f, 128, usage = usage)
        }
        assertEquals(0, queue.pendingCount)

        // Same UUID under SRGB_COLOR and LUMINANCE_BUMP_BRIGHTNESS coexist.
        queue.enqueue(id, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, 256, usage = TextureUsage.SRGB_COLOR)
        queue.enqueue(id, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, 128, usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)
        queue.enqueue(id, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 4f, 256, usage = TextureUsage.SRGB_COLOR)
        assertEquals(2, queue.pendingCount)

        // Usage-scoped removal removes only SRGB_COLOR, leaving LUMINANCE_BUMP_BRIGHTNESS queued.
        assertTrue(queue.remove(id, TextureUsage.SRGB_COLOR))
        assertFalse(queue.remove(id, TextureUsage.SRGB_COLOR))
        assertEquals(1, queue.pendingCount)
        val remaining = queue.pollNext()
        assertNotNull(remaining)
        assertEquals(id, remaining!!.id)
        assertEquals(TextureUsage.LUMINANCE_BUMP_BRIGHTNESS, remaining.usage)
        assertEquals(0, queue.pendingCount)

        // pollLowestPriority(excludeKey) only protects the excluded (id, usage) key.
        queue.enqueue(id, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 2f, 256, usage = TextureUsage.SRGB_COLOR)
        queue.enqueue(id, PriorityTextureLoadQueue.TIER_WORLD_DISTANT, 100f, 128, usage = TextureUsage.TANGENT_NORMAL)
        val victim = queue.pollLowestPriority(excludeKey = SharedTextureKey(id, TextureUsage.SRGB_COLOR))
        assertNotNull(victim)
        assertEquals(TextureUsage.TANGENT_NORMAL, victim!!.usage)
        assertEquals(1, queue.pendingCount)
    }

    @Test
    fun poolStoresMultiUsageEntriesSideBySideWithExactByteAccountingAndConsumptionIsolation() {
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 256 * 1024L,
            maxGeometryPoolBytes = 64 * 1024L,
            streamerWorkerExecutor = DirectExecutorService(),
        )
        try {
            val id = UUID.randomUUID()
            val srgb = sampleTexture(dim = 16, usage = TextureUsage.SRGB_COLOR, fill = 0x11)
            val bump = sampleTexture(dim = 16, usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS, fill = 0x22)
            val normal = sampleTexture(dim = 16, usage = TextureUsage.TANGENT_NORMAL, fill = 0x33)

            val srgbEntry = pool.putTexture(id, srgb)
            val bumpEntry = pool.putTexture(id, bump)
            val normalEntry = pool.putTexture(id, normal)

            assertEquals(3, pool.textureCount)
            val expectedTotal = srgbEntry.totalBytes + bumpEntry.totalBytes + normalEntry.totalBytes
            assertEquals(expectedTotal, pool.texturePoolBytes)
            assertSame(srgb, pool.peekTexture(id, TextureUsage.SRGB_COLOR)?.data)
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)?.data)
            assertSame(normal, pool.peekTexture(id, TextureUsage.TANGENT_NORMAL)?.data)

            // Preview mip for SRGB_COLOR must never downgrade full SRGB_COLOR or touch bump.
            val srgbPreview = sampleTexture(dim = 8, usage = TextureUsage.SRGB_COLOR, isPreviewMip = true)
            assertSame(srgbEntry, pool.putTexture(id, srgbPreview))
            assertEquals(expectedTotal, pool.texturePoolBytes)

            // Consuming SRGB_COLOR evicts ONLY SRGB_COLOR; bump and normal stay intact.
            assertTrue(pool.consumeAfterGpuUpload(id, TextureUsage.SRGB_COLOR))
            assertNull(pool.peekTexture(id, TextureUsage.SRGB_COLOR))
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)?.data)
            assertSame(normal, pool.peekTexture(id, TextureUsage.TANGENT_NORMAL)?.data)
            assertEquals(2, pool.textureCount)
            assertEquals(bumpEntry.totalBytes + normalEntry.totalBytes, pool.texturePoolBytes)

            // Usage-scoped removeTexture removes only normal.
            assertTrue(pool.removeTexture(id, TextureUsage.TANGENT_NORMAL))
            assertNull(pool.peekTexture(id, TextureUsage.TANGENT_NORMAL))
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)?.data)
            assertEquals(1, pool.textureCount)
            assertEquals(bumpEntry.totalBytes, pool.texturePoolBytes)

            // Usage-scoped reads fail closed on null and BoM sentinels.
            assertNull(pool.getTexture(FaceAppearance.NULL_ID, TextureUsage.SRGB_COLOR))
            assertNull(pool.peekTexture(AvatarTextureSlots.BOM_HEAD, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS))
            assertNull(pool.streamState(AvatarTextureSlots.BOM_UPPER, TextureUsage.TANGENT_NORMAL))
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun poolLruEvictionRespectsMaxTexturePoolBytesAcrossMultiUsageSameUuid() {
        val sample = sampleTexture(dim = 16, usage = TextureUsage.SRGB_COLOR)
        val singleEntryBytes = SharedRenderResourcePool.estimateTextureBytes(sample)
        // Budget fits one 16x16 entry plus a small margin, but NOT two.
        val budget = singleEntryBytes + 256L
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = budget,
            maxGeometryPoolBytes = 64 * 1024L,
            streamerWorkerExecutor = DirectExecutorService(),
        )
        try {
            val id = UUID.randomUUID()
            val srgb = sampleTexture(dim = 16, usage = TextureUsage.SRGB_COLOR, fill = 0x10)
            val bump = sampleTexture(dim = 16, usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS, fill = 0x20)

            val _ = pool.putTexture(id, srgb)
            assertEquals(1, pool.textureCount)
            assertEquals(singleEntryBytes, pool.texturePoolBytes)

            // Inserting the second usage for the same UUID must evict the older usage to stay <= budget.
            val _ = pool.putTexture(id, bump)
            assertEquals(1, pool.textureCount)
            assertEquals(singleEntryBytes, pool.texturePoolBytes)
            assertTrue(pool.texturePoolBytes <= pool.maxTexturePoolBytes)
            assertNull(pool.peekTexture(id, TextureUsage.SRGB_COLOR))
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)?.data)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun backendSwapPinRetainsBothUsagesForSameUuidAcrossConsumeAfterGpuUpload() {
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 256 * 1024L,
            maxGeometryPoolBytes = 64 * 1024L,
            streamerWorkerExecutor = DirectExecutorService(),
        )
        try {
            val id = UUID.randomUUID()
            val srgb = sampleTexture(dim = 16, usage = TextureUsage.SRGB_COLOR)
            val bump = sampleTexture(dim = 16, usage = TextureUsage.LUMINANCE_BUMP_DARKNESS)
            val _ = pool.putTexture(id, srgb)
            val _ = pool.putTexture(id, bump)

            pool.beginBackendSwapPin()
            assertFalse(pool.consumeAfterGpuUpload(id, TextureUsage.SRGB_COLOR))
            assertFalse(pool.consumeAfterGpuUpload(id, TextureUsage.LUMINANCE_BUMP_DARKNESS))
            assertSame(srgb, pool.peekTexture(id, TextureUsage.SRGB_COLOR)?.data)
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_DARKNESS)?.data)
            assertEquals(2, pool.textureCount)

            pool.endBackendSwapPin()
            assertTrue(pool.consumeAfterGpuUpload(id, TextureUsage.SRGB_COLOR))
            assertNull(pool.peekTexture(id, TextureUsage.SRGB_COLOR))
            assertSame(bump, pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_DARKNESS)?.data)
            assertEquals(1, pool.textureCount)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun streamerAndCoordinatorStreamAndUploadDiffuseAndLuminanceBumpConcurrentlyWithoutRedecoding() = runTest {
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 4 * 1024 * 1024L,
            maxGeometryPoolBytes = 64 * 1024L,
            streamerWorkerExecutor = DirectExecutorService(),
        )
        try {
            val j2k = rampJ2k(32)
            val httpGets = AtomicInteger(0)
            val fetcher = TextureFetcher(
                http = countingHttp(j2k, httpGets),
                scope = backgroundScope,
                capability = { "https://sim.test/GetTexture" },
                maxDimension = 64,
            )
            val id = UUID.randomUUID()
            val pooledUsages = CopyOnWriteArrayList<TextureUsage>()
            val bothPooled = CountDownLatch(2)
            pool.textureStreamer.onTexturePooled = { pooledId, entry ->
                if (pooledId == id) {
                    val _ = pooledUsages.add(entry.data.usage)
                    bothPooled.countDown()
                }
            }

            // Request both SRGB_COLOR and LUMINANCE_BUMP_BRIGHTNESS in the same frame.
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 32,
                    usage = TextureUsage.SRGB_COLOR,
                ),
            )
            assertNull(
                pool.requestTextureAsync(
                    fetcher = fetcher,
                    id = id,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 4f,
                    targetMaxDimension = 32,
                    usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
                ),
            )

            // Both tracks exist independently with zero usage overwrites.
            assertEquals(TextureStreamState.QUEUED, pool.streamState(id, TextureUsage.SRGB_COLOR))
            assertEquals(TextureStreamState.QUEUED, pool.streamState(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS))
            assertEquals(2, pool.stats().streamingQueued)
            assertEquals(2, pool.textureStreamer.streamTrackSnapshots().size)

            // Dispatch both streams and wait deterministically for both decodes to pool.
            assertEquals(2, pool.pumpAsyncStreams(fetcher, maxDispatches = 4))
            advanceUntilIdle()
            assertTrue("Both usages should finish decoding and pool", bothPooled.await(5, TimeUnit.SECONDS))

            assertEquals(
                setOf(TextureUsage.SRGB_COLOR, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS),
                pooledUsages.toSet(),
            )
            val srgbEntry = pool.peekTexture(id, TextureUsage.SRGB_COLOR)
            val bumpEntry = pool.peekTexture(id, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS)
            assertNotNull(srgbEntry)
            assertNotNull(bumpEntry)
            assertEquals(2, pool.textureCount)
            assertEquals(srgbEntry!!.totalBytes + bumpEntry!!.totalBytes, pool.texturePoolBytes)
            assertEquals(srgbEntry.totalBytes + bumpEntry.totalBytes, pool.textureStreamer.readyForGpuBytes)

            // Coordinate GPU upload through SharedTextureCacheCoordinator with a backend that calls
            // sharedPool.consumeAfterGpuUpload(id, data.usage) on each upload.
            val backend = ConsumingFakeBackend(pool)
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
            )
            try {
                coordinator.recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = true, usage = TextureUsage.SRGB_COLOR)
                coordinator.recordHint(
                    id,
                    TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
                )
                coordinator.beginFrameBudget()
                val uploadedIds = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 8)
                assertTrue(id in uploadedIds)

                // Both roles uploaded cleanly without evicting the other role mid-drain.
                assertEquals(
                    setOf(id to TextureUsage.SRGB_COLOR, id to TextureUsage.LUMINANCE_BUMP_BRIGHTNESS),
                    backend.uploads.toSet(),
                )
                assertEquals(2, backend.uploads.size)
                assertTrue(coordinator.isResidentFull(id, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR))
                assertTrue(
                    coordinator.isResidentFull(
                        id,
                        TextureColorSpace.LINEAR,
                        TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
                        allowCompactRgb565 = false,
                    ),
                )
                // Both CPU pool entries and ready-for-GPU bytes are cleanly consumed to zero.
                assertEquals(0, pool.textureCount)
                assertEquals(0L, pool.texturePoolBytes)
                assertEquals(0L, pool.textureStreamer.readyForGpuBytes)
            } finally {
                coordinator.destroy()
            }
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun coordinatorPreservesCompatibleNonNormalReuseAndStrictTangentNormalIsolation() = runTest {
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 256 * 1024L,
            maxGeometryPoolBytes = 64 * 1024L,
            streamerWorkerExecutor = DirectExecutorService(),
        )
        try {
            val fetcher = TextureFetcher(countingHttp(ByteArray(0)), backgroundScope, { null }, maxDimension = 64)
            val backend = ConsumingFakeBackend(pool)
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
            )
            try {
                // 1. Compatible non-normal RGBA8 fallback: pooled SRGB_COLOR can satisfy LINEAR_DATA
                //    when no exact LINEAR_DATA entry exists, while NEVER satisfying TANGENT_NORMAL.
                val id = UUID.randomUUID()
                val srgbRgba = sampleTexture(
                    dim = 16,
                    usage = TextureUsage.SRGB_COLOR,
                    pixelFormat = TexturePixelFormat.RGBA8,
                    isTopDown = false,
                )
                val _ = pool.putTexture(id, srgbRgba)
                coordinator.beginFrameBudget()

                // TANGENT_NORMAL must NOT reuse the pooled SRGB_COLOR entry.
                assertNull(
                    coordinator.get(
                        id = id,
                        colorSpace = TextureColorSpace.LINEAR,
                        allowCompactRgb565 = false,
                        usage = TextureUsage.TANGENT_NORMAL,
                    ),
                )
                assertNotNull("SRGB_COLOR entry must remain untouched after normal miss", pool.peekTexture(id, TextureUsage.SRGB_COLOR))

                // LINEAR_DATA CAN reuse the compatible uncompressed bottom-up RGBA8 SRGB_COLOR entry.
                val linearRes = coordinator.get(
                    id = id,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = TextureUsage.LINEAR_DATA,
                )
                assertNotNull(linearRes)

                // 2. Incompatible format purge removes only the offending usage, preserving sibling usage.
                val id2 = UUID.randomUUID()
                val astcSrgb = sampleTexture(
                    dim = 16,
                    usage = TextureUsage.SRGB_COLOR,
                    pixelFormat = TexturePixelFormat.ASTC_4X4,
                    isTopDown = true,
                )
                val rg8Normal = sampleTexture(
                    dim = 16,
                    usage = TextureUsage.TANGENT_NORMAL,
                    pixelFormat = TexturePixelFormat.RG8,
                    isTopDown = true,
                )
                val _ = pool.putTexture(id2, astcSrgb)
                val _ = pool.putTexture(id2, rg8Normal)

                // Backend does not support ASTC_4X4 -> purges ONLY (id2, SRGB_COLOR).
                assertNull(
                    coordinator.get(
                        id = id2,
                        colorSpace = TextureColorSpace.SRGB,
                        usage = TextureUsage.SRGB_COLOR,
                    ),
                )
                assertNull(pool.peekTexture(id2, TextureUsage.SRGB_COLOR))
                assertSame(rg8Normal, pool.peekTexture(id2, TextureUsage.TANGENT_NORMAL)?.data)
            } finally {
                coordinator.destroy()
            }
        } finally {
            pool.shutdown()
        }
    }
}
