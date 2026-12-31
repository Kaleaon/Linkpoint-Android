package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.FilamentSplitClearcoatCacheBase
import app.linkpoint.viewer.world.computeTrackedGpuTextureBytes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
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
import java.util.concurrent.atomic.AtomicInteger

class SplitClearcoatPackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val coatId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val roughId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")

    private fun solidRgba(width: Int, height: Int, r: Int, g: Int, b: Int = 0, a: Int = 255): TextureData {
        val pixels = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            pixels[i * 4] = r.toByte()
            pixels[i * 4 + 1] = g.toByte()
            pixels[i * 4 + 2] = b.toByte()
            pixels[i * 4 + 3] = a.toByte()
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = a < 255,
            levels = listOf(pixels),
            usage = TextureUsage.LINEAR_DATA,
        )
    }

    @Test
    fun resolveProgressiveClearcoatHandlesEmptySingleSharedAndSplitSlots() {
        val id = TextureTransform()
        val coatXf = TextureTransform(offsetU = 0.25f, scaleU = 2f)
        val roughXf = TextureTransform(offsetV = 0.5f, scaleV = 3f)

        val empty = resolveProgressiveClearcoat<String>(
            clearcoatTextureId = null,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = null,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = null,
            clearcoatRoughnessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertNull(empty.texture)
        assertEquals(ClearcoatChannelMask.NONE, empty.channelMask, 1e-6f)
        assertFalse(empty.usingPackedRg)
        assertFalse(empty.needsPacking)

        val coatOnly = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = null,
            clearcoatRoughnessTransform = id,
            clearcoatTexture = "COAT",
            clearcoatRoughnessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("COAT", coatOnly.texture)
        assertEquals(coatXf, coatOnly.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT, coatOnly.channelMask, 1e-6f)
        assertFalse(coatOnly.usingPackedRg)
        assertFalse(coatOnly.needsPacking)

        val roughOnly = resolveProgressiveClearcoat(
            clearcoatTextureId = null,
            clearcoatTransform = id,
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = null,
            clearcoatRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("ROUGH", roughOnly.texture)
        assertEquals(roughXf, roughOnly.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_ROUGHNESS, roughOnly.channelMask, 1e-6f)
        assertFalse(roughOnly.usingPackedRg)
        assertFalse(roughOnly.needsPacking)

        val sharedSameTransform = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = coatId,
            clearcoatRoughnessTransform = coatXf,
            clearcoatTexture = "SHARED",
            clearcoatRoughnessTexture = "SHARED",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("SHARED", sharedSameTransform.texture)
        assertEquals(coatXf, sharedSameTransform.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, sharedSameTransform.channelMask, 1e-6f)
        assertFalse(sharedSameTransform.usingPackedRg)
        assertFalse(sharedSameTransform.needsPacking)

        val sharedDistinctPeriodic = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = coatId,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = "SHARED",
            clearcoatRoughnessTexture = "SHARED",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("SHARED", sharedDistinctPeriodic.texture)
        assertEquals(coatXf, sharedDistinctPeriodic.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT, sharedDistinctPeriodic.channelMask, 1e-6f)
        assertFalse(sharedDistinctPeriodic.usingPackedRg)
        assertTrue(sharedDistinctPeriodic.needsPacking)

        val splitFallback = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = "COAT",
            clearcoatRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("COAT", splitFallback.texture)
        assertEquals(coatXf, splitFallback.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT, splitFallback.channelMask, 1e-6f)
        assertFalse(splitFallback.usingPackedRg)
        assertTrue(splitFallback.needsPacking)

        val splitFallbackRoughOnly = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = null,
            clearcoatRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("ROUGH", splitFallbackRoughOnly.texture)
        assertEquals(roughXf, splitFallbackRoughOnly.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_ROUGHNESS, splitFallbackRoughOnly.channelMask, 1e-6f)
        assertFalse(splitFallbackRoughOnly.usingPackedRg)
        assertTrue(splitFallbackRoughOnly.needsPacking)

        val splitPacked = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = coatXf,
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = roughXf,
            clearcoatTexture = "COAT",
            clearcoatRoughnessTexture = "ROUGH",
            packedTexture = "PACKED",
            packedTransform = id,
        )
        assertEquals("PACKED", splitPacked.texture)
        assertEquals(id, splitPacked.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, splitPacked.channelMask, 1e-6f)
        assertTrue(splitPacked.usingPackedRg)
        assertFalse(splitPacked.needsPacking)
    }

    @Test
    fun nonPeriodicDistinctTransformsRejectPackingAndKeepPrimaryClearcoat() {
        val fractional = TextureTransform(scaleU = 0.5f)
        val rotated = TextureTransform(rotation = 0.35f)
        val identity = TextureTransform()

        assertFalse(canPackSplitClearcoatTransforms(fractional, identity))
        assertFalse(canPackSplitClearcoatTransforms(identity, rotated))
        assertTrue(canPackSplitClearcoatTransforms(rotated, rotated))
        assertTrue(
            canPackSplitClearcoatTransforms(
                TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 3f),
                TextureTransform(offsetV = 0.5f, scaleU = 1f, scaleV = 4f),
            ),
        )

        val fallback = resolveProgressiveClearcoat(
            clearcoatTextureId = coatId,
            clearcoatTransform = rotated,
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = identity,
            clearcoatTexture = "COAT",
            clearcoatRoughnessTexture = "ROUGH",
            packedTexture = "SHOULD_IGNORE",
            packedTransform = identity,
        )
        assertEquals("COAT", fallback.texture)
        assertEquals(rotated, fallback.transform)
        assertEquals(ClearcoatChannelMask.CLEARCOAT, fallback.channelMask, 1e-6f)
        assertFalse(fallback.usingPackedRg)
        assertFalse(fallback.needsPacking)

        val coat = solidRgba(4, 4, r = 200, g = 0)
        val rough = solidRgba(4, 4, r = 0, g = 140)
        assertNull(packSplitClearcoatRg(coat, rough, rotated, identity, maxDimension = 16))
        assertNull(packSplitClearcoatRg(coat, rough, identity, fractional, maxDimension = 16))
    }

    @Test
    fun packSplitClearcoatRgFastPathPreservesChannelsAndBuildsMipChain() {
        val xf = TextureTransform(offsetU = 0.2f, scaleU = 2f, scaleV = 2f)
        val coat = solidRgba(width = 4, height = 4, r = 210, g = 15)
        val rough = solidRgba(width = 4, height = 4, r = 35, g = 130)

        val packed = requireNotNull(
            packSplitClearcoatRg(
                clearcoatData = coat,
                clearcoatRoughnessData = rough,
                clearcoatTransform = xf,
                clearcoatRoughnessTransform = xf,
                maxDimension = 64,
            ),
        )
        assertFalse("Matching transforms and dims should use fast path", packed.bakedTransforms)
        assertEquals(xf, packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RG8, packed.data.pixelFormat)
        assertEquals(TextureUsage.LINEAR_DATA, packed.data.usage)
        assertEquals(3, packed.data.levels.size)
        val level0 = packed.data.levels[0]
        assertEquals(4 * 4 * 2, level0.size)
        for (i in 0 until 16) {
            assertEquals(210, level0[i * 2].toInt() and 0xFF)
            assertEquals(130, level0[i * 2 + 1].toInt() and 0xFF)
        }
    }

    @Test
    fun packSplitClearcoatRgBakesDistinctPeriodicTransformsAndClampsMaxDimension() {
        val coat = solidRgba(width = 8, height = 4, r = 190, g = 0)
        val rough = solidRgba(width = 4, height = 8, r = 0, g = 110)

        val packed = requireNotNull(
            packSplitClearcoatRg(
                clearcoatData = coat,
                clearcoatRoughnessData = rough,
                clearcoatTransform = TextureTransform(offsetU = 0.5f, scaleU = 2f),
                clearcoatRoughnessTransform = TextureTransform(),
                maxDimension = 4,
            ),
        )
        assertTrue(packed.bakedTransforms)
        assertEquals(TextureTransform(), packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RG8, packed.data.pixelFormat)
        val level0 = packed.data.levels[0]
        for (i in 0 until 16) {
            assertEquals(190, level0[i * 2].toInt() and 0xFF)
            assertEquals(110, level0[i * 2 + 1].toInt() and 0xFF)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun splitClearcoatPackCacheDeduplicatesAsyncWorkAndNotifiesOnReady() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitClearcoatPackCache(
            maxEntries = 4,
            maxBytes = 1024L * 1024L,
            workerScope = scope,
            ownsScope = false,
        )
        val key = SplitClearcoatKey(
            clearcoatTextureId = coatId,
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = roughId,
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 32,
        )
        val gate = CompletableDeferred<Unit>()
        val decodeCalls = AtomicInteger(0)
        val readyCalls = AtomicInteger(0)

        assertNull(cache.get(key))
        val first = cache.getOrEnqueue(
            key = key,
            fetchUncompressed = { id, _ ->
                if (id == coatId) {
                    val _ = decodeCalls.incrementAndGet()
                    gate.await()
                    solidRgba(4, 4, r = 240, g = 0)
                } else {
                    solidRgba(4, 4, r = 0, g = 90)
                }
            },
            onReady = { val _ = readyCalls.incrementAndGet() },
        )
        val second = cache.getOrEnqueue(
            key = key,
            fetchUncompressed = { _, _ -> error("duplicate enqueue must not invoke provider") },
            onReady = { val _ = readyCalls.incrementAndGet() },
        )
        assertNull(first)
        assertNull(second)
        runCurrent()
        assertEquals(1, decodeCalls.get())
        assertNull(cache.get(key))

        val _ = gate.complete(Unit)
        runCurrent()

        val result = requireNotNull(cache.get(key))
        assertEquals(1, readyCalls.get())
        assertEquals(1, cache.size)
        assertTrue(cache.totalBytes > 0L)

        // Second getOrEnqueue after cache hit returns cached result without re-running work
        assertSame(result, cache.getOrEnqueue(key, fetchUncompressed = { _, _ -> error("already cached") }))

        // Disallowed zero UUID is rejected
        val disallowedKey = key.copy(clearcoatTextureId = UUID(0L, 0L))
        assertNull(cache.getOrEnqueue(disallowedKey, fetchUncompressed = { _, _ -> error("disallowed") }))

        cache.trimMemory(aggressive = true)
        assertEquals(0, cache.size)
        assertEquals(0L, cache.totalBytes)
        cache.close()
        scope.cancel()
        assertNotNull(result)
    }

    @Test
    fun filamentSplitClearcoatCacheEvictsWithRebindCallbackAndReportsVram() {
        val evictedBeforeDestroy = mutableListOf<String>()
        val destroyed = mutableListOf<Pair<String, Boolean>>()
        val counter = AtomicInteger(0)
        val cache = FilamentSplitClearcoatCacheBase<String>(
            maxEntries = 1,
            maxBytes = 1024L,
            uploadTexture = { packed ->
                FilamentSplitClearcoatCacheBase.Entry(
                    texture = "cc-${counter.incrementAndGet()}",
                    outputTransform = packed.outputTransform,
                    gpuBytes = 256L,
                )
            },
            destroyTextureFn = { tex, immediate -> val _ = destroyed.add(tex to immediate) },
        )
        cache.onBeforeDestroyTexture = { tex -> val _ = evictedBeforeDestroy.add(tex) }

        val packed = requireNotNull(
            packSplitClearcoatRg(
                clearcoatData = solidRgba(4, 4, r = 200, g = 0),
                clearcoatRoughnessData = solidRgba(4, 4, r = 0, g = 100),
                clearcoatTransform = TextureTransform(),
                clearcoatRoughnessTransform = TextureTransform(),
                maxDimension = 16,
            ),
        )
        val key1 = SplitClearcoatKey(coatId, TextureTransform(), roughId, TextureTransform(), 16)
        val key2 = SplitClearcoatKey(roughId, TextureTransform(), coatId, TextureTransform(), 16)

        val e1 = requireNotNull(cache.getOrUpload(key1, packed))
        assertSame(e1, cache.peek(key1))
        assertEquals(256L, cache.estimatedGpuBytes)
        assertEquals(
            256L,
            computeTrackedGpuTextureBytes(
                textureBytesUsed = 0L,
                mediaTextureBytesUsed = 0L,
                splitSpecularBytes = 0L,
                splitTransmissionThicknessBytes = 0L,
                terrainTextureBytes = 0L,
                splitClearcoatBytes = cache.estimatedGpuBytes,
            ),
        )

        val e2 = requireNotNull(cache.getOrUpload(key2, packed))
        assertEquals("cc-2", e2.texture)
        assertEquals(listOf("cc-1"), evictedBeforeDestroy)
        assertEquals(listOf("cc-1" to false), destroyed)
        assertNull(cache.peek(key1))

        cache.destroy()
        assertEquals(listOf("cc-1", "cc-2"), evictedBeforeDestroy)
        assertEquals(listOf("cc-1" to false, "cc-2" to true), destroyed)
        assertEquals(0L, cache.estimatedGpuBytes)
    }

    @Test
    fun sharedRenderResourcePoolWiresSplitClearcoatPackCache() {
        val pool = SharedRenderResourcePool()
        try {
            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 192L * 1024L * 1024L,
                totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(constrainedProfile.splitClearcoatPackCacheEntries, pool.splitClearcoatPackCache.maxEntries)
            assertEquals(constrainedProfile.splitClearcoatPackCacheBytes, pool.splitClearcoatPackCache.maxBytes)
            assertEquals(1, pool.splitClearcoatPackCache.maxConcurrentWorkers)
            pool.trimMemory(aggressive = true)
            assertEquals(0, pool.splitClearcoatPackCache.size)
        } finally {
            pool.shutdown()
        }
    }
}
