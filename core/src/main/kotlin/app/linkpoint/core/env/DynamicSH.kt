package app.linkpoint.core.env

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Dynamic sky IBL, step 1 — analytic spherical-harmonic irradiance from the resolved EEP sky.
 *
 * Evaluates the shared zero-allocation CPU EEP HDR atmospheric scattering model
 * ([EepAtmosphereEvaluator], mirroring `materials/include/atmosphere.glsl` and
 * [Env.atmosphereColor] in linear HDR `[0.0, 5.0]` with lower-hemisphere ground attenuation for
 * `z < 0`) over a 1024-sample Fibonacci sphere, projects into 3-band real SH (Filament/cmgen
 * convention), convolves with the clamped-cosine kernel (`pi, 2*pi/3, pi/4`), and pre-scales by
 * `A_l^m / pi` (`IndirectLight.Builder.irradiance(3, sh)` order). Pure Kotlin, no Filament or
 * Android SDK imports.
 *
 * Per-sky scattering constants are hoisted once per [computeSH] call via
 * [EepAtmosphereEvaluator.PreparedSky], and per-direction dome projection terms (`relNorm`,
 * `relLenScale`, `groundScale`) and SH basis values are precomputed once in static tables so the
 * quadrature loop performs zero per-sample heap allocations and avoids sRGB LUT quantization or
 * `[0, 1]` radiance clamping.
 */
object DynamicSH {
    /** Coefficients: 9 basis functions x 3 channels. */
    const val SH_COEFFS = 27

    /** Quadrature samples (Fibonacci sphere). */
    const val SAMPLE_COUNT = 1024

    /** Ground attenuation factor at nadir (`z = -1`), shared with [EepAtmosphereEvaluator]. */
    const val GROUND_FRACTION = EepAtmosphereEvaluator.GROUND_FRACTION

    // Pre-scale factors A_l^m / pi are applied per coefficient; both [basis] and this A table
    // (Filament IndirectLight.h, same as gen_noon_sky.py) share the Condon-Shortley sign
    // convention (negative on Y1-1, Y11, Y2-1, Y21). The matching signs cancel during
    // projection so a +X lobe produces a POSITIVE pre-scaled L11 for Filament's positive-sign
    // shader evaluation.
    private val PRE_SCALE_A = doubleArrayOf(
        0.282095, -0.488602, 0.488602, -0.488602,
        1.092548, -1.092548, 0.315392, -1.092548, 0.546274,
    )

    // Clamped-cosine convolution factors per band l = 0, 1, 2 (Ramamoorthi: pi, 2*pi/3, pi/4).
    private val BAND_FACTOR = doubleArrayOf(PI, 2.0 * PI / 3.0, PI / 4.0)
    private val BAND_OF = intArrayOf(0, 1, 1, 1, 2, 2, 2, 2, 2)

    // Static Fibonacci-sphere tables: SH basis + precomputed EEP dome projection terms.
    private val sampleBasis = Array(SAMPLE_COUNT) { DoubleArray(9) }
    private val sampleRelNormX = FloatArray(SAMPLE_COUNT)
    private val sampleRelNormY = FloatArray(SAMPLE_COUNT)
    private val sampleRelNormZ = FloatArray(SAMPLE_COUNT)
    private val sampleRelLenScale = FloatArray(SAMPLE_COUNT)
    private val sampleGroundScale = FloatArray(SAMPLE_COUNT)
    private val sampleSunLutIdx = IntArray(SAMPLE_COUNT)
    private val threadLocalPreparedSky = ThreadLocal.withInitial { EepAtmosphereEvaluator.PreparedSky() }
    private val threadLocalAccSh = ThreadLocal.withInitial { DoubleArray(SH_COEFFS) }

    init {
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        val dome = FloatArray(5)
        for (i in 0 until SAMPLE_COUNT) {
            val z = 1.0 - (2.0 * i + 1.0) / SAMPLE_COUNT
            val r = sqrt(maxOf(0.0, 1.0 - z * z))
            val theta = goldenAngle * i
            val x = r * cos(theta)
            val y = r * sin(theta)
            basis(x, y, z, sampleBasis[i])
            sampleSunLutIdx[i] = EepAtmosphereEvaluator.precomputeDirectionInto(x, y, z, dome)
            sampleRelNormX[i] = dome[0]
            sampleRelNormY[i] = dome[1]
            sampleRelNormZ[i] = dome[2]
            sampleRelLenScale[i] = dome[3]
            sampleGroundScale[i] = dome[4]
        }
    }

