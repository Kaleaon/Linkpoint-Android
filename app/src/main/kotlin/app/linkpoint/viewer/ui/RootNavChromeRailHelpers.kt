package app.linkpoint.viewer.ui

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
