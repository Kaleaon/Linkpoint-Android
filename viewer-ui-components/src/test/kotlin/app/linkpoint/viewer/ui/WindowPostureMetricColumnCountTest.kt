package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WindowPostureMetricColumnCountTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shouldUseCompactScriptConsoleUnifiedScroll_triggersOnCompactHeightOrLargeFontScale() {
        assertFalse(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 600.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 600.dp, effectiveFontScale = 1.49f))
        assertTrue(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 600.dp, effectiveFontScale = 1.5f))
        assertTrue(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 800.dp, effectiveFontScale = 2.0f))
        assertTrue(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 320.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldUseCompactScriptConsoleUnifiedScroll(availableHeight = 600.dp, effectiveFontScale = Float.NaN))
    }

    @Test
    fun resolveAdaptiveMetricColumnCount_stepsDownAcrossWidthAndFontScaleBreakpoints() {
        // Wide enough (>= 360dp) and font scale < 1.3f stays at 3 columns.
        assertEquals(3, resolveAdaptiveMetricColumnCount(containerWidth = 360.dp, effectiveFontScale = 1.0f))
        assertEquals(3, resolveAdaptiveMetricColumnCount(containerWidth = 420.dp, effectiveFontScale = 1.29f))

        // At 1.3f..1.59f or narrower widths (240dp..359dp), steps down cleanly to 2 columns.
        assertEquals(2, resolveAdaptiveMetricColumnCount(containerWidth = 360.dp, effectiveFontScale = 1.3f))
        assertEquals(2, resolveAdaptiveMetricColumnCount(containerWidth = 420.dp, effectiveFontScale = 1.5f))
        assertEquals(2, resolveAdaptiveMetricColumnCount(containerWidth = 359.dp, effectiveFontScale = 1.0f))
        assertEquals(2, resolveAdaptiveMetricColumnCount(containerWidth = 240.dp, effectiveFontScale = 1.0f))
        assertEquals(2, resolveAdaptiveMetricColumnCount(containerWidth = 320.dp, effectiveFontScale = 1.59f))

        // Below 240dp or at >= 1.6f font scale, collapses to 1 column.
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = 239.dp, effectiveFontScale = 1.0f))
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = 320.dp, effectiveFontScale = 1.6f))
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = 320.dp, effectiveFontScale = 2.0f))
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = 480.dp, effectiveFontScale = 1.6f))

        // Degenerate/non-finite inputs are handled safely.
        assertEquals(3, resolveAdaptiveMetricColumnCount(containerWidth = 360.dp, effectiveFontScale = Float.NaN))
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = (-10).dp, effectiveFontScale = 1.0f))
        assertEquals(1, resolveAdaptiveMetricColumnCount(containerWidth = Dp.Unspecified, effectiveFontScale = 1.0f))
    }
}
