package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Corner geometry mode for 2D Canvas World HUD overlays derived from the active [LayoutPack].
 */
internal enum class WorldHudCanvasCornerMode {
    CHAMFER,
    SHARP,
    ROUNDED,
}

/**
 * Resolves the Canvas corner geometry mode from [layout]:
 * - [CardStyle.CHAMFER] packs (e.g. Cyberpunk, Stargate) use chamfered wireframe paths.
 * - Zero-radius sharp packs (e.g. Metro, Win95, Terminal) use crisp 0dp rectangles.
 * - Rounded and pilled packs (e.g. Polished, Liquid Glass) use rounded/capsule geometry.
 */
internal fun resolveWorldHudCanvasCornerMode(layout: LayoutPack): WorldHudCanvasCornerMode = when {
    layout.look.card == CardStyle.CHAMFER -> WorldHudCanvasCornerMode.CHAMFER
    layout.isSharpCorners -> WorldHudCanvasCornerMode.SHARP
    else -> WorldHudCanvasCornerMode.ROUNDED
}

/**
 * Populates [this] reused [Path] with an 8-vertex 45-degree chamfered rectangle after calling
 * [Path.reset], avoiding per-frame allocations inside Canvas draw loops.
 */
internal fun Path.setWorldHudChamferedRect(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
) {
    val maxCut = (minOf(width, height) * 0.25f).coerceAtLeast(0f)
    val c = cutPx.coerceIn(0f, maxCut)
    val right = left + width
    val bottom = top + height
    reset()
    moveTo(left + c, top)
    lineTo(right - c, top)
    lineTo(right, top + c)
    lineTo(right, bottom - c)
    lineTo(right - c, bottom)
    lineTo(left + c, bottom)
    lineTo(left, bottom - c)
    lineTo(left, top + c)
    close()
}

/**
 * Resolves the Canvas stroke color from [ResolvedLook.panelBorder], falling back to [fallbackColor].
 */
internal fun resolvePanelBorderColor(
    look: ResolvedLook,
    fallbackColor: Color,
): Color = (look.panelBorder?.brush as? SolidColor)?.value ?: fallbackColor

/**
 * Resolves the Canvas stroke width from [ResolvedLook.panelBorder], falling back to [fallbackWidth].
 */
internal fun resolvePanelBorderWidth(
    look: ResolvedLook,
    fallbackWidth: Dp,
): Dp = look.panelBorder?.width ?: fallbackWidth

/**
 * Resolves the container surface for the minimap resident callout, using [ResolvedLook.panelSurface]
 * for chamfered packs so [ResolvedLook.panelBorder] retains its WCAG 2.2 AA chrome contrast.
 */
internal fun resolveMinimapCalloutSurface(
    look: ResolvedLook,
    defaultSurface: Color,
): Color = if (look.look.card == CardStyle.CHAMFER) look.panelSurface else defaultSurface

/**
 * Resolves the contrast-verified border stroke for the minimap resident callout.
 */
internal fun resolveMinimapCalloutBorder(
    look: ResolvedLook,
    fallbackOutline: Color,
): BorderStroke = look.panelBorder ?: look.borderStroke(color = fallbackOutline.copy(alpha = 0.65f))

