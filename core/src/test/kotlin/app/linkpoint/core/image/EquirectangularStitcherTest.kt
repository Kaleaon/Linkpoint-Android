package app.linkpoint.core.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class EquirectangularStitcherTest {

    private fun buildSyntheticFaces(faceSize: Int): List<ByteArray> = List(6) { faceIdx ->
        val buf = ByteArray(faceSize * faceSize * 4)
        var dst = 0
        for (y in 0 until faceSize) {
            for (x in 0 until faceSize) {
                buf[dst++] = ((faceIdx * 40 + x * 3) and 0xFF).toByte()
                buf[dst++] = ((faceIdx * 31 + y * 5) and 0xFF).toByte()
                buf[dst++] = ((x * 7 + y * 11 + faceIdx * 17) and 0xFF).toByte()
                buf[dst++] = 0xFF.toByte()
            }
        }
        buf
    }

    private fun referenceRowArgb(
        faces: List<ByteArray>,
        faceSize: Int,
        outWidth: Int,
        outHeight: Int,
        y: Int,
        expectedRow: IntArray,
    ) {
        val twoPi = (2.0 * PI).toFloat()
        val piF = PI.toFloat()
        val vNorm = (y + 0.5f) / outHeight
        val phi = (0.5f - vNorm) * piF
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)

        for (x in 0 until outWidth) {
            val uNorm = (x + 0.5f) / outWidth
            val theta = (uNorm - 0.5f) * twoPi
            val dx = cosPhi * cos(theta)
            val dy = -cosPhi * sin(theta)
            val dz = sinPhi

            val ax = abs(dx)
            val ay = abs(dy)
            val az = abs(dz)

            val faceIdx: Int
            val sc: Float
            val tc: Float
            val ma: Float
            if (ax >= ay && ax >= az) {
                ma = ax
                if (dx > 0f) {
                    faceIdx = EquirectangularStitcher.FACE_POS_X
                    sc = -dy
                    tc = -dz
                } else {
                    faceIdx = EquirectangularStitcher.FACE_NEG_X
                    sc = dy
                    tc = -dz
                }
            } else if (ay >= ax && ay >= az) {
                ma = ay
                if (dy > 0f) {
                    faceIdx = EquirectangularStitcher.FACE_POS_Y
                    sc = dx
                    tc = -dz
                } else {
                    faceIdx = EquirectangularStitcher.FACE_NEG_Y
                    sc = -dx
                    tc = -dz
                }
            } else {
                ma = az
                if (dz > 0f) {
                    faceIdx = EquirectangularStitcher.FACE_POS_Z
                    sc = -dy
                    tc = dx
                } else {
                    faceIdx = EquirectangularStitcher.FACE_NEG_Z
                    sc = -dy
                    tc = -dx
                }
            }

            val fu = ((sc / ma + 1f) * 0.5f).coerceIn(0f, 1f)
            val fv = ((tc / ma + 1f) * 0.5f).coerceIn(0f, 1f)
            expectedRow[x] = referenceSampleBilinearArgb(faces[faceIdx], faceSize, fu, fv)
        }
    }

    private fun referenceSampleBilinearArgb(
        face: ByteArray,
        size: Int,
        u: Float,
        v: Float,
    ): Int {
        val fx = u * (size - 1)
        val fy = v * (size - 1)
        val x0 = fx.toInt().coerceIn(0, size - 1)
        val y0 = fy.toInt().coerceIn(0, size - 1)
        val x1 = (x0 + 1).coerceAtMost(size - 1)
        val y1 = (y0 + 1).coerceAtMost(size - 1)
        val wx = fx - x0
        val wy = fy - y0

        val i00 = (y0 * size + x0) * 4
        val i10 = (y0 * size + x1) * 4
        val i01 = (y1 * size + x0) * 4
        val i11 = (y1 * size + x1) * 4

        val w00 = (1f - wx) * (1f - wy)
        val w10 = wx * (1f - wy)
        val w01 = (1f - wx) * wy
        val w11 = wx * wy

        fun blend(channelOffset: Int): Int {
            val v00 = face[i00 + channelOffset].toInt() and 0xFF
            val v10 = face[i10 + channelOffset].toInt() and 0xFF
            val v01 = face[i01 + channelOffset].toInt() and 0xFF
            val v11 = face[i11 + channelOffset].toInt() and 0xFF
            return (v00 * w00 + v10 * w10 + v01 * w01 + v11 * w11 + 0.5f).toInt().coerceIn(0, 255)
        }

        val r = blend(0)
        val g = blend(1)
        val b = blend(2)
        val a = blend(3)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test
    fun stitchRowsArgbMatchesPerPixelReferenceAcrossDimensions() {
        val faceSize = 16
        val faces = buildSyntheticFaces(faceSize)
        val dimensions = listOf(
            1 to 1,
            17 to 9,
            1024 to 512,
            2048 to 1024,
        )

        for ((outWidth, outHeight) in dimensions) {
            val expectedRow = IntArray(outWidth)
            var deliveredRows = 0
            EquirectangularStitcher.stitchRowsArgb(faces, faceSize, outWidth, outHeight) { y, rowArgb ->
                assertEquals(deliveredRows, y)
                referenceRowArgb(faces, faceSize, outWidth, outHeight, y, expectedRow)
                assertArrayEquals("Pixel mismatch at row $y for ${outWidth}x$outHeight", expectedRow, rowArgb)
                deliveredRows++
            }
            assertEquals(outHeight, deliveredRows)
        }
    }

    @Test
    fun stitchRowsArgbMatchesReferenceStitchAndReusesSingleRowBuffer() {
        val faceSize = 32
        val outWidth = 128
        val outHeight = 64
        val faces = buildSyntheticFaces(faceSize)

        val referenceRgba = EquirectangularStitcher.stitch(faces, faceSize, outWidth, outHeight)
        val expectedArgb = IntArray(outWidth * outHeight)
        var p = 0
        for (i in expectedArgb.indices) {
            val r = referenceRgba[p++].toInt() and 0xFF
            val g = referenceRgba[p++].toInt() and 0xFF
            val b = referenceRgba[p++].toInt() and 0xFF
            val a = referenceRgba[p++].toInt() and 0xFF
            expectedArgb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val streamedArgb = IntArray(outWidth * outHeight)
        var firstBufferRef: IntArray? = null
        var rowCount = 0
        EquirectangularStitcher.stitchRowsArgb(faces, faceSize, outWidth, outHeight) { y, rowArgb ->
            if (firstBufferRef == null) {
                firstBufferRef = rowArgb
            } else {
                assertSame("stitchRowsArgb must reuse one row buffer across all scanlines", firstBufferRef, rowArgb)
            }
            assertEquals(outWidth, rowArgb.size)
            assertEquals(rowCount, y)
            rowArgb.copyInto(streamedArgb, destinationOffset = y * outWidth)
            rowCount++
        }

        assertEquals(outHeight, rowCount)
        assertArrayEquals(expectedArgb, streamedArgb)
    }

    @Test
    fun buildGpanoXmpReflectsConstrained1024x512Dimensions() {
        val xmp = EquirectangularStitcher.buildGpanoXmp(width = 1024, height = 512)
        assertTrue(xmp.contains("<GPano:FullPanoWidthPixels>1024</GPano:FullPanoWidthPixels>"))
        assertTrue(xmp.contains("<GPano:FullPanoHeightPixels>512</GPano:FullPanoHeightPixels>"))
        assertTrue(xmp.contains("<GPano:CroppedAreaImageWidthPixels>1024</GPano:CroppedAreaImageWidthPixels>"))
        assertTrue(xmp.contains("<GPano:CroppedAreaImageHeightPixels>512</GPano:CroppedAreaImageHeightPixels>"))
    }

    @Test
    fun buildGpanoXmpFormatsPoseHeadingDegreesWithAsciiDotUnderNonEnglishLocales() {
        val locales = listOf(
            Locale.GERMANY,
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ar-EG"),
        )
        val previous = Locale.getDefault()
        try {
            for (locale in locales) {
                Locale.setDefault(locale)
                val xmp = EquirectangularStitcher.buildGpanoXmp(width = 1024, height = 512, headingDegrees = 90.5f)
                assertTrue(
                    "Expected ASCII dot decimal for locale ${locale.toLanguageTag()}, got:\n$xmp",
                    xmp.contains("<GPano:PoseHeadingDegrees>90.5</GPano:PoseHeadingDegrees>"),
                )
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
