package app.linkpoint.core.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class J2kEncoderTest {
    @Test
    fun targetPowerOfTwoDimensionsRoundsAndClampsTo1024() {
        assertEquals(1 to 1, J2kEncoder.targetPowerOfTwoDimensions(1, 1))
        assertEquals(64 to 128, J2kEncoder.targetPowerOfTwoDimensions(64, 128))
        assertEquals(256 to 512, J2kEncoder.targetPowerOfTwoDimensions(300, 480))
        assertEquals(1024 to 1024, J2kEncoder.targetPowerOfTwoDimensions(4032, 3024))
        assertEquals(512 to 1024, J2kEncoder.targetPowerOfTwoDimensions(512, 1200))
    }

    @Test
    fun losslessRoundTripForRgbGradientAndCheckerboard() {
        val w = 64
        val h = 64
        val rgb = ByteArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = (y * w + x) * 3
                val checker = if (((x / 4) + (y / 4)) % 2 == 0) 255 else 0
                rgb[idx] = (x * 4).toByte()
                rgb[idx + 1] = (y * 4).toByte()
                rgb[idx + 2] = checker.toByte()
            }
        }
        val j2k = J2kEncoder.encodeCodestream(rgb, w, h, components = 3)
        assertTrue(j2k.size > 32)
        assertEquals(0xFF.toByte(), j2k[0])
        assertEquals(0x4F.toByte(), j2k[1])

        val decoded = J2kDecoder.decode(j2k)
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(3, decoded.components)
        assertArrayEquals(rgb, decoded.data)
    }

    @Test
    fun losslessRoundTripForRgbaWithAlphaChannel() {
        val w = 128
        val h = 64
        val rnd = Random(42)
        val rgba = ByteArray(w * h * 4)
        rnd.nextBytes(rgba)

        val j2k = J2kEncoder.encodeRgba(rgba, w, h, stripOpaqueAlpha = false)
        val decoded = J2kDecoder.decode(j2k)
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertEquals(4, decoded.components)
        assertArrayEquals(rgba, decoded.data)
    }

    @Test
    fun encodeRgbaStripsOpaqueAlphaWhenRequested() {
        val w = 32
        val h = 32
        val rgba = ByteArray(w * h * 4)
        val expectedRgb = ByteArray(w * h * 3)
        for (i in 0 until w * h) {
            val r = ((i * 7) and 0xFF).toByte()
            val g = ((i * 13) and 0xFF).toByte()
            val b = ((i * 29) and 0xFF).toByte()
            rgba[i * 4] = r
            rgba[i * 4 + 1] = g
            rgba[i * 4 + 2] = b
            rgba[i * 4 + 3] = 0xFF.toByte()
            expectedRgb[i * 3] = r
            expectedRgb[i * 3 + 1] = g
            expectedRgb[i * 3 + 2] = b
        }
        val j2k = J2kEncoder.encodeRgba(rgba, w, h, stripOpaqueAlpha = true)
        val decoded = J2kDecoder.decode(j2k)
        assertEquals(3, decoded.components)
        assertArrayEquals(expectedRgb, decoded.data)
    }

    @Test
    fun supportsTinyAndMultiCodeBlockImagesAndReducedResolutionDecode() {
        // 1x1 edge case
        val onePx = byteArrayOf(12, 34, 56, 78)
        val decoded1x1 = J2kDecoder.decode(J2kEncoder.encodeRgba(onePx, 1, 1))
        assertEquals(1, decoded1x1.width)
        assertEquals(1, decoded1x1.height)
        assertArrayEquals(onePx, decoded1x1.data)

        // Non-power-of-two odd dimensions
        val wOdd = 37
        val hOdd = 23
        val oddPixels = ByteArray(wOdd * hOdd * 3)
        Random(7).nextBytes(oddPixels)
        val decodedOdd = J2kDecoder.decode(J2kEncoder.encodeCodestream(oddPixels, wOdd, hOdd, components = 3))
        assertEquals(wOdd, decodedOdd.width)
        assertEquals(hOdd, decodedOdd.height)
        assertArrayEquals(oddPixels, decodedOdd.data)

        // 256x256 (multiple 64x64 code-blocks) + discardLevels progressive decode
        val wLarge = 256
        val hLarge = 256
        val large = ByteArray(wLarge * hLarge * 3)
        for (y in 0 until hLarge) {
            for (x in 0 until wLarge) {
                val i = (y * wLarge + x) * 3
                large[i] = x.toByte()
                large[i + 1] = y.toByte()
                large[i + 2] = ((x xor y) and 0xFF).toByte()
            }
        }
        val encodedLarge = J2kEncoder.encodeCodestream(large, wLarge, hLarge, components = 3)
        val full = J2kDecoder.decode(encodedLarge, discardLevels = 0)
        assertArrayEquals(large, full.data)

        val half = J2kDecoder.decode(encodedLarge, discardLevels = 1)
        assertEquals(128, half.width)
        assertEquals(128, half.height)
        val quarter = J2kDecoder.decode(encodedLarge, discardLevels = 2)
        assertEquals(64, quarter.width)
        assertEquals(64, quarter.height)
    }
}
