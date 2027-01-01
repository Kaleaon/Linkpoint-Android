package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for local reflection probe SH and nearby local-light
 * exposure metering ([localLightsExposureLuminance], [localExposureLuminanceProxy], and
 * [AdaptiveExposure.update]) in `InteriorLight.kt`.
 */
class InteriorLightExposureBenchmarkTest {
    @Test
    fun benchmarkLocalExposureLuminanceAndAdaptiveExposure() {
        val ambient = floatArrayOf(0.12f, 0.14f, 0.18f)
        val lightColor = floatArrayOf(0.55f, 0.52f, 0.48f)
        val probeSh = FloatArray(27) { idx ->
            when (idx) {
                0 -> 0.18f
                1 -> 0.15f
                2 -> 0.11f
                else -> 0.01f * ((idx % 5) - 2)
            }
        }
        val lights = List(8) { idx ->
            val angle = idx * (Math.PI.toFloat() / 4f)
            val dist = 2.5f + (idx % 4) * 2.0f
            FilamentLightSpec(
                localId = 500L + idx.toLong(),
                isSpot = (idx and 1) == 0,
                position = Vec3(128f + cos(angle) * dist, 128f + sin(angle) * dist, 25f + (idx % 3) * 0.6f),
                direction = if ((idx and 1) == 0) Vec3(0f, 0f, -1f) else null,
                colorR = 1.0f,
                colorG = 0.85f - (idx % 3) * 0.1f,
                colorB = 0.65f + (idx % 2) * 0.2f,
                colorA = 0.8f + (idx % 3) * 0.25f,
                intensityCandela = 1_200f,
                falloff = 15f,
                lightFalloff = 0.5f,
                radius = 10f,
                spotInner = if ((idx and 1) == 0) 0.35f else 0f,
                spotOuter = if ((idx and 1) == 0) 0.65f else 0f,
                projectionTexture = null,
            )
        }
        val adaptiveExposure = AdaptiveExposure()

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runExposureBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val theta = (i and 63) * 0.09817477f
                val fwdX = cos(theta)
                val fwdY = sin(theta)
                val localLightLum = localLightsExposureLuminance(
                    lights = lights,
                    camX = 128f + (i and 3) * 0.25f,
                    camY = 128f - (i and 3) * 0.25f,
                    camZ = 25.5f,
                    fwdX = fwdX,
                    fwdY = fwdY,
                    fwdZ = -0.1f,
                )
                val ambiance = (i and 7) * 0.125f
                val proxy = localExposureLuminanceProxy(
                    ambient = ambient,
                    lightColor = lightColor,
                    probeSh = if ((i and 3) != 3) probeSh else null,
                    localProbeAmbiance = ambiance,
                    localLightLuminance = localLightLum,
                )
                val ev = adaptiveExposure.update(
                    luminanceProxy = proxy,
                    dtSeconds = 1f / 60f,
                    minEv = -2.5f,
                    maxEv = 2.5f,
                    evOffset = 0.15f,
                )
                acc += proxy.toBits().toLong() + ev.toBits().toLong()
            }
            return acc
        }

        val sanityAcc = runExposureBatch(iterations = 16)
        assertTrue("Expected non-zero exposure accumulator", sanityAcc != 0L)

        // Warmup JIT
        repeat(15) {
            blackhole.consume(runExposureBatch(iterations = 500))
        }

        val samples = 35
        val exposureSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc = runExposureBatch(iterations = 2_000)
            exposureSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "InteriorLightExposureBenchmarkTest",
            metric = "local_exposure_luminance_and_adaptive_ev_2000_frames",
            samplesNanos = exposureSamplesNs,
        )
    }
}
