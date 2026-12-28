package app.linkpoint.viewer.world.gles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

class GlesPostBloomAgxLookTest {
    @Test
    fun postBloomAgxLookComputesLumaAfterSlopeAndPowerAcrossEs3AndEs2() {
        for (useEs3 in listOf(true, false)) {
            val q = if (useEs3) "highp" else "HIGHP"
            val dialectLabel = if (useEs3) "ES3" else "ES2"
            val lines = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3)
                .fragmentSource
                .lines()
                .map { it.trim() }

            val look1Start = lines.indexOfFirst { it == "if (look == 1) {" }
            val look2Start = lines.indexOfFirst { it == "} else if (look == 2) {" }
            val outsetLine = lines.indexOfFirst { it == "v = clamp(agxOutset * v, 0.0, 1.0);" }
            assertTrue(
                "POST_BLOOM $dialectLabel must define look == 1 and look == 2 before agxOutset clamp",
                look1Start >= 0 && look2Start > look1Start && outsetLine > look2Start,
            )

            val look1Lines = lines.subList(look1Start, look2Start)
            val look1PowIdx = look1Lines.indexOfFirst { it == "v = pow(max(v, vec3(0.0)), vec3(1.35));" }
            val look1LumaIdx = look1Lines.indexOfFirst { it == "$q float luma = dot(v, lw);" }
            val look1SatIdx = look1Lines.indexOfFirst { it == "v = vec3(luma) + 1.4 * (v - vec3(luma));" }
            assertTrue(
                "POST_BLOOM $dialectLabel AgX Punchy (look == 1) must apply pow before luma and saturation",
                look1PowIdx >= 0 && look1LumaIdx > look1PowIdx && look1SatIdx > look1LumaIdx,
            )

            val look2Lines = lines.subList(look2Start, outsetLine)
            val look2PowIdx = look2Lines.indexOfFirst {
                it == "v = pow(max(v * vec3(1.0, 0.9, 0.5), vec3(0.0)), vec3(0.8));"
            }
            val look2LumaIdx = look2Lines.indexOfFirst { it == "$q float luma = dot(v, lw);" }
            val look2SatIdx = look2Lines.indexOfFirst { it == "v = vec3(luma) + 0.8 * (v - vec3(luma));" }
            assertTrue(
                "POST_BLOOM $dialectLabel AgX Golden (look == 2) must apply slope/pow before luma and saturation",
                look2PowIdx >= 0 && look2LumaIdx > look2PowIdx && look2SatIdx > look2LumaIdx,
            )
        }
    }

    @Test
    fun agxTonePostPowerLumaPreservesPunchyNeutralGrayAndAvoidsGoldenPreSlopeBias() {
        val lw = doubleArrayOf(0.2126, 0.7152, 0.0722)
        val agxInsetCols = arrayOf(
            doubleArrayOf(0.842479062253094, 0.0423282422610123, 0.0423756549057051),
            doubleArrayOf(0.0784335999999992, 0.878468636469772, 0.0784336),
            doubleArrayOf(0.0792237451477643, 0.0791661274605434, 0.879142973793104),
        )
        val agxOutsetCols = arrayOf(
            doubleArrayOf(1.19687900512017, -0.0528968517574562, -0.0529716355144438),
            doubleArrayOf(-0.0980208811401368, 1.15190312990417, -0.0980434501171241),
            doubleArrayOf(-0.0990297440797205, -0.0989611768448433, 1.15107367264116),
        )

        fun mulMat3(cols: Array<DoubleArray>, v: DoubleArray): DoubleArray = doubleArrayOf(
            cols[0][0] * v[0] + cols[1][0] * v[1] + cols[2][0] * v[2],
            cols[0][1] * v[0] + cols[1][1] * v[1] + cols[2][1] * v[2],
            cols[0][2] * v[0] + cols[1][2] * v[1] + cols[2][2] * v[2],
        )

        fun dotLuma(v: DoubleArray): Double = v[0] * lw[0] + v[1] * lw[1] + v[2] * lw[2]

        fun agxCurve(input: DoubleArray): DoubleArray {
            val minEv = -12.47393
            val maxEv = 4.026069
            val clampedInput = DoubleArray(3) { maxOf(input[it], 0.0) }
            val inset = mulMat3(agxInsetCols, clampedInput)
            return DoubleArray(3) { i ->
                val v = maxOf(inset[i], 1e-4)
                val ev = (ln(v) / ln(2.0)).coerceIn(minEv, maxEv)
                val t = (ev - minEv) / (maxEv - minEv)
                val x2 = t * t
                val x4 = x2 * x2
                15.5 * x4 * x2 -
                    40.14 * x4 * t +
                    31.96 * x4 -
                    6.868 * x2 * t +
                    0.4298 * x2 +
                    0.1191 * t -
                    0.00232
            }
        }

        fun finishAgx(graded: DoubleArray): DoubleArray {
            val outset = mulMat3(agxOutsetCols, graded)
            return DoubleArray(3) { i ->
                val c = outset[i].coerceIn(0.0, 1.0)
                Math.pow(c, 2.2)
            }
        }

        fun applyLook(base: DoubleArray, look: Int, lumaAfterPow: Boolean): Pair<DoubleArray, Double> {
            val slope = if (look == 2) doubleArrayOf(1.0, 0.9, 0.5) else doubleArrayOf(1.0, 1.0, 1.0)
            val power = if (look == 2) 0.8 else 1.35
            val sat = if (look == 2) 0.8 else 1.4
            val prePowLuma = dotLuma(base)
            val powered = DoubleArray(3) { i ->
                Math.pow(maxOf(base[i] * slope[i], 0.0), power)
            }
            val luma = if (lumaAfterPow) dotLuma(powered) else prePowLuma
            val saturated = DoubleArray(3) { i -> luma + sat * (powered[i] - luma) }
            return saturated to dotLuma(powered)
        }

        val gray18 = doubleArrayOf(0.18, 0.18, 0.18)
        val grayBase = agxCurve(gray18)

        // AgX Punchy (look == 1): 18% neutral gray must preserve graded neutral luminance (~0.1252 linear),
        // rather than darkening by ~22.8% to ~0.0966 from pre-power luma.
        val (punchyPostPow, punchyExpectedLuma) = applyLook(grayBase, look = 1, lumaAfterPow = true)
        val (punchyPrePow, _) = applyLook(grayBase, look = 1, lumaAfterPow = false)
        assertEquals(punchyExpectedLuma, dotLuma(punchyPostPow), 1e-6)
        val punchyLinear = finishAgx(punchyPostPow)
        val buggyPunchyLinear = finishAgx(punchyPrePow)
        assertEquals(0.1252, dotLuma(punchyLinear), 5e-4)
        assertEquals(0.0966, dotLuma(buggyPunchyLinear), 5e-4)
        assertEquals(punchyLinear[0], punchyLinear[1], 1e-4)
        assertEquals(punchyLinear[1], punchyLinear[2], 1e-4)

        // AgX Golden (look == 2): saturation must preserve post-slope/post-power luminance rather than
        // pulling luminance toward pre-slope values on neutral 18% gray and white.
        for (sample in listOf(gray18, doubleArrayOf(1.0, 1.0, 1.0))) {
            val base = agxCurve(sample)
            val (goldenPostPow, goldenExpectedLuma) = applyLook(base, look = 2, lumaAfterPow = true)
            val (goldenPrePow, _) = applyLook(base, look = 2, lumaAfterPow = false)
            assertEquals(goldenExpectedLuma, dotLuma(goldenPostPow), 1e-6)
            assertTrue(
                "Pre-slope luma must differ from post-slope/post-power luminance for AgX Golden",
                abs(dotLuma(goldenPrePow) - goldenExpectedLuma) > 1e-3,
            )
            val goldenLinear = finishAgx(goldenPostPow)
            val buggyGoldenLinear = finishAgx(goldenPrePow)
            assertTrue(
                "Post-power luma must eliminate pre-slope linear luminance bias under AgX Golden",
                abs(dotLuma(goldenLinear) - dotLuma(buggyGoldenLinear)) / dotLuma(goldenLinear) > 0.015,
            )
        }
    }
}
