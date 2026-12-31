package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook

internal const val HUD_SAFE_RECT_HALO_ALPHA: Float = 0.94f

internal data class SafeRectGuideGeometry(
    val cornerStyle: HudOverlayCornerStyle,
    val cornerSizeDp: Dp,
)

/** Resolved dual-layer foreground and halo colors for [World3dHudSafeRectGuide]. */
internal data class World3dHudSafeRectGuideColors(
    val guideFrame: Color,
    val guideFrameHalo: Color,
    val cornerTick: Color,
    val cornerTickHalo: Color,
)

/**
 * Resolves contrasting dual-layer foreground and halo colors for [World3dHudSafeRectGuide] so the
 * safe-area dashed frame and corner ticks maintain >= 3.0:1 non-text contrast over both bright and
 * dark 3D scenes across all 64 palettes.
 */
internal fun resolveWorld3dHudSafeRectGuideColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): World3dHudSafeRectGuideColors {
    val halo = ColorContrast.bestOnColor(
        container = colorScheme.primary,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    ).copy(alpha = HUD_SAFE_RECT_HALO_ALPHA)
    val foreground = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = halo,
        minRatio = chromeFloor,
    )
    return World3dHudSafeRectGuideColors(
        guideFrame = foreground,
        guideFrameHalo = halo,
        cornerTick = foreground,
        cornerTickHalo = halo,
    )
}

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
    val extra = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val guideGeometry = remember(layout) { resolveSafeRectGuideGeometry(layout) }
    val colors = remember(cs, extra, look.chromeFloor) {
        resolveWorld3dHudSafeRectGuideColors(cs, extra, chromeFloor = look.chromeFloor)
    }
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
        val guideHaloPadPx = 2.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
        val dashedHaloStroke = Stroke(
            width = strokePx + guideHaloPadPx,
            pathEffect = dashEffect,
        )
        val dashedStroke = Stroke(
            width = strokePx,
            pathEffect = dashEffect,
        )
        val maxTickReach = minOf(rectW, rectH) * 0.45f
        val tickLen = minOf(14.dp.toPx(), maxTickReach)
        val tickStroke = 2.dp.toPx()
        val tickHaloStroke = tickStroke + 2.dp.toPx()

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
                drawPath(path = framePath, color = colors.guideFrameHalo, style = dashedHaloStroke)
                drawPath(path = framePath, color = colors.guideFrame, style = dashedStroke)
                val armEnd = maxOf(tickLen, cutPx + 6.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
                drawSafeRectChamferTicks(
                    color = colors.cornerTickHalo,
                    strokeWidth = tickHaloStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cutPx = cutPx,
                    armEnd = armEnd,
                )
                drawSafeRectChamferTicks(
                    color = colors.cornerTick,
                    strokeWidth = tickStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cutPx = cutPx,
                    armEnd = armEnd,
                )
            }

            HudOverlayCornerStyle.SHARP -> {
                drawRect(
                    color = colors.guideFrameHalo,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    style = dashedHaloStroke,
                )
                drawRect(
                    color = colors.guideFrame,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    style = dashedStroke,
                )
                drawSafeRectStandardTicks(
                    color = colors.cornerTickHalo,
                    strokeWidth = tickHaloStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerOffset = 0f,
                    armEnd = tickLen,
                )
                drawSafeRectStandardTicks(
                    color = colors.cornerTick,
                    strokeWidth = tickStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerOffset = 0f,
                    armEnd = tickLen,
                )
            }

            HudOverlayCornerStyle.ROUNDED -> {
                val cornerRad = guideGeometry.cornerSizeDp.toPx()
                val armEnd = maxOf(tickLen, cornerRad + 2.dp.toPx()).coerceAtMost(minOf(rectW, rectH) * 0.5f)
                drawRoundRect(
                    color = colors.guideFrameHalo,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(cornerRad, cornerRad),
                    style = dashedHaloStroke,
                )
                drawRoundRect(
                    color = colors.guideFrame,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(cornerRad, cornerRad),
                    style = dashedStroke,
                )
                drawSafeRectStandardTicks(
                    color = colors.cornerTickHalo,
                    strokeWidth = tickHaloStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerOffset = cornerRad,
                    armEnd = armEnd,
                )
                drawSafeRectStandardTicks(
                    color = colors.cornerTick,
                    strokeWidth = tickStroke,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerOffset = cornerRad,
                    armEnd = armEnd,
                )
            }
        }
    }
}

private fun DrawScope.drawSafeRectChamferTicks(
    color: Color,
    strokeWidth: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cutPx: Float,
    armEnd: Float,
) {
    // Top-left chamfer bevel + aligned ticks
    drawLine(color, Offset(left, top + cutPx), Offset(left + cutPx, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, top + cutPx), Offset(left, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cutPx, top), Offset(left + armEnd, top), strokeWidth, cap = StrokeCap.Square)
    // Top-right chamfer bevel + aligned ticks
    drawLine(color, Offset(right - cutPx, top), Offset(right, top + cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, top), Offset(right - cutPx, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, top + cutPx), Offset(right, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    // Bottom-left chamfer bevel + aligned ticks
    drawLine(color, Offset(left, bottom - cutPx), Offset(left + cutPx, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, bottom - armEnd), Offset(left, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cutPx, bottom), Offset(left + armEnd, bottom), strokeWidth, cap = StrokeCap.Square)
    // Bottom-right chamfer bevel + aligned ticks
    drawLine(color, Offset(right - cutPx, bottom), Offset(right, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, bottom), Offset(right - cutPx, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, bottom - armEnd), Offset(right, bottom - cutPx), strokeWidth, cap = StrokeCap.Square)
}

private fun DrawScope.drawSafeRectStandardTicks(
    color: Color,
    strokeWidth: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerOffset: Float,
    armEnd: Float,
) {
    drawLine(color, Offset(left, top + cornerOffset), Offset(left, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cornerOffset, top), Offset(left + armEnd, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, top), Offset(right - cornerOffset, top), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, top + cornerOffset), Offset(right, top + armEnd), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left, bottom - armEnd), Offset(left, bottom - cornerOffset), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(left + cornerOffset, bottom), Offset(left + armEnd, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right - armEnd, bottom), Offset(right - cornerOffset, bottom), strokeWidth, cap = StrokeCap.Square)
    drawLine(color, Offset(right, bottom - armEnd), Offset(right, bottom - cornerOffset), strokeWidth, cap = StrokeCap.Square)
}
