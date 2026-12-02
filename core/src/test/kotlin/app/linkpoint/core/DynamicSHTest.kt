package app.linkpoint.core

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * Dynamic sky IBL (Lumiya P3 session-31 splice): analytic SH from the resolved sky.
 *
 * Pins are grounded in the session-31 validation: the cmgen noon reference
 * (hidden_files/session-45-p3s24/refs/sh_default.txt, reproduced below), the prototype's
 * checks (proto_dynamic_sh.py), and the measured legacy-fallback value (sh[0] ~ 0.65).
 */
class DynamicSHTest {
    // cmgen noon-sky SH, pre-scaled per Filament IndirectLight.h, order
    // L00 L1-1 L10 L11 L2-2 L2-1 L20 L21 L22, 3 channels each.
    private val noonRef = floatArrayOf(
        0.081416f, 0.125511f, 0.291477f,
        0.000001f, 0.000005f, 0.000022f,
        0.020987f, 0.071308f, 0.213472f,
        0.000011f, 0.000007f, -0.000000f,
        0.000000f, 0.000000f, 0.000000f,
        -0.000014f, -0.000009f, 0.000001f,
        -0.008578f, -0.005394f, -0.003199f,
        -0.000000f, -0.000005f, -0.000024f,
        -0.000000f, 0.000000f, 0.000001f,
    )

    private fun skyWith(
        ambient: DoubleArray? = null, blueHorizon: DoubleArray? = null, blueDensity: DoubleArray? = null,
        sunRotation: DoubleArray? = null, moonRotation: DoubleArray? = null,
    ): Sky {
        val d = Env.DEFAULT_SKY
        return Sky(
            d.sunlightColor, ambient ?: d.ambient, blueHorizon ?: d.blueHorizon, blueDensity ?: d.blueDensity,
            d.hazeHorizon, d.hazeDensity, d.densityMultiplier, d.distanceMultiplier, d.maxY,
            d.glow, d.cloudShadow, d.gamma,
            sunRotation ?: d.sunRotation, moonRotation ?: d.moonRotation,
            d.moonBrightness, d.starBrightness, d.sunScale, d.moonScale, d.cloudColor,
            d.cloudPosDensity1, d.cloudPosDensity2, d.cloudScale, d.cloudScrollRate, d.cloudVariance, d.cloudId, d.bloomId,
            d.sunId, d.moonId,
            d.moistureLevel, d.dropletRadius, d.iceLevel, d.rainbowId, d.haloId,
        )
    }

    @Test fun basisPins() {
        val out = DoubleArray(9)
        DynamicSH.basis(0.0, 0.0, 1.0, out)
        assertEquals(0.282095, out[0], 1e-9)
        assertEquals(0.0, out[1], 1e-9)
        assertEquals(0.488603, out[2], 1e-9)
        assertEquals(0.0, out[3], 1e-9)
        assertEquals(0.630784, out[6], 1e-9)
        DynamicSH.basis(1.0, 0.0, 0.0, out)
        assertEquals(0.488603, out[3], 1e-9)
        assertEquals(0.546274, out[8], 1e-9)
        assertEquals(-0.315392, out[6], 1e-9)
    }

    @Test fun srgbPins() {
        assertEquals(0.0, DynamicSH.srgbToLinear(0.0), 1e-12)
        assertEquals(1.0, DynamicSH.srgbToLinear(1.0), 1e-12)
        assertEquals(0.04045 / 12.92, DynamicSH.srgbToLinear(0.04045), 1e-9)
        assertEquals(0.2140, DynamicSH.srgbToLinear(0.5), 0.001)
    }

    @Test fun uniformProjection() {
        val ones = DoubleArray(DynamicSH.SAMPLE_COUNT) { 1.0 }
        val sh = DynamicSH.projectRadiance(ones, ones, ones)
        assertEquals(1.0, sh[0].toDouble(), 0.005)
        assertEquals(1.0, sh[1].toDouble(), 0.005)
        assertEquals(1.0, sh[2].toDouble(), 0.005)
        for (i in 3 until DynamicSH.SH_COEFFS) assertTrue("sh[$i]=${sh[i]}", abs(sh[i]) < 0.005)
        // Uniform 0.5 scales L00 linearly.
        val half = DoubleArray(DynamicSH.SAMPLE_COUNT) { 0.5 }
        val shHalf = DynamicSH.projectRadiance(half, half, half)
        assertEquals(0.5, shHalf[0].toDouble(), 0.005)
    }

