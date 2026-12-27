package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast

internal fun resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) 104.dp else 56.dp

internal fun resolveRuleAndRailMinHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    // Compressed header column: 2dp top padding + 2-line labelSmall wordmark (32dp * fontScale)
    // + 2dp spacer + 2dp accent bar + 2dp spacer.
    val compressedWordmarkBlockHeight = 8.dp + 32.dp * safeFontScale
    return if (mergeHeaderIntoRail) {
        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + compressedWordmarkBlockHeight
    } else {
        compressedWordmarkBlockHeight
    }
}

/**
 * Resolves a WCAG 2.1 AA non-text contrast (>= 3.0:1) active tab indicator color for
 * [RuleAndRailShell]'s wide left rail bar and compact bottom bar stripe against
 * [primaryContainer].
 *
 * Keeps raw [primary] when it already meets [ColorContrast.WCAG_AA_CHROME] against
 * [primaryContainer], falls back to [onPrimaryContainer] when [primary] fails, and adjusts
 * lightness via [ColorContrast.ensureMinContrast] if neither token passes on a custom theme.
 */
internal fun resolveRuleAndRailActiveTabIndicatorColor(
    primary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
): Color = ColorContrast.bestOnColor(
    container = primaryContainer,
    preferred = primary,
    alternate = onPrimaryContainer,
    minRatio = ColorContrast.WCAG_AA_CHROME,
)

private val PRESS_RAIL_BASE_HEADER_HEIGHT = 32.dp
private val PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT = 12.dp

/**
 * Resolved vertical chrome budget for [PressEditorialShell]'s start rail.
 *
 * Scales the `Contents` header block for [fontScale] while preserving the unmerged `1.0x` baseline
 * (`32.dp` base, `28.dp` min, `12.dp` extra fixed height). When `mergeHeaderIntoRail` is active,
 * expands the header budget by the `48.dp` compact rail overflow trigger plus the merged divider
 * and two extra `Column` gaps.
 */
@Immutable
internal data class PressRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolvePressRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): PressRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val contentsRuleThickness = (safeDivider * 1.5f).coerceAtLeast(1.5.dp)
    val contentsLabelHeight = 16.dp * safeFontScale
    val contentsBaseHeaderHeight = maxOf(
        PRESS_RAIL_BASE_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 12.dp,
    )
    val contentsMinHeaderHeight = maxOf(
        SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 4.dp,
    )
    return if (mergeHeaderIntoRail) {
        PressRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsBaseHeaderHeight,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT + safeDivider + safeGap * 2,
        )
    } else {
        PressRailChromeBudget(
            baseHeaderHeight = contentsBaseHeaderHeight,
            minHeaderHeight = contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        )
    }
}

/**
 * Fixed vertical chrome budget passed from [CompactDockShell] and [PolishedGlassShell] to
 * [ScrollableShellRail] so [computeFitRailMetrics] accounts for the conditional 48dp
 * [ShellCompactRailHeaderSection], divider thickness, and extra `Column` gap when the top header
 * is merged into the rail.
 */
@Immutable
internal data class CompactDockRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveCompactDockRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): CompactDockRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        CompactDockRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        CompactDockRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}
