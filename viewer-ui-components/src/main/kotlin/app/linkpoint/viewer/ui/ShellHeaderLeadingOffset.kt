package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * Tracks this composable's leading horizontal offset in root window coordinates and reports it to
 * [onOffsetChanged].
 */
@Composable
fun Modifier.trackLeadingWindowOffset(
    onOffsetChanged: (Dp) -> Unit,
): Modifier {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    return this.onGloballyPositioned { coords ->
        val originX = coords.positionInRoot().x
        val leadingOffsetPx = if (layoutDirection == LayoutDirection.Rtl) {
            val rootWidthPx = coords.findRootCoordinates().size.width.toFloat()
            (rootWidthPx - (originX + coords.size.width)).coerceAtLeast(0f)
        } else {
            originX.coerceAtLeast(0f)
        }
        onOffsetChanged(with(density) { leadingOffsetPx.toDp() })
    }
}
