package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdaptiveKeyValueRowLogicTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shouldStackAdaptiveKeyValueRow_stacksAtOrAboveThreshold() {
        assertFalse(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 1.0f))
        assertFalse(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 1.49f))
        assertTrue(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 1.5f))
        assertTrue(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 2.0f))
    }

    @Test
    fun shouldStackAdaptiveKeyValueRow_respectsCustomThresholdAndNonFiniteScale() {
        assertFalse(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 1.29f, stackFontScaleThreshold = 1.3f))
        assertTrue(shouldStackAdaptiveKeyValueRow(effectiveFontScale = 1.3f, stackFontScaleThreshold = 1.3f))
        assertFalse(shouldStackAdaptiveKeyValueRow(effectiveFontScale = Float.NaN))
    }

    @Test
    fun shouldStackAdaptiveKeyValueRow_stacksBelowCompactWidthThreshold() {
        assertTrue(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 259.dp,
                stackWidthThreshold = 260.dp,
            ),
        )
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 260.dp,
                stackWidthThreshold = 260.dp,
            ),
        )
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 360.dp,
                stackWidthThreshold = 260.dp,
            ),
        )
    }

    @Test
    fun shouldStackAdaptiveKeyValueRow_ignoresUnspecifiedOrNonPositiveWidthThreshold() {
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 200.dp,
                stackWidthThreshold = null,
            ),
        )
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 200.dp,
                stackWidthThreshold = Dp.Unspecified,
            ),
        )
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = 200.dp,
                stackWidthThreshold = 0.dp,
            ),
        )
        assertFalse(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.0f,
                availableWidth = Dp.Unspecified,
                stackWidthThreshold = 260.dp,
            ),
        )
        assertTrue(
            shouldStackAdaptiveKeyValueRow(
                effectiveFontScale = 1.5f,
                availableWidth = 400.dp,
                stackWidthThreshold = 260.dp,
            ),
        )
    }
}
