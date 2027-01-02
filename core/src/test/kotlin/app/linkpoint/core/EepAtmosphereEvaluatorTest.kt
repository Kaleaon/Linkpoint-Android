package app.linkpoint.core

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.EepAtmosphereEvaluator
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Direct unit tests for [EepAtmosphereEvaluator] batch evaluation paths
 * ([EepAtmosphereEvaluator.evalBatchToFloatRgb] and
 * [EepAtmosphereEvaluator.evalBatchAccumulateSh]), covering parity and boundary cases.
 */
class EepAtmosphereEvaluatorTest {
    private class PrecomputedDirections(
        val dirs: Array<DoubleArray>,
        val relNormX: FloatArray,
        val relNormY: FloatArray,
        val relNormZ: FloatArray,
        val relLenScale: FloatArray,
        val groundScale: FloatArray,
        val sunLutIdx: IntArray,
        val basisTable: Array<DoubleArray>,
    )

    private fun precompute(dirs: Array<DoubleArray>): PrecomputedDirections {
        val count = dirs.size
        val relNormX = FloatArray(count)
        val relNormY = FloatArray(count)
        val relNormZ = FloatArray(count)
        val relLenScale = FloatArray(count)
        val groundScale = FloatArray(count)
        val sunLutIdx = IntArray(count)
        val basisTable = Array(count) { DoubleArray(9) }
        val dome = FloatArray(5)
        for (i in 0 until count) {
            val d = dirs[i]
            sunLutIdx[i] = EepAtmosphereEvaluator.precomputeDirectionInto(d[0], d[1], d[2], dome)
            relNormX[i] = dome[0]
            relNormY[i] = dome[1]
            relNormZ[i] = dome[2]
            relLenScale[i] = dome[3]
            groundScale[i] = dome[4]
            DynamicSH.basis(d[0], d[1], d[2], basisTable[i])
        }
        return PrecomputedDirections(
            dirs = dirs,
            relNormX = relNormX,
            relNormY = relNormY,
            relNormZ = relNormZ,
            relLenScale = relLenScale,
            groundScale = groundScale,
            sunLutIdx = sunLutIdx,
            basisTable = basisTable,
        )
    }

    private fun skyWith(
        densityMultiplier: Double? = null,
        glow: DoubleArray? = null,
    ): Sky {
        val d = Env.DEFAULT_SKY
        return Sky(
            d.sunlightColor,
            d.ambient,
            d.blueHorizon,
            d.blueDensity,
            d.hazeHorizon,
            d.hazeDensity,
            densityMultiplier ?: d.densityMultiplier,
            d.distanceMultiplier,
            d.maxY,
            glow ?: d.glow,
            d.cloudShadow,
            d.gamma,
            d.sunRotation,
            d.moonRotation,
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
            d.reflectionProbeAmbiance,
            d.skyVersion,
            d.ambientSkySaturation,
        )
    }

    private fun sampleDirections(): Array<DoubleArray> = arrayOf(
        doubleArrayOf(0.0, 0.0, 1.0),
        doubleArrayOf(0.0, 0.0, -1.0),
        doubleArrayOf(1.0, 0.0, 0.0),
        doubleArrayOf(0.5773502691896258, 0.5773502691896258, 0.5773502691896258),
        doubleArrayOf(-0.6, 0.8, 0.0),
        doubleArrayOf(0.0, -0.7071067811865476, -0.7071067811865476),
    )

    @Test
    fun evalBatchWithZeroCountLeavesOutputsUntouched() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val prepared = EepAtmosphereEvaluator.PreparedSky().apply { prepare(sky, state) }

        val emptyFloats = FloatArray(0)
        val emptyInts = IntArray(0)
        val emptyBasis = emptyArray<DoubleArray>()

