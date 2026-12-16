package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import com.google.android.filament.Texture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Behavioral unit tests for glTF 2.0 PBR terrain slice orientation, mipmap gating,
 * callback-released [NativeBufferPool] staging uploads, and batched mipmap generation.
 */
class TerrainPbrSliceAndArrayUploadTest {

    private class FakeArrayTex(
        val id: Int,
        val dim: Int,
        val mipPlan: GpuTextures.Companion.UncompressedMipPlan,
    )

    private data class QueuedUpload(
        val texture: FakeArrayTex,
        val layer: Int,
        val dim: Int,
        val buffer: ByteBuffer,
        val callbackExecutor: Executor,
        val callback: Runnable,
    )

    private fun makeRowTaggedRgba(width: Int, height: Int): ByteArray {
        val out = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                out[i] = (y and 0xFF).toByte()
                out[i + 1] = (x and 0xFF).toByte()
                out[i + 2] = ((y * 31 + x) and 0xFF).toByte()
                out[i + 3] = 0xFF.toByte()
            }
        }
        return out
    }

    @Test
    fun resampleRgba8SliceFlips512x512FastPathTopDownAndPreservesWhenFalse() {
        val dim = TERRAIN_PBR_ARRAY_DIMENSION
        val src = makeRowTaggedRgba(dim, dim)
        val srcSnapshot = src.copyOf()

        val unflipped = resampleRgba8Slice(src, dim, dim, dstDim = dim, flipVertical = false)
        assertArrayEquals("flipVertical=false must preserve 512x512 row order", srcSnapshot, unflipped)

        val flipped = resampleRgba8Slice(src, dim, dim, dstDim = dim, flipVertical = true)
        assertNotSame("flipVertical=true must not return input array verbatim", src, flipped)
        assertArrayEquals("flipVertical=true must not mutate source buffer", srcSnapshot, src)

        val rowBytes = dim * 4
        for (dy in 0 until dim) {
            val expectedSrcRow = dim - 1 - dy
            val dstStart = dy * rowBytes
            val srcStart = expectedSrcRow * rowBytes
            // Spot-check first, middle, and last pixel of every row.
            for (x in intArrayOf(0, dim / 2, dim - 1)) {
                for (c in 0..3) {
                    assertEquals(
                        "Row $dy pixel $x channel $c mismatch",
                        srcSnapshot[srcStart + x * 4 + c],
                        flipped[dstStart + x * 4 + c],
                    )
                }
            }
        }
    }

    @Test
    fun resampleRgba8SliceFlipsNon512InputsBothUpscaleAndDownscale() {
        // Upscale 2x2 -> 4x4
        val small = makeRowTaggedRgba(2, 2)
        val upPreserved = resampleRgba8Slice(small, 2, 2, dstDim = 4, flipVertical = false)
        assertEquals(0.toByte(), upPreserved[0]) // dy=0 -> sy=0
        assertEquals(1.toByte(), upPreserved[(3 * 4) * 4]) // dy=3 -> sy=1

        val upFlipped = resampleRgba8Slice(small, 2, 2, dstDim = 4, flipVertical = true)
        assertEquals(1.toByte(), upFlipped[0]) // dy=0 -> sy=1
        assertEquals(1.toByte(), upFlipped[(1 * 4) * 4]) // dy=1 -> sy=1
        assertEquals(0.toByte(), upFlipped[(2 * 4) * 4]) // dy=2 -> sy=0
        assertEquals(0.toByte(), upFlipped[(3 * 4) * 4]) // dy=3 -> sy=0

        // Downscale 8x8 -> 4x4
        val large = makeRowTaggedRgba(8, 8)
        val downPreserved = resampleRgba8Slice(large, 8, 8, dstDim = 4, flipVertical = false)
        assertEquals(0.toByte(), downPreserved[0]) // dy=0 -> sy=0
        assertEquals(2.toByte(), downPreserved[(1 * 4) * 4]) // dy=1 -> sy=2
        assertEquals(6.toByte(), downPreserved[(3 * 4) * 4]) // dy=3 -> sy=6

        val downFlipped = resampleRgba8Slice(large, 8, 8, dstDim = 4, flipVertical = true)
        assertEquals(7.toByte(), downFlipped[0]) // dy=0 -> sy=7-0=7
        assertEquals(5.toByte(), downFlipped[(1 * 4) * 4]) // dy=1 -> sy=7-2=5
        assertEquals(3.toByte(), downFlipped[(2 * 4) * 4]) // dy=2 -> sy=7-4=3
        assertEquals(1.toByte(), downFlipped[(3 * 4) * 4]) // dy=3 -> sy=7-6=1
    }

    @Test
    fun sliceCachePassesNotIsTopDownToResampleForBottomUpAndTopDownTextureData() {
        val observedFlips = Collections.synchronizedList(mutableListOf<Pair<Boolean, Int>>())
        val doneLatch = CountDownLatch(2)
        val cache = TerrainPbrSliceCache(
            dim = 4,
            maxEntries = 8,
            resample = { srcRgba, srcW, srcH, dstDim, flipVertical ->
                observedFlips += flipVertical to srcW
                val result = resampleRgba8Slice(srcRgba, srcW, srcH, dstDim, flipVertical)
                doneLatch.countDown()
                result
            },
        )
        try {
            val bottomUpId = UUID.fromString("10000000-0000-0000-0000-000000000001")
            val topDownId = UUID.fromString("10000000-0000-0000-0000-000000000002")
            val pixels = makeRowTaggedRgba(4, 4)

            val bottomUpData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(pixels.copyOf()),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = false,
            )
            val topDownData = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(pixels.copyOf()),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = true,
            )

            assertNull(cache.requestOrGet(bottomUpId) { bottomUpData })
            assertNull(cache.requestOrGet(topDownId) { topDownData })
            assertTrue("Slice cache coroutines must complete promptly", doneLatch.await(5, TimeUnit.SECONDS))

            // Poll briefly until ready map publishes after resample returns.
            var bottomUpSlice: ByteArray? = null
            var topDownSlice: ByteArray? = null
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while ((bottomUpSlice == null || topDownSlice == null) && System.nanoTime() < deadline) {
                if (bottomUpSlice == null) bottomUpSlice = cache.requestOrGet(bottomUpId) { bottomUpData }
                if (topDownSlice == null) topDownSlice = cache.requestOrGet(topDownId) { topDownData }
                if (bottomUpSlice == null || topDownSlice == null) Thread.sleep(5)
            }

            assertNotNull("Bottom-up slice should be cached", bottomUpSlice)
            assertNotNull("Top-down slice should be cached", topDownSlice)

            // Bottom-up input (isTopDown=false) must be flipped so row 0 has original row 3.
            assertEquals(3.toByte(), bottomUpSlice!![0])
            assertEquals(0.toByte(), bottomUpSlice[(3 * 4) * 4])

            // Already top-down input (isTopDown=true) must keep row 0 as original row 0.
            assertEquals(0.toByte(), topDownSlice!![0])
            assertEquals(3.toByte(), topDownSlice[(3 * 4) * 4])

            assertEquals(setOf(true to 4, false to 4), observedFlips.toSet())
        } finally {
            cache.clear()
        }
    }

    @Test
    fun arrayMipPlanMatchesResolveUncompressedMipPlanForMipmappableAndNonMipmappable() {
        val mipmappable = resolveTerrainPbrArrayMipPlan(dim = TERRAIN_PBR_ARRAY_DIMENSION, supportsRgba8Mipmaps = true)
        assertEquals(
            GpuTextures.resolveUncompressedMipPlan(requestedLevels = 10, formatMipmappable = true),
            mipmappable,
        )
        assertEquals(10, mipmappable.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, mipmappable.usage)
        assertTrue(mipmappable.generateGpuMipmaps)

        val nonMipmappable = resolveTerrainPbrArrayMipPlan(dim = TERRAIN_PBR_ARRAY_DIMENSION, supportsRgba8Mipmaps = false)
        assertEquals(
            GpuTextures.resolveUncompressedMipPlan(requestedLevels = 10, formatMipmappable = false),
            nonMipmappable,
        )
        assertEquals(1, nonMipmappable.levels)
        assertEquals(Texture.Usage.DEFAULT, nonMipmappable.usage)
        assertFalse(nonMipmappable.generateGpuMipmaps)
    }

    @Test
    fun stagingPoolBoundsAreCappedAt1MiBSlabAnd4MiBTotal() {
        val pool = createTerrainPbrStagingPool()
        assertEquals(1 * 1024 * 1024, pool.maxRetainedSlabBytes)
        assertEquals(4L * 1024L * 1024L, pool.maxTotalRetainedBytes)

        val sliceSize = TERRAIN_PBR_ARRAY_DIMENSION * TERRAIN_PBR_ARRAY_DIMENSION * 4 // 1 MiB
        val buffers = List(6) { pool.acquire(sliceSize) }
        for (buf in buffers) {
            pool.release(buf)
        }
        assertEquals("Pool must not retain more than 4 MiB total", 4L * 1024L * 1024L, pool.pooledBytes)
        assertEquals(4, pool.pooledCount)
        pool.clear()
    }

    @Test
    fun backToBackSliceUploadsAcquireDistinctDirectBuffersAndReleaseOnlyOnCallbackOrThrow() {
        val dim = 16
        val sliceBytes = dim * dim * 4
        val pool = NativeBufferPool(
            minSlabBytes = 1024,
            maxRetainedSlabBytes = 4096,
            maxTotalRetainedBytes = 16L * 1024L,
        )
        val uploads = mutableListOf<QueuedUpload>()
        var nextTexId = 1
        var shouldThrowOnNextUpload = false

        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = true,
            stagingPool = pool,
            createTexture = { d, plan -> FakeArrayTex(nextTexId++, d, plan) },
            bindTexture = { _, _ -> },
            uploadSlice = { tex, layer, d, buf, exec, cb ->
                if (shouldThrowOnNextUpload) {
                    shouldThrowOnNextUpload = false
                    throw IllegalStateException("simulated upload failure")
                }
                uploads += QueuedUpload(tex, layer, d, buf, exec, cb)
            },
            generateMipmaps = {},
            destroyTexture = {},
        )

        val slice0 = ByteArray(sliceBytes) { 0x11 }
        val slice1 = ByteArray(sliceBytes) { 0x22 }
        val slice2 = ByteArray(sliceBytes) { 0x33 }
        val slice3 = ByteArray(sliceBytes) { 0x44 }

        // First upload lazily creates normalArrayTex (4 default slices) + uploads slot 0.
        uploader.uploadNormalSlice(0, slice0)
        uploader.uploadNormalSlice(1, slice1)
        uploader.uploadNormalSlice(2, slice2)
        uploader.uploadNormalSlice(3, slice3)

        // 4 initial solid slices + 4 layer slices = 8 concurrent in-flight uploads.
        assertEquals(8, uploads.size)
        assertEquals("No buffer may be returned to pool before completion callbacks run", 0, pool.pooledCount)

        // Every in-flight upload must own a distinct direct native-order ByteBuffer.
        val distinctIdentityBuffers = Collections.newSetFromMap(java.util.IdentityHashMap<ByteBuffer, Boolean>())
        for (u in uploads) {
            assertTrue("Staging buffer must be direct", u.buffer.isDirect)
            assertEquals(ByteOrder.nativeOrder(), u.buffer.order())
            assertEquals(0, u.buffer.position())
            assertEquals(sliceBytes, u.buffer.remaining())
            assertTrue("Concurrent uploads must not share a ByteBuffer", distinctIdentityBuffers.add(u.buffer))
        }

        // Verify the 4 layer slice payloads were not overwritten by subsequent back-to-back uploads.
        assertEquals(0x11.toByte(), uploads[4].buffer.get(0))
        assertEquals(0x22.toByte(), uploads[5].buffer.get(0))
        assertEquals(0x33.toByte(), uploads[6].buffer.get(0))
        assertEquals(0x44.toByte(), uploads[7].buffer.get(0))

        // Running completion callbacks returns buffers to the pool one by one.
        uploads[0].callbackExecutor.execute(uploads[0].callback)
        assertEquals(1, pool.pooledCount)
        uploads[1].callbackExecutor.execute(uploads[1].callback)
        assertEquals(2, pool.pooledCount)

        // Running the same callback twice must be a no-op (single-release guard).
        uploads[1].callbackExecutor.execute(uploads[1].callback)
        assertEquals(2, pool.pooledCount)

        // Release remaining in-flight buffers.
        for (i in 2 until uploads.size) {
            uploads[i].callbackExecutor.execute(uploads[i].callback)
        }
        val pooledBeforeThrow = pool.pooledCount
        assertTrue(pooledBeforeThrow > 0)

        // If uploadSlice throws, the acquired buffer must be returned to the pool immediately.
        shouldThrowOnNextUpload = true
        try {
            uploader.uploadNormalSlice(0, slice0)
            fail("Expected simulated upload failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("simulated upload failure", expected.message)
        }
        assertEquals(
            "Buffer acquired for failed upload must be released immediately in catch",
            pooledBeforeThrow,
            pool.pooledCount,
        )

        uploader.destroy()
        assertEquals("destroy() must clear staging pool", 0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
    }

    @Test
    fun updateDetailBatchesGenerateMipmapsOncePerDirtyArrayAndOmitsWhenNonMipmappable() {
        fun runScenario(supportsMipmaps: Boolean) {
            val dim = 16
            val sliceBytes = dim * dim * 4
            val pool = NativeBufferPool(
                minSlabBytes = 1024,
                maxRetainedSlabBytes = 4096,
                maxTotalRetainedBytes = 16L * 1024L,
            )
            val createdTextures = mutableListOf<FakeArrayTex>()
            val mipmapCalls = mutableListOf<FakeArrayTex>()
            val destroyedTextures = mutableListOf<FakeArrayTex>()
            val callbacks = mutableListOf<Runnable>()

            val uploader = TerrainPbrArrayUploader(
                dim = dim,
                supportsRgba8Mipmaps = supportsMipmaps,
                stagingPool = pool,
                createTexture = { d, plan ->
                    FakeArrayTex(createdTextures.size + 1, d, plan).also { createdTextures += it }
                },
                bindTexture = { _, _ -> },
                uploadSlice = { _, _, _, _, _, cb -> callbacks += cb },
                generateMipmaps = { tex -> mipmapCalls += tex },
                destroyTexture = { tex -> destroyedTextures += tex },
            )

            val matIds = List(4) { i -> UUID(0L, 100L + i) }
            val normIds = List(4) { i -> UUID(0L, 200L + i) }
            val mrIds = List(4) { i -> UUID(0L, 300L + i) }
            val mats = matIds.indices.associate { i ->
                matIds[i] to GltfMaterial(
                    textures = mapOf(
                        TextureSlot.NORMAL to normIds[i],
                        TextureSlot.METALLIC_ROUGHNESS to mrIds[i],
                    ),
                )
            }
            val slices = (normIds + mrIds).associateWith { ByteArray(sliceBytes) { 0x5A } }
            val state = TerrainPbrLayerState(arrayOfNulls<String>(4))
            val info = TerrainInfo(
                detailTextureIds = List(4) { FaceAppearance.NULL_ID },
                startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
                materialIds = matIds,
            )

            fun tick() {
                reconcileTerrainPbrLayers(
                    info = info,
                    state = state,
                    fallbackTexture = "white",
                    requestMaterial = {},
                    peekMaterial = { mats[it] },
                    resolveBaseColorTexture = { null },
                    resolveNormalSlice = { slices[it] },
                    resolveMrSlice = { slices[it] },
                    bindDetailSlot = { _, _ -> },
                    uploadNormalSlice = { slot, rgba -> uploader.uploadNormalSlice(slot, rgba) },
                    uploadMrSlice = { slot, rgba -> uploader.uploadMrSlice(slot, rgba) },
                    updateDetailUse = {},
                    updateNormalUse = {},
                    updateMrUse = {},
                    updateFallbackColor = { _, _, _, _ -> },
                    updateBaseColorFactor = { _, _, _, _ -> },
                    updateRoughnessFactors = {},
                    updateMetallicFactors = {},
                    updateNormalScales = {},
                    updateOcclusionStrengths = {},
                    updateBaseTransform = { _, _ -> },
                    updateBaseRotations = {},
                    updateNormalTransform = { _, _ -> },
                    updateNormalRotations = {},
                    updateMrTransform = { _, _ -> },
                    updateMrRotations = {},
                )
                uploader.flushDirtyMipmaps()
            }

            // Frame 1: all 4 layers upload normal + MR slices (8 slices total + 8 default init slices).
            tick()
            assertEquals(2, createdTextures.size)
            for (tex in createdTextures) {
                if (supportsMipmaps) {
                    assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, tex.mipPlan.usage)
                    assertTrue(tex.mipPlan.levels > 1)
                } else {
                    assertEquals(Texture.Usage.DEFAULT, tex.mipPlan.usage)
                    assertEquals(1, tex.mipPlan.levels)
                }
            }
            if (supportsMipmaps) {
                assertEquals(
                    "4 normal + 4 MR uploads in one frame must trigger at most 1 generateMipmaps per array",
                    2,
                    mipmapCalls.size,
                )
                assertEquals(createdTextures.toSet(), mipmapCalls.toSet())
            } else {
                assertEquals("Non-mipmappable RGBA8 must omit generateMipmaps", 0, mipmapCalls.size)
            }

            // Frame 2: steady state with no new slice uploads -> zero generateMipmaps calls.
            mipmapCalls.clear()
            tick()
            assertEquals("Clean frame must not call generateMipmaps", 0, mipmapCalls.size)

            // Complete queued callbacks so pool retains slabs, then verify destroy() clears pool & textures.
            callbacks.forEach { it.run() }
            assertTrue(pool.pooledCount > 0)
            uploader.destroy()
            assertEquals(2, destroyedTextures.size)
            assertNull(uploader.normalArrayTex)
            assertNull(uploader.mrArrayTex)
            assertEquals(0, pool.pooledCount)
            assertEquals(0L, pool.pooledBytes)
        }

        runScenario(supportsMipmaps = true)
        runScenario(supportsMipmaps = false)
    }
}
