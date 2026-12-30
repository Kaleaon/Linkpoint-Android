package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Android's system gesture exclusion budget per vertical screen edge (`200.dp`).
 * Keeping each interactive canvas's exclusion band at or below this ceiling prevents
 * Android 10+ from silently dropping edge exclusion rects on tall portrait canvases.
 */
val EDGE_DRAG_GESTURE_EXCLUSION_MAX_HEIGHT: Dp = 200.dp

/**
 * Computes a full-width, vertically centered exclusion [Rect] for an interactive drag canvas,
 * clamped to [maxVerticalHeightPx] to stay within Android's `200.dp`-per-edge gesture exclusion
 * limit. Returns [Rect.Zero] when [canvasSize] or [maxVerticalHeightPx] is invalid or non-positive.
 */
fun computeCenteredEdgeGestureExclusionRect(
    canvasSize: IntSize,
    maxVerticalHeightPx: Float,
): Rect {
    if (
        canvasSize.width <= 0 ||
        canvasSize.height <= 0 ||
        !maxVerticalHeightPx.isFinite() ||
        maxVerticalHeightPx <= 0f
    ) {
        return Rect.Zero
    }
    val width = canvasSize.width.toFloat()
    val height = canvasSize.height.toFloat()
    val clampedHeight = height.coerceAtMost(maxVerticalHeightPx)
    val centerY = height * 0.5f
    val halfHeight = clampedHeight * 0.5f
    val top = (centerY - halfHeight).coerceIn(0f, height)
    val bottom = (centerY + halfHeight).coerceIn(0f, height)
    if (bottom <= top) {
        return Rect.Zero
    }
    return Rect(left = 0f, top = top, right = width, bottom = bottom)
}

/**
 * Registers a cap-safe, vertically centered [Modifier.systemGestureExclusion] band across the
 * full width of an interactive drag canvas so inward edge drags reach the canvas instead of
 * triggering Android's system Back gesture.
 *
 * When [enabled] is `false`, [Modifier.systemGestureExclusion] is omitted so any previously
 * registered exclusion rect is cleared.
 */
@Composable
fun Modifier.edgeDragGestureExclusion(
    enabled: Boolean = true,
    maxVerticalHeight: Dp = EDGE_DRAG_GESTURE_EXCLUSION_MAX_HEIGHT,
): Modifier {
    if (!enabled) return this
    val maxVerticalHeightPx = with(LocalDensity.current) { maxVerticalHeight.toPx() }
    return systemGestureExclusion { layoutCoordinates ->
        computeCenteredEdgeGestureExclusionRect(
            canvasSize = layoutCoordinates.size,
            maxVerticalHeightPx = maxVerticalHeightPx,
        )
    }
}
