package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.world.ViewportHoverTarget
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Lightweight, non-interactive 2D Compose overlay rendering a transient tooltip near the
 * physical mouse cursor when hovering over an in-world object, avatar, or worn HUD prim.
 *
 * Isolates [hoveredTargetFlow] collection inside this leaf composable so mouse hover updates
 * never trigger recomposition of `WorldScreen`, intercept zero pointer events, and add zero
 * TalkBack nodes.
 */
@Composable
fun ViewportHoverTooltipOverlay(
    hoveredTargetFlow: StateFlow<ViewportHoverTarget?>,
    visible: Boolean,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    if (!visible) return

    val target by hoveredTargetFlow.collectAsState()
    val label = target?.label?.takeIf { it.isNotBlank() } ?: return
    val cursorX = target?.screenX ?: return
    val cursorY = target?.screenY ?: return

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = 16)
    val frameStyle = remember(layout, look, cs) {
        resolveViewportHoverTooltipFrameStyle(layout = layout, look = look, colorScheme = cs)
    }
    val textStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = FontWeight.Medium,
        color = frameStyle.textColor,
    )
    val framePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_mouse_hover_tooltip"),
    ) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val padH = 10.dp.toPx()
        val padV = 5.dp.toPx()
        val edgeInset = 8.dp.toPx()
        val minLeftBound = safeLeftPx + edgeInset
        val minTopBound = safeTopPx + edgeInset
        val cursorOffsetX = 14.dp.toPx()
        val cursorOffsetY = 18.dp.toPx()
        val cornerSizePx = frameStyle.cornerSizeDp.toPx()
        val borderWidth = frameStyle.borderWidthDp.toPx()
        val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
        val maxPillWidth = minOf(240.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxTextWidth = (maxPillWidth - padH * 2f).roundToInt().coerceAtLeast(16)

        val textLayout = textMeasurer.measure(
            text = AnnotatedString(label),
            style = textStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxTextWidth),
        )
        val pillW = textLayout.size.width.toFloat() + padH * 2f
        val pillH = textLayout.size.height.toFloat() + padV * 2f

        val rawLeft = cursorX + cursorOffsetX
        val rawTop = cursorY - pillH - cursorOffsetY
        val maxLeftBound = (size.width - safeRightPx - pillW - edgeInset).coerceAtLeast(minLeftBound)
        val maxTopBound = (size.height - safeBottomPx - pillH - edgeInset).coerceAtLeast(minTopBound)
        val left = rawLeft.coerceIn(minLeftBound, maxLeftBound)
        val top = if (rawTop < minTopBound) {
            (cursorY + cursorOffsetY).coerceIn(minTopBound, maxTopBound)
        } else {
            rawTop.coerceIn(minTopBound, maxTopBound)
        }

        val topLeft = Offset(left, top)
        val pillSize = Size(pillW, pillH)
        when (frameStyle.cornerStyle) {
            HudOverlayCornerStyle.CHAMFER -> {
                buildChamferedRectPath(
                    path = framePath,
                    left = left,
                    top = top,
                    width = pillW,
                    height = pillH,
                    cutPx = cornerSizePx,
                )
                drawPath(path = framePath, color = frameStyle.fillColor)
                drawPath(
                    path = framePath,
                    color = frameStyle.borderColor,
                    style = Stroke(width = borderWidth),
                )
            }

            HudOverlayCornerStyle.SHARP -> {
                drawRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize)
                drawRect(
                    color = frameStyle.borderColor,
                    topLeft = topLeft,
                    size = pillSize,
                    style = Stroke(width = borderWidth),
                )
            }

            HudOverlayCornerStyle.ROUNDED -> {
                val radius = CornerRadius(cornerSizePx, cornerSizePx)
                drawRoundRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize, cornerRadius = radius)
                drawRoundRect(
                    color = frameStyle.borderColor,
                    topLeft = topLeft,
                    size = pillSize,
                    cornerRadius = radius,
                    style = Stroke(width = borderWidth),
                )
            }
        }
        drawText(
            textLayoutResult = textLayout,
            topLeft = Offset(left + padH, top + padV),
        )
    }
}

