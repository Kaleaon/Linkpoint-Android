package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.LiquidGlassCanvasFrameCache
import app.linkpoint.viewer.ui.components.ResolvedBevel3DColors
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame
import app.linkpoint.viewer.ui.components.drawMiteredBevelRing
import app.linkpoint.viewer.ui.components.resolveBevel3DColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.ui.components.resolveRoundedTactileBevelPalette
import app.linkpoint.viewer.world.ViewportHoverTarget
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

data class ViewportHoverTooltipCompositionMetrics(
    var overlayCompositions: Int = 0,
    var textMeasurements: Int = 0,
)

val LocalViewportHoverTooltipCompositionMetrics =
    staticCompositionLocalOf<ViewportHoverTooltipCompositionMetrics?> { null }

private data class HoverTooltipTextCacheKey(
    val label: String,
    val textStyle: TextStyle,
    val maxTextWidth: Int,
)

internal class HoverTooltipTextLayoutCache {
    private var cachedKey: HoverTooltipTextCacheKey? = null
    private var cachedResult: TextLayoutResult? = null

    fun getOrMeasure(
        label: String,
        textStyle: TextStyle,
        maxTextWidth: Int,
        measure: () -> TextLayoutResult,
    ): TextLayoutResult {
        val key = HoverTooltipTextCacheKey(
            label = label,
            textStyle = textStyle,
            maxTextWidth = maxTextWidth,
        )
        val existing = cachedResult
        if (existing != null && cachedKey == key) {
            return existing
        }
        val measured = measure()
        cachedKey = key
        cachedResult = measured
        return measured
    }
}

/**
 * Lightweight, non-interactive 2D Compose overlay rendering a transient tooltip near the
 * physical mouse cursor when hovering over an in-world object, avatar, or worn HUD prim.
 *
 * Isolates [hoveredTargetFlow] collection inside this leaf composable and defers cursor coordinate
 * and label reads to the [Canvas] draw phase so mouse hover updates never trigger recomposition
 * of `WorldScreen` or this overlay, intercept zero pointer events, and add zero TalkBack nodes.
 */