    /** sRGB EOTF (display -> linear), the formula cmgen applies to the PNG on input. */
    fun srgbToLinear(c: Double): Double = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    /** IEC 61966-2-1 sRGB OETF (linear -> display). */
    fun linearToSrgb(c: Double): Double {
        if (!(c > 0.0)) return 0.0
        return if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
    }

    /** Real SH basis with Condon-Shortley signs (Filament/cmgen convention), order Y00 Y1-1 Y10 Y11 Y2-2 Y2-1 Y20 Y21 Y22. */
    fun basis(x: Double, y: Double, z: Double, out: DoubleArray) {
        out[0] = 0.282095
        out[1] = -0.488603 * y
        out[2] = 0.488603 * z
        out[3] = -0.488603 * x
        out[4] = 1.092548 * x * y
        out[5] = -1.092548 * y * z
        out[6] = 0.315392 * (3.0 * z * z - 1.0)
        out[7] = -1.092548 * x * z
        out[8] = 0.546274 * (x * x - y * y)
    }

    /**
     * Linear HDR sky radiance in `[0.0, 5.0]` at one direction `(x, y, z)`, matching
     * [Env.atmosphereColor] on the upper hemisphere (`z >= 0`) and applying smooth lower-hemisphere
     * ground attenuation toward [GROUND_FRACTION] at nadir (`z < 0`). Never throws.
     */
    fun skyRadiance(sky: Sky, state: SkyState, x: Double, y: Double, z: Double, outRgb: DoubleArray) {
        val prepared = EepAtmosphereEvaluator.PreparedSky()
        prepared.prepare(sky, state, buildBatchLuts = false)
        EepAtmosphereEvaluator.evalDirection(
            prepared = prepared,
            dx = x,
            dy = y,
            dz = z,
            applyGroundAttenuation = true,
            outRgb = outRgb,
        )
    }

    /**
     * Projects per-sample linear radiance (three arrays of [SAMPLE_COUNT]) to the pre-scaled
     * irradiance SH: quadrature + clamped-cosine convolution + A_l^m / pi pre-scale.
     * Accumulation is in double.
     */
    fun projectRadiance(linR: DoubleArray, linG: DoubleArray, linB: DoubleArray): FloatArray {
        val acc = Array(9) { DoubleArray(3) }
        val weight = 4.0 * PI / SAMPLE_COUNT
        for (i in 0 until SAMPLE_COUNT) {
            val y = sampleBasis[i]
            val lr = linR[i]
            val lg = linG[i]
            val lb = linB[i]
            for (lm in 0 until 9) {
                val w = weight * y[lm]
                acc[lm][0] += w * lr
                acc[lm][1] += w * lg
                acc[lm][2] += w * lb
            }
        }
        val sh = FloatArray(SH_COEFFS)
        for (lm in 0 until 9) {
            val conv = BAND_FACTOR[BAND_OF[lm]]
            val pre = PRE_SCALE_A[lm] / PI
            sh[lm * 3] = (acc[lm][0] * conv * pre).toFloat()
            sh[lm * 3 + 1] = (acc[lm][1] * conv * pre).toFloat()
            sh[lm * 3 + 2] = (acc[lm][2] * conv * pre).toFloat()
        }
        return sh
    }

    /** Upper radiance clamp when projecting captured HDR local probe texels into 3-band SH. */
    const val MAX_LOCAL_PROBE_RADIANCE = 64.0

    /**
     * Projects 6 cubemap faces (`+X, -X, +Y, -Y, +Z, -Z`) of size [faceSize] x [faceSize]
     * containing linear RGB or RGBA texels ([stride] = 4 for RGBA, 3 for RGB) into Filament's
     * pre-scaled 3-band diffuse irradiance SH (`FloatArray(27)`).
     *
     * Uses exact per-texel differential solid-angle weighting normalized to `4 * PI`, the same
     * OpenGL/Filament face direction mapping as [DynamicCubemap.faceDirectionInto], clamped-cosine
     * band convolution (`pi, 2*pi/3, pi/4`), and `PRE_SCALE_A / pi` pre-scaling. Non-finite or
     * negative radiance channels are clamped to `0.0`, and extreme HDR spikes are clamped to
     * [MAX_LOCAL_PROBE_RADIANCE] for numerical stability.
     *
     * Returns `null` if [faceSize] <= 0, [stride] < 3, or [facesLinear] does not supply 6 faces
     * with at least `faceSize * faceSize * stride` floats each.
     *
     * Set [flipY] to `true` when [facesLinear] comes from a Vulkan `Renderer.readPixels`
     * bottom-up readback of a canonically oriented cubemap (where framebuffer row `0`, `tc = -1`,
     * is stored at buffer row `faceSize - 1`).
     */
    fun projectCubemapMip(
        faceSize: Int,
        facesLinear: Array<FloatArray>,
        stride: Int = 4,
        flipY: Boolean = false,
    ): FloatArray? {
        if (faceSize <= 0 || stride < 3 || facesLinear.size < DynamicCubemap.FACE_COUNT) return null
        val requiredLength = faceSize * faceSize * stride
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            if (facesLinear[face].size < requiredLength) return null
        }

