package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AdaptiveEditorLineBoundsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun portraitPhoneWithClosedImeAndStandardFontPreservesStandardBounds() {
        val bounds = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 640.dp,
            isImeVisible = false,
            effectiveFontScale = 1.0f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), bounds)
    }

    @Test
    fun tabletViewportWithClosedImePreservesStandardBounds() {
        val bounds = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 900.dp,
            isImeVisible = false,
            effectiveFontScale = 1.25f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), bounds)
    }

    @Test
    fun compactLandscapeHeightSwitchesToCompactBounds() {
        val bounds = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 360.dp,
            isImeVisible = false,
            effectiveFontScale = 1.0f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 3, maxLines = 6), bounds)
    }

    @Test
    fun exactCompactHeightThresholdBoundarySwitchesOnlyStrictlyBelowThreshold() {
        val below = resolveAdaptiveEditorLineBounds(
            windowHeightDp = (COMPACT_HEIGHT_MIN_DP - 1f).dp,
            isImeVisible = false,
            effectiveFontScale = 1.0f,
        )
        val atThreshold = resolveAdaptiveEditorLineBounds(
            windowHeightDp = COMPACT_HEIGHT_MIN_DP.dp,
            isImeVisible = false,
            effectiveFontScale = 1.0f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 3, maxLines = 6), below)
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), atThreshold)
    }

    @Test
    fun openImeOnPortraitPhoneSwitchesToCompactBounds() {
        val bounds = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 640.dp,
            isImeVisible = true,
            effectiveFontScale = 1.0f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 3, maxLines = 6), bounds)
    }

    @Test
    fun largeFontScaleAtOrAboveThresholdSwitchesToCompactBounds() {
        val justBelow = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 640.dp,
            isImeVisible = false,
            effectiveFontScale = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD - 0.01f,
        )
        val atThreshold = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 640.dp,
            isImeVisible = false,
            effectiveFontScale = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
        )
        val doubleScale = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 640.dp,
            isImeVisible = false,
            effectiveFontScale = 2.0f,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), justBelow)
        assertEquals(AdaptiveEditorLineBounds(minLines = 3, maxLines = 6), atThreshold)
        assertEquals(AdaptiveEditorLineBounds(minLines = 3, maxLines = 6), doubleScale)
    }

    @Test
    fun unspecifiedOrInfiniteHeightAndNonFiniteFontScaleDoNotTriggerCompactBoundsWhenImeClosed() {
        val unspecified = resolveAdaptiveEditorLineBounds(
            windowHeightDp = Dp.Unspecified,
            isImeVisible = false,
            effectiveFontScale = Float.NaN,
        )
        val infinite = resolveAdaptiveEditorLineBounds(
            windowHeightDp = Dp.Infinity,
            isImeVisible = false,
            effectiveFontScale = Float.POSITIVE_INFINITY,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), unspecified)
        assertEquals(AdaptiveEditorLineBounds(minLines = 7, maxLines = 14), infinite)
    }

    @Test
    fun degenerateLineArgumentsAreClampedToValidOrderedPositiveBounds() {
        val compact = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 360.dp,
            isImeVisible = true,
            compactMinLines = 0,
            compactMaxLines = -2,
        )
        val standard = resolveAdaptiveEditorLineBounds(
            windowHeightDp = 800.dp,
            isImeVisible = false,
            standardMinLines = 10,
            standardMaxLines = 4,
        )
        assertEquals(AdaptiveEditorLineBounds(minLines = 1, maxLines = 1), compact)
        assertEquals(AdaptiveEditorLineBounds(minLines = 10, maxLines = 10), standard)
    }
}
