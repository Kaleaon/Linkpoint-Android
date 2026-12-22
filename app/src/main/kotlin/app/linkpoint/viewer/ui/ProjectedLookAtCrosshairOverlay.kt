package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Non-interactive 2D Compose [Canvas] overlay that renders projected avatar `EffectLookAt`
 * color-coded crosshairs, optional resident name pills, and optional dashed sightlines above
 * `WorldSurfaceView` and strictly beneath the RLVa vision-sphere scrim and HUD controls.
 *
 * Isolates [crosshairsFlow] collection inside this leaf composable so camera movement never
 * triggers recomposition of `WorldScreen`, intercepts zero pointer events, and adds zero
 * TalkBack nodes.
 */
@Composable
fun ProjectedLookAtCrosshairOverlay(
    crosshairsFlow: StateFlow<List<ProjectedLookAtCrosshair>>,
    visible: Boolean,
    allowAvatarNames: Boolean,
    showLines: Boolean,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    if (!visible) return

    val crosshairsState = crosshairsFlow.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = LOOKAT_TEXT_CACHE_SIZE)

    val nameStyle = remember(typography) {
        typography.labelSmall.copy(
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
    val pillFill = remember(cs) { cs.surfaceContainerLowest.copy(alpha = LOOKAT_PILL_ALPHA) }
    val pillBorder = remember(cs) { cs.onSurface.copy(alpha = LOOKAT_PILL_BORDER_ALPHA) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_lookat_crosshair_overlay"),
    ) {
        val crosshairs = crosshairsState.value
        if (crosshairs.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas

        val ringRadius = 14.dp.toPx()
        val ringStroke = 1.25.dp.toPx()
        val tickInner = ringRadius - 4.dp.toPx()
        val tickOuter = ringRadius + 4.dp.toPx()
        val centerDotRadius = 2.dp.toPx()
        val sightlineStroke = 1.5.dp.toPx()
        val originDotRadius = 2.5.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()), 0f)
        val pillGap = 6.dp.toPx()
        val padH = 10.dp.toPx()
        val padV = 3.dp.toPx()
        val borderWidth = 1.dp.toPx()
        val edgeInset = 8.dp.toPx()
        val minLeftBound = safeLeftPx + edgeInset
        val minTopBound = safeTopPx + edgeInset
        val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
        val maxPillWidthPx = minOf(200.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxTextWidthPx = (maxPillWidthPx - padH * 2f).roundToInt().coerceAtLeast(16)

        // Draw far-to-near so closer crosshairs remain cleanly readable on top.
        for (i in crosshairs.lastIndex downTo 0) {
            val item = crosshairs[i]
            val accent = Color(item.colorArgb)
            val center = Offset(item.screenX, item.screenY)

            val srcX = item.sourceScreenX
            val srcY = item.sourceScreenY
            if (showLines && srcX != null && srcY != null) {
                val origin = Offset(srcX, srcY)
                drawLine(
                    color = accent.copy(alpha = LOOKAT_LINE_ALPHA),
                    start = origin,
                    end = center,
                    strokeWidth = sightlineStroke,
                    pathEffect = dashEffect,
                )
                drawCircle(
                    color = accent.copy(alpha = LOOKAT_ORIGIN_DOT_ALPHA),
                    radius = originDotRadius,
                    center = origin,
                )
            }

            // Outer reticle ring
            drawCircle(
                color = accent.copy(alpha = LOOKAT_RING_ALPHA),
                radius = ringRadius,
                center = center,
                style = Stroke(width = ringStroke),
            )
            // Cardinal crosshair ticks (top, bottom, left, right)
            drawLine(accent, Offset(center.x, center.y - tickOuter), Offset(center.x, center.y - tickInner), strokeWidth = ringStroke)
            drawLine(accent, Offset(center.x, center.y + tickInner), Offset(center.x, center.y + tickOuter), strokeWidth = ringStroke)
            drawLine(accent, Offset(center.x - tickOuter, center.y), Offset(center.x - tickInner, center.y), strokeWidth = ringStroke)
            drawLine(accent, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), strokeWidth = ringStroke)
            // Center dot
            drawCircle(color = accent, radius = centerDotRadius, center = center)

            val name = if (allowAvatarNames) item.displayName else null
            if (!name.isNullOrEmpty()) {
                val nameLayout = textMeasurer.measure(
                    text = AnnotatedString(name),
                    style = nameStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxTextWidthPx),
                )
                val pillW = nameLayout.size.width.toFloat() + padH * 2f
                val pillH = nameLayout.size.height.toFloat() + padV * 2f
                val left = (center.x - pillW * 0.5f)
                    .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
                val top = (center.y + tickOuter + pillGap)
                    .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
                val corner = CornerRadius(pillH * 0.5f, pillH * 0.5f)

                drawRoundRect(
                    color = pillFill,
                    topLeft = Offset(left, top),
                    size = Size(pillW, pillH),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = pillBorder,
                    topLeft = Offset(left, top),
                    size = Size(pillW, pillH),
                    cornerRadius = corner,
                    style = Stroke(width = borderWidth),
                )
                drawText(
                    textLayoutResult = nameLayout,
                    color = accent,
                    topLeft = Offset(
                        x = left + (pillW - nameLayout.size.width) * 0.5f,
                        y = top + padV,
                    ),
                )
            }
        }
    }
}

private const val LOOKAT_TEXT_CACHE_SIZE = 48
private const val LOOKAT_PILL_ALPHA = 0.80f
private const val LOOKAT_PILL_BORDER_ALPHA = 0.14f
private const val LOOKAT_RING_ALPHA = 0.85f
private const val LOOKAT_LINE_ALPHA = 0.45f
private const val LOOKAT_ORIGIN_DOT_ALPHA = 0.55f
