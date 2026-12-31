package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesSplitTransmissionThicknessCache
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.GlesTransmissionThicknessBinding
import app.linkpoint.viewer.world.gles.rebindOrClearDrawItemsTexture
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.gles.runGlesRegionChangeCacheEviction
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.packSplitTransmissionThicknessRg
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

class GlesSplitTransmissionThicknessCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedUpload(
        val glId: Int,
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val bytes: ByteArray,
    )

    private class FakeRg8GlOps(
        private var nextHandle: Int = 500,
        private val errorQueue: ArrayDeque<Int> = ArrayDeque(),
    ) : GlesTextureGlOps {
        var boundTextureId: Int = 0
        val uploads = ArrayList<RecordedUpload>()
        val intParams = ArrayList<Triple<Int, Int, Int>>()
        val floatParams = ArrayList<Triple<Int, Int, Float>>()
        val deletedIds = ArrayList<Int>()
        val pixelStoreParams = ArrayList<Pair<Int, Int>>()

        override fun glGenTexture(): Int = nextHandle++

        override fun glDeleteTexture(glId: Int) {
            val _ = deletedIds.add(glId)
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) {
            boundTextureId = texture
        }

        override fun glTexParameteri(target: Int, pname: Int, param: Int) {
            val _ = intParams.add(Triple(boundTextureId, pname, param))
        }

        override fun glTexParameterf(target: Int, pname: Int, param: Float) {
            val _ = floatParams.add(Triple(boundTextureId, pname, param))
        }

        override fun glPixelStorei(pname: Int, param: Int) {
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
            val dup = pixels.duplicate()
            val copy = ByteArray(dup.remaining())
            val _ = dup.get(copy)
            val _ = uploads.add(
                RecordedUpload(
                    glId = boundTextureId,
                    level = level,
                    internalFormat = internalFormat,
                    width = width,
                    height = height,
                    format = format,
                    type = type,
                    bytes = copy,
                ),
            )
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
        ) = Unit

        override fun glGenerateMipmap(target: Int) = Unit

        override fun glGetError(): Int = errorQueue.removeFirstOrNull() ?: GLES20.GL_NO_ERROR
    }

    private fun solidRgba8(width: Int, height: Int, r: Int, g: Int, b: Int, a: Int): TextureData {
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
            hasAlpha = true,
            levels = listOf(pixels),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = maxOf(width, height),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = false,
        )
    }

    private fun packedRg8WithMips(width: Int, height: Int, mipCount: Int): PackedTransmissionThicknessResult {
        val levels = ArrayList<ByteArray>(mipCount)
        var w = width
        var h = height
        for (i in 0 until mipCount) {
            val _ = levels.add(ByteArray(w * h * 2) { ((i + 1) * 17).toByte() })
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return PackedTransmissionThicknessResult(
            data = TextureData(
                width = width,
                height = height,
                hasAlpha = false,
                levels = levels,
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = maxOf(width, height),
                pixelFormat = TexturePixelFormat.RG8,
                usage = TextureUsage.LINEAR_DATA,
                isTopDown = false,
            ),
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = levels.sumOf { it.size.toLong() },
        )
    }

    @Test
    fun `uploads linear RG8 mip chain on ES 3_0 and rejects ES 2_0 and non-RG8 data`() {
        val glOps = FakeRg8GlOps(nextHandle = 600)
        val cache = GlesSplitTransmissionThicknessCache(glOps = glOps)

        // ES 2.0 lacks core GL_RG8 / GL_RG -> upload returns null without issuing GL calls.
        cache.configureContext(maxTextureSize = 2048, isEs3 = false, maxHardwareAnisotropy = 4.0f)
        val key = SplitTransmissionThicknessKey(
            transmissionTextureId = UUID.randomUUID(),
            transmissionTransform = TextureTransform(),
            thicknessTextureId = UUID.randomUUID(),
            thicknessTransform = TextureTransform(),
            targetMaxDimension = 16,
        )
        val packed = packedRg8WithMips(16, 16, mipCount = 3)
        assertNull(cache.getOrUpload(key, packed))
        assertTrue(glOps.uploads.isEmpty())

        // ES 3.0 uploads GL_RG8 / GL_RG with partial mip chain + GL_TEXTURE_MAX_LEVEL.
        cache.configureContext(maxTextureSize = 2048, isEs3 = true, maxHardwareAnisotropy = 8.0f)
        assertTrue(cache.setAnisotropy(4.0f))
        val entry = checkNotNull(cache.getOrUpload(key, packed))
        assertEquals(600, entry.glId)
        assertFalse(entry.isTopDown)
        assertEquals((16 * 16 + 8 * 8 + 4 * 4) * 2L, entry.gpuBytes)
        assertEquals(0, glOps.boundTextureId)

        val uploads = glOps.uploads.filter { it.glId == entry.glId }
        assertEquals(listOf(16, 8, 4), uploads.map { it.width })
        assertTrue(uploads.all { it.internalFormat == GLES30.GL_RG8 })
        assertTrue(uploads.all { it.format == GLES30.GL_RG })
        assertTrue(uploads.all { it.type == GLES20.GL_UNSIGNED_BYTE })

        val params = glOps.intParams.filter { it.first == entry.glId }.associate { it.second to it.third }
        assertEquals(GLES20.GL_LINEAR_MIPMAP_LINEAR, params[GLES20.GL_TEXTURE_MIN_FILTER])
        assertEquals(GLES20.GL_LINEAR, params[GLES20.GL_TEXTURE_MAG_FILTER])
        assertEquals(GLES20.GL_REPEAT, params[GLES20.GL_TEXTURE_WRAP_S])
        assertEquals(GLES20.GL_REPEAT, params[GLES20.GL_TEXTURE_WRAP_T])
        assertEquals(2, params[GLES30.GL_TEXTURE_MAX_LEVEL])
        assertTrue(glOps.pixelStoreParams.contains(GLES20.GL_UNPACK_ALIGNMENT to 1))
        assertTrue(
            glOps.floatParams.any {
                it.first == entry.glId &&
                    it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT &&
                    it.third == 4.0f
            },
        )

        // Updating anisotropy re-applies to resident mipmapped textures.
        assertTrue(cache.setAnisotropy(8.0f))
        assertTrue(
            glOps.floatParams.any {
                it.first == entry.glId &&
                    it.second == GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT &&
                    it.third == 8.0f
            },
        )

        // Non-RG8 pixel format is rejected.
        val rgbaPacked = PackedTransmissionThicknessResult(
            data = solidRgba8(4, 4, 255, 128, 0, 255),
            bakedTransforms = false,
            outputTransform = TextureTransform(),
            estimatedBytes = 64L,
        )
        val rgbaKey = SplitTransmissionThicknessKey(
            transmissionTextureId = UUID.randomUUID(),
            transmissionTransform = TextureTransform(),
            thicknessTextureId = UUID.randomUUID(),
            thicknessTransform = TextureTransform(),
            targetMaxDimension = 4,
        )
        assertNull(cache.getOrUpload(rgbaKey, rgbaPacked))
    }

    @Test
    fun `clamps oversized RG8 textures to maxTextureSize and cleans up on GL error`() {
        val glOps = FakeRg8GlOps(nextHandle = 700)
        val cache = GlesSplitTransmissionThicknessCache(glOps = glOps)
        cache.configureContext(maxTextureSize = 8, isEs3 = true, maxHardwareAnisotropy = 1.0f)

        // Single-level 16x8 texture exceeding maxTextureSize = 8 is clamped to 8x4.
        val oversized = packedRg8WithMips(16, 8, mipCount = 1)
        val key = SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 16)
        val entry = checkNotNull(cache.getOrUpload(key, oversized))
        val upload = glOps.uploads.single { it.glId == entry.glId }
        assertEquals(8, upload.width)
        assertEquals(4, upload.height)
        assertEquals(8 * 4 * 2L, entry.gpuBytes)

        // GL error during upload deletes texture and returns null.
        val oomOps = FakeRg8GlOps(nextHandle = 800, errorQueue = ArrayDeque(listOf(GLES20.GL_NO_ERROR, GLES20.GL_OUT_OF_MEMORY)))
        val oomCache = GlesSplitTransmissionThicknessCache(glOps = oomOps, isEs3 = true)
        val oomKey = SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        assertNull(oomCache.getOrUpload(oomKey, packedRg8WithMips(8, 8, mipCount = 1)))
        assertEquals(listOf(800), oomOps.deletedIds)
        assertEquals(0, oomCache.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `split pack cache and GLES RG8 cache promote progressive selection to channelMask 3f and scrub on eviction or context loss`() = runTest {
        val transId = UUID.randomUUID()
        val thickId = UUID.randomUUID()
        val cacheScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val packCache = SplitTransmissionThicknessPackCache(workerScope = cacheScope, ownsScope = false)
        val glOps = FakeRg8GlOps(nextHandle = 900)
        val gpuCache = GlesSplitTransmissionThicknessCache(
            maxEntries = 1,
            maxBytes = 64 * 1024L,
            glOps = glOps,
            isEs3 = true,
        )
        try {
            val transData = solidRgba8(8, 8, r = 200, g = 10, b = 20, a = 255)
            val thickData = solidRgba8(8, 8, r = 30, g = 150, b = 40, a = 255)
            val key = SplitTransmissionThicknessKey(
                transmissionTextureId = transId,
                transmissionTransform = TextureTransform(offsetU = 0.25f, scaleU = 2f),
                thicknessTextureId = thickId,
                thicknessTransform = TextureTransform(offsetU = 0.25f, scaleU = 2f),
                targetMaxDimension = 8,
            )

            // Before background packing completes, progressive selection falls back to single transmission map.
            val beforePack = resolveProgressiveTransmissionThickness(
                transmissionTextureId = transId,
                transmissionTransform = key.transmissionTransform,
                thicknessTextureId = thickId,
                thicknessTransform = key.thicknessTransform,
                transmissionTexture = GlesTransmissionThicknessBinding(glId = 101, isTopDown = false),
                thicknessTexture = GlesTransmissionThicknessBinding(glId = 102, isTopDown = false),
                packedTexture = null,
                packedTransform = null,
            )
            assertEquals(101, beforePack.texture?.glId)
            assertEquals(TransmissionThicknessChannelMask.TRANSMISSION, beforePack.channelMask, 1e-6f)
            assertFalse(beforePack.usingPackedRg)
            assertTrue(beforePack.needsPacking)

            // Enqueue background pack on deterministic test dispatcher and advance until idle.
            val _ = packCache.getOrEnqueue(
                key = key,
                fetchUncompressed = { id, _ -> if (id == transId) transData else thickData },
            )
            testScheduler.advanceUntilIdle()
            val packed = checkNotNull(packCache.get(key))
            val gpuEntry = checkNotNull(gpuCache.getOrUpload(key, packed))
            assertEquals(900, gpuEntry.glId)

            val afterPack = resolveProgressiveTransmissionThickness(
                transmissionTextureId = transId,
                transmissionTransform = key.transmissionTransform,
                thicknessTextureId = thickId,
                thicknessTransform = key.thicknessTransform,
                transmissionTexture = GlesTransmissionThicknessBinding(glId = 101, isTopDown = false),
                thicknessTexture = GlesTransmissionThicknessBinding(glId = 102, isTopDown = false),
                packedTexture = GlesTransmissionThicknessBinding(gpuEntry.glId, gpuEntry.isTopDown),
                packedTransform = gpuEntry.outputTransform,
            )
            assertEquals(900, afterPack.texture?.glId)
            assertEquals(TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS, afterPack.channelMask, 1e-6f)
            assertTrue(afterPack.usingPackedRg)
            assertFalse(afterPack.needsPacking)

            // Retained draw item holding the packed GL texture is scrubbed when evicted from the bounded cache.
            val items = mutableListOf(
                GlesDrawItem<String>(
                    localId = 1L,
                    mesh = "glass",
                    modelMatrix = FloatArray(16).apply {
                        this[0] = 1f
                        this[5] = 1f
                        this[10] = 1f
                        this[15] = 1f
                    },
                    textureGlId = 1,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    repeatU = 1f,
                    repeatV = 1f,
                    offsetU = 0f,
                    offsetV = 0f,
                    cosRot = 1f,
                    sinRot = 0f,
                    alphaCutoff = 0f,
                    glow = 0f,
                    fullbright = false,
                    isTransparent = false,
                    isRigged = false,
                    boneMatrices = null,
                    boneCount = 0,
                    distSq = 1f,
                    isPbr = true,
                    transmissionFactor = 0.9f,
                    transmissionThicknessTexGlId = gpuEntry.glId,
                    hasTransmissionThicknessMap = true,
                    transmissionThicknessChannelMask = afterPack.channelMask,
                ),
            )
            val scrubbedIds = ArrayList<Int>()
            gpuCache.onBeforeDestroyTexture = { oldId ->
                val _ = scrubbedIds.add(oldId)
                val _ = rebindOrClearDrawItemsTexture(items, oldId, replacementGlId = null, whiteTextureId = 1)
            }

            // Insert second entry -> evicts first (maxEntries = 1) and scrubs draw item.
            val key2 = SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
            val packed2 = checkNotNull(packSplitTransmissionThicknessRg(transData, thickData, maxDimension = 8))
            val gpuEntry2 = checkNotNull(gpuCache.getOrUpload(key2, packed2))
            assertEquals(901, gpuEntry2.glId)
            assertEquals(listOf(900), scrubbedIds)
            assertEquals(listOf(900), glOps.deletedIds)
            assertEquals(0, items[0].transmissionThicknessTexGlId)
            assertFalse(items[0].hasTransmissionThicknessMap)
            assertEquals(TransmissionThicknessChannelMask.NONE, items[0].transmissionThicknessChannelMask, 1e-6f)

            // Context loss resets cache without calling glDeleteTexture.
            val deletedBeforeLoss = glOps.deletedIds.size
            gpuCache.resetAfterContextLoss()
            assertEquals(0, gpuCache.size)
            assertEquals(0L, gpuCache.estimatedGpuBytes)
            assertEquals(deletedBeforeLoss, glOps.deletedIds.size)
        } finally {
            packCache.close()
            cacheScope.cancel()
        }
    }

    @Test
    fun `rejects non-unit-periodic distinct KHR transforms and trims on memory pressure and region change`() {
        val glOps = FakeRg8GlOps(nextHandle = 1000)
        val cache = GlesSplitTransmissionThicknessCache(maxEntries = 4, maxBytes = 64 * 1024L, glOps = glOps, isEs3 = true)

        // Distinct non-unit-periodic transforms (rotation != 0) are rejected by cache and progressive selector.
        val unsupportedKey = SplitTransmissionThicknessKey(
            transmissionTextureId = UUID.randomUUID(),
            transmissionTransform = TextureTransform(rotation = 0.5f),
            thicknessTextureId = UUID.randomUUID(),
            thicknessTransform = TextureTransform(),
            targetMaxDimension = 8,
        )
        assertNull(cache.getOrUpload(unsupportedKey, packedRg8WithMips(8, 8, mipCount = 1)))
        assertEquals(0, cache.size)

        val keys = (0 until 4).map {
            SplitTransmissionThicknessKey(UUID.randomUUID(), TextureTransform(), UUID.randomUUID(), TextureTransform(), 8)
        }
        val packed = packedRg8WithMips(8, 8, mipCount = 1)
        for (k in keys) {
            assertNotNull(cache.getOrUpload(k, packed))
        }
        assertEquals(4, cache.size)

        // Moderate trim evicts half via runGlesMemoryTrim.
        runGlesMemoryTrim(
            tier = MemoryTrimTier.MODERATE,
            protectActiveFrame = true,
            trimTextures = { _, _ -> },
            trimAndSweepGeometry = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseTerrainStagingBuffers = {},
            releaseGeometryScratchBuffers = {},
            clearSculptFaceCache = {},
            releasePostTargets = {},
            releaseShadowTargets = {},
            trimSplitTransmissionThickness = { aggressive -> cache.trimMemory(aggressive) },
        )
        assertEquals(2, cache.size)

        // Region change clears remaining entries via runGlesRegionChangeCacheEviction.
        runGlesRegionChangeCacheEviction(
            trimAndSweepGeometry = {},
            clearSculptFaceCache = {},
            evictInactiveTextures = {},
            clearSplitTransmissionThicknessCache = { cache.clear() },
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseGeometryScratchBuffers = {},
        )
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedGpuBytes)
        assertEquals(4, glOps.deletedIds.size)
    }
}
