package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The one scene light (design §6, all-effects audit E-1; pinned official viewer
 * `cf58687`, `indra/llinventory/llsettingssky.cpp:1352-1384` `getLightDirection` /
 * `getLightDiffuse` + `pipeline.cpp` `setupHWLights`): there is NO second directional
 * light — the sun when it is up, the moon when only it is up, straight down and
 * black when neither body is up. The pre-E-1 trunk used the below-horizon moon
 * direction and a 0.001× moon diffuse in the neither-up case.
 */
class SceneLightTest {
    private val up = doubleArrayOf(0.3, 0.2, 0.9)
    private val down = doubleArrayOf(0.3, 0.2, -0.9)

    private fun near(what: String, expected: DoubleArray, actual: DoubleArray, eps: Double = 1e-9) {
        assertEquals("$what length", expected.size, actual.size)
        for (i in expected.indices) assertTrue("$what[$i]: expected ${expected[i]} got ${actual[i]}", abs(expected[i] - actual[i]) <= eps)
    }

    private fun norm(v: DoubleArray): DoubleArray {
        val n = kotlin.math.sqrt(v.sumOf { it * it })
        return DoubleArray(3) { v[it] / n }
    }

    @Test fun sunUpTakesSunDirectionAndDiffuse() {
        val st = Env.skyState(Env.DEFAULT_SKY, up, down)
        assertTrue(st.sunUp)
        assertFalse(st.moonUp)
        near("lightDirection", norm(up), st.lightDirection)
        near("lightDiffuse", st.sunDiffuse, st.lightDiffuse)
        assertTrue("daylight should be bright", st.lightDiffuse.sum() > 1.0)
    }

    @Test fun moonOnlyTakesMoonDirectionAndDiffuse() {
        val st = Env.skyState(Env.DEFAULT_SKY, down, up)
        assertFalse(st.sunUp)
        assertTrue(st.moonUp)
        near("lightDirection", norm(up), st.lightDirection)
        near("lightDiffuse", st.moonDiffuse, st.lightDiffuse)
        // Moon diffuse is the attenuated sunlight × moon brightness (0.5 default).
        near("moonDiffuse", DoubleArray(3) { st.sunDiffuse[it] * 0.5 }, st.moonDiffuse, 1e-9)
        assertTrue("moonlight should be dimmer than sunlight", st.lightDiffuse.sum() < st.sunDiffuse.sum())
    }

    @Test fun neitherUpIsStraightDownAndBlack() {
        val st = Env.skyState(Env.DEFAULT_SKY, down, down)
        assertFalse(st.sunUp)
        assertFalse(st.moonUp)
        near("lightDirection", doubleArrayOf(0.0, 0.0, -1.0), st.lightDirection)
        near("lightDiffuse", doubleArrayOf(0.0, 0.0, 0.0), st.lightDiffuse)
        assertEquals(0.0, st.sunMoonGlowFactor, 0.0)
    }

    @Test fun sunWinsWhenBothAreUp() {
        val st = Env.skyState(Env.DEFAULT_SKY, up, up)
        assertTrue(st.sunUp && st.moonUp)
        near("lightDirection", norm(up), st.lightDirection)
        near("lightDiffuse", st.sunDiffuse, st.lightDiffuse)
    }

    @Test fun defaultSkyLightIsTheSun() {
        val st = Env.skyState(Env.DEFAULT_SKY)
        assertTrue(st.sunUp)
        near("lightDiffuse", st.sunDiffuse, st.lightDiffuse)
    }

