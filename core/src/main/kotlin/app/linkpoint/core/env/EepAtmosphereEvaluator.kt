package app.linkpoint.core.env

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Shared, zero-allocation CPU EEP HDR atmospheric scattering evaluator for dynamic sky IBL
 * ([DynamicSH] and [DynamicCubemap]).
 *
 * Mirrors `materials/include/atmosphere.glsl` and [Env.atmosphereColor] in linear HDR radiance
 * `[0.0, 5.0]` while hoisting all per-sky scattering constants and 256-entry sqrt-warped 1D
 * sunlight-attenuation and Mie-glow tables into a reusable [PreparedSky] instance, and caching
 * per-direction dome projection terms (`relNorm`, `relLenScale`, `groundScale`, and
 * `sunLutIndex`) inside static/cached tables for [DynamicSH] and [DynamicCubemap.BaseLevel0Table].
 *
 * Pure JVM Kotlin with no Android or Filament SDK imports.
 */
object EepAtmosphereEvaluator {
    /** Upper linear HDR radiance clamp matching `materials/include/atmosphere.glsl` and [Env.atmosphereColor]. */
    const val MAX_HDR_RADIANCE = 5.0
    private const val MAX_HDR_RADIANCE_F = 5.0f

    /** Lower-hemisphere nadir attenuation factor (`z = -1`), continuous with `1.0` at the horizon (`z = 0`). */
    const val GROUND_FRACTION = 0.16

    private const val DOME_RADIUS = 15000.0
    private const val DOME_LIFT = 50.0
    private const val LOWER_DOME_DEPTH = -32000.0

    // 8 KiB L1-resident LUT for exp(-x) on x in [0, 16] with step 1/128 and linear interpolation
    // (max error < 8e-6, orders of magnitude tighter than R11F_G11F_B10F's 5-bit B10 mantissa).
    private const val EXP_LUT_MAX = 16.0f
    private const val EXP_LUT_SCALE = 128.0f
    private const val EXP_LUT_STEPS = 2048
    private val expNegLut = FloatArray(EXP_LUT_STEPS + 2) { i ->
        exp(-min(i, EXP_LUT_STEPS).toDouble() / EXP_LUT_SCALE.toDouble()).toFloat()
    }

    // 256-entry sqrt-warped tables for sun attenuation over relNormZ in [0, 1] and Mie haze glow
    // over glowBase = max(1 - lightDot, 0.001) in [0.001, 2.0]. sqrt-warping concentrates samples
    // near the horizon (relNormZ -> 0) and near the sun core (glowBase -> 0.001).
    private const val SUN_LUT_SIZE = 256
    private const val SUN_LUT_LAST = SUN_LUT_SIZE - 1
    private val sunLutRelNormZ = DoubleArray(SUN_LUT_SIZE) { i ->
        val u = i.toDouble() / SUN_LUT_LAST.toDouble()
        u * u
    }

    private const val GLOW_LUT_SIZE = 256
    private const val GLOW_LUT_LAST = GLOW_LUT_SIZE - 1
    private const val GLOW_MIN_BASE = 0.001
    private const val GLOW_MAX_BASE = 2.0
    private val GLOW_MIN_U = sqrt(GLOW_MIN_BASE).toFloat()
    private val GLOW_U_SCALE = (GLOW_LUT_LAST.toDouble() / (sqrt(GLOW_MAX_BASE) - sqrt(GLOW_MIN_BASE))).toFloat()
    private val glowLutBase = DoubleArray(GLOW_LUT_SIZE) { i ->
        val u = sqrt(GLOW_MIN_BASE) + (sqrt(GLOW_MAX_BASE) - sqrt(GLOW_MIN_BASE)) * (i.toDouble() / GLOW_LUT_LAST.toDouble())
        u * u
    }

    private const val MAX_HAZE_GLOW = 1e6
    private const val EXP_MAX_VAL = 1e30