@Composable
fun ViewportHoverTooltipOverlay(
    hoveredTargetFlow: StateFlow<ViewportHoverTarget?>,
    visible: Boolean,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    if (!visible) return

    val compositionMetrics = LocalViewportHoverTooltipCompositionMetrics.current
    if (compositionMetrics != null) {
        compositionMetrics.overlayCompositions++
    }

    val targetState = hoveredTargetFlow.collectAsStateWithLifecycle()
    val hasVisibleLabel by remember(targetState) {
        derivedStateOf { !targetState.value?.label.isNullOrBlank() }
    }
    if (!hasVisibleLabel) return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val linkpointDensity = LocalLinkpointDensity.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = 16)
    val textLayoutCache = remember { HoverTooltipTextLayoutCache() }
    val frameStyle = remember(layout, look, cs, lp, glassEnabled) {
        resolveViewportHoverTooltipFrameStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
            extraColors = lp,
            glassEnabled = glassEnabled,
        )
    }
    val tooltipSpacing = remember(linkpointDensity) {
        resolveViewportHoverTooltipSpacing(linkpointDensity)
    }
    val textStyle = remember(typography, frameStyle.textColor) {
        typography.labelMedium.copy(
            fontWeight = FontWeight.Medium,
            color = frameStyle.textColor,
        )
    }
    val framePath = remember { Path() }
    val bevelTopLeftPath = remember { Path() }
    val bevelBottomRightPath = remember { Path() }
    val cornerFramePath = remember { Path() }
    val liquidGlassFrameCache = remember { LiquidGlassCanvasFrameCache() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_mouse_hover_tooltip"),
    ) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val target = targetState.value ?: return@Canvas
        val label = target.label.takeIf { it.isNotBlank() } ?: return@Canvas
        val cursorX = target.screenX
        val cursorY = target.screenY
        val padH = tooltipSpacing.horizontalPaddingDp.toPx()
        val padV = tooltipSpacing.verticalPaddingDp.toPx()
        val edgeInset = tooltipSpacing.edgeInsetDp.toPx()
        val minLeftBound = safeLeftPx + edgeInset
        val minTopBound = safeTopPx + edgeInset
        val cursorOffsetX = 14.dp.toPx()
        val cursorOffsetY = 18.dp.toPx()
        val cornerSizePx = frameStyle.cornerSizeDp.toPx()
        val borderWidth = frameStyle.borderWidthDp.toPx()
        val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
        val maxPillWidth = minOf(240.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxTextWidth = (maxPillWidth - padH * 2f).roundToInt().coerceAtLeast(16)

        val textLayout = textLayoutCache.getOrMeasure(
            label = label,
            textStyle = textStyle,
            maxTextWidth = maxTextWidth,
        ) {
            if (compositionMetrics != null) {
                compositionMetrics.textMeasurements++
            }
            textMeasurer.measure(
                text = AnnotatedString(label),
                style = textStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = maxTextWidth),
            )
        }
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
        val drawFlatOuterBorder = borderWidth > 0f && !frameStyle.surfaceCornerFrame.ownsOuterBorder
        when (frameStyle.cornerStyle) {
            HudOverlayCornerStyle.CHAMFER -> {
                buildChamferedRectPath(
                    path = framePath,
                    left = left,
                    top = top,
                    width = pillW,
                    height = pillH,
                    cutPx = cornerSizePx,
                    chamferMode = frameStyle.chamferMode,
                    layoutDirection = layoutDirection,
                )
                drawPath(path = framePath, color = frameStyle.fillColor)
                if (drawFlatOuterBorder) {
                    drawPath(
                        path = framePath,
                        color = frameStyle.borderColor,
                        style = Stroke(width = borderWidth),
                    )
                }
            }

            HudOverlayCornerStyle.ROUNDED -> {
                if (!frameStyle.useAeroGloss && !frameStyle.useFrostedGlass && !frameStyle.useAquaPorcelain) {
                    val radius = CornerRadius(cornerSizePx, cornerSizePx)
                    drawRoundRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize, cornerRadius = radius)
                    if (frameStyle.useRoundedTactileBevel && !frameStyle.bevelHighContrast) {
                        val bevelPalette = resolveRoundedTactileBevelPalette(
                            isLight = frameStyle.bevelIsLight,
                            highlight = frameStyle.bevelHighlight,
                            shadow = frameStyle.bevelShadow,
                            raised = true,
                            enabled = true,
                            highContrast = false,
                        )
                        drawRoundRect(
                            brush = buildTooltipRoundedBevelSheenBrush(bevelPalette.topSheen, bevelPalette.bottomSheen, top, top + pillH),
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = radius,
                        )
                        drawTooltipRoundedBevelHighlights(left, top, pillW, pillH, cornerSizePx, borderWidth, bevelPalette.topArc, bevelPalette.bottomArc)
                    }
                    if (drawFlatOuterBorder) {
                        drawRoundRect(
                            color = frameStyle.borderColor,
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = radius,
                            style = Stroke(width = borderWidth),
                        )
                    }
                } else if (frameStyle.useAeroGloss) {
                    drawFrutigerAeroCanvasGloss(
                        topLeft = topLeft,
                        size = pillSize,
                        cornerRadiusPx = cornerSizePx,
                        base = frameStyle.fillColor,
                        accent = frameStyle.aeroAccent,
                        highlight = frameStyle.aeroHighlight,
                        glassEnabled = glassEnabled,
                        borderColor = frameStyle.borderColor,
                        borderWidthPx = borderWidth,
                        drawRim = !frameStyle.surfaceCornerFrame.ownsOuterBorder,
                    )
                } else if (frameStyle.useFrostedGlass) {
                    drawLiquidGlassCanvasFrame(
                        topLeft = topLeft,
                        size = pillSize,
                        cornerRadiusPx = cornerSizePx,
                        fillTint = frameStyle.fillColor,
                        highlight = frameStyle.frostedHighlight,
                        borderColor = frameStyle.borderColor,
                        isLight = frameStyle.frostedIsLight,
                        glassEnabled = glassEnabled,
                        borderWidthPx = borderWidth,
                        drawRim = !frameStyle.surfaceCornerFrame.ownsOuterBorder,
                        drawCache = liquidGlassFrameCache,
                    )
                } else {
                    drawMacAquaPorcelainCanvasFrame(
                        topLeft = topLeft,
                        size = pillSize,
                        cornerRadiusPx = cornerSizePx,
                        fillColor = frameStyle.fillColor,
                        highlight = frameStyle.aquaHighlight,
                        shadow = frameStyle.aquaShadow,
                        borderColor = frameStyle.borderColor,
                        isLight = frameStyle.aquaIsLight,
                        glassEnabled = glassEnabled,
                        borderWidthPx = borderWidth,
                    )
                }
            }

            HudOverlayCornerStyle.SHARP -> {
                drawRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize)
                if (frameStyle.useSharpBevel3D && !frameStyle.bevelHighContrast) {
                    drawTooltipSharpBevel3D(
                        left = left,
                        top = top,
                        width = pillW,
                        height = pillH,
                        borderWidthPx = borderWidth,
                        frameStyle = frameStyle,
                        topLeftPath = bevelTopLeftPath,
                        bottomRightPath = bevelBottomRightPath,
                    )
                } else if (drawFlatOuterBorder) {
                    drawRect(
                        color = frameStyle.borderColor,
                        topLeft = topLeft,
                        size = pillSize,
                        style = Stroke(width = borderWidth),
                    )
                }
            }
        }
        if (frameStyle.surfaceCornerFrame != SurfaceCornerFrame.NONE) {
            drawTooltipSurfaceCornerFrame(
                surfaceCornerFrame = frameStyle.surfaceCornerFrame,
                left = left,
                top = top,
                width = pillW,
                height = pillH,
                cornerSizePx = cornerSizePx,
                borderColor = frameStyle.borderColor,
                accentColor = frameStyle.cornerFrameAccentColor,
                borderWidthPx = borderWidth.coerceAtLeast(1.dp.toPx()),
                reusablePath = cornerFramePath,
                chamferMode = frameStyle.chamferMode,
                layoutDirection = layoutDirection,
            )
        }
        drawText(
            textLayoutResult = textLayout,
            topLeft = Offset(left + padH, top + padV),
        )
    }
}

