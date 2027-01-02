package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RailHeaderBudgetLineHeightTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveStargateRailChromeBudget_scalesWithLargeTypeLineHeightAndSanitizesInvalidInputs() {
        // Large Type (24.dp labelLarge line height) scales the SGC header at 1.0x, 1.5x, and 2.0x.
        for ((scale, expectedUnmergedBase, expectedUnmergedMin) in listOf(
            Triple(1.0f, 44.dp, 24.dp),
            Triple(1.5f, 44.dp, 36.dp),
            Triple(2.0f, 48.dp, 48.dp),
        )) {
            val largeUnmerged = resolveStargateRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = scale,
                headerLabelLineHeight = 24.dp,
            )
            assertEquals(expectedUnmergedBase, largeUnmerged.baseHeaderHeight)
            assertEquals(expectedUnmergedMin, largeUnmerged.minHeaderHeight)

            val largeMerged = resolveStargateRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = scale,
                headerLabelLineHeight = 24.dp,
            )
            val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                STARGATE_RAIL_CHEVRON_STRIP_HEIGHT +
                expectedUnmergedMin
            assertEquals(expectedMergedHeader, largeMerged.baseHeaderHeight)
            assertEquals(expectedMergedHeader, largeMerged.minHeaderHeight)
        }

        // Invalid headerLabelLineHeight inputs fall back to the 20.dp baseline.
        for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
            val fallbackUnmerged = resolveStargateRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                headerLabelLineHeight = invalidLineHeight,
            )
            assertEquals(44.dp, fallbackUnmerged.baseHeaderHeight)
            assertEquals(30.dp, fallbackUnmerged.minHeaderHeight)

            val fallbackMerged = resolveStargateRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                headerLabelLineHeight = invalidLineHeight,
            )
            assertEquals(88.dp, fallbackMerged.baseHeaderHeight)
            assertEquals(88.dp, fallbackMerged.minHeaderHeight)
        }
    }

    @Test
    fun resolveWinampRailChromeBudget_scalesWithLargeTypeLineHeightAndSanitizesInvalidInputs() {
        // Large Type (22.dp labelSmall line height) scales the PLAYLIST header at 1.0x, 1.5x, and 2.0x.
        for ((scale, expectedUnmergedHeader) in listOf(
            1.0f to 26.dp,
            1.5f to 37.dp,
            2.0f to 48.dp,
        )) {
            val largeUnmerged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = scale,
                labelLineHeight = 22.dp,
            )
            assertEquals(expectedUnmergedHeader, largeUnmerged.baseHeaderHeight)
            assertEquals(expectedUnmergedHeader, largeUnmerged.minHeaderHeight)

            val largeMerged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = scale,
                labelLineHeight = 22.dp,
            )
            val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedHeader
            assertEquals(expectedMergedHeader, largeMerged.baseHeaderHeight)
            assertEquals(expectedMergedHeader, largeMerged.minHeaderHeight)
        }

        // Invalid labelLineHeight inputs fall back to the 16.dp baseline.
        for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
            val fallbackUnmerged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                labelLineHeight = invalidLineHeight,
            )
            assertEquals(28.dp, fallbackUnmerged.baseHeaderHeight)
            assertEquals(28.dp, fallbackUnmerged.minHeaderHeight)

            val fallbackMerged = resolveWinampRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                labelLineHeight = invalidLineHeight,
            )
            assertEquals(76.dp, fallbackMerged.baseHeaderHeight)
            assertEquals(76.dp, fallbackMerged.minHeaderHeight)
        }
    }
}
