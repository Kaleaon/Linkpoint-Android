package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Authentic 45-degree chamfered corner [Shape] used by Stargate Command panels and chips.
 */
@Immutable
data class ChamferedCornerShape(val cut: Dp = 8.dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = minOf(size.width, size.height) * 0.25f
        val cutPx = density.run { cut.toPx() }.coerceAtLeast(0f).coerceAtMost(c)
        val path = Path().apply {
            moveTo(cutPx, 0f)
            lineTo(size.width - cutPx, 0f)
            lineTo(size.width, cutPx)
            lineTo(size.width, size.height - cutPx)
            lineTo(size.width - cutPx, size.height)
            lineTo(cutPx, size.height)
            lineTo(0f, size.height - cutPx)
            lineTo(0f, cutPx)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Draws Vault-Tec Pip-Boy corner L-bracket framing ticks around a panel or dialog.
 */
fun Modifier.pipBoyCornerBrackets(
    color: Color,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
): Modifier = drawWithContent {
    drawContent()
    val len = armLength.toPx().coerceAtMost(minOf(size.width, size.height) * 0.35f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val w = size.width
    val h = size.height
    // Top-left
    drawLine(color, Offset(half, half), Offset(len, half), sw)
    drawLine(color, Offset(half, half), Offset(half, len), sw)
    // Top-right
    drawLine(color, Offset(w - len, half), Offset(w - half, half), sw)
    drawLine(color, Offset(w - half, half), Offset(w - half, len), sw)
    // Bottom-left
    drawLine(color, Offset(half, h - half), Offset(len, h - half), sw)
    drawLine(color, Offset(half, h - len), Offset(half, h - half), sw)
    // Bottom-right
    drawLine(color, Offset(w - len, h - half), Offset(w - half, h - half), sw)
    drawLine(color, Offset(w - half, h - len), Offset(w - half, h - half), sw)
}

data class ResolvedCyberpunkCornerCuts(
    val topLeftPx: Float,
    val topRightPx: Float,
    val bottomLeftPx: Float,
    val bottomRightPx: Float,
)

internal fun resolveCyberpunkCornerCutPx(
    cutDp: Dp,
    maxCutPx: Float,
    density: Density,
): Float {
    if (cutDp <= 0.dp || maxCutPx <= 0f) return 0f
    return with(density) { cutDp.toPx() }.coerceIn(0f, maxCutPx)
}

fun resolveCyberpunkCornerCuts(
    cutSize: Dp,
    cornerRadii: SurfaceCornerRadii?,
    layoutDirection: LayoutDirection,
    widthPx: Float,
    heightPx: Float,
    density: Density,
): ResolvedCyberpunkCornerCuts {
    if (widthPx <= 0f || heightPx <= 0f) {
        return ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f)
    }
    val maxCut = minOf(widthPx, heightPx) * 0.20f
    val effectiveRadii = cornerRadii ?: SurfaceCornerRadii.cyberpunkChamfer(cutSize)
    return ResolvedCyberpunkCornerCuts(
        topLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.topLeft(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        topRightPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.topRight(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        bottomLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.bottomLeft(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        bottomRightPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.bottomRight(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
    )
}

/**
 * Draws Cyberpunk chamfered corner neon accent ticks around a panel, sheet, or dialog.
 * Top-left and top-right ticks use [topColor] (defaulting to [color]) so windows with a distinct
 * titlebar surface can maintain independent contrast across top and bottom zones.
 * When [cornerRadii] is omitted, defaults to the canonical two-corner Cyberpunk chamfer
 * (`topEnd` and `bottomStart` cut at [cutSize], `topStart` and `bottomEnd` flat `0.dp`).
 * Each corner resolves its cut size with [LayoutDirection] awareness and skips flat (`<= 0.dp`)
 * corners.
 */
fun Modifier.cyberpunkCornerTicks(
    color: Color,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    topColor: Color = color,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawWithContent
    val minDim = minOf(w, h)
    val cuts = resolveCyberpunkCornerCuts(
        cutSize = cutSize,
        cornerRadii = cornerRadii,
        layoutDirection = layoutDirection,
        widthPx = w,
        heightPx = h,
        density = this,
    )
    val topLeftCut = cuts.topLeftPx
    val topRightCut = cuts.topRightPx
    val bottomLeftCut = cuts.bottomLeftPx
    val bottomRightCut = cuts.bottomRightPx
    if (topLeftCut <= 0f && topRightCut <= 0f && bottomLeftCut <= 0f && bottomRightCut <= 0f) {
        return@drawWithContent
    }
    val len = armLength.toPx().coerceAtMost(minDim * 0.25f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    // Top-left chamfer + ticks
    if (topLeftCut > 0f) {
        drawLine(topColor, Offset(half, topLeftCut), Offset(topLeftCut, half), sw)
        drawLine(topColor, Offset(topLeftCut, half), Offset(topLeftCut + len, half), sw)
        drawLine(topColor, Offset(half, topLeftCut), Offset(half, topLeftCut + len), sw)
    }
    // Top-right chamfer + ticks
    if (topRightCut > 0f) {
        drawLine(topColor, Offset(w - topRightCut, half), Offset(w - half, topRightCut), sw)
        drawLine(topColor, Offset(w - topRightCut - len, half), Offset(w - topRightCut, half), sw)
        drawLine(topColor, Offset(w - half, topRightCut), Offset(w - half, topRightCut + len), sw)
    }
    // Bottom-left chamfer + ticks
    if (bottomLeftCut > 0f) {
        drawLine(color, Offset(half, h - bottomLeftCut), Offset(bottomLeftCut, h - half), sw)
        drawLine(color, Offset(bottomLeftCut, h - half), Offset(bottomLeftCut + len, h - half), sw)
        drawLine(color, Offset(half, h - bottomLeftCut - len), Offset(half, h - bottomLeftCut), sw)
    }
    // Bottom-right chamfer + ticks
    if (bottomRightCut > 0f) {
        drawLine(color, Offset(w - bottomRightCut, h - half), Offset(w - half, h - bottomRightCut), sw)
        drawLine(color, Offset(w - bottomRightCut - len, h - half), Offset(w - bottomRightCut, h - half), sw)
        drawLine(color, Offset(w - half, h - bottomRightCut - len), Offset(w - half, h - bottomRightCut), sw)
    }
}