    /**
     * Mutable holder of per-sky EEP scattering constants and 256-entry L1-resident sun/glow LUTs
     * hoisted out of per-sample / per-texel loops. Reusable across rebuilds (e.g. owned by
     * [DynamicCubemap.Scratch]) for zero heap allocations.
     */
    class PreparedSky {
        var lightX: Float = 0f
        var lightY: Float = 0f
        var lightZ: Float = -1f

        var lightR: Double = 0.0
        var lightG: Double = 0.0
        var lightB: Double = 0.0

        var lightAttenR: Double = 0.0
        var lightAttenG: Double = 0.0
        var lightAttenB: Double = 0.0

        // 0.25 * max(|blueDensity| + |hazeDensity|, 1e-6), so t4 = exp(-quarterCombined * densityDist)
        // yields transmittance t = t4^4 and cloud-shadow blend = 1 - t4 with zero sqrt() calls.
        var quarterCombinedR: Float = 0.25e-6f
        var quarterCombinedG: Float = 0.25e-6f
        var quarterCombinedB: Float = 0.25e-6f
        var quarterCombinedScaledR: Float = 0.25e-6f * EXP_LUT_SCALE
        var quarterCombinedScaledG: Float = 0.25e-6f * EXP_LUT_SCALE
        var quarterCombinedScaledB: Float = 0.25e-6f * EXP_LUT_SCALE

        var blueHorizonWeightR: Float = 0f
        var blueHorizonWeightG: Float = 0f
        var blueHorizonWeightB: Float = 0f

        var hazeHorizonWeightR: Float = 0f
        var hazeHorizonWeightG: Float = 0f
        var hazeHorizonWeightB: Float = 0f

        var ambientAboveR: Float = 0f
        var ambientAboveG: Float = 0f
        var ambientAboveB: Float = 0f

        var ambientBelowR: Float = 0f
        var ambientBelowG: Float = 0f
        var ambientBelowB: Float = 0f

        var cloudDim: Float = 1f
        var densityMult: Float = 0f
        var maxYDensityMult: Float = 0f

        var glowActive: Boolean = false
        var glowScale: Double = 0.0
        var glowX: Double = 0.0
        var glowZ: Double = 0.0
        var constantHazeGlow: Float = 0f

        // Per-sky L1-resident 1D tables (allocated once per PreparedSky, reused across rebuilds).
        internal val sunLutR = FloatArray(SUN_LUT_SIZE)
        internal val sunLutG = FloatArray(SUN_LUT_SIZE)
        internal val sunLutB = FloatArray(SUN_LUT_SIZE)
        internal val glowLut = FloatArray(GLOW_LUT_SIZE)

