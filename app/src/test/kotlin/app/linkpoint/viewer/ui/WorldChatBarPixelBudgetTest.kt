package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class WorldChatBarPixelBudgetTest {

    @Test
    fun nonCompactBudgetAccountsForEachIndependentlyRoundedScaledButton() {
        val density = 1.5f
        val availablePixels = 1063
        val availableWidth = (availablePixels / density).dp
        val targetSize = 67.2.dp
        val buttonCount = 7
        val gap = 2.dp
        val inlineChrome = 48.dp
        // Mirrors Compose's separately rounded child widths, spacing, and each padding edge.
        val occupiedPixels = (targetSize.value * density).roundToInt() * buttonCount +
            (gap.value * density).roundToInt() * buttonCount +
            (4f * density).roundToInt() * 4 +
            (inlineChrome.value * density).roundToInt()
        assertEquals(239, availablePixels - occupiedPixels)
        assertTrue((availablePixels - occupiedPixels) / density < 160f)

        assertFalse(
            "Ideal dp-only arithmetic incorrectly permits the non-compact row",
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = availableWidth,
                targetSize = targetSize,
                buttonCount = buttonCount,
                itemSpacing = gap,
                inlineChromeWidth = inlineChrome,
            ),
        )
        val remaining = computeNonCompactChatBarRemainingInputWidthDp(
            availableWidth = availableWidth,
            targetSize = targetSize,
            buttonCount = buttonCount,
            itemSpacing = gap,
            inlineChromeWidth = inlineChrome,
            layoutDensity = density,
        )
        assertEquals(239f / density, remaining.value, 0.001f)
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = availableWidth,
                targetSize = targetSize,
                buttonCount = buttonCount,
                itemSpacing = gap,
                inlineChromeWidth = inlineChrome,
                layoutDensity = density,
            ),
        )
        assertFalse(
            "Exactly 240 input pixels equal 160dp and need no compact fallback",
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = ((availablePixels + 1) / density).dp,
                targetSize = targetSize,
                buttonCount = buttonCount,
                itemSpacing = gap,
                inlineChromeWidth = inlineChrome,
                layoutDensity = density,
            ),
        )
    }

    @Test
    fun singleRowCompactAlsoReservesRoundedPaddingAndGaps() {
        val density = 1.25f
        val targetSize = 67.2.dp
        val width = (465f / density).dp
        // 3 buttons at 84px, 3 gaps at 3px, and 2 horizontal padding edges at 3px.
        assertEquals(198, 465 - (3 * 84 + 3 * 3 + 2 * 3))
        assertFalse(
            "Ideal dp-only arithmetic incorrectly permits one compact row",
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = width,
                targetSize = targetSize,
                stackedChipWidth = targetSize,
            ),
        )
        assertTrue(
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = width,
                targetSize = targetSize,
                stackedChipWidth = targetSize,
                layoutDensity = density,
            ),
        )
        assertFalse(
            "Exactly 200 input pixels equal 160dp",
            shouldUseTwoRowCompactChatBarLayout(
                availableWidth = (467f / density).dp,
                targetSize = targetSize,
                stackedChipWidth = targetSize,
                layoutDensity = density,
            ),
        )
    }

    @Test
    fun nonFiniteMeasurementsPreserveSafeFallbacksAtRealDensity() {
        assertFalse(shouldUseCompactChatBarForWidthBudget(Dp.Unspecified, 48.dp, layoutDensity = 1.5f))
        assertFalse(shouldUseTwoRowCompactChatBarLayout(Dp.Unspecified, 48.dp, 48.dp, layoutDensity = 1.5f))
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 500.dp,
                targetSize = Dp.Unspecified,
                inlineChromeWidth = Dp.Infinity,
                layoutDensity = 1.5f,
            ),
        )
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 500.dp,
                targetSize = Dp.Infinity,
                buttonCount = 1,
                layoutDensity = 1.5f,
            ),
        )
        assertEquals(
            computeNonCompactChatBarMinWidthDp(48.dp, layoutDensity = 1.5f),
            computeNonCompactChatBarMinWidthDp(Dp.Unspecified, rangeButtonWidth = Dp.Unspecified, layoutDensity = 1.5f),
        )
        assertEquals(
            computeNonCompactChatBarMinWidthDp(48.dp),
            computeNonCompactChatBarMinWidthDp(48.dp, layoutDensity = Float.NaN),
        )
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 500.dp,
                targetSize = 1_000_000_000.dp,
                layoutDensity = 1.5f,
            ),
        )
    }
}