fun resolveTooltipSharpBevelColors(
    frameStyle: ViewportHoverTooltipFrameStyle,
): ResolvedBevel3DColors = resolveBevel3DColors(
    isLight = frameStyle.bevelIsLight,
    specularHighlight = frameStyle.bevelHighlight,
    surfaceBright = frameStyle.bevelSurfaceBright,
    scrim = frameStyle.bevelShadow,
    hostSurfaces = listOf(frameStyle.fillColor.copy(alpha = 1f)),
    highContrast = frameStyle.bevelHighContrast,
)

private fun DrawScope.drawTooltipSharpBevel3D(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    borderWidthPx: Float,
    frameStyle: ViewportHoverTooltipFrameStyle,
    topLeftPath: Path,
    bottomRightPath: Path,
) {
    val bevelColors = resolveTooltipSharpBevelColors(frameStyle)
    val bevelThickness = borderWidthPx.coerceAtLeast(1.dp.toPx())
    translate(left = left, top = top) {
        drawMiteredBevelRing(
            width = width,
            height = height,
            inset = 0f,
            thickness = bevelThickness,
            topLeftColor = bevelColors.outerLight,
            bottomRightColor = bevelColors.outerDark,
            topLeftPath = topLeftPath,
            bottomRightPath = bottomRightPath,
        )
        if (width > bevelThickness * 4f && height > bevelThickness * 4f) {
            drawMiteredBevelRing(
                width = width,
                height = height,
                inset = bevelThickness,
                thickness = bevelThickness,
                topLeftColor = bevelColors.innerLight,
                bottomRightColor = bevelColors.innerDark,
                topLeftPath = topLeftPath,
                bottomRightPath = bottomRightPath,
            )
        }
    }
}

private fun buildTooltipRoundedBevelSheenBrush(
    topSheen: Color,
    bottomSheen: Color,
    startY: Float,
    endY: Float,
): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to topSheen,
        0.5f to Color.Transparent,
        1.0f to bottomSheen,
    ),
    startY = startY,
    endY = endY,
)

private fun DrawScope.drawTooltipRoundedBevelHighlights(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerSizePx: Float,
    borderWidthPx: Float,
    topArcColor: Color,
    bottomArcColor: Color,
) {
    val rimInset = borderWidthPx.coerceAtLeast(1.dp.toPx())
    val horizontalInset = cornerSizePx.coerceIn(rimInset, width * 0.45f)
    if (width > horizontalInset * 2f + 2f && height > rimInset * 3f) {
        drawLine(
            color = topArcColor,
            start = Offset(left + horizontalInset, top + rimInset),
            end = Offset(left + width - horizontalInset, top + rimInset),
            strokeWidth = rimInset,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = bottomArcColor,
            start = Offset(left + horizontalInset, top + height - rimInset),
            end = Offset(left + width - horizontalInset, top + height - rimInset),
            strokeWidth = rimInset,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Emits zero-allocation line segments for [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS] on hover
 * tooltips, drawing diagonal chamfers and ticks only on corners cut by [chamferMode] and
 * [layoutDirection] while skipping uncut flat corners to match `Modifier.cyberpunkCornerTicks`.
 */
inline fun forEachTooltipCyberpunkCornerTickSegment(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerSizePx: Float,
    minCutPx: Float,
    armLengthPx: Float,
    strokeWidthPx: Float,
    chamferMode: ChamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    onSegment: (startX: Float, startY: Float, endX: Float, endY: Float) -> Unit,
) {
    if (width <= 2f || height <= 2f || chamferMode == ChamferMode.NONE) return
    val right = left + width
    val bottom = top + height
    val minDim = minOf(width, height)
    val maxCut = minDim * 0.25f
    val cut = cornerSizePx.coerceIn(minOf(minCutPx.coerceAtLeast(0f), maxCut), maxCut)
    if (cut <= 0f) return
    val arm = armLengthPx.coerceAtLeast(0f).coerceAtMost(minDim * 0.25f)
    val tickHalf = strokeWidthPx.coerceAtLeast(1f) * 0.5f
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val cutTopLeft = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> isRtl
        ChamferMode.NONE -> false
    }
    val cutTopRight = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> !isRtl
        ChamferMode.NONE -> false
    }
    val cutBottomLeft = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> !isRtl
        ChamferMode.NONE -> false
    }
    val cutBottomRight = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> isRtl
        ChamferMode.NONE -> false
    }
    if (cutTopLeft) {
        onSegment(left + tickHalf, top + cut, left + cut, top + tickHalf)
        onSegment(left + cut, top + tickHalf, left + cut + arm, top + tickHalf)
        onSegment(left + tickHalf, top + cut, left + tickHalf, top + cut + arm)
    }
    if (cutTopRight) {
        onSegment(right - cut, top + tickHalf, right - tickHalf, top + cut)
        onSegment(right - cut - arm, top + tickHalf, right - cut, top + tickHalf)
        onSegment(right - tickHalf, top + cut, right - tickHalf, top + cut + arm)
    }
    if (cutBottomLeft) {
        onSegment(left + tickHalf, bottom - cut, left + cut, bottom - tickHalf)
        onSegment(left + cut, bottom - tickHalf, left + cut + arm, bottom - tickHalf)
        onSegment(left + tickHalf, bottom - cut - arm, left + tickHalf, bottom - cut)
    }
    if (cutBottomRight) {
        onSegment(right - cut, bottom - tickHalf, right - tickHalf, bottom - cut)
        onSegment(right - cut - arm, bottom - tickHalf, right - cut, bottom - tickHalf)
        onSegment(right - tickHalf, bottom - cut - arm, right - tickHalf, bottom - cut)
    }
}