        /** Populates all per-sky scattering constants and 1D tables with zero allocations. */
        fun prepare(sky: Sky, state: SkyState, buildBatchLuts: Boolean = true) {
            val ld = state.lightDirection
            val lx = sanitizeFinite(ld[0])
            val ly = sanitizeFinite(ld[1])
            val lz = sanitizeFinite(ld[2])
            val lLenSq = lx * lx + ly * ly + lz * lz
            val normLz: Double
            if (lLenSq >= 1e-12) {
                val invLen = 1.0 / sqrt(lLenSq)
                lightX = (lx * invLen).toFloat()
                lightY = (ly * invLen).toFloat()
                normLz = lz * invLen
                lightZ = normLz.toFloat()
            } else {
                lightX = 0f
                lightY = 0f
                normLz = -1.0
                lightZ = -1f
            }

            val nightScale = if (state.sunUp) 1.0 else 0.7
            val lr = sanitizeFinite(sky.sunlightColor[0]) * nightScale
            val lg = sanitizeFinite(sky.sunlightColor[1]) * nightScale
            val lb = sanitizeFinite(sky.sunlightColor[2]) * nightScale
            lightR = lr
            lightG = lg
            lightB = lb

            val bdR = sanitizeFinite(sky.blueDensity[0])
            val bdG = sanitizeFinite(sky.blueDensity[1])
            val bdB = sanitizeFinite(sky.blueDensity[2])

            val bhR = sanitizeFinite(sky.blueHorizon[0])
            val bhG = sanitizeFinite(sky.blueHorizon[1])
            val bhB = sanitizeFinite(sky.blueHorizon[2])

            val ambR = sanitizeFinite(sky.ambient[0])
            val ambG = sanitizeFinite(sky.ambient[1])
            val ambB = sanitizeFinite(sky.ambient[2])

            val hazeDensity = sanitizeFinite(sky.hazeDensity)
            val hazeHorizon = sanitizeFinite(sky.hazeHorizon)
            val maxY = max(0.0, sanitizeFinite(sky.maxY))
            val dMult = max(0.0, sanitizeFinite(sky.densityMultiplier))
            val cloudShadow = sanitizeFinite(sky.cloudShadow)

            val mydm = maxY * dMult
            densityMult = dMult.toFloat()
            maxYDensityMult = mydm.toFloat()

            val laR = (bdR + hazeDensity * 0.25) * mydm
            val laG = (bdG + hazeDensity * 0.25) * mydm
            val laB = (bdB + hazeDensity * 0.25) * mydm
            lightAttenR = laR
            lightAttenG = laG
            lightAttenB = laB

            val absHaze = abs(hazeDensity)
            val combR = max(abs(bdR) + absHaze, 1e-6)
            val combG = max(abs(bdG) + absHaze, 1e-6)
            val combB = max(abs(bdB) + absHaze, 1e-6)

            quarterCombinedR = (combR * 0.25).toFloat()
            quarterCombinedG = (combG * 0.25).toFloat()
            quarterCombinedB = (combB * 0.25).toFloat()
            quarterCombinedScaledR = (combR * (0.25 * EXP_LUT_SCALE)).toFloat()
            quarterCombinedScaledG = (combG * (0.25 * EXP_LUT_SCALE)).toFloat()
            quarterCombinedScaledB = (combB * (0.25 * EXP_LUT_SCALE)).toFloat()

            val bhwR = bhR * (bdR / combR)
            val bhwG = bhG * (bdG / combG)
            val bhwB = bhB * (bdB / combB)
            val hhwR = hazeHorizon * (hazeDensity / combR)
            val hhwG = hazeHorizon * (hazeDensity / combG)
            val hhwB = hazeHorizon * (hazeDensity / combB)

            blueHorizonWeightR = bhwR.toFloat()
            blueHorizonWeightG = bhwG.toFloat()
            blueHorizonWeightB = bhwB.toFloat()

            hazeHorizonWeightR = hhwR.toFloat()
            hazeHorizonWeightG = hhwG.toFloat()
            hazeHorizonWeightB = hhwB.toFloat()

            val totalWeightR = bhwR + hhwR
            val totalWeightG = bhwG + hhwG
            val totalWeightB = bhwB + hhwB

            ambientAboveR = (totalWeightR * ambR).toFloat()
            ambientAboveG = (totalWeightG * ambG).toFloat()
            ambientAboveB = (totalWeightB * ambB).toFloat()

            val belowAmbR = ambR + max(0.0, 1.0 - ambR) * cloudShadow * 0.5
            val belowAmbG = ambG + max(0.0, 1.0 - ambG) * cloudShadow * 0.5
            val belowAmbB = ambB + max(0.0, 1.0 - ambB) * cloudShadow * 0.5

            ambientBelowR = (totalWeightR * belowAmbR).toFloat()
            ambientBelowG = (totalWeightG * belowAmbG).toFloat()
            ambientBelowB = (totalWeightB * belowAmbB).toFloat()

            cloudDim = max(0.0, 1.0 - cloudShadow).toFloat()

            val gf = sanitizeFinite(state.sunMoonGlowFactor)
            val gx = sanitizeFinite(sky.glow[0])
            val gz = sanitizeFinite(sky.glow[2])
            glowScale = gf
            glowX = gx
            glowZ = gz
            if (gf < 1.0) {
                glowActive = false
                constantHazeGlow = 0f
            } else if (gx > 0.0) {
                glowActive = true
                constantHazeGlow = 0f
            } else {
                glowActive = false
                constantHazeGlow = (gf * (if (gz == 0.0) 1.25 else 0.25)).toFloat()
            }

            if (buildBatchLuts) {
                val rnzTable = sunLutRelNormZ
                for (i in 0 until SUN_LUT_SIZE) {
                    val offAxis = 1.0 / max(1e-6, rnzTable[i] + normLz)
                    sunLutR[i] = (lr * safeExpDouble(-laR * offAxis)).toFloat()
                    sunLutG[i] = (lg * safeExpDouble(-laG * offAxis)).toFloat()
                    sunLutB[i] = (lb * safeExpDouble(-laB * offAxis)).toFloat()
                }
                if (glowActive) {
                    val baseTable = glowLutBase
                    for (i in 0 until GLOW_LUT_SIZE) {
                        val p = (baseTable[i] * gx).pow(gz)
                        val g = if (p.isFinite()) min(MAX_HAZE_GLOW, gf * (p + 0.25)) else MAX_HAZE_GLOW
                        glowLut[i] = g.toFloat()
                    }
                }
            }
        }
    }

