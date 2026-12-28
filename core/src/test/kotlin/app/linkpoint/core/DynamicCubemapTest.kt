package app.linkpoint.core

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import org.junit.Assert.*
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
            doubleArrayOf(0.1, 0.1, 0.15), doubleArrayOf(0.02, 0.02, 0.05),
            doubleArrayOf(0.05, 0.06, 0.12), doubleArrayOf(0.02, 0.03, 0.08),
            d.hazeHorizon, d.hazeDensity, d.densityMultiplier, d.distanceMultiplier, d.maxY,
            d.glow, d.cloudShadow, d.gamma,
            doubleArrayOf(0.0, 0.7071, 0.0, 0.7071), doubleArrayOf(0.0, -0.7071, 0.0, 0.7071),
            d.moonBrightness, d.starBrightness, d.sunScale, d.moonScale, d.cloudColor,
            d.cloudPosDensity1, d.cloudPosDensity2, d.cloudScale, d.cloudScrollRate, d.cloudVariance, d.cloudId, d.bloomId,
            d.sunId, d.moonId,
            d.moistureLevel, d.dropletRadius, d.iceLevel, d.rainbowId, d.haloId,
        )
    }
    private fun midnightSample(): EnvSample {
        val sky = nightSky()
        return EnvSample(sky, Env.DEFAULT_WATER, Env.skyState(sky), false)
    }

    private fun assertDirEquals(expected: DoubleArray, actual: DoubleArray, eps: Double = 1e-9) {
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
        assertEquals(6 * 64 * 64 * 4, cube.levelBytes(0))
        assertEquals(4, cube.faceBytes(6))
        assertEquals(6 * 4, cube.levelBytes(6))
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
        // The cubemap evaluates the same linear HDR EEP atmosphere function as DynamicSH.skyRadiance
        // (and Env.atmosphereColor on the upper hemisphere z >= 0), within R11F_G11F_B10F packing
        // + LUT tolerance (3% relative).
        val sample = noonSample()
        val cube = DynamicCubemap.generate(sample.sky, sample.state, 64)
        val expected = DoubleArray(3)
        val checks = listOf(
            Triple(DynamicCubemap.FACE_POS_Z, 32, 32),
            Triple(DynamicCubemap.FACE_POS_X, 32, 32),
            Triple(DynamicCubemap.FACE_NEG_Z, 32, 32),
            Triple(DynamicCubemap.FACE_NEG_Y, 10, 20),
            Triple(DynamicCubemap.FACE_POS_Y, 40, 5),
        )
        for ((face, x, y) in checks) {
            val dir = cube.texelDirection(face, x, y)
            DynamicSH.skyRadiance(sample.sky, sample.state, dir[0], dir[1], dir[2], expected)
            val actual = cube.unpackTexel(0, face, x, y)
            for (c in 0 until 3) {
                val tol = maxOf(expected[c] * 0.03, 0.006)
                assertEquals("face $face ($x,$y) ch $c", expected[c], actual[c].toDouble(), tol)
            }
            if (dir[2] >= 0.0) {
                val atmo = Env.atmosphereColor(sample.sky, sample.state, dir)
                for (c in 0 until 3) {
                    val tol = maxOf(atmo[c] * 0.03, 0.006)
                    assertEquals("atmosphereColor parity face $face ($x,$y) ch $c", atmo[c], actual[c].toDouble(), tol)
                }
            }
        }
    }

    @Test fun ggxPrefilteredMipsMonotonicallyBlurAndConserveEnergy() {
        // Controlled sky with a bright near-overhead sun: GGX importance-sampled roughness
        // prefiltering across mip levels 1..6 must produce monotonically smoother radiance
        // (decreasing peak luminance and spatial variance) while conserving mean energy.
        val sky = Env.DEFAULT_SKY
        val sun = doubleArrayOf(0.2, 0.1, 0.97)
        val state = Env.skyState(sky, sun, doubleArrayOf(-sun[0], -sun[1], -sun[2]))
        val cube = DynamicCubemap.generate(sky, state, DynamicCubemap.BASE_SIZE)
        assertEquals(7, cube.levels)

        val levelMeans = DoubleArray(cube.levels)
        val levelPeaks = DoubleArray(cube.levels)
        val levelVars = DoubleArray(cube.levels)

        for (level in 0 until cube.levels) {
            val s = cube.levelSize(level)
            val count = DynamicCubemap.FACE_COUNT * s * s
            var sumLum = 0.0
            var peakLum = 0.0
            val lums = DoubleArray(count)
            var idx = 0
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                for (y in 0 until s) {
                    for (x in 0 until s) {
                        val t = cube.unpackTexel(level, face, x, y)
                        val lum = 0.2126 * t[0] + 0.7152 * t[1] + 0.0722 * t[2]
                        lums[idx++] = lum
                        sumLum += lum
                        if (lum > peakLum) peakLum = lum
                    }
                }
            }
            val mean = sumLum / count
            var varSum = 0.0
            for (l in lums) {
                val d = l - mean
                varSum += d * d
            }
            levelMeans[level] = mean
            levelPeaks[level] = peakLum
            levelVars[level] = varSum / count
        }

        // Peak luminance and spatial variance must decrease monotonically as roughness grows.
        for (level in 1 until cube.levels) {
            assertTrue(
                "Peak luminance must not increase at mip $level: prev=${levelPeaks[level - 1]}, cur=${levelPeaks[level]}",
                levelPeaks[level] <= levelPeaks[level - 1] * 1.02,
            )
            assertTrue(
                "Spatial variance must not increase at mip $level: prev=${levelVars[level - 1]}, cur=${levelVars[level]}",
                levelVars[level] <= levelVars[level - 1] * 1.02 + 1e-6,
            )
        }
        assertTrue(
            "Highest roughness mip 6 must be substantially smoother than mip 0: var0=${levelVars[0]}, var6=${levelVars[6]}",
            levelVars[6] < levelVars[0] * 0.5,
        )
        assertTrue(
            "Highest roughness mip 6 must blur down the sun peak: peak0=${levelPeaks[0]}, peak6=${levelPeaks[6]}",
            levelPeaks[6] < levelPeaks[0] * 0.7,
        )

        // Energy conservation: mean luminance across all 6 faces stays close to level 0.
        val baseMean = levelMeans[0]
        assertTrue("baseMean must be positive, got $baseMean", baseMean > 0.0)
        for (level in 1 until cube.levels) {
            val ratio = levelMeans[level] / baseMean
            assertTrue(
                "Mean energy at mip $level diverged from level 0: ratio=$ratio (mean=${levelMeans[level]}, base=$baseMean)",
                ratio in 0.75..1.25,
            )
        }
    }

    @Test fun packFaceIntoMatchesFaceBuffer() {
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state, 16)
        val scratch = java.nio.ByteBuffer.allocateDirect(cube.faceBytes(0)).order(ByteOrder.nativeOrder())
        for (level in 0 until cube.levels) {
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                val expected = cube.faceBuffer(level, face)
                val packed = cube.packFaceInto(level, face, scratch)
                assertSame("packFaceInto must reuse caller buffer", scratch, packed)
                assertEquals(expected.remaining(), packed.remaining())
                assertEquals(expected, packed)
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

    @Test fun packLevelIntoMatchesLevelBuffer() {
        val cube = DynamicCubemap.generate(noonSample().sky, noonSample().state, 16)
        val scratch = java.nio.ByteBuffer.allocateDirect(cube.levelBytes(0)).order(ByteOrder.nativeOrder())
        for (level in 0 until cube.levels) {
            val expected = cube.levelBuffer(level)
            val packed = cube.packLevelInto(level, scratch)
            assertSame("packLevelInto must reuse caller buffer", scratch, packed)
            assertEquals(cube.levelBytes(level), packed.remaining())
            assertEquals(ByteOrder.nativeOrder(), packed.order())
            assertEquals(expected, packed)
        }
    }

    @Test fun scratchReuseMatchesFreshGenerate() {
        val scratch = DynamicCubemap.Scratch(DynamicCubemap.BASE_SIZE)
        val noon = noonSample()
        val night = midnightSample()

        val first = DynamicCubemap.generate(noon.sky, noon.state, scratch)
        val freshNoon = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        for (level in 0 until freshNoon.levels) {
            assertEquals("noon mismatch at level=$level", freshNoon.levelBuffer(level), first.levelBuffer(level))
        }

        val second = DynamicCubemap.generate(night.sky, night.state, scratch)
        assertSame("Scratch.generate must reuse its Cubemap view", first, second)
        val freshNight = DynamicCubemap.generate(night.sky, night.state, DynamicCubemap.BASE_SIZE)
        for (level in 0 until freshNight.levels) {
            assertEquals("night mismatch at level=$level", freshNight.levelBuffer(level), second.levelBuffer(level))
        }
    }

    @Test fun generateLevel0MatchesFullLevel0AndPacksSingle96KibSlab() {
        val noon = noonSample()
        val night = midnightSample()
        val scratch = DynamicCubemap.Scratch(DynamicCubemap.BASE_SIZE)

        val level0Noon = DynamicCubemap.generateLevel0(noon.sky, noon.state, scratch)
        assertEquals(DynamicCubemap.BASE_SIZE, level0Noon.size)
        assertEquals(1, level0Noon.levels)
        assertEquals(96 * 1024, level0Noon.levelBytes(0))
        assertEquals(96 * 1024, level0Noon.totalBytes())

        val fullNoon = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        assertEquals(fullNoon.levelBuffer(0), level0Noon.levelBuffer(0))

        val level0Night = DynamicCubemap.generateLevel0(night.sky, night.state, scratch)
        assertSame("Scratch.generateLevel0 must reuse its 1-level Cubemap view", level0Noon, level0Night)
        val freshLevel0Night = DynamicCubemap.generateLevel0(night.sky, night.state, DynamicCubemap.BASE_SIZE)
        assertEquals(freshLevel0Night.levelBuffer(0), level0Night.levelBuffer(0))
    }

    private fun skyWith(
        sunlightColor: DoubleArray? = null,
        ambient: DoubleArray? = null,
        blueHorizon: DoubleArray? = null,
        blueDensity: DoubleArray? = null,
        hazeHorizon: Double? = null,
        hazeDensity: Double? = null,
        densityMultiplier: Double? = null,
        maxY: Double? = null,
        glow: DoubleArray? = null,
        cloudShadow: Double? = null,
        sunRotation: DoubleArray? = null,
    ): Sky {
        val d = Env.DEFAULT_SKY
        return Sky(
            sunlightColor ?: d.sunlightColor, ambient ?: d.ambient, blueHorizon ?: d.blueHorizon, blueDensity ?: d.blueDensity,
            hazeHorizon ?: d.hazeHorizon, hazeDensity ?: d.hazeDensity, densityMultiplier ?: d.densityMultiplier, d.distanceMultiplier, maxY ?: d.maxY,
            glow ?: d.glow, cloudShadow ?: d.cloudShadow, d.gamma,
            sunRotation ?: d.sunRotation, d.moonRotation,
            d.moonBrightness, d.starBrightness, d.sunScale, d.moonScale, d.cloudColor,
            d.cloudPosDensity1, d.cloudPosDensity2, d.cloudScale, d.cloudScrollRate, d.cloudVariance, d.cloudId, d.bloomId,
            d.sunId, d.moonId,
            d.moistureLevel, d.dropletRadius, d.iceLevel, d.rainbowId, d.haloId,
        )
    }

    @Test fun hdrSunGlowPeaksExceedOneAndSurviveR11G11B10PackingAndGgxMips() {
        // Bright sunset preset with strong directional sun glow producing HDR radiance > 1.0 (up to 5.0).
        val sunset = skyWith(
            sunlightColor = doubleArrayOf(2.2, 1.3, 0.6),
            ambient = doubleArrayOf(0.25, 0.20, 0.28),
            blueHorizon = doubleArrayOf(0.85, 0.45, 0.30),
            blueDensity = doubleArrayOf(0.20, 0.30, 0.65),
            hazeHorizon = 0.85,
            hazeDensity = 1.6,
            densityMultiplier = 0.00022,
            maxY = 1800.0,
            glow = doubleArrayOf(6.0, 0.001, -0.75),
            cloudShadow = 0.15,
            sunRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(90.0), Math.toRadians(22.0)),
        )
        val state = Env.skyState(sunset)
        val cube = DynamicCubemap.generate(sunset, state, DynamicCubemap.BASE_SIZE)

        var maxLevel0R = 0f
        var maxLevel1R = 0f
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            val buf0 = cube.faceBuffer(0, face)
            for (i in 0 until DynamicCubemap.BASE_SIZE * DynamicCubemap.BASE_SIZE) {
                val rgb = DynamicCubemap.unpackPixel(buf0.getInt(i * 4))
                for (c in 0..2) {
                    assertTrue("Level-0 channel must be finite and in [0, 5.1], got ${rgb[c]}", rgb[c].isFinite() && rgb[c] >= 0f && rgb[c] <= 5.1f)
                }
                if (rgb[0] > maxLevel0R) maxLevel0R = rgb[0]
            }
            val s1 = cube.levelSize(1)
            val buf1 = cube.faceBuffer(1, face)
            for (i in 0 until s1 * s1) {
                val rgb = DynamicCubemap.unpackPixel(buf1.getInt(i * 4))
                if (rgb[0] > maxLevel1R) maxLevel1R = rgb[0]
            }
        }
        assertTrue("Expected HDR peak > 1.5 in level-0 R11F_G11F_B10F cubemap, got $maxLevel0R", maxLevel0R > 1.5f)
        assertTrue("Expected HDR peak <= 5.05 in level-0 cubemap, got $maxLevel0R", maxLevel0R <= 5.05f)
        assertTrue("Expected GGX mip 1 to retain HDR energy > 1.0, got $maxLevel1R", maxLevel1R > 1.0f)
    }

    @Test fun cubemapRespondsToAllEepScatteringParameters() {
        val base = Env.DEFAULT_SKY
        val baseCube = DynamicCubemap.generateLevel0(base, Env.skyState(base), DynamicCubemap.BASE_SIZE)
        val baseBuf = baseCube.levelBuffer(0)

        val variants = listOf(
            "hazeDensity" to skyWith(hazeDensity = 2.4),
            "hazeHorizon" to skyWith(hazeHorizon = 0.85),
            "densityMultiplier" to skyWith(densityMultiplier = 0.00045),
            "maxY" to skyWith(maxY = 4500.0),
            "glow" to skyWith(glow = doubleArrayOf(12.0, 0.001, -0.85)),
            "ambient" to skyWith(ambient = doubleArrayOf(0.75, 0.55, 0.35)),
            "cloudShadow" to skyWith(cloudShadow = 0.90),
        )
        for ((name, variant) in variants) {
            val cube = DynamicCubemap.generateLevel0(variant, Env.skyState(variant), DynamicCubemap.BASE_SIZE)
            assertNotEquals("Expected $name to change DynamicCubemap level-0 output", baseBuf, cube.levelBuffer(0))
        }
    }

    @Test fun upperHemisphereMatchesAtmosphereColorForWaterReflections() {
        // water.mat reflects along reflectDir with reflectDir.z = abs(reflectDir.z) >= 0.
        // Verify level-0 cubemap matches Env.atmosphereColor in hue, haze, and HDR brightness.
        val sunset = skyWith(
            sunlightColor = doubleArrayOf(1.6, 0.9, 0.45),
            blueHorizon = doubleArrayOf(0.75, 0.42, 0.32),
            blueDensity = doubleArrayOf(0.18, 0.28, 0.60),
            hazeHorizon = 0.55,
            hazeDensity = 1.25,
            glow = doubleArrayOf(6.0, 0.001, -0.55),
            sunRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(220.0), Math.toRadians(18.0)),
        )
        val state = Env.skyState(sunset)
        val cube = DynamicCubemap.generateLevel0(sunset, state, DynamicCubemap.BASE_SIZE)
        var upperChecks = 0
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            for (y in intArrayOf(8, 24, 40, 56)) {
                for (x in intArrayOf(8, 24, 40, 56)) {
                    val dir = cube.texelDirection(face, x, y)
                    if (dir[2] < 0.02) continue
                    upperChecks++
                    val expected = Env.atmosphereColor(sunset, state, dir)
                    val actual = cube.unpackTexel(0, face, x, y)
                    for (c in 0..2) {
                        val tol = maxOf(expected[c] * 0.04, 0.008)
                        assertEquals("water reflection parity face=$face ($x,$y) ch=$c", expected[c], actual[c].toDouble(), tol)
                    }
                }
            }
        }
        assertTrue("Expected upper-hemisphere water reflection samples", upperChecks >= 24)
    }

    @Test fun edgeCasePresetsProduceFiniteNonNegativeCubemap() {
        val edgeCases = listOf(
            "maxY=0" to skyWith(maxY = 0.0),
            "densityMultiplier=0" to skyWith(densityMultiplier = 0.0),
            "glowZeroNegExp" to skyWith(glow = doubleArrayOf(0.0, 0.0, -1.0)),
            "nonFiniteFields" to skyWith(
                sunlightColor = doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY, -2.0),
                ambient = doubleArrayOf(Double.NaN, 0.2, Double.NEGATIVE_INFINITY),
                hazeDensity = Double.NaN,
                hazeHorizon = Double.POSITIVE_INFINITY,
                maxY = Double.NaN,
                densityMultiplier = Double.NaN,
                glow = doubleArrayOf(Double.NaN, 0.0, Double.NEGATIVE_INFINITY),
                cloudShadow = Double.NaN,
            ),
        )
        for ((label, sky) in edgeCases) {
            val cube = DynamicCubemap.generate(sky, Env.skyState(sky), 8)
            for (level in 0 until cube.levels) {
                val s = cube.levelSize(level)
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    for (y in 0 until s) {
                        for (x in 0 until s) {
                            val rgb = cube.unpackTexel(level, face, x, y)
                            for (c in 0..2) {
                                assertTrue(
                                    "$label level=$level face=$face ($x,$y) ch=$c must be finite non-negative, got ${rgb[c]}",
                                    rgb[c].isFinite() && rgb[c] >= 0f && rgb[c] <= 5.1f,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun scratch32AndLevel0OnlyReduceFloatArrayMemory() {
        val full64 = DynamicCubemap.Scratch(DynamicCubemap.BASE_SIZE)
        val level064 = DynamicCubemap.Scratch(DynamicCubemap.BASE_SIZE, level0Only = true)
        val full32 = DynamicCubemap.Scratch(32)
        val level032 = DynamicCubemap.Scratch(32, level0Only = true)

        assertEquals(491_472, full64.allocatedFloatBytes)
        assertEquals(294_912, level064.allocatedFloatBytes)
        assertEquals(122_832, full32.allocatedFloatBytes)
        assertEquals(73_728, level032.allocatedFloatBytes)
        assertTrue("level0Only Scratch(64) must allocate fewer bytes than full Scratch(64)", level064.allocatedFloatBytes < full64.allocatedFloatBytes)
        assertTrue("Scratch(32) must allocate ~4x fewer bytes than full Scratch(64)", full32.allocatedFloatBytes * 4 <= full64.allocatedFloatBytes)
        assertTrue("level0Only Scratch(32) must allocate fewer bytes than full Scratch(32)", level032.allocatedFloatBytes < full32.allocatedFloatBytes)

        val noon = noonSample()
        val cube32 = DynamicCubemap.generate(noon.sky, noon.state, full32)
        assertEquals(32, cube32.size)
        assertEquals(6, cube32.levels)
        val fresh32 = DynamicCubemap.generate(noon.sky, noon.state, 32)
        for (level in 0 until fresh32.levels) {
            assertEquals("32x32 mismatch at level=$level", fresh32.levelBuffer(level), cube32.levelBuffer(level))
        }

        val l0Cube = DynamicCubemap.generateLevel0(noon.sky, noon.state, level064)
        assertEquals(DynamicCubemap.BASE_SIZE, l0Cube.size)
        assertEquals(1, l0Cube.levels)
        val fullNoon = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        assertEquals(fullNoon.levelBuffer(0), l0Cube.levelBuffer(0))

        try {
            val _ = DynamicCubemap.generate(noon.sky, noon.state, level064)
            fail("DynamicCubemap.generate must reject level0Only Scratch")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun trimMemoryAndTierDowngradeClearStaticTablesAndRebuildIdentically() {
        val noon = noonSample()
        val before64 = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        val before32 = DynamicCubemap.generate(noon.sky, noon.state, 32)
        assertTrue("64x64 generate must populate baseLevel0Table", DynamicCubemap.hasBaseLevel0Table)
        assertTrue("64x64 generate must populate baseTangentBasis", DynamicCubemap.hasBaseTangentBasis)
        assertTrue(DynamicCubemap.cachedGgxTableSizes.contains(64))
        assertTrue(DynamicCubemap.cachedGgxTableSizes.contains(32))

        // Non-aggressive trim keeps active tables warm.
        DynamicCubemap.trimMemory(aggressive = false)
        assertTrue(DynamicCubemap.hasBaseLevel0Table)
        assertTrue(DynamicCubemap.hasBaseTangentBasis)
        assertTrue(DynamicCubemap.cachedGgxTableSizes.contains(64))

        // Tier downgrade to maxSize=32 drops size-64 tables while keeping size-32 GGX table.
        DynamicCubemap.trimForMaxCubemapSize(32)
        assertFalse("Downgrade to 32 must drop baseLevel0Table", DynamicCubemap.hasBaseLevel0Table)
        assertFalse("Downgrade to 32 must drop baseTangentBasis", DynamicCubemap.hasBaseTangentBasis)
        assertFalse("Downgrade to 32 must drop 64x64 GGX table", DynamicCubemap.cachedGgxTableSizes.contains(64))
        assertTrue("Downgrade to 32 must retain 32x32 GGX table", DynamicCubemap.cachedGgxTableSizes.contains(32))

        // Rebuild 64x64 and verify aggressive trim clears all tables while preserving sRGB LUT accuracy.
        val rebuilt64 = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        assertTrue(DynamicCubemap.hasBaseLevel0Table)
        assertTrue(DynamicCubemap.hasBaseTangentBasis)
        assertTrue(DynamicCubemap.cachedGgxTableSizes.contains(64))
        for (level in 0 until before64.levels) {
            assertEquals("64x64 mismatch after rebuild at level=$level", before64.levelBuffer(level), rebuilt64.levelBuffer(level))
        }

        DynamicCubemap.trimMemory(aggressive = true)
        assertFalse("Aggressive trim must clear baseLevel0Table", DynamicCubemap.hasBaseLevel0Table)
        assertFalse("Aggressive trim must clear baseTangentBasis", DynamicCubemap.hasBaseTangentBasis)
        assertTrue("Aggressive trim must clear ggxTablesBySize", DynamicCubemap.cachedGgxTableSizes.isEmpty())

        // Rebuilding after aggressive trim produces bit-identical output for both 64x64 and 32x32.
        val afterAggressive64 = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.BASE_SIZE)
        val afterAggressive32 = DynamicCubemap.generate(noon.sky, noon.state, 32)
        for (level in 0 until before64.levels) {
            assertEquals("64x64 mismatch after aggressive trim at level=$level", before64.levelBuffer(level), afterAggressive64.levelBuffer(level))
        }
        for (level in 0 until before32.levels) {
            assertEquals("32x32 mismatch after aggressive trim at level=$level", before32.levelBuffer(level), afterAggressive32.levelBuffer(level))
        }
    }

    @Test fun supersededWorkerRequestsCannotRestoreTrimmedLookupTables() {
        val noon = noonSample()
        try {
            DynamicCubemap.trimMemory(aggressive = true)
            val stale64Request = DynamicCubemap.captureLookupGeneration()
            val expected32 = DynamicCubemap.generate(noon.sky, noon.state, 32)
            DynamicCubemap.trimForMaxCubemapSize(32)

            // Reproduce work already dequeued just before the render thread invalidates it.
            val stale64 = DynamicCubemap.generate(noon.sky, noon.state, DynamicCubemap.Scratch(64), stale64Request)
            assertFalse(DynamicCubemap.hasBaseLevel0Table)
            assertFalse(DynamicCubemap.hasBaseTangentBasis)
            assertEquals(setOf(32), DynamicCubemap.cachedGgxTableSizes)

            val staleLevel0 = DynamicCubemap.captureLookupGeneration()
            DynamicCubemap.trimMemory(aggressive = true)
            val oldLevel0 =
                DynamicCubemap.generateLevel0(
                    noon.sky,
                    noon.state,
                    DynamicCubemap.Scratch(64, level0Only = true),
                    staleLevel0,
                )
            assertFalse(DynamicCubemap.hasBaseLevel0Table)
            assertFalse(DynamicCubemap.hasBaseTangentBasis)
            assertTrue(DynamicCubemap.cachedGgxTableSizes.isEmpty())
            assertEquals(stale64.levelBuffer(0), oldLevel0.levelBuffer(0))

            // Legitimate fresh requests can repopulate the active generation after a trim.
            val fresh32 = DynamicCubemap.generate(noon.sky, noon.state, 32)
            assertEquals(setOf(32), DynamicCubemap.cachedGgxTableSizes)
            for (level in 0 until expected32.levels) {
                assertEquals(expected32.levelBuffer(level), fresh32.levelBuffer(level))
            }
            val fresh64 = DynamicCubemap.generate(noon.sky, noon.state, 64)
            for (level in 0 until stale64.levels) {
                assertEquals(stale64.levelBuffer(level), fresh64.levelBuffer(level))
            }
            assertTrue(DynamicCubemap.hasBaseLevel0Table)
            assertTrue(DynamicCubemap.hasBaseTangentBasis)
        } finally {
            DynamicCubemap.trimMemory(aggressive = true)
        }
    }
}
