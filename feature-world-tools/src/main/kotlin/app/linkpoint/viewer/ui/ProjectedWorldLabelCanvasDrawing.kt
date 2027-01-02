package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.ui.components.LiquidGlassCanvasFrameCache
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame

fun DrawScope.drawGlyphRoundRect(
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerRadius: CornerRadius,
    style: DrawStyle = Fill,
) {
    val path = Path().apply {
        addRoundRect(RoundRect(rect = Rect(topLeft, size), cornerRadius = cornerRadius))
    }
    drawPath(path = path, color = color, style = style)
}

fun DrawScope.drawSpatialPinCategoryGlyph(
    category: SpatialPinCategory,
    topLeft: Offset,
    sizePx: Float,
    color: Color,
) {
    val cx = topLeft.x + sizePx * 0.5f
    val cy = topLeft.y + sizePx * 0.5f
    val stroke = Stroke(width = (sizePx * 0.12f).coerceAtLeast(1.2f), cap = StrokeCap.Round)
    when (category) {
        SpatialPinCategory.PHOTO_SPOT -> {
            drawGlyphRoundRect(
                color = color,
                topLeft = Offset(topLeft.x + sizePx * 0.1f, topLeft.y + sizePx * 0.24f),
                size = Size(sizePx * 0.8f, sizePx * 0.58f),
                cornerRadius = CornerRadius(sizePx * 0.14f, sizePx * 0.14f),
                style = stroke,
            )
            drawCircle(
                color = color,
                radius = sizePx * 0.16f,
                center = Offset(cx, cy + sizePx * 0.04f),
                style = stroke,
            )
        }

        SpatialPinCategory.BUILD_NOTE -> {
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.2f, topLeft.y + sizePx * 0.8f),
                end = Offset(topLeft.x + sizePx * 0.8f, topLeft.y + sizePx * 0.2f),
                strokeWidth = stroke.width * 1.2f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = color,
                radius = sizePx * 0.18f,
                center = Offset(topLeft.x + sizePx * 0.72f, topLeft.y + sizePx * 0.28f),
                style = stroke,
            )
        }

        SpatialPinCategory.LANDMARK -> {
            drawCircle(
                color = color,
                radius = sizePx * 0.38f,
                center = Offset(cx, cy),
                style = stroke,
            )
            drawLine(
                color = color,
                start = Offset(cx - sizePx * 0.16f, cy + sizePx * 0.16f),
                end = Offset(cx + sizePx * 0.18f, cy - sizePx * 0.18f),
                strokeWidth = stroke.width * 1.2f,
                cap = StrokeCap.Round,
            )
        }

        SpatialPinCategory.GENERAL -> {
            drawGlyphRoundRect(
                color = color,
                topLeft = Offset(topLeft.x + sizePx * 0.18f, topLeft.y + sizePx * 0.14f),
                size = Size(sizePx * 0.64f, sizePx * 0.72f),
                cornerRadius = CornerRadius(sizePx * 0.12f, sizePx * 0.12f),
                style = stroke,
            )
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.32f, topLeft.y + sizePx * 0.42f),
                end = Offset(topLeft.x + sizePx * 0.68f, topLeft.y + sizePx * 0.42f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.32f, topLeft.y + sizePx * 0.62f),
                end = Offset(topLeft.x + sizePx * 0.58f, topLeft.y + sizePx * 0.62f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Resolves the effective border color for [HudOverlayCornerStyle.SHARP] frames.
 *
 * When [frameStyle] requires an opaque border (`frameStyle.borderColor.alpha >= 1f`, such as
 * Brutalist or High Contrast profiles), clamps [borderColor] alpha to at least
 * `frameStyle.borderColor.alpha * alphaScale.coerceIn(0f, 1f)` so sub-opaque caller colors cannot
 * bypass the opaque border contract while preserving smooth fade-out scaling via [alphaScale].
 */
fun resolveSharpProjectedLabelBorderColor(
    frameStyle: ProjectedWorldLabelFrameStyle,
    borderColor: Color,
    alphaScale: Float = 1f,
): Color {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    val useOpaqueHudBorders = frameStyle.borderColor.alpha >= 1f
    if (useOpaqueHudBorders) {
        val minAlpha = (frameStyle.borderColor.alpha * clampedScale).coerceIn(0f, 1f)
        if (borderColor.alpha < minAlpha) {
            return borderColor.copy(alpha = minAlpha)
        }
    }
    return borderColor
}

/**
 * Draws a projected world label frame matching [frameStyle]'s corner style (`CHAMFER`, `SHARP`,
 * or `ROUNDED` with optional Frutiger Aero gloss), reusing [framePath] in place with zero
 * per-frame path allocations.
 */
fun DrawScope.drawProjectedLabelFrame(
    frameStyle: ProjectedWorldLabelFrameStyle,
    framePath: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    chamferCutPx: Float,
    cornerRadiusPx: Float,
    fillColor: Color,
    borderColor: Color,
    borderWidthPx: Float,
    useAeroGloss: Boolean,
    useFrostedGlass: Boolean = false,
    useAquaPorcelain: Boolean = false,
    glassEnabled: Boolean,
    aeroBaseColor: Color = fillColor,
    aeroBorderColor: Color = borderColor,
    alphaScale: Float = 1f,
    liquidGlassFrameCache: LiquidGlassCanvasFrameCache? = null,
) {
    when (frameStyle.cornerStyle) {
        HudOverlayCornerStyle.SHARP -> {
            val topLeft = Offset(left, top)
            val frameSize = Size(width, height)
            val sharpBorderColor = resolveSharpProjectedLabelBorderColor(
                frameStyle = frameStyle,
                borderColor = borderColor,
                alphaScale = alphaScale,
            )
            drawRect(color = fillColor, topLeft = topLeft, size = frameSize)
            if (!frameStyle.surfaceCornerFrame.ownsOuterBorder) {
                drawRect(
                    color = sharpBorderColor,
                    topLeft = topLeft,
                    size = frameSize,
                    style = Stroke(width = borderWidthPx),
                )
            }
            if (frameStyle.surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                val clampedScale = alphaScale.coerceIn(0f, 1f)
                val steppedAccent = if (frameStyle.cornerFrameAccentColor != Color.Unspecified) {
                    frameStyle.cornerFrameAccentColor.copy(
                        alpha = (frameStyle.cornerFrameAccentColor.alpha * clampedScale).coerceIn(0f, 1f),
                    )
                } else {
                    sharpBorderColor
                }
                drawArtDecoSteppedCornerFrame(
                    left = left,
                    top = top,
                    width = width,
                    height = height,
                    borderColor = sharpBorderColor,
                    accentColor = steppedAccent,
                    borderWidthPx = borderWidthPx.coerceAtLeast(1.dp.toPx()),
                )
            }
        }

        HudOverlayCornerStyle.CHAMFER -> {
            buildChamferedRectPath(
                path = framePath,
                left = left,
                top = top,
                width = width,
                height = height,
                cutPx = chamferCutPx,
                chamferMode = frameStyle.chamferMode,
                layoutDirection = layoutDirection,
            )
            drawPath(path = framePath, color = fillColor)
            drawPath(
                path = framePath,
                color = borderColor,
                style = Stroke(width = borderWidthPx),
            )
        }

        HudOverlayCornerStyle.ROUNDED -> {
            val topLeft = Offset(left, top)
            val frameSize = Size(width, height)
            if (!useAeroGloss && !useFrostedGlass && !useAquaPorcelain) {
                val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                drawRoundRect(
                    color = fillColor,
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = borderColor,
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadius = corner,
                    style = Stroke(width = borderWidthPx),
                )
            } else if (useAeroGloss) {
                drawFrutigerAeroCanvasGloss(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    base = aeroBaseColor,
                    accent = frameStyle.aeroAccent,
                    highlight = frameStyle.aeroHighlight,
                    glassEnabled = glassEnabled,
                    borderColor = aeroBorderColor,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                )
            } else if (useFrostedGlass) {
                drawLiquidGlassCanvasFrame(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    fillTint = aeroBaseColor,
                    highlight = frameStyle.frostedHighlight,
                    borderColor = aeroBorderColor,
                    isLight = frameStyle.frostedIsLight,
                    glassEnabled = glassEnabled,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                    drawCache = liquidGlassFrameCache,
                )
            } else {
                drawMacAquaPorcelainCanvasFrame(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    fillColor = aeroBaseColor,
                    highlight = frameStyle.aquaHighlight,
                    shadow = frameStyle.aquaShadow,
                    borderColor = aeroBorderColor,
                    isLight = frameStyle.aquaIsLight,
                    glassEnabled = glassEnabled,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                )
            }
        }
    }
}

/**
 * Draws the triangular speech-bubble pointer fill and border beneath a chat or voice caption
 * bubble, resetting and reusing [pointerPath] and [pointerBorderPath] in place.
 */
fun DrawScope.drawSpeechBubblePointer(
    pointerPath: Path,
    pointerBorderPath: Path,
    bubbleLeft: Float,
    bubbleTop: Float,
    bubbleWidth: Float,
    bubbleHeight: Float,
    anchorScreenX: Float,
    edgeInsetPx: Float,
    pointerWidthPx: Float,
    pointerHeightPx: Float,
    fillColor: Color,
    borderColor: Color,
    borderWidthPx: Float,
) {
    val minPointerCenter = bubbleLeft + edgeInsetPx + pointerWidthPx * 0.5f
    val maxPointerCenter = (bubbleLeft + bubbleWidth - edgeInsetPx - pointerWidthPx * 0.5f)
        .coerceAtLeast(minPointerCenter)
    val pointerCenterX = anchorScreenX.coerceIn(minPointerCenter, maxPointerCenter)
    val pointerBaseY = bubbleTop + bubbleHeight - borderWidthPx * 0.5f
    val pointerTipY = bubbleTop + bubbleHeight + pointerHeightPx
    pointerPath.reset()
    pointerPath.moveTo(pointerCenterX - pointerWidthPx * 0.5f, pointerBaseY)
    pointerPath.lineTo(pointerCenterX, pointerTipY)
    pointerPath.lineTo(pointerCenterX + pointerWidthPx * 0.5f, pointerBaseY)
    pointerPath.close()
    drawPath(path = pointerPath, color = fillColor)

    pointerBorderPath.reset()
    pointerBorderPath.moveTo(pointerCenterX - pointerWidthPx * 0.5f, pointerBaseY)
    pointerBorderPath.lineTo(pointerCenterX, pointerTipY)
    pointerBorderPath.lineTo(pointerCenterX + pointerWidthPx * 0.5f, pointerBaseY)
    drawPath(
        path = pointerBorderPath,
        color = borderColor,
        style = Stroke(width = borderWidthPx),
    )
}

/**
 * Draws a crisp vector microphone indicator inside a 3D voice caption bubble with zero
 * allocation overhead and full Canvas contrast control.
 */
fun DrawScope.drawVoiceBubbleMicrophoneGlyph(
    topLeft: Offset,
    sizePx: Float,
    color: Color,
) {
    if (sizePx <= 0f) return
    val centerX = topLeft.x + sizePx * 0.5f
    val strokePx = (sizePx * 0.11f).coerceAtLeast(1.25f)

    // Capsule body
    val capsuleW = sizePx * 0.36f
    val capsuleH = sizePx * 0.52f
    val capsuleLeft = centerX - capsuleW * 0.5f
    val capsuleTop = topLeft.y + sizePx * 0.06f
    drawGlyphRoundRect(
        color = color,
        topLeft = Offset(capsuleLeft, capsuleTop),
        size = Size(capsuleW, capsuleH),
        cornerRadius = CornerRadius(capsuleW * 0.5f, capsuleW * 0.5f),
    )

    // Cradle arc
    val arcW = sizePx * 0.66f
    val arcH = sizePx * 0.44f
    val arcLeft = centerX - arcW * 0.5f
    val arcTop = topLeft.y + sizePx * 0.28f
    drawArc(
        color = color,
        startAngle = 0f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(arcLeft, arcTop),
        size = Size(arcW, arcH),
        style = Stroke(width = strokePx, cap = StrokeCap.Round),
    )

    // Stem & base
    val stemTop = arcTop + arcH
    val stemBottom = topLeft.y + sizePx * 0.92f
    drawLine(
        color = color,
        start = Offset(centerX, stemTop),
        end = Offset(centerX, stemBottom),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(centerX - sizePx * 0.20f, stemBottom),
        end = Offset(centerX + sizePx * 0.20f, stemBottom),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
    )
}

/**
 * Draws the compact leading spatial voice indicator inside an avatar nameplate pill:
 * - Speaking (`voiceSpeaking == true` and `band >= 1`): colored dot + 1 to 3 concentric curved
 *   sound-wave arcs scaled by discrete amplitude band.
 * - Muted (`voiceMuted == true`): neutral dot with a diagonal slash.
 * - Idle voice-enabled: compact neutral dot.
 */
fun DrawScope.drawNameplateVoiceIndicator(
    topLeft: Offset,
    widthPx: Float,
    heightPx: Float,
    voiceSpeaking: Boolean,
    voiceMuted: Boolean,
    voiceBand: Int,
    color: Color,
) {
    if (widthPx <= 0f || heightPx <= 0f) return
    val centerY = topLeft.y + heightPx * 0.5f
    val strokePx = (heightPx * 0.11f).coerceAtLeast(1.3f)

    if (voiceMuted) {
        val centerX = topLeft.x + widthPx * 0.5f
        val dotRadius = (minOf(widthPx, heightPx) * 0.26f).coerceAtLeast(2.2f)
        drawCircle(
            color = color.copy(alpha = color.alpha * 0.72f),
            radius = dotRadius,
            center = Offset(centerX, centerY),
        )
        val slashHalf = minOf(widthPx, heightPx) * 0.36f
        drawLine(
            color = color,
            start = Offset(centerX - slashHalf, centerY + slashHalf),
            end = Offset(centerX + slashHalf, centerY - slashHalf),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
        return
    }

    if (!voiceSpeaking || voiceBand <= 0) {
        val centerX = topLeft.x + widthPx * 0.5f
        val dotRadius = (minOf(widthPx, heightPx) * 0.28f).coerceAtLeast(2.2f)
        drawCircle(
            color = color.copy(alpha = color.alpha * 0.75f),
            radius = dotRadius,
            center = Offset(centerX, centerY),
        )
        return
    }

    val dotRadius = (heightPx * 0.28f).coerceAtLeast(2.5f)
    val dotCenterX = topLeft.x + dotRadius
    drawCircle(
        color = color,
        radius = dotRadius,
        center = Offset(dotCenterX, centerY),
    )

    val arcCount = voiceBand.coerceIn(1, 3)
    val arcOriginX = dotCenterX + dotRadius * 0.35f
    val maxArcRadius = (topLeft.x + widthPx - strokePx * 0.5f - arcOriginX).coerceAtLeast(dotRadius)
    val step = maxArcRadius / 3f
    for (arcIndex in 1..arcCount) {
        val radius = step * arcIndex
        val arcAlpha = when (arcIndex) {
            1 -> color.alpha
            2 -> color.alpha * 0.88f
            else -> color.alpha * 0.76f
        }
        drawArc(
            color = color.copy(alpha = arcAlpha),
            startAngle = -42f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = Offset(arcOriginX - radius, centerY - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}
