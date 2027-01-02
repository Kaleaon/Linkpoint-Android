package app.linkpoint.core.appearance

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.J2kImage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor

/**
 * Accuracy and parity tests for [AvatarLayerCompositor]'s reusable premultiplied linear-light
 * buffer, opaque fast paths in `blendDirect`/`blendBoxFilter`/`blendBilinear`, and row-band
 * parallel compositing.
 */
class AvatarLayerCompositorOptimizationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    /** Double-precision linear-light Porter-Duff reference matching the pre-optimization contract. */
    private fun referenceCompositeToRgba(
        layer: BakedTextureLayer,
        inputs: List<AvatarLayerCompositor.LayerInput>,
        bakeSize: Int,
    ): ByteArray {
        val dst = ByteArray(bakeSize * bakeSize * 4)
        for (p in 0 until bakeSize * bakeSize) {
            val idx = p * 4
            dst[idx] = layer.baseRgba[0].toByte()
            dst[idx + 1] = layer.baseRgba[1].toByte()
            dst[idx + 2] = layer.baseRgba[2].toByte()
            dst[idx + 3] = layer.baseRgba[3].toByte()
        }

        fun toLinear(b: Int): Double = AvatarLayerCompositor.srgbToLinear(b / 255.0)
        fun toSrgbByte(lin: Double): Byte = (AvatarLayerCompositor.linearToSrgb(lin) * 255.0 + 0.5).toInt().coerceIn(0, 255).toByte()
        fun sampleAlpha(data: ByteArray, idx: Int, sc: Int, isMask: Boolean): Int = when (sc) {
            1 -> if (isMask) data[idx].toInt() and 0xFF else 255

            2 -> data[idx + 1].toInt() and 0xFF

            3 -> if (isMask) {
                val r = data[idx].toInt() and 0xFF
                val g = data[idx + 1].toInt() and 0xFF
                val b = data[idx + 2].toInt() and 0xFF
                ((77 * r + 150 * g + 29 * b + 128) ushr 8).coerceIn(0, 255)
            } else {
                255
            }

            else -> data[idx + 3].toInt() and 0xFF
        }
        fun compositeOver(dIdx: Int, srcPremulR: Double, srcPremulG: Double, srcPremulB: Double, srcA: Double) {
            if (srcA >= 1.0) {
                dst[dIdx] = toSrgbByte(srcPremulR)
                dst[dIdx + 1] = toSrgbByte(srcPremulG)
                dst[dIdx + 2] = toSrgbByte(srcPremulB)
                dst[dIdx + 3] = (-1).toByte()
                return
            }
            val da = dst[dIdx + 3].toInt() and 0xFF
            if (da == 0) {
                dst[dIdx] = toSrgbByte(srcPremulR / srcA)
                dst[dIdx + 1] = toSrgbByte(srcPremulG / srcA)
                dst[dIdx + 2] = toSrgbByte(srcPremulB / srcA)
                dst[dIdx + 3] = (srcA * 255.0 + 0.5).toInt().coerceIn(0, 255).toByte()
                return
            }
            val dstA = da / 255.0
            val dstW = dstA * (1.0 - srcA)
            val outA = srcA + dstW
            if (outA <= 0.0) return
            val dr = dst[dIdx].toInt() and 0xFF
            val dg = dst[dIdx + 1].toInt() and 0xFF
            val db = dst[dIdx + 2].toInt() and 0xFF
            dst[dIdx] = toSrgbByte((srcPremulR + toLinear(dr) * dstW) / outA)
            dst[dIdx + 1] = toSrgbByte((srcPremulG + toLinear(dg) * dstW) / outA)
            dst[dIdx + 2] = toSrgbByte((srcPremulB + toLinear(db) * dstW) / outA)
            dst[dIdx + 3] = (outA * 255.0 + 0.5).toInt().coerceIn(0, 255).toByte()
        }

        for (input in inputs) {
            val img = input.image
            val sw = img.width
            val sh = img.height
            val sc = img.components
            val sData = img.data
            val tr = if (input.tintR.isFinite()) input.tintR.coerceIn(0f, 1f) else 1f
            val tg = if (input.tintG.isFinite()) input.tintG.coerceIn(0f, 1f) else 1f
            val tb = if (input.tintB.isFinite()) input.tintB.coerceIn(0f, 1f) else 1f
            val applyTint = !input.isAlphaMask && (tr != 1f || tg != 1f || tb != 1f)
            val tintLinR = if (applyTint) AvatarLayerCompositor.srgbToLinear(tr.toDouble()) else 1.0
            val tintLinG = if (applyTint) AvatarLayerCompositor.srgbToLinear(tg.toDouble()) else 1.0
            val tintLinB = if (applyTint) AvatarLayerCompositor.srgbToLinear(tb.toDouble()) else 1.0

            when {
                sw == bakeSize && sh == bakeSize -> {
                    for (p in 0 until bakeSize * bakeSize) {
                        val sIdx = p * sc
                        val dIdx = p * 4
                        val sa = sampleAlpha(sData, sIdx, sc, input.isAlphaMask)
                        if (input.isAlphaMask) {
                            val da = dst[dIdx + 3].toInt() and 0xFF
                            dst[dIdx + 3] = ((da * sa + 127) / 255).coerceIn(0, 255).toByte()
                        } else if (sa > 0) {
                            val a = sa / 255.0
                            val sr = sData[sIdx].toInt() and 0xFF
                            val sg = if (sc <= 2) sr else sData[sIdx + 1].toInt() and 0xFF
                            val sb = if (sc <= 2) sr else sData[sIdx + 2].toInt() and 0xFF
                            compositeOver(
                                dIdx,
                                toLinear(sr) * tintLinR * a,
                                toLinear(sg) * tintLinG * a,
                                toLinear(sb) * tintLinB * a,
                                a,
                            )
                        }
                    }
                }

                sw >= bakeSize * 2 || sh >= bakeSize * 2 -> {
                    for (y in 0 until bakeSize) {
                        val y0 = (y * sh) / bakeSize
                        val y1 = maxOf(y0 + 1, ((y + 1) * sh) / bakeSize).coerceAtMost(sh)
                        for (x in 0 until bakeSize) {
                            val x0 = (x * sw) / bakeSize
                            val x1 = maxOf(x0 + 1, ((x + 1) * sw) / bakeSize).coerceAtMost(sw)
                            val count = (x1 - x0) * (y1 - y0)
                            val dIdx = (y * bakeSize + x) * 4
                            if (input.isAlphaMask) {
                                var sumA = 0
                                for (sy in y0 until y1) {
                                    for (sx in x0 until x1) {
                                        sumA += sampleAlpha(sData, (sy * sw + sx) * sc, sc, true)
                                    }
                                }
                                val avgA = (sumA.toDouble() / count + 0.5).toInt().coerceIn(0, 255)
                                val da = dst[dIdx + 3].toInt() and 0xFF
                                dst[dIdx + 3] = ((da * avgA + 127) / 255).coerceIn(0, 255).toByte()
                            } else {
                                var sumR = 0.0
                                var sumG = 0.0
                                var sumB = 0.0
                                var sumA = 0.0
                                for (sy in y0 until y1) {
                                    for (sx in x0 until x1) {
                                        val sIdx = (sy * sw + sx) * sc
                                        val sa = sampleAlpha(sData, sIdx, sc, false)
                                        if (sa > 0) {
                                            val a = sa / 255.0
                                            sumA += a
                                            val sr = sData[sIdx].toInt() and 0xFF
                                            val sg = if (sc <= 2) sr else sData[sIdx + 1].toInt() and 0xFF
                                            val sb = if (sc <= 2) sr else sData[sIdx + 2].toInt() and 0xFF
                                            sumR += toLinear(sr) * a
                                            sumG += toLinear(sg) * a
                                            sumB += toLinear(sb) * a
                                        }
                                    }
                                }
                                val srcA = (sumA / count).coerceIn(0.0, 1.0)
                                if (srcA > 0.0) {
                                    compositeOver(
                                        dIdx,
                                        (sumR / count) * tintLinR,
                                        (sumG / count) * tintLinG,
                                        (sumB / count) * tintLinB,
                                        srcA,
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    val scaleX = sw.toDouble() / bakeSize.toDouble()
                    val scaleY = sh.toDouble() / bakeSize.toDouble()
                    for (y in 0 until bakeSize) {
                        val fy = ((y + 0.5) * scaleY - 0.5).coerceIn(0.0, (sh - 1).toDouble())
                        val y0 = floor(fy).toInt()
                        val y1 = (y0 + 1).coerceAtMost(sh - 1)
                        val wy = fy - y0
                        for (x in 0 until bakeSize) {
                            val fx = ((x + 0.5) * scaleX - 0.5).coerceIn(0.0, (sw - 1).toDouble())
                            val x0 = floor(fx).toInt()
                            val x1 = (x0 + 1).coerceAtMost(sw - 1)
                            val wx = fx - x0
                            val w00 = (1.0 - wx) * (1.0 - wy)
                            val w10 = wx * (1.0 - wy)
                            val w01 = (1.0 - wx) * wy
                            val w11 = wx * wy
                            val i00 = (y0 * sw + x0) * sc
                            val i10 = (y0 * sw + x1) * sc
                            val i01 = (y1 * sw + x0) * sc
                            val i11 = (y1 * sw + x1) * sc
                            val dIdx = (y * bakeSize + x) * 4
                            if (input.isAlphaMask) {
                                val sa = (
                                    sampleAlpha(sData, i00, sc, true) * w00 +
                                        sampleAlpha(sData, i10, sc, true) * w10 +
                                        sampleAlpha(sData, i01, sc, true) * w01 +
                                        sampleAlpha(sData, i11, sc, true) * w11 +
                                        0.5
                                    ).toInt().coerceIn(0, 255)
                                val da = dst[dIdx + 3].toInt() and 0xFF
                                dst[dIdx + 3] = ((da * sa + 127) / 255).coerceIn(0, 255).toByte()
                            } else {
                                val pw00 = (sampleAlpha(sData, i00, sc, false) / 255.0) * w00
                                val pw10 = (sampleAlpha(sData, i10, sc, false) / 255.0) * w10
                                val pw01 = (sampleAlpha(sData, i01, sc, false) / 255.0) * w01
                                val pw11 = (sampleAlpha(sData, i11, sc, false) / 255.0) * w11
                                val srcA = (pw00 + pw10 + pw01 + pw11).coerceIn(0.0, 1.0)
                                if (srcA > 0.0) {
                                    fun sampleChannel(off: Int): Double {
                                        val cOff = if (sc <= 2) 0 else off
                                        return toLinear(sData[i00 + cOff].toInt() and 0xFF) * pw00 +
                                            toLinear(sData[i10 + cOff].toInt() and 0xFF) * pw10 +
                                            toLinear(sData[i01 + cOff].toInt() and 0xFF) * pw01 +
                                            toLinear(sData[i11 + cOff].toInt() and 0xFF) * pw11
                                    }
                                    compositeOver(
                                        dIdx,
                                        sampleChannel(0) * tintLinR,
                                        sampleChannel(1) * tintLinG,
                                        sampleChannel(2) * tintLinB,
                                        srcA,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return dst
    }

    private fun assertRgbaWithinOneLsb(label: String, expected: ByteArray, actual: ByteArray) {
        assertEquals("$label buffer length mismatch", expected.size, actual.size)
        var maxDiff = 0
        var worstPixel = -1
        for (p in 0 until expected.size / 4) {
            val base = p * 4
            val expA = expected[base + 3].toInt() and 0xFF
            val actA = actual[base + 3].toInt() and 0xFF
            val diffA = abs(expA - actA)
            if (diffA > maxDiff) {
                maxDiff = diffA
                worstPixel = p
            }
            // When alpha is 0, RGB is fully transparent and undefined across premultiplied vs straight.
            if (expA == 0 && actA == 0) continue
            for (c in 0 until 3) {
                val d = abs((expected[base + c].toInt() and 0xFF) - (actual[base + c].toInt() and 0xFF))
                if (d > maxDiff) {
                    maxDiff = d
                    worstPixel = p
                }
            }
        }
        assertTrue(
            "$label exceeded 1 LSB tolerance: maxDiff=$maxDiff at pixel $worstPixel",
            maxDiff <= 1,
        )
    }

    private fun makePattern(width: Int, height: Int, components: Int, alphaFn: (Int, Int) -> Int): J2kImage {
        val data = ByteArray(width * height * components)
        var idx = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x * 255) / (width - 1).coerceAtLeast(1)).coerceIn(0, 255)
                val g = ((y * 255) / (height - 1).coerceAtLeast(1)).coerceIn(0, 255)
                val b = (((x + y) * 127) / (width + height - 2).coerceAtLeast(1)).coerceIn(0, 255)
                val a = alphaFn(x, y).coerceIn(0, 255)
                when (components) {
                    1 -> data[idx++] = r.toByte()

                    2 -> {
                        data[idx++] = r.toByte()
                        data[idx++] = a.toByte()
                    }

                    3 -> {
                        data[idx++] = r.toByte()
                        data[idx++] = g.toByte()
                        data[idx++] = b.toByte()
                    }

                    4 -> {
                        data[idx++] = r.toByte()
                        data[idx++] = g.toByte()
                        data[idx++] = b.toByte()
                        data[idx++] = a.toByte()
                    }
                }
            }
        }
        return J2kImage(width, height, components, data)
    }

    @Test
    fun opaqueFastPathsMatchReferenceWithinOneLsbAcrossDirectBoxAndBilinear() {
        val bakeSize = 32
        val modes = listOf(
            "direct" to bakeSize,
            "boxFilter" to bakeSize * 2,
            "bilinearUpscale" to 20,
            "bilinearDownscale" to 48,
        )
        for (layer in listOf(BakedTextureLayer.UPPER, BakedTextureLayer.SKIRT)) {
            for ((modeName, srcSize) in modes) {
                for (components in listOf(1, 2, 3, 4)) {
                    val img = makePattern(srcSize, srcSize, components) { _, _ -> 255 }
                    for (tinted in listOf(false, true)) {
                        val inputs = listOf(
                            AvatarLayerCompositor.LayerInput(
                                image = img,
                                tintR = if (tinted) 0.8f else 1f,
                                tintG = if (tinted) 0.6f else 1f,
                                tintB = if (tinted) 0.9f else 1f,
                            ),
                        )
                        val expected = referenceCompositeToRgba(layer, inputs, bakeSize)
                        val actual = AvatarLayerCompositor.compositeToRgba(layer, inputs, bakeSize)
                        assertRgbaWithinOneLsb(
                            "opaque-$layer-$modeName-c$components-tinted=$tinted",
                            expected,
                            actual,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun multiLayerLinearBufferWithMixedAlphaTintAndMasksMatchesReferenceWithinOneLsb() {
        val bakeSize = 32
        val skinDirect = makePattern(bakeSize, bakeSize, 3) { _, _ -> 255 }
        val tattooBilinear = makePattern(24, 24, 4) { x, y ->
            when ((x + y) % 3) {
                0 -> 0
                1 -> 128
                else -> 255
            }
        }
        val shirtBox = makePattern(bakeSize * 2, bakeSize * 2, 4) { x, y ->
            if (x < bakeSize) {
                255
            } else if (y < bakeSize) {
                170
            } else {
                0
            }
        }
        val grayscaleLayer = makePattern(bakeSize, bakeSize, 2) { x, _ -> if (x % 2 == 0) 96 else 255 }
        val alphaMask1 = makePattern(bakeSize, bakeSize, 1) { x, _ ->
            if (x < 4) {
                0
            } else if (x < 16) {
                140
            } else {
                255
            }
        }
        val alphaMask3Box = makePattern(bakeSize * 2, bakeSize * 2, 3) { _, y -> if (y < 8) 0 else 255 }
        val alphaMask4Bilinear = makePattern(20, 20, 4) { x, y -> if (x == y) 128 else 255 }

        val inputs = listOf(
            AvatarLayerCompositor.LayerInput(skinDirect),
            AvatarLayerCompositor.LayerInput(tattooBilinear, tintR = 0.7f, tintG = 0.5f, tintB = 0.9f),
            AvatarLayerCompositor.LayerInput(shirtBox, tintR = 0.9f, tintG = 0.85f, tintB = 0.4f),
            AvatarLayerCompositor.LayerInput(grayscaleLayer, tintR = 0.6f, tintG = 0.8f, tintB = 1.0f),
            AvatarLayerCompositor.LayerInput(alphaMask1, isAlphaMask = true),
            AvatarLayerCompositor.LayerInput(alphaMask3Box, isAlphaMask = true),
            AvatarLayerCompositor.LayerInput(alphaMask4Bilinear, isAlphaMask = true),
        )

        for (layer in listOf(BakedTextureLayer.UPPER, BakedTextureLayer.AUX1)) {
            val expected = referenceCompositeToRgba(layer, inputs, bakeSize)
            val actual = AvatarLayerCompositor.compositeToRgba(layer, inputs, bakeSize)
            assertRgbaWithinOneLsb("multilayer-$layer", expected, actual)
        }
    }

    @Test
    fun all256OpaqueSrgbValuesRoundTripExactlyThroughLinearCanvas() {
        val pixels = ByteArray(16 * 16 * 4)
        for (i in 0 until 256) {
            val base = i * 4
            pixels[base] = i.toByte()
            pixels[base + 1] = (255 - i).toByte()
            pixels[base + 2] = ((i * 3) and 0xFF).toByte()
            pixels[base + 3] = (-1).toByte()
        }
        val out = AvatarLayerCompositor.compositeToRgba(
            layer = BakedTextureLayer.HEAD,
            inputs = listOf(AvatarLayerCompositor.LayerInput(J2kImage(16, 16, 4, pixels))),
            bakeSize = 16,
        )
        assertArrayEquals("All 256 opaque sRGB values must round-trip identically", pixels, out)
    }

    @Test
    fun rowBandParallelCompositingAt1024PxIsBitIdenticalToSingleThreaded() = runTest {
        val bakeSize = AvatarLayerCompositor.MAX_BAKE_SIZE
        val inputs = listOf(
            AvatarLayerCompositor.LayerInput(makePattern(bakeSize, bakeSize, 3) { _, _ -> 255 }),
            AvatarLayerCompositor.LayerInput(
                makePattern(512, 512, 4) { x, y ->
                    when ((x + y) and 3) {
                        0 -> 0
                        1 -> 128
                        2 -> 200
                        else -> 255
                    }
                },
                tintR = 0.85f,
                tintG = 0.7f,
                tintB = 0.95f,
            ),
            AvatarLayerCompositor.LayerInput(
                makePattern(256, 256, 1) { x, y -> if ((x + y) < 32) 0 else 220 },
                isAlphaMask = true,
            ),
        )

        val singleThreaded = AvatarLayerCompositor.compositeToRgba(
            layer = BakedTextureLayer.UPPER,
            inputs = inputs,
            bakeSize = bakeSize,
        )

        for (workerCount in listOf(2, 3, 4)) {
            val compositor = AvatarLayerCompositor.startStreaming(BakedTextureLayer.UPPER, bakeSize)
            val prepared = inputs.mapNotNull {
                compositor.prepareBlend(it.image, it.isAlphaMask, it.tintR, it.tintG, it.tintB)
            }
            compositor.recordBlended(inputs.size)
            val outRgba = compositor.ensureRgbaBuffer()
            coroutineScope {
                for (band in 0 until workerCount) {
                    val startRow = (band * bakeSize) / workerCount
                    val endRow = ((band + 1) * bakeSize) / workerCount
                    val _ = launch {
                        for (p in prepared) {
                            compositor.blendPreparedRows(p, startRow, endRow)
                        }
                        compositor.materializeRgbaRows(outRgba, startRow, endRow)
                    }
                }
            }
            compositor.markRgbaMaterialized()
            assertEquals(inputs.size, compositor.blendedCount)
            assertArrayEquals(
                "Row-band parallel compositing with $workerCount workers must be bit-identical to single-threaded",
                singleThreaded,
                compositor.toRgba(),
            )
        }
    }
}
