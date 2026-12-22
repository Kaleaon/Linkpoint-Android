package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

@Composable
internal fun World3dHudSafeRectGuide(
    hudOverlayLayout: HudOverlayLayoutSettings,
) {
    val cs = MaterialTheme.colorScheme
    val guideColor = cs.primary.copy(alpha = 0.42f)
    val cornerColor = cs.primary.copy(alpha = 0.78f)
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
        val cornerRad = 12.dp.toPx()
        val strokePx = 1.25.dp.toPx()
        drawRoundRect(
            color = guideColor,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerRadius = CornerRadius(cornerRad, cornerRad),
            style = Stroke(
                width = strokePx,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
            ),
        )
        val tickLen = 14.dp.toPx()
        val tickStroke = 2.dp.toPx()
        drawLine(cornerColor, Offset(left, top + cornerRad), Offset(left, top + tickLen), tickStroke)
        drawLine(cornerColor, Offset(left + cornerRad, top), Offset(left + tickLen, top), tickStroke)
        drawLine(cornerColor, Offset(right - tickLen, top), Offset(right - cornerRad, top), tickStroke)
        drawLine(cornerColor, Offset(right, top + cornerRad), Offset(right, top + tickLen), tickStroke)
        drawLine(cornerColor, Offset(left, bottom - tickLen), Offset(left, bottom - cornerRad), tickStroke)
        drawLine(cornerColor, Offset(left + cornerRad, bottom), Offset(left + tickLen, bottom), tickStroke)
        drawLine(cornerColor, Offset(right - tickLen, bottom), Offset(right - cornerRad, bottom), tickStroke)
        drawLine(cornerColor, Offset(right, bottom - tickLen), Offset(right, bottom - cornerRad), tickStroke)
    }
}
