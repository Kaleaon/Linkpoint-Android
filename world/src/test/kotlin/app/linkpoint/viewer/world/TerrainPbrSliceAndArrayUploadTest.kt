package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import com.google.android.filament.Texture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Behavioral unit tests for glTF 2.0 PBR terrain slice orientation, mipmap gating,
 * callback-released [NativeBufferPool] staging uploads, and batched mipmap generation.
 */
class TerrainPbrSliceAndArrayUploadTest {

    private class FakeArrayTex(
        val id: Int,
        val dim: Int,
        val mipPlan: GpuTextures.Companion.UncompressedMipPlan,
        val isSrgb: Boolean = false,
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

        // Downscale 8x8 -> 4x4 (area-box averages each 2x2 block of rows: 0&1->1, 2&3->3, 4&5->5, 6&7->7).
        val large = makeRowTaggedRgba(8, 8)
        val downPreserved = resampleRgba8Slice(large, 8, 8, dstDim = 4, flipVertical = false)
        assertEquals(1.toByte(), downPreserved[0]) // dy=0 -> avg(0,1)=0.5 -> 1
        assertEquals(3.toByte(), downPreserved[(1 * 4) * 4]) // dy=1 -> avg(2,3)=2.5 -> 3
        assertEquals(7.toByte(), downPreserved[(3 * 4) * 4]) // dy=3 -> avg(6,7)=6.5 -> 7

        val downFlipped = resampleRgba8Slice(large, 8, 8, dstDim = 4, flipVertical = true)
        assertEquals(7.toByte(), downFlipped[0]) // dy=0 -> avg(7,6)=6.5 -> 7
        assertEquals(5.toByte(), downFlipped[(1 * 4) * 4]) // dy=1 -> avg(5,4)=4.5 -> 5
        assertEquals(3.toByte(), downFlipped[(2 * 4) * 4]) // dy=2 -> avg(3,2)=2.5 -> 3
        assertEquals(1.toByte(), downFlipped[(3 * 4) * 4]) // dy=3 -> avg(1,0)=0.5 -> 1
    }

