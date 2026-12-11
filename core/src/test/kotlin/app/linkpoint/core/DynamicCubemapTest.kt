package app.linkpoint.core

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Dynamic sky IBL, step 3 — the reflections cubemap, regenerated from the resolved sky.
 *
 * Pins the face mapping (OpenGL cubemap convention), the R11F_G11F_B10F packing, the
 * mip chain, and the agreement with the sky function the SH is projected from.
 */
class DynamicCubemapTest {
    private fun noonSample() = RegionEnvironment.FALLBACK.sample(7200.0)

    /** A genuinely dark night sky (sun down, moon up, dim blues) — the pre-W-6
     * FALLBACK.sample(0.0) no longer supplies one, since the fallback is now the
     * static built-in default at any time. */
    private fun nightSky(): Sky {
        val d = Env.DEFAULT_SKY
        return Sky(
            doubleArrayOf(0.1, 0.1, 0.15),
            doubleArrayOf(0.02, 0.02, 0.05),
            doubleArrayOf(0.05, 0.06, 0.12),
            doubleArrayOf(0.02, 0.03, 0.08),
            d.hazeHorizon,
            d.hazeDensity,
            d.densityMultiplier,
            d.distanceMultiplier,
            d.maxY,
            d.glow,
            d.cloudShadow,
            d.gamma,
            doubleArrayOf(0.0, 0.7071, 0.0, 0.7071),
            doubleArrayOf(0.0, -0.7071, 0.0, 0.7071),
            d.moonBrightness,
            d.starBrightness,
            d.sunScale,
            d.moonScale,
            d.cloudColor,
            d.cloudPosDensity1,
            d.cloudPosDensity2,
            d.cloudScale,
            d.cloudScrollRate,
            d.cloudVariance,
            d.cloudId,
            d.bloomId,
            d.sunId,
            d.moonId,
            d.moistureLevel,
            d.dropletRadius,
            d.iceLevel,
            d.rainbowId,
            d.haloId,
        )
    }

    private fun midnightSample(): EnvSample {
        val sky = nightSky()
        return EnvSample(sky, Env.DEFAULT_WATER, Env.skyState(sky), false)
    }

    private fun assertDirEquals(
        expected: DoubleArray,
        actual: DoubleArray,
        eps: Double = 1e-9,
    ) {
        for (i in 0 until 3) assertEquals("dir[$i]", expected[i], actual[i], eps)
    }

