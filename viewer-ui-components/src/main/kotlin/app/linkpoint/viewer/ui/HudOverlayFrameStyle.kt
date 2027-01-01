package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth

/**
 * Clamps a [LayoutPack] corner token to `[0.dp, maxCap]` so sharp `0.dp` packs render exact
 * square Canvas geometry while pill/expressive packs (e.g., LCARS `999.dp`) stay bounded.
 */
fun resolveHud2dEditorCornerRadius(token: Dp, maxCap: Dp): Dp = token.coerceIn(0.dp, maxCap)

fun resolveHudOverlayCornerStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): HudOverlayCornerStyle = when {
    layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> HudOverlayCornerStyle.CHAMFER
    layout.collapsesToZeroCornerRadius -> HudOverlayCornerStyle.SHARP
    else -> HudOverlayCornerStyle.ROUNDED
}

fun resolveHudOverlayChamferMode(
    layout: LayoutPack,
    look: ResolvedLook,
): ChamferMode = when {
    layout.chamferMode != ChamferMode.NONE -> layout.chamferMode
    look.chamferMode != ChamferMode.NONE -> look.chamferMode
    else -> ChamferMode.NONE
}

data class HudOverlayLayoutPreviewStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val frameCornerDp: Dp,
    val safeAreaCornerDp: Dp,
    val blockCornerDp: Dp,
    val frameFillColor: Color,
    val safeAreaBorderColor: Color,
    val chamferMode: ChamferMode = ChamferMode.NONE,
    val safeAreaStrokeWidth: Dp = 1.25.dp,
    val indicatorStrokeWidth: Dp = 1.dp,
)

fun resolveHudOverlayLayoutPreviewStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): HudOverlayLayoutPreviewStyle {
    val cornerStyle = resolveHudOverlayCornerStyle(layout, look)
    val frameFillColor = colorScheme.surfaceContainerLow
    val rawSafeAreaBorder = if (cornerStyle == HudOverlayCornerStyle.CHAMFER) {
        (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
    } else {
        colorScheme.primary
    }
    val safeAreaBorderColor = ColorContrast.ensureMinContrast(
        fg = rawSafeAreaBorder,
        bg = frameFillColor,
        minRatio = look.chromeFloor,
    )
    val safeAreaStrokeWidth = resolveThemedCanvasStrokeWidth(
        look = look,
        baseWidth = 1.25.dp,
    )
    val indicatorStrokeWidth = resolveThemedCanvasStrokeWidth(
        look = look,
        baseWidth = 1.dp,
    )
    return when (cornerStyle) {
        HudOverlayCornerStyle.CHAMFER -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = layout.cornerSmall.coerceAtLeast(6.dp),
            safeAreaCornerDp = layout.cornerSmall.coerceAtLeast(4.dp),
            blockCornerDp = layout.cornerSmall.coerceIn(2.dp, 3.dp),
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
            chamferMode = resolveHudOverlayChamferMode(layout, look),
            safeAreaStrokeWidth = safeAreaStrokeWidth,
            indicatorStrokeWidth = indicatorStrokeWidth,
        )

        HudOverlayCornerStyle.SHARP -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = 0.dp,
            safeAreaCornerDp = 0.dp,
            blockCornerDp = 0.dp,
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
            safeAreaStrokeWidth = safeAreaStrokeWidth,
            indicatorStrokeWidth = indicatorStrokeWidth,
        )

        HudOverlayCornerStyle.ROUNDED -> HudOverlayLayoutPreviewStyle(
            cornerStyle = cornerStyle,
            frameCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 6.dp),
            safeAreaCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 4.dp),
            blockCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 3.dp),
            frameFillColor = frameFillColor,
            safeAreaBorderColor = safeAreaBorderColor,
            safeAreaStrokeWidth = safeAreaStrokeWidth,
            indicatorStrokeWidth = indicatorStrokeWidth,
        )
    }
}

data class Hud2dClusterOutlineStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val outlineCornerDp: Dp,
    val chamferMode: ChamferMode = ChamferMode.NONE,
)

fun resolveHud2dClusterOutlineStyle(
    layout: LayoutPack,
    look: ResolvedLook,
): Hud2dClusterOutlineStyle = when (val cornerStyle = resolveHudOverlayCornerStyle(layout, look)) {
    HudOverlayCornerStyle.CHAMFER -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = layout.cornerMedium.coerceAtLeast(6.dp),
        chamferMode = resolveHudOverlayChamferMode(layout, look),
    )

    HudOverlayCornerStyle.SHARP -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = 0.dp,
    )

    HudOverlayCornerStyle.ROUNDED -> Hud2dClusterOutlineStyle(
        cornerStyle = cornerStyle,
        outlineCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 10.dp),
    )
}

fun DrawScope.drawHudOverlayFrame(
    cornerStyle: HudOverlayCornerStyle,
    path: Path,
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerSizePx: Float,
    stroke: Stroke? = null,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
) {
    when (cornerStyle) {
        HudOverlayCornerStyle.CHAMFER -> {
            buildChamferedRectPath(
                path = path,
                left = topLeft.x,
                top = topLeft.y,
                width = size.width,
                height = size.height,
                cutPx = cornerSizePx,
                chamferMode = chamferMode,
                layoutDirection = layoutDirection,
            )
            drawPath(path = path, color = color, style = stroke ?: Fill)
        }

        HudOverlayCornerStyle.SHARP -> {
            drawRect(
                color = color,
                topLeft = topLeft,
                size = size,
                style = stroke ?: Fill,
            )
        }

        HudOverlayCornerStyle.ROUNDED -> {
            drawRoundRect(
                color = color,
                topLeft = topLeft,
                size = size,
                cornerRadius = CornerRadius(cornerSizePx, cornerSizePx),
                style = stroke ?: Fill,
            )
        }
    }
}

fun hud2dOrientationLabelRes(orientation: Hud2dLayoutOrientation): Int = when (orientation) {
    Hud2dLayoutOrientation.PORTRAIT -> ViewerResourceBridge.stringResByName("hud_layout_orientation_portrait", "Portrait")
    Hud2dLayoutOrientation.LANDSCAPE -> ViewerResourceBridge.stringResByName("hud_layout_orientation_landscape", "Landscape")
}
