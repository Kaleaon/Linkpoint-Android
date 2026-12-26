package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.effectiveFontScale

private val MINIMAP_MIN_COORDS_WIDTH_DP: Dp = 80.dp
private val MINIMAP_HEADER_BUTTON_WIDTH_DP: Dp = 48.dp

/**
 * Returns `true` when keeping the coordinate label on the same row as the minimap header
 * icon buttons would leave less than `80.dp * fontScale` of horizontal width for the
 * coordinate readout.
 */
internal fun shouldStackMinimapHeader(
    containerWidthDp: Dp,
    fontScale: Float,
    buttonCount: Int = 2,
    horizontalPaddingDp: Dp = 16.dp,
    largeTypeEnabled: Boolean = false,
): Boolean {
    val remainingWidthDp = containerWidthDp - horizontalPaddingDp - (MINIMAP_HEADER_BUTTON_WIDTH_DP * buttonCount)
    val requiredWidthDp = MINIMAP_MIN_COORDS_WIDTH_DP * effectiveFontScale(fontScale, largeTypeEnabled).coerceAtLeast(1f)
    return remainingWidthDp < requiredWidthDp
}
