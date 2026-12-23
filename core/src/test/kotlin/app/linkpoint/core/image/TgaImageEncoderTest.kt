package app.linkpoint.core.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TgaImageEncoderTest {

    @Test
    fun encodesOpaqueBottomUpTextureAs24BitBgrType2Tga() {
        // 2x2 bottom-up RGBA8 texture:
        // Row 0 (bottom): (R=10, G=20, B=30, A=255), (R=40, G=50, B=60, A=255)
        // Row 1 (top):    (R=70, G=80, B=90, A=255), (R=100, G=110, B=120, A=255)
        val rgba = byteArrayOf(
            10, 20, 30, -1, 40, 50, 60, -1,
            70, 80, 90, -1, 100, 110, 120, -1,
        )
        val tex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(rgba),
            isTopDown = false,
        )

        val bytes = TgaImageEncoder.encodeToByteArray(tex)

        // 18-byte header + 4 pixels * 3 bytes = 30 bytes
        assertEquals(30, bytes.size)
        // Header checks
        assertEquals(0, bytes[0].toInt() and 0xFF) // ID length
        assertEquals(0, bytes[1].toInt() and 0xFF) // Color map type
        assertEquals(2, bytes[2].toInt() and 0xFF) // Uncompressed true-color
        assertEquals(2, (bytes[12].toInt() and 0xFF) or ((bytes[13].toInt() and 0xFF) shl 8))
        assertEquals(2, (bytes[14].toInt() and 0xFF) or ((bytes[15].toInt() and 0xFF) shl 8))
        assertEquals(24, bytes[16].toInt() and 0xFF) // 24 bpp
        assertEquals(0x00, bytes[17].toInt() and 0xFF) // bottom-left, 0 alpha bits

        // Pixel payload: bottom row first, BGR order
        val expectedPixels = byteArrayOf(
            30, 20, 10, 60, 50, 40,
            90, 80, 70, 120, 110, 100,
        )
        assertArrayEquals(expectedPixels, bytes.copyOfRange(18, bytes.size))
    }

    @Test
    fun encodesAlphaBottomUpTextureAs32BitBgraType2Tga() {
        // 2x1 bottom-up RGBA8 texture with alpha
        val rgba = byteArrayOf(
            1,
            2,
            3,
            4,
            10,
            20,
            30,
            128.toByte(),
        )
        val tex = TextureData(
            width = 2,
            height = 1,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = false,
        )

        val bytes = TgaImageEncoder.encodeToByteArray(tex)

        // 18-byte header + 2 pixels * 4 bytes = 26 bytes
        assertEquals(26, bytes.size)
        assertEquals(2, bytes[2].toInt() and 0xFF)
        assertEquals(2, (bytes[12].toInt() and 0xFF) or ((bytes[13].toInt() and 0xFF) shl 8))
        assertEquals(1, (bytes[14].toInt() and 0xFF) or ((bytes[15].toInt() and 0xFF) shl 8))
        assertEquals(32, bytes[16].toInt() and 0xFF) // 32 bpp
        assertEquals(0x08, bytes[17].toInt() and 0xFF) // bottom-left, 8 alpha bits

        val expectedPixels = byteArrayOf(
            3,
            2,
            1,
            4,
            30,
            20,
            10,
            128.toByte(),
        )
        assertArrayEquals(expectedPixels, bytes.copyOfRange(18, bytes.size))
    }

    @Test
    fun flipsTopDownTextureToStandardBottomLeftOrigin() {
        // 2x2 top-down RGBA8 texture:
        // Row 0 (top):    (R=200, G=10, B=20, A=255), (R=201, G=11, B=21, A=128)
        // Row 1 (bottom): (R=100, G=30, B=40, A=64),  (R=101, G=31, B=41, A=0)
        val rgba = byteArrayOf(
            200.toByte(), 10, 20, 255.toByte(), 201.toByte(), 11, 21, 128.toByte(),
            100, 30, 40, 64, 101, 31, 41, 0,
        )
        val tex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = true,
        )

        val bytes = TgaImageEncoder.encodeToByteArray(tex)

        assertEquals(18 + 16, bytes.size)
        assertEquals(32, bytes[16].toInt() and 0xFF)
        assertEquals(0x08, bytes[17].toInt() and 0xFF)

        // Bottom row must appear first in bottom-left TGA
        val expectedPixels = byteArrayOf(
            40, 30, 100, 64, 41, 31, 101, 0,
            20, 10, 200.toByte(), 255.toByte(), 21, 11, 201.toByte(), 128.toByte(),
        )
        assertArrayEquals(expectedPixels, bytes.copyOfRange(18, bytes.size))
    }

    @Test
    fun encodesLittleEndianDimensionsAbove255() {
        val width = 300 // 0x012C -> [0x2C, 0x01]
        val height = 260 // 0x0104 -> [0x04, 0x01]
        val rgba = ByteArray(width * height * 4)
        val tex = TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(rgba),
            isTopDown = false,
        )

        val bytes = TgaImageEncoder.encodeToByteArray(tex)

        assertEquals(18 + width * height * 3, bytes.size)
        assertEquals(0x2C, bytes[12].toInt() and 0xFF)
        assertEquals(0x01, bytes[13].toInt() and 0xFF)
        assertEquals(0x04, bytes[14].toInt() and 0xFF)
        assertEquals(0x01, bytes[15].toInt() and 0xFF)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonRgba8PixelFormat() {
        val tex = TextureData(
            width = 4,
            height = 4,
            hasAlpha = false,
            levels = listOf(ByteArray(16)),
            pixelFormat = TexturePixelFormat.ASTC_4X4,
        )
        val _ = TgaImageEncoder.encodeToByteArray(tex)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedLevelBuffer() {
        val tex = TextureData(
            width = 4,
            height = 4,
            hasAlpha = true,
            levels = listOf(ByteArray(16)),
        )
        val _ = TgaImageEncoder.encodeToByteArray(tex)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroDimensions() {
        val tex = TextureData(
            width = 0,
            height = 4,
            hasAlpha = false,
            levels = listOf(ByteArray(0)),
        )
        val _ = TgaImageEncoder.encodeToByteArray(tex)
    }
}
