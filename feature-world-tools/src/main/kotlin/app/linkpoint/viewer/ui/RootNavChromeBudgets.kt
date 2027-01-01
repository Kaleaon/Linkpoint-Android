package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val PRESS_RAIL_BASE_HEADER_HEIGHT = 32.dp
private val PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT = 12.dp

/**
 * Resolved rail chrome height budget for [PressEditorialShell].
 *
 * When `mergeHeaderIntoRail` is true, [PressEditorialShell] prepends a 48dp
 * [ShellCompactRailHeaderSection] and a divider above the "CONTENTS" masthead, which adds the
 * compact trigger height to the header budget and accounts for the divider thickness plus two
 * extra `Column` gaps.
 */
@Immutable
data class PressRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolvePressRailItemDividerThickness(
    dividerThickness: Dp,
    highContrast: Boolean,
): Dp {
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (highContrast) {
        safeDivider
    } else {
        (safeDivider * 0.5f).coerceAtLeast(0.5.dp)
    }
}

fun resolvePressRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    highContrast: Boolean = false,
    itemCount: Int = 12,
): PressRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeItemCount = itemCount.coerceAtLeast(0)
    val itemDividerThickness = resolvePressRailItemDividerThickness(
        dividerThickness = safeDivider,
        highContrast = highContrast,
    )
    val baseExtraFixedHeight = maxOf(
        PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        itemDividerThickness * safeItemCount,
    )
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
            extraFixedHeight = baseExtraFixedHeight + safeDivider + safeGap * 2,
        )
    } else {
        PressRailChromeBudget(
            baseHeaderHeight = contentsBaseHeaderHeight,
            minHeaderHeight = contentsMinHeaderHeight,
            extraFixedHeight = baseExtraFixedHeight,
        )
    }
}

/**
 * Resolved rail chrome height budget for [CompactDockShell] when the compact header trigger
 * is merged into the rail.
 */
@Immutable
data class CompactDockRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveCompactDockRailChromeBudget(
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
