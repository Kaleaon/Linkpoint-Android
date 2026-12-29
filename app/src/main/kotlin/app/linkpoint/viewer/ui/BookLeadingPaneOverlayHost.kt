package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Resolves the leading-pane width in [Dp] for horizontal two-pane splits (`BOOK` foldable posture
 * and flat `WIDE_HORIZONTAL` tablet splits).
 *
 * - Returns [bookLeadingPaneWidthDp] directly when non-null (hinge-aligned `BOOK` posture,
 *   preserving hinge avoidance even when the secondary pane is collapsed).
 * - Returns `null` when [isSplitCockpitOpen] is `false`, or when [containerWidthDp] is `null`,
 *   non-finite, or non-positive.
 * - Subtracts [dividerWidthDp] from [containerWidthDp] and returns `50%` for `BOOK` fallback or
 *   [SPLIT_COCKPIT_WORLD_WEIGHT] (`56%`) for `WIDE_HORIZONTAL`.
 * - Returns `null` for single-pane (`NONE`), vertical (`TABLETOP`, `PORTRAIT_STACKED`), and
 *   `DESKTOP_FLOATERS` modes.
 */
internal fun resolveHorizontalSplitLeadingPaneWidthDp(
    splitMode: SplitCockpitMode,
    isSplitCockpitOpen: Boolean,
    containerWidthDp: Dp?,
    bookLeadingPaneWidthDp: Dp? = null,
    dividerWidthDp: Dp = 0.dp,
): Dp? {
    if (bookLeadingPaneWidthDp != null) {
        return bookLeadingPaneWidthDp.coerceAtLeast(0.dp)
    }
    if (!isSplitCockpitOpen || containerWidthDp == null || !containerWidthDp.value.isFinite() || containerWidthDp <= 0.dp) {
        return null
    }
    val safeDivider = if (dividerWidthDp.value.isFinite()) dividerWidthDp.coerceAtLeast(0.dp) else 0.dp
    val availableWidth = (containerWidthDp - safeDivider).coerceAtLeast(0.dp)
    return when (splitMode) {
        SplitCockpitMode.BOOK -> availableWidth * 0.5f

        SplitCockpitMode.WIDE_HORIZONTAL -> availableWidth * SPLIT_COCKPIT_WORLD_WEIGHT

        SplitCockpitMode.NONE,
        SplitCockpitMode.TABLETOP,
        SplitCockpitMode.PORTRAIT_STACKED,
        SplitCockpitMode.DESKTOP_FLOATERS,
        -> null
    }
}

/**
 * Resolves horizontal [safeAreaChromeInsets] edges for a floating chrome host.
 *
 * - Omits [WindowInsetsSides.Start] when [startEdgeCovered] is `true` (e.g., a start navigation
 *   rail already owns the leading safe-area edge).
 * - Omits [WindowInsetsSides.End] when [bookLeadingPaneClamped] is `true` (the trailing edge sits
 *   against the horizontal-split seam or vertical Book hinge rather than the display's end edge)
 *   or when [endEdgeCovered] is `true`.
 */
internal fun resolveBookLeadingPaneHorizontalSafeAreaSides(
    bookLeadingPaneClamped: Boolean,
    startEdgeCovered: Boolean = false,
    endEdgeCovered: Boolean = false,
): WindowInsetsSides? {
    var sides: WindowInsetsSides? = null
    if (!startEdgeCovered) {
        sides = WindowInsetsSides.Start
    }
    if (!bookLeadingPaneClamped && !endEdgeCovered) {
        sides = sides?.plus(WindowInsetsSides.End) ?: WindowInsetsSides.End
    }
    return sides
}

/**
 * Shared horizontal-split leading-pane host modifier for floating overlay chrome (top bar frames,
 * snackbar hosts, and floating World parcel audio bars) across both foldable `BOOK` posture and
 * flat `WIDE_HORIZONTAL` tablet splits.
 *
 * When [bookLeadingPaneWidthDp] (resolved via [rememberBookLeadingPaneWidthDp] or
 * [resolveHorizontalSplitLeadingPaneWidthDp]) is non-null, aligns to [bookAlignment] (logical
 * leading pane, e.g. [Alignment.TopStart]) and clamps max width to [bookLeadingPaneWidthDp] before
 * applying [startOffsetDp] so start-rail offsets never push the host across the split seam or
 * vertical hinge. Optionally applies [safeAreaChromePadding] for [verticalSafeAreaSide] combined
 * with [resolveBookLeadingPaneHorizontalSafeAreaSides] (omitting [WindowInsetsSides.End] whenever
 * horizontal-split leading-pane clamping is active).
 */
@Composable
internal fun Modifier.bookLeadingPaneOverlayHost(
    boxScope: BoxScope,
    bookLeadingPaneWidthDp: Dp?,
    bookAlignment: Alignment,
    defaultAlignment: Alignment,
    startOffsetDp: Dp = 0.dp,
    verticalSafeAreaSide: WindowInsetsSides? = null,
    applySafeAreaPadding: Boolean = false,
    startEdgeCovered: Boolean = startOffsetDp > 0.dp,
    endEdgeCovered: Boolean = false,
    onSizeChanged: ((IntSize) -> Unit)? = null,
): Modifier {
    val isBookClamped = bookLeadingPaneWidthDp != null
    val horizontalSafeAreaSides = if (applySafeAreaPadding) {
        resolveBookLeadingPaneHorizontalSafeAreaSides(
            bookLeadingPaneClamped = isBookClamped,
            startEdgeCovered = startEdgeCovered,
            endEdgeCovered = endEdgeCovered,
        )
    } else {
        null
    }
    val safeAreaSides = when {
        !applySafeAreaPadding -> null
        verticalSafeAreaSide != null && horizontalSafeAreaSides != null -> verticalSafeAreaSide + horizontalSafeAreaSides
        verticalSafeAreaSide != null -> verticalSafeAreaSide
        else -> horizontalSafeAreaSides
    }
    val baseModifier = this
    return with(boxScope) {
        baseModifier.align(if (isBookClamped) bookAlignment else defaultAlignment)
    }
        .then(if (bookLeadingPaneWidthDp != null) Modifier.widthIn(max = bookLeadingPaneWidthDp) else Modifier)
        .then(if (startOffsetDp > 0.dp) Modifier.padding(start = startOffsetDp) else Modifier)
        .then(if (onSizeChanged != null) Modifier.onSizeChanged(onSizeChanged) else Modifier)
        .then(if (safeAreaSides != null) Modifier.safeAreaChromePadding(safeAreaSides) else Modifier)
}
