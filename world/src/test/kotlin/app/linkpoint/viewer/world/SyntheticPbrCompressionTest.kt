package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.SyntheticPbrPackCompressionConfig
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.computeMipChainBytes
import app.linkpoint.viewer.world.shared.expandBottomUpRg8ToTopDownRgba8
import app.linkpoint.viewer.world.shared.flipBottomUpRgbaToTopDown
import app.linkpoint.viewer.world.shared.packClearcoatIridescence
import app.linkpoint.viewer.world.shared.packDiffuseTransmissionRgba
import app.linkpoint.viewer.world.shared.packOrmRgba
import app.linkpoint.viewer.world.shared.packSplitClearcoatRg
import app.linkpoint.viewer.world.shared.packSplitSheenRgba
import app.linkpoint.viewer.world.shared.packSplitSpecularRgba
import app.linkpoint.viewer.world.shared.packSplitTransmissionThicknessRg
import com.google.android.filament.Texture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class SyntheticPbrCompressionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class CompressionInvocation(
        val width: Int,
        val height: Int,
        val format: TexturePixelFormat,
        val usage: TextureUsage,
        val rgbaSnapshot: ByteArray,
    )

    private class MockBlockCompressor(
        private val returnNull: Boolean = false,
        private val throwError: Boolean = false,
        private val onInvoke: (() -> Unit)? = null,
    ) : TextureBlockCompressor {
        val invocations = CopyOnWriteArrayList<CompressionInvocation>()

        override fun compressMipChain(
            rgbaTopDown: ByteArray,
            width: Int,
            height: Int,
            format: TexturePixelFormat,
            usage: TextureUsage,
        ): List<ByteArray>? {
            val _ = invocations.add(
                CompressionInvocation(
                    width = width,
                    height = height,
                    format = format,
                    usage = usage,
                    rgbaSnapshot = rgbaTopDown.copyOf(),
                ),
            )
            onInvoke?.invoke()
            if (throwError) {
                throw IllegalStateException("simulated compressor failure")
            }
            if (returnNull || !format.isCompressed) return null
            val levels = ArrayList<ByteArray>()
            var lw = width
            var lh = height
            while (true) {
                val byteCount = format.mipLevelBytes(lw, lh).toInt()
                val _ = levels.add(ByteArray(byteCount) { ((lw + lh + it) and 0xFF).toByte() })
                if (lw == 1 && lh == 1) break
                lw = (lw / 2).coerceAtLeast(1)
                lh = (lh / 2).coerceAtLeast(1)
            }
            return levels
        }
    }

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
        var i = 0
        while (i < bytes.size) {
            bytes[i] = r.toByte()
            bytes[i + 1] = g.toByte()
            bytes[i + 2] = b.toByte()
            bytes[i + 3] = a.toByte()
            i += 4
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

    private fun rowTaggedRgba(width: Int, height: Int, isTopDown: Boolean = false): TextureData {
        val bytes = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = (y * width + x) * 4
                bytes[idx] = ((y * 17 + 10) and 0xFF).toByte()
                bytes[idx + 1] = ((x * 23 + 20) and 0xFF).toByte()
                bytes[idx + 2] = ((y * 31 + x + 30) and 0xFF).toByte()
                bytes[idx + 3] = ((y * 7 + 40) and 0xFF).toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            levels = listOf(bytes),
            hasAlpha = true,
            isTopDown = isTopDown,
            pixelFormat = TexturePixelFormat.RGBA8,
        )
    }

    private fun makeCompressedTextureData(
        width: Int,
        height: Int,
        format: TexturePixelFormat,
        isTopDown: Boolean = true,
    ): TextureData {
        val levels = ArrayList<ByteArray>()
        var lw = width
        var lh = height
        while (true) {
            val _ = levels.add(ByteArray(format.mipLevelBytes(lw, lh).toInt()))
            if (lw == 1 && lh == 1) break
            lw = (lw / 2).coerceAtLeast(1)
            lh = (lh / 2).coerceAtLeast(1)
        }
        return TextureData(
            width = width,
            height = height,
            levels = levels,
            hasAlpha = true,
            isTopDown = isTopDown,
            pixelFormat = format,
        )
    }

    // -------------------------------------------------------------------------
    // 1. Format profile selection
    // -------------------------------------------------------------------------

    @Test
    fun selectProfilePrefersAstc4x4OverEtc2() {
        val profile = selectSyntheticPbrFormatProfile(compressorAvailable = true) { fmt ->
            fmt in setOf(
                Texture.InternalFormat.SRGB8_A8,
                Texture.InternalFormat.RGBA_ASTC_4x4,
                Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
                Texture.InternalFormat.ETC2_EAC_RGBA8,
                Texture.InternalFormat.ETC2_EAC_SRGBA8,
            )
        }
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.srgbFormat)
        assertTrue(profile.srgbHardwareDecode)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.linearFormat)
        assertTrue(profile.supportsSrgb8A8)
        assertTrue(profile.supportsSrgbAstc4x4)
        assertTrue(profile.supportsSrgbEtc2Rgba8)
        assertTrue(profile.isAnyCompressed)
    }

    @Test
    fun selectProfileFallsBackToEtc2WhenAstcUnavailable() {
        val profile = selectSyntheticPbrFormatProfile(compressorAvailable = true) { fmt ->
            fmt in setOf(
                Texture.InternalFormat.SRGB8_A8,
                Texture.InternalFormat.ETC2_EAC_RGBA8,
                Texture.InternalFormat.ETC2_EAC_SRGBA8,
            )
        }
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, profile.srgbFormat)
        assertTrue(profile.srgbHardwareDecode)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, profile.linearFormat)
        assertFalse(profile.supportsSrgbAstc4x4)
        assertTrue(profile.supportsSrgbEtc2Rgba8)
    }

    @Test
    fun selectProfileFlagsLinearOnlyAstcAndEtc2ForShaderSrgbDecode() {
        val linearAstcOnly = selectSyntheticPbrFormatProfile(compressorAvailable = true) { fmt ->
            fmt == Texture.InternalFormat.RGBA_ASTC_4x4
        }
        assertEquals(TexturePixelFormat.ASTC_4X4, linearAstcOnly.srgbFormat)
        assertFalse(linearAstcOnly.srgbHardwareDecode)
        assertFalse(linearAstcOnly.supportsSrgbAstc4x4)
        assertEquals(TexturePixelFormat.ASTC_4X4, linearAstcOnly.linearFormat)

        val linearEtc2Only = selectSyntheticPbrFormatProfile(compressorAvailable = true) { fmt ->
            fmt == Texture.InternalFormat.ETC2_EAC_RGBA8
        }
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, linearEtc2Only.srgbFormat)
        assertFalse(linearEtc2Only.srgbHardwareDecode)
        assertFalse(linearEtc2Only.supportsSrgbEtc2Rgba8)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, linearEtc2Only.linearFormat)
    }

    @Test
    fun selectProfileFallsBackToUncompressedWhenCompressorUnavailableOrNoFormatsSupported() {
        val noCompressor = selectSyntheticPbrFormatProfile(compressorAvailable = false) { fmt ->
            fmt in setOf(
                Texture.InternalFormat.SRGB8_A8,
                Texture.InternalFormat.RGBA_ASTC_4x4,
                Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            )
        }
        assertEquals(TexturePixelFormat.RGBA8, noCompressor.srgbFormat)
        assertEquals(TexturePixelFormat.RGBA8, noCompressor.linearFormat)
        assertTrue(noCompressor.srgbHardwareDecode)
        assertTrue(noCompressor.supportsSrgb8A8)
        assertFalse(noCompressor.isAnyCompressed)
        assertEquals(
            SyntheticPbrPackCompressionConfig.UNCOMPRESSED,
            noCompressor.toPackCompressionConfig(MockBlockCompressor()),
        )

        val noGpuFormats = selectSyntheticPbrFormatProfile(compressorAvailable = true) { false }
        assertEquals(TexturePixelFormat.RGBA8, noGpuFormats.srgbFormat)
        assertEquals(TexturePixelFormat.RGBA8, noGpuFormats.linearFormat)
        assertFalse(noGpuFormats.srgbHardwareDecode)
        assertFalse(noGpuFormats.isAnyCompressed)
    }

    // -------------------------------------------------------------------------
    // 2. Filament upload plan resolution
    // -------------------------------------------------------------------------

    @Test
    fun uploadPlanResolvesCompressedAstcAndEtc2WithAccurateSrgbFlagsAndGpuBytes() {
        val astc = makeCompressedTextureData(16, 16, TexturePixelFormat.ASTC_4X4)
        val expectedAstcBytes = computeMipChainBytes(astc.levels)

        val linearPlan = resolvePackedFilamentUploadPlan(
            data = astc,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.LINEAR,
        )
        assertNotNull(linearPlan)
        assertTrue(linearPlan!!.isCompressed)
        assertEquals(Texture.InternalFormat.RGBA_ASTC_4x4, linearPlan.internalFormat)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, linearPlan.compressedType)
        assertFalse(linearPlan.requiresShaderSrgbDecode)
        assertEquals(expectedAstcBytes, linearPlan.gpuBytes)
        assertEquals(astc.levels.size, linearPlan.levelCount)

        val srgbHwPlan = resolvePackedFilamentUploadPlan(
            data = astc,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.SRGB,
            isSrgbSupported = { it == TexturePixelFormat.ASTC_4X4 },
        )
        assertNotNull(srgbHwPlan)
        assertEquals(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4, srgbHwPlan!!.internalFormat)
        assertEquals(Texture.CompressedType.SRGB8_ALPHA8_ASTC_4x4, srgbHwPlan.compressedType)
        assertFalse(srgbHwPlan.requiresShaderSrgbDecode)

        val srgbShaderDecodePlan = resolvePackedFilamentUploadPlan(
            data = astc,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.SRGB,
            isSrgbSupported = { false },
        )
        assertNotNull(srgbShaderDecodePlan)
        assertEquals(Texture.InternalFormat.RGBA_ASTC_4x4, srgbShaderDecodePlan!!.internalFormat)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, srgbShaderDecodePlan.compressedType)
        assertTrue(srgbShaderDecodePlan.requiresShaderSrgbDecode)

        val etc2 = makeCompressedTextureData(16, 16, TexturePixelFormat.ETC2_EAC_RGBA8)
        val etc2SrgbHwPlan = resolvePackedFilamentUploadPlan(
            data = etc2,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.SRGB,
            isSrgbSupported = { it == TexturePixelFormat.ETC2_EAC_RGBA8 },
        )
        assertNotNull(etc2SrgbHwPlan)
        assertEquals(Texture.InternalFormat.ETC2_EAC_SRGBA8, etc2SrgbHwPlan!!.internalFormat)
        assertEquals(Texture.CompressedType.ETC2_EAC_SRGBA8, etc2SrgbHwPlan.compressedType)
        assertFalse(etc2SrgbHwPlan.requiresShaderSrgbDecode)

        val etc2SrgbShaderPlan = resolvePackedFilamentUploadPlan(
            data = etc2,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.SRGB,
            isSrgbSupported = { false },
        )
        assertNotNull(etc2SrgbShaderPlan)
        assertEquals(Texture.InternalFormat.ETC2_EAC_RGBA8, etc2SrgbShaderPlan!!.internalFormat)
        assertEquals(Texture.CompressedType.ETC2_EAC_RGBA8, etc2SrgbShaderPlan.compressedType)
        assertTrue(etc2SrgbShaderPlan.requiresShaderSrgbDecode)
    }

    @Test
    fun uploadPlanRejectsUnsupportedAstcBlockSizesBottomUpCompressedAndTruncatedLevels() {
        val astc6x6 = makeCompressedTextureData(16, 16, TexturePixelFormat.ASTC_6X6)
        assertNull(
            resolvePackedFilamentUploadPlan(
                data = astc6x6,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            ),
        )

        val astc8x8 = makeCompressedTextureData(16, 16, TexturePixelFormat.ASTC_8X8)
        assertNull(
            resolvePackedFilamentUploadPlan(
                data = astc8x8,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            ),
        )

        val bottomUpCompressed = makeCompressedTextureData(16, 16, TexturePixelFormat.ASTC_4X4, isTopDown = false)
        assertNull(
            resolvePackedFilamentUploadPlan(
                data = bottomUpCompressed,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            ),
        )

        val truncated = TextureData(
            width = 8,
            height = 8,
            levels = listOf(ByteArray(4)),
            hasAlpha = true,
            isTopDown = true,
            pixelFormat = TexturePixelFormat.ASTC_4X4,
        )
        assertNull(
            resolvePackedFilamentUploadPlan(
                data = truncated,
                expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            ),
        )
    }

    @Test
    fun uploadPlanHandlesUncompressedRgba8AndRg8Fallbacks() {
        val rgba = solidRgba(8, 8, 100, 120, 140, 255)
        val srgbPlan = resolvePackedFilamentUploadPlan(
            data = rgba,
            expectedUncompressedFormat = TexturePixelFormat.RGBA8,
            colorSpace = TextureColorSpace.SRGB,
            isSrgbSupported = { it == TexturePixelFormat.RGBA8 },
        )
        assertNotNull(srgbPlan)
        assertFalse(srgbPlan!!.isCompressed)
        assertEquals(Texture.InternalFormat.SRGB8_A8, srgbPlan.internalFormat)
        assertEquals(Texture.Format.RGBA, srgbPlan.uploadFormat)
        assertEquals(4, srgbPlan.bytesPerPixel)
        assertFalse(srgbPlan.requiresShaderSrgbDecode)
        assertEquals(8L * 8L * 4L, srgbPlan.gpuBytes)

        val rg = TextureData(
            width = 8,
            height = 8,
            levels = listOf(ByteArray(8 * 8 * 2)),
            hasAlpha = false,
            isTopDown = false,
            pixelFormat = TexturePixelFormat.RG8,
        )
        val rgPlan = resolvePackedFilamentUploadPlan(
            data = rg,
            expectedUncompressedFormat = TexturePixelFormat.RG8,
            colorSpace = TextureColorSpace.LINEAR,
        )
        assertNotNull(rgPlan)
        assertFalse(rgPlan!!.isCompressed)
        assertEquals(Texture.InternalFormat.RG8, rgPlan.internalFormat)
        assertEquals(Texture.Format.RG, rgPlan.uploadFormat)
        assertEquals(2, rgPlan.bytesPerPixel)
        assertEquals(8L * 8L * 2L, rgPlan.gpuBytes)
    }

    // -------------------------------------------------------------------------
    // 3. Pixel orientation flip & RG8 -> RGBA8 expansion
    // -------------------------------------------------------------------------

    @Test
    fun flipAndExpandHelpersProduceTopDownRgba8() {
        val bottomUpRgba = byteArrayOf(
            // row 0 (bottom)
            1, 2, 3, 4, 5, 6, 7, 8,
            // row 1 (top)
            9, 10, 11, 12, 13, 14, 15, 16,
        )
        val topDownRgba = flipBottomUpRgbaToTopDown(bottomUpRgba, width = 2, height = 2)
        assertArrayEquals(
            byteArrayOf(
                9, 10, 11, 12, 13, 14, 15, 16,
                1, 2, 3, 4, 5, 6, 7, 8,
            ),
            topDownRgba,
        )

        val bottomUpRg = byteArrayOf(
            // row 0 (bottom)
            11,
            22,
            33,
            44,
            // row 1 (top)
            55,
            66,
            77,
            88,
        )
        val topDownFromRg = expandBottomUpRg8ToTopDownRgba8(bottomUpRg, width = 2, height = 2)
        assertArrayEquals(
            byteArrayOf(
                55, 66, 0, -1, 77, 88, 0, -1,
                11, 22, 0, -1, 33, 44, 0, -1,
            ),
            topDownFromRg,
        )
    }

    // -------------------------------------------------------------------------
    // 4. All 7 CPU packers: compression, usage, orientation, fallback
    // -------------------------------------------------------------------------

    @Test
    fun allSevenCpuPackersCompressWithExpectedUsageAndFallbackCleanly() {
        val srcA = rowTaggedRgba(8, 8)
        val srcB = solidRgba(8, 8, 90, 140, 200, 180)
        val compressor = MockBlockCompressor()
        val identity = TextureTransform()

        // 1. ORM (LINEAR_DATA, ASTC_4X4)
        val orm = packOrmRgba(
            mrData = srcA,
            occlusionData = srcB,
            mrTransform = identity,
            occlusionTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(orm)
        assertEquals(TexturePixelFormat.ASTC_4X4, orm!!.data.pixelFormat)
        assertTrue(orm.data.isTopDown)
        assertEquals(computeMipChainBytes(orm.data.levels), orm.estimatedBytes)
        assertEquals(TextureUsage.LINEAR_DATA, compressor.invocations.last().usage)

        // 2. Split Specular (SRGB_COLOR, ASTC_4X4)
        val spec = packSplitSpecularRgba(
            colorData = srcA,
            alphaData = srcB,
            colorTransform = identity,
            alphaTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(spec)
        assertEquals(TexturePixelFormat.ASTC_4X4, spec!!.data.pixelFormat)
        assertTrue(spec.data.isTopDown)
        assertEquals(computeMipChainBytes(spec.data.levels), spec.estimatedBytes)
        assertEquals(TextureUsage.SRGB_COLOR, compressor.invocations.last().usage)

        // 3. Split Sheen (SRGB_COLOR, ETC2_EAC_RGBA8)
        val sheen = packSplitSheenRgba(
            sheenColorData = srcA,
            sheenRoughnessData = srcB,
            sheenColorTransform = identity,
            sheenRoughnessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
            blockCompressor = compressor,
        )
        assertNotNull(sheen)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, sheen!!.data.pixelFormat)
        assertTrue(sheen.data.isTopDown)
        assertEquals(computeMipChainBytes(sheen.data.levels), sheen.estimatedBytes)
        assertEquals(TextureUsage.SRGB_COLOR, compressor.invocations.last().usage)

        // 4. Diffuse Transmission (SRGB_COLOR, ASTC_4X4)
        val diffTrans = packDiffuseTransmissionRgba(
            diffuseTransmissionColorData = srcA,
            diffuseTransmissionData = srcB,
            diffuseTransmissionColorTransform = identity,
            diffuseTransmissionTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(diffTrans)
        assertEquals(TexturePixelFormat.ASTC_4X4, diffTrans!!.data.pixelFormat)
        assertTrue(diffTrans.data.isTopDown)
        assertEquals(computeMipChainBytes(diffTrans.data.levels), diffTrans.estimatedBytes)
        assertEquals(TextureUsage.SRGB_COLOR, compressor.invocations.last().usage)

        // 5. Split Clearcoat (LINEAR_DATA, RG8 -> RGBA8 expansion -> ASTC_4X4)
        val clearcoat = packSplitClearcoatRg(
            clearcoatData = srcA,
            clearcoatRoughnessData = srcB,
            clearcoatTransform = identity,
            clearcoatRoughnessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(clearcoat)
        assertEquals(TexturePixelFormat.ASTC_4X4, clearcoat!!.data.pixelFormat)
        assertTrue(clearcoat.data.isTopDown)
        assertEquals(computeMipChainBytes(clearcoat.data.levels), clearcoat.estimatedBytes)
        val ccCall = compressor.invocations.last()
        assertEquals(TextureUsage.LINEAR_DATA, ccCall.usage)
        // Expanded RGBA8 pixels have B=0 and A=255.
        assertEquals(0.toByte(), ccCall.rgbaSnapshot[2])
        assertEquals(0xFF.toByte(), ccCall.rgbaSnapshot[3])

        // Uncompressed clearcoat remains RG8 bottom-up.
        val clearcoatUncompressed = packSplitClearcoatRg(
            clearcoatData = srcA,
            clearcoatRoughnessData = srcB,
            clearcoatTransform = identity,
            clearcoatRoughnessTransform = identity,
        )
        assertEquals(TexturePixelFormat.RG8, clearcoatUncompressed!!.data.pixelFormat)
        assertFalse(clearcoatUncompressed.data.isTopDown)

        // 6. Split Transmission-Thickness (LINEAR_DATA, RG8 -> RGBA8 -> ETC2_EAC_RGBA8)
        val transThick = packSplitTransmissionThicknessRg(
            transmissionData = srcA,
            thicknessData = srcB,
            transmissionTransform = identity,
            thicknessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
            blockCompressor = compressor,
        )
        assertNotNull(transThick)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, transThick!!.data.pixelFormat)
        assertTrue(transThick.data.isTopDown)
        assertEquals(computeMipChainBytes(transThick.data.levels), transThick.estimatedBytes)
        assertEquals(TextureUsage.LINEAR_DATA, compressor.invocations.last().usage)

        // 7a. Clearcoat + Iridescence (2-channel RG8 iridescence-only -> ASTC_4X4)
        val iridOnly = packClearcoatIridescence(
            clearcoatData = null,
            clearcoatTransform = identity,
            iridescenceData = srcA,
            iridescenceTransform = identity,
            iridescenceThicknessData = srcB,
            iridescenceThicknessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(iridOnly)
        assertEquals(TexturePixelFormat.ASTC_4X4, iridOnly!!.data.pixelFormat)
        assertTrue(iridOnly.data.isTopDown)
        assertEquals(TextureUsage.LINEAR_DATA, compressor.invocations.last().usage)
        assertEquals(0.toByte(), compressor.invocations.last().rgbaSnapshot[2])
        assertEquals(0xFF.toByte(), compressor.invocations.last().rgbaSnapshot[3])

        // 7b. Clearcoat + Iridescence (4-channel RGBA8 -> ASTC_4X4)
        val ccIrid = packClearcoatIridescence(
            clearcoatData = srcA,
            clearcoatTransform = identity,
            iridescenceData = srcA,
            iridescenceTransform = identity,
            iridescenceThicknessData = srcB,
            iridescenceThicknessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = compressor,
        )
        assertNotNull(ccIrid)
        assertEquals(TexturePixelFormat.ASTC_4X4, ccIrid!!.data.pixelFormat)
        assertTrue(ccIrid.data.isTopDown)
        assertEquals(TextureUsage.LINEAR_DATA, compressor.invocations.last().usage)

        // Reject ASTC_6X6 without calling compressor, falling back to uncompressed.
        val countBeforeRejected = compressor.invocations.size
        val rejected = packOrmRgba(
            mrData = srcA,
            occlusionData = srcB,
            mrTransform = identity,
            occlusionTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_6X6,
            blockCompressor = compressor,
        )
        assertEquals(countBeforeRejected, compressor.invocations.size)
        assertEquals(TexturePixelFormat.RGBA8, rejected!!.data.pixelFormat)
        assertFalse(rejected.data.isTopDown)

        // Compressor returning null or throwing falls back cleanly to uncompressed.
        val nullFallback = packSplitClearcoatRg(
            clearcoatData = srcA,
            clearcoatRoughnessData = srcB,
            clearcoatTransform = identity,
            clearcoatRoughnessTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = MockBlockCompressor(returnNull = true),
        )
        assertEquals(TexturePixelFormat.RG8, nullFallback!!.data.pixelFormat)
        assertFalse(nullFallback.data.isTopDown)

        val errorFallback = packSplitSpecularRgba(
            colorData = srcA,
            alphaData = srcB,
            colorTransform = identity,
            alphaTransform = identity,
            targetPixelFormat = TexturePixelFormat.ASTC_4X4,
            blockCompressor = MockBlockCompressor(throwError = true),
        )
        assertEquals(TexturePixelFormat.RGBA8, errorFallback!!.data.pixelFormat)
        assertFalse(errorFallback.data.isTopDown)
    }

    // -------------------------------------------------------------------------
    // 5. Cache capacity scaling (8 MiB holds >= 4x more 1024x1024 compressed entries)
    // -------------------------------------------------------------------------

    @Test
    fun eightMiBCacheHoldsAtLeastFourTimesMore1024x1024CompressedEntriesThanUncompressed() = runTest {
        val budgetBytes = 8L * 1024L * 1024L
        val src = solidRgba(1024, 1024, 180, 140, 90, 255)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val uncompressedScope = CoroutineScope(SupervisorJob() + dispatcher)
        val compressedScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val uncompressedCache = OrmRepackCache(
                maxEntries = 16,
                maxBytes = budgetBytes,
                workerScope = uncompressedScope,
                ownsScope = false,
            )
            val compressedCache = OrmRepackCache(
                maxEntries = 16,
                maxBytes = budgetBytes,
                workerScope = compressedScope,
                ownsScope = false,
                targetPixelFormat = TexturePixelFormat.ASTC_4X4,
                blockCompressor = MockBlockCompressor(),
            )
            repeat(6) { idx ->
                val key = OrmRepackKey(
                    mrTextureId = UUID(1L, idx.toLong() + 1L),
                    occlusionTextureId = UUID(2L, idx.toLong() + 1L),
                    targetMaxDimension = 1024,
                )
                assertNull(uncompressedCache.getOrEnqueue(key, fetchUncompressed = { _, _ -> src }))
                assertNull(compressedCache.getOrEnqueue(key, fetchUncompressed = { _, _ -> src }))
            }
            advanceUntilIdle()

            // Uncompressed 1024x1024 RGBA8 mip chain is ~5.59 MB -> only 1 entry fits in 8 MiB.
            assertEquals(1, uncompressedCache.size)
            // Compressed 1024x1024 ASTC 4x4 mip chain is ~1.40 MB -> 5 entries fit in 8 MiB (>= 4x).
            assertTrue(
                "Expected compressed cache to hold >= 4x more entries than uncompressed " +
                    "(compressed=${compressedCache.size}, uncompressed=${uncompressedCache.size})",
                compressedCache.size >= uncompressedCache.size * 4,
            )
            assertTrue(compressedCache.totalBytes <= budgetBytes)
        } finally {
            uncompressedScope.cancel()
            compressedScope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 6. Backend swap isolation (Filament ASTC -> OpenGL ES UNCOMPRESSED)
    // -------------------------------------------------------------------------

    @Test
    fun backendSwapToUncompressedClearsCompressedEntriesAndCancelsInFlightJobs() {
        val pool = SharedRenderResourcePool()
        try {
            val compressor = MockBlockCompressor()
            pool.configureSyntheticPbrCompression(
                SyntheticPbrPackCompressionConfig(
                    srgbFormat = TexturePixelFormat.ASTC_4X4,
                    linearFormat = TexturePixelFormat.ASTC_4X4,
                    blockCompressor = compressor,
                ),
            )
            val srcA = solidRgba(16, 16, 200, 100, 50, 255)
            val srcB = solidRgba(16, 16, 80, 160, 240, 200)
            val identity = TextureTransform()

            val ormKey = OrmRepackKey(UUID.randomUUID(), UUID.randomUUID(), targetMaxDimension = 16)
            val specKey = SplitSpecularKey(UUID.randomUUID(), identity, UUID.randomUUID(), identity, targetMaxDimension = 16)
            val sheenKey = SplitSheenKey(UUID.randomUUID(), identity, UUID.randomUUID(), identity, targetMaxDimension = 16)
            val ccKey = SplitClearcoatKey(UUID.randomUUID(), identity, UUID.randomUUID(), identity, targetMaxDimension = 16)
            val ttKey = SplitTransmissionThicknessKey(UUID.randomUUID(), identity, UUID.randomUUID(), identity, targetMaxDimension = 16)
            val ciKey = ClearcoatIridescencePackKey(
                clearcoatTextureId = UUID.randomUUID(),
                clearcoatTransform = identity,
                iridescenceTextureId = UUID.randomUUID(),
                iridescenceTransform = identity,
                iridescenceThicknessTextureId = UUID.randomUUID(),
                iridescenceThicknessTransform = identity,
                targetMaxDimension = 16,
            )
            val dtKey = DiffuseTransmissionPackKey(
                diffuseTransmissionColorTextureId = UUID.randomUUID(),
                diffuseTransmissionColorTransform = identity,
                diffuseTransmissionTextureId = UUID.randomUUID(),
                diffuseTransmissionTransform = identity,
                targetMaxDimension = 16,
            )

            // Populate all 7 caches under Filament ASTC 4x4 mode.
            val allReady = CountDownLatch(7)
            val fetcher: suspend (UUID, Int) -> TextureData = { id, _ -> if (id.leastSignificantBits % 2L == 0L) srcA else srcB }
            assertNull(pool.ormRepackPackCache.getOrEnqueue(ormKey, fetcher) { allReady.countDown() })
            assertNull(pool.splitSpecularPackCache.getOrEnqueue(specKey, fetcher) { allReady.countDown() })
            assertNull(pool.splitSheenPackCache.getOrEnqueue(sheenKey, fetcher) { allReady.countDown() })
            assertNull(pool.splitClearcoatPackCache.getOrEnqueue(ccKey, fetcher) { allReady.countDown() })
            assertNull(pool.splitTransmissionThicknessPackCache.getOrEnqueue(ttKey, fetcher) { allReady.countDown() })
            assertNull(pool.clearcoatIridescencePackCache.getOrEnqueue(ciKey, fetcher) { allReady.countDown() })
            assertNull(pool.diffuseTransmissionPackCache.getOrEnqueue(dtKey, fetcher) { allReady.countDown() })
            assertTrue("Timed out waiting for all 7 compressed synthetic PBR packs", allReady.await(5, TimeUnit.SECONDS))

            assertEquals(TexturePixelFormat.ASTC_4X4, pool.ormRepackPackCache.get(ormKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.splitSpecularPackCache.get(specKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.splitSheenPackCache.get(sheenKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.splitClearcoatPackCache.get(ccKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.splitTransmissionThicknessPackCache.get(ttKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.clearcoatIridescencePackCache.get(ciKey)?.data?.pixelFormat)
            assertEquals(TexturePixelFormat.ASTC_4X4, pool.diffuseTransmissionPackCache.get(dtKey)?.data?.pixelFormat)

            // Enqueue one in-flight compressed job blocked on a gate, then swap backend before it completes.
            val fetchStarted = CountDownLatch(1)
            val releaseGate = CompletableDeferred<Unit>()
            val pendingSpecKey = SplitSpecularKey(UUID.randomUUID(), identity, UUID.randomUUID(), identity, targetMaxDimension = 16)
            assertNull(
                pool.splitSpecularPackCache.getOrEnqueue(
                    pendingSpecKey,
                    fetchUncompressed = { _, _ ->
                        fetchStarted.countDown()
                        releaseGate.await()
                        srcA
                    },
                ),
            )
            assertTrue(fetchStarted.await(5, TimeUnit.SECONDS))

            // Swap backend to OpenGL ES (uncompressed): clears all 7 caches and invalidates in-flight jobs.
            pool.configureSyntheticPbrCompression(SyntheticPbrPackCompressionConfig.UNCOMPRESSED)
            val _ = releaseGate.complete(Unit)

            assertEquals(0, pool.ormRepackPackCache.size)
            assertEquals(0, pool.splitSpecularPackCache.size)
            assertEquals(0, pool.splitSheenPackCache.size)
            assertEquals(0, pool.splitClearcoatPackCache.size)
            assertEquals(0, pool.splitTransmissionThicknessPackCache.size)
            assertEquals(0, pool.clearcoatIridescencePackCache.size)
            assertEquals(0, pool.diffuseTransmissionPackCache.size)
            assertNull(pool.splitSpecularPackCache.get(pendingSpecKey))

            // Repacking under GLES mode produces uncompressed RGBA8 / RG8.
            val glesReady = CountDownLatch(2)
            assertNull(pool.splitSpecularPackCache.getOrEnqueue(specKey, fetcher) { glesReady.countDown() })
            assertNull(pool.splitClearcoatPackCache.getOrEnqueue(ccKey, fetcher) { glesReady.countDown() })
            assertTrue("Timed out waiting for GLES uncompressed repacks", glesReady.await(5, TimeUnit.SECONDS))

            val glesSpec = pool.splitSpecularPackCache.get(specKey)
            val glesCc = pool.splitClearcoatPackCache.get(ccKey)
            assertNotNull(glesSpec)
            assertNotNull(glesCc)
            assertEquals(TexturePixelFormat.RGBA8, glesSpec!!.data.pixelFormat)
            assertFalse(glesSpec.data.isTopDown)
            assertEquals(TexturePixelFormat.RG8, glesCc!!.data.pixelFormat)
            assertFalse(glesCc.data.isTopDown)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun reconfigureToSameFormatDoesNotClearCachedEntries() {
        val pool = SharedRenderResourcePool()
        try {
            val compressor = MockBlockCompressor()
            val config = SyntheticPbrPackCompressionConfig(
                srgbFormat = TexturePixelFormat.ASTC_4X4,
                linearFormat = TexturePixelFormat.ASTC_4X4,
                blockCompressor = compressor,
            )
            pool.configureSyntheticPbrCompression(config)
            val src = solidRgba(8, 8, 100, 120, 140, 255)
            val key = OrmRepackKey(UUID.randomUUID(), UUID.randomUUID(), targetMaxDimension = 8)
            val ready = CountDownLatch(1)
            assertNull(pool.ormRepackPackCache.getOrEnqueue(key, fetchUncompressed = { _, _ -> src }) { ready.countDown() })
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            assertEquals(1, pool.ormRepackPackCache.size)

            // Re-applying identical effective format keeps cached entry intact.
            pool.configureSyntheticPbrCompression(config)
            assertEquals(1, pool.ormRepackPackCache.size)
            assertNotNull(pool.ormRepackPackCache.get(key))
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun compressionRunsOnBackgroundWorkerAndNotOnCallerThread() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val compressCalls = AtomicInteger(0)
            val compressor = MockBlockCompressor {
                val _ = compressCalls.incrementAndGet()
            }
            val cache = OrmRepackCache(
                workerScope = scope,
                ownsScope = false,
                targetPixelFormat = TexturePixelFormat.ASTC_4X4,
                blockCompressor = compressor,
            )
            val src = solidRgba(8, 8, 50, 100, 150, 255)
            val key = OrmRepackKey(UUID.randomUUID(), UUID.randomUUID(), targetMaxDimension = 8)

            // Scheduling on caller thread must return immediately without invoking compressor.
            assertNull(cache.getOrEnqueue(key, fetchUncompressed = { _, _ -> src }))
            assertEquals(0, compressCalls.get())
            assertEquals(1, cache.pendingJobCount)

            // Running queued background coroutine executes compression.
            runCurrent()
            advanceUntilIdle()
            assertEquals(1, compressCalls.get())
            assertEquals(TexturePixelFormat.ASTC_4X4, cache.get(key)?.data?.pixelFormat)
        } finally {
            scope.cancel()
        }
    }
}