@Composable
internal fun World3dHudSafeRectGuide(
    hudOverlayLayout: HudOverlayLayoutSettings,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val cornerMode = resolveWorldHudCanvasCornerMode(layout)
    val roundedCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp)
    val guideColor = cs.primary.copy(alpha = 0.42f)
    val cornerColor = cs.primary.copy(alpha = 0.78f)
    val guidePath = remember { Path() }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("world_hud_safe_rect_guide"),
    ) {
        val minInsetPx = 16.dp.toPx()
        val leftInset = maxOf(minInsetPx, size.width * hudOverlayLayout.horizontalPadding)
        val rightInset = maxOf(minInsetPx, size.width * hudOverlayLayout.horizontalPadding)
        val topInset = maxOf(minInsetPx, size.height * hudOverlayLayout.topPadding)
        val bottomInset = maxOf(minInsetPx, size.height * hudOverlayLayout.bottomPadding)
        val rectW = (size.width - leftInset - rightInset).coerceAtLeast(32.dp.toPx())
        val rectH = (size.height - topInset - bottomInset).coerceAtLeast(32.dp.toPx())
        val left = leftInset.coerceAtMost(size.width - rectW)
        val top = topInset.coerceAtMost(size.height - rectH)
        val right = left + rectW
        val bottom = top + rectH
        val strokePx = 1.25.dp.toPx()
        val dashStroke = Stroke(
            width = strokePx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
        )
        val maxTickReach = minOf(rectW, rectH) * 0.45f
        val tickLen = minOf(14.dp.toPx(), maxTickReach)
        val tickStroke = 2.dp.toPx()

        when (cornerMode) {
            WorldHudCanvasCornerMode.CHAMFER -> {
                val cutPx = minOf(10.dp.toPx(), minOf(rectW, rectH) * 0.25f)
                guidePath.setWorldHudChamferedRect(left, top, rectW, rectH, cutPx)
                drawPath(
                    path = guidePath,
                    color = guideColor,
                    style = dashStroke,
                )
                val armEnd = minOf(maxOf(cutPx + 6.dp.toPx(), tickLen), maxTickReach)
                // Top-left chamfer bevel + edge ticks
                drawLine(cornerColor, Offset(left, top + cutPx), Offset(left + cutPx, top), tickStroke)
                drawLine(cornerColor, Offset(left, top + cutPx), Offset(left, top + armEnd), tickStroke)
                drawLine(cornerColor, Offset(left + cutPx, top), Offset(left + armEnd, top), tickStroke)
                // Top-right chamfer bevel + edge ticks
                drawLine(cornerColor, Offset(right - cutPx, top), Offset(right, top + cutPx), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, top), Offset(right - cutPx, top), tickStroke)
                drawLine(cornerColor, Offset(right, top + cutPx), Offset(right, top + armEnd), tickStroke)
                // Bottom-left chamfer bevel + edge ticks
                drawLine(cornerColor, Offset(left, bottom - cutPx), Offset(left + cutPx, bottom), tickStroke)
                drawLine(cornerColor, Offset(left, bottom - armEnd), Offset(left, bottom - cutPx), tickStroke)
                drawLine(cornerColor, Offset(left + cutPx, bottom), Offset(left + armEnd, bottom), tickStroke)
                // Bottom-right chamfer bevel + edge ticks
                drawLine(cornerColor, Offset(right - cutPx, bottom), Offset(right, bottom - cutPx), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, bottom), Offset(right - cutPx, bottom), tickStroke)
                drawLine(cornerColor, Offset(right, bottom - armEnd), Offset(right, bottom - cutPx), tickStroke)
            }

            WorldHudCanvasCornerMode.SHARP -> {
                drawRect(
                    color = guideColor,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    style = dashStroke,
                )
                drawLine(cornerColor, Offset(left, top), Offset(left, top + tickLen), tickStroke)
                drawLine(cornerColor, Offset(left, top), Offset(left + tickLen, top), tickStroke)
                drawLine(cornerColor, Offset(right - tickLen, top), Offset(right, top), tickStroke)
                drawLine(cornerColor, Offset(right, top), Offset(right, top + tickLen), tickStroke)
                drawLine(cornerColor, Offset(left, bottom - tickLen), Offset(left, bottom), tickStroke)
                drawLine(cornerColor, Offset(left, bottom), Offset(left + tickLen, bottom), tickStroke)
                drawLine(cornerColor, Offset(right - tickLen, bottom), Offset(right, bottom), tickStroke)
                drawLine(cornerColor, Offset(right, bottom - tickLen), Offset(right, bottom), tickStroke)
            }

            WorldHudCanvasCornerMode.ROUNDED -> {
                val cornerRad = minOf(roundedCornerDp.toPx(), minOf(rectW, rectH) * 0.25f)
                val armEnd = minOf(maxOf(cornerRad + 4.dp.toPx(), tickLen), maxTickReach)
                drawRoundRect(
                    color = guideColor,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(cornerRad, cornerRad),
                    style = dashStroke,
                )
                drawLine(cornerColor, Offset(left, top + cornerRad), Offset(left, top + armEnd), tickStroke)
                drawLine(cornerColor, Offset(left + cornerRad, top), Offset(left + armEnd, top), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, top), Offset(right - cornerRad, top), tickStroke)
                drawLine(cornerColor, Offset(right, top + cornerRad), Offset(right, top + armEnd), tickStroke)
                drawLine(cornerColor, Offset(left, bottom - armEnd), Offset(left, bottom - cornerRad), tickStroke)
                drawLine(cornerColor, Offset(left + cornerRad, bottom), Offset(left + armEnd, bottom), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, bottom), Offset(right - cornerRad, bottom), tickStroke)
                drawLine(cornerColor, Offset(right, bottom - armEnd), Offset(right, bottom - cornerRad), tickStroke)
            }
        }
    }
}