    @Test fun horizonSweepProducesContinuousLightingAndZeroIntensityAtSwap() {
        val sky = Env.DEFAULT_SKY
        val steps = (10 downTo -10).map { it * 0.01 }
        var prevSample: EnvSample? = null
        var prevIntensityFactor = 1.0

        for (z in steps) {
            val horiz = sqrt(1.0 - z * z)
            val sunDir = doubleArrayOf(horiz, 0.0, z)
            val moonDir = doubleArrayOf(-horiz, 0.0, -z)
            val st = Env.skyState(sky, sunDir, moonDir)
            val sample = EnvSample(sky, Env.DEFAULT_WATER, st, estimated = false)

            if (st.sunUp) {
                assertEquals("sunMoonGlowFactor must stay 1.0 while sun is up for shader/SH parity", 1.0, st.sunMoonGlowFactor, 1e-9)
            } else {
                assertTrue("sunMoonGlowFactor must drop below 1.0 below horizon", st.sunMoonGlowFactor < 1.0)
            }

            if (abs(z) < 1e-9) {
                assertEquals("twilightFactor at horizon", 0.5, st.twilightFactor, 1e-9)
                assertEquals("horizonLightIntensityFactor must hit 0 at direction swap", 0.0, st.horizonLightIntensityFactor, 1e-9)
            } else if (z >= Env.HORIZON_TWILIGHT_BAND) {
                assertEquals("full day twilightFactor", 1.0, st.twilightFactor, 1e-9)
                assertEquals("full day intensity factor", 1.0, st.horizonLightIntensityFactor, 1e-9)
            } else if (z <= -Env.HORIZON_TWILIGHT_BAND) {
                assertEquals("full night twilightFactor", 0.0, st.twilightFactor, 1e-9)
                assertEquals("full night intensity factor", 1.0, st.horizonLightIntensityFactor, 1e-9)
            }

            prevSample?.let { prev ->
                for (c in 0..2) {
                    val lightDelta = abs(sample.lightColor[c] - prev.lightColor[c])
                    val ambientDelta = abs(sample.ambientColor[c] - prev.ambientColor[c])
                    val diffuseDelta = abs(st.lightDiffuse[c] - prev.state.lightDiffuse[c])
                    assertTrue("lightColor[$c] jumped by $lightDelta at z=$z", lightDelta < 0.08)
                    assertTrue("ambientColor[$c] jumped by $ambientDelta at z=$z", ambientDelta < 0.05)
                    assertTrue("lightDiffuse[$c] jumped by $diffuseDelta at z=$z", diffuseDelta < 0.08)
                }
                val intensityDelta = abs(st.horizonLightIntensityFactor - prevIntensityFactor)
                assertTrue("horizonLightIntensityFactor jumped by $intensityDelta at z=$z", intensityDelta < 0.25)
            }
            prevSample = sample
            prevIntensityFactor = st.horizonLightIntensityFactor
        }
    }

    @Test fun horizonSweepWithElevatedMoonAvoidsDiscontinuityAtZero() {
        val sky = Env.DEFAULT_SKY
        val elevatedMoon = norm(doubleArrayOf(0.3, 0.2, 0.9))
        val steps = (10 downTo -10).map { it * 0.01 }
        var prevSample: EnvSample? = null

        for (z in steps) {
            val horiz = sqrt(1.0 - z * z)
            val sunDir = doubleArrayOf(horiz, 0.0, z)
            val st = Env.skyState(sky, sunDir, elevatedMoon)
            val sample = EnvSample(sky, Env.DEFAULT_WATER, st, estimated = false)

            prevSample?.let { prev ->
                for (c in 0..2) {
                    val lightDelta = abs(sample.lightColor[c] - prev.lightColor[c])
                    val ambientDelta = abs(sample.ambientColor[c] - prev.ambientColor[c])
                    val diffuseDelta = abs(st.lightDiffuse[c] - prev.state.lightDiffuse[c])
                    assertTrue("elevated-moon lightColor[$c] jumped by $lightDelta at z=$z", lightDelta < 0.10)
                    assertTrue("elevated-moon ambientColor[$c] jumped by $ambientDelta at z=$z", ambientDelta < 0.05)
                    assertTrue("elevated-moon lightDiffuse[$c] jumped by $diffuseDelta at z=$z", diffuseDelta < 0.10)
                }
            }
            prevSample = sample
        }
    }
}