    /**
     * Precomputes dome projection terms for a unit sky direction `(dx, dy, dz)` into a 5-element
     * float slice `[relNormX, relNormY, relNormZ, relLenScale, groundScale]` and returns the
     * precomputed `sunLut` index (`0..255`, where `0` is the lower hemisphere `relNormZ <= 0`).
     */
    fun precomputeDirectionInto(
        dx: Double,
        dy: Double,
        dz: Double,
        out: FloatArray,
        offset: Int = 0,
    ): Int {
        val lenSq = dx * dx + dy * dy + dz * dz
        val invDirLen = if (lenSq > 0.0) 1.0 / sqrt(lenSq) else 1.0
        val ux = dx * invDirLen
        val uy = dy * invDirLen
        val uz = dz * invDirLen

        val rx0 = ux * DOME_RADIUS
        val ry0 = uy * DOME_RADIUS
        val rz0 = uz * DOME_RADIUS + DOME_LIFT
        val len0 = sqrt(rx0 * rx0 + ry0 * ry0 + rz0 * rz0)
        val invLen0 = if (len0 > 0.0) 1.0 / len0 else 1.0
        val rnz = rz0 * invLen0

        out[offset] = (rx0 * invLen0).toFloat()
        out[offset + 1] = (ry0 * invLen0).toFloat()
        out[offset + 2] = rnz.toFloat()
        out[offset + 3] = when {
            rz0 > 0.0 -> (len0 / rz0).toFloat()
            rz0 < 0.0 -> (-(len0 * (LOWER_DOME_DEPTH / rz0))).toFloat()
            else -> (-len0).toFloat()
        }
        out[offset + 4] = groundAttenuation(uz).toFloat()
        return if (rnz <= 0.0) {
            0
        } else {
            (sqrt(rnz) * SUN_LUT_LAST + 0.5).toInt().coerceIn(0, SUN_LUT_LAST)
        }
    }

