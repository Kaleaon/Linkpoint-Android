package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RuleAndRailHeaderBudgetLineHeightTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveRuleAndRailHeaderHeights_scaleWithLargeTypeLineHeight() {
        // Large Type (22.dp labelSmall line height) budgets 2 * 22dp * fontScale for the 2-line wordmark.
        for ((scale, expectedUnmergedBase, expectedUnmergedMin) in listOf(
            Triple(1.0f, 60.dp, 52.dp),
            Triple(1.5f, 82.dp, 74.dp),
            Triple(2.0f, 104.dp, 96.dp),
        )) {
            assertEquals(
                expectedUnmergedBase,
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = false,
                    fontScale = scale,
                    labelLineHeight = 22.dp,
                ),
            )
            assertEquals(
                expectedUnmergedMin,
                resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = false,
                    fontScale = scale,
                    labelLineHeight = 22.dp,
                ),
            )
            assertEquals(
                SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedBase,
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = true,
                    fontScale = scale,
                    labelLineHeight = 22.dp,
                ),
            )
            assertEquals(
                SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedMin,
                resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = true,
                    fontScale = scale,
                    labelLineHeight = 22.dp,
                ),
            )
        }
    }

    @Test
    fun resolveRuleAndRailHeaderHeights_sanitizeInvalidLineHeightInputs() {
        // Non-positive, unspecified, infinite, or NaN labelLineHeight inputs fall back to 16.dp.
        for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
            assertEquals(
                64.dp,
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = false,
                    fontScale = 1.5f,
                    labelLineHeight = invalidLineHeight,
                ),
            )
            assertEquals(
                56.dp,
                resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = false,
                    fontScale = 1.5f,
                    labelLineHeight = invalidLineHeight,
                ),
            )
            assertEquals(
                112.dp,
                resolveRuleAndRailBaseHeaderHeight(
                    mergeHeaderIntoRail = true,
                    fontScale = 1.5f,
                    labelLineHeight = invalidLineHeight,
                ),
            )
            assertEquals(
                104.dp,
                resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = true,
                    fontScale = 1.5f,
                    labelLineHeight = invalidLineHeight,
                ),
            )
        }
    }
}