/**
 * Pure, JVM-testable line segment list matching [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS]
 * inside [drawTooltipSurfaceCornerFrame].
 */
fun resolveTooltipCyberpunkCornerTickSegments(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerSizePx: Float,
    minCutPx: Float = 2f,
    armLengthPx: Float = 6f,
    strokeWidthPx: Float = 1.5f,
    chamferMode: ChamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): List<Pair<Offset, Offset>> = buildList(12) {
    forEachTooltipCyberpunkCornerTickSegment(
        left = left,
        top = top,
        width = width,
        height = height,
        cornerSizePx = cornerSizePx,
        minCutPx = minCutPx,
        armLengthPx = armLengthPx,
        strokeWidthPx = strokeWidthPx,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    ) { startX, startY, endX, endY ->
        val _ = add(Offset(startX, startY) to Offset(endX, endY))
    }
}

private fun DrawScope.drawTooltipSurfaceCornerFrame(
    surfaceCornerFrame: SurfaceCornerFrame,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cornerSizePx: Float,
    borderColor: Color,
    accentColor: Color,
    borderWidthPx: Float,
    reusablePath: Path,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = this.layoutDirection,
) {
    if (width <= 2f || height <= 2f) return
    val resolvedAccent = if (accentColor != Color.Unspecified) accentColor else borderColor
    val right = left + width
    val bottom = top + height
    val minDim = minOf(width, height)
    val sw = borderWidthPx.coerceAtLeast(1f)

    when (surfaceCornerFrame) {
        SurfaceCornerFrame.NONE -> Unit

        SurfaceCornerFrame.PIP_BOY_BRACKETS -> {
            val bracketSw = maxOf(sw, 1.5.dp.toPx())
            val bracketHalf = bracketSw * 0.5f
            val arm = 6.dp.toPx().coerceAtMost(minDim * 0.35f)
            // Top-left
            drawLine(resolvedAccent, Offset(left + bracketHalf, top + bracketHalf), Offset(left + arm, top + bracketHalf), bracketSw)
            drawLine(resolvedAccent, Offset(left + bracketHalf, top + bracketHalf), Offset(left + bracketHalf, top + arm), bracketSw)
            // Top-right
            drawLine(resolvedAccent, Offset(right - arm, top + bracketHalf), Offset(right - bracketHalf, top + bracketHalf), bracketSw)
            drawLine(resolvedAccent, Offset(right - bracketHalf, top + bracketHalf), Offset(right - bracketHalf, top + arm), bracketSw)
            // Bottom-left
            drawLine(resolvedAccent, Offset(left + bracketHalf, bottom - bracketHalf), Offset(left + arm, bottom - bracketHalf), bracketSw)
            drawLine(resolvedAccent, Offset(left + bracketHalf, bottom - arm), Offset(left + bracketHalf, bottom - bracketHalf), bracketSw)
            // Bottom-right
            drawLine(resolvedAccent, Offset(right - arm, bottom - bracketHalf), Offset(right - bracketHalf, bottom - bracketHalf), bracketSw)
            drawLine(resolvedAccent, Offset(right - bracketHalf, bottom - arm), Offset(right - bracketHalf, bottom - bracketHalf), bracketSw)
        }

        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
            drawArtDecoSteppedCornerFrame(
                left = left,
                top = top,
                width = width,
                height = height,
                borderColor = borderColor,
                accentColor = resolvedAccent,
                borderWidthPx = sw,
            )
        }

        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> {
            val tickSw = maxOf(sw, 1.5.dp.toPx())
            forEachTooltipCyberpunkCornerTickSegment(
                left = left,
                top = top,
                width = width,
                height = height,
                cornerSizePx = cornerSizePx,
                minCutPx = 2.dp.toPx(),
                armLengthPx = 6.dp.toPx(),
                strokeWidthPx = tickSw,
                chamferMode = chamferMode,
                layoutDirection = layoutDirection,
            ) { startX, startY, endX, endY ->
                drawLine(resolvedAccent, Offset(startX, startY), Offset(endX, endY), tickSw)
            }
        }

        SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> {
            // Owns outer perimeter: draw chamfered corner brackets + compact top-center chevron notches.
            val bracketSw = maxOf(sw, 1.5.dp.toPx())
            val bracketHalf = bracketSw * 0.5f
            val cut = cornerSizePx.coerceIn(2.dp.toPx(), minDim * 0.30f)
            val arm = (cut * 1.4f).coerceAtMost(minDim * 0.35f)
            // Top-left
            drawLine(borderColor, Offset(left + bracketHalf, top + bracketHalf + cut), Offset(left + bracketHalf + cut, top + bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(left + bracketHalf + cut, top + bracketHalf), Offset(left + bracketHalf + cut + arm, top + bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(left + bracketHalf, top + bracketHalf + cut), Offset(left + bracketHalf, top + bracketHalf + cut + arm), bracketSw, StrokeCap.Square)
            // Top-right
            drawLine(borderColor, Offset(right - bracketHalf - cut, top + bracketHalf), Offset(right - bracketHalf, top + bracketHalf + cut), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(right - bracketHalf - cut - arm, top + bracketHalf), Offset(right - bracketHalf - cut, top + bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(right - bracketHalf, top + bracketHalf + cut), Offset(right - bracketHalf, top + bracketHalf + cut + arm), bracketSw, StrokeCap.Square)
            // Bottom-left
            drawLine(borderColor, Offset(left + bracketHalf, bottom - bracketHalf - cut), Offset(left + bracketHalf + cut, bottom - bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(left + bracketHalf + cut, bottom - bracketHalf), Offset(left + bracketHalf + cut + arm, bottom - bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(left + bracketHalf, bottom - bracketHalf - cut - arm), Offset(left + bracketHalf, bottom - bracketHalf - cut), bracketSw, StrokeCap.Square)
            // Bottom-right
            drawLine(borderColor, Offset(right - bracketHalf - cut, bottom - bracketHalf), Offset(right - bracketHalf, bottom - bracketHalf - cut), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(right - bracketHalf - cut - arm, bottom - bracketHalf), Offset(right - bracketHalf - cut, bottom - bracketHalf), bracketSw, StrokeCap.Square)
            drawLine(borderColor, Offset(right - bracketHalf, bottom - bracketHalf - cut - arm), Offset(right - bracketHalf, bottom - bracketHalf - cut), bracketSw, StrokeCap.Square)

            if (width >= 56.dp.toPx() && height >= 16.dp.toPx()) {
                val notchW = 6.dp.toPx()
                val notchH = 2.dp.toPx()
                val notchGap = 3.dp.toPx()
                val totalNotchW = notchW * 3f + notchGap * 2f
                val startX = left + (width - totalNotchW) * 0.5f
                val tip = 1.5.dp.toPx()
                val notchTop = top + bracketSw
                for (i in 0 until 3) {
                    val nx = startX + i * (notchW + notchGap)
                    reusablePath.rewind()
                    reusablePath.moveTo(nx, notchTop)
                    reusablePath.lineTo(nx + notchW, notchTop)
                    reusablePath.lineTo(nx + notchW - tip, notchTop + notchH)
                    reusablePath.lineTo(nx + tip, notchTop + notchH)
                    reusablePath.close()
                    val alpha = if (i == 1) 1f else 0.72f
                    drawPath(path = reusablePath, color = resolvedAccent.copy(alpha = alpha))
                }
            }
        }
    }
}

data class ViewportHoverTooltipSpacing(
    val horizontalPaddingDp: Dp,
    val verticalPaddingDp: Dp,
    val edgeInsetDp: Dp,
)

fun resolveViewportHoverTooltipSpacing(
    densityTokens: ResolvedDensityTokens,
): ViewportHoverTooltipSpacing = ViewportHoverTooltipSpacing(
    horizontalPaddingDp = densityTokens.textButtonHorizontalPadding + 2.dp,
    verticalPaddingDp = densityTokens.microSpacing + 1.dp,
    edgeInsetDp = densityTokens.compactSpacing + 2.dp,
)

data class ViewportHoverTooltipFrameStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val fillColor: Color,
    val borderColor: Color,
    val borderWidthDp: Dp,
    val cornerSizeDp: Dp,
    val textColor: Color,
    val useAeroGloss: Boolean = false,
    val aeroAccent: Color = Color.Unspecified,
    val aeroHighlight: Color = Color.Unspecified,
    val useFrostedGlass: Boolean = false,
    val frostedHighlight: Color = Color.Unspecified,
    val frostedIsLight: Boolean = false,
    val useAquaPorcelain: Boolean = false,
    val aquaHighlight: Color = Color.Unspecified,
    val aquaShadow: Color = Color.Unspecified,
    val aquaIsLight: Boolean = false,
    val useSharpBevel3D: Boolean = false,
    val useRoundedTactileBevel: Boolean = false,
    val bevelIsLight: Boolean = false,
    val bevelHighlight: Color = Color.Unspecified,
    val bevelSurfaceBright: Color = Color.Unspecified,
    val bevelShadow: Color = Color.Unspecified,
    val bevelHighContrast: Boolean = false,
    val surfaceCornerFrame: SurfaceCornerFrame = SurfaceCornerFrame.NONE,
    val cornerFrameAccentColor: Color = Color.Unspecified,
    val chamferMode: ChamferMode = ChamferMode.NONE,
)

private fun resolveTooltipCornerFrameAccentColor(
    surfaceCornerFrame: SurfaceCornerFrame,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    fillColor: Color,
    fallbackBorderColor: Color,
): Color {
    if (surfaceCornerFrame == SurfaceCornerFrame.NONE) return Color.Unspecified
    val candidate = when (surfaceCornerFrame) {
        SurfaceCornerFrame.PIP_BOY_BRACKETS,
        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
        SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
        -> colorScheme.primary

        SurfaceCornerFrame.NONE -> fallbackBorderColor
    }
    return ColorContrast.ensureMinContrast(
        fg = candidate,
        bg = fillColor.copy(alpha = 1f),
        minRatio = look.chromeFloor,
    )
}

fun resolveViewportHoverTooltipFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): ViewportHoverTooltipFrameStyle {
    val surfaceCornerFrame = look.toolPanelChrome.surfaceCornerFrame
    val effectiveGlass = glassEnabled && !look.highContrast

    val resolved = when {
        layout.look.card == CardStyle.CHAMFER -> {
            val fill = if (effectiveGlass) look.panelSurface else look.panelSurface.copy(alpha = 1f)
            val rawBorder = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val border = if (look.highContrast) {
                ColorContrast.ensureMinContrast(rawBorder, fill.copy(alpha = 1f), look.chromeFloor)
            } else {
                rawBorder
            }
            val text = if (look.highContrast) {
                ColorContrast.ensureMinContrast(look.cardContentColor, fill.copy(alpha = 1f), look.textFloor)
            } else {
                look.cardContentColor
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.CHAMFER,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = if (look.highContrast) look.controlBorderWidth else (look.panelBorder?.width ?: look.controlBorderWidth),
                cornerSizeDp = layout.cornerSmall.coerceAtLeast(4.dp),
                textColor = text,
                chamferMode = layout.chamferMode,
            )
        }

        layout.look.card == CardStyle.BEVEL -> {
            val isSharpBevel = LookResolver.isSharpBevel(layout)
            val fill = look.cardSurface.copy(alpha = 1f)
            val isLight = extraColors?.isLight ?: ColorContrast.isLightSurface(fill)
            val bevelHighlight = if (isLight) {
                colorScheme.surfaceContainerLowest
            } else {
                extraColors?.specularHighlight ?: look.specularHighlight
            }
            val border = if (look.highContrast) {
                ColorContrast.ensureMinContrast(look.controlBorder, fill, look.chromeFloor)
            } else {
                look.controlBorder
            }
            val text = if (look.highContrast) {
                ColorContrast.ensureMinContrast(look.cardContentColor, fill, look.textFloor)
            } else {
                look.cardContentColor
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = if (isSharpBevel) HudOverlayCornerStyle.SHARP else HudOverlayCornerStyle.ROUNDED,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = look.controlBorderWidth,
                cornerSizeDp = if (isSharpBevel) 0.dp else resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = text,
                useSharpBevel3D = isSharpBevel,
                useRoundedTactileBevel = !isSharpBevel,
                bevelIsLight = isLight,
                bevelHighlight = bevelHighlight,
                bevelSurfaceBright = colorScheme.surfaceBright,
                bevelShadow = colorScheme.scrim,
                bevelHighContrast = look.highContrast,
            )
        }

        layout.collapsesToZeroCornerRadius -> {
            val fill = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass)
            val border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                Color.Transparent
            } else {
                val raw = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = effectiveGlass)
                if (look.highContrast) {
                    ColorContrast.ensureMinContrast(raw, fill.copy(alpha = 1f), look.chromeFloor)
                } else {
                    raw
                }
            }
            val text = if (look.highContrast) {
                ColorContrast.ensureMinContrast(colorScheme.onSurface, fill.copy(alpha = 1f), look.textFloor)
            } else {
                colorScheme.onSurface
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.SHARP,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = when {
                    look.highContrast -> look.controlBorderWidth
                    look.look.card == CardStyle.TONAL -> 0.dp
                    else -> 1.dp
                },
                cornerSizeDp = 0.dp,
                textColor = text,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val aeroPolicy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
            val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extraColors)
            val allowGlossFill = aeroPolicy.allowOrbGloss
            val rawFill = resolveFrutigerAeroGlossBase(
                base = colorScheme.hudOverlaySurface(look, glassEnabled = allowGlossFill),
                glassEnabled = allowGlossFill,
            )
            val fill = if (aeroPolicy.forceOpaqueContainer) rawFill.copy(alpha = 1f) else rawFill
            val border = resolveFrutigerAeroOuterRimColor(
                base = fill,
                accent = aeroColors.accent,
                minRatio = aeroPolicy.chromeFloor,
            )
            val text = if (aeroPolicy.highContrast) {
                ColorContrast.ensureMinContrast(
                    fg = colorScheme.onSurface,
                    bg = fill.copy(alpha = 1f),
                    minRatio = aeroPolicy.textFloor,
                )
            } else {
                ColorContrast.bestOnGlossedColor(
                    base = fill,
                    highlight = aeroColors.highlight,
                    preferred = colorScheme.onSurface,
                    alternate = colorScheme.onPrimaryContainer,
                    minRatio = aeroPolicy.textFloor,
                )
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = if (aeroPolicy.highContrast) look.controlBorderWidth else 1.dp,
                cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = text,
                useAeroGloss = !aeroPolicy.highContrast,
                aeroAccent = aeroColors.accent,
                aeroHighlight = aeroColors.highlight,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
            val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass)
            val tokens = resolveLiquidGlassCanvasTokens(
                baseTint = baseFill,
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlass,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            val textColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = look.liquidGlassForeground,
                backgrounds = tokens.compositeEnvelope,
                minRatio = look.textFloor,
            )
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = tokens.fillTint,
                borderColor = tokens.rimBorderColor,
                borderWidthDp = if (look.highContrast) look.controlBorderWidth else 1.dp,
                cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = textColor,
                useFrostedGlass = tokens.glassEnabled,
                frostedHighlight = tokens.highlight,
                frostedIsLight = tokens.isLight,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
            val isLight = extraColors?.isLight ?: (ColorContrast.relativeLuminance(colorScheme.surface) >= 0.5)
            val specularHighlight = extraColors?.specularHighlight ?: look.specularHighlight
            val porcelainHighlight = if (isLight) colorScheme.surfaceContainerLowest else specularHighlight
            val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = aquaPolicy.allowGelSpecular)
            val gel = resolveMacAquaGelStyle(
                containerColor = baseFill,
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = aquaPolicy.textFloor,
                allowSpecular = aquaPolicy.allowGelSpecular,
            )
            val resolvedFill = if (aquaPolicy.forceOpaqueContainer) gel.base.copy(alpha = 1f) else gel.base
            val envelope = resolveMacAquaPorcelainEnvelope(
                fill = resolvedFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = gel.specularPeakSurface,
                isLight = isLight,
                glassEnabled = aquaPolicy.allowPorcelainHighlights,
            )
            val textColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onSurface,
                backgrounds = envelope,
                minRatio = aquaPolicy.textFloor,
            )
            val borderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outline,
                backgrounds = envelope,
                minRatio = aquaPolicy.chromeFloor,
            )
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = resolvedFill,
                borderColor = borderColor,
                borderWidthDp = if (aquaPolicy.highContrast) look.controlBorderWidth else 1.dp,
                cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = textColor,
                useAquaPorcelain = !aquaPolicy.highContrast,
                aquaHighlight = porcelainHighlight,
                aquaShadow = colorScheme.scrim,
                aquaIsLight = isLight,
            )
        }

        look.isCommandPromptChrome -> {
            val fill = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass)
            val rawBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val resolvedBorder = colorScheme.hudOverlayBorderColor(
                look = look,
                baseColor = rawBorder,
                minAlpha = look.hudOverlayBorderAlpha,
                glassEnabled = effectiveGlass,
            )
            val border = if (look.highContrast) {
                ColorContrast.ensureMinContrast(resolvedBorder, fill.copy(alpha = 1f), look.chromeFloor)
            } else {
                resolvedBorder
            }
            val text = if (look.highContrast) {
                ColorContrast.ensureMinContrast(colorScheme.onSurface, fill.copy(alpha = 1f), look.textFloor)
            } else {
                colorScheme.onSurface
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = if (look.highContrast) {
                    look.controlBorderWidth
                } else {
                    look.viewportOverlayBorder?.width ?: look.controlBorderWidth
                },
                cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = text,
            )
        }

        else -> {
            val fill = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass)
            val border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                Color.Transparent
            } else {
                val raw = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = effectiveGlass)
                if (look.highContrast) {
                    ColorContrast.ensureMinContrast(raw, fill.copy(alpha = 1f), look.chromeFloor)
                } else {
                    raw
                }
            }
            val text = if (look.highContrast) {
                ColorContrast.ensureMinContrast(colorScheme.onSurface, fill.copy(alpha = 1f), look.textFloor)
            } else {
                colorScheme.onSurface
            }
            ViewportHoverTooltipFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fill,
                borderColor = border,
                borderWidthDp = when {
                    look.highContrast -> look.controlBorderWidth
                    look.look.card == CardStyle.TONAL -> 0.dp
                    else -> 1.dp
                },
                cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
                textColor = text,
            )
        }
    }

    return resolved.copy(
        surfaceCornerFrame = surfaceCornerFrame,
        cornerFrameAccentColor = resolveTooltipCornerFrameAccentColor(
            surfaceCornerFrame = surfaceCornerFrame,
            look = look,
            colorScheme = colorScheme,
            fillColor = resolved.fillColor,
            fallbackBorderColor = resolved.borderColor,
        ),
    )
}

