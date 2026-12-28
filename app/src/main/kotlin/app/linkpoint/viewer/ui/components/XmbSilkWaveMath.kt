package app.linkpoint.viewer.ui.components

import kotlin.math.PI
import kotlin.math.sin

internal object XmbSilkWaveMath {
    const val RIBBON_COUNT: Int = 3
    const val STEPS: Int = 36
    const val SAMPLE_COUNT: Int = STEPS + 1
    val RIBBON_Y_CENTER_FRACS: FloatArray = floatArrayOf(0.32f, 0.46f, 0.60f)
    val RIBBON_FREQS: FloatArray = floatArrayOf(1.0f, 1.35f, 0.78f)

    fun topEdgeY(
        t: Float,
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
    ): Float {
        val baseY = height * yCenterFrac
        val wave = sin(t * PI * 2.0 * freq + phase + ribbonIndex * 1.4).toFloat() * (height * 0.045f)
        return baseY + wave
    }

    fun bottomEdgeY(
        t: Float,
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
    ): Float {
        val baseY = height * yCenterFrac
        val bandHeight = height * (0.09f + ribbonIndex * 0.02f)
        val wave = sin(t * PI * 2.0 * freq + phase + ribbonIndex * 1.4 + 0.9f).toFloat() * (height * 0.045f)
        return baseY + wave + bandHeight
    }

    fun sampleTopEdgeYs(
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
        outTopY: FloatArray,
    ) {
        require(outTopY.size >= SAMPLE_COUNT) {
            "Expected outTopY size >= $SAMPLE_COUNT, got ${outTopY.size}"
        }
        for (i in 0..STEPS) {
            val t = i.toFloat() / STEPS
            outTopY[i] = topEdgeY(
                t = t,
                height = height,
                yCenterFrac = yCenterFrac,
                freq = freq,
                phase = phase,
                ribbonIndex = ribbonIndex,
            )
        }
    }
}
