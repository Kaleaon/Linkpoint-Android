package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldChatBarWidthBudgetTest {
    @Test
    fun countsEveryVisibleNonCompactControlIncludingEmoji() {
        // History, range, emoji, translate, roleplay, send; voice and recall are conditional.
        assertEquals(6, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = false, showHistoryRecallTrigger = false))
        assertEquals(7, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = true, showHistoryRecallTrigger = false))
        assertEquals(7, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = false, showHistoryRecallTrigger = true))
        assertEquals(8, computeNonCompactChatBarButtonCount(speechRecognitionAvailable = true, showHistoryRecallTrigger = true))
    }

    @Test
    fun sevenButtonsNeedCompactAt560DpButFitAt620DpBeforeScaling() {
        // Use the standard 4dp gap and 44dp estimated channel badge + 6dp compact spacing.
        val fixedChrome = 50.dp
        assertEquals(
            590.dp,
            computeNonCompactChatBarMinWidthDp(targetSize = 48.dp, itemSpacing = 4.dp, inlineChromeWidth = fixedChrome),
        )
        assertEquals(
            130.dp,
            computeNonCompactChatBarRemainingInputWidthDp(
                availableWidth = 560.dp,
                targetSize = 48.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 560.dp,
                targetSize = 48.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        assertFalse(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 620.dp,
                targetSize = 48.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        for (scaledTarget in listOf(60.dp, 67.2.dp)) {
            assertTrue(
                shouldUseCompactChatBarForWidthBudget(
                    availableWidth = 620.dp,
                    targetSize = scaledTarget,
                    itemSpacing = 4.dp,
                    inlineChromeWidth = fixedChrome,
                ),
            )
        }
    }

    @Test
    fun unspecifiedMeasurementsFallBackInsteadOfPoisoningBudget() {
        val fixedChrome = 50.dp
        // Unspecified/NaN target resolves to the 48dp minimum touch target, so the
        // budget matches the measured 48dp case instead of turning NaN.
        assertEquals(
            590.dp,
            computeNonCompactChatBarMinWidthDp(
                targetSize = Dp.Unspecified,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        assertEquals(
            590.dp,
            computeNonCompactChatBarMinWidthDp(
                targetSize = Float.NaN.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        // Unspecified spacing/chrome contribute zero rather than NaN:
        // 8 outer + 336 buttons + 0 gaps + 8 input-row + 0 chrome + 160 input.
        assertEquals(
            512.dp,
            computeNonCompactChatBarMinWidthDp(
                targetSize = 48.dp,
                itemSpacing = Dp.Unspecified,
                inlineChromeWidth = Dp.Unspecified,
            ),
        )
        // Compact fallback still engages at 560dp and releases at 620dp when the
        // target measurement is missing.
        assertTrue(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 560.dp,
                targetSize = Dp.Unspecified,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        assertFalse(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = 620.dp,
                targetSize = Float.NaN.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        // Unknown available width never forces compact.
        assertFalse(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = Dp.Unspecified,
                targetSize = 48.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
        assertFalse(
            shouldUseCompactChatBarForWidthBudget(
                availableWidth = Float.NaN.dp,
                targetSize = 48.dp,
                itemSpacing = 4.dp,
                inlineChromeWidth = fixedChrome,
            ),
        )
    }

    @Test
    fun allEightButtonsCanRemainInlineOnAFullWidthTablet() {
        val buttonCount = computeNonCompactChatBarButtonCount(speechRecognitionAvailable = true, showHistoryRecallTrigger = true)
        for ((available, target) in listOf(680.dp to 48.dp, 850.dp to 60.dp, 952.dp to 67.2.dp)) {
            assertFalse(
                shouldUseCompactChatBarForWidthBudget(
                    availableWidth = available,
                    targetSize = target,
                    buttonCount = buttonCount,
                    itemSpacing = 4.dp,
                    inlineChromeWidth = 50.dp,
                ),
            )
        }
    }
}