        val dstRgb = floatArrayOf(1.25f, 2.5f, 3.75f)
        EepAtmosphereEvaluator.evalBatchToFloatRgb(
            prepared = prepared,
            relNormX = emptyFloats,
            relNormY = emptyFloats,
            relNormZ = emptyFloats,
            relLenScale = emptyFloats,
            groundScale = emptyFloats,
            sunLutIdx = emptyInts,
            count = 0,
            dstFloatRgb = dstRgb,
        )
        assertEquals(1.25f, dstRgb[0], 0f)
        assertEquals(2.5f, dstRgb[1], 0f)
        assertEquals(3.75f, dstRgb[2], 0f)

        val accSh = DoubleArray(DynamicSH.SH_COEFFS) { (it + 1) * 0.5 }
        val expectedAcc = accSh.copyOf()
        EepAtmosphereEvaluator.evalBatchAccumulateSh(
            prepared = prepared,
            relNormX = emptyFloats,
            relNormY = emptyFloats,
            relNormZ = emptyFloats,
            relLenScale = emptyFloats,
            groundScale = emptyFloats,
            sunLutIdx = emptyInts,
            basisTable = emptyBasis,
            count = 0,
            saturation = 0.5,
            accSh = accSh,
        )
        for (i in accSh.indices) {
            assertEquals("accSh[$i]", expectedAcc[i], accSh[i], 0.0)
        }
    }

    @Test
    fun evalBatchMatchesEvalDirectionWithGlowDisabled() {
        val dirs = precompute(sampleDirections())
        val baseSky = Env.DEFAULT_SKY
        val baseState = Env.skyState(baseSky)

        // Twilight: sun still up with a continuous glow factor in (0, 1) keeps the
        // haze-glow lobe active, scaled by the factor (horizon sun, DynamicSHTest).
        val twilightPrepared = EepAtmosphereEvaluator.PreparedSky().apply {
            prepare(
                baseSky,
                SkyState(
                    sunDirection = baseState.sunDirection,
                    moonDirection = baseState.moonDirection,
                    sunUp = true,
                    moonUp = baseState.moonUp,
                    lightDirection = baseState.lightDirection,
                    lightDiffuse = baseState.lightDiffuse,
                    sunMoonGlowFactor = 0.5,
                    sunDiffuse = baseState.sunDiffuse,
                    sunAmbient = baseState.sunAmbient,
                    moonDiffuse = baseState.moonDiffuse,
                    moonAmbient = baseState.moonAmbient,
                ),
            )
        }
        assertTrue("twilight sun-up glow factor 0.5 must keep glowActive=true", twilightPrepared.glowActive)

        val glowDisabledCases = listOf(
            // Case 1: night (sun down) -> glowActive = false, constantHazeGlow = 0f,
            // even with a positive moon glow factor.
            baseSky to SkyState(
                sunDirection = baseState.sunDirection,
                moonDirection = baseState.moonDirection,
                sunUp = false,
                moonUp = baseState.moonUp,
                lightDirection = baseState.lightDirection,
                lightDiffuse = baseState.lightDiffuse,
                sunMoonGlowFactor = 0.5,
                sunDiffuse = baseState.sunDiffuse,
                sunAmbient = baseState.sunAmbient,
                moonDiffuse = baseState.moonDiffuse,
                moonAmbient = baseState.moonAmbient,
            ),
            // Case 2: sun up with glow[0] <= 0.0 -> glowActive = false, constantHazeGlow > 0f.
            skyWith(glow = doubleArrayOf(0.0, 0.0, -0.5)) to baseState,
        )

        for ((caseIdx, pair) in glowDisabledCases.withIndex()) {
            val (sky, state) = pair
            val prepared = EepAtmosphereEvaluator.PreparedSky().apply { prepare(sky, state) }
            assertFalse("case $caseIdx expected glowActive=false", prepared.glowActive)

            val rgbOut = FloatArray(dirs.dirs.size * 3)
            EepAtmosphereEvaluator.evalBatchToFloatRgb(
                prepared = prepared,
                relNormX = dirs.relNormX,
                relNormY = dirs.relNormY,
                relNormZ = dirs.relNormZ,
                relLenScale = dirs.relLenScale,
                groundScale = dirs.groundScale,
                sunLutIdx = dirs.sunLutIdx,
                count = dirs.dirs.size,
                dstFloatRgb = rgbOut,
            )

            val accSh = DoubleArray(DynamicSH.SH_COEFFS)
            EepAtmosphereEvaluator.evalBatchAccumulateSh(
                prepared = prepared,
                relNormX = dirs.relNormX,
                relNormY = dirs.relNormY,
                relNormZ = dirs.relNormZ,
                relLenScale = dirs.relLenScale,
                groundScale = dirs.groundScale,
                sunLutIdx = dirs.sunLutIdx,
                basisTable = dirs.basisTable,
                count = dirs.dirs.size,
                saturation = 1.0,
                accSh = accSh,
            )

            val refRgb = DoubleArray(3)
            val expectedAccSh = DoubleArray(DynamicSH.SH_COEFFS)
            for (i in dirs.dirs.indices) {
                val d = dirs.dirs[i]
                EepAtmosphereEvaluator.evalDirection(
                    prepared = prepared,
                    dx = d[0],
                    dy = d[1],
                    dz = d[2],
                    applyGroundAttenuation = true,
                    outRgb = refRgb,
                )
                for (c in 0 until 3) {
                    val actual = rgbOut[i * 3 + c].toDouble()
                    val tol = maxOf(refRgb[c] * 0.02, 0.004)
                    assertEquals("case $caseIdx dir $i ch $c", refRgb[c], actual, tol)
                }
                val r = rgbOut[i * 3].toDouble()
                val g = rgbOut[i * 3 + 1].toDouble()
                val b = rgbOut[i * 3 + 2].toDouble()
                val y = dirs.basisTable[i]
                for (lm in 0 until 9) {
                    val base = lm * 3
                    expectedAccSh[base] += y[lm] * r
                    expectedAccSh[base + 1] += y[lm] * g
                    expectedAccSh[base + 2] += y[lm] * b
                }
            }
            for (k in accSh.indices) {
                assertEquals("case $caseIdx accSh[$k]", expectedAccSh[k], accSh[k], 1e-12)
            }
        }
    }

    @Test
    fun evalBatchAccumulateShAppliesRec709DesaturationWhenSaturationBelowOne() {
        val dirs = precompute(sampleDirections())
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val prepared = EepAtmosphereEvaluator.PreparedSky().apply { prepare(sky, state) }
        assertTrue("default noon sky should have glowActive=true", prepared.glowActive)

        val rgbOut = FloatArray(dirs.dirs.size * 3)
        EepAtmosphereEvaluator.evalBatchToFloatRgb(
            prepared = prepared,
            relNormX = dirs.relNormX,
            relNormY = dirs.relNormY,
            relNormZ = dirs.relNormZ,
            relLenScale = dirs.relLenScale,
            groundScale = dirs.groundScale,
            sunLutIdx = dirs.sunLutIdx,
            count = dirs.dirs.size,
            dstFloatRgb = rgbOut,
        )

        for (saturation in doubleArrayOf(0.0, 0.35, 1.0)) {
            val accSh = DoubleArray(DynamicSH.SH_COEFFS)
            EepAtmosphereEvaluator.evalBatchAccumulateSh(
                prepared = prepared,
                relNormX = dirs.relNormX,
                relNormY = dirs.relNormY,
                relNormZ = dirs.relNormZ,
                relLenScale = dirs.relLenScale,
                groundScale = dirs.groundScale,
                sunLutIdx = dirs.sunLutIdx,
                basisTable = dirs.basisTable,
                count = dirs.dirs.size,
                saturation = saturation,
                accSh = accSh,
            )

            val expectedAcc = DoubleArray(DynamicSH.SH_COEFFS)
            for (i in dirs.dirs.indices) {
                var r = rgbOut[i * 3].toDouble()
                var g = rgbOut[i * 3 + 1].toDouble()
                var b = rgbOut[i * 3 + 2].toDouble()
                if (saturation < 1.0) {
                    val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
                    r = lum + (r - lum) * saturation
                    g = lum + (g - lum) * saturation
                    b = lum + (b - lum) * saturation
                }
                val y = dirs.basisTable[i]
                for (lm in 0 until 9) {
                    val base = lm * 3
                    expectedAcc[base] += y[lm] * r
                    expectedAcc[base + 1] += y[lm] * g
                    expectedAcc[base + 2] += y[lm] * b
                }
            }

            for (k in accSh.indices) {
                assertEquals("sat=$saturation accSh[$k]", expectedAcc[k], accSh[k], 1e-12)
            }
            if (saturation == 0.0) {
                // Fully desaturated SH has identical R, G, and B channels in every band.
                for (lm in 0 until 9) {
                    val base = lm * 3
                    assertEquals("L$lm R==G", accSh[base], accSh[base + 1], 1e-12)
                    assertEquals("L$lm G==B", accSh[base + 1], accSh[base + 2], 1e-12)
                }
            }
        }
    }

    @Test
    fun evalBatchHandlesOutOfRangeLutIndicesWithoutIndexErrors() {
        val sky = skyWith(densityMultiplier = 100.0)
        val state = Env.skyState(sky)
        val prepared = EepAtmosphereEvaluator.PreparedSky().apply { prepare(sky, state) }
        assertTrue("expected glowActive=true to exercise glowLut clamping", prepared.glowActive)

        // Construct extreme directions so:
        // - sample 0: huge positive relLenScale -> idxR/G/B >= EXP_LUT_STEPS (t4 = 0f), lightDot > 1 -> gIdx <= 0
        // - sample 1: huge negative relLenScale -> idxR/G/B >= EXP_LUT_STEPS (t4 = 0f), lightDot < -1 -> gIdx > GLOW_LUT_LAST
        val relNormX = floatArrayOf(prepared.lightX * 2f, -prepared.lightX * 5f)
        val relNormY = floatArrayOf(prepared.lightY * 2f, -prepared.lightY * 5f)
        val relNormZ = floatArrayOf(prepared.lightZ * 2f, -prepared.lightZ * 5f)
        val relLenScale = floatArrayOf(1e6f, -1e6f)
        val groundScale = floatArrayOf(1f, EepAtmosphereEvaluator.GROUND_FRACTION.toFloat())
        val sunLutIdx = intArrayOf(255, 0)
        val basisTable = Array(2) { DoubleArray(9) { 1.0 } }

        val rgbOut = FloatArray(6)
        EepAtmosphereEvaluator.evalBatchToFloatRgb(
            prepared = prepared,
            relNormX = relNormX,
            relNormY = relNormY,
            relNormZ = relNormZ,
            relLenScale = relLenScale,
            groundScale = groundScale,
            sunLutIdx = sunLutIdx,
            count = 2,
            dstFloatRgb = rgbOut,
        )

        val accSh = DoubleArray(DynamicSH.SH_COEFFS)
        EepAtmosphereEvaluator.evalBatchAccumulateSh(
            prepared = prepared,
            relNormX = relNormX,
            relNormY = relNormY,
            relNormZ = relNormZ,
            relLenScale = relLenScale,
            groundScale = groundScale,
            sunLutIdx = sunLutIdx,
            basisTable = basisTable,
            count = 2,
            saturation = 0.5,
            accSh = accSh,
        )

        for (i in rgbOut.indices) {
            assertTrue("rgbOut[$i] must be finite: ${rgbOut[i]}", rgbOut[i].isFinite())
            assertTrue(
                "rgbOut[$i] must be in [0, MAX_HDR_RADIANCE]: ${rgbOut[i]}",
                rgbOut[i] >= 0f && rgbOut[i] <= EepAtmosphereEvaluator.MAX_HDR_RADIANCE.toFloat(),
            )
        }
        for (i in accSh.indices) {
            assertTrue("accSh[$i] must be finite: ${accSh[i]}", accSh[i].isFinite())
        }
    }
}
