package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.math.roundToInt

class VisualParamsHeightMetricsTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun `empty visualParams falls back to default avatar height`() {
        val metrics = VisualParams.computeHeightMetrics(ByteArray(0))
        assertEquals(VisualParams.DEFAULT_AVATAR_SIZE.z, metrics.heightMeters, 0.0001f)
        assertEquals("1.75 m", metrics.formatMetric())
        assertEquals(5, metrics.feet)
        assertEquals(9, metrics.inches)
        assertEquals("5' 9\"", metrics.formatImperial())
        assertTrue(metrics.headToBodyRatio in 7.0f..8.0f)
    }

    @Test
    fun `dragging height leg torso neck and head size updates metrics`() {
        val base = VisualParams.defaultParams()
        val baseMetrics = VisualParams.computeHeightMetrics(base)

        val taller = base.copyOf().apply {
            this[VisualParams.IDX_HEIGHT] = (0.85f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_LEG_LENGTH] = (0.80f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_TORSO_LENGTH] = (0.75f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_NECK_LENGTH] = (0.70f * 255f).roundToInt().toByte()
        }
        val tallerMetrics = VisualParams.computeHeightMetrics(taller)
        assertTrue(tallerMetrics.heightMeters > baseMetrics.heightMeters)
        assertTrue(tallerMetrics.headToBodyRatio > baseMetrics.headToBodyRatio)

        val largerHead = base.copyOf().apply {
            this[VisualParams.IDX_HEAD_SIZE] = (0.95f * 255f).roundToInt().toByte()
        }
        val largerHeadMetrics = VisualParams.computeHeightMetrics(largerHead)
        assertTrue(largerHeadMetrics.headHeightMeters > baseMetrics.headHeightMeters)
        assertTrue(largerHeadMetrics.headToBodyRatio < baseMetrics.headToBodyRatio)
    }

    @Test
    fun `imperial conversion rolls 12 inches cleanly into next foot`() {
        // Find a visualParams height near 1.829m (72.00 inches = 6' 0")
        val params = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = (0.60f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_LEG_LENGTH] = (0.50f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_TORSO_LENGTH] = (0.50f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_NECK_LENGTH] = (0.50f * 255f).roundToInt().toByte()
            this[VisualParams.IDX_HEAD_SIZE] = (0.50f * 255f).roundToInt().toByte()
        }
        val metrics = VisualParams.computeHeightMetrics(params)
        assertTrue("Inches must always be in 0..11, was ${metrics.inches}", metrics.inches in 0..11)
        assertEquals(6, metrics.feet)
        assertEquals(0, metrics.inches)
        assertEquals("6' 0\"", metrics.formatImperial())
    }

    @Test
    fun `formatHeightDeltaCm formats positive negative and zero deltas`() {
        assertEquals("+4 cm", VisualParams.formatHeightDeltaCm(1.74f, 1.78f))
        assertEquals("-3 cm", VisualParams.formatHeightDeltaCm(1.78f, 1.75f))
        assertEquals("0 cm", VisualParams.formatHeightDeltaCm(1.78f, 1.78f))
    }

    @Test
    fun `HEIGHT_AFFECTING_PARAM_IDS includes all five height calibration sliders`() {
        assertEquals(setOf(33, 692, 38, 756, 682), VisualParams.HEIGHT_AFFECTING_PARAM_IDS)
    }
}