    /**
     * Batch-evaluates [count] precomputed directions into interleaved linear HDR RGB floats in
     * [dstFloatRgb] (`3 * count` floats) with all per-sky constants hoisted into local registers
     * and zero heap allocations.
     */
    fun evalBatchToFloatRgb(
        prepared: PreparedSky,
        relNormX: FloatArray,
        relNormY: FloatArray,
        relNormZ: FloatArray,
        relLenScale: FloatArray,
        groundScale: FloatArray,
        sunLutIdx: IntArray,
        count: Int,
        dstFloatRgb: FloatArray,
    ) {
        val lightX = prepared.lightX
        val lightY = prepared.lightY
        val lightZ = prepared.lightZ
        val sunLutR = prepared.sunLutR
        val sunLutG = prepared.sunLutG
        val sunLutB = prepared.sunLutB
        val qCombSR = prepared.quarterCombinedScaledR
        val qCombSG = prepared.quarterCombinedScaledG
        val qCombSB = prepared.quarterCombinedScaledB
        val bhwR = prepared.blueHorizonWeightR * 2f
        val bhwG = prepared.blueHorizonWeightG * 2f
        val bhwB = prepared.blueHorizonWeightB * 2f
        val hhwR = prepared.hazeHorizonWeightR * 2f
        val hhwG = prepared.hazeHorizonWeightG * 2f
        val hhwB = prepared.hazeHorizonWeightB * 2f
        val ambAboveR = prepared.ambientAboveR * 2f
        val ambAboveG = prepared.ambientAboveG * 2f
        val ambAboveB = prepared.ambientAboveB * 2f
        val ambBelowR = prepared.ambientBelowR * 2f
        val ambBelowG = prepared.ambientBelowG * 2f
        val ambBelowB = prepared.ambientBelowB * 2f
        val cloudDim = prepared.cloudDim
        val densityMult = prepared.densityMult
        val maxYDensityMult = prepared.maxYDensityMult
        val glowActive = prepared.glowActive
        val glowLut = prepared.glowLut
        val constantHazeGlow = prepared.constantHazeGlow
        val lut = expNegLut
        val glowMinU = GLOW_MIN_U
        val glowUScale = GLOW_U_SCALE
        val maxLutIdxF = EXP_LUT_STEPS.toFloat()

        var outIdx = 0
        for (i in 0 until count) {
            val sIdx = sunLutIdx[i]
            val sunR = sunLutR[sIdx]
            val sunG = sunLutG[sIdx]
            val sunB = sunLutB[sIdx]

            val rls = relLenScale[i]
            val densityDist = if (rls >= 0f) rls * maxYDensityMult else (-rls) * densityMult

            val idxR = qCombSR * densityDist
            val idxG = qCombSG * densityDist
            val idxB = qCombSB * densityDist
            val t4R = if (idxR >= maxLutIdxF) {
                0f
            } else {
                val iR = idxR.toInt()
                val loR = lut[iR]
                loR + (lut[iR + 1] - loR) * (idxR - iR)
            }
            val t4G = if (idxG >= maxLutIdxF) {
                0f
            } else {
                val iG = idxG.toInt()
                val loG = lut[iG]
                loG + (lut[iG + 1] - loG) * (idxG - iG)
            }
            val t4B = if (idxB >= maxLutIdxF) {
                0f
            } else {
                val iB = idxB.toInt()
                val loB = lut[iB]
                loB + (lut[iB + 1] - loB) * (idxB - iB)
            }

            val t2R = t4R * t4R
            val t2G = t4G * t4G
            val t2B = t4B * t4B
            val tR = t2R * t2R
            val tG = t2G * t2G
            val tB = t2B * t2B

            val hazeGlow = if (glowActive) {
                val lightDot = relNormX[i] * lightX + relNormY[i] * lightY + relNormZ[i] * lightZ
                val oneMinusDot = 1f - lightDot
                val glowBase = if (oneMinusDot > 0.001f) oneMinusDot else 0.001f
                val u = sqrt(glowBase)
                val gIdx = ((u - glowMinU) * glowUScale + 0.5f).toInt()
                glowLut[
                    if (gIdx < 0) {
                        0
                    } else if (gIdx > GLOW_LUT_LAST) {
                        GLOW_LUT_LAST
                    } else {
                        gIdx
                    },
                ]
            } else {
                constantHazeGlow
            }

            val sunTermR = (bhwR + hhwR * hazeGlow) * sunR
            val sunTermG = (bhwG + hhwG * hazeGlow) * sunG
            val sunTermB = (bhwB + hhwB * hazeGlow) * sunB

            val aboveR = (sunTermR + ambAboveR) * (1f - tR)
            val aboveG = (sunTermG + ambAboveG) * (1f - tG)
            val aboveB = (sunTermB + ambAboveB) * (1f - tB)

            val belowR = sunTermR * cloudDim + ambBelowR
            val belowG = sunTermG * cloudDim + ambBelowG
            val belowB = sunTermB * cloudDim + ambBelowB

            val gs = groundScale[i]
            dstFloatRgb[outIdx] = clampHdrFloat(aboveR + (belowR - aboveR) * (1f - t4R)) * gs
            dstFloatRgb[outIdx + 1] = clampHdrFloat(aboveG + (belowG - aboveG) * (1f - t4G)) * gs
            dstFloatRgb[outIdx + 2] = clampHdrFloat(aboveB + (belowB - aboveB) * (1f - t4B)) * gs
            outIdx += 3
        }
    }

