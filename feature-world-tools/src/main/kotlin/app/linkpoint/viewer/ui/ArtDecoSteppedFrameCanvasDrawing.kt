package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Draws the shared Art Deco two-tier stepped geometric corner frame (hairline outer perimeter plus
 * stepped accent corners) for Canvas viewport overlays including hover tooltips, projected world
 * labels, and LookAt name pills.
 *
 * Clamps corner arm spans to `minOf(width, height) * 0.32f` and skips inner tier strokes shorter
 * than `1.5f` px so compact nameplates and short pills do not collide.
 */
internal fun DrawScope.drawArtDecoSteppedCornerFrame(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    borderColor: Color,
    accentColor: Color,
    borderWidthPx: Float,
) {
    if (width <= 2f || height <= 2f) return
    val resolvedAccent = if (accentColor != Color.Unspecified) accentColor else borderColor
    val right = left + width
    val bottom = top + height
    val minDim = minOf(width, height)
    val sw = borderWidthPx.coerceAtLeast(1f)
    val half = sw * 0.5f

    // Owns outer perimeter: draw hairline perimeter + 2-tier stepped geometric corners.
    drawRect(
        color = borderColor,
        topLeft = Offset(left + half, top + half),
        size = Size((width - sw).coerceAtLeast(1f), (height - sw).coerceAtLeast(1f)),
        style = Stroke(width = sw),
    )
    val bracketSw = maxOf(sw, 1.5.dp.toPx())
    val bracketHalf = bracketSw * 0.5f
    val maxSpan = (minDim * 0.32f).coerceAtLeast(2f)
    val outerLen = 7.dp.toPx().coerceAtMost(maxSpan)
    val stepInset = 2.5.dp.toPx().coerceAtMost(maxSpan * 0.45f)
    val innerLen = 3.5.dp.toPx().coerceAtMost((maxSpan - stepInset).coerceAtLeast(0f))

    fun drawSteppedCorner(cx: Float, cy: Float, dirX: Float, dirY: Float) {
        val ox = cx + dirX * bracketHalf
        val oy = cy + dirY * bracketHalf
        drawLine(resolvedAccent, Offset(ox, oy), Offset(ox + dirX * outerLen, oy), bracketSw)
        drawLine(resolvedAccent, Offset(ox, oy), Offset(ox, oy + dirY * outerLen), bracketSw)
        if (innerLen >= 1.5f) {
            val ix = ox + dirX * stepInset
            val iy = oy + dirY * stepInset
            drawLine(resolvedAccent, Offset(ix, iy), Offset(ix + dirX * innerLen, iy), sw)
            drawLine(resolvedAccent, Offset(ix, iy), Offset(ix, iy + dirY * innerLen), sw)
        }
    }

    drawSteppedCorner(left, top, 1f, 1f)
    drawSteppedCorner(right, top, -1f, 1f)
    drawSteppedCorner(left, bottom, 1f, -1f)
    drawSteppedCorner(right, bottom, -1f, -1f)
}