    @Test fun uniformIrradianceIsPi() {
        val ones = DoubleArray(DynamicSH.SAMPLE_COUNT) { 1.0 }
        val sh = DynamicSH.projectRadiance(ones, ones, ones)
        val e = DynamicSH.irradianceAt(sh, doubleArrayOf(0.0, 0.0, 1.0))
        assertEquals(Math.PI, e[0], 0.01)
        assertEquals(Math.PI, e[1], 0.01)
        assertEquals(Math.PI, e[2], 0.01)
    }

    @Test fun noonCalibrationMatchesCmgen() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        // The default sun sits 10° off the zenith toward +X (defaults(0), W-6) — and
        // the moon is up too, 22.5° from the sun on its own track — so neither body
        // is straight up/down the way the pre-W-6 90° rotations had it.
        assertEquals(Math.sin(Math.toRadians(80.0)), state.sunDirection[2], 1e-9)
        assertTrue(state.sunUp)
        assertTrue(state.moonUp)
        val sh = DynamicSH.computeSH(sky, state)
        assertEquals(DynamicSH.SH_COEFFS, sh.size)
        var maxDiff = 0.0
        for (i in sh.indices) maxDiff = maxOf(maxDiff, abs(sh[i] - noonRef[i]).toDouble())
        assertTrue("max coefficient diff $maxDiff", maxDiff <= 0.012)
        for (c in 0 until 3) {
            val rel = abs(sh[c] - noonRef[c]) / noonRef[c]
            assertTrue("L00 channel $c relative diff $rel", rel <= 0.02)
        }
        // Irradiance pins from the prototype (cmgen: +Z = 1.566, -Z = 0.225, B channel).
        val up = DynamicSH.irradianceAt(sh, doubleArrayOf(0.0, 0.0, 1.0))
        val down = DynamicSH.irradianceAt(sh, doubleArrayOf(0.0, 0.0, -1.0))
        assertEquals(1.566, up[2], 0.1)
        assertEquals(0.225, down[2], 0.06)
        assertTrue("sky brighter above than below", up[2] > down[2] * 3)
    }

    @Test fun horizonSunMovesLobe() {
        val sky = Env.DEFAULT_SKY
        val noon = DynamicSH.computeSH(sky, Env.skyState(sky))
        // Sun due east (+X): the lobe must move from +Z (L10) to +X (L11). The pre-scale
        // A[3] is NEGATIVE, so a +X lobe is a NEGATIVE pre-scaled L11.
        val eastSky = skyWith(sunRotation = doubleArrayOf(0.0, 0.0, 0.0, 1.0))
        val east = DynamicSH.computeSH(eastSky, Env.skyState(eastSky))
        val dL10 = east[2 * 3 + 2] - noon[2 * 3 + 2]
        val dL11 = east[3 * 3 + 2] - noon[3 * 3 + 2]
        assertTrue("dL10 $dL10", dL10 < 0)
        assertTrue("dL11 $dL11", dL11 < 0)
    }

    @Test fun nightShape() {
        // Dark sky, sun down, moon overhead (proto check 4).
        val night = skyWith(
            blueDensity = doubleArrayOf(0.02, 0.03, 0.08),
            blueHorizon = doubleArrayOf(0.05, 0.06, 0.12),
            sunRotation = doubleArrayOf(0.0, 0.7071, 0.0, 0.7071),
            moonRotation = doubleArrayOf(0.0, -0.7071, 0.0, 0.7071),
        )
        val state = Env.skyState(night)
        assertTrue(!state.sunUp)
        assertTrue(state.moonUp)
        val sh = DynamicSH.computeSH(night, state)
        for (c in 0 until 3) {
            assertTrue("night sh[0] channel $c = ${sh[c]}", sh[c] < 0.03)
            assertTrue("night L10 channel $c = ${sh[2 * 3 + c]}", sh[2 * 3 + c] > -0.001)
        }
    }

    @Test fun legacyFallback() {
        // No blue gradient: the ambient is both zenith and horizon, ground darkened below
        // the horizon; session 31 measured sh[0] ~ 0.65 for ambient (1, 1, 1).
        val one = doubleArrayOf(1.0, 1.0, 1.0)
        val legacy = skyWith(
            ambient = one, blueDensity = one, blueHorizon = one,
            sunRotation = doubleArrayOf(0.0, 0.7071, 0.0, 0.7071),
            moonRotation = doubleArrayOf(0.0, 0.7071, 0.0, 0.7071),
        )
        val state = Env.skyState(legacy)
        assertTrue(!state.sunUp)
        assertTrue(!state.moonUp)
        val sh = DynamicSH.computeSH(legacy, state)
        for (c in 0 until 3) assertTrue("legacy sh[0] channel $c = ${sh[c]}", sh[c] in 0.60..0.70)
    }

    @Test fun skyRadiancePins() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val out = DoubleArray(3)
        // Overhead: the sun sits 10° off the zenith (defaults(0), W-6), outside the
        // 8° glow disc, so there is no sun glow here — just the zenith colour.
        DynamicSH.skyRadiance(sky, state, 0.0, 0.0, 1.0, out)
        assertEquals(0.2447, out[0], 0.001)
        assertEquals(0.4487, out[1], 0.001)
        assertEquals(0.7599, out[2], 0.001)
        // Toward the sun: full glow (sunlight * 0.6 over the near-zenith base, B clipped to 1).
        val sun = state.sunDirection
        DynamicSH.skyRadiance(sky, state, sun[0], sun[1], sun[2], out)
        assertEquals(0.68751, out[0], 0.001)
        assertEquals(0.91803, out[1], 0.001)
        assertEquals(1.0, out[2], 0.001)
        // Nadir: ground = horizon * 0.16.
        DynamicSH.skyRadiance(sky, state, 0.0, 0.0, -1.0, out)
        assertEquals(0.4954 * 0.16, out[0], 0.001)
        assertEquals(0.4954 * 0.16, out[1], 0.001)
        assertEquals(0.6399 * 0.16, out[2], 0.001)
    }

    @Test fun iblIntensityPins() {
        // Lumiya rule: clamp(luminance(ambient) * 4, 0.05, 4.0), Rec.709 luminance.
        // Lighting's default ambient (0.35, 0.38, 0.45): lum 0.378676 -> 1.514704.
        assertEquals(1.5147, DynamicSH.iblIntensity(floatArrayOf(0.35f, 0.38f, 0.45f)).toDouble(), 0.001)
        assertEquals(0.05, DynamicSH.iblIntensity(floatArrayOf(0f, 0f, 0f)).toDouble(), 1e-9)
        assertEquals(0.05, DynamicSH.iblIntensity(floatArrayOf(0.01f, 0.01f, 0.01f)).toDouble(), 1e-9)
        assertEquals(4.0, DynamicSH.iblIntensity(floatArrayOf(1f, 1f, 1f)).toDouble(), 1e-9)
        // Night ambient is dim: (0.02, 0.02, 0.05) -> lum 0.0222 -> 0.0887, above the floor.
        assertEquals(0.0887, DynamicSH.iblIntensity(floatArrayOf(0.02f, 0.02f, 0.05f)).toDouble(), 0.001)
    }

    @Test fun iblIntensityCarriesTheProbeWeight() {
        // E-6 remainder (session 262): the intensity is the Lumiya base times the
        // viewer's probe weight (probeMixWeights — s^2 in [0, 1], the raw scale
        // above 1, 0 below 0), so the IndirectLight and the amblit additive share
        // one mix. The default probe scale (1.0) reproduces the old pins exactly.
        val ambient = floatArrayOf(0.35f, 0.38f, 0.45f)
        assertEquals(1.5147, DynamicSH.iblIntensity(ambient, 1.0).toDouble(), 0.001)
        // Half scale: a quarter of the base (0.25 * 1.514704).
        assertEquals(0.3787, DynamicSH.iblIntensity(ambient, 0.5).toDouble(), 0.001)
        // Zero scale: the IndirectLight contributes nothing — the diffuse is pure
        // amblit. The old 0.05 floor is gone: it would leak probe light at s = 0.
        assertEquals(0.0, DynamicSH.iblIntensity(ambient, 0.0).toDouble(), 1e-9)
        assertEquals(0.0, DynamicSH.iblIntensity(floatArrayOf(0f, 0f, 0f), 0.0).toDouble(), 1e-9)
        // Above 1 the probe keeps its raw scale (2 * 1.514704), still capped at 4.0.
        assertEquals(3.0294, DynamicSH.iblIntensity(ambient, 2.0).toDouble(), 0.001)
        assertEquals(4.0, DynamicSH.iblIntensity(ambient, 3.0).toDouble(), 1e-9)
        // Below 0 clamps to pure amblit, like the mix itself.
        assertEquals(0.0, DynamicSH.iblIntensity(ambient, -0.5).toDouble(), 1e-9)
        // Night ambient at half scale: a quarter of the 0.0887 base.
        assertEquals(0.0222, DynamicSH.iblIntensity(floatArrayOf(0.02f, 0.02f, 0.05f), 0.5).toDouble(), 0.001)
    }

    @Test fun fingerprintStableAndSensitive() {
        val sky = Env.DEFAULT_SKY
        val sh = DynamicSH.computeSH(sky, Env.skyState(sky))
        val intensity = DynamicSH.iblIntensity(floatArrayOf(0.35f, 0.38f, 0.45f))
        val fp = DynamicSH.fingerprint(sh, intensity)
        assertEquals(fp, DynamicSH.fingerprint(sh, intensity))
        // A sub-quantum SH change (0.0005 on L00-R, quantum 0.002) does not move it.
        val nudged = sh.copyOf().also { it[0] = it[0] + 0.0005f }
        assertEquals(fp, DynamicSH.fingerprint(nudged, intensity))
        // A visible SH change (0.01) does.
        val moved = sh.copyOf().also { it[0] = it[0] + 0.01f }
        assertNotEquals(fp, DynamicSH.fingerprint(moved, intensity))
        // Intensity is in the fingerprint (absolute 0.01 step): +0.002 does not move it,
        // +0.05 does. (Lumiya's relative step collapsed to a constant 100 — see DynamicSH.)
        // Pinned at intensity 1.0, mid-bucket (1.0/0.01 = 100), so the +0.002 delta stays
        // in-bucket; the computed noon intensity 1.5147 sits 0.0003 below the 1.515 bucket
        // edge, so it cannot carry this assertion.
        val fpOne = DynamicSH.fingerprint(sh, 1.0f)
        assertEquals(fpOne, DynamicSH.fingerprint(sh, 1.002f))
        assertNotEquals(fpOne, DynamicSH.fingerprint(sh, 1.05f))
    }

    @Test fun fingerprintFollowsDayCycle() {
        // Midnight vs midday on a real day cycle must rebuild: the sun is down at one
        // and up at the other, so the SH — and therefore the fingerprint — differs.
        // (The pre-W-6 version used FALLBACK.sample; the fallback is now the static
        // built-in default, so a real cycle is the day/night source here.)
        val cycle = mapOf<String, Any?>(
            "tracks" to listOf(
                emptyList<Any?>(),
                listOf(
                    mapOf("keyKeyframe" to 0.0, "keyName" to "night"),
                    mapOf("keyKeyframe" to 0.5, "keyName" to "day"),
                ),
            ),
            "frames" to mapOf(
                "night" to mapOf(
                    "type" to "sky",
                    "sunlight_color" to listOf(0.1, 0.1, 0.15),
                    "sun_rotation" to listOf(0.0, 0.7071, 0.0, 0.7071),
                    "moon_rotation" to listOf(0.0, -0.7071, 0.0, 0.7071),
                    "ambient" to listOf(0.02, 0.02, 0.05),
                ),
                "day" to mapOf(
                    "type" to "sky",
                    "sunlight_color" to listOf(0.7342, 0.7815, 0.8999),
                    "sun_rotation" to listOf(0.0, -0.7071, 0.0, 0.7071),
                    "moon_rotation" to listOf(0.0, 0.7071, 0.0, 0.7071),
                    "ambient" to listOf(0.25, 0.25, 0.25),
                ),
            ),
        )
        val env = app.linkpoint.core.env.RegionEnvironment(cycle, 14400.0, 0.0)
        val midnight = env.sample(0.0)
        val midday = env.sample(7200.0)
        val fpNight = DynamicSH.fingerprint(
            midnight.shIrradiance,
            DynamicSH.iblIntensity(midnight.ambientColor.map { it.toFloat() }.toFloatArray()),
        )
        val fpDay = DynamicSH.fingerprint(
            midday.shIrradiance,
            DynamicSH.iblIntensity(midday.ambientColor.map { it.toFloat() }.toFloatArray()),
        )
        assertNotEquals(fpNight, fpDay)
        // And the same instant twice is stable.
        val again = env.sample(7200.0)
        assertEquals(
            fpDay,
            DynamicSH.fingerprint(
                again.shIrradiance,
                DynamicSH.iblIntensity(again.ambientColor.map { it.toFloat() }.toFloatArray()),
            ),
        )
    }

    @Test fun deterministic() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val a = DynamicSH.computeSH(sky, state)
        val b = DynamicSH.computeSH(sky, state)
        assertTrue(a.contentEquals(b))
    }

    @Test fun sampleCarriesSh() {
        // The built-in default sample (W-6): bright, sun up, finite SH.
        val sample = app.linkpoint.core.env.RegionEnvironment.FALLBACK.sample(7200.0)
        assertEquals(DynamicSH.SH_COEFFS, sample.shIrradiance.size)
        assertTrue(sample.shIrradiance.all { it.isFinite() })
        assertTrue("daylight sample should be bright overhead", sample.shIrradiance[0] > 0.02)
    }
}