        val acc = Array(9) { DoubleArray(3) }
        val dir = DoubleArray(3)
        val yBasis = DoubleArray(9)
        val invSize = 1.0 / faceSize
        val texelArea = 4.0 * invSize * invSize
        var totalSolidAngle = 0.0

        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            val pixels = facesLinear[face]
            for (y in 0 until faceSize) {
                val srcY = if (flipY) faceSize - 1 - y else y
                val v = (y + 0.5) * invSize
                val tc = 2.0 * v - 1.0
                for (x in 0 until faceSize) {
                    val u = (x + 0.5) * invSize
                    val sc = 2.0 * u - 1.0
                    val distSq = 1.0 + sc * sc + tc * tc
                    val dOmega = texelArea / (distSq * sqrt(distSq))
                    totalSolidAngle += dOmega

                    DynamicCubemap.faceDirectionInto(face, u, v, dir)
                    basis(dir[0], dir[1], dir[2], yBasis)

                    val base = (srcY * faceSize + x) * stride
                    val r = sanitizeLocalProbeChannel(pixels[base])
                    val g = sanitizeLocalProbeChannel(pixels[base + 1])
                    val b = sanitizeLocalProbeChannel(pixels[base + 2])
                    for (lm in 0 until 9) {
                        val w = dOmega * yBasis[lm]
                        acc[lm][0] += w * r
                        acc[lm][1] += w * g
                        acc[lm][2] += w * b
                    }
                }
            }
        }

        if (totalSolidAngle <= 0.0) return null
        val norm = (4.0 * PI) / totalSolidAngle
        val sh = FloatArray(SH_COEFFS)
        for (lm in 0 until 9) {
            val scale = norm * BAND_FACTOR[BAND_OF[lm]] * (PRE_SCALE_A[lm] / PI)
            sh[lm * 3] = (acc[lm][0] * scale).toFloat()
            sh[lm * 3 + 1] = (acc[lm][1] * scale).toFloat()
            sh[lm * 3 + 2] = (acc[lm][2] * scale).toFloat()
        }
        return sh
    }

    /**
     * Convenience overload of [projectCubemapMip] for linear `RGBA8` (`UBYTE`) cubemap mip
     * readbacks (used when `LocalProbeCapturePass` falls back to `RGBA8` offscreen targets with
     * post-processing disabled).
     */
    fun projectCubemapMipRgba8(
        faceSize: Int,
        facesRgbaBytes: Array<ByteArray>,
        flipY: Boolean = false,
    ): FloatArray? {
        if (faceSize <= 0 || facesRgbaBytes.size < DynamicCubemap.FACE_COUNT) return null
        val requiredBytes = faceSize * faceSize * 4
        for (face in 0 until DynamicCubemap.FACE_COUNT) {
            if (facesRgbaBytes[face].size < requiredBytes) return null
        }
        val floatFaces = Array(DynamicCubemap.FACE_COUNT) { face ->
            val src = facesRgbaBytes[face]
            FloatArray(requiredBytes) { idx ->
                (src[idx].toInt() and 0xFF) * (1f / 255f)
            }
        }
        return projectCubemapMip(
            faceSize = faceSize,
            facesLinear = floatFaces,
            stride = 4,
            flipY = flipY,
        )
    }

    private fun sanitizeLocalProbeChannel(value: Float): Double {
        if (!value.isFinite() || value <= 0f) return 0.0
        val d = value.toDouble()
        return if (d > MAX_LOCAL_PROBE_RADIANCE) MAX_LOCAL_PROBE_RADIANCE else d
    }

    /**
     * Resolves effective ambient sky saturation for diffuse SH irradiance:
     * EEP v1 skies (`skyVersion < 2`) desaturate to `0.0` (matching upstream
     * `RenderDesaturateIrradiance` in `secondlife/viewer` PR #5500), while v2 skies
     * honor [Sky.ambientSkySaturation] clamped to `[0.0, 1.0]`.
     */
    fun effectiveAmbientSkySaturation(sky: Sky): Double {
        if (sky.skyVersion < 2) return 0.0
        val sat = sky.ambientSkySaturation
        return if (sat.isFinite()) sat.coerceIn(0.0, 1.0) else 0.0
    }

    /**
     * Desaturates a 3-channel RGB color toward its Rec. 709 luminance by [saturation] in `[0, 1]`.
     * At `0.0`, all three channels equal luminance (neutral grey); at `1.0`, [rgb] is returned unchanged.
     */
    fun desaturateRgb(rgb: DoubleArray, saturation: Double): DoubleArray {
        val s = if (saturation.isFinite()) saturation.coerceIn(0.0, 1.0) else 0.0
        if (s >= 1.0) return rgb
        val lum = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
        return DoubleArray(3) { c -> lum + (rgb[c] - lum) * s }
    }

    /**
     * Derives the pre-scaled irradiance SH for one resolved EEP frame directly from linear HDR
     * atmospheric scattering ([EepAtmosphereEvaluator]), applying [effectiveAmbientSkySaturation]
     * desaturation for EEP v1/v2 diffuse irradiance and lower-hemisphere ground attenuation.
     * Never throws. Accumulation is in double with zero per-sample allocations; the output is
     * `FloatArray(27)` in `IndirectLight.Builder.irradiance(3, sh)` order.
     */
    fun computeSH(sky: Sky, state: SkyState): FloatArray {
        val prepared = threadLocalPreparedSky.get()
        prepared.prepare(sky, state)
        val saturation = effectiveAmbientSkySaturation(sky)
        val acc = threadLocalAccSh.get()
        acc.fill(0.0)
        EepAtmosphereEvaluator.evalBatchAccumulateSh(
            prepared = prepared,
            relNormX = sampleRelNormX,
            relNormY = sampleRelNormY,
            relNormZ = sampleRelNormZ,
            relLenScale = sampleRelLenScale,
            groundScale = sampleGroundScale,
            sunLutIdx = sampleSunLutIdx,
            basisTable = sampleBasis,
            count = SAMPLE_COUNT,
            saturation = saturation,
            accSh = acc,
        )
        val weight = 4.0 * PI / SAMPLE_COUNT
        val sh = FloatArray(SH_COEFFS)
        for (lm in 0 until 9) {
            val scale = weight * BAND_FACTOR[BAND_OF[lm]] * (PRE_SCALE_A[lm] / PI)
            val base = lm * 3
            sh[base] = (acc[base] * scale).toFloat()
            sh[base + 1] = (acc[base + 1] * scale).toFloat()
            sh[base + 2] = (acc[base + 2] * scale).toFloat()
        }
        return sh
    }

    /**
     * Injects a display-space RGB interior bounce tint delta (e.g. from `BounceLight.currentTint`)
     * into the L0 irradiance band (`sh[0..2]`) of a pre-scaled SH array.
     *
     * Because a uniform linear radiance `L` projects to pre-scaled `sh[0..2] = L` with all
     * higher-order bands zero (see [projectRadiance]), linearising the display-space bounce
     * delta via [srgbToLinear] and adding it to `sh[0..2]` lifts isotropic diffuse IBL across
     * all lit PBR surfaces without altering directional sky/sun lobes (`sh[3..26]`).
     *
     * Non-finite or non-positive channels contribute 0; channels above 1.0 are clamped to 1.0
     * for energy safety. When all three channels contribute 0 (e.g. `BOUNCE_LIGHT_OFF`), [sh]
     * is returned unchanged (bit-identical, zero allocation).
     */
    fun injectBounceTint(sh: FloatArray, bounceTint: FloatArray): FloatArray {
        if (sh.size < 3 || bounceTint.size < 3) return sh
        val dr = linearBounceChannel(bounceTint[0])
        val dg = linearBounceChannel(bounceTint[1])
        val db = linearBounceChannel(bounceTint[2])
        if (dr == 0f && dg == 0f && db == 0f) return sh
        val out = sh.copyOf()
        out[0] = out[0] + dr
        out[1] = out[1] + dg
        out[2] = out[2] + db
        return out
    }

    private fun linearBounceChannel(displayValue: Float): Float {
        if (!displayValue.isFinite() || displayValue <= 0f) return 0f
        return srgbToLinear(displayValue.coerceAtMost(1f).toDouble()).toFloat()
    }

    /**
     * IBL intensity from the ambient and the probe scale: recalibrated for linear HDR EEP
     * atmospheric radiance (`~0.258` mean noon luminance vs `~0.128` for the legacy sRGB-clamped
     * cmgen sky, so [IBL_INTENSITY_FACTOR] = `2.0f` and [IBL_INTENSITY_MIN] = `0.025f` preserve
     * balanced outdoor diffuse brightness while keeping full `[0.0, 5.0]` HDR specular and water
     * reflection energy intact in `R11F_G11F_B10F` cubemaps).
     *
     * [ambient] is the preset's display-space RGB (the same values EnvironmentRenderer puts into
     * `Lighting.ambient`). [probeScale] is the sky's resolved `reflectionProbeAmbiance` (`1.0` by
     * default): the intensity carries the viewer's probe weight ([Amblit.probeMixWeights], `s^2`
     * in `[0, 1]`, raw scale above `1`, `0` below `0`) so at `s = 0` the IndirectLight contributes
     * nothing and the diffuse is pure amblit.
     */
    const val IBL_INTENSITY_FACTOR = 2.0f
    const val IBL_INTENSITY_MIN = 0.025f
    const val IBL_INTENSITY_MAX = 4.0f

    fun iblIntensity(ambient: FloatArray, probeScale: Double = Amblit.PROBE_AMBIANCE_AUTO_ADJUST): Float {
        val lum = 0.2126f * ambient[0] + 0.7152f * ambient[1] + 0.0722f * ambient[2]
        val base = (lum * IBL_INTENSITY_FACTOR).coerceIn(IBL_INTENSITY_MIN, IBL_INTENSITY_MAX)
        return (base * Amblit.probeMixWeights(probeScale).probeWeight.toFloat()).coerceIn(0.0f, IBL_INTENSITY_MAX)
    }

    /**
     * Change detection for the app-side IndirectLight rebuild (Lumiya's rebuild-on-apply,
     * FilamentEnvironment.fingerprint): quantized so a rebuild happens only when something
     * visible moved — SH coefficients at 0.002, intensity at 0.01. One deliberate deviation
     * from the heritage code: Lumiya quantizes the intensity with a *relative* step
     * (intensity * 1%), which collapses to round(100) = 100 for every positive intensity —
     * the intensity term could never move the fingerprint, so an ambient-only change went
     * stale. The absolute 0.01 step here keeps the intensity in the change detection.
     */
    const val SH_FINGERPRINT_QUANTUM = 0.002f
    const val INTENSITY_FINGERPRINT_QUANTUM = 0.01f

    fun fingerprint(sh: FloatArray, intensity: Float): Long {
        var fp = 17L
        for (v in sh) fp = fp * 31 + quantize(v, SH_FINGERPRINT_QUANTUM)
        fp = fp * 31 + quantize(intensity, INTENSITY_FINGERPRINT_QUANTUM)
        return fp
    }

    private fun quantize(value: Float, step: Float): Long {
        if (step <= 0f) return 0L
        val scaled = value / step
        return if (scaled.isNaN()) 0L else scaled.roundToInt().toLong()
    }

    /**
     * Irradiance in one direction from pre-scaled SH coefficients, evaluated directly with
     * Filament's positive-sign `Irradiance_SphericalHarmonics` polynomial scaled by `PI`:
     * E(n) = pi * (sh[0] + sh[1]*y + sh[2]*z + sh[3]*x + sh[4]*x*y + sh[5]*y*z
     *   + sh[6]*(3*z^2 - 1) + sh[7]*x*z + sh[8]*(x^2 - y^2)).
     * For a uniform radiance-1 field this returns pi, as the irradiance integral must.
     * Used by the tests to pin the noon calibration (+Z / -Z) and directional sun lobes.
     */
    fun irradianceAt(sh: FloatArray, dir: DoubleArray): DoubleArray {
        val x = dir[0]
        val y = dir[1]
        val z = dir[2]
        val p0 = 1.0
        val p1 = y
        val p2 = z
        val p3 = x
        val p4 = x * y
        val p5 = y * z
        val p6 = 3.0 * z * z - 1.0
        val p7 = x * z
        val p8 = x * x - y * y
        return DoubleArray(3) { c ->
            (
                sh[0 * 3 + c] * p0 +
                    sh[1 * 3 + c] * p1 +
                    sh[2 * 3 + c] * p2 +
                    sh[3 * 3 + c] * p3 +
                    sh[4 * 3 + c] * p4 +
                    sh[5 * 3 + c] * p5 +
                    sh[6 * 3 + c] * p6 +
                    sh[7 * 3 + c] * p7 +
                    sh[8 * 3 + c] * p8
                ) * PI
        }
    }
}
