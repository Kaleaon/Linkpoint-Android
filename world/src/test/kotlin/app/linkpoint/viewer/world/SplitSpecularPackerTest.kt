package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.packSplitSpecularRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
        }
    }
}
