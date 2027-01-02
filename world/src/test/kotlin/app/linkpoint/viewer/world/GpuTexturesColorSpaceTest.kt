package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.shared.FilamentPreparationConfig
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.baseTextureUsageForFace
import app.linkpoint.viewer.world.shared.isKnownAlphaMaskedFace
import com.google.android.filament.Texture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class GpuTexturesColorSpaceTest {
    private fun opaqueRgba(width: Int, height: Int): TextureData = TextureData(
        width = width,
        height = height,
        hasAlpha = false,
        levels = listOf(ByteArray(width * height * 4) { 0xFF.toByte() }),
        isFullyTransparent = false,
        isPreviewMip = false,
    )

    @Test
    fun uncompressedInternalFormatSelectsSrgb8A8AndFallsBackToRgba8() {
        assertEquals(
            Texture.InternalFormat.SRGB8_A8,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                useCompactRgb565 = false,
                supportsSrgb8A8 = true,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                useCompactRgb565 = false,
                supportsSrgb8A8 = false,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.LINEAR,
                useCompactRgb565 = false,
                supportsSrgb8A8 = true,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGB565,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                useCompactRgb565 = true,
                supportsSrgb8A8 = true,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGB565,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                useCompactRgb565 = true,
                supportsSrgb8A8 = false,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGB565,
            GpuTextures.resolveUncompressedInternalFormat(
                colorSpace = TextureColorSpace.LINEAR,
                useCompactRgb565 = true,
                supportsSrgb8A8 = true,
            ),
        )
    }

    @Test
    fun mediaInternalFormatSelectsSrgb8A8WhenSupportedAndRgba8Otherwise() {
        assertEquals(
            Texture.InternalFormat.SRGB8_A8,
            GpuTextures.resolveMediaInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                supportsSrgb8A8 = true,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            GpuTextures.resolveMediaInternalFormat(
                colorSpace = TextureColorSpace.SRGB,
                supportsSrgb8A8 = false,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            GpuTextures.resolveMediaInternalFormat(
                colorSpace = TextureColorSpace.LINEAR,
                supportsSrgb8A8 = true,
            ),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            GpuTextures.resolveMediaInternalFormat(
                colorSpace = TextureColorSpace.LINEAR,
                supportsSrgb8A8 = false,
            ),
        )
    }

    @Test
    fun compressedFormatsSelectSrgbVariantsWhenSupportedAndFallBackToLinear() {
        assertEquals(
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.CompressedType.SRGB8_ALPHA8_ASTC_4x4,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_4X4, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.InternalFormat.RGBA_ASTC_4x4,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4, TextureColorSpace.SRGB) { false },
        )
        assertEquals(
            Texture.InternalFormat.ETC2_EAC_SRGBA8,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_EAC_RGBA8, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.CompressedType.ETC2_EAC_SRGBA8,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_EAC_RGBA8, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.InternalFormat.ETC2_SRGB8,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_RGB8, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.CompressedType.ETC2_SRGB8,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_RGB8, TextureColorSpace.SRGB) { true },
        )
        // Normal / MR maps pass LINEAR and always get linear compressed formats.
        assertEquals(
            Texture.InternalFormat.RGBA_ASTC_4x4,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4, TextureColorSpace.LINEAR) { true },
        )
    }

    @Test
    fun compactRgb565EligibilityExcludesAlphaPreviewCompressedAndNonCompactableDataMaps() {
        val opaque = opaqueRgba(64, 64)
        assertTrue(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // sRGB uploads are eligible for RGB565 compaction when allowCompactRgb565 is true
        // (lit shaders decode sRGB in-shader via uUseTexture = 2f / uUseEmissiveMap = 2f).
        assertTrue(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // sRGB uploads that opt out (projectors, terrain details) stay SRGB8_A8/RGBA8.
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = false,
                supportsRgb565 = true,
            ),
        )
        // Tangent-space normal maps are always excluded even if allowCompactRgb565 were true.
        val tangentNormal = TextureData(
            width = 64,
            height = 64,
            hasAlpha = false,
            levels = opaque.levels,
            usage = TextureUsage.TANGENT_NORMAL,
        )
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = tangentNormal,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // Disabled in FULL/BALANCED tiers.
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // Normal maps and metallic-roughness maps pass allowCompactRgb565 = false.
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = false,
                supportsRgb565 = true,
            ),
        )
        // Hardware unsupported fallback.
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = opaque,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = false,
            ),
        )
        // Alpha textures cannot use RGB565.
        val withAlpha = TextureData(
            width = 64,
            height = 64,
            hasAlpha = true,
            levels = opaque.levels,
            isFullyTransparent = false,
            isPreviewMip = false,
        )
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = withAlpha,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // Preview mips stay RGBA8/SRGB8_A8.
        val preview = TextureData(
            width = 64,
            height = 64,
            hasAlpha = false,
            levels = opaque.levels,
            isFullyTransparent = false,
            isPreviewMip = true,
        )
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = preview,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
        // Block-compressed textures already use ASTC/ETC2.
        val compressed = TextureData(
            width = 8,
            height = 8,
            hasAlpha = false,
            levels = listOf(ByteArray(64)),
            pixelFormat = TexturePixelFormat.ASTC_4X4,
        )
        assertFalse(
            GpuTextures.shouldUseCompactRgb565(
                data = compressed,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
            ),
        )
    }

    @Test
    fun estimateGpuBytesHalvesVramAccountingForRgb565() {
        val data = opaqueRgba(256, 256)
        val rgbaBytes = GpuTextures.estimateGpuBytes(data, useCompactRgb565 = false)
        val rgb565Bytes = GpuTextures.estimateGpuBytes(data, useCompactRgb565 = true)
        assertEquals(TextureEviction.gpuBytes(data), rgbaBytes)
        assertEquals(TextureEviction.gpuBytesRgb565(data), rgb565Bytes)
        assertEquals(rgbaBytes / 2L, rgb565Bytes)
    }

    @Test
    fun rgb565DescriptorPacksTopDownAndRecyclesPooledSlabOnCallback() {
        // 2x2 bottom-up RGBA8:
        // bottom row (y=0 in bottom-up): red (255,0,0), green (0,255,0)
        // top row (y=1 in bottom-up): blue (0,0,255), white (255,255,255)
        val bottomUp = byteArrayOf(
            0xFF.toByte(), 0x00, 0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(),
            0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        )
        val data = TextureData(width = 2, height = 2, hasAlpha = false, levels = listOf(bottomUp))
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 8192)

        val descriptor = GpuTextures.createTopDownRgb565PixelBufferDescriptor(data, pool)
        assertEquals(Texture.Format.RGB, descriptor.format)
        assertEquals(Texture.Type.USHORT_565, descriptor.type)
        val storage = (descriptor.storage as ByteBuffer).duplicate().order(ByteOrder.nativeOrder())
        assertEquals(8, storage.remaining())
        // Top-down row 0 should be blue (0x001F), white (0xFFFF)
        assertEquals(0x001F, storage.short.toInt() and 0xFFFF)
        assertEquals(0xFFFF, storage.short.toInt() and 0xFFFF)
        // Top-down row 1 should be red (0xF800), green (0x07E0)
        assertEquals(0xF800, storage.short.toInt() and 0xFFFF)
        assertEquals(0x07E0, storage.short.toInt() and 0xFFFF)

        assertEquals(0L, pool.pooledBytes)
        descriptor.callback?.run()
        assertTrue(pool.pooledBytes >= 64L)
    }

    @Test
    fun mediaClearAndSubRectDescriptorsReusePooledSlabsWithZeroDirectAllocationsAfterWarmup() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 8192)
        val clear1 = GpuTextures.createMediaClearPixelBufferDescriptor(4, 4, 0xFF112233.toInt(), pool)
        val storage1 = (clear1.storage as ByteBuffer).duplicate()
        assertEquals(4 * 4 * 4, storage1.remaining())
        assertEquals(0x11.toByte(), storage1.get(0))
        assertEquals(0x22.toByte(), storage1.get(1))
        assertEquals(0x33.toByte(), storage1.get(2))
        assertEquals(0xFF.toByte(), storage1.get(3))
        clear1.callback?.run()
        val pooledAfterClear = pool.pooledBytes
        assertTrue(pooledAfterClear >= 64L)

        // Sub-rect update borrows and returns the same pooled slab.
        val frame = MediaFrame(
            textureWidth = 4,
            textureHeight = 4,
            dirtyX = 0,
            dirtyY = 0,
            dirtyWidth = 4,
            dirtyHeight = 4,
            rgba = ByteArray(4 * 4 * 4) { it.toByte() },
        )
        val sub1 = GpuTextures.createMediaSubRectPixelBufferDescriptor(frame, pool)
        assertEquals(0L, pool.pooledBytes)
        sub1.callback?.run()
        assertEquals(pooledAfterClear, pool.pooledBytes)
    }

    @Test
    fun uncompressedMipPlanEnablesGenMipmappableOnlyWhenFormatIsMipmappable() {
        val mipmappableMulti = GpuTextures.resolveUncompressedMipPlan(
            requestedLevels = 9,
            formatMipmappable = true,
        )
        assertEquals(9, mipmappableMulti.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, mipmappableMulti.usage)
        assertTrue(mipmappableMulti.generateGpuMipmaps)

        val nonMipmappableMulti = GpuTextures.resolveUncompressedMipPlan(
            requestedLevels = 9,
            formatMipmappable = false,
        )
        assertEquals(1, nonMipmappableMulti.levels)
        assertEquals(Texture.Usage.DEFAULT, nonMipmappableMulti.usage)
        assertFalse(nonMipmappableMulti.generateGpuMipmaps)

        val singleLevel = GpuTextures.resolveUncompressedMipPlan(
            requestedLevels = 1,
            formatMipmappable = true,
        )
        assertEquals(1, singleLevel.levels)
        assertEquals(Texture.Usage.DEFAULT, singleLevel.usage)
        assertFalse(singleLevel.generateGpuMipmaps)

        val zeroRequested = GpuTextures.resolveUncompressedMipPlan(
            requestedLevels = 0,
            formatMipmappable = true,
        )
        assertEquals(1, zeroRequested.levels)
        assertEquals(Texture.Usage.DEFAULT, zeroRequested.usage)
        assertFalse(zeroRequested.generateGpuMipmaps)
    }

    @Test
    fun gpuTexturesHasZeroUnpooledAllocateDirectCalls() {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/world/GpuTextures.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/world/GpuTextures.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate GpuTextures.kt from ${File(".").absolutePath}")
        val src = file.readText()
        assertFalse(
            "GpuTextures.kt must borrow staging buffers from uploadStagingPool instead of ByteBuffer.allocateDirect",
            src.contains("ByteBuffer.allocateDirect("),
        )
    }

    @Test
    fun filamentMediaTextureDimensionsClampToActiveTierAndHardwareLimits() {
        assertEquals(
            256 to 256,
            GpuTextures.clampMediaTextureDimensions(
                width = 2048,
                height = 1024,
                tierMaxDimension = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).maxMediaTextureDimension,
                hardwareMaxTextureSize = 2048,
            ),
        )
        assertEquals(
            1024 to 512,
            GpuTextures.clampMediaTextureDimensions(
                width = 2048,
                height = 512,
                tierMaxDimension = RenderTierPolicy.forTier(DeviceTier.STANDARD).maxMediaTextureDimension,
                hardwareMaxTextureSize = 2048,
            ),
        )
        assertEquals(
            2048 to 2048,
            GpuTextures.clampMediaTextureDimensions(
                width = 4096,
                height = 2048,
                tierMaxDimension = RenderTierPolicy.forTier(DeviceTier.HIGH_END).maxMediaTextureDimension,
                hardwareMaxTextureSize = 2048,
            ),
        )
        // Hardware ceiling wins when lower than tier ceiling.
        assertEquals(
            512 to 512,
            GpuTextures.clampMediaTextureDimensions(
                width = 1024,
                height = 1024,
                tierMaxDimension = RenderTierPolicy.forTier(DeviceTier.HIGH_END).maxMediaTextureDimension,
                hardwareMaxTextureSize = 512,
            ),
        )
    }

    @Test
    fun filamentMediaSubRectValidationRejectsOverflowingDirtyRects() {
        val valid = MediaFrame(
            textureWidth = 256,
            textureHeight = 256,
            dirtyX = 64,
            dirtyY = 64,
            dirtyWidth = 128,
            dirtyHeight = 128,
            rgba = ByteArray(128 * 128 * 4),
        )
        assertTrue(GpuTextures.mediaSubRectFitsTexture(256, 256, valid))

        val overflow = MediaFrame(
            textureWidth = 512,
            textureHeight = 512,
            dirtyX = 200,
            dirtyY = 0,
            dirtyWidth = 128,
            dirtyHeight = 128,
            rgba = ByteArray(128 * 128 * 4),
        )
        assertFalse(GpuTextures.mediaSubRectFitsTexture(256, 256, overflow))
    }

    @Test
    fun requiresShaderSrgbDecodeIsTrueForEverySrgbFallbackAndFalseForHardwareSrgbOrLinear() {
        // Compressed ASTC/ETC2 fallbacks when hardware sRGB compressed formats are unavailable.
        val astcFallback = GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4, TextureColorSpace.SRGB) { false }
        val etc2RgbaFallback = GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_EAC_RGBA8, TextureColorSpace.SRGB) { false }
        val etc2RgbFallback = GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_RGB8, TextureColorSpace.SRGB) { false }
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, astcFallback))
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, etc2RgbaFallback))
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, etc2RgbFallback))

        // Uncompressed RGBA8, compacted RGB565, and media RGBA8 sRGB fallbacks.
        val uncompressedRgba8Fallback = GpuTextures.resolveUncompressedInternalFormat(
            colorSpace = TextureColorSpace.SRGB,
            useCompactRgb565 = false,
            supportsSrgb8A8 = false,
        )
        val uncompressedRgb565 = GpuTextures.resolveUncompressedInternalFormat(
            colorSpace = TextureColorSpace.SRGB,
            useCompactRgb565 = true,
            supportsSrgb8A8 = true,
        )
        val mediaRgba8Fallback = GpuTextures.resolveMediaInternalFormat(
            colorSpace = TextureColorSpace.SRGB,
            supportsSrgb8A8 = false,
        )
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, uncompressedRgba8Fallback))
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, uncompressedRgb565))
        assertTrue(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, mediaRgba8Fallback))

        // Hardware sRGB formats decode on the GPU and must keep requiresShaderSrgbDecode false.
        assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, Texture.InternalFormat.SRGB8_A8))
        assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4))
        assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, Texture.InternalFormat.ETC2_EAC_SRGBA8))
        assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.SRGB, Texture.InternalFormat.ETC2_SRGB8))

        // Linear data textures (normal, metallic-roughness, occlusion, linear media) never decode sRGB.
        for (format in listOf(
            Texture.InternalFormat.RGBA8,
            Texture.InternalFormat.RGB565,
            Texture.InternalFormat.RG8,
            Texture.InternalFormat.RGBA_ASTC_4x4,
            Texture.InternalFormat.ETC2_EAC_RGBA8,
            Texture.InternalFormat.ETC2_RGB8,
        )) {
            assertFalse(GpuTextures.requiresShaderSrgbDecode(TextureColorSpace.LINEAR, format))
        }
    }

    @Test
    fun buildUploadedGpuTexturePreservesNonSquareHeightAndShaderSrgbDecodeFlag() {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe
        val dummyTexture = unsafe.allocateInstance(Texture::class.java) as Texture
        val nonSquare = TextureData(
            width = 512,
            height = 128,
            hasAlpha = true,
            levels = listOf(ByteArray(512 * 128 * 4)),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = 512,
            pixelFormat = TexturePixelFormat.RGBA8,
        )

        val uploaded = GpuTextures.buildUploadedGpuTexture(
            texture = dummyTexture,
            data = nonSquare,
            requiresShaderSrgbDecode = true,
        )
        assertSame(dummyTexture, uploaded.texture)
        assertEquals(512, uploaded.width)
        assertEquals(128, uploaded.height)
        assertTrue(uploaded.requiresShaderSrgbDecode)
        assertTrue(uploaded.hasAlpha)

        val srgbMediaView = GpuTextures.resolveMediaTextureView(uploaded, TextureColorSpace.SRGB)
        assertSame(uploaded, srgbMediaView)
        assertTrue(srgbMediaView.requiresShaderSrgbDecode)

        val linearMediaView = GpuTextures.resolveMediaTextureView(uploaded, TextureColorSpace.LINEAR)
        assertSame(dummyTexture, linearMediaView.texture)
        assertEquals(512, linearMediaView.width)
        assertEquals(128, linearMediaView.height)
        assertFalse(linearMediaView.requiresShaderSrgbDecode)
    }

    @Test
    fun resolveGpuMipmapSupportGatesOffMipmapsWhenBackendDisallowsGpuGeneration() {
        assertTrue(
            GpuTextures.resolveGpuMipmapSupport(
                allowGpuMipmapGeneration = true,
                formatMipmappable = true,
            ),
        )
        assertFalse(
            GpuTextures.resolveGpuMipmapSupport(
                allowGpuMipmapGeneration = true,
                formatMipmappable = false,
            ),
        )
        assertFalse(
            "Software OpenGL ES gate must disable GPU mipmap generation even when driver reports format mipmappable",
            GpuTextures.resolveGpuMipmapSupport(
                allowGpuMipmapGeneration = false,
                formatMipmappable = true,
            ),
        )
        assertFalse(
            GpuTextures.resolveGpuMipmapSupport(
                allowGpuMipmapGeneration = false,
                formatMipmappable = false,
            ),
        )

        val gatedTerrainPlan = resolveTerrainPbrArrayMipPlan(
            dim = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            supportsRgba8Mipmaps = GpuTextures.resolveGpuMipmapSupport(
                allowGpuMipmapGeneration = false,
                formatMipmappable = true,
            ),
        )
        assertEquals(1, gatedTerrainPlan.levels)
        assertFalse(gatedTerrainPlan.generateGpuMipmaps)
        assertEquals(Texture.Usage.DEFAULT, gatedTerrainPlan.usage)
    }

    @Test
    fun srgbRgb565AndFallbackRgba8SelectMultiLevelCpuMipUploadWithoutGpuGenerateMipmaps() {
        val srgbOpaque = TextureData(
            width = 64,
            height = 64,
            hasAlpha = false,
            levels = listOf(ByteArray(64 * 64 * 4) { 0xFF.toByte() }),
            usage = TextureUsage.SRGB_COLOR,
        )
        val pool = SharedRenderResourcePool()
        try {
            // 1. sRGB RGB565 upload: full CPU sRGB mip chain, generateGpuMipmaps = false, requiresShaderSrgbDecode = true.
            val rgb565Prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val rgb565Entry = pool.putTexture(UUID(1L, 1L), srgbOpaque, filamentPrepared = rgb565Prepared)
            val rgb565Plan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = rgb565Entry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertTrue(rgb565Plan.useCompactRgb565)
            assertEquals(Texture.InternalFormat.RGB565, rgb565Plan.internalFormat)
            assertTrue(rgb565Plan.requiresShaderSrgbDecode)
            assertTrue(rgb565Plan.useCpuSrgbMipChain)
            assertEquals(srgbOpaque.expectedGpuMipLevels(), rgb565Plan.mipPlan.levels)
            assertEquals(Texture.Usage.DEFAULT, rgb565Plan.mipPlan.usage)
            assertFalse(rgb565Plan.mipPlan.generateGpuMipmaps)
            assertSame(rgb565Prepared, rgb565Plan.preparedToUse)

            // 2. sRGB fallback RGBA8 (supportsSrgb8A8 = false): full CPU sRGB mip chain, generateGpuMipmaps = false, requiresShaderSrgbDecode = true.
            val fallbackPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = false,
                    supportsRgb565 = true,
                ),
            )!!
            val fallbackEntry = pool.putTexture(UUID(1L, 2L), srgbOpaque, filamentPrepared = fallbackPrepared)
            val fallbackPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = fallbackEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = false,
                isFormatMipmappable = { true },
            )
            assertFalse(fallbackPlan.useCompactRgb565)
            assertEquals(Texture.InternalFormat.RGBA8, fallbackPlan.internalFormat)
            assertTrue(fallbackPlan.requiresShaderSrgbDecode)
            assertTrue(fallbackPlan.useCpuSrgbMipChain)
            assertEquals(srgbOpaque.expectedGpuMipLevels(), fallbackPlan.mipPlan.levels)
            assertEquals(Texture.Usage.DEFAULT, fallbackPlan.mipPlan.usage)
            assertFalse(fallbackPlan.mipPlan.generateGpuMipmaps)
            assertSame(fallbackPrepared, fallbackPlan.preparedToUse)

            // 3. Hardware SRGB8_A8 keeps GPU mipmap generation with level-0 prepared buffer.
            val hwSrgbPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val hwSrgbEntry = pool.putTexture(UUID(1L, 3L), srgbOpaque, filamentPrepared = hwSrgbPrepared)
            val hwSrgbPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = hwSrgbEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertEquals(Texture.InternalFormat.SRGB8_A8, hwSrgbPlan.internalFormat)
            assertFalse(hwSrgbPlan.requiresShaderSrgbDecode)
            assertFalse(hwSrgbPlan.useCpuSrgbMipChain)
            assertTrue(hwSrgbPlan.mipPlan.generateGpuMipmaps)
            assertSame(hwSrgbPrepared, hwSrgbPlan.preparedToUse)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun uncompressedUploadPlanFallsBackSafelyWhenEntryIsNullOrCompactionModeChanged() {
        val srgbOpaque = TextureData(
            width = 32,
            height = 32,
            hasAlpha = false,
            levels = listOf(ByteArray(32 * 32 * 4) { 0xCC.toByte() }),
            usage = TextureUsage.SRGB_COLOR,
        )
        val pool = SharedRenderResourcePool()
        try {
            // Null entry -> preparedToUse is null, but CPU sRGB mip plan is still selected safely.
            val nullEntryPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = null,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertNull(nullEntryPlan.preparedToUse)
            assertTrue(nullEntryPlan.useCompactRgb565)
            assertTrue(nullEntryPlan.useCpuSrgbMipChain)
            assertFalse(nullEntryPlan.mipPlan.generateGpuMipmaps)

            // Entry prepared as RGB565, then preferCompactOpaqueRgb565 flips to false before upload -> mismatch -> fallback.
            val rgb565Prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val rgb565Entry = pool.putTexture(UUID(2L, 1L), srgbOpaque, filamentPrepared = rgb565Prepared)
            val flippedToRgbaPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = rgb565Entry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertNull("Compaction mismatch must reject prepared RGB565 entry", flippedToRgbaPlan.preparedToUse)
            assertFalse(flippedToRgbaPlan.useCompactRgb565)
            assertEquals(Texture.InternalFormat.SRGB8_A8, flippedToRgbaPlan.internalFormat)

            // Entry prepared as RGBA8 level-0, then preferCompactOpaqueRgb565 flips to true before upload -> mismatch -> fallback.
            val rgbaPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val rgbaEntry = pool.putTexture(UUID(2L, 2L), srgbOpaque, filamentPrepared = rgbaPrepared)
            val flippedToRgb565Plan = GpuTextures.resolveUncompressedUploadPlan(
                data = srgbOpaque,
                entry = rgbaEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertNull("Compaction mismatch must reject prepared RGBA8 entry", flippedToRgb565Plan.preparedToUse)
            assertTrue(flippedToRgb565Plan.useCompactRgb565)
            assertTrue(flippedToRgb565Plan.useCpuSrgbMipChain)
            assertFalse(flippedToRgb565Plan.mipPlan.generateGpuMipmaps)

            // Prepared RGB565 descriptor recycles pooled slab strictly on callback.
            val stagingPool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 8192)
            val descriptor = GpuTextures.createPreparedRgb565LevelDescriptor(rgb565Prepared.levels[0], stagingPool)
            assertEquals(Texture.Format.RGB, descriptor.format)
            assertEquals(Texture.Type.USHORT_565, descriptor.type)
            assertEquals(0L, stagingPool.pooledBytes)
            assertNotNull(descriptor.callback)
            descriptor.callback!!.run()
            assertTrue(stagingPool.pooledBytes >= 64L)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun midFlightConfigToggleWithEmptyRawLevelsDerivesFromLosslessPreparedOrReRequestsOnLossyMismatch() {
        // Distinct top/bottom rows so vertical flip correctness is verified.
        val w = 16
        val h = 16
        val bottomUpRgba = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = (y * w + x) * 4
                bottomUpRgba[i] = (y * 16).toByte()
                bottomUpRgba[i + 1] = (x * 16).toByte()
                bottomUpRgba[i + 2] = 0x80.toByte()
                bottomUpRgba[i + 3] = 0xFF.toByte()
            }
        }
        val srgbOpaque = TextureData(
            width = w,
            height = h,
            hasAlpha = false,
            levels = listOf(bottomUpRgba),
            usage = TextureUsage.SRGB_COLOR,
        )
        val linearOpaque = TextureData(
            width = w,
            height = h,
            hasAlpha = false,
            levels = listOf(bottomUpRgba),
            usage = TextureUsage.LINEAR_DATA,
        )
        val strippedSrgb = SharedTextureStreamer.stripRawLevels(srgbOpaque)
        val strippedLinear = SharedTextureStreamer.stripRawLevels(linearOpaque)
        assertTrue(strippedSrgb.levels.isEmpty())

        val pool = SharedRenderResourcePool()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // 1. Prepared as lossless top-down RGBA8 (preferCompactOpaqueRgb565 = false), raw levels dropped,
            //    then preferCompactOpaqueRgb565 toggles to true mid-flight -> derive CPU sRGB RGB565 mip chain
            //    directly from prepared.levels[0] with flipSourceVertically = false.
            val losslessPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val losslessEntry = pool.putTexture(UUID(3L, 1L), strippedSrgb, filamentPrepared = losslessPrepared)
            val srgbCompactPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = strippedSrgb,
                entry = losslessEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertNull(srgbCompactPlan.preparedToUse)
            assertFalse(srgbCompactPlan.requiresReDecode)
            assertTrue(srgbCompactPlan.useCompactRgb565)
            assertTrue(srgbCompactPlan.useCpuSrgbMipChain)
            assertNotNull(srgbCompactPlan.fallbackTopDownRgbaLevel0)
            val derivedMips = TextureOps.buildSrgbMipChain(
                rgba = srgbCompactPlan.fallbackTopDownRgbaLevel0!!,
                w = w,
                h = h,
                flipSourceVertically = false,
                packRgb565 = true,
            )
            val expectedMips = TextureOps.buildSrgbMipChain(
                rgba = bottomUpRgba,
                w = w,
                h = h,
                flipSourceVertically = true,
                packRgb565 = true,
            )
            assertEquals(expectedMips.size, derivedMips.size)
            for (level in expectedMips.indices) {
                assertArrayEquals(expectedMips[level], derivedMips[level])
            }

            // 2. Linear lossless top-down RGBA8 + mid-flight toggle to RGB565 -> packRgb565NativeOrder without flip.
            val linearLosslessEntry = pool.putTexture(UUID(3L, 2L), strippedLinear, filamentPrepared = losslessPrepared)
            val linearCompactPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = strippedLinear,
                entry = linearLosslessEntry,
                colorSpace = TextureColorSpace.LINEAR,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertNull(linearCompactPlan.preparedToUse)
            assertFalse(linearCompactPlan.requiresReDecode)
            assertTrue(linearCompactPlan.useCompactRgb565)
            assertFalse(linearCompactPlan.useCpuSrgbMipChain)
            assertNotNull(linearCompactPlan.fallbackTopDownRgbaLevel0)
            val derivedLevel0 = TextureOps.packRgb565NativeOrder(linearCompactPlan.fallbackTopDownRgbaLevel0!!, w * h)
            val expectedLevel0 = TextureOps.flipAndPackRgb565NativeOrder(bottomUpRgba, w, h)
            assertArrayEquals(expectedLevel0, derivedLevel0)

            // 3. Prepared as lossy RGB565, raw levels dropped, then preferCompactOpaqueRgb565 toggles to false
            //    or allowCompactRgb565 = false -> requiresReDecode = true, and SharedTextureCacheCoordinator
            //    purges the incompatible entry and re-requests from TextureFetcher without IndexOutOfBoundsException.
            val lossyRgb565Prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = srgbOpaque,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                ),
            )!!
            val mismatchId = UUID(3L, 3L)
            val lossyEntry = pool.putTexture(mismatchId, strippedSrgb, filamentPrepared = lossyRgb565Prepared)
            val toggledOffPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = strippedSrgb,
                entry = lossyEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertTrue("Lossy RGB565 with empty raw levels must require re-decode for RGBA8", toggledOffPlan.requiresReDecode)
            assertNull(toggledOffPlan.preparedToUse)
            assertNull(toggledOffPlan.fallbackTopDownRgbaLevel0)

            val disallowedCompactPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = strippedSrgb,
                entry = lossyEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = true,
                allowCompactRgb565 = false,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertTrue("allowCompactRgb565=false on lossy RGB565 with empty raw levels must require re-decode", disallowedCompactPlan.requiresReDecode)

            val httpRequests = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    val _ = httpRequests.incrementAndGet()
                    return HttpResponse(404, ByteArray(0))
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
            val fetcher = TextureFetcher(http, scope, { "https://sim.test/GetTexture" }, maxDimension = 128)
            val uploadCalls = AtomicInteger(0)
            val backend = object : TextureCacheBackend<String> {
                override fun isPreviewMip(texture: String): Boolean = false
                override fun targetMaxDimension(texture: String): Int = 128
                override fun supportsFormat(format: TexturePixelFormat): Boolean = true
                override fun isUploadCompatible(
                    data: TextureData,
                    entry: SharedTextureEntry?,
                    colorSpace: TextureColorSpace,
                    allowCompactRgb565: Boolean,
                ): Boolean {
                    if (data.levels.isNotEmpty()) return true
                    val plan = GpuTextures.resolveUncompressedUploadPlan(
                        data = data,
                        entry = entry,
                        colorSpace = colorSpace,
                        preferCompactOpaqueRgb565 = false,
                        allowCompactRgb565 = allowCompactRgb565,
                        supportsRgb565 = true,
                        supportsSrgb8A8 = true,
                        isFormatMipmappable = { true },
                    )
                    return !plan.requiresReDecode
                }

                override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)
                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): String {
                    val _ = uploadCalls.incrementAndGet()
                    return "tex-$id"
                }

                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): String = "media"
                override fun uploadMediaSubRect(texture: String, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: String, replacement: String) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: String, replacement: String) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: String) = Unit
                override fun destroyEvictedTexture(id: UUID, oldTexture: String) = Unit
                override fun destroyOnTeardown(texture: String) = Unit
            }
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
            )
            coordinator.beginFrameBudget()
            assertTrue(
                pool.enqueueReadyForGpuIfPooled(
                    id = mismatchId,
                    priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                    distanceSq = 1f,
                ),
            )
            coordinator.recordHint(mismatchId, TextureColorSpace.SRGB, allowCompactRgb565 = false)
            val uploaded = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 4)
            assertTrue("Incompatible lossy RGB565 entry must not upload", uploaded.isEmpty())
            assertEquals(0, uploadCalls.get())
            assertNull("Incompatible entry must be purged from sharedPool", pool.peekTexture(mismatchId))
            assertTrue(
                "Incompatible entry must trigger a re-request from TextureFetcher",
                fetcher.hasAny(mismatchId) || httpRequests.get() > 0 || fetcher.failure(mismatchId, TextureUsage.SRGB_COLOR) != null,
            )
            coordinator.destroy()
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun srgbAlphaMaskTextureUsesCoveragePreservingCpuMipChainWhileBlendKeepsGpuMipmaps() {
        val size = 32
        val rgba = ByteArray(size * size * 4)
        val cx = (size - 1) * 0.5f
        val cy = (size - 1) * 0.5f
        for (y in 0 until size) {
            for (x in 0 until size) {
                val dx = x - cx
                val dy = y - cy
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                val alpha = ((10.5f - dist) / 3.0f).coerceIn(0f, 1f)
                val aByte = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
                val i = (y * size + x) * 4
                rgba[i] = if (aByte > 0) 60.toByte() else 0
                rgba[i + 1] = if (aByte > 0) 180.toByte() else 0
                rgba[i + 2] = if (aByte > 0) 40.toByte() else 0
                rgba[i + 3] = aByte.toByte()
            }
        }
        val maskData = TextureData(
            width = size,
            height = size,
            hasAlpha = true,
            levels = listOf(rgba),
            usage = TextureUsage.SRGB_COLOR_ALPHA_MASK,
        )
        val blendData = TextureData(
            width = size,
            height = size,
            hasAlpha = true,
            levels = listOf(rgba),
            usage = TextureUsage.SRGB_COLOR,
        )
        val config = FilamentPreparationConfig(
            preferCompactOpaqueRgb565 = false,
            supportsSrgb8A8 = true,
            supportsRgb565 = true,
        )
        val pool = SharedRenderResourcePool()
        try {
            val maskPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = maskData,
                allowCompactRgb565 = true,
                config = config,
            )!!
            assertEquals(maskData.expectedGpuMipLevels(), maskPrepared.levels.size)
            fun coverage(bytes: ByteArray, w: Int, h: Int): Float {
                val total = w * h
                var passing = 0
                for (p in 0 until total) {
                    if ((bytes[p * 4 + 3].toInt() and 0xFF) >= 128) passing++
                }
                return passing.toFloat() / total.toFloat()
            }
            val l0Coverage = coverage(maskPrepared.levels[0], size, size)
            val l1Coverage = coverage(maskPrepared.levels[1], size / 2, size / 2)
            assertTrue(
                "SRGB_COLOR_ALPHA_MASK prepared mip 1 coverage ($l1Coverage) should stay close to level 0 ($l0Coverage)",
                kotlin.math.abs(l1Coverage - l0Coverage) <= 0.04f,
            )

            val maskEntry = pool.putTexture(UUID(4L, 1L), maskData, filamentPrepared = maskPrepared)
            val maskPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = maskData,
                entry = maskEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertEquals(Texture.InternalFormat.SRGB8_A8, maskPlan.internalFormat)
            assertFalse(maskPlan.requiresShaderSrgbDecode)
            assertTrue(maskPlan.useCpuSrgbMipChain)
            assertFalse(maskPlan.mipPlan.generateGpuMipmaps)
            assertEquals(Texture.Usage.DEFAULT, maskPlan.mipPlan.usage)
            assertEquals(maskData.expectedGpuMipLevels(), maskPlan.mipPlan.levels)
            assertSame(maskPrepared, maskPlan.preparedToUse)

            // Standard BLEND / SRGB_COLOR keeps GPU mipmap generation with a single prepared level-0 buffer.
            val blendPrepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = blendData,
                allowCompactRgb565 = true,
                config = config,
            )!!
            assertEquals(1, blendPrepared.levels.size)
            val blendEntry = pool.putTexture(UUID(4L, 2L), blendData, filamentPrepared = blendPrepared)
            val blendPlan = GpuTextures.resolveUncompressedUploadPlan(
                data = blendData,
                entry = blendEntry,
                colorSpace = TextureColorSpace.SRGB,
                preferCompactOpaqueRgb565 = false,
                allowCompactRgb565 = true,
                supportsRgb565 = true,
                supportsSrgb8A8 = true,
                isFormatMipmappable = { true },
            )
            assertEquals(Texture.InternalFormat.SRGB8_A8, blendPlan.internalFormat)
            assertFalse(blendPlan.requiresShaderSrgbDecode)
            assertFalse(blendPlan.useCpuSrgbMipChain)
            assertTrue(blendPlan.mipPlan.generateGpuMipmaps)
            assertSame(blendPrepared, blendPlan.preparedToUse)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun knownAlphaMaskedFaceSelectsAlphaMaskUsageOnlyForMaskedSrgbFaces() {
        assertTrue(isKnownAlphaMaskedFace(pbrAlphaMode = AlphaMode.MASK, legacyAlphaMode = null))
        assertFalse(isKnownAlphaMaskedFace(pbrAlphaMode = AlphaMode.BLEND, legacyAlphaMode = LegacyAlphaMode.MASK))
        assertFalse(isKnownAlphaMaskedFace(pbrAlphaMode = AlphaMode.OPAQUE, legacyAlphaMode = LegacyAlphaMode.MASK))
        assertTrue(isKnownAlphaMaskedFace(pbrAlphaMode = null, legacyAlphaMode = LegacyAlphaMode.MASK))
        assertFalse(isKnownAlphaMaskedFace(pbrAlphaMode = null, legacyAlphaMode = LegacyAlphaMode.BLEND, isFoliageCard = true))
        assertTrue(isKnownAlphaMaskedFace(pbrAlphaMode = null, legacyAlphaMode = null, isFoliageCard = true))
        assertFalse(isKnownAlphaMaskedFace(pbrAlphaMode = null, legacyAlphaMode = null, isFoliageCard = false))

        assertEquals(
            TextureUsage.SRGB_COLOR_ALPHA_MASK,
            baseTextureUsageForFace(TextureColorSpace.SRGB, isAlphaMasked = true),
        )
        assertEquals(
            TextureUsage.SRGB_COLOR,
            baseTextureUsageForFace(TextureColorSpace.SRGB, isAlphaMasked = false),
        )
        assertEquals(
            TextureUsage.LINEAR_DATA,
            baseTextureUsageForFace(TextureColorSpace.LINEAR, isAlphaMasked = true),
        )
    }
}
