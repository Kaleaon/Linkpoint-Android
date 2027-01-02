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
                lineHeight = 16.dp,
            ),
        )
        assertFalse(
            "60dp cannot fit 18dp icon + 4dp padding + 2 * 22dp Large Type label (66dp)",
            canWrapCompressedRailLabel(
                fitMetrics = compressed60,
                fontScale = 1.0f,
                iconHeight = 18.dp,
                verticalPadding = 4.dp,
                lineHeight = 22.dp,
            ),
        )
    }

    @Test
    fun resolveCompactRailHeaderSectionHeight_preserves48dpBaselineAndAdds52dpPerActivePill() {
        assertEquals(48.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = 0))
        assertEquals(100.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = 1))
        assertEquals(152.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = 2))

        // Invalid counts and spacing values sanitize safely.
        assertEquals(48.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = -3))
        assertEquals(96.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = 1, pillSpacing = (-4).dp))
        assertEquals(96.dp, resolveCompactRailHeaderSectionHeight(activeSafetyPillCount = 1, pillSpacing = Dp.Unspecified))
    }

    @Test
    fun resolveShellRailChromeBudget_andPackResolvers_add52dpPerActiveSafetyPill() {
        val shared0 = resolveShellRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val shared1 = resolveShellRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val shared2 = resolveShellRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(48.dp, shared0.baseHeaderHeight)
        assertEquals(100.dp, shared1.baseHeaderHeight)
        assertEquals(152.dp, shared2.baseHeaderHeight)
        assertEquals(shared1.baseHeaderHeight, shared1.minHeaderHeight)
        assertEquals(shared2.baseHeaderHeight, shared2.minHeaderHeight)
        assertEquals(
            0.dp,
            resolveShellRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = false, activeSafetyPillCount = 2).baseHeaderHeight,
        )

        val stargate0 = resolveStargateRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val stargate1 = resolveStargateRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val stargate2 = resolveStargateRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, stargate1.baseHeaderHeight - stargate0.baseHeaderHeight)
        assertEquals(104.dp, stargate2.baseHeaderHeight - stargate0.baseHeaderHeight)
        assertEquals(52.dp, stargate1.minHeaderHeight - stargate0.minHeaderHeight)
        assertEquals(104.dp, stargate2.minHeaderHeight - stargate0.minHeaderHeight)

        val liquid0 = resolveLiquidGlassRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val liquid1 = resolveLiquidGlassRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val liquid2 = resolveLiquidGlassRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(48.dp, liquid0.baseHeaderHeight)
        assertEquals(100.dp, liquid1.baseHeaderHeight)
        assertEquals(152.dp, liquid2.baseHeaderHeight)
        assertEquals(100.dp, liquid1.minHeaderHeight)
        assertEquals(152.dp, liquid2.minHeaderHeight)

        val m30 = resolveM3ExpressiveRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val m31 = resolveM3ExpressiveRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val m32 = resolveM3ExpressiveRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(48.dp, m30.baseHeaderHeight)
        assertEquals(100.dp, m31.baseHeaderHeight)
        assertEquals(152.dp, m32.baseHeaderHeight)
        assertEquals(100.dp, m31.minHeaderHeight)
        assertEquals(152.dp, m32.minHeaderHeight)

        val pip0 = resolvePipBoyRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dockTelemetryInRail = false, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val pip1 = resolvePipBoyRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dockTelemetryInRail = false, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val pip2 = resolvePipBoyRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dockTelemetryInRail = false, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, pip1.baseHeaderHeight - pip0.baseHeaderHeight)
        assertEquals(104.dp, pip2.baseHeaderHeight - pip0.baseHeaderHeight)
        assertEquals(52.dp, pip1.minHeaderHeight - pip0.minHeaderHeight)
        assertEquals(104.dp, pip2.minHeaderHeight - pip0.minHeaderHeight)

        val term0 = resolveTerminalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val term1 = resolveTerminalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val term2 = resolveTerminalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, term1.baseHeaderHeight - term0.baseHeaderHeight)
        assertEquals(104.dp, term2.baseHeaderHeight - term0.baseHeaderHeight)

        val winamp0 = resolveWinampRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val winamp1 = resolveWinampRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val winamp2 = resolveWinampRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, winamp1.baseHeaderHeight - winamp0.baseHeaderHeight)
        assertEquals(104.dp, winamp2.baseHeaderHeight - winamp0.baseHeaderHeight)
    }
}
