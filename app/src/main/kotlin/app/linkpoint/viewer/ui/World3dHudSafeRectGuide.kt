package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointLayout

internal data class SafeRectGuideGeometry(
    val cornerStyle: HudOverlayCornerStyle,
    val cornerSizeDp: Dp,
)

internal fun resolveSafeRectGuideGeometry(layout: LayoutPack): SafeRectGuideGeometry = when {
    layout.look.card == CardStyle.CHAMFER -> SafeRectGuideGeometry(
        cornerStyle = HudOverlayCornerStyle.CHAMFER,
        cornerSizeDp = layout.cornerMedium.coerceAtLeast(8.dp),
    )

    layout.collapsesToZeroCornerRadius -> SafeRectGuideGeometry(
        cornerStyle = HudOverlayCornerStyle.SHARP,
        cornerSizeDp = 0.dp,
    )

    else -> SafeRectGuideGeometry(
        cornerStyle = HudOverlayCornerStyle.ROUNDED,
        cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
    )
}

@Composable
internal fun World3dHudSafeRectGuide(
    hudOverlayLayout: HudOverlayLayoutSettings,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val guideGeometry = remember(layout) { resolveSafeRectGuideGeometry(layout) }
    val guideColor = cs.primary.copy(alpha = 0.42f)
    val cornerColor = cs.primary.copy(alpha = 0.78f)
    val framePath = remember { Path() }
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
        val dashedStroke = Stroke(
            width = strokePx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
        )
        val maxTickReach = minOf(rectW, rectH) * 0.45f
        val tickLen = minOf(14.dp.toPx(), maxTickReach)
        val tickStroke = 2.dp.toPx()

        when (guideGeometry.cornerStyle) {
            HudOverlayCornerStyle.CHAMFER -> {
                val cutPx = guideGeometry.cornerSizeDp.toPx().coerceIn(0f, minOf(rectW, rectH) * 0.25f)
                buildChamferedRectPath(
                    path = framePath,
                    left = left,
                    top = top,
                    width = rectW,
                    height = rectH,
                    cutPx = cutPx,
                )
                drawPath(path = framePath, color = guideColor, style = dashedStroke)
                val armEnd = maxOf(tickLen, cutPx + 6.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
                // Top-left chamfer bevel + aligned ticks
                drawLine(cornerColor, Offset(left, top + cutPx), Offset(left + cutPx, top), tickStroke)
                drawLine(cornerColor, Offset(left, top + cutPx), Offset(left, top + armEnd), tickStroke)
                drawLine(cornerColor, Offset(left + cutPx, top), Offset(left + armEnd, top), tickStroke)
                // Top-right chamfer bevel + aligned ticks
                drawLine(cornerColor, Offset(right - cutPx, top), Offset(right, top + cutPx), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, top), Offset(right - cutPx, top), tickStroke)
                drawLine(cornerColor, Offset(right, top + cutPx), Offset(right, top + armEnd), tickStroke)
                // Bottom-left chamfer bevel + aligned ticks
                drawLine(cornerColor, Offset(left, bottom - cutPx), Offset(left + cutPx, bottom), tickStroke)
                drawLine(cornerColor, Offset(left, bottom - armEnd), Offset(left, bottom - cutPx), tickStroke)
                drawLine(cornerColor, Offset(left + cutPx, bottom), Offset(left + armEnd, bottom), tickStroke)
                // Bottom-right chamfer bevel + aligned ticks
                drawLine(cornerColor, Offset(right - cutPx, bottom), Offset(right, bottom - cutPx), tickStroke)
                drawLine(cornerColor, Offset(right - armEnd, bottom), Offset(right - cutPx, bottom), tickStroke)
                drawLine(cornerColor, Offset(right, bottom - armEnd), Offset(right, bottom - cutPx), tickStroke)
            }

            HudOverlayCornerStyle.SHARP -> {
                drawRect(
                    color = guideColor,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    style = dashedStroke,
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

            HudOverlayCornerStyle.ROUNDED -> {
                val cornerRad = guideGeometry.cornerSizeDp.toPx()
                val armEnd = maxOf(tickLen, cornerRad + 2.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
                drawRoundRect(
                    color = guideColor,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(cornerRad, cornerRad),
                    style = dashedStroke,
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