internal enum class HudOverlayCornerStyle {
    CHAMFER,
    SHARP,
    ROUNDED,
}

internal data class ViewportHoverTooltipFrameStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val fillColor: Color,
    val borderColor: Color,
    val borderWidthDp: Dp,
    val cornerSizeDp: Dp,
    val textColor: Color,
)

internal fun resolveViewportHoverTooltipFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): ViewportHoverTooltipFrameStyle = when {
    layout.look.card == CardStyle.CHAMFER -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.CHAMFER,
        fillColor = look.panelSurface,
        borderColor = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder,
        borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
        cornerSizeDp = layout.cornerSmall.coerceAtLeast(4.dp),
        textColor = look.cardContentColor,
    )

    layout.isSharpCorners -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.SHARP,
        fillColor = colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        borderColor = colorScheme.outlineVariant.copy(alpha = 0.65f),
        borderWidthDp = 1.dp,
        cornerSizeDp = 0.dp,
        textColor = colorScheme.onSurface,
    )

    else -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.ROUNDED,
        fillColor = colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        borderColor = colorScheme.outlineVariant.copy(alpha = 0.65f),
        borderWidthDp = 1.dp,
        cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
        textColor = colorScheme.onSurface,
    )
}

/**
 * Resets [path] and builds a closed 45-degree chamfered octagon within `[left, left + width]` by
 * `[top, top + height]` so callers can reuse a remembered [Path] instance per Canvas draw frame.
 */
internal fun buildChamferedRectPath(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
) {
    path.reset()
    val safeW = width.coerceAtLeast(0f)
    val safeH = height.coerceAtLeast(0f)
    val cut = cutPx.coerceIn(0f, minOf(safeW, safeH) * 0.25f)
    val right = left + safeW
    val bottom = top + safeH
    path.moveTo(left + cut, top)
    path.lineTo(right - cut, top)
    path.lineTo(right, top + cut)
    path.lineTo(right, bottom - cut)
    path.lineTo(right - cut, bottom)
    path.lineTo(left + cut, bottom)
    path.lineTo(left, bottom - cut)
    path.lineTo(left, top + cut)
    path.close()
}

internal data class MinimapResidentCalloutChrome(
    val containerColor: Color,
    val border: BorderStroke,
)

internal fun resolveMinimapResidentCalloutChrome(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): MinimapResidentCalloutChrome = MinimapResidentCalloutChrome(
    containerColor = if (layout.look.card == CardStyle.CHAMFER) {
        look.panelSurface
    } else {
        colorScheme.surfaceContainerHigh.copy(alpha = 0.90f)
    },
    border = look.panelBorder ?: look.borderStroke(color = colorScheme.outlineVariant.copy(alpha = 0.65f)),
)

@Composable
internal fun rememberMinimapResidentCalloutChrome(): MinimapResidentCalloutChrome {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    return remember(layout, look, cs) {
        resolveMinimapResidentCalloutChrome(layout = layout, look = look, colorScheme = cs)
    }
}

internal data class SafeRectGuideGeometry(
    val cornerStyle: HudOverlayCornerStyle,
    val cornerSizeDp: Dp,
)

internal fun resolveSafeRectGuideGeometry(layout: LayoutPack): SafeRectGuideGeometry = when {
    layout.look.card == CardStyle.CHAMFER -> SafeRectGuideGeometry(
        cornerStyle = HudOverlayCornerStyle.CHAMFER,
        cornerSizeDp = layout.cornerMedium.coerceAtLeast(8.dp),
    )

    layout.isSharpCorners -> SafeRectGuideGeometry(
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
        val tickLen = 14.dp.toPx()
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
