package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit

class GpuTexturesBakedUploadTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout(30, TimeUnit.SECONDS)

    private fun twoRowRgba(topR: Int, bottomR: Int): ByteArray = byteArrayOf(
        // Row 0: (topR, 10, 20, 255) x 2
        topR.toByte(),
        10.toByte(),
        20.toByte(),
        255.toByte(),
        topR.toByte(),
        10.toByte(),
        20.toByte(),
        255.toByte(),
        // Row 1: (bottomR, 30, 40, 255) x 2
        bottomR.toByte(),
        30.toByte(),
        40.toByte(),
        255.toByte(),
        bottomR.toByte(),
        30.toByte(),
        40.toByte(),
        255.toByte(),
    )

    @Test
    fun topDownPreMippedUncompressedBakeUploadsPrebuiltLevelsWithoutFlipOrGpuMipmaps() {
        val level0 = twoRowRgba(topR = 240, bottomR = 16)
        val prebuiltLevels = TextureOps.buildSrgbMipChain(
            rgba = level0,
            w = 2,
            h = 2,
            flipSourceVertically = false,
            packRgb565 = false,
        )
        val baked = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = prebuiltLevels,
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = true,
        )

        for (supportsSrgb8A8 in listOf(true, false)) {
            val plan = GpuTextures.resolveUncompressedUploadPlan(
                data = baked,
                entry = null,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = false,
                supportsRgb565 = true,
                supportsSrgb8A8 = supportsSrgb8A8,
                isFormatMipmappable = { true },
            )
            assertTrue("Pre-mipped top-down bake should upload CPU mip levels directly", plan.useCpuSrgbMipChain)
            assertTrue("Pre-mipped top-down bake should reuse data.levels without rebuilding", plan.usePrebuiltTopDownLevels)
            assertFalse("Pre-mipped top-down bake must not schedule GPU generateMipmaps", plan.mipPlan.generateGpuMipmaps)
            assertEquals(2, plan.mipPlan.levels)

            val resolvedLevels = GpuTextures.resolveCpuSrgbUploadLevels(baked, plan)
            assertSame(
                "GpuTextures must reuse pre-built top-down levels directly without calling TextureOps.buildSrgbMipChain",
                prebuiltLevels,
                resolvedLevels,
            )
            // Top-row pixel remains at byte 0 (no vertical flip).
            assertEquals(240, resolvedLevels[0][0].toInt() and 0xFF)
            assertEquals(16, resolvedLevels[0][8].toInt() and 0xFF)
        }
    }

    @Test
    fun topDownPreMippedOpaqueBakeWithRgb565CompactionPacksWithoutFlipping() {
        val level0 = twoRowRgba(topR = 248, bottomR = 0)
        val prebuiltLevels = TextureOps.buildSrgbMipChain(
            rgba = level0,
            w = 2,
            h = 2,
            flipSourceVertically = false,
            packRgb565 = false,
        )
        val baked = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = prebuiltLevels,
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = true,
        )

        val plan = GpuTextures.resolveUncompressedUploadPlan(
            data = baked,
            entry = null,
            colorSpace = TextureColorSpace.SRGB,
            preferCompactOpaqueRgb565 = true,
            allowCompactRgb565 = true,
            supportsRgb565 = true,
            supportsSrgb8A8 = true,
            isFormatMipmappable = { true },
        )
        assertTrue(plan.useCompactRgb565)
        assertTrue(plan.useCpuSrgbMipChain)
        assertTrue(plan.usePrebuiltTopDownLevels)
        assertFalse(plan.mipPlan.generateGpuMipmaps)

        val packedLevels = GpuTextures.resolveCpuSrgbUploadLevels(baked, plan)
        assertEquals(2, packedLevels.size)
        assertArrayEquals(
            TextureOps.packRgb565NativeOrder(prebuiltLevels[0], 4),
            packedLevels[0],
        )
        assertArrayEquals(
            TextureOps.packRgb565NativeOrder(prebuiltLevels[1], 1),
            packedLevels[1],
        )
    }

    @Test
    fun topDownCompressedBakeResolvesDirectlyToCompressedSrgbFormat() {
        val compressedType = GpuTextures.filamentCompressedType(
            TexturePixelFormat.ASTC_4X4,
            TextureColorSpace.SRGB,
        ) { true }
        val internalFormat = GpuTextures.filamentInternalFormat(
            TexturePixelFormat.ASTC_4X4,
            TextureColorSpace.SRGB,
        ) { true }
        assertEquals(Texture.CompressedType.SRGB8_ALPHA8_ASTC_4x4, compressedType)
        assertEquals(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4, internalFormat)
        assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, internalFormat))
    }

    @Test
    fun createFilamentTopDownBuffersPreserveTopDownOrderAndStillFlipBottomUp() {
        val pool = NativeBufferPool()
        val topDownBytes = twoRowRgba(topR = 248, bottomR = 0)
        val topDownData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(topDownBytes),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = true,
        )
        val bottomUpData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(topDownBytes),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 2,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )

        val topDownBuf = SharedTextureStreamer.createFilamentTopDownLevel0Buffer(topDownData, pool)
        val topDownOut = ByteArray(topDownBuf.remaining()).also { topDownBuf.get(it) }
        pool.release(topDownBuf)
        assertArrayEquals("Top-down RGBA8 buffer must not be flipped", topDownBytes, topDownOut)

        val bottomUpBuf = SharedTextureStreamer.createFilamentTopDownLevel0Buffer(bottomUpData, pool)
        val bottomUpOut = ByteArray(bottomUpBuf.remaining()).also { bottomUpBuf.get(it) }
        pool.release(bottomUpBuf)
        assertEquals(0, bottomUpOut[0].toInt() and 0xFF)
        assertEquals(248, bottomUpOut[8].toInt() and 0xFF)

        val topDownRgb565Buf = SharedTextureStreamer.createFilamentTopDownRgb565Level0Buffer(topDownData, pool)
        val topDownRgb565Out = ByteArray(topDownRgb565Buf.remaining()).also { topDownRgb565Buf.get(it) }
        pool.release(topDownRgb565Buf)
        assertArrayEquals(
            "Top-down RGB565 buffer must preserve top row first",
            TextureOps.packRgb565NativeOrder(topDownBytes, 4),
            topDownRgb565Out,
        )
    }
}