    @Test
    fun sliceCachePassesNotIsTopDownToResampleForBottomUpAndTopDownTextureData() {
        val observedFlips = Collections.synchronizedList(mutableListOf<Pair<Boolean, Int>>())
        val doneLatch = CountDownLatch(2)
        val settledLatch = CountDownLatch(2)
        val cache = TerrainPbrSliceCache(
            onJobSettled = { settledLatch.countDown() },
            dim = 4,
            maxEntries = 8,
            resample = { srcRgba, srcW, srcH, dstDim, flipVertical, usage ->
                observedFlips += flipVertical to srcW
                val result = resampleRgba8Slice(srcRgba, srcW, srcH, dstDim, flipVertical, usage)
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
            // onJobSettled fires after the ready map publishes, so this
            // latch replaces polling for the published slices.
            assertTrue("Slice cache jobs must settle promptly", settledLatch.await(5, TimeUnit.SECONDS))
            val bottomUpSlice = cache.requestOrGet(bottomUpId) { bottomUpData }
            val topDownSlice = cache.requestOrGet(topDownId) { topDownData }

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
            uploadSlice = { tex, layer, _, d, _, buf, exec, cb ->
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
                supportsSrgb8A8Mipmaps = supportsMipmaps,
                stagingPool = pool,
                createTexture = { d, plan ->
                    FakeArrayTex(createdTextures.size + 1, d, plan, isSrgb = false).also { createdTextures += it }
                },
                createSrgbTexture = { d, plan ->
                    FakeArrayTex(createdTextures.size + 1, d, plan, isSrgb = true).also { createdTextures += it }
                },
                bindTexture = { _, _ -> },
                uploadSlice = { _, _, _, _, _, _, _, cb -> callbacks += cb },
                generateMipmaps = { tex -> mipmapCalls += tex },
                destroyTexture = { tex -> destroyedTextures += tex },
            )

            val matIds = List(4) { i -> UUID(0L, 100L + i) }
            val detailIds = List(4) { i -> UUID(0L, 150L + i) }
            val normIds = List(4) { i -> UUID(0L, 200L + i) }
            val mrIds = List(4) { i -> UUID(0L, 300L + i) }
            val emissiveIds = List(4) { i -> UUID(0L, 400L + i) }
            val mats = matIds.indices.associate { i ->
                matIds[i] to GltfMaterial(
                    emissive = floatArrayOf(1f, 0.5f, 0.25f),
                    emissiveStrength = 2f,
                    textures = mapOf(
                        TextureSlot.BASE_COLOR to detailIds[i],
                        TextureSlot.NORMAL to normIds[i],
                        TextureSlot.METALLIC_ROUGHNESS to mrIds[i],
                        TextureSlot.EMISSIVE to emissiveIds[i],
                    ),
                )
            }
            val slices = (detailIds + normIds + mrIds + emissiveIds).associateWith { ByteArray(sliceBytes) { 0x5A } }
            val state = TerrainPbrLayerState()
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
                    requestMaterial = {},
                    peekMaterial = { mats[it] },
                    resolveDetailSlice = { slices[it] },
                    resolveNormalSlice = { slices[it] },
                    resolveMrSlice = { slices[it] },
                    resolveEmissiveSlice = { slices[it] },
                    uploadDetailSlice = { slot, rgba -> uploader.uploadDetailSlice(slot, rgba) },
                    uploadNormalSlice = { slot, rgba -> uploader.uploadNormalSlice(slot, rgba) },
                    uploadMrSlice = { slot, rgba -> uploader.uploadMrSlice(slot, rgba) },
                    uploadEmissiveSlice = { slot, rgba -> uploader.uploadEmissiveSlice(slot, rgba) },
                    updateDetailUse = {},
                    updateNormalUse = {},
                    updateMrUse = {},
                    updateEmissiveUse = {},
                    updateFallbackColor = { _, _, _, _ -> },
                    updateBaseColorFactor = { _, _, _, _ -> },
                    updateEmissiveFactor = { _, _, _, _ -> },
                    updateRoughnessFactors = {},
                    updateMetallicFactors = {},
                    updateNormalScales = {},
                    updateOcclusionStrengths = {},
                    updateBaseTransform = { _, _ -> },
                    updateBaseOffsets = {},
                    updateNormalTransform = { _, _ -> },
                    updateNormalOffsets = {},
                    updateMrTransform = { _, _ -> },
                    updateMrOffsets = {},
                    updateEmissiveTransform = { _, _ -> },
                    updateEmissiveOffsets = {},
                )
                uploader.flushDirtyMipmaps()
            }

            // Frame 1: all 4 layers upload detail + normal + MR + emissive slices.
            tick()
            assertEquals(4, createdTextures.size)
            assertTrue("Detail array must be created in sRGB", uploader.detailArrayTex!!.isSrgb)
            assertFalse("Normal array must be created in linear RGBA8", uploader.normalArrayTex!!.isSrgb)
            assertFalse("MR array must be created in linear RGBA8", uploader.mrArrayTex!!.isSrgb)
            assertTrue("Emissive array must be created in sRGB", uploader.emissiveArrayTex!!.isSrgb)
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
                    "4 detail + 4 normal + 4 MR + 4 emissive uploads in one frame must trigger at most 1 generateMipmaps per array",
                    4,
                    mipmapCalls.size,
                )
                assertEquals(createdTextures.toSet(), mipmapCalls.toSet())
            } else {
                assertEquals("Non-mipmappable formats must omit generateMipmaps", 0, mipmapCalls.size)
            }

            // Frame 2: steady state with no new slice uploads -> zero generateMipmaps calls.
            mipmapCalls.clear()
            tick()
            assertEquals("Clean frame must not call generateMipmaps", 0, mipmapCalls.size)

            // Complete queued callbacks so pool retains slabs, then verify destroy() clears pool & textures.
            callbacks.forEach { it.run() }
            assertTrue(pool.pooledCount > 0)
            uploader.destroy()
            assertEquals(4, destroyedTextures.size)
            assertNull(uploader.detailArrayTex)
            assertNull(uploader.normalArrayTex)
            assertNull(uploader.mrArrayTex)
            assertNull(uploader.emissiveArrayTex)
            assertEquals(0, pool.pooledCount)
            assertEquals(0L, pool.pooledBytes)
        }

        runScenario(supportsMipmaps = true)
        runScenario(supportsMipmaps = false)
    }

    @Test
    fun detailAndEmissiveArrayLifecycleUsesSrgbMipPlanDetachesAndDestroysCleanly() {
        val dim = 8
        val sliceBytes = dim * dim * 4
        val pool = NativeBufferPool(
            minSlabBytes = 256,
            maxRetainedSlabBytes = 1024,
            maxTotalRetainedBytes = 8L * 1024L,
        )
        val bindings = mutableListOf<Pair<String, FakeArrayTex>>()
        val uploads = mutableListOf<QueuedUpload>()
        val mipmapCalls = mutableListOf<FakeArrayTex>()
        val destroyed = mutableListOf<FakeArrayTex>()
        var nextId = 1

        // Linear RGBA8 mipmaps enabled, sRGB mipmaps disabled -> verifies independent mip plan gating.
        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = false,
            stagingPool = pool,
            createTexture = { d, plan -> FakeArrayTex(nextId++, d, plan, isSrgb = false) },
            createSrgbTexture = { d, plan -> FakeArrayTex(nextId++, d, plan, isSrgb = true) },
            bindTexture = { name, tex -> bindings += name to tex },
            uploadSlice = { tex, layer, _, d, _, buf, exec, cb ->
                uploads += QueuedUpload(tex, layer, d, buf, exec, cb)
            },
            generateMipmaps = { mipmapCalls += it },
            destroyTexture = { destroyed += it },
        )

        val detailPayload = ByteArray(sliceBytes) { 0x3A }
        val emissivePayload = ByteArray(sliceBytes) { 0x6C }
        val normalPayload = ByteArray(sliceBytes) { 0x7F }

        uploader.uploadDetailSlice(1, detailPayload)
        uploader.uploadEmissiveSlice(2, emissivePayload)
        uploader.uploadNormalSlice(0, normalPayload)

        val detailTex = uploader.detailArrayTex
        val emissiveTex = uploader.emissiveArrayTex
        val normalTex = uploader.normalArrayTex
        assertNotNull(detailTex)
        assertNotNull(emissiveTex)
        assertNotNull(normalTex)
        assertTrue(detailTex!!.isSrgb)
        assertTrue(emissiveTex!!.isSrgb)
        assertFalse(normalTex!!.isSrgb)
        assertEquals(1, detailTex.mipPlan.levels)
        assertEquals(1, emissiveTex.mipPlan.levels)
        assertTrue(normalTex.mipPlan.levels > 1)
        assertEquals(
            listOf("uDetailArray" to detailTex, "uEmissiveArray" to emissiveTex, "uNormalArray" to normalTex),
            bindings,
        )

        // Only the linear normal array may run generateMipmaps when supportsSrgb8A8Mipmaps=false.
        uploader.flushDirtyMipmaps()
        assertEquals(listOf(normalTex), mipmapCalls)

        // Verify detachArrays returns all arrays and clears internal references.
        val detached = uploader.detachArrays()
        assertEquals(detailTex, detached.detail)
        assertEquals(normalTex, detached.normal)
        assertNull(detached.mr)
        assertEquals(emissiveTex, detached.emissive)
        assertNull(uploader.detailArrayTex)
        assertNull(uploader.normalArrayTex)
        assertNull(uploader.emissiveArrayTex)

        // Re-uploading after detach creates fresh arrays, and destroy() releases them + clears pool.
        uploads.forEach { it.callbackExecutor.execute(it.callback) }
        uploader.uploadDetailSlice(0, detailPayload)
        uploader.uploadEmissiveSlice(3, emissivePayload)
        val recreatedDetail = uploader.detailArrayTex!!
        val recreatedEmissive = uploader.emissiveArrayTex!!
        assertNotSame(detailTex, recreatedDetail)
        assertNotSame(emissiveTex, recreatedEmissive)

        uploader.destroy()
        assertEquals(listOf(recreatedDetail, recreatedEmissive), destroyed)
        assertEquals(0, pool.pooledCount)
    }

    @Test
    fun reconcileTerrainPbrLayersScalesEmissiveFactorWithStrengthAndHandlesFallbackWithoutTexture() {
        val matTexturedGlowId = UUID.fromString("12121212-0000-0000-0000-000000000001")
        val matSolidGlowId = UUID.fromString("12121212-0000-0000-0000-000000000002")
        val matSanitizedGlowId = UUID.fromString("12121212-0000-0000-0000-000000000003")
        val emissiveTexId = UUID.fromString("34343434-0000-0000-0000-000000000001")
        val emissiveSlice = ByteArray(16) { 0x80.toByte() }

        // Direct unit check on resolveTerrainEmissiveFactor clamping and HDR scaling.
        assertArrayEquals(
            floatArrayOf(2.5f, 1.25f, 0.5f),
            resolveTerrainEmissiveFactor(floatArrayOf(1.0f, 0.5f, 0.2f), emissiveStrength = 2.5f),
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0f),
            resolveTerrainEmissiveFactor(floatArrayOf(1.0f, 1.0f, 1.0f), emissiveStrength = -3f),
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(0f, 0.4f, 0f),
            resolveTerrainEmissiveFactor(floatArrayOf(Float.NaN, 0.4f, -0.5f), emissiveStrength = Float.POSITIVE_INFINITY),
            1e-6f,
        )

        val materials = mapOf(
            // Layer 0: HDR emissiveFactor * emissiveStrength + emissiveTexture + KHR_texture_transform.
            matTexturedGlowId to GltfMaterial(
                emissive = floatArrayOf(1.0f, 0.5f, 0.25f),
                emissiveStrength = 4.0f,
                textures = mapOf(TextureSlot.EMISSIVE to emissiveTexId),
                transforms = mapOf(TextureSlot.EMISSIVE to TextureTransform(0.25f, 0.75f, 2f, 3f, 0f)),
            ),
            // Layer 1: solid emissive factor with NO emissiveTexture -> factor stands alone, uEmissiveUse = false.
            matSolidGlowId to GltfMaterial(
                emissive = floatArrayOf(0.2f, 0.6f, 1.0f),
                emissiveStrength = 3.0f,
            ),
            // Layer 2: zero emissiveStrength silences emissiveFactor.
            matSanitizedGlowId to GltfMaterial(
                emissive = floatArrayOf(1.0f, 1.0f, 1.0f),
                emissiveStrength = 0.0f,
            ),
        )

        val state = TerrainPbrLayerState()
        val uploadedEmissiveSlots = mutableListOf<Int>()
        val lastEmissiveUse = BooleanArray(4)
        val lastEmissiveFactors = Array(4) { floatArrayOf(0f, 0f, 0f) }
        val lastEmissiveXforms = Array(4) { TerrainAffineTransform.IDENTITY }
        var emissiveOffsetUpdates = 0
        val unboundIds = mutableListOf<UUID>()

        fun tick(info: TerrainInfo) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                resolveDetailSlice = { null },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                resolveEmissiveSlice = { if (it == emissiveTexId) emissiveSlice else null },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                uploadEmissiveSlice = { slot, _ -> uploadedEmissiveSlots += slot },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateEmissiveUse = { it.copyInto(lastEmissiveUse) },
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateEmissiveFactor = { slot, r, g, b -> lastEmissiveFactors[slot] = floatArrayOf(r, g, b) },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                updateEmissiveTransform = { slot, xf -> lastEmissiveXforms[slot] = xf },
                updateEmissiveOffsets = { emissiveOffsetUpdates++ },
                onUnbindTexture = { unboundIds += it },
            )
        }

        val info = TerrainInfo(
            detailTextureIds = List(4) { FaceAppearance.NULL_ID },
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matTexturedGlowId, matSolidGlowId, matSanitizedGlowId, null),
            materialTransforms = listOf(
                TextureTransform(0f, 0f, 2f, 2f, 0f),
                TextureTransform(),
                TextureTransform(),
                TextureTransform(),
            ),
        )
        tick(info)

        // Layer 0: textured emissive active with HDR factor (4, 2, 1) and composed transform.
        assertEquals(listOf(0), uploadedEmissiveSlots)
        assertTrue(lastEmissiveUse[0])
        assertArrayEquals(floatArrayOf(4.0f, 2.0f, 1.0f), lastEmissiveFactors[0], 1e-6f)
        assertEquals(4f, lastEmissiveXforms[0].m00, 1e-6f)
        assertEquals(6f, lastEmissiveXforms[0].m11, 1e-6f)
        assertEquals(0.25f, lastEmissiveXforms[0].offsetU, 1e-6f)
        assertEquals(0.75f, lastEmissiveXforms[0].offsetV, 1e-6f)
        assertEquals(1, emissiveOffsetUpdates)

        // Layer 1: no emissive texture -> uEmissiveUse = false, factor stands alone (0.6, 1.8, 3.0).
        assertFalse(lastEmissiveUse[1])
        assertArrayEquals(floatArrayOf(0.6f, 1.8f, 3.0f), lastEmissiveFactors[1], 1e-5f)

        // Layer 2: zero emissiveStrength -> (0, 0, 0).
        assertFalse(lastEmissiveUse[2])
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), lastEmissiveFactors[2], 1e-6f)

        // Layer 3: legacy layer -> (0, 0, 0) and uEmissiveUse = false.
        assertFalse(lastEmissiveUse[3])
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), lastEmissiveFactors[3], 1e-6f)

        // Active texture collector includes emissive texture UUID.
        val active = LinkedHashSet<UUID>()
        state.collectActiveTextures(active)
        assertTrue(emissiveTexId in active)

        // Switching layer 0 back to legacy unbinds emissive texture and zeroes emissive factor.
        tick(
            TerrainInfo(
                detailTextureIds = info.detailTextureIds,
                startHeights = info.startHeights,
                heightRanges = info.heightRanges,
                materialIds = listOf(null, matSolidGlowId, matSanitizedGlowId, null),
            ),
        )
        assertFalse(lastEmissiveUse[0])
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), lastEmissiveFactors[0], 1e-6f)
        assertTrue(emissiveTexId in unboundIds)
    }

    @Test
    fun resetTerrainPbrCachesResetsEmissiveAndOcclusionTransformsAndOffsetsToIdentity() {
        val matRotatedId = UUID.fromString("56565656-0000-0000-0000-000000000001")
        val matIdentityId = UUID.fromString("56565656-0000-0000-0000-000000000002")
        val emissiveTexId = UUID.fromString("56565656-0000-0000-0000-000000000010")
        val occTexId = UUID.fromString("56565656-0000-0000-0000-000000000011")
        val slice = ByteArray(16) { 0x7F }

        val materials = mapOf(
            matRotatedId to GltfMaterial(
                emissive = floatArrayOf(0.5f, 0.25f, 1.0f),
                emissiveStrength = 2.0f,
                occlusionStrength = 0.8f,
                textures = mapOf(
                    TextureSlot.EMISSIVE to emissiveTexId,
                    TextureSlot.OCCLUSION to occTexId,
                ),
                transforms = mapOf(
                    TextureSlot.EMISSIVE to TextureTransform(0.3f, 0.6f, 2f, 3f, 0f),
                    TextureSlot.OCCLUSION to TextureTransform(0.15f, 0.45f, 4f, 5f, 0f),
                ),
            ),
            matIdentityId to GltfMaterial(
                emissive = floatArrayOf(1.0f, 1.0f, 1.0f),
                occlusionStrength = 0.5f,
                textures = mapOf(
                    TextureSlot.EMISSIVE to emissiveTexId,
                    TextureSlot.OCCLUSION to occTexId,
                ),
            ),
        )

        val state = TerrainPbrLayerState()
        val gpuFloat3 = mutableMapOf<String, FloatArray>()
        val gpuFloat4 = mutableMapOf<String, FloatArray>()
        val unboundIds = mutableListOf<UUID>()

        fun tick(matId: UUID) {
            reconcileTerrainPbrLayers(
                info = TerrainInfo(
                    detailTextureIds = List(4) { FaceAppearance.NULL_ID },
                    startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                    heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
                    materialIds = listOf(matId, null, null, null),
                ),
                state = state,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                resolveDetailSlice = { null },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                resolveOcclusionSlice = { if (it == occTexId) slice else null },
                resolveEmissiveSlice = { if (it == emissiveTexId) slice else null },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                uploadOcclusionSlice = { _, _ -> },
                uploadEmissiveSlice = { _, _ -> },
                updateDetailUse = { a -> gpuFloat4["uDetailUse"] = FloatArray(4) { if (a[it]) 1f else 0f } },
                updateNormalUse = { a -> gpuFloat4["uNormalUse"] = FloatArray(4) { if (a[it]) 1f else 0f } },
                updateMrUse = { a -> gpuFloat4["uMrUse"] = FloatArray(4) { if (a[it]) 1f else 0f } },
                updateOcclusionUse = { f -> gpuFloat4["uOcclusionUse"] = f.copyOf() },
                updateEmissiveUse = { a -> gpuFloat4["uEmissiveUse"] = FloatArray(4) { if (a[it]) 1f else 0f } },
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateEmissiveFactor = { slot, r, g, b -> gpuFloat3["uEmissiveFactor$slot"] = floatArrayOf(r, g, b) },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                updateOcclusionTransform = { slot, xf ->
                    gpuFloat4["uOcclusionXform$slot"] = floatArrayOf(xf.m00, xf.m01, xf.m10, xf.m11)
                },
                updateOcclusionOffsets = { xfs ->
                    gpuFloat4["uOcclusionOffset01"] = floatArrayOf(xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    gpuFloat4["uOcclusionOffset23"] = floatArrayOf(xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                updateEmissiveTransform = { slot, xf ->
                    gpuFloat4["uEmissiveXform$slot"] = floatArrayOf(xf.m00, xf.m01, xf.m10, xf.m11)
                },
                updateEmissiveOffsets = { xfs ->
                    gpuFloat4["uEmissiveOffset01"] = floatArrayOf(xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    gpuFloat4["uEmissiveOffset23"] = floatArrayOf(xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
            )
        }

        // Apply non-identity emissive and occlusion transforms to GPU uniforms.
        tick(matRotatedId)
        assertArrayEquals(floatArrayOf(2f, 0f, 0f, 3f), gpuFloat4["uEmissiveXform0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.3f, 0.6f, 0f, 0f), gpuFloat4["uEmissiveOffset01"], 1e-6f)
        assertArrayEquals(floatArrayOf(4f, 0f, 0f, 5f), gpuFloat4["uOcclusionXform0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.15f, 0.45f, 0f, 0f), gpuFloat4["uOcclusionOffset01"], 1e-6f)

        // Resetting caches must reset all transform/offset/factor/use GPU uniforms alongside pbrState.
        var sliceCacheResetCount = 0
        resetTerrainPbrCaches(
            state = state,
            onUnbindTexture = { unboundIds += it },
            resetSliceCache = { sliceCacheResetCount++ },
            isMaterialAlive = { true },
            setFloat3 = { name, x, y, z -> gpuFloat3[name] = floatArrayOf(x, y, z) },
            setFloat4 = { name, x, y, z, w -> gpuFloat4[name] = floatArrayOf(x, y, z, w) },
        )
        assertEquals(1, sliceCacheResetCount)
        assertTrue(emissiveTexId in unboundIds)
        assertTrue(occTexId in unboundIds)
        for (i in 0..3) {
            assertArrayEquals(floatArrayOf(0f, 0f, 0f), gpuFloat3["uEmissiveFactor$i"], 1e-6f)
            assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), gpuFloat4["uEmissiveXform$i"], 1e-6f)
            assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), gpuFloat4["uOcclusionXform$i"], 1e-6f)
        }
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uEmissiveOffset01"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uEmissiveOffset23"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uOcclusionOffset01"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uOcclusionOffset23"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uDetailUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uNormalUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uMrUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uOcclusionUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uEmissiveUse"], 1e-6f)

        // Subsequent material with IDENTITY transforms relies on the reset GPU uniforms staying identity.
        tick(matIdentityId)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), gpuFloat4["uEmissiveXform0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uEmissiveOffset01"], 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), gpuFloat4["uOcclusionXform0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), gpuFloat4["uOcclusionOffset01"], 1e-6f)

        // Dead material instance must skip uniform writes while still clearing state and slice cache.
        var uniformWritesWhileDead = 0
        resetTerrainPbrCaches(
            state = state,
            resetSliceCache = { sliceCacheResetCount++ },
            isMaterialAlive = { false },
            setFloat3 = { _, _, _, _ -> uniformWritesWhileDead++ },
            setFloat4 = { _, _, _, _, _ -> uniformWritesWhileDead++ },
        )
        assertEquals(2, sliceCacheResetCount)
        assertEquals(0, uniformWritesWhileDead)
        assertFalse(state.emissiveApplied[0])
        assertFalse(state.occlusionApplied[0])
    }

    @Test
    fun resolveTerrainSrgbArrayMipmappableUsesRgba8CapabilityWhenSrgb8A8Unsupported() {
        assertTrue(
            resolveTerrainSrgbArrayMipmappable(
                supportsSrgb8A8 = true,
                supportsSrgb8A8Mipmaps = true,
                supportsRgba8Mipmaps = false,
            ),
        )
        assertFalse(
            resolveTerrainSrgbArrayMipmappable(
                supportsSrgb8A8 = true,
                supportsSrgb8A8Mipmaps = false,
                supportsRgba8Mipmaps = true,
            ),
        )
        assertTrue(
            "RGBA8 fallback must use supportsRgba8Mipmaps instead of supportsSrgb8A8Mipmaps",
            resolveTerrainSrgbArrayMipmappable(
                supportsSrgb8A8 = false,
                supportsSrgb8A8Mipmaps = false,
                supportsRgba8Mipmaps = true,
            ),
        )
        assertFalse(
            resolveTerrainSrgbArrayMipmappable(
                supportsSrgb8A8 = false,
                supportsSrgb8A8Mipmaps = true,
                supportsRgba8Mipmaps = false,
            ),
        )
    }

    @Test
    fun sliceCacheEvictAllFreesUploadedSlicesAndPreservesSameFrameSharedUuids() {
        val dim = 4
        val sample = TextureData(
            width = dim,
            height = dim,
            hasAlpha = false,
            levels = listOf(ByteArray(dim * dim * 4) { 0x42 }),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )
        val cache = TerrainPbrSliceCache(
            dim = dim,
            maxEntries = 4,
            dispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        )
        try {
            val sharedId = UUID.fromString("78787878-0000-0000-0000-000000000001")
            val uniqueIds = List(8) { i -> UUID.fromString("78787878-0000-0000-0000-00000000001$i") }
            var fetchCalls = 0
            val fetched = mutableSetOf<UUID>()

            // First batch of 4 slices (including sharedId) populates cache; reading sharedId twice in the
            // same reconcile pass hits cache both times before post-upload evictAll clears the batch.
            assertNull(
                cache.requestOrGet(sharedId) {
                    fetchCalls++
                    sample
                },
            )
            assertEquals(1, fetchCalls)
            val firstHit = cache.requestOrGet(sharedId) {
                fetchCalls++
                sample
            }
            val secondHit = cache.requestOrGet(sharedId) {
                fetchCalls++
                sample
            }
            assertNotNull(firstHit)
            assertNotNull(secondHit)
            assertEquals("Same-frame shared UUID must hit sliceCache without re-fetching", 1, fetchCalls)

            fetched += sharedId
            cache.evictAll(fetched)
            assertEquals("Post-upload evictAll must release uploaded slices", 0, cache.readyCount)

            // Process 8 more slices in batches of 4 without any eviction thrashing.
            for (batch in uniqueIds.chunked(4)) {
                val uploaded = mutableListOf<UUID>()
                for (id in batch) {
                    assertNull(cache.requestOrGet(id) { sample })
                }
                assertEquals(4, cache.readyCount)
                for (id in batch) {
                    assertNotNull(cache.requestOrGet(id) { sample })
                    uploaded += id
                }
                cache.evictAll(uploaded)
                assertEquals(0, cache.readyCount)
            }
        } finally {
            cache.clear()
        }
    }

    @Test
    fun stagingPoolBoundsScaleDownForConstrainedTierAndResizeAtRuntime() {
        val constrainedPool = createTerrainPbrStagingPool(DeviceTier.CONSTRAINED)
        val expectedConstrainedSlab = 256 * 256 * 4
        val expectedConstrainedTotal = expectedConstrainedSlab.toLong() * 4L
        assertEquals(expectedConstrainedSlab, constrainedPool.maxRetainedSlabBytes)
        assertEquals(expectedConstrainedTotal, constrainedPool.maxTotalRetainedBytes)

        // 256 KiB slices pool up to 4 slabs (1 MiB total).
        val smallBuffers = List(6) { constrainedPool.acquire(expectedConstrainedSlab) }
        smallBuffers.forEach { constrainedPool.release(it) }
        assertEquals(expectedConstrainedTotal, constrainedPool.pooledBytes)
        assertEquals(4, constrainedPool.pooledCount)

        // 1 MiB (512x512) slabs must not be retained in the constrained pool.
        val oversized = constrainedPool.acquire(1 * 1024 * 1024)
        constrainedPool.release(oversized)
        assertEquals(expectedConstrainedTotal, constrainedPool.pooledBytes)
        assertEquals(4, constrainedPool.pooledCount)

        // Runtime tier resize on TerrainPbrArrayUploader updates stagingPool bounds cleanly.
        val standardUploader = TerrainPbrArrayUploader(
            dim = TERRAIN_PBR_ARRAY_DIMENSION,
            supportsRgba8Mipmaps = false,
            stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD),
            createTexture = { d, plan -> FakeArrayTex(1, d, plan) },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, exec, cb -> exec.execute(cb) },
            generateMipmaps = {},
            destroyTexture = {},
        )
        assertEquals(TERRAIN_PBR_STAGING_MAX_SLAB_BYTES, standardUploader.stagingPool.maxRetainedSlabBytes)
        assertEquals(TERRAIN_PBR_STAGING_MAX_TOTAL_BYTES, standardUploader.stagingPool.maxTotalRetainedBytes)

        standardUploader.updateStagingLimits(DeviceTier.CONSTRAINED)
        assertEquals(expectedConstrainedSlab, standardUploader.stagingPool.maxRetainedSlabBytes)
        assertEquals(expectedConstrainedTotal, standardUploader.stagingPool.maxTotalRetainedBytes)

        standardUploader.destroy()
        constrainedPool.clear()
    }

    @Test
    fun moderateTrimClearsCpuMrAndOcclusionSlicesAndReFetchesCompanionChannelOnPartialUpdate() {
        val dim = 2
        val sliceBytes = dim * dim * 4
        val pool = NativeBufferPool(
            minSlabBytes = 256,
            maxRetainedSlabBytes = 1024,
            maxTotalRetainedBytes = 4L * 1024L,
        )
        val uploadedPayloads = mutableListOf<ByteArray>()
        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = false,
            stagingPool = pool,
            createTexture = { d, plan -> FakeArrayTex(1, d, plan) },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, buf, exec, cb ->
                val copy = ByteArray(buf.remaining())
                val _ = buf.get(copy)
                uploadedPayloads += copy
                exec.execute(cb)
            },
            generateMipmaps = {},
            destroyTexture = {},
        )

        val mrId1 = UUID.fromString("88888888-0000-0000-0000-000000000001")
        val mrId2 = UUID.fromString("88888888-0000-0000-0000-000000000002")
        val occId1 = UUID.fromString("88888888-0000-0000-0000-000000000011")
        val occId2 = UUID.fromString("88888888-0000-0000-0000-000000000012")
        val matInitialId = UUID.fromString("88888888-0000-0000-0000-000000000101")
        val matOccUpdatedId = UUID.fromString("88888888-0000-0000-0000-000000000102")
        val matMrUpdatedId = UUID.fromString("88888888-0000-0000-0000-000000000103")

        fun solidSlice(r: Int, g: Int, b: Int, a: Int): ByteArray = ByteArray(sliceBytes).also { out ->
            for (p in 0 until dim * dim) {
                out[p * 4] = r.toByte()
                out[p * 4 + 1] = g.toByte()
                out[p * 4 + 2] = b.toByte()
                out[p * 4 + 3] = a.toByte()
            }
        }

        val mrSlice1 = solidSlice(0x10, 0x20, 0x30, 0xFF)
        val mrSlice2 = solidSlice(0x40, 0x50, 0x60, 0xFF)
        val occSlice1 = solidSlice(0x70, 0x70, 0x70, 0xFF)
        val occSlice2 = solidSlice(0x90, 0x90, 0x90, 0xFF)

        val materials = mapOf(
            matInitialId to GltfMaterial(
                occlusionStrength = 0.8f,
                textures = mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrId1,
                    TextureSlot.OCCLUSION to occId1,
                ),
            ),
            matOccUpdatedId to GltfMaterial(
                occlusionStrength = 0.8f,
                textures = mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrId1,
                    TextureSlot.OCCLUSION to occId2,
                ),
            ),
            matMrUpdatedId to GltfMaterial(
                occlusionStrength = 0.8f,
                textures = mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrId2,
                    TextureSlot.OCCLUSION to occId2,
                ),
            ),
        )
        val availableSlices = mutableMapOf(
            mrId1 to mrSlice1,
            occId1 to occSlice1,
        )
        val mrLookups = mutableListOf<UUID>()
        val occLookups = mutableListOf<UUID>()
        val state = TerrainPbrLayerState()

        fun tick(matId: UUID) {
            reconcileTerrainPbrLayers(
                info = TerrainInfo(
                    detailTextureIds = List(4) { FaceAppearance.NULL_ID },
                    startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                    heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
                    materialIds = listOf(matId, null, null, null),
                ),
                state = state,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                resolveDetailSlice = { null },
                resolveNormalSlice = { null },
                resolveMrSlice = { id ->
                    mrLookups += id
                    availableSlices[id]
                },
                resolveOcclusionSlice = { id ->
                    occLookups += id
                    availableSlices[id]
                },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { slot, rgba -> uploader.uploadMrSlice(slot, rgba) },
                uploadOcclusionSlice = { slot, rgba -> uploader.uploadOcclusionSlice(slot, rgba) },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateOcclusionUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                hasMrCompanionSlice = { slot -> uploader.hasMrRgbSlice(slot) },
                hasOcclusionCompanionSlice = { slot -> uploader.hasOccAlphaSlice(slot) },
            )
        }

        // 1. Initial upload populates both mrRgbSlices[0] and occAlphaSlices[0].
        tick(matInitialId)
        assertEquals(1, uploader.mrRgbSliceCount)
        assertEquals(1, uploader.occAlphaSliceCount)
        val initialMrTex = uploader.mrArrayTex!!

        // 2. Moderate trim frees CPU slice caches without detaching GPU mrArrayTex.
        uploader.clearCpuSlices()
        assertEquals(0, uploader.mrRgbSliceCount)
        assertEquals(0, uploader.occAlphaSliceCount)
        assertSame("Moderate trim must keep GPU mrArrayTex bound", initialMrTex, uploader.mrArrayTex)

        // 3. Steady-state tick does not re-fetch anything while slot channels are unchanged.
        mrLookups.clear()
        occLookups.clear()
        tick(matInitialId)
        assertTrue(mrLookups.isEmpty())
        assertTrue(occLookups.isEmpty())

        // 4. Updating ONLY occlusion on slot 0 after moderate trim must re-fetch companion mrId1 and composite both.
        availableSlices.clear()
        availableSlices[occId2] = occSlice2
        uploadedPayloads.clear()
        tick(matOccUpdatedId)
        assertTrue("Companion MR must be re-requested when occlusion uploads with empty mrRgbSlices", mrId1 in mrLookups)
        assertFalse("mrApplied[0] must clear while companion mrId1 re-fetches", state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])

        availableSlices[mrId1] = mrSlice1
        tick(matOccUpdatedId)
        assertTrue(state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])
        val compositedAfterOccUpdate = uploadedPayloads.last()
        assertEquals(0x10.toByte(), compositedAfterOccUpdate[0])
        assertEquals(0x20.toByte(), compositedAfterOccUpdate[1])
        assertEquals(0x30.toByte(), compositedAfterOccUpdate[2])
        assertEquals(0x90.toByte(), compositedAfterOccUpdate[3])

        // 5. Moderate trim again, then update ONLY MR on slot 0 -> must re-fetch companion occId2 and composite both.
        uploader.clearCpuSlices()
        assertEquals(0, uploader.mrRgbSliceCount)
        assertEquals(0, uploader.occAlphaSliceCount)
        mrLookups.clear()
        occLookups.clear()
        availableSlices.clear()
        availableSlices[mrId2] = mrSlice2
        uploadedPayloads.clear()
        tick(matMrUpdatedId)
        assertTrue("Companion occlusion must be re-requested when MR uploads with empty occAlphaSlices", occId2 in occLookups)
        assertTrue(state.mrApplied[0])
        assertFalse("occlusionApplied[0] must clear while companion occId2 re-fetches", state.occlusionApplied[0])

        availableSlices[occId2] = occSlice2
        tick(matMrUpdatedId)
        assertTrue(state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])
        val compositedAfterMrUpdate = uploadedPayloads.last()
        assertEquals(0x40.toByte(), compositedAfterMrUpdate[0])
        assertEquals(0x50.toByte(), compositedAfterMrUpdate[1])
        assertEquals(0x60.toByte(), compositedAfterMrUpdate[2])
        assertEquals(0x90.toByte(), compositedAfterMrUpdate[3])

        uploader.destroy()
    }

    @Test
    fun reconcileTerrainPbrLayersRefusesNullBomAndInvisibleIds() {
        val sentinelMatId = UUID(0L, 900L)
        val ordinaryMatId = UUID(0L, 901L)
        val ordinaryDetailId = UUID(0L, 902L)
        val ordinaryNormalId = UUID(0L, 903L)
        val ordinaryEmissiveId = UUID(0L, 904L)
        val legacyDetailId = UUID(0L, 905L)
        val mats = mapOf(
            sentinelMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to AvatarTextureSlots.BOM_HEAD,
                    TextureSlot.NORMAL to AvatarTextureSlots.IMG_INVISIBLE,
                    TextureSlot.METALLIC_ROUGHNESS to FaceAppearance.NULL_ID,
                    TextureSlot.OCCLUSION to AvatarTextureSlots.BOM_UPPER,
                    TextureSlot.EMISSIVE to AvatarTextureSlots.IMG_TRANSPARENT,
                ),
            ),
            ordinaryMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to ordinaryDetailId,
                    TextureSlot.NORMAL to ordinaryNormalId,
                    TextureSlot.EMISSIVE to ordinaryEmissiveId,
                ),
            ),
        )
        val info = TerrainInfo(
            detailTextureIds = listOf(
                FaceAppearance.NULL_ID,
                AvatarTextureSlots.IMG_INVISIBLE,
                FaceAppearance.NULL_ID,
                legacyDetailId,
            ),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(
                sentinelMatId,
                AvatarTextureSlots.BOM_HEAD,
                ordinaryMatId,
                FaceAppearance.NULL_ID,
            ),
        )
        val state = TerrainPbrLayerState()
        val requestedMaterials = mutableListOf<UUID>()
        val resolvedSlices = mutableListOf<UUID>()
        val slice = ByteArray(16) { 0x5A }
        fun resolver(id: UUID): ByteArray {
            resolvedSlices += id
            return slice
        }
        reconcileTerrainPbrLayers(
            info = info,
            state = state,
            requestMaterial = { requestedMaterials += it },
            peekMaterial = { mats[it] },
            resolveDetailSlice = ::resolver,
            resolveNormalSlice = ::resolver,
            resolveMrSlice = ::resolver,
            resolveOcclusionSlice = ::resolver,
            resolveEmissiveSlice = ::resolver,
            uploadDetailSlice = { _, _ -> },
            uploadNormalSlice = { _, _ -> },
            uploadMrSlice = { _, _ -> },
            uploadOcclusionSlice = { _, _ -> },
            uploadEmissiveSlice = { _, _ -> },
            updateDetailUse = {},
            updateNormalUse = {},
            updateMrUse = {},
            updateOcclusionUse = {},
            updateEmissiveUse = {},
            updateFallbackColor = { _, _, _, _ -> },
            updateBaseColorFactor = { _, _, _, _ -> },
            updateEmissiveFactor = { _, _, _, _ -> },
            updateRoughnessFactors = {},
            updateMetallicFactors = {},
            updateNormalScales = {},
            updateOcclusionStrengths = {},
            updateBaseTransform = { _, _ -> },
            updateBaseOffsets = {},
            updateNormalTransform = { _, _ -> },
            updateNormalOffsets = {},
            updateMrTransform = { _, _ -> },
            updateMrOffsets = {},
            updateOcclusionTransform = { _, _ -> },
            updateOcclusionOffsets = {},
            updateEmissiveTransform = { _, _ -> },
            updateEmissiveOffsets = {},
        )
        // Sentinel material id is never requested; only real material ids are.
        assertEquals(setOf(sentinelMatId, ordinaryMatId), requestedMaterials.toSet())
        // Only ordinary texture ids reach slice resolution: no null/BoM/invisible fetch.
        assertEquals(
            setOf(ordinaryDetailId, ordinaryNormalId, ordinaryEmissiveId, legacyDetailId),
            resolvedSlices.toSet(),
        )
        assertNull(state.detailIds[0])
        assertNull(state.normalIds[0])
        assertNull(state.mrIds[0])
        assertNull(state.occlusionIds[0])
        assertNull(state.emissiveIds[0])
        assertNull(state.detailIds[1])
        assertEquals(ordinaryDetailId, state.detailIds[2])
        assertTrue(state.detailApplied[2])
        assertTrue(state.normalApplied[2])
        assertTrue(state.emissiveApplied[2])
        assertEquals(legacyDetailId, state.detailIds[3])
        assertTrue(state.detailApplied[3])
    }

    @Test
    fun normalMipChainBuildsUnitLengthRenormalizedMipsAndHandlesDegenerateCancellation() {
        val pool = NativeBufferPool(
            minSlabBytes = 64,
            maxRetainedSlabBytes = 4096,
            maxTotalRetainedBytes = 65536,
        )
        val dim = 4
        // 4x4 tangent normal map where left half tilts +X/+Z and right half tilts -X/+Z,
        // plus a bottom row with exact opposite (+1,0,0) and (-1,0,0) normals that cancel to (0,0,0).
        val rgba = ByteArray(dim * dim * 4)
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                val base = (y * dim + x) * 4
                if (y >= 2) {
                    // Exact cancellation pair: (+1, 0, 0) and (-1, 0, 0)
                    rgba[base] = if (x % 2 == 0) 255.toByte() else 0.toByte()
                    rgba[base + 1] = 128.toByte()
                    rgba[base + 2] = 128.toByte()
                    rgba[base + 3] = 200.toByte()
                } else {
                    // Tilted normals with positive Z
                    rgba[base] = if (x < 2) 218.toByte() else 37.toByte() // ~ +/-0.71
                    rgba[base + 1] = 128.toByte()
                    rgba[base + 2] = 218.toByte() // ~ +0.71
                    rgba[base + 3] = 255.toByte()
                }
            }
        }

        // 1. Native compressor unavailable (blockCompressor = null) -> falls back to TextureOps.buildNormalMipChain.
        val settledFallback = CountDownLatch(1)
        val fallbackCache = TerrainPbrSliceCache(
            dim = dim,
            maxEntries = 4,
            onJobSettled = { settledFallback.countDown() },
            blockCompressor = null,
            stagingPool = pool,
        )
        val normalId = UUID.fromString("20000000-0000-0000-0000-000000000001")
        try {
            val data = TextureData(
                width = dim,
                height = dim,
                hasAlpha = true,
                levels = listOf(rgba),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = true,
            )
            assertNull(
                fallbackCache.requestOrGetPrepared(
                    id = normalId,
                    format = TexturePixelFormat.RGBA8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    fetch = { data },
                ),
            )
            assertTrue(settledFallback.await(5, TimeUnit.SECONDS))
            val prepared = fallbackCache.requestOrGetPrepared(
                id = normalId,
                format = TexturePixelFormat.RGBA8,
                usage = TextureUsage.TANGENT_NORMAL,
                fetch = { null },
            )
            assertTrue(
                "Normal slice with stagingPool must stage as UncompressedMipChain",
                prepared is TerrainPreparedSlice.UncompressedMipChain,
            )
            val chain = (prepared as TerrainPreparedSlice.UncompressedMipChain).slice
            assertEquals(TexturePixelFormat.RGBA8, chain.format)
            assertEquals(3, chain.mipLevels.size) // 4x4, 2x2, 1x1

            // Verify every mip level >= 1 has unit-length normals and degenerate pairs fall back to (128,128,255).
            for (mip in chain.mipLevels) {
                val dup = mip.retainDuplicate()!!
                try {
                    val bytes = ByteArray(dup.remaining())
                    val _ = dup.get(bytes)
                    assertEquals(mip.width * mip.height * 4, bytes.size)
                    if (mip.level >= 1) {
                        for (p in 0 until mip.width * mip.height) {
                            val b = p * 4
                            val nx = (bytes[b].toInt() and 0xFF) * (2f / 255f) - 1f
                            val ny = (bytes[b + 1].toInt() and 0xFF) * (2f / 255f) - 1f
                            val nz = (bytes[b + 2].toInt() and 0xFF) * (2f / 255f) - 1f
                            val len = sqrt(nx * nx + ny * ny + nz * nz)
                            assertTrue("Mip ${mip.level} pixel $p normal length $len must be ~1.0", abs(len - 1f) < 0.03f)
                        }
                    }
                    if (mip.level == 1) {
                        // Bottom row of mip 1 (y=1, x=0 and x=1) averaged (+1,0,0) and (-1,0,0) -> neutral (128,128,255).
                        for (x in 0..1) {
                            val b = (1 * 2 + x) * 4
                            assertEquals(128, bytes[b].toInt() and 0xFF)
                            assertEquals(128, bytes[b + 1].toInt() and 0xFF)
                            assertEquals(255, bytes[b + 2].toInt() and 0xFF)
                            assertEquals(200, bytes[b + 3].toInt() and 0xFF)
                        }
                    }
                } finally {
                    mip.release()
                }
            }
        } finally {
            fallbackCache.clear()
        }

        // 2. When a blockCompressor supports RGBA8 + TANGENT_NORMAL, it is invoked with TextureUsage.TANGENT_NORMAL.
        val recordedCalls = mutableListOf<Pair<TexturePixelFormat, TextureUsage>>()
        val customCompressor = TextureBlockCompressor { input, w, h, fmt, usage ->
            recordedCalls += fmt to usage
            app.linkpoint.core.image.TextureOps.buildNormalMipChain(input, w, h, hasAlpha = true)
        }
        val settledNative = CountDownLatch(1)
        val nativeCache = TerrainPbrSliceCache(
            dim = dim,
            maxEntries = 4,
            onJobSettled = { settledNative.countDown() },
            blockCompressor = customCompressor,
            stagingPool = pool,
        )
        try {
            val data = TextureData(
                width = dim,
                height = dim,
                hasAlpha = true,
                levels = listOf(rgba),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = true,
            )
            assertNull(
                nativeCache.requestOrGetPrepared(
                    id = normalId,
                    format = TexturePixelFormat.RGBA8,
                    usage = TextureUsage.TANGENT_NORMAL,
                    fetch = { data },
                ),
            )
            assertTrue(settledNative.await(5, TimeUnit.SECONDS))
            val prepared = nativeCache.requestOrGetPrepared(
                id = normalId,
                format = TexturePixelFormat.RGBA8,
                usage = TextureUsage.TANGENT_NORMAL,
                fetch = { null },
            )
            assertTrue(prepared is TerrainPreparedSlice.UncompressedMipChain)
            assertEquals(listOf(TexturePixelFormat.RGBA8 to TextureUsage.TANGENT_NORMAL), recordedCalls)
        } finally {
            nativeCache.clear()
            pool.clear()
        }
    }

    @Test
    fun normalArrayUploadUploadsExplicitMipsSkipsGenerateMipmapsAndClampsWhenUnmipmappable() {
        data class RecordedMipUpload(
            val texId: Int,
            val layer: Int,
            val level: Int,
            val width: Int,
            val height: Int,
            val bytes: ByteArray,
        )

        val dim = 4
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 65536)
        val mipUploads = mutableListOf<RecordedMipUpload>()
        val mipGens = mutableListOf<Int>()
        var nextId = 1

        val uploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = true,
            stagingPool = pool,
            createTexture = { d, plan -> FakeArrayTex(nextId++, d, plan) },
            bindTexture = { _, _ -> },
            uploadSlice = { tex, layer, level, width, height, buf, exec, cb ->
                val copy = ByteArray(buf.remaining())
                val _ = buf.get(copy)
                mipUploads += RecordedMipUpload(tex.id, layer, level, width, height, copy)
                exec.execute(cb)
            },
            generateMipmaps = { tex -> mipGens += tex.id },
            destroyTexture = {},
        )

        val normalMips = buildTerrainNormalMipChain(
            rgbaTopDown = ByteArray(dim * dim * 4) { idx ->
                when (idx % 4) {
                    0 -> 200.toByte()
                    1 -> 128.toByte()
                    2 -> 240.toByte()
                    else -> 255.toByte()
                }
            },
            dim = dim,
            blockCompressor = null,
        )
        assertEquals(3, normalMips.size) // 4x4, 2x2, 1x1

        try {
            uploader.uploadNormalPreparedSlice(
                slot = 1,
                prepared = TerrainPreparedSlice.Uncompressed(dim = dim, rgba = normalMips[0], mipLevels = normalMips),
            )
            uploader.flushDirtyMipmaps()

            assertTrue("Explicit normal mip upload must skip GPU generateMipmaps", mipGens.isEmpty())
            // 4 layers * 3 default mip levels (12) + 3 explicit normal mip levels for slot 1 = 15 uploads.
            assertEquals(15, mipUploads.size)
            val defaultUploads = mipUploads.take(12)
            assertEquals(listOf(0, 1, 2), defaultUploads.filter { it.layer == 0 }.map { it.level })
            assertEquals(listOf(4, 2, 1), defaultUploads.filter { it.layer == 0 }.map { it.width })
            // Every default mip pixel must be flat neutral normal (128, 128, 255, 255).
            for (u in defaultUploads) {
                for (p in 0 until u.width * u.height) {
                    val b = p * 4
                    assertEquals(128, u.bytes[b].toInt() and 0xFF)
                    assertEquals(128, u.bytes[b + 1].toInt() and 0xFF)
                    assertEquals(255, u.bytes[b + 2].toInt() and 0xFF)
                    assertEquals(255, u.bytes[b + 3].toInt() and 0xFF)
                }
            }
            val slotUploads = mipUploads.drop(12)
            assertEquals(listOf(0, 1, 2), slotUploads.map { it.level })
            assertEquals(listOf(4, 2, 1), slotUploads.map { it.width })
            assertTrue(slotUploads.all { it.layer == 1 })
        } finally {
            uploader.destroy()
        }

        // Edge case: supportsRgba8Mipmaps = false (mipPlan.levels == 1) must only upload level 0.
        val unmipmappableUploads = mutableListOf<RecordedMipUpload>()
        val unmipmappableUploader = TerrainPbrArrayUploader(
            dim = dim,
            supportsRgba8Mipmaps = false,
            stagingPool = pool,
            createTexture = { d, plan -> FakeArrayTex(nextId++, d, plan) },
            bindTexture = { _, _ -> },
            uploadSlice = { tex, layer, level, width, height, buf, exec, cb ->
                val copy = ByteArray(buf.remaining())
                val _ = buf.get(copy)
                unmipmappableUploads += RecordedMipUpload(tex.id, layer, level, width, height, copy)
                exec.execute(cb)
            },
            generateMipmaps = { fail("generateMipmaps must not be called when supportsRgba8Mipmaps=false") },
            destroyTexture = {},
        )
        try {
            unmipmappableUploader.uploadNormalPreparedSlice(
                slot = 2,
                prepared = TerrainPreparedSlice.Uncompressed(dim = dim, rgba = normalMips[0], mipLevels = normalMips),
            )
            unmipmappableUploader.flushDirtyMipmaps()
            assertEquals(5, unmipmappableUploads.size) // 4 default level-0 layers + 1 slot level-0
            assertTrue("Must never upload mip level > 0 when mipPlan.levels == 1", unmipmappableUploads.all { it.level == 0 })
        } finally {
            unmipmappableUploader.destroy()
            pool.clear()
        }
    }

    @Test
    fun resampleRgba8SliceFiltersByUsageAcrossUpscaleDownscaleFlipSrgbAndNormals() {
        // 1. Bilinear upscale 2x2 -> 4x4 (linear data) produces smooth intermediate values rather than blocky nearest-neighbor.
        val bw2x2 = ByteArray(2 * 2 * 4)
        // Left column = 0, right column = 200
        for (y in 0..1) {
            val left = (y * 2) * 4
            val right = (y * 2 + 1) * 4
            bw2x2[left] = 0
            bw2x2[left + 1] = 0
            bw2x2[left + 2] = 0
            bw2x2[left + 3] = 255.toByte()
            bw2x2[right] = 200.toByte()
            bw2x2[right + 1] = 200.toByte()
            bw2x2[right + 2] = 200.toByte()
            bw2x2[right + 3] = 255.toByte()
        }
        val upLinear = resampleRgba8Slice(bw2x2, 2, 2, dstDim = 4, flipVertical = false, usage = TextureUsage.LINEAR_DATA)
        assertEquals(0, upLinear[0].toInt() and 0xFF) // dx=0 -> 0
        assertEquals(50, upLinear[4].toInt() and 0xFF) // dx=1 -> 25% of 200 = 50
        assertEquals(150, upLinear[8].toInt() and 0xFF) // dx=2 -> 75% of 200 = 150
        assertEquals(200, upLinear[12].toInt() and 0xFF) // dx=3 -> 200

        // 2. Area-box downscale 2x2 -> 1x1 compares SRGB_COLOR (linear-light filter) vs LINEAR_DATA (linear byte average).
        val checker2x2 = ByteArray(2 * 2 * 4)
        // Two black pixels (0) and two white pixels (255), alpha 100 and 200.
        for (i in 0 until 4) {
            val v = if (i % 2 == 0) 0 else 255
            val a = if (i % 2 == 0) 100 else 200
            checker2x2[i * 4] = v.toByte()
            checker2x2[i * 4 + 1] = v.toByte()
            checker2x2[i * 4 + 2] = v.toByte()
            checker2x2[i * 4 + 3] = a.toByte()
        }
        val downLinear = resampleRgba8Slice(checker2x2, 2, 2, dstDim = 1, flipVertical = false, usage = TextureUsage.LINEAR_DATA)
        assertEquals(128, downLinear[0].toInt() and 0xFF)
        assertEquals(150, downLinear[3].toInt() and 0xFF)

        val downSrgb = resampleRgba8Slice(checker2x2, 2, 2, dstDim = 1, flipVertical = false, usage = TextureUsage.SRGB_COLOR)
        // 50% linear light (0.5) converts back to ~188 in sRGB (not 128!).
        val srgbVal = downSrgb[0].toInt() and 0xFF
        assertTrue("sRGB linear-light average of 0 and 255 must be ~188, got $srgbVal", srgbVal in 185..190)
        assertEquals("Alpha must stay linearly filtered for SRGB_COLOR", 150, downSrgb[3].toInt() and 0xFF)

        // 3. Area-box downscale 2x2 -> 1x1 for TANGENT_NORMAL renormalizes tilted normals and handles degenerate cancellation.
        val tilted2x2 = ByteArray(2 * 2 * 4)
        // (+0.707, 0, +0.707) and (-0.707, 0, +0.707) average to (0, 0, +0.707) -> renormalized to (0, 0, 1) = (128, 128, 255).
        for (i in 0 until 4) {
            tilted2x2[i * 4] = if (i % 2 == 0) 218.toByte() else 37.toByte()
            tilted2x2[i * 4 + 1] = 128.toByte()
            tilted2x2[i * 4 + 2] = 218.toByte()
            tilted2x2[i * 4 + 3] = 255.toByte()
        }
        val downNormal = resampleRgba8Slice(tilted2x2, 2, 2, dstDim = 1, flipVertical = false, usage = TextureUsage.TANGENT_NORMAL)
        assertEquals(128, downNormal[0].toInt() and 0xFF)
        assertEquals(128, downNormal[1].toInt() and 0xFF)
        assertEquals(255, downNormal[2].toInt() and 0xFF)

        // Exact opposing normals (+1, 0, 0) and (-1, 0, 0) cancel to zero -> fallback to neutral (128, 128, 255).
        val cancel2x2 = ByteArray(2 * 2 * 4)
        for (i in 0 until 4) {
            cancel2x2[i * 4] = if (i % 2 == 0) 255.toByte() else 0.toByte()
            cancel2x2[i * 4 + 1] = 128.toByte()
            cancel2x2[i * 4 + 2] = 128.toByte()
            cancel2x2[i * 4 + 3] = 255.toByte()
        }
        val downCancel = resampleRgba8Slice(cancel2x2, 2, 2, dstDim = 1, flipVertical = true, usage = TextureUsage.TANGENT_NORMAL)
        assertEquals(128, downCancel[0].toInt() and 0xFF)
        assertEquals(128, downCancel[1].toInt() and 0xFF)
        assertEquals(255, downCancel[2].toInt() and 0xFF)
    }
}