    /**
     * Batch-evaluates [count] precomputed directions, optionally desaturating toward Rec.709
     * luminance by [saturation] in `[0, 1]`, and accumulates into a 27-double SH accumulator
     * [accSh] using [basisTable] (`count x 9`) with zero heap allocations.
     */
    fun evalBatchAccumulateSh(
        prepared: PreparedSky,
        relNormX: FloatArray,
        relNormY: FloatArray,
        relNormZ: FloatArray,
        relLenScale: FloatArray,
        groundScale: FloatArray,
        sunLutIdx: IntArray,
        basisTable: Array<DoubleArray>,
        count: Int,
        saturation: Double,
        accSh: DoubleArray,
    ) {
        val lightX = prepared.lightX
        val lightY = prepared.lightY
        val lightZ = prepared.lightZ
        val sunLutR = prepared.sunLutR
        val sunLutG = prepared.sunLutG
        val sunLutB = prepared.sunLutB
        val qCombSR = prepared.quarterCombinedScaledR
        val qCombSG = prepared.quarterCombinedScaledG
        val qCombSB = prepared.quarterCombinedScaledB
        val bhwR = prepared.blueHorizonWeightR * 2f
        val bhwG = prepared.blueHorizonWeightG * 2f
        val bhwB = prepared.blueHorizonWeightB * 2f
        val hhwR = prepared.hazeHorizonWeightR * 2f
        val hhwG = prepared.hazeHorizonWeightG * 2f
        val hhwB = prepared.hazeHorizonWeightB * 2f
        val ambAboveR = prepared.ambientAboveR * 2f
        val ambAboveG = prepared.ambientAboveG * 2f
        val ambAboveB = prepared.ambientAboveB * 2f
        val ambBelowR = prepared.ambientBelowR * 2f
        val ambBelowG = prepared.ambientBelowG * 2f
        val ambBelowB = prepared.ambientBelowB * 2f
        val cloudDim = prepared.cloudDim
        val densityMult = prepared.densityMult
        val maxYDensityMult = prepared.maxYDensityMult
        val glowActive = prepared.glowActive
        val glowLut = prepared.glowLut
        val constantHazeGlow = prepared.constantHazeGlow
        val lut = expNegLut
        val glowMinU = GLOW_MIN_U
        val glowUScale = GLOW_U_SCALE
        val maxLutIdxF = EXP_LUT_STEPS.toFloat()
        val desaturate = saturation < 1.0

        for (i in 0 until count) {
            val sIdx = sunLutIdx[i]
            val sunR = sunLutR[sIdx]
            val sunG = sunLutG[sIdx]
            val sunB = sunLutB[sIdx]

            val rls = relLenScale[i]
            val densityDist = if (rls >= 0f) rls * maxYDensityMult else (-rls) * densityMult

            val idxR = qCombSR * densityDist
            val idxG = qCombSG * densityDist
            val idxB = qCombSB * densityDist
            val t4R = if (idxR >= maxLutIdxF) {
                0f
            } else {
                val iR = idxR.toInt()
                val loR = lut[iR]
                loR + (lut[iR + 1] - loR) * (idxR - iR)
            }
            val t4G = if (idxG >= maxLutIdxF) {
                0f
            } else {
                val iG = idxG.toInt()
                val loG = lut[iG]
                loG + (lut[iG + 1] - loG) * (idxG - iG)
            }
            val t4B = if (idxB >= maxLutIdxF) {
                0f
            } else {
                val iB = idxB.toInt()
                val loB = lut[iB]
                loB + (lut[iB + 1] - loB) * (idxB - iB)
            }

            val t2R = t4R * t4R
            val t2G = t4G * t4G
            val t2B = t4B * t4B
            val tR = t2R * t2R
            val tG = t2G * t2G
            val tB = t2B * t2B

            val hazeGlow = if (glowActive) {
                val lightDot = relNormX[i] * lightX + relNormY[i] * lightY + relNormZ[i] * lightZ
                val oneMinusDot = 1f - lightDot
                val glowBase = if (oneMinusDot > 0.001f) oneMinusDot else 0.001f
                val u = sqrt(glowBase)
                val gIdx = ((u - glowMinU) * glowUScale + 0.5f).toInt()
                glowLut[
                    if (gIdx < 0) {
                        0
                    } else if (gIdx > GLOW_LUT_LAST) {
                        GLOW_LUT_LAST
                    } else {
                        gIdx
                    },
                ]
            } else {
                constantHazeGlow
            }

            val sunTermR = (bhwR + hhwR * hazeGlow) * sunR
            val sunTermG = (bhwG + hhwG * hazeGlow) * sunG
            val sunTermB = (bhwB + hhwB * hazeGlow) * sunB

            val aboveR = (sunTermR + ambAboveR) * (1f - tR)
            val aboveG = (sunTermG + ambAboveG) * (1f - tG)
            val aboveB = (sunTermB + ambAboveB) * (1f - tB)

            val belowR = sunTermR * cloudDim + ambBelowR
            val belowG = sunTermG * cloudDim + ambBelowG
            val belowB = sunTermB * cloudDim + ambBelowB

            val gs = groundScale[i]
            var r = (clampHdrFloat(aboveR + (belowR - aboveR) * (1f - t4R)) * gs).toDouble()
            var g = (clampHdrFloat(aboveG + (belowG - aboveG) * (1f - t4G)) * gs).toDouble()
            var b = (clampHdrFloat(aboveB + (belowB - aboveB) * (1f - t4B)) * gs).toDouble()

            if (desaturate) {
                val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
                r = lum + (r - lum) * saturation
                g = lum + (g - lum) * saturation
                b = lum + (b - lum) * saturation
            }

            val y = basisTable[i]
            for (lm in 0 until 9) {
                val ylm = y[lm]
                val base = lm * 3
                accSh[base] += ylm * r
                accSh[base + 1] += ylm * g
                accSh[base + 2] += ylm * b
            }
        }
    }

