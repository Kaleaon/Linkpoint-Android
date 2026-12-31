package app.linkpoint.viewer.ui.components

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
}
