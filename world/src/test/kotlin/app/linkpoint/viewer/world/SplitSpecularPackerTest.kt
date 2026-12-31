package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesGpuMemoryBreakdown
import app.linkpoint.viewer.world.gles.GlesSplitSpecularCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.isDisallowedSplitSpecularTextureId
import app.linkpoint.viewer.world.shared.packSplitSpecularRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class SplitSpecularPackerTest {

    private fun solidRgba(
        width: Int,
        height: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int,
        isTopDown: Boolean = false,
    ): TextureData {
        val bytes = ByteArray(width * height * 4)
        var idx = 0
        while (idx < bytes.size) {
            bytes[idx] = r.toByte()
            bytes[idx + 1] = g.toByte()
            bytes[idx + 2] = b.toByte()
            bytes[idx + 3] = a.toByte()
            idx += 4
        }
        return TextureData(
            width = width,
            height = height,
            levels = listOf(bytes),
            hasAlpha = a < 255,
            isTopDown = isTopDown,
            pixelFormat = TexturePixelFormat.RGBA8,
        )
    }

    private fun horizontalGradientRgba(width: Int, height: Int): TextureData {
        val bytes = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                val v = if (x < width / 2) 40 else 220
                bytes[i] = v.toByte()
                bytes[i + 1] = (v / 2).toByte()
                bytes[i + 2] = (255 - v).toByte()
                bytes[i + 3] = v.toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            levels = listOf(bytes),
            hasAlpha = true,
            isTopDown = false,
            pixelFormat = TexturePixelFormat.RGBA8,
        )
    }

    @Test
    fun packSplitSpecularRgbaFastPathCombinesColorRgbAndFactorAlpha() {
        val color = solidRgba(4, 4, r = 200, g = 100, b = 50, a = 10)
        val factor = solidRgba(4, 4, r = 1, g = 2, b = 3, a = 180)
        val sharedXf = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 2f)

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = color,
                alphaData = factor,
                colorTransform = sharedXf,
                alphaTransform = sharedXf,
                maxDimension = 64,
            ),
        )
        assertFalse(packed.bakedTransforms)
        assertEquals(sharedXf, packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RGBA8, packed.data.pixelFormat)
        assertTrue(packed.data.levels.size >= 2)
        val px = packed.data.levels[0]
        assertEquals(200, px[0].toInt() and 0xFF)
        assertEquals(100, px[1].toInt() and 0xFF)
        assertEquals(50, px[2].toInt() and 0xFF)
        assertEquals(180, px[3].toInt() and 0xFF)
    }

    @Test
    fun packSplitSpecularRgbaResamplesMismatchedDimensionsAndClampsToMaxDimension() {
        val color = solidRgba(16, 8, r = 120, g = 60, b = 30, a = 255)
        val factor = solidRgba(4, 4, r = 0, g = 0, b = 0, a = 90)

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = color,
                alphaData = factor,
                colorTransform = TextureTransform(),
                alphaTransform = TextureTransform(),
                maxDimension = 8,
            ),
        )
        assertEquals(8, packed.data.width)
        assertEquals(4, packed.data.height)
        val px = packed.data.levels[0]
        assertEquals(120, px[0].toInt() and 0xFF)
        assertEquals(60, px[1].toInt() and 0xFF)
        assertEquals(30, px[2].toInt() and 0xFF)
        assertEquals(90, px[3].toInt() and 0xFF)
    }

    @Test
    fun packSplitSpecularRgbaBakesDistinctKhrTextureTransformsIntoOutput() {
        val color = horizontalGradientRgba(8, 8)
        val factor = horizontalGradientRgba(8, 8)
        val colorXf = TextureTransform(offsetU = 0f, offsetV = 0f, scaleU = 1f, scaleV = 1f)
        val alphaXf = TextureTransform(offsetU = 0.5f, offsetV = 0f, scaleU = 1f, scaleV = 1f)

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = color,
                alphaData = factor,
                colorTransform = colorXf,
                alphaTransform = alphaXf,
                maxDimension = 16,
            ),
        )
        assertTrue(packed.bakedTransforms)
        assertEquals(TextureTransform(), packed.outputTransform)
        // Left-side texel (u ~ 0.0625) samples color at u~0.0625 (40) and alpha shifted by +0.5 -> u~0.5625 (220).
        val px = packed.data.levels[0]
        val leftR = px[0].toInt() and 0xFF
        val leftA = px[3].toInt() and 0xFF
        assertTrue("Expected color R near 40, got $leftR", leftR in 35..50)
        assertTrue("Expected shifted alpha near 220, got $leftA", leftA in 210..225)
    }

    @Test
    fun resolveProgressiveSpecularHandlesAllChannelModesAndProgressiveSplitFallback() {
        val xfAlpha = TextureTransform(offsetU = 0.1f)
        val xfColor = TextureTransform(offsetU = 0.2f)
        val xfPacked = TextureTransform()

        // NONE
        val none = resolveProgressiveSpecular<String>(
            mode = SpecularChannelMode.NONE,
            specularTexture = "alpha",
            specularTransform = xfAlpha,
            specularColorTexture = "color",
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertNull(none.texture)
        assertEquals(0f, none.channelMask, 1e-6f)
        assertFalse(none.needsPacking)

        // ALPHA_ONLY zero-copy
        val alphaOnly = resolveProgressiveSpecular(
            mode = SpecularChannelMode.ALPHA_ONLY,
            specularTexture = "alpha",
            specularTransform = xfAlpha,
            specularColorTexture = null,
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("alpha", alphaOnly.texture)
        assertEquals(xfAlpha, alphaOnly.transform)
        assertEquals(1f, alphaOnly.channelMask, 1e-6f)
        assertFalse(alphaOnly.usingPackedRgba)
        assertFalse(alphaOnly.needsPacking)

        // RGB_ONLY zero-copy
        val rgbOnly = resolveProgressiveSpecular(
            mode = SpecularChannelMode.RGB_ONLY,
            specularTexture = null,
            specularTransform = xfAlpha,
            specularColorTexture = "color",
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("color", rgbOnly.texture)
        assertEquals(xfColor, rgbOnly.transform)
        assertEquals(2f, rgbOnly.channelMask, 1e-6f)
        assertFalse(rgbOnly.usingPackedRgba)
        assertFalse(rgbOnly.needsPacking)

        // PACKED_RGBA zero-copy
        val packedZeroCopy = resolveProgressiveSpecular(
            mode = SpecularChannelMode.PACKED_RGBA,
            specularTexture = "shared",
            specularTransform = xfColor,
            specularColorTexture = "shared",
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("shared", packedZeroCopy.texture)
        assertEquals(3f, packedZeroCopy.channelMask, 1e-6f)
        assertFalse(packedZeroCopy.usingPackedRgba)
        assertFalse(packedZeroCopy.needsPacking)

        // SPLIT progressive fallback: color ready -> RGB_ONLY + needsPacking
        val splitColorOnly = resolveProgressiveSpecular(
            mode = SpecularChannelMode.SPLIT,
            specularTexture = null,
            specularTransform = xfAlpha,
            specularColorTexture = "color",
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("color", splitColorOnly.texture)
        assertEquals(2f, splitColorOnly.channelMask, 1e-6f)
        assertFalse(splitColorOnly.usingPackedRgba)
        assertTrue(splitColorOnly.needsPacking)

        // SPLIT progressive fallback: alpha ready -> ALPHA_ONLY + needsPacking
        val splitAlphaOnly = resolveProgressiveSpecular(
            mode = SpecularChannelMode.SPLIT,
            specularTexture = "alpha",
            specularTransform = xfAlpha,
            specularColorTexture = null,
            specularColorTransform = xfColor,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("alpha", splitAlphaOnly.texture)
        assertEquals(1f, splitAlphaOnly.channelMask, 1e-6f)
        assertFalse(splitAlphaOnly.usingPackedRgba)
        assertTrue(splitAlphaOnly.needsPacking)

        // SPLIT packed ready -> PACKED_RGBA + usingPackedRgba + !needsPacking
        val splitPacked = resolveProgressiveSpecular(
            mode = SpecularChannelMode.SPLIT,
            specularTexture = "alpha",
            specularTransform = xfAlpha,
            specularColorTexture = "color",
            specularColorTransform = xfColor,
            packedTexture = "packed",
            packedTransform = xfPacked,
        )
        assertEquals("packed", splitPacked.texture)
        assertEquals(xfPacked, splitPacked.transform)
        assertEquals(3f, splitPacked.channelMask, 1e-6f)
        assertTrue(splitPacked.usingPackedRgba)
        assertFalse(splitPacked.needsPacking)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun splitSpecularPackCacheEnforcesLruEntryAndByteBudgetsAndDeduplicatesInFlightWork() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitSpecularPackCache(
            maxEntries = 2,
            maxBytes = 1024L,
            workerScope = cacheScope,
            ownsScope = true,
        )
        try {
            val id1 = UUID.randomUUID()
            val id2 = UUID.randomUUID()
            val id3 = UUID.randomUUID()
            val id4 = UUID.randomUUID()
            val key1 = SplitSpecularKey(id1, TextureTransform(), id2, TextureTransform(), 8)
            val key2 = SplitSpecularKey(id2, TextureTransform(), id3, TextureTransform(), 8)
            val key3 = SplitSpecularKey(id3, TextureTransform(), id4, TextureTransform(), 8)

            val packed = checkNotNull(
                packSplitSpecularRgba(
                    colorData = solidRgba(4, 4, 200, 100, 50, 255),
                    alphaData = solidRgba(4, 4, 0, 0, 0, 128),
                    colorTransform = TextureTransform(),
                    alphaTransform = TextureTransform(),
                    maxDimension = 8,
                ),
            )
            val _ = cache.put(key1, packed)
            val _ = cache.put(key2, packed)
            // Touch key1 so key2 becomes LRU.
            assertNotNull(cache.get(key1))
            val evicted = cache.put(key3, packed)
            assertEquals(listOf(key2), evicted)
            assertEquals(2, cache.size)
            assertNotNull(cache.get(key1))
            assertNull(cache.get(key2))
            assertNotNull(cache.get(key3))

            // Async getOrEnqueue deduplicates concurrent requests and invokes onReady once.
            cache.clear()
            val fetchCount = AtomicInteger(0)
            val readyCount = AtomicInteger(0)
            val gate = CompletableDeferred<Unit>()
            val fetcher: suspend (UUID, Int) -> TextureData = { id, _ ->
                gate.await()
                val _ = fetchCount.incrementAndGet()
                if (id == id2) solidRgba(4, 4, 210, 120, 40, 255) else solidRgba(4, 4, 0, 0, 0, 160)
            }
            assertNull(cache.getOrEnqueue(key1, fetcher, onReady = { val _ = readyCount.incrementAndGet() }))
            assertNull(cache.getOrEnqueue(key1, fetcher, onReady = { val _ = readyCount.incrementAndGet() }))
            val _ = gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, readyCount.get())
            assertEquals(2, fetchCount.get())
            val ready = checkNotNull(cache.get(key1))
            assertEquals(210, ready.data.levels[0][0].toInt() and 0xFF)
            assertEquals(160, ready.data.levels[0][3].toInt() and 0xFF)
            assertTrue(cache.readyGeneration >= 1L)
        } finally {
            cache.close()
            cacheScope.cancel()
        }
    }

    @Test
    fun splitSpecularPackCacheResizeAndTrimMemoryEvictEldestAndClearOnAggressive() {
        val cache = SplitSpecularPackCache(maxEntries = 8, maxBytes = 1024L * 1024L, ownsScope = true)
        try {
            val packed = checkNotNull(
                packSplitSpecularRgba(
                    colorData = solidRgba(4, 4, 200, 100, 50, 255),
                    alphaData = solidRgba(4, 4, 0, 0, 0, 128),
                    colorTransform = TextureTransform(),
                    alphaTransform = TextureTransform(),
                    maxDimension = 8,
                ),
            )
            val keys = List(4) {
                SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
            }
            for (k in keys) {
                val _ = cache.put(k, packed)
            }
            assertEquals(4, cache.size)
            val entryBytes = packed.estimatedBytes
            assertEquals(entryBytes * 4L, cache.totalBytes)

            // Resize down by entry count and byte cap evicts eldest.
            cache.resize(newMaxEntries = 3, newMaxBytes = entryBytes * 3L)
            assertEquals(3, cache.size)
            assertEquals(3, cache.maxEntries)
            assertEquals(entryBytes * 3L, cache.maxBytes)
            assertNull(cache.get(keys[0]))
            assertNotNull(cache.get(keys[1]))
            assertNotNull(cache.get(keys[2]))
            assertNotNull(cache.get(keys[3]))

            // Re-insert keys[0] after raising limit, then moderate trim evicts eldest half.
            cache.resize(newMaxEntries = 8, newMaxBytes = 1024L * 1024L)
            val _ = cache.put(keys[0], packed)
            assertEquals(4, cache.size)
            cache.trimMemory(aggressive = false)
            assertEquals(2, cache.size)
            assertEquals(entryBytes * 2L, cache.totalBytes)
            assertNull(cache.get(keys[1]))
            assertNull(cache.get(keys[2]))
            assertNotNull(cache.get(keys[3]))
            assertNotNull(cache.get(keys[0]))

            // Aggressive trim clears everything.
            cache.trimMemory(aggressive = true)
            assertEquals(0, cache.size)
            assertEquals(0L, cache.totalBytes)
        } finally {
            cache.close()
        }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun splitSpecularPackCacheCapsConcurrencyToOneOnConstrainedDeviceTier() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitSpecularPackCache(
            maxEntries = 8,
            maxBytes = 1024L * 1024L,
            workerScope = cacheScope,
            ownsScope = true,
        )
        try {
            cache.updateWorkerConcurrency(DeviceTier.CONSTRAINED, availableProcessors = 8)
            assertEquals(1, cache.maxConcurrentWorkers)

            val activeCount = AtomicInteger(0)
            val peakActiveCount = AtomicInteger(0)
            val startedCount = AtomicInteger(0)
            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()

            val key1 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
            val key2 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
            val key3 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)

            val gatesByColorId = mapOf(
                key1.specularColorTextureId to gate1,
                key2.specularColorTextureId to gate2,
                key3.specularColorTextureId to gate2,
            )

            val fetcher: suspend (UUID, Int) -> TextureData = { id, _ ->
                val gate = gatesByColorId[id]
                if (gate != null) {
                    val nowActive = activeCount.incrementAndGet()
                    peakActiveCount.accumulateAndGet(nowActive, ::maxOf)
                    val _ = startedCount.incrementAndGet()
                    try {
                        gate.await()
                    } finally {
                        val _ = activeCount.decrementAndGet()
                    }
                }
                solidRgba(4, 4, 180, 120, 60, 200)
            }

            assertNull(cache.getOrEnqueue(key1, fetcher))
            assertNull(cache.getOrEnqueue(key2, fetcher))
            assertNull(cache.getOrEnqueue(key3, fetcher))
            advanceUntilIdle()

            assertEquals("Only 1 worker may enter fetch under DeviceTier.CONSTRAINED", 1, startedCount.get())
            assertEquals(1, peakActiveCount.get())

            // Raising concurrency to HIGH_END wakes queued waiters immediately.
            cache.updateWorkerConcurrency(DeviceTier.HIGH_END, availableProcessors = 8)
            assertTrue(cache.maxConcurrentWorkers >= 2)
            val _ = gate1.complete(Unit)
            val _ = gate2.complete(Unit)
            advanceUntilIdle()

            assertEquals(3, cache.size)
            assertNotNull(cache.get(key1))
            assertNotNull(cache.get(key2))
            assertNotNull(cache.get(key3))
        } finally {
            cache.close()
            cacheScope.cancel()
        }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun splitSpecularPackCacheClearDiscardsStaleInFlightPackAndAllowsFreshReEnqueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitSpecularPackCache(
            maxEntries = 4,
            maxBytes = 4096L,
            workerScope = cacheScope,
            ownsScope = true,
        )
        try {
            val factorId = UUID.randomUUID()
            val colorId = UUID.randomUUID()
            val key = SplitSpecularKey(factorId, TextureTransform(), colorId, TextureTransform(), 8)

            val staleGate = CompletableDeferred<Unit>()
            val staleReadyCount = AtomicInteger(0)
            val staleFetcher: suspend (UUID, Int) -> TextureData = { id, _ ->
                staleGate.await()
                if (id == colorId) solidRgba(4, 4, 10, 20, 30, 255) else solidRgba(4, 4, 0, 0, 0, 40)
            }

            assertNull(cache.getOrEnqueue(key, staleFetcher, onReady = { val _ = staleReadyCount.incrementAndGet() }))
            // Let the stale job start and suspend on staleGate.
            advanceUntilIdle()
            val generationBeforeClear = cache.readyGeneration

            // Clear while the old grid's pack job is still in flight.
            cache.clear()
            assertEquals(0, cache.size)
            assertEquals(0L, cache.totalBytes)

            // Complete the stale job: its result must be discarded without updating cache or generation.
            val _ = staleGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(0, staleReadyCount.get())
            assertEquals(generationBeforeClear, cache.readyGeneration)
            assertNull(cache.get(key))
            assertEquals(0, cache.size)
            assertEquals(0L, cache.totalBytes)

            // Now verify overlapping stale + fresh job for the same key across a clear().
            val oldGate = CompletableDeferred<Unit>()
            val freshGate = CompletableDeferred<Unit>()
            val oldReadyCount = AtomicInteger(0)
            val freshReadyCount = AtomicInteger(0)

            assertNull(
                cache.getOrEnqueue(
                    key,
                    fetchUncompressed = { id, _ ->
                        oldGate.await()
                        if (id == colorId) solidRgba(4, 4, 11, 22, 33, 255) else solidRgba(4, 4, 0, 0, 0, 44)
                    },
                    onReady = { val _ = oldReadyCount.incrementAndGet() },
                ),
            )
            advanceUntilIdle()

            cache.clear()

            // Re-enqueue the same key immediately on the new grid while oldGate is still pending.
            assertNull(
                cache.getOrEnqueue(
                    key,
                    fetchUncompressed = { id, _ ->
                        freshGate.await()
                        if (id == colorId) solidRgba(4, 4, 210, 150, 90, 255) else solidRgba(4, 4, 0, 0, 0, 220)
                    },
                    onReady = { val _ = freshReadyCount.incrementAndGet() },
                ),
            )
            advanceUntilIdle()

            // Stale job finishes first; must be discarded and must not corrupt the fresh job's inFlight entry.
            val _ = oldGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(0, oldReadyCount.get())
            assertNull(cache.get(key))

            // Fresh job finishes; must populate the cache with the new grid's pixels.
            val _ = freshGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, freshReadyCount.get())
            val fresh = checkNotNull(cache.get(key))
            assertEquals(210, fresh.data.levels[0][0].toInt() and 0xFF)
            assertEquals(150, fresh.data.levels[0][1].toInt() and 0xFF)
            assertEquals(90, fresh.data.levels[0][2].toInt() and 0xFF)
            assertEquals(220, fresh.data.levels[0][3].toInt() and 0xFF)
            assertEquals(generationBeforeClear + 1L, cache.readyGeneration)
        } finally {
            cache.close()
            cacheScope.cancel()
        }
    }

    @Test
    fun sharedRenderResourcePoolPropagatesBudgetAndTrimToSplitSpecularPackCache() {
        val pool = SharedRenderResourcePool(isLowRamDevice = true)
        try {
            assertEquals(1, pool.splitSpecularPackCache.maxConcurrentWorkers)
            val packed = checkNotNull(
                packSplitSpecularRgba(
                    colorData = solidRgba(4, 4, 200, 100, 50, 255),
                    alphaData = solidRgba(4, 4, 0, 0, 0, 128),
                    colorTransform = TextureTransform(),
                    alphaTransform = TextureTransform(),
                    maxDimension = 8,
                ),
            )
            val keys = List(4) {
                SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
            }
            for (k in keys) {
                val _ = pool.splitSpecularPackCache.put(k, packed)
            }
            assertEquals(4, pool.splitSpecularPackCache.size)

            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 192L * 1024L * 1024L,
                totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(constrainedProfile.splitSpecularPackCacheEntries, pool.splitSpecularPackCache.maxEntries)
            assertEquals(constrainedProfile.splitSpecularPackCacheBytes, pool.splitSpecularPackCache.maxBytes)
            assertEquals(1, pool.splitSpecularPackCache.maxConcurrentWorkers)

            // Moderate trim evicts eldest half.
            pool.trimMemory(aggressive = false)
            assertEquals(2, pool.splitSpecularPackCache.size)

            // Aggressive trim clears all cached packs.
            pool.trimMemory(aggressive = true)
            assertEquals(0, pool.splitSpecularPackCache.size)
            assertEquals(0L, pool.splitSpecularPackCache.totalBytes)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun glesSplitSpecularCacheResizeTrimAndTelemetryAccountForGpuBytes() {
        val deletedIds = ArrayList<Int>()
        val beforeDestroyIds = ArrayList<Int>()
        var nextGlId = 100
        val cache = GlesSplitSpecularCache(
            maxEntries = 8,
            maxBytes = 4096L,
            uploadTexture = { packed, isSrgb ->
                val id = nextGlId++
                GlesSplitSpecularCache.Entry(
                    glId = id,
                    isTopDown = packed.data.isTopDown,
                    isSrgb = isSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 256L,
                )
            },
            deleteGlTexture = { glId ->
                val _ = deletedIds.add(glId)
            },
        )
        cache.onBeforeDestroyTexture = { glId ->
            val _ = beforeDestroyIds.add(glId)
        }

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = solidRgba(4, 4, 200, 100, 50, 255),
                alphaData = solidRgba(4, 4, 0, 0, 0, 128),
                colorTransform = TextureTransform(),
                alphaTransform = TextureTransform(),
                maxDimension = 8,
            ),
        )
        val keys = List(4) {
            SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        }
        for (k in keys) {
            assertNotNull(cache.getOrUpload(k, packed, useSrgbInternalFormat = true))
        }
        assertEquals(4, cache.size)
        assertEquals(1024L, cache.estimatedGpuBytes)

        val breakdown = GlesGpuMemoryBreakdown.populate(
            out = GlesGpuMemoryBreakdown(),
            cachedTextureBytes = 2048L,
            mediaTextureBytes = 0L,
            legacyBumpTextureBytes = 0L,
            splitSpecularTextureBytes = cache.estimatedGpuBytes,
            sharedGeometryCacheBytes = 0L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(3072L, breakdown.textureBytes)

        // Resize evicts eldest and notifies onBeforeDestroyTexture before deletion.
        cache.resize(newMaxEntries = 3, newMaxBytes = 768L)
        assertEquals(3, cache.size)
        assertEquals(768L, cache.estimatedGpuBytes)
        assertEquals(listOf(100), beforeDestroyIds)
        assertEquals(listOf(100), deletedIds)

        // runGlesMemoryTrim moderate + aggressive trims GlesSplitSpecularCache.
        runGlesMemoryTrim(
            tier = MemoryTrimTier.MODERATE,
            protectActiveFrame = false,
            trimTextures = { _, _ -> },
            trimAndSweepGeometry = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseTerrainStagingBuffers = {},
            releaseGeometryScratchBuffers = {},
            clearSculptFaceCache = {},
            releasePostTargets = {},
            releaseShadowTargets = {},
            trimSplitSpecular = { aggressive -> cache.trimMemory(aggressive) },
        )
        assertEquals(1, cache.size)
        assertEquals(256L, cache.estimatedGpuBytes)

        runGlesMemoryTrim(
            tier = MemoryTrimTier.AGGRESSIVE,
            protectActiveFrame = false,
            trimTextures = { _, _ -> },
            trimAndSweepGeometry = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseTerrainStagingBuffers = {},
            releaseGeometryScratchBuffers = {},
            clearSculptFaceCache = {},
            releasePostTargets = {},
            releaseShadowTargets = {},
            trimSplitSpecular = { aggressive -> cache.trimMemory(aggressive) },
        )
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertEquals(beforeDestroyIds, deletedIds)
        assertEquals(4, deletedIds.size)
    }

    @Test
    fun filamentAndGlesMipStagingReuseNativeBufferPoolAndReleaseOnUploadFailure() {
        val pool = NativeBufferPool(
            minSlabBytes = 4 * 1024,
            maxRetainedSlabBytes = 64 * 1024,
            maxTotalRetainedBytes = 256 * 1024,
        )
        val mipBytes = ByteArray(16 * 16 * 4) { (it and 0xFF).toByte() }

        // Filament staging: first upload misses and recycles via completion callback; second hits pool.
        FilamentSplitSpecularCache.stageAndUploadMipLevel(
            src = mipBytes,
            width = 16,
            height = 16,
            isTopDown = true,
            stagingPool = pool,
        ) { buf, executor, callback ->
            assertEquals(mipBytes.size, buf.remaining())
            assertNotNull(executor)
            assertNotNull(callback)
            executor!!.execute(callback!!)
        }
        assertEquals(1L, pool.missCount)
        assertEquals(1, pool.pooledCount)

        FilamentSplitSpecularCache.stageAndUploadMipLevel(
            src = mipBytes,
            width = 16,
            height = 16,
            isTopDown = false,
            stagingPool = pool,
        ) { buf, executor, callback ->
            assertEquals(mipBytes.size, buf.remaining())
            executor!!.execute(callback!!)
        }
        assertEquals(1L, pool.hitCount)
        assertEquals(1, pool.pooledCount)

        // If Filament upload throws before registering callback, slab is still released back to pool.
        var threw = false
        try {
            FilamentSplitSpecularCache.stageAndUploadMipLevel(
                src = mipBytes,
                width = 16,
                height = 16,
                isTopDown = true,
                stagingPool = pool,
            ) { _, _, _ ->
                throw IllegalStateException("simulated upload failure")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(2L, pool.hitCount)
        assertEquals(1, pool.pooledCount)

        // GLES staging via withScratch reuses the pooled slab immediately.
        GlesSplitSpecularCache.stageMipWithScratch(
            src = mipBytes,
            byteCount = mipBytes.size,
            stagingPool = pool,
        ) { buf ->
            assertEquals(mipBytes.size, buf.remaining())
        }
        assertEquals(3L, pool.hitCount)
        assertEquals(1, pool.pooledCount)
    }

    @Test
    fun memoryBudgetProfileScalesSplitSpecularCachesAndPreservesHeapInvariant() {
        val mib = 1024L * 1024L
        val gib = 1024L * 1024L * 1024L

        // High-end preserves exact 32-entry / 16 MiB defaults.
        val highEnd = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * mib,
            totalDeviceRamBytes = 8L * gib,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES, highEnd.splitSpecularPackCacheBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES, highEnd.splitSpecularPackCacheEntries)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES, highEnd.gpuSplitSpecularCacheBytes)
        assertEquals(RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES, highEnd.gpuSplitSpecularCacheEntries)

        // Constrained profiles scale down CPU and GPU split specular caps while keeping totalJvmHeapCacheBytes <= 55%.
        val constrainedCases = listOf(
            Triple(128L * mib, 2L * gib, 128L * mib),
            Triple(192L * mib, 2L * gib, 192L * mib),
            Triple(256L * mib, 3L * gib, 256L * mib),
            Triple(512L * mib, 4L * gib, 384L * mib),
        )
        for ((heapBytes, ramBytes, expectedEffectiveHeap) in constrainedCases) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = heapBytes,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertTrue(profile.splitSpecularPackCacheBytes < RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_BYTES)
            assertTrue(profile.splitSpecularPackCacheEntries < RenderMemoryBudget.DEFAULT_MAX_SPLIT_SPECULAR_PACK_ENTRIES)
            assertTrue(profile.gpuSplitSpecularCacheBytes < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_BYTES)
            assertTrue(profile.gpuSplitSpecularCacheEntries < RenderMemoryBudget.DEFAULT_MAX_GPU_SPLIT_SPECULAR_ENTRIES)
            val maxAllowedJvm = (expectedEffectiveHeap * 55L) / 100L
            assertTrue(
                "totalJvmHeapCacheBytes (${profile.totalJvmHeapCacheBytes}) must be <= 55% ($maxAllowedJvm)",
                profile.totalJvmHeapCacheBytes <= maxAllowedJvm,
            )
        }
    }

    @Test
    fun filamentSplitSpecularCacheClearDefersDisposalAndUnbindsBeforeDestroy() {
        data class FakeFilamentTexture(val id: Int, var alive: Boolean = true)

        val events = mutableListOf<String>()
        val destroyQueue = DeferredTextureDestroyQueue<FakeFilamentTexture>(
            frameDelay = 2,
            isAlive = { it.alive },
            destroy = { tex ->
                tex.alive = false
                events += "nativeDestroy:${tex.id}"
            },
        )
        var nextId = 1
        val cache = FilamentSplitSpecularCacheBase<FakeFilamentTexture>(
            uploadTexture = { packed ->
                val tex = FakeFilamentTexture(id = nextId++)
                FilamentSplitSpecularCacheBase.Entry(
                    texture = tex,
                    requiresShaderSrgbDecode = false,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            destroyTextureFn = { tex, immediate ->
                events += if (immediate) "immediate:${tex.id}" else "deferred:${tex.id}"
                if (immediate) {
                    val _ = destroyQueue.destroyImmediately(tex)
                } else {
                    val _ = destroyQueue.enqueue(tex)
                }
            },
        )
        cache.onBeforeDestroyTexture = { old ->
            events += "unbind:${old.id}"
        }

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = solidRgba(4, 4, 200, 100, 50, 255),
                alphaData = solidRgba(4, 4, 0, 0, 0, 128),
                colorTransform = TextureTransform(),
                alphaTransform = TextureTransform(),
                maxDimension = 8,
            ),
        )
        val key1 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val key2 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)

        val e1 = checkNotNull(cache.getOrUpload(key1, packed))
        val e2 = checkNotNull(cache.getOrUpload(key2, packed))
        assertEquals(2, cache.size)
        assertEquals(packed.estimatedBytes * 2L, cache.estimatedGpuBytes)

        // clear() must drain the cache, zero accounting, unbind before deferred enqueue, and NOT destroy immediately.
        cache.clear()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertNull(cache.peek(key1))
        assertNull(cache.peek(key2))
        assertTrue("clear() must defer texture disposal", e1.texture.alive)
        assertTrue("clear() must defer texture disposal", e2.texture.alive)
        assertEquals(2, destroyQueue.pendingCount)
        assertEquals(
            listOf(
                "unbind:${e1.texture.id}",
                "deferred:${e1.texture.id}",
                "unbind:${e2.texture.id}",
                "deferred:${e2.texture.id}",
            ),
            events,
        )

        // Advance frameDelay frames so deferred destruction completes.
        assertEquals(0, destroyQueue.onFrameCompleted())
        assertEquals(2, destroyQueue.onFrameCompleted())
        assertFalse(e1.texture.alive)
        assertFalse(e2.texture.alive)

        // destroy() (teardown) must still destroy immediately.
        events.clear()
        val e3 = checkNotNull(cache.getOrUpload(key1, packed))
        cache.destroy()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertFalse("destroy() must destroy texture immediately", e3.texture.alive)
        assertEquals(
            listOf(
                "unbind:${e3.texture.id}",
                "immediate:${e3.texture.id}",
                "nativeDestroy:${e3.texture.id}",
            ),
            events,
        )
    }

    @Test
    fun glesSplitSpecularCacheClearUnbindsAndDeletesNonZeroTexturesAndResetsAccounting() {
        val events = mutableListOf<String>()
        val glIds = ArrayDeque(listOf(41, 42, 0))
        val cache = GlesSplitSpecularCache(
            uploadTexture = { packed, isSrgb ->
                GlesSplitSpecularCache.Entry(
                    glId = glIds.removeFirst(),
                    isTopDown = packed.data.isTopDown,
                    isSrgb = isSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            deleteGlTexture = { glId ->
                events += "delete:$glId"
            },
        )
        cache.onBeforeDestroyTexture = { glId ->
            events += "unbind:$glId"
        }

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = solidRgba(4, 4, 180, 90, 45, 255),
                alphaData = solidRgba(4, 4, 0, 0, 0, 200),
                colorTransform = TextureTransform(),
                alphaTransform = TextureTransform(),
                maxDimension = 8,
            ),
        )
        val key1 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val key2 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val keyZero = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)

        assertNotNull(cache.getOrUpload(key1, packed, useSrgbInternalFormat = true))
        assertNotNull(cache.getOrUpload(key2, packed, useSrgbInternalFormat = true))
        assertNotNull(cache.getOrUpload(keyZero, packed, useSrgbInternalFormat = false))
        assertEquals(3, cache.size)
        assertEquals(packed.estimatedBytes * 3L, cache.estimatedGpuBytes)

        cache.clear()
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertNull(cache.peek(key1))
        assertNull(cache.peek(key2))
        assertNull(cache.peek(keyZero))
        assertEquals(
            listOf(
                "unbind:41",
                "delete:41",
                "unbind:42",
                "delete:42",
            ),
            events,
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun splitSpecularRefusesNullBomAndInvisibleSourceIdsInEitherSlot() = runTest {
        val ordinary = UUID.randomUUID()
        val sentinels = listOf(
            UUID(0L, 0L),
            AvatarTextureSlots.BOM_HEAD,
            AvatarTextureSlots.IMG_INVISIBLE,
            AvatarTextureSlots.IMG_TRANSPARENT,
        )
        for (sentinel in sentinels) {
            assertTrue(isDisallowedSplitSpecularTextureId(sentinel))
        }
        assertFalse(isDisallowedSplitSpecularTextureId(ordinary))
        // Blank and default-avatar are real fetchable textures: packing a
        // split-specular source from them stays allowed, matching the
        // luminance-bump caches' disallowed set.
        assertFalse(isDisallowedSplitSpecularTextureId(FaceAppearance.BLANK_ID))
        assertFalse(isDisallowedSplitSpecularTextureId(AvatarTextureSlots.IMG_DEFAULT_AVATAR))

        val packed = checkNotNull(
            packSplitSpecularRgba(
                colorData = solidRgba(4, 4, 180, 90, 45, 255),
                alphaData = solidRgba(4, 4, 0, 0, 0, 200),
                maxDimension = 8,
            ),
        )
        var fetchCount = 0
        val packCache = SplitSpecularPackCache(workerScope = this, ownsScope = false)
        var uploadCount = 0
        val filamentCache = FilamentSplitSpecularCacheBase<Int>(
            uploadTexture = { result ->
                uploadCount++
                FilamentSplitSpecularCacheBase.Entry(1, false, result.outputTransform, result.estimatedBytes)
            },
            destroyTextureFn = { _, _ -> },
        )
        val glesCache = GlesSplitSpecularCache(
            uploadTexture = { result, isSrgb ->
                uploadCount++
                GlesSplitSpecularCache.Entry(
                    7,
                    result.data.isTopDown,
                    isSrgb,
                    result.outputTransform,
                    result.estimatedBytes,
                )
            },
        )
        for (sentinel in sentinels) {
            val keys = listOf(
                SplitSpecularKey(sentinel, TextureTransform(), ordinary, TextureTransform(), 8),
                SplitSpecularKey(ordinary, TextureTransform(), sentinel, TextureTransform(), 8),
            )
            for (key in keys) {
                assertTrue(key.hasDisallowedTextureId())
                assertNull(
                    packCache.getOrEnqueue(key, fetchUncompressed = { _, _ ->
                        fetchCount++
                        null
                    }),
                )
                assertTrue(packCache.put(key, packed).isEmpty())
                assertNull(packCache.get(key))
                assertNull(filamentCache.getOrUpload(key, packed))
                assertNull(glesCache.getOrUpload(key, packed, useSrgbInternalFormat = true))
            }
        }
        advanceUntilIdle()
        assertEquals(0, fetchCount)
        assertEquals(0, uploadCount)
        assertEquals(0, packCache.size)
        assertEquals(0, filamentCache.size)
        assertEquals(0, glesCache.size)
    }

    private data class RecordedSpecularTexImage2D(
        val glId: Int,
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val byteCount: Int,
    )

    private class FakeSpecularGlOps(
        private var nextHandle: Int = 500,
        preExistingErrors: List<Int> = emptyList(),
        private val errorOnTexImage2D: Int = GLES20.GL_NO_ERROR,
    ) : GlesTextureGlOps {
        private val pendingErrors = ArrayDeque(preExistingErrors)
        var boundTextureId: Int = 0
        var totalGlCalls: Int = 0
        val deletedIds = ArrayList<Int>()
        val intParams = ArrayList<Triple<Int, Int, Int>>()
        val floatParams = ArrayList<Triple<Int, Int, Float>>()
        val pixelStoreParams = ArrayList<Pair<Int, Int>>()
        val uploads = ArrayList<RecordedSpecularTexImage2D>()

        override fun glGenTexture(): Int {
            totalGlCalls++
            return nextHandle++
        }

        override fun glDeleteTexture(glId: Int) {
            totalGlCalls++
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) {
            totalGlCalls++
        }

        override fun glBindTexture(target: Int, texture: Int) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                boundTextureId = texture
            }
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                val _ = intParams.add(Triple(boundTextureId, pname, param))
            }
        }

        override fun glTexParameterf(target: Int, pname: Int, param: Float) {
            totalGlCalls++
            if (target == GLES20.GL_TEXTURE_2D) {
                val _ = floatParams.add(Triple(boundTextureId, pname, param))
            }
        }

        override fun glPixelStorei(pname: Int, param: Int) {
            totalGlCalls++
            val _ = pixelStoreParams.add(pname to param)
        }

        override fun glTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer,
        ) {
            totalGlCalls++
            val _ = uploads.add(
                RecordedSpecularTexImage2D(
                    glId = boundTextureId,
                    level = level,
                    internalFormat = internalFormat,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    byteCount = pixels.remaining(),
                ),
            )
            if (errorOnTexImage2D != GLES20.GL_NO_ERROR) {
                pendingErrors.addLast(errorOnTexImage2D)
            }
        }

        override fun glCompressedTexImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            imageSize: Int,
            data: ByteBuffer,
        ) {
            totalGlCalls++
        }

        override fun glGenerateMipmap(target: Int) {
            totalGlCalls++
        }

        override fun glGetError(): Int {
            totalGlCalls++
            return if (pendingErrors.isEmpty()) GLES20.GL_NO_ERROR else pendingErrors.removeFirst()
        }
    }

    private fun packedWithMipLevels(
        width: Int,
        height: Int,
        levels: List<ByteArray>,
    ): PackedSpecularResult = PackedSpecularResult(
        data = TextureData(
            width = width,
            height = height,
            levels = levels,
            hasAlpha = true,
            isTopDown = false,
            pixelFormat = TexturePixelFormat.RGBA8,
        ),
        outputTransform = TextureTransform(),
        bakedTransforms = false,
        estimatedBytes = levels.sumOf { it.size.toLong() },
    )

    private fun mipChainBytes(width: Int, height: Int, count: Int): List<ByteArray> {
        val levels = ArrayList<ByteArray>(count)
        var w = width
        var h = height
        for (i in 0 until count) {
            val _ = levels.add(ByteArray(w * h * 4) { (i + 1).toByte() })
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return levels
    }

    @Test
    fun glesSplitSpecularCacheEs3PartialMipChainSetsMaxLevelAndAllowsNpotMipmaps() {
        val glOps = FakeSpecularGlOps(nextHandle = 600)
        val cache = GlesSplitSpecularCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)

        // Partial POT chain (16x16 with 3 of 5 levels): ES 3.0 uploads all 3 and sets GL_TEXTURE_MAX_LEVEL = 2.
        val partialPot = packedWithMipLevels(16, 16, mipChainBytes(16, 16, count = 3))
        val keyPartial = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 16)
        val partialEntry = checkNotNull(cache.getOrUpload(keyPartial, partialPot, useSrgbInternalFormat = true))
        assertEquals(600, partialEntry.glId)
        assertTrue(partialEntry.isSrgb)
        assertEquals((16 * 16 + 8 * 8 + 4 * 4) * 4L, partialEntry.gpuBytes)
        assertEquals(0, glOps.boundTextureId)

        val partialUploads = glOps.uploads.filter { it.glId == partialEntry.glId }
        assertEquals(listOf(16, 8, 4), partialUploads.map { it.width })
        assertTrue(partialUploads.all { it.internalFormat == GLES30.GL_SRGB8_ALPHA8 })
        val partialParams = glOps.intParams.filter { it.first == partialEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, partialParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_REPEAT, partialParams[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_REPEAT, partialParams[GLES20.GL_TEXTURE_WRAP_T])
        assertEquals(2, partialParams[GLES30.GL_TEXTURE_MAX_LEVEL])
        assertTrue(glOps.pixelStoreParams.contains(GLES20.GL_UNPACK_ALIGNMENT to 1))

        // Full NPOT chain (12x12 -> 12, 6, 3, 1) on ES 3.0 enables NPOT mipmaps with GL_REPEAT.
        val fullNpot = packedWithMipLevels(12, 12, mipChainBytes(12, 12, count = 4))
        val keyNpot = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 12)
        val npotEntry = checkNotNull(cache.getOrUpload(keyNpot, fullNpot, useSrgbInternalFormat = true))
        val npotUploads = glOps.uploads.filter { it.glId == npotEntry.glId }
        assertEquals(listOf(12, 6, 3, 1), npotUploads.map { it.width })
        val npotParams = glOps.intParams.filter { it.first == npotEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, npotParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_REPEAT, npotParams[GLES20.GL_TEXTURE_WRAP_S])
        assertNull(npotParams[GLES30.GL_TEXTURE_MAX_LEVEL])

        // Truncated mip level 1 falls back to single-level GL_LINEAR so texture stays complete.
        val truncatedMip = packedWithMipLevels(8, 8, listOf(ByteArray(8 * 8 * 4), ByteArray(10)))
        val keyTrunc = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val truncEntry = checkNotNull(cache.getOrUpload(keyTrunc, truncatedMip, useSrgbInternalFormat = false))
        assertFalse(truncEntry.isSrgb)
        assertEquals(8 * 8 * 4L, truncEntry.gpuBytes)
        assertEquals(1, glOps.uploads.count { it.glId == truncEntry.glId })
        val truncParams = glOps.intParams.filter { it.first == truncEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, truncParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertNull(truncParams[GLES30.GL_TEXTURE_MAX_LEVEL])
    }

    @Test
    fun glesSplitSpecularCacheEs2EnforcesPotMipmapsClampsNpotAndAvoidsEs3Enums() {
        val glOps = FakeSpecularGlOps(nextHandle = 700)
        val cache = GlesSplitSpecularCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 2048, isEs3 = false, maxHardwareAnisotropy = 4.0f)

        // Partial POT chain on ES 2.0 falls back to level 0 with GL_LINEAR, GL_RGBA, and no GL_TEXTURE_MAX_LEVEL.
        val partialPot = packedWithMipLevels(16, 16, mipChainBytes(16, 16, count = 3))
        val keyPartial = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 16)
        val partialEntry = checkNotNull(cache.getOrUpload(keyPartial, partialPot, useSrgbInternalFormat = true))
        assertFalse("ES 2.0 must not claim hardware sRGB", partialEntry.isSrgb)
        assertEquals(1, glOps.uploads.count { it.glId == partialEntry.glId })
        assertEquals(GLES20.GL_RGBA, glOps.uploads.first { it.glId == partialEntry.glId }.internalFormat)
        val partialParams = glOps.intParams.filter { it.first == partialEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, partialParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_REPEAT, partialParams[GLES20.GL_TEXTURE_WRAP_S])
        assertNull(partialParams[GLES30.GL_TEXTURE_MAX_LEVEL])

        // NPOT multi-level on ES 2.0 forces level 0 with GL_LINEAR and GL_CLAMP_TO_EDGE.
        val npot = packedWithMipLevels(12, 12, mipChainBytes(12, 12, count = 4))
        val keyNpot = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 12)
        val npotEntry = checkNotNull(cache.getOrUpload(keyNpot, npot, useSrgbInternalFormat = true))
        assertEquals(1, glOps.uploads.count { it.glId == npotEntry.glId })
        val npotParams = glOps.intParams.filter { it.first == npotEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, npotParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_CLAMP_TO_EDGE, npotParams[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_CLAMP_TO_EDGE, npotParams[GLES20.GL_TEXTURE_WRAP_T])
        assertNull(npotParams[GLES30.GL_TEXTURE_MAX_LEVEL])

        // Complete POT chain on ES 2.0 uploads all levels with GL_LINEAR_MIPMAP_LINEAR and no ES 3.0 enums.
        val completePot = packedWithMipLevels(8, 8, mipChainBytes(8, 8, count = 4))
        val keyComplete = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val completeEntry = checkNotNull(cache.getOrUpload(keyComplete, completePot, useSrgbInternalFormat = true))
        assertEquals(listOf(8, 4, 2, 1), glOps.uploads.filter { it.glId == completeEntry.glId }.map { it.width })
        val completeParams = glOps.intParams.filter { it.first == completeEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, completeParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_REPEAT, completeParams[GLES20.GL_TEXTURE_WRAP_S])
        assertNull(completeParams[GLES30.GL_TEXTURE_MAX_LEVEL])
        assertTrue(
            "ES 2.0 must never pass GL_SRGB8_ALPHA8",
            glOps.uploads.none { it.internalFormat == GLES30.GL_SRGB8_ALPHA8 },
        )
        assertTrue(
            "ES 2.0 must never pass GL_TEXTURE_MAX_LEVEL",
            glOps.intParams.none { it.second == GLES30.GL_TEXTURE_MAX_LEVEL },
        )
    }

    @Test
    fun glesSplitSpecularCacheClampsOversizedTexturesByDroppingTopMipsOrDownsampling() {
        val glOps = FakeSpecularGlOps(nextHandle = 800)
        val cache = GlesSplitSpecularCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 16, isEs3 = true, maxHardwareAnisotropy = 8.0f)

        // Multi-level 64x64 drops oversized 64x64 and 32x32 mips and uploads 16..1 chain.
        val oversizedMipped = packedWithMipLevels(64, 64, mipChainBytes(64, 64, count = 7))
        val keyMipped = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 64)
        val mippedEntry = checkNotNull(cache.getOrUpload(keyMipped, oversizedMipped, useSrgbInternalFormat = true))
        val mippedUploads = glOps.uploads.filter { it.glId == mippedEntry.glId }
        assertEquals(listOf(16, 8, 4, 2, 1), mippedUploads.map { it.width })
        assertEquals(listOf(0, 1, 2, 3, 4), mippedUploads.map { it.level })
        assertEquals((16 * 16 + 8 * 8 + 4 * 4 + 2 * 2 + 1) * 4L, mippedEntry.gpuBytes)
        val mippedParams = glOps.intParams.filter { it.first == mippedEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, mippedParams[GLES20.GL_TEXTURE_MIN_FILTER])

        // Single-level 64x64 falls back to clampTextureForUpload downsampling to 16x16 level 0 with GL_LINEAR.
        val oversizedSingle = packedWithMipLevels(64, 64, listOf(ByteArray(64 * 64 * 4) { 99 }))
        val keySingle = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 64)
        val singleEntry = checkNotNull(cache.getOrUpload(keySingle, oversizedSingle, useSrgbInternalFormat = true))
        val singleUploads = glOps.uploads.filter { it.glId == singleEntry.glId }
        assertEquals(1, singleUploads.size)
        assertEquals(0, singleUploads[0].level)
        assertEquals(16, singleUploads[0].width)
        assertEquals(16, singleUploads[0].height)
        assertEquals(16 * 16 * 4L, singleEntry.gpuBytes)
        val singleParams = glOps.intParams.filter { it.first == singleEntry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR, singleParams[GLES20.GL_TEXTURE_MIN_FILTER])
        assertNull(singleParams[GLES30.GL_TEXTURE_MAX_LEVEL])
    }

    @Test
    fun glesSplitSpecularCacheRollsBackOnGlErrorAndDrainsStaleErrors() {
        // Stale pre-existing error is drained and does not cause a false rollback.
        val staleOps = FakeSpecularGlOps(
            nextHandle = 900,
            preExistingErrors = listOf(GLES20.GL_INVALID_OPERATION),
        )
        val staleCache = GlesSplitSpecularCache(glOps = staleOps)
        staleCache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 4.0f)
        val packed = packedWithMipLevels(8, 8, mipChainBytes(8, 8, count = 4))
        val key1 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val okEntry = checkNotNull(staleCache.getOrUpload(key1, packed, useSrgbInternalFormat = true))
        assertEquals(900, okEntry.glId)
        assertTrue(staleOps.deletedIds.isEmpty())
        assertEquals(1, staleCache.size)

        // GL_OUT_OF_MEMORY during glTexImage2D deletes the handle and leaves zero cached entries/bytes.
        val oomOps = FakeSpecularGlOps(
            nextHandle = 950,
            errorOnTexImage2D = GLES20.GL_OUT_OF_MEMORY,
        )
        val oomCache = GlesSplitSpecularCache(glOps = oomOps)
        oomCache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)
        val _ = oomCache.setAnisotropy(8.0f)
        assertNull(oomCache.getOrUpload(key1, packed, useSrgbInternalFormat = true))
        assertEquals(listOf(950), oomOps.deletedIds)
        assertEquals(0, oomOps.boundTextureId)
        assertEquals(0, oomCache.size)
        assertEquals(0L, oomCache.estimatedGpuBytes)
        assertNull(oomCache.peek(key1))

        // Failed handle must not be tracked for live anisotropy updates.
        val floatCountBefore = oomOps.floatParams.size
        assertTrue(oomCache.setAnisotropy(4.0f))
        assertEquals(floatCountBefore, oomOps.floatParams.size)
    }

    @Test
    fun glesSplitSpecularCacheUpdatesAnisotropyAndScrubsEvictedAndResetHandles() {
        val glOps = FakeSpecularGlOps(nextHandle = 1000)
        val cache = GlesSplitSpecularCache(maxEntries = 2, maxBytes = 64 * 1024L, glOps = glOps)
        cache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)
        assertTrue(cache.supportsAnisotropy)
        assertTrue(cache.setAnisotropy(16.0f))
        assertEquals(8.0f, cache.currentAnisotropy, 1e-6f)

        val mipped = packedWithMipLevels(8, 8, mipChainBytes(8, 8, count = 4))
        val key1 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val key2 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        val key3 = SplitSpecularKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)

        val e1 = checkNotNull(cache.getOrUpload(key1, mipped, useSrgbInternalFormat = true))
        val e2 = checkNotNull(cache.getOrUpload(key2, mipped, useSrgbInternalFormat = true))
        assertEquals(1000, e1.glId)
        assertEquals(1001, e2.glId)

        val beforeLiveUpdate = glOps.floatParams.size
        assertTrue(cache.setAnisotropy(4.0f))
        val liveUpdated = glOps.floatParams.subList(beforeLiveUpdate, glOps.floatParams.size)
        assertEquals(setOf(e1.glId, e2.glId), liveUpdated.map { it.first }.toSet())
        assertTrue(liveUpdated.all { it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT && it.third == 4.0f })

        // Inserting key3 evicts e1 (LRU) and scrubs it from anisotropy tracking.
        val e3 = checkNotNull(cache.getOrUpload(key3, mipped, useSrgbInternalFormat = true))
        assertEquals(listOf(e1.glId), glOps.deletedIds)

        val beforePostEvictUpdate = glOps.floatParams.size
        assertTrue(cache.setAnisotropy(2.0f))
        val postEvictUpdated = glOps.floatParams.subList(beforePostEvictUpdate, glOps.floatParams.size)
        assertEquals(setOf(e2.glId, e3.glId), postEvictUpdated.map { it.first }.toSet())
        assertTrue(postEvictUpdated.none { it.first == e1.glId })

        // resetAfterContextLoss clears tracked IDs and resets anisotropy without GL calls.
        val glCallsBeforeReset = glOps.totalGlCalls
        cache.resetAfterContextLoss()
        assertEquals(glCallsBeforeReset, glOps.totalGlCalls)
        assertFalse(cache.supportsAnisotropy)
        assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.maxTextureAnisotropy, 1e-6f)
        assertEquals(GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY, cache.currentAnisotropy, 1e-6f)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun splitSpecularPackCacheFetchesPairConcurrentlyCancelsSiblingOnNullAndDeduplicatesSameId() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheScope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitSpecularPackCache(
            maxEntries = 4,
            maxBytes = 4096L,
            workerScope = cacheScope,
            ownsScope = false,
        )
        try {
            // 1. Both source fetches must start concurrently; awaiting each other's start barrier fails if serial.
            val factorId = UUID.randomUUID()
            val colorId = UUID.randomUUID()
            val colorStarted = CompletableDeferred<Unit>()
            val factorStarted = CompletableDeferred<Unit>()
            val key = SplitSpecularKey(factorId, TextureTransform(), colorId, TextureTransform(), 8)
            var readyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = key,
                    fetchUncompressed = { id, _ ->
                        if (id == colorId) {
                            val _ = colorStarted.complete(Unit)
                            factorStarted.await()
                            solidRgba(4, 4, 210, 120, 40, 255)
                        } else {
                            val _ = factorStarted.complete(Unit)
                            colorStarted.await()
                            solidRgba(4, 4, 0, 0, 0, 160)
                        }
                    },
                    onReady = { readyCount++ },
                ),
            )
            runCurrent()
            assertTrue("Specular color fetch must have started", colorStarted.isCompleted)
            assertTrue("Specular factor fetch must have started concurrently", factorStarted.isCompleted)
            assertEquals(1, readyCount)
            val packed = checkNotNull(cache.get(key))
            assertEquals(210, packed.data.levels[0][0].toInt() and 0xFF)
            assertEquals(160, packed.data.levels[0][3].toInt() and 0xFF)

            // 2. When either fetch returns null, the sibling fetch cancels immediately without caching.
            val failFactorId = UUID.randomUUID()
            val failColorId = UUID.randomUUID()
            val failKey = SplitSpecularKey(failFactorId, TextureTransform(), failColorId, TextureTransform(), 8)
            val siblingStarted = CompletableDeferred<Unit>()
            var siblingCancelled = false
            var failReadyCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = failKey,
                    fetchUncompressed = { id, _ ->
                        if (id == failFactorId) {
                            siblingStarted.await()
                            null
                        } else {
                            val _ = siblingStarted.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                siblingCancelled = true
                            }
                        }
                    },
                    onReady = { failReadyCount++ },
                ),
            )
            runCurrent()
            assertTrue("Sibling fetch must cancel immediately when factor fetch returns null", siblingCancelled)
            assertEquals(0, failReadyCount)
            assertNull(cache.get(failKey))

            // 3. Identical color and factor texture IDs issue only one fetchUncompressed call.
            val sharedId = UUID.randomUUID()
            val sameIdKey = SplitSpecularKey(sharedId, TextureTransform(), sharedId, TextureTransform(), 8)
            var sameIdFetchCount = 0
            assertNull(
                cache.getOrEnqueue(
                    key = sameIdKey,
                    fetchUncompressed = { id, _ ->
                        assertEquals(sharedId, id)
                        sameIdFetchCount++
                        solidRgba(4, 4, 150, 90, 30, 190)
                    },
                ),
            )
            runCurrent()
            assertEquals(1, sameIdFetchCount)
            assertNotNull(cache.get(sameIdKey))
        } finally {
            cache.close()
            cacheScope.cancel()
        }
    }
}