    /**
     * Evaluates linear HDR sky radiance in `[0.0, 5.0]` for an arbitrary direction `(dx, dy, dz)`
     * using precomputed [prepared] sky constants. When [applyGroundAttenuation] is true, lower-
     * hemisphere directions (`dz < 0`) are smoothly attenuated toward [GROUND_FRACTION] at nadir.
     */
    fun evalDirection(
        prepared: PreparedSky,
        dx: Double,
        dy: Double,
        dz: Double,
        applyGroundAttenuation: Boolean,
        outRgb: DoubleArray,
    ) {
        val lenSq = dx * dx + dy * dy + dz * dz
        val invDirLen = if (lenSq > 0.0) 1.0 / sqrt(lenSq) else 1.0
        val ux = dx * invDirLen
        val uy = dy * invDirLen
        val uz = dz * invDirLen

        val rx0 = ux * DOME_RADIUS
        val ry0 = uy * DOME_RADIUS
        val rz0 = uz * DOME_RADIUS + DOME_LIFT
        val len0 = sqrt(rx0 * rx0 + ry0 * ry0 + rz0 * rz0)
        val invLen0 = if (len0 > 0.0) 1.0 / len0 else 1.0

        val rnx = rx0 * invLen0
        val rny = ry0 * invLen0
        val rnz = rz0 * invLen0
        val densityDist = when {
            rz0 > 0.0 -> (len0 / rz0) * prepared.maxYDensityMult.toDouble()
            rz0 < 0.0 -> (len0 * (LOWER_DOME_DEPTH / rz0)) * prepared.densityMult.toDouble()
            else -> len0 * prepared.densityMult.toDouble()
        }
        val gs = if (!applyGroundAttenuation) 1.0 else groundAttenuation(uz)

        val offAxis = 1.0 / max(1e-6, max(0.0, rnz) + prepared.lightZ.toDouble())
        val sunR = prepared.lightR * safeExpDouble(-prepared.lightAttenR * offAxis)
        val sunG = prepared.lightG * safeExpDouble(-prepared.lightAttenG * offAxis)
        val sunB = prepared.lightB * safeExpDouble(-prepared.lightAttenB * offAxis)

        val t4R = safeExpDouble(-prepared.quarterCombinedR.toDouble() * densityDist)
        val t4G = safeExpDouble(-prepared.quarterCombinedG.toDouble() * densityDist)
        val t4B = safeExpDouble(-prepared.quarterCombinedB.toDouble() * densityDist)

        val t2R = t4R * t4R
        val t2G = t4G * t4G
        val t2B = t4B * t4B
        val tR = t2R * t2R
        val tG = t2G * t2G
        val tB = t2B * t2B

        val hazeGlow = if (prepared.glowActive) {
            val lightDot = rnx * prepared.lightX + rny * prepared.lightY + rnz * prepared.lightZ
            val glowBase = max(1.0 - lightDot, GLOW_MIN_BASE)
            val p = (glowBase * prepared.glowX).pow(prepared.glowZ)
            if (p.isFinite()) min(MAX_HAZE_GLOW, prepared.glowScale * (p + 0.25)) else MAX_HAZE_GLOW
        } else {
            prepared.constantHazeGlow.toDouble()
        }

        val sunTermR = (prepared.blueHorizonWeightR + prepared.hazeHorizonWeightR * hazeGlow) * sunR
        val sunTermG = (prepared.blueHorizonWeightG + prepared.hazeHorizonWeightG * hazeGlow) * sunG
        val sunTermB = (prepared.blueHorizonWeightB + prepared.hazeHorizonWeightB * hazeGlow) * sunB

        val aboveR = (sunTermR + prepared.ambientAboveR) * (1.0 - tR)
        val aboveG = (sunTermG + prepared.ambientAboveG) * (1.0 - tG)
        val aboveB = (sunTermB + prepared.ambientAboveB) * (1.0 - tB)

        val cloudDim = prepared.cloudDim.toDouble()
        val belowR = sunTermR * cloudDim + prepared.ambientBelowR
        val belowG = sunTermG * cloudDim + prepared.ambientBelowG
        val belowB = sunTermB * cloudDim + prepared.ambientBelowB

        outRgb[0] = clampHdrDouble((aboveR + (belowR - aboveR) * (1.0 - t4R)) * 2.0) * gs
        outRgb[1] = clampHdrDouble((aboveG + (belowG - aboveG) * (1.0 - t4G)) * 2.0) * gs
        outRgb[2] = clampHdrDouble((aboveB + (belowB - aboveB) * (1.0 - t4B)) * 2.0) * gs
    }

