package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShellRailFitSolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveShellRailScaledFloorIncrement_scalesWithLabelLineHeightAndFontScale() {
        assertEquals(0.dp, resolveShellRailScaledFloorIncrement(fontScale = 1.0f, labelLineHeight = 16.dp))
        assertEquals(8.dp, resolveShellRailScaledFloorIncrement(fontScale = 1.5f, labelLineHeight = 16.dp))
        assertEquals(16.dp, resolveShellRailScaledFloorIncrement(fontScale = 2.0f, labelLineHeight = 16.dp))

        // Large Type (22.sp labelSmall line height) grows above the 16.dp baseline at 1.0x, 1.5x, and 2.0x.
        assertEquals(6.dp, resolveShellRailScaledFloorIncrement(fontScale = 1.0f, labelLineHeight = 22.dp))
        assertEquals(17.dp, resolveShellRailScaledFloorIncrement(fontScale = 1.5f, labelLineHeight = 22.dp))
        assertEquals(28.dp, resolveShellRailScaledFloorIncrement(fontScale = 2.0f, labelLineHeight = 22.dp))

        // Invalid or non-positive inputs sanitize to baseline defaults.
        assertEquals(0.dp, resolveShellRailScaledFloorIncrement(fontScale = Float.NaN, labelLineHeight = Dp.Unspecified))
        assertEquals(0.dp, resolveShellRailScaledFloorIncrement(fontScale = 0.5f, labelLineHeight = (-4).dp))
        assertEquals(8.dp, resolveShellRailScaledFloorIncrement(fontScale = 1.5f, labelLineHeight = Dp.Infinity))
    }

    @Test
    fun computeFitRailMetrics_largeTypeRaisesPrimaryItemFloorAndTriggersScroll() {
        val standard15 = computeFitRailMetrics(
            availableHeight = 768.dp,
            itemCount = 12,
            baseItemHeight = 64.dp,
            baseGap = 4.dp,
            fontScale = 1.5f,
            labelLineHeight = 16.dp,
        )
        val largeType15 = computeFitRailMetrics(
            availableHeight = 768.dp,
            itemCount = 12,
            baseItemHeight = 64.dp,
            baseGap = 4.dp,
            fontScale = 1.5f,
            labelLineHeight = 22.dp,
        )
        assertEquals(60.dp, standard15.itemHeight)
        assertFalse(
            "Standard Type 12-item rail at 1.5x should fit without scrolling in 768dp",
            standard15.requiresScroll,
        )
        assertEquals(65.dp, largeType15.itemHeight)
        assertTrue(
            "Large Type at 1.5x must raise itemHeight (${largeType15.itemHeight}) above Standard Type (${standard15.itemHeight})",
            largeType15.itemHeight > standard15.itemHeight,
        )
        assertTrue(
            "Large Type 12-item rail at 1.5x (12 * 65dp + 11 * 2dp = 802dp) must require scroll in 768dp",
            largeType15.requiresScroll,
        )

        val largeType20 = computeFitRailMetrics(
            availableHeight = 768.dp,
            itemCount = 12,
            baseItemHeight = 64.dp,
            baseGap = 4.dp,
            fontScale = 2.0f,
            labelLineHeight = 22.dp,
        )
        assertEquals(76.dp, largeType20.itemHeight)
        assertTrue(
            "Large Type 12-item rail at 2.0x must require scroll in 768dp",
            largeType20.requiresScroll,
        )
    }

    @Test
    fun computeFitRailMetrics_compactBaseItemHeightStillRespectsLargeTypeFloor() {
        // Stargate compact height passes baseItemHeight = 48.dp with an elevated primaryItemMinHeight.
        val metrics = computeFitRailMetrics(
            availableHeight = 520.dp,
            itemCount = 12,
            baseItemHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            primaryItemMinHeight = 58.dp,
            baseGap = 4.dp,
            fontScale = 1.5f,
            labelLineHeight = 22.dp,
        )
        assertEquals(75.dp, metrics.itemHeight)
        assertTrue(metrics.requiresScroll)
    }

    @Test
    fun resolveAdaptiveM3RailMetrics_forwardsLabelLineHeight() {
        val standard15 = resolveAdaptiveM3RailMetrics(
            availableHeight = 768.dp,
            topSpacerHeight = 8.dp,
            itemCount = 12,
            baseItemHeight = 68.dp,
            baseHeaderHeight = 0.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 4.dp,
            fontScale = 1.5f,
            labelLineHeight = 16.dp,
        )
        val largeType15 = resolveAdaptiveM3RailMetrics(
            availableHeight = 768.dp,
            topSpacerHeight = 8.dp,
            itemCount = 12,
            baseItemHeight = 68.dp,
            baseHeaderHeight = 0.dp,
            baseGap = 4.dp,
            primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 4.dp,
            fontScale = 1.5f,
            labelLineHeight = 22.dp,
        )
        assertTrue(largeType15.fitMetrics.itemHeight > standard15.fitMetrics.itemHeight)
        assertTrue(largeType15.fitMetrics.requiresScroll)
        assertEquals(0.dp, largeType15.appliedTopSpacerHeight)
    }

    @Test
    fun canWrapCompressedRailLabel_respectsLargeTypeLabelLineHeight() {
        val compressed60 = FitRailMetrics(
            itemHeight = 60.dp,
            subItemHeight = 0.dp,
            headerHeight = 0.dp,
            itemSpacing = 4.dp,
            totalHeight = 764.dp,
            requiresScroll = false,
            compressionPass = 1,
        )
        assertTrue(
            "60dp fits 18dp icon + 4dp padding + 2 * 16dp standard label",
            canWrapCompressedRailLabel(
                fitMetrics = compressed60,
                fontScale = 1.0f,
                iconHeight = 18.dp,
                verticalPadding = 4.dp,
                labelLineHeight = 16.dp,
            ),
        )
        assertFalse(
            "60dp cannot fit 18dp icon + 4dp padding + 2 * 22dp Large Type label (66dp)",
            canWrapCompressedRailLabel(
                fitMetrics = compressed60,
                fontScale = 1.0f,
                iconHeight = 18.dp,
                verticalPadding = 4.dp,
                labelLineHeight = 22.dp,
            ),
        )
    }
}