data class MinimapResidentCalloutChrome(
    val containerColor: Color,
    val border: BorderStroke?,
)

fun resolveMinimapResidentCalloutChrome(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): MinimapResidentCalloutChrome {
    val effectiveGlass = glassEnabled && !look.highContrast
    return when {
        layout.look.card == CardStyle.CHAMFER -> {
            val containerColor = if (effectiveGlass) look.panelSurface else look.panelSurface.copy(alpha = 1f)
            val border = if (look.highContrast) {
                val rawColor = (look.panelBorder?.brush as? SolidColor)?.value
                    ?: colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = false)
                look.borderStroke(
                    color = rawColor,
                    width = look.controlBorderWidth,
                    containerColor = containerColor,
                )
            } else {
                look.panelBorder ?: look.borderStroke(
                    color = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = effectiveGlass),
                )
            }
            MinimapResidentCalloutChrome(
                containerColor = containerColor,
                border = border,
            )
        }

        layout.look.card == CardStyle.BEVEL -> {
            val containerColor = look.cardSurface.copy(alpha = 1f)
            val border = if (look.highContrast) {
                look.borderStroke(
                    color = look.controlBorder,
                    width = look.controlBorderWidth,
                    containerColor = containerColor,
                )
            } else {
                look.borderStroke(
                    color = look.controlBorder,
                    width = look.controlBorderWidth,
                    enforceContrast = false,
                )
            }
            MinimapResidentCalloutChrome(
                containerColor = containerColor,
                border = border,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val aeroPolicy = FrutigerAeroAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
            val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extraColors)
            val allowGlossFill = aeroPolicy.allowOrbGloss
            val rawFill = resolveFrutigerAeroGlossBase(
                base = colorScheme.hudOverlaySurface(look, glassEnabled = allowGlossFill),
                glassEnabled = allowGlossFill,
            )
            val containerColor = if (aeroPolicy.forceOpaqueContainer) rawFill.copy(alpha = 1f) else rawFill
            val rimColor = resolveFrutigerAeroOuterRimColor(
                base = containerColor,
                accent = aeroColors.accent,
                minRatio = aeroPolicy.chromeFloor,
            )
            val borderWidth = if (aeroPolicy.highContrast) look.controlBorderWidth else 1.dp
            MinimapResidentCalloutChrome(
                containerColor = containerColor,
                border = look.borderStroke(
                    color = rimColor,
                    width = borderWidth,
                    enforceContrast = false,
                ),
            )
        }

        look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
            val tokens = resolveLiquidGlassCanvasTokens(
                baseTint = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass),
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlass,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            MinimapResidentCalloutChrome(
                containerColor = tokens.fillTint,
                border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                    null
                } else {
                    look.borderStroke(color = tokens.rimBorderColor)
                },
            )
        }

        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
            val isLight = extraColors?.isLight ?: (ColorContrast.relativeLuminance(colorScheme.surface) >= 0.5)
            val specularHighlight = extraColors?.specularHighlight ?: look.specularHighlight
            val porcelainHighlight = if (isLight) colorScheme.surfaceContainerLowest else specularHighlight
            val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = aquaPolicy.allowGelSpecular)
            val gel = resolveMacAquaGelStyle(
                containerColor = baseFill,
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = aquaPolicy.textFloor,
                allowSpecular = aquaPolicy.allowGelSpecular,
            )
            val resolvedFill = if (aquaPolicy.forceOpaqueContainer) gel.base.copy(alpha = 1f) else gel.base
            val envelope = resolveMacAquaPorcelainEnvelope(
                fill = resolvedFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = gel.specularPeakSurface,
                isLight = isLight,
                glassEnabled = aquaPolicy.allowPorcelainHighlights,
            )
            val borderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outline,
                backgrounds = envelope,
                minRatio = aquaPolicy.chromeFloor,
            )
            MinimapResidentCalloutChrome(
                containerColor = resolvedFill,
                border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
                    null
                } else {
                    look.borderStroke(color = borderColor)
                },
            )
        }

        else -> {
            val containerColor = colorScheme.hudOverlaySurface(look, glassEnabled = effectiveGlass)
            val border = when {
                look.highContrast -> {
                    val rawColor = (look.panelBorder?.brush as? SolidColor)?.value
                        ?: colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = false)
                    look.borderStroke(
                        color = rawColor,
                        width = look.controlBorderWidth,
                        containerColor = containerColor,
                    )
                }

                look.look.card == CardStyle.TONAL -> null

                else -> look.panelBorder ?: look.borderStroke(
                    color = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = effectiveGlass),
                )
            }
            MinimapResidentCalloutChrome(
                containerColor = containerColor,
                border = border,
            )
        }
    }
}
