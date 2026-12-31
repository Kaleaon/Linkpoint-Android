package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.FilamentSplitSheenCacheBase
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

class SplitSheenPackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val colorId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val roughId = UUID.fromString("12121212-3434-5656-7878-9a9a9a9a9a9a")

    private fun solidRgba(
        width: Int,
        height: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int,
        usage: TextureUsage = TextureUsage.SRGB_COLOR,
    ): TextureData {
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
            usage = usage,
        )
    }

    @Test
    fun resolveProgressiveSheenHandlesEmptySingleSharedAndSplitSlots() {
        val id = TextureTransform()
        val colorXf = TextureTransform(offsetU = 0.25f, scaleU = 2f)
        val roughXf = TextureTransform(offsetV = 0.5f, scaleV = 3f)

        val empty = resolveProgressiveSheen<String>(
            sheenColorTextureId = null,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = null,
            sheenRoughnessTransform = roughXf,
            sheenColorTexture = null,
            sheenRoughnessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertNull(empty.texture)
        assertEquals(SheenChannelMask.NONE, empty.channelMask, 1e-6f)
        assertFalse(empty.usesSrgb)
        assertFalse(empty.usingPackedRgba)
        assertFalse(empty.needsPacking)

        val colorOnly = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = null,
            sheenRoughnessTransform = id,
            sheenColorTexture = "COLOR",
            sheenRoughnessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("COLOR", colorOnly.texture)
        assertEquals(colorXf, colorOnly.transform)
        assertEquals(SheenChannelMask.SHEEN_COLOR, colorOnly.channelMask, 1e-6f)
        assertTrue(colorOnly.usesSrgb)
        assertFalse(colorOnly.usingPackedRgba)
        assertFalse(colorOnly.needsPacking)

        val roughOnly = resolveProgressiveSheen(
            sheenColorTextureId = null,
            sheenColorTransform = id,
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = roughXf,
            sheenColorTexture = null,
            sheenRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("ROUGH", roughOnly.texture)
        assertEquals(roughXf, roughOnly.transform)
        assertEquals(SheenChannelMask.SHEEN_ROUGHNESS, roughOnly.channelMask, 1e-6f)
        assertFalse(roughOnly.usesSrgb)
        assertFalse(roughOnly.usingPackedRgba)
        assertFalse(roughOnly.needsPacking)

        val sharedSameTransform = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = colorId,
            sheenRoughnessTransform = colorXf,
            sheenColorTexture = "SHARED",
            sheenRoughnessTexture = "SHARED",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("SHARED", sharedSameTransform.texture)
        assertEquals(colorXf, sharedSameTransform.transform)
        assertEquals(SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS, sharedSameTransform.channelMask, 1e-6f)
        assertTrue(sharedSameTransform.usesSrgb)
        assertFalse(sharedSameTransform.usingPackedRgba)
        assertFalse(sharedSameTransform.needsPacking)

        val splitFallback = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = roughXf,
            sheenColorTexture = "COLOR",
            sheenRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("COLOR", splitFallback.texture)
        assertEquals(colorXf, splitFallback.transform)
        assertEquals(SheenChannelMask.SHEEN_COLOR, splitFallback.channelMask, 1e-6f)
        assertTrue(splitFallback.usesSrgb)
        assertFalse(splitFallback.usingPackedRgba)
        assertTrue(splitFallback.needsPacking)

        val splitFallbackRoughOnly = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = roughXf,
            sheenColorTexture = null,
            sheenRoughnessTexture = "ROUGH",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("ROUGH", splitFallbackRoughOnly.texture)
        assertEquals(roughXf, splitFallbackRoughOnly.transform)
        assertEquals(SheenChannelMask.SHEEN_ROUGHNESS, splitFallbackRoughOnly.channelMask, 1e-6f)
        assertFalse(splitFallbackRoughOnly.usesSrgb)
        assertFalse(splitFallbackRoughOnly.usingPackedRgba)
        assertTrue(splitFallbackRoughOnly.needsPacking)

        val splitPacked = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = colorXf,
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = roughXf,
            sheenColorTexture = "COLOR",
            sheenRoughnessTexture = "ROUGH",
            packedTexture = "PACKED",
            packedTransform = id,
        )
        assertEquals("PACKED", splitPacked.texture)
        assertEquals(id, splitPacked.transform)
        assertEquals(SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS, splitPacked.channelMask, 1e-6f)
        assertTrue(splitPacked.usesSrgb)
        assertTrue(splitPacked.usingPackedRgba)
        assertFalse(splitPacked.needsPacking)
    }

    @Test
    fun nonPeriodicDistinctTransformsRejectPackingAndKeepPrimarySheenColor() {
        val fractional = TextureTransform(scaleV = 0.5f)
        val rotated = TextureTransform(rotation = 0.4f)
        val identity = TextureTransform()

        assertFalse(canPackSplitSheenTransforms(fractional, identity))
        assertFalse(canPackSplitSheenTransforms(identity, rotated))
        assertTrue(canPackSplitSheenTransforms(rotated, rotated))

        val fallback = resolveProgressiveSheen(
            sheenColorTextureId = colorId,
            sheenColorTransform = rotated,
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = identity,
            sheenColorTexture = "COLOR",
            sheenRoughnessTexture = "ROUGH",
            packedTexture = "SHOULD_IGNORE",
            packedTransform = identity,
        )
        assertEquals("COLOR", fallback.texture)
        assertEquals(rotated, fallback.transform)
        assertEquals(SheenChannelMask.SHEEN_COLOR, fallback.channelMask, 1e-6f)
        assertTrue(fallback.usesSrgb)
        assertFalse(fallback.usingPackedRgba)
        assertFalse(fallback.needsPacking)

        val color = solidRgba(4, 4, r = 200, g = 150, b = 100, a = 255)
        val rough = solidRgba(4, 4, r = 0, g = 0, b = 0, a = 80, usage = TextureUsage.LINEAR_DATA)
        assertNull(packSplitSheenRgba(color, rough, rotated, identity, maxDimension = 16))
        assertNull(packSplitSheenRgba(color, rough, identity, fractional, maxDimension = 16))
    }

    @Test
    fun packSplitSheenRgbaFastPathPreservesRgbAndRoughnessAlphaWithSrgbMips() {
        val xf = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 2f)
        val color = solidRgba(width = 4, height = 4, r = 220, g = 140, b = 60, a = 255)
        val rough = solidRgba(width = 4, height = 4, r = 10, g = 20, b = 30, a = 95, usage = TextureUsage.LINEAR_DATA)

        val packed = requireNotNull(
            packSplitSheenRgba(
                sheenColorData = color,
                sheenRoughnessData = rough,
                sheenColorTransform = xf,
                sheenRoughnessTransform = xf,
                maxDimension = 64,
            ),
        )
        assertFalse("Matching transforms and dims should use fast path", packed.bakedTransforms)
        assertEquals(xf, packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RGBA8, packed.data.pixelFormat)
        assertEquals(TextureUsage.SRGB_COLOR, packed.data.usage)
        assertEquals(3, packed.data.levels.size)
        val level0 = packed.data.levels[0]
        assertEquals(4 * 4 * 4, level0.size)
        for (i in 0 until 16) {
            assertEquals(220, level0[i * 4].toInt() and 0xFF)
            assertEquals(140, level0[i * 4 + 1].toInt() and 0xFF)
            assertEquals(60, level0[i * 4 + 2].toInt() and 0xFF)
            assertEquals(95, level0[i * 4 + 3].toInt() and 0xFF)
        }
    }

    @Test
    fun packSplitSheenRgbaBakesDistinctPeriodicTransformsAndClampsMaxDimension() {
        val color = solidRgba(width = 8, height = 4, r = 180, g = 120, b = 90, a = 255)
        val rough = solidRgba(width = 4, height = 8, r = 0, g = 0, b = 0, a = 150, usage = TextureUsage.LINEAR_DATA)

        val packed = requireNotNull(
            packSplitSheenRgba(
                sheenColorData = color,
                sheenRoughnessData = rough,
                sheenColorTransform = TextureTransform(offsetU = 0.5f, scaleU = 2f),
                sheenRoughnessTransform = TextureTransform(),
                maxDimension = 4,
            ),
        )
        assertTrue(packed.bakedTransforms)
        assertEquals(TextureTransform(), packed.outputTransform)
        assertEquals(4, packed.data.width)
        assertEquals(4, packed.data.height)
        assertEquals(TexturePixelFormat.RGBA8, packed.data.pixelFormat)
        assertEquals(TextureUsage.SRGB_COLOR, packed.data.usage)
        val level0 = packed.data.levels[0]
        for (i in 0 until 16) {
            assertEquals(180, level0[i * 4].toInt() and 0xFF)
            assertEquals(120, level0[i * 4 + 1].toInt() and 0xFF)
            assertEquals(90, level0[i * 4 + 2].toInt() and 0xFF)
            assertEquals(150, level0[i * 4 + 3].toInt() and 0xFF)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun splitSheenPackCacheDeduplicatesAsyncWorkAndNotifiesOnReady() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val cache = SplitSheenPackCache(
            maxEntries = 4,
            maxBytes = 1024L * 1024L,
            workerScope = scope,
            ownsScope = false,
        )
        val key = SplitSheenKey(
            sheenColorTextureId = colorId,
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = roughId,
            sheenRoughnessTransform = TextureTransform(),
            targetMaxDimension = 32,
        )
        val gate = CompletableDeferred<Unit>()
        val decodeCalls = AtomicInteger(0)
        val readyCalls = AtomicInteger(0)

        assertNull(cache.get(key))
        val first = cache.getOrEnqueue(
            key = key,
            fetchUncompressed = { id, _ ->
                if (id == colorId) {
                    val _ = decodeCalls.incrementAndGet()
                    gate.await()
                    solidRgba(4, 4, r = 200, g = 180, b = 160, a = 255)
                } else {
                    solidRgba(4, 4, r = 0, g = 0, b = 0, a = 110, usage = TextureUsage.LINEAR_DATA)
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

        assertSame(result, cache.getOrEnqueue(key, fetchUncompressed = { _, _ -> error("already cached") }))

        val disallowedKey = key.copy(sheenRoughnessTextureId = UUID(0L, 0L))
        assertNull(cache.getOrEnqueue(disallowedKey, fetchUncompressed = { _, _ -> error("disallowed") }))

        cache.trimMemory(aggressive = true)
        assertEquals(0, cache.size)
        assertEquals(0L, cache.totalBytes)
        cache.close()
        scope.cancel()
        assertNotNull(result)
    }

    @Test
    fun filamentSplitSheenCacheTracksShaderSrgbDecodeEvictsWithCallbackAndReportsVram() {
        val evictedBeforeDestroy = mutableListOf<String>()
        val destroyed = mutableListOf<Pair<String, Boolean>>()
        val counter = AtomicInteger(0)
        var simulateSrgbSupport = false
        val cache = FilamentSplitSheenCacheBase<String>(
            maxEntries = 1,
            maxBytes = 2048L,
            uploadTexture = { packed ->
                FilamentSplitSheenCacheBase.Entry(
                    texture = "sh-${counter.incrementAndGet()}",
                    requiresShaderSrgbDecode = !simulateSrgbSupport,
                    outputTransform = packed.outputTransform,
                    gpuBytes = 512L,
                )
            },
            destroyTextureFn = { tex, immediate -> val _ = destroyed.add(tex to immediate) },
        )
        cache.onBeforeDestroyTexture = { tex -> val _ = evictedBeforeDestroy.add(tex) }

        val packed = requireNotNull(
            packSplitSheenRgba(
                sheenColorData = solidRgba(4, 4, r = 200, g = 100, b = 50, a = 255),
                sheenRoughnessData = solidRgba(4, 4, r = 0, g = 0, b = 0, a = 128, usage = TextureUsage.LINEAR_DATA),
                sheenColorTransform = TextureTransform(),
                sheenRoughnessTransform = TextureTransform(),
                maxDimension = 16,
            ),
        )
        val key1 = SplitSheenKey(colorId, TextureTransform(), roughId, TextureTransform(), 16)
        val key2 = SplitSheenKey(roughId, TextureTransform(), colorId, TextureTransform(), 16)

        val e1 = requireNotNull(cache.getOrUpload(key1, packed))
        assertTrue(e1.requiresShaderSrgbDecode)
        assertSame(e1, cache.peek(key1))
        assertEquals(512L, cache.estimatedGpuBytes)
        assertEquals(
            512L,
            computeTrackedGpuTextureBytes(
                textureBytesUsed = 0L,
                mediaTextureBytesUsed = 0L,
                splitSpecularBytes = 0L,
                splitTransmissionThicknessBytes = 0L,
                terrainTextureBytes = 0L,
                splitSheenBytes = cache.estimatedGpuBytes,
            ),
        )

        simulateSrgbSupport = true
        val e2 = requireNotNull(cache.getOrUpload(key2, packed))
        assertFalse(e2.requiresShaderSrgbDecode)
        assertEquals("sh-2", e2.texture)
        assertEquals(listOf("sh-1"), evictedBeforeDestroy)
        assertEquals(listOf("sh-1" to false), destroyed)
        assertNull(cache.peek(key1))

        cache.destroy()
        assertEquals(listOf("sh-1", "sh-2"), evictedBeforeDestroy)
        assertEquals(listOf("sh-1" to false, "sh-2" to true), destroyed)
        assertEquals(0L, cache.estimatedGpuBytes)
    }

    @Test
    fun sharedRenderResourcePoolWiresSplitSheenPackCache() {
        val pool = SharedRenderResourcePool()
        try {
            val constrainedProfile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 192L * 1024L * 1024L,
                totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
                vramBudgetMb = 256,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            pool.applyBudgetProfile(constrainedProfile)
            assertEquals(constrainedProfile.splitSheenPackCacheEntries, pool.splitSheenPackCache.maxEntries)
            assertEquals(constrainedProfile.splitSheenPackCacheBytes, pool.splitSheenPackCache.maxBytes)
            assertEquals(1, pool.splitSheenPackCache.maxConcurrentWorkers)
            pool.trimMemory(aggressive = true)
            assertEquals(0, pool.splitSheenPackCache.size)
        } finally {
            pool.shutdown()
        }
    }
}
