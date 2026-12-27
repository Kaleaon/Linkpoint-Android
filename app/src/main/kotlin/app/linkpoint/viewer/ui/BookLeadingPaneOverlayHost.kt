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
 * Resolves horizontal [safeAreaChromeInsets] edges for a floating chrome host.
 *
 * - Omits [WindowInsetsSides.Start] when [startEdgeCovered] is `true` (e.g., a start navigation
 *   rail already owns the leading safe-area edge).
 * - Omits [WindowInsetsSides.End] when [bookLeadingPaneClamped] is `true` (the trailing edge sits
 *   against the vertical Book hinge rather than the display's end edge) or when [endEdgeCovered]
 *   is `true`.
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
 * Shared Book-posture host modifier for floating overlay chrome (top bar frames, snackbar hosts,
 * and floating World parcel audio bars).
 *
 * When [bookLeadingPaneWidthDp] is non-null, aligns to [bookAlignment] (logical leading pane) and
 * clamps max width to [bookLeadingPaneWidthDp] before applying [startOffsetDp] so start-rail
 * offsets never push the host across the vertical hinge. Optionally applies
 * [safeAreaChromePadding] for [verticalSafeAreaSide] combined with
 * [resolveBookLeadingPaneHorizontalSafeAreaSides] (omitting [WindowInsetsSides.End] whenever Book
 * clamping is active).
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
    return with(boxScope) {
        this@bookLeadingPaneOverlayHost
            .align(if (isBookClamped) bookAlignment else defaultAlignment)
            .then(if (bookLeadingPaneWidthDp != null) Modifier.widthIn(max = bookLeadingPaneWidthDp) else Modifier)
            .then(if (startOffsetDp > 0.dp) Modifier.padding(start = startOffsetDp) else Modifier)
            .then(if (onSizeChanged != null) Modifier.onSizeChanged(onSizeChanged) else Modifier)
            .then(if (safeAreaSides != null) Modifier.safeAreaChromePadding(safeAreaSides) else Modifier)
    }
}
