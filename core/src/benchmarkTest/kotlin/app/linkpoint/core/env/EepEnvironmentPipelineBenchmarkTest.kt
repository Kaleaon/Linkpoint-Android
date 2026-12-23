package app.linkpoint.core.env

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM benchmark for the EEP environment, IBL, and water simulation pipeline:
 * [Env.blendSky], [Env.skyState], [DynamicSH.computeSH], [DynamicCubemap.generateLevel0],
 * [WaterRippleSimulation.stepOnce], and [WaterRippleSimulation.packSlopeRgba8].
 */
class EepEnvironmentPipelineBenchmarkTest {

    private fun buildSunsetSky(): Sky = Sky(
        sunlightColor = doubleArrayOf(0.96, 0.54, 0.28),
        ambient = doubleArrayOf(0.22, 0.19, 0.26),
        blueHorizon = doubleArrayOf(0.74, 0.42, 0.34),
        blueDensity = doubleArrayOf(0.18, 0.26, 0.58),
        hazeHorizon = 0.42,
        hazeDensity = 1.15,
        densityMultiplier = 0.00018,
        distanceMultiplier = 1.1,
        maxY = 1800.0,
        glow = doubleArrayOf(7.5, 0.002, -0.35),
        cloudShadow = 0.38,
        gamma = 1.1,
        sunRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(245.0), Math.toRadians(12.0)),
        moonRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(65.0), Math.toRadians(28.0)),
        moonBrightness = 0.65,
        starBrightness = 80.0,
        sunScale = 1.35,
        moonScale = 1.1,
        cloudColor = doubleArrayOf(0.88, 0.56, 0.44),
        cloudPosDensity1 = doubleArrayOf(0.45, 0.62, 0.85, 0.0),
        cloudPosDensity2 = doubleArrayOf(0.75, 0.38, 0.65, 0.0),
        cloudScale = 0.52,
        cloudScrollRate = doubleArrayOf(0.32, 0.08),
        cloudVariance = 0.15,
        cloudId = Env.DEFAULT_CLOUD_NOISE,
        bloomId = Env.DEFAULT_BLOOM,
        sunId = Env.DEFAULT_SUN_BLANK,
        moonId = Env.DEFAULT_MOON,
        moistureLevel = 0.18,
        dropletRadius = 640.0,
        iceLevel = 0.12,
        rainbowId = Env.DEFAULT_RAINBOW,
        haloId = Env.DEFAULT_HALO,
        reflectionProbeAmbiance = 1.0,
        skyVersion = 2,
        ambientSkySaturation = 0.65,
        sunBrightness = 95000.0,
        hdrTonemapper = 1,
        hdrTonemapperAmount = 0.85,
        hdrMin = -2.0,
        hdrMax = 4.0,
        hdrOffset = 0.15,
    )

    private fun buildNightSky(): Sky = Sky(
        sunlightColor = doubleArrayOf(0.08, 0.10, 0.18),
        ambient = doubleArrayOf(0.11, 0.13, 0.20),
        blueHorizon = doubleArrayOf(0.06, 0.09, 0.19),
        blueDensity = doubleArrayOf(0.04, 0.08, 0.22),
        hazeHorizon = 0.28,
        hazeDensity = 0.65,
        densityMultiplier = 0.00012,
        distanceMultiplier = 0.9,
        maxY = 1605.0,
        glow = doubleArrayOf(3.0, 0.001, -0.5),
        cloudShadow = 0.22,
        gamma = 1.0,
        sunRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(180.0), Math.toRadians(-35.0)),
        moonRotation = Env.convertAzimuthAltitudeToQuat(Math.toRadians(35.0), Math.toRadians(58.0)),
        moonBrightness = 0.85,
        starBrightness = 320.0,
        sunScale = 1.0,
        moonScale = 1.25,
        cloudColor = doubleArrayOf(0.16, 0.18, 0.26),
        cloudPosDensity1 = doubleArrayOf(0.25, 0.42, 0.55, 0.0),
        cloudPosDensity2 = doubleArrayOf(0.65, 0.28, 0.45, 0.0),
        cloudScale = 0.48,
        cloudScrollRate = doubleArrayOf(0.15, -0.04),
        cloudVariance = 0.08,
        cloudId = Env.DEFAULT_CLOUD_NOISE,
        bloomId = Env.DEFAULT_BLOOM,
        sunId = null,
        moonId = Env.DEFAULT_MOON,
        moistureLevel = 0.0,
        dropletRadius = 800.0,
        iceLevel = 0.25,
        rainbowId = Env.DEFAULT_RAINBOW,
        haloId = Env.DEFAULT_HALO,
        reflectionProbeAmbiance = 1.0,
        skyVersion = 2,
        ambientSkySaturation = 0.4,
        sunBrightness = 12000.0,
        hdrTonemapper = 2,
        hdrTonemapperAmount = 1.0,
        hdrMin = -3.0,
        hdrMax = 3.0,
        hdrOffset = 0.0,
    )

    @Test
    fun benchmarkDayCycleSkyBlendShAndCubemap() {
        val daySky = Env.DEFAULT_SKY
        val sunsetSky = buildSunsetSky()
        val nightSky = buildNightSky()

        val frameCount = 100
        val shFrames = 10
        val cubemapFrames = 4

        val preblendedSkies = Array(shFrames) { i ->
            val phase = i.toDouble() / (shFrames - 1).toDouble()
            if (phase < 0.5) {
                Env.blendSky(daySky, sunsetSky, phase * 2.0)
            } else {
                Env.blendSky(sunsetSky, nightSky, (phase - 0.5) * 2.0)
            }
        }
        val preblendedStates = Array(shFrames) { i -> Env.skyState(preblendedSkies[i]) }
        val cubemapScratch = DynamicCubemap.Scratch(size = DynamicCubemap.BASE_SIZE, level0Only = true)

        // Sanity checks before timing.
        val sanitySh = DynamicSH.computeSH(preblendedSkies[0], preblendedStates[0])
        assertEquals(27, sanitySh.size)
        assertTrue(sanitySh.all { it.isFinite() })
        val sanityCube = DynamicCubemap.generateLevel0(preblendedSkies[0], preblendedStates[0], cubemapScratch)
        assertEquals(1, sanityCube.levels)
        assertEquals(DynamicCubemap.BASE_SIZE, sanityCube.size)

        // Warmup JIT
        repeat(12) {
            for (i in 0 until frameCount) {
                val t = i.toDouble() / frameCount.toDouble()
                val blended = if (t < 0.5) Env.blendSky(daySky, sunsetSky, t * 2.0) else Env.blendSky(sunsetSky, nightSky, (t - 0.5) * 2.0)
                val state = Env.skyState(blended)
                assertTrue(state.lightDiffuse[0].isFinite())
            }
            for (i in 0 until shFrames) {
                val sh = DynamicSH.computeSH(preblendedSkies[i], preblendedStates[i])
                assertEquals(27, sh.size)
            }
            for (i in 0 until cubemapFrames) {
                val cube = DynamicCubemap.generateLevel0(preblendedSkies[i], preblendedStates[i], cubemapScratch)
                assertEquals(1, cube.levels)
            }
        }

        val sampleCount = 40
        val blendSamplesNs = LongArray(sampleCount)
        val shSamplesNs = LongArray(sampleCount)
        val cubemapSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var blendChecksum = 0.0
        var shChecksum = 0.0
        var cubemapChecksum = 0.0

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            for (i in 0 until frameCount) {
                val t = i.toDouble() / frameCount.toDouble()
                val blended = if (t < 0.5) {
                    Env.blendSky(daySky, sunsetSky, t * 2.0)
                } else {
                    Env.blendSky(sunsetSky, nightSky, (t - 0.5) * 2.0)
                }
                val state = Env.skyState(blended)
                val sample = state.lightDiffuse[0] + state.sunDirection[2] + state.sunMoonGlowFactor
                blackhole.consume(sample)
                blendChecksum += sample
            }
            blendSamplesNs[s] = System.nanoTime() - t0
        }

        for (s in 0 until sampleCount) {
            val t1 = System.nanoTime()
            for (i in 0 until shFrames) {
                val sh = DynamicSH.computeSH(preblendedSkies[i], preblendedStates[i])
                val sample = sh[0] + sh[12] + sh[26]
                blackhole.consume(sample)
                shChecksum += sample
            }
            shSamplesNs[s] = System.nanoTime() - t1
        }

        for (s in 0 until sampleCount) {
            val t2 = System.nanoTime()
            for (i in 0 until cubemapFrames) {
                val cube = DynamicCubemap.generateLevel0(preblendedSkies[i], preblendedStates[i], cubemapScratch)
                val sample = (cube.packedTexel(0, 0, 0, 0).toLong() and 0xFFFFL) +
                    (cube.packedTexel(0, 5, 0, 0).toLong() and 0xFFFFL)
                blackhole.consume(sample)
                cubemapChecksum += sample
            }
            cubemapSamplesNs[s] = System.nanoTime() - t2
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite sky blend checksum", blendChecksum.isFinite())
        assertTrue("Expected finite SH checksum", shChecksum.isFinite())
        assertTrue("Expected finite cubemap checksum", cubemapChecksum.isFinite())
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "env_blend_sky_and_state_100_frames",
            samplesNanos = blendSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "dynamic_sh_compute_10_frames",
            samplesNanos = shSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "dynamic_cubemap_level0_64px",
            samplesNanos = cubemapSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkWaterRippleStepAndPackSlope() {
        val gridSize = 64
        val sim = WaterRippleSimulation(gridSize = gridSize, worldSizeMeters = 32f)
        val rgbaOut = ByteArray(gridSize * gridSize * 4)
        val stepsPerSample = 30
        val dt = 1f / 30f

        fun seedRipples(stepSeed: Int) {
            sim.updateAnchor(128f, 128f)
            val offset = (stepSeed % 5) * 0.75f
            sim.injectImpulse(worldX = 126f + offset, worldY = 127f, radiusMeters = 1.6f, strength = -0.85f)
            sim.injectImpulse(worldX = 131f - offset, worldY = 130f, radiusMeters = 1.2f, strength = 0.65f)
        }

        seedRipples(0)
        sim.stepOnce(dt)
        sim.packSlopeRgba8(rgbaOut)
        assertTrue("Water ripple simulation must be active after impulse", sim.isActive)
        assertEquals(0xFF, rgbaOut[3].toInt() and 0xFF)

        // Warmup JIT
        repeat(15) { round ->
            seedRipples(round)
            repeat(stepsPerSample) { step ->
                sim.stepOnce(dt)
                if (step % 3 == 0) {
                    sim.packSlopeRgba8(rgbaOut)
                }
            }
        }

        val sampleCount = 40
        val waterSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0L

        for (s in 0 until sampleCount) {
            seedRipples(s)
            val t0 = System.nanoTime()
            for (step in 0 until stepsPerSample) {
                sim.stepOnce(dt)
                if (step % 3 == 0) {
                    sim.packSlopeRgba8(rgbaOut)
                    val sample = rgbaOut[(step * 17) and 0xFF].toInt() and 0xFF
                    blackhole.consume(sample)
                    checksum += sample
                }
            }
            waterSamplesNs[s] = System.nanoTime() - t0
            assertTrue("Simulation should stay active during 30-step sample", sim.isActive)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive water checksum", checksum > 0L)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "water_ripple_step_and_pack_64x64_30_steps",
            samplesNanos = waterSamplesNs,
            unit = "ms",
        )
    }

    private companion object {
        const val SUITE = "EepEnvironmentPipelineBenchmarkTest"
    }
}