    /**
     * Lower-hemisphere ground attenuation for sky IBL: `1.0` for `uz >= 0` (exact 1:1 parity with
     * [Env.atmosphereColor] and `water.mat` upper-hemisphere reflections), smoothly C1-blending
     * across `uz in [-0.1, 0.0]` down to [GROUND_FRACTION] for `uz <= -0.1` so downward-facing
     * surfaces do not receive bright lower-hemisphere horizon haze glare.
     */
    fun groundAttenuation(uz: Double): Double {
        if (uz >= 0.0) return 1.0
        val t = (1.0 + uz * 10.0).coerceIn(0.0, 1.0)
        val smooth = t * t * (3.0 - 2.0 * t)
        return GROUND_FRACTION + (1.0 - GROUND_FRACTION) * smooth
    }

    private fun sanitizeFinite(v: Double): Double = if (v.isFinite()) v else 0.0

    private fun safeExpDouble(x: Double): Double = when {
        !x.isFinite() -> if (x > 0.0) EXP_MAX_VAL else 0.0
        x <= -88.0 -> 0.0
        x >= 69.0 -> EXP_MAX_VAL
        else -> exp(x)
    }

    private fun clampHdrDouble(v: Double): Double = when {
        v > 0.0 -> if (v < MAX_HDR_RADIANCE) v else MAX_HDR_RADIANCE
        else -> 0.0
    }

    private fun clampHdrFloat(v: Float): Float = when {
        v > 0f -> if (v < MAX_HDR_RADIANCE_F) v else MAX_HDR_RADIANCE_F
        else -> 0f
    }
}