    @Test fun faceCenterDirections() {
        // Size 1: the single texel of each face is exactly its axis.
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state, 1)
        assertDirEquals(doubleArrayOf(1.0, 0.0, 0.0), cube.texelDirection(DynamicCubemap.FACE_POS_X, 0, 0))
        assertDirEquals(doubleArrayOf(-1.0, 0.0, 0.0), cube.texelDirection(DynamicCubemap.FACE_NEG_X, 0, 0))
        assertDirEquals(doubleArrayOf(0.0, 1.0, 0.0), cube.texelDirection(DynamicCubemap.FACE_POS_Y, 0, 0))
        assertDirEquals(doubleArrayOf(0.0, -1.0, 0.0), cube.texelDirection(DynamicCubemap.FACE_NEG_Y, 0, 0))
        assertDirEquals(doubleArrayOf(0.0, 0.0, 1.0), cube.texelDirection(DynamicCubemap.FACE_POS_Z, 0, 0))
        assertDirEquals(doubleArrayOf(0.0, 0.0, -1.0), cube.texelDirection(DynamicCubemap.FACE_NEG_Z, 0, 0))
    }

    @Test fun cornerDirectionDocumentsMapping() {
        // +Z face, texel (0, 0) of a 2x2 face: u = v = 0.25, so sc = tc = -0.5 and the
        // direction is (-0.5, 0.5, 1) normalised. This is the mapping a device check
        // confirms or flips (see DynamicCubemap header); pin it as written.
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state, 2)
        val d = cube.texelDirection(DynamicCubemap.FACE_POS_Z, 0, 0)
        val len = sqrt(0.25 + 0.25 + 1.0)
        assertDirEquals(doubleArrayOf(-0.5 / len, 0.5 / len, 1.0 / len), d)
    }

    @Test fun packingRoundTrip() {
        // 6-bit mantissa quantizes to ~0.8%, 5-bit to ~1.6%: 2% relative covers both.
        for (v in floatArrayOf(0.25f, 0.5f, 1.0f, 2.0f, 10.0f, 100.0f)) {
            val r = DynamicCubemap.unpackChannel(DynamicCubemap.packChannel(v, 6), 6)
            assertEquals("R11 $v", v.toDouble(), r.toDouble(), v * 0.02)
            val b = DynamicCubemap.unpackChannel(DynamicCubemap.packChannel(v, 5), 5)
            assertEquals("B10 $v", v.toDouble(), b.toDouble(), v * 0.02)
        }
        assertEquals(0, DynamicCubemap.packChannel(0f, 6))
        assertEquals(0, DynamicCubemap.packChannel(-1f, 6))
        assertEquals(0, DynamicCubemap.packChannel(Float.NaN, 6))
        assertEquals(0, DynamicCubemap.packPixel(0f, 0f, 0f))
        // Powers of two are exact.
        assertEquals(1.0, DynamicCubemap.unpackChannel(DynamicCubemap.packChannel(1f, 6), 6).toDouble(), 1e-9)
        assertEquals(0.5, DynamicCubemap.unpackChannel(DynamicCubemap.packChannel(0.5f, 5), 5).toDouble(), 1e-9)
        // The largest finite field unpacks to the format maximum (~65024 for R11).
        val max = DynamicCubemap.unpackChannel(DynamicCubemap.maxField(6), 6)
        assertTrue("max R11 $max", max > 60000f && max < 66000f)
        assertEquals(DynamicCubemap.maxField(6), DynamicCubemap.packChannel(Float.POSITIVE_INFINITY, 6))
    }

    @Test fun sizesAndAccounting() {
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state)
        assertEquals(64, cube.size)
        assertEquals(7, cube.levels)
        assertEquals(64, cube.levelSize(0))
        assertEquals(32, cube.levelSize(1))
        assertEquals(1, cube.levelSize(6))
        assertEquals(64 * 64 * 4, cube.faceBytes(0))
        assertEquals(4, cube.faceBytes(6))
        // 6 faces x (16384 + 4096 + 1024 + 256 + 64 + 16 + 4).
        assertEquals(6 * 21844, cube.totalBytes())
        for (level in 0 until cube.levels) {
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                val buf = cube.faceBuffer(level, face)
                assertEquals(cube.faceBytes(level), buf.remaining())
                assertEquals(ByteOrder.nativeOrder(), buf.order())
            }
        }
        assertEquals(1, DynamicCubemap.generate(noonSample().sky, noonSample().state, 1).levels)
        assertEquals(2, DynamicCubemap.generate(noonSample().sky, noonSample().state, 2).levels)
    }

    @Test fun determinism() {
        val a = DynamicCubemap.generate(noonSample().sky, noonSample().state, 8)
        val b = DynamicCubemap.generate(noonSample().sky, noonSample().state, 8)
        for (level in 0 until a.levels) {
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                assertEquals(a.faceBuffer(level, face), b.faceBuffer(level, face))
            }
        }
    }

    @Test fun dayNightDifference() {
        val noon = DynamicCubemap.generate(noonSample().sky, noonSample().state, 8)
        val night = DynamicCubemap.generate(midnightSample().sky, midnightSample().state, 8)
        var differs = false
        var noonSum = 0.0
        var nightSum = 0.0
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            val nb = noon.faceBuffer(0, face)
            val gb = night.faceBuffer(0, face)
            if (nb != gb) differs = true
            for (i in 0 until 8 * 8) {
                val n = DynamicCubemap.unpackPixel(nb.getInt(i * 4))
                val g = DynamicCubemap.unpackPixel(gb.getInt(i * 4))
                noonSum += n[0] + n[1] + n[2]
                nightSum += g[0] + g[1] + g[2]
            }
        }
        assertTrue("noon and midnight cubemaps must differ", differs)
        assertTrue("night mean $nightSum must be below noon mean $noonSum", nightSum < noonSum)
    }

    @Test fun texelAgreesWithSkyFunction() {
        // The cubemap is the same sky function the SH is projected from: a texel's
        // unpacked value must equal the linearised sky radiance in that texel's own
        // direction, within packing tolerance (2% relative).
        val sample = noonSample()
        val cube = DynamicCubemap.generate(sample.sky, sample.state, 64)
        val disp = DoubleArray(3)
        val checks =
            listOf(
                Triple(DynamicCubemap.FACE_POS_Z, 32, 32),
                Triple(DynamicCubemap.FACE_POS_X, 32, 32),
                Triple(DynamicCubemap.FACE_NEG_Z, 32, 32),
                Triple(DynamicCubemap.FACE_NEG_Y, 10, 20),
                Triple(DynamicCubemap.FACE_POS_Y, 40, 5),
            )
        for ((face, x, y) in checks) {
            val dir = cube.texelDirection(face, x, y)
            DynamicSH.skyRadiance(sample.sky, sample.state, dir[0], dir[1], dir[2], disp)
            val expected = DoubleArray(3) { DynamicSH.srgbToLinear(disp[it]) }
            val actual = cube.unpackTexel(0, face, x, y)
            for (c in 0 until 3) {
                val tol = maxOf(expected[c] * 0.02, 0.004)
                assertEquals("face $face ($x,$y) ch $c", expected[c], actual[c].toDouble(), tol)
            }
        }
    }

    @Test fun mipChainAveragesParent() {
        // Level 1 is the 2x2 box average of level 0, in linear space: each level-1 texel
        // must match its parent block's mean within packing tolerance.
        val sample = noonSample()
        val cube = DynamicCubemap.generate(sample.sky, sample.state, 4)
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            for (y in 0 until 2) {
                for (x in 0 until 2) {
                    val expected = DoubleArray(3)
                    for (dy in 0 until 2) {
                        for (dx in 0 until 2) {
                            val t = cube.unpackTexel(0, face, 2 * x + dx, 2 * y + dy)
                            for (c in 0 until 3) expected[c] += t[c] / 4.0
                        }
                    }
                    val actual = cube.unpackTexel(1, face, x, y)
                    for (c in 0 until 3) {
                        val tol = maxOf(expected[c] * 0.03, 0.004)
                        assertEquals("face $face mip ($x,$y) ch $c", expected[c], actual[c].toDouble(), tol)
                    }
                }
            }
        }
    }

    @Test fun brightestTexelNearSun() {
        // A controlled near-overhead sun: the brightest texel must look at the sun.
        val sky = Env.DEFAULT_SKY
        val sun = doubleArrayOf(0.2, 0.1, 0.97)
        val state = Env.skyState(sky, sun, doubleArrayOf(-sun[0], -sun[1], -sun[2]))
        assertTrue("sun must be up for this pin", state.sunUp)
        val cube = DynamicCubemap.generate(sky, state, 16)
        var best = -1.0
        var bestDir = doubleArrayOf(0.0, 0.0, 0.0)
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val t = cube.unpackTexel(0, face, x, y)
                    val lum = 0.2126 * t[0] + 0.7152 * t[1] + 0.0722 * t[2]
                    if (lum > best) {
                        best = lum
                        bestDir = cube.texelDirection(face, x, y)
                    }
                }
            }
        }
        val sunLen = sqrt(sun.sumOf { it * it })
        val sunNorm = DoubleArray(3) { sun[it] / sunLen }
        val cosAng = bestDir.zip(sunNorm).sumOf { (a, b) -> a * b }
        val angleDeg = Math.toDegrees(acos(cosAng.coerceIn(-1.0, 1.0)))
        assertTrue("brightest texel $angleDeg deg from the sun", angleDeg < 15.0)
    }

    @Test fun rejectsBadSize() {
        val sample = noonSample()
        try {
            DynamicCubemap.generate(sample.sky, sample.state, 3)
            fail("size 3 must be rejected")
        } catch (e: IllegalArgumentException) {
            // Expected.
        }
        try {
            DynamicCubemap.generate(sample.sky, sample.state, 0)
            fail("size 0 must be rejected")
        } catch (e: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun packedBuffersAreLittleEndianWords() {
        // A known pixel: pure 1.0 red packs R field 15<<6 = 960 in the low 11 bits.
        val packed = DynamicCubemap.packPixel(1f, 0f, 0f)
        assertEquals(960, packed)
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state, 1)
        val buf = cube.faceBuffer(0, DynamicCubemap.FACE_POS_Z)
        assertEquals(4, buf.remaining())
        // The stored word round-trips through the unpacker to the same value.
        val word = buf.int
        val back = DynamicCubemap.unpackPixel(word)
        val direct = cube.unpackTexel(0, DynamicCubemap.FACE_POS_Z, 0, 0)
        assertArrayEquals(direct, back, 0f)
    }

    @Test fun levelBufferMatchesFacesAndOffsets() {
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state)
        assertEquals(64, cube.size)
        assertEquals(7, cube.levels)
        for (level in 0 until cube.levels) {
            val faceSize = cube.faceBytes(level)
            val offsets = cube.faceOffsets(level)
            assertEquals(DynamicCubemap.FACE_COUNT, offsets.size)
            val levelBuf = cube.levelBuffer(level)
            assertTrue(levelBuf.isDirect)
            assertEquals(DynamicCubemap.FACE_COUNT * faceSize, levelBuf.remaining())
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                assertEquals(face * faceSize, offsets[face])
                val expected = cube.faceBuffer(level, face)
                val actual = ByteArray(faceSize)
                val expectedBytes = ByteArray(faceSize)
                levelBuf.position(offsets[face])
                levelBuf.get(actual)
                expected.get(expectedBytes)
                assertArrayEquals("mismatch at level=$level face=$face", expectedBytes, actual)
            }
        }
    }
}
