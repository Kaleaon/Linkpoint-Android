package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TexturePixelFormat
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuTextureCompressionTest {
    @Test
    fun selectCompressionProfilePrioritizesAstcOverEtc2() {
        val profile = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.alphaFormat)
        assertTrue(profile.isEnabled)
    }

    @Test
    fun selectCompressionProfileFallsBackToEtc2WhenAstcUnavailable() {
        val profile = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ETC2_RGB8, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, profile.alphaFormat)
        assertTrue(profile.isEnabled)
    }

    @Test
    fun selectCompressionProfileHandlesPartialEtc2Support() {
        val rgbaOnly = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_EAC_RGBA8
        }
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, rgbaOnly.opaqueFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, rgbaOnly.alphaFormat)

        val rgbOnly = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ETC2_RGB8, rgbOnly.opaqueFormat)
        assertEquals(TexturePixelFormat.RGBA8, rgbOnly.alphaFormat)
    }

    @Test
    fun selectCompressionProfileFallsBackToRgba8WhenNothingSupported() {
        val profile = GpuTextures.selectCompressionProfile { false }
        assertEquals(TextureCompressionProfile.UNCOMPRESSED, profile)
        assertFalse(profile.isEnabled)
    }

    @Test
    fun filamentFormatMappingsMatchPixelFormats() {
        assertEquals(Texture.InternalFormat.RGBA_ASTC_4x4, GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4))
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_4X4))

        assertEquals(Texture.InternalFormat.ETC2_EAC_RGBA8, GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_EAC_RGBA8))
        assertEquals(Texture.CompressedType.ETC2_EAC_RGBA8, GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_EAC_RGBA8))

        assertEquals(Texture.InternalFormat.ETC2_RGB8, GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_RGB8))
        assertEquals(Texture.CompressedType.ETC2_RGB8, GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_RGB8))

        assertEquals(Texture.InternalFormat.RGBA8, GpuTextures.filamentInternalFormat(TexturePixelFormat.RGBA8))
        assertNull(GpuTextures.filamentCompressedType(TexturePixelFormat.RGBA8))
    }

    @Test
    fun compressedLevelDescriptorRecyclesSlabOnCallback() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 8192)
        val payload = ByteArray(128) { it.toByte() }
        val descriptor = GpuTextures.createCompressedLevelDescriptor(
            levelBytes = payload,
            compressedType = Texture.CompressedType.RGBA_ASTC_4x4,
            stagingPool = pool,
        )
        assertEquals(128, descriptor.compressedSizeInBytes)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, descriptor.compressedFormat)
        assertEquals(0L, pool.pooledBytes)
        descriptor.callback?.run()
        assertTrue(pool.pooledBytes >= 128L)
    }
}
