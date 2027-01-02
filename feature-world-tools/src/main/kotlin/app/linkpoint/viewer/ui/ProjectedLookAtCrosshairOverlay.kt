package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.ViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

data class ProjectedLookAtFrameStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val fillColor: Color,
    val borderColor: Color,
    val borderWidthDp: Dp,
    val chamferCutDp: Dp,
    val cornerRadiusDp: Dp = 0.dp,
    val chamferMode: ChamferMode = ChamferMode.NONE,
    val surfaceCornerFrame: SurfaceCornerFrame = SurfaceCornerFrame.NONE,
    val cornerFrameAccentColor: Color = Color.Unspecified,
)

fun resolveProjectedLookAtNameColor(
    colorArgb: Int,
    fillColor: Color,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = resolveProjectedOverlayTextColor(
    rawColor = Color(colorArgb),
    fillColor = fillColor,
    minRatio = minRatio,
)

fun resolveProjectedLookAtFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    glassEnabled: Boolean = true,
): ProjectedLookAtFrameStyle {
    val effectiveGlassEnabled = glassEnabled && !look.highContrast
    return when {
        layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> {
            val rawBorder = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val fillColor = resolveProjectedOverlaySurfaceColor(
                baseColor = look.panelSurface,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = LOOKAT_PILL_ALPHA,
            )
            ProjectedLookAtFrameStyle(
                cornerStyle = HudOverlayCornerStyle.CHAMFER,
                fillColor = fillColor,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = rawBorder,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
                chamferCutDp = layout.cornerSmall.coerceAtLeast(4.dp),
                cornerRadiusDp = 0.dp,
                chamferMode = resolveHudOverlayChamferMode(layout, look),
            )
        }

        layout.collapsesToZeroCornerRadius -> {
            val fillColor = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainerLowest,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = LOOKAT_PILL_ALPHA,
            )
            val surfaceCornerFrame = if (look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                SurfaceCornerFrame.ART_DECO_STEPPED_FRAME
            } else {
                SurfaceCornerFrame.NONE
            }
            val cornerFrameAccentColor = if (surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = colorScheme.primary,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                )
            } else {
                Color.Unspecified
            }
            ProjectedLookAtFrameStyle(
                cornerStyle = HudOverlayCornerStyle.SHARP,
                fillColor = fillColor,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                cornerRadiusDp = 0.dp,
                surfaceCornerFrame = surfaceCornerFrame,
                cornerFrameAccentColor = cornerFrameAccentColor,
            )
        }

        look.isCommandPromptChrome -> {
            val fillColor = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainerLowest,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = LOOKAT_PILL_ALPHA,
            )
            val rawBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val borderAlpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f
            ProjectedLookAtFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fillColor,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = rawBorder,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                    borderAlpha = borderAlpha,
                ),
                borderWidthDp = look.viewportOverlayBorder?.width ?: look.controlBorderWidth,
                chamferCutDp = 0.dp,
                cornerRadiusDp = layout.cornerSmall,
            )
        }

        layout.isSharpCorners -> {
            val fillColor = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainerLowest,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = LOOKAT_PILL_ALPHA,
            )
            ProjectedLookAtFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fillColor,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                cornerRadiusDp = layout.cornerSmall,
            )
        }

        else -> {
            val fillColor = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainerLowest,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = LOOKAT_PILL_ALPHA,
            )
            ProjectedLookAtFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                fillColor = fillColor,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    fillColor = fillColor,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                cornerRadiusDp = 999.dp,
            )
        }
    }
}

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
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val extraColors = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = LOOKAT_TEXT_CACHE_SIZE)
    val framePath = remember { Path() }

    val nameStyle = remember(typography) {
        typography.labelSmall.copy(
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
    val frameStyle = remember(layout, look, cs, extraColors, glassEnabled) {
        resolveProjectedLookAtFrameStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
            extraColors = extraColors,
            glassEnabled = glassEnabled,
        )
    }
    val nameColorCache = remember(frameStyle.fillColor, look.textFloor) {
        ProjectedOverlayTextColorCache(
            fillColor = frameStyle.fillColor,
            minRatio = look.textFloor,
        )
    }
    val strokeColorCache = remember(extraColors.reticleHalo, cs.onSurface, look.highContrast) {
        ProjectedLookAtStrokeColorCache(
            preferredHalo = extraColors.reticleHalo,
            alternateHalo = cs.onSurface,
            highContrast = look.highContrast,
        )
    }
    val tacticalStrokes = remember(look.highContrast) { resolveTacticalStrokeTokens(look.highContrast) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_lookat_crosshair_overlay"),
    ) {
        val crosshairs = crosshairsState.value
        if (crosshairs.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas

        val ringRadius = 14.dp.toPx()
        val ringStroke = tacticalStrokes.lookAtRing.toPx()
        val haloPadPx = 2.dp.toPx()
        val dotHaloPadPx = 1.25.dp.toPx()
        val ringStrokeStyle = Stroke(width = ringStroke)
        val ringHaloStrokeStyle = Stroke(width = ringStroke + haloPadPx)
        val tickInner = ringRadius - 4.dp.toPx()
        val tickOuter = ringRadius + 4.dp.toPx()
        val centerDotRadius = 2.dp.toPx()
        val sightlineStroke = tacticalStrokes.lookAtSightline.toPx()
        val sightlineHaloStroke = sightlineStroke + haloPadPx
        val originDotRadius = 2.5.dp.toPx()
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()), 0f)
        val pillGap = 6.dp.toPx()
        val padH = 10.dp.toPx()
        val padV = 3.dp.toPx()
        val borderWidth = frameStyle.borderWidthDp.toPx()
        val pillBorderStroke = Stroke(width = borderWidth)
        val chamferCutPx = frameStyle.chamferCutDp.toPx()
        val maxCornerRadiusPx = frameStyle.cornerRadiusDp.toPx()
        val edgeInset = 8.dp.toPx()
        val minLeftBound = safeLeftPx + edgeInset
        val minTopBound = safeTopPx + edgeInset
        val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
        val maxPillWidthPx = minOf(200.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxTextWidthPx = (maxPillWidthPx - padH * 2f).roundToInt().coerceAtLeast(16)

        // Draw far-to-near so closer crosshairs remain cleanly readable on top.
        for (i in crosshairs.lastIndex downTo 0) {
            val item = crosshairs[i]
            val strokeColors = strokeColorCache.resolve(item.colorArgb)
            val center = Offset(item.screenX, item.screenY)

            val srcX = item.sourceScreenX
            val srcY = item.sourceScreenY
            if (showLines && srcX != null && srcY != null) {
                val origin = Offset(srcX, srcY)
                drawLine(
                    color = strokeColors.sightline.halo,
                    start = origin,
                    end = center,
                    strokeWidth = sightlineHaloStroke,
                    pathEffect = dashEffect,
                )
                drawLine(
                    color = strokeColors.sightline.stroke,
                    start = origin,
                    end = center,
                    strokeWidth = sightlineStroke,
                    pathEffect = dashEffect,
                )
                drawCircle(
                    color = strokeColors.originDot.halo,
                    radius = originDotRadius + dotHaloPadPx,
                    center = origin,
                )
                drawCircle(
                    color = strokeColors.originDot.stroke,
                    radius = originDotRadius,
                    center = origin,
                )
            }

            // Outer reticle ring with luminance-opposing halo
            drawCircle(
                color = strokeColors.ring.halo,
                radius = ringRadius,
                center = center,
                style = ringHaloStrokeStyle,
            )
            drawCircle(
                color = strokeColors.ring.stroke,
                radius = ringRadius,
                center = center,
                style = ringStrokeStyle,
            )
            // Cardinal crosshair ticks (top, bottom, left, right) with contrasting halo
            val tickHaloWidth = ringStroke + haloPadPx
            val tickTopStart = Offset(center.x, center.y - tickOuter)
            val tickTopEnd = Offset(center.x, center.y - tickInner)
            val tickBottomStart = Offset(center.x, center.y + tickInner)
            val tickBottomEnd = Offset(center.x, center.y + tickOuter)
            val tickLeftStart = Offset(center.x - tickOuter, center.y)
            val tickLeftEnd = Offset(center.x - tickInner, center.y)
            val tickRightStart = Offset(center.x + tickInner, center.y)
            val tickRightEnd = Offset(center.x + tickOuter, center.y)
            drawLine(strokeColors.opaque.halo, tickTopStart, tickTopEnd, strokeWidth = tickHaloWidth)
            drawLine(strokeColors.opaque.halo, tickBottomStart, tickBottomEnd, strokeWidth = tickHaloWidth)
            drawLine(strokeColors.opaque.halo, tickLeftStart, tickLeftEnd, strokeWidth = tickHaloWidth)
            drawLine(strokeColors.opaque.halo, tickRightStart, tickRightEnd, strokeWidth = tickHaloWidth)
            drawLine(strokeColors.opaque.stroke, tickTopStart, tickTopEnd, strokeWidth = ringStroke)
            drawLine(strokeColors.opaque.stroke, tickBottomStart, tickBottomEnd, strokeWidth = ringStroke)
            drawLine(strokeColors.opaque.stroke, tickLeftStart, tickLeftEnd, strokeWidth = ringStroke)
            drawLine(strokeColors.opaque.stroke, tickRightStart, tickRightEnd, strokeWidth = ringStroke)
            // Center dot with contrasting halo
            drawCircle(color = strokeColors.opaque.halo, radius = centerDotRadius + dotHaloPadPx, center = center)
            drawCircle(color = strokeColors.opaque.stroke, radius = centerDotRadius, center = center)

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

                when (frameStyle.cornerStyle) {
                    HudOverlayCornerStyle.CHAMFER -> {
                        buildChamferedRectPath(
                            path = framePath,
                            left = left,
                            top = top,
                            width = pillW,
                            height = pillH,
                            cutPx = chamferCutPx,
                            chamferMode = frameStyle.chamferMode,
                            layoutDirection = layoutDirection,
                        )
                        drawPath(path = framePath, color = frameStyle.fillColor)
                        drawPath(
                            path = framePath,
                            color = frameStyle.borderColor,
                            style = pillBorderStroke,
                        )
                    }

                    HudOverlayCornerStyle.SHARP -> {
                        drawRect(
                            color = frameStyle.fillColor,
                            topLeft = Offset(left, top),
                            size = Size(pillW, pillH),
                        )
                        if (!frameStyle.surfaceCornerFrame.ownsOuterBorder) {
                            drawRect(
                                color = frameStyle.borderColor,
                                topLeft = Offset(left, top),
                                size = Size(pillW, pillH),
                                style = pillBorderStroke,
                            )
                        }
                        if (frameStyle.surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                            drawArtDecoSteppedCornerFrame(
                                left = left,
                                top = top,
                                width = pillW,
                                height = pillH,
                                borderColor = frameStyle.borderColor,
                                accentColor = frameStyle.cornerFrameAccentColor,
                                borderWidthPx = borderWidth.coerceAtLeast(1.dp.toPx()),
                            )
                        }
                    }

                    HudOverlayCornerStyle.ROUNDED -> {
                        val radiusPx = minOf(pillH * 0.5f, maxCornerRadiusPx)
                        val corner = CornerRadius(radiusPx, radiusPx)
                        drawRoundRect(
                            color = frameStyle.fillColor,
                            topLeft = Offset(left, top),
                            size = Size(pillW, pillH),
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = frameStyle.borderColor,
                            topLeft = Offset(left, top),
                            size = Size(pillW, pillH),
                            cornerRadius = corner,
                            style = pillBorderStroke,
                        )
                    }
                }
                drawText(
                    textLayoutResult = nameLayout,
                    color = nameColorCache.resolve(item.colorArgb),
                    topLeft = Offset(
                        x = left + (pillW - nameLayout.size.width) * 0.5f,
                        y = top + padV,
                    ),
                )
            }
        }
    }
}

private data class ProjectedLookAtStrokeColorSet(
    val opaque: ViewportDualToneStrokeColors,
    val ring: ViewportDualToneStrokeColors,
    val sightline: ViewportDualToneStrokeColors,
    val originDot: ViewportDualToneStrokeColors,
)

private class ProjectedLookAtStrokeColorCache(
    private val preferredHalo: Color,
    private val alternateHalo: Color,
    private val highContrast: Boolean,
    private val maxEntries: Int = LOOKAT_STROKE_CACHE_SIZE,
) {
    private val entries = object : LinkedHashMap<Int, ProjectedLookAtStrokeColorSet>(
        minOf(maxEntries, 32),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<Int, ProjectedLookAtStrokeColorSet>?,
        ): Boolean = size > maxEntries
    }

    fun resolve(colorArgb: Int): ProjectedLookAtStrokeColorSet {
        entries[colorArgb]?.let { return it }
        val accent = Color(colorArgb)
        val resolved = ProjectedLookAtStrokeColorSet(
            opaque = resolveViewportDualToneStrokeColors(
                strokeColor = accent,
                preferredHalo = preferredHalo,
                alternateHalo = alternateHalo,
                highContrast = highContrast,
            ),
            ring = resolveViewportDualToneStrokeColors(
                strokeColor = accent,
                preferredHalo = preferredHalo,
                alternateHalo = alternateHalo,
                highContrast = highContrast,
                preferredStrokeAlpha = LOOKAT_RING_ALPHA,
            ),
            sightline = resolveViewportDualToneStrokeColors(
                strokeColor = accent,
                preferredHalo = preferredHalo,
                alternateHalo = alternateHalo,
                highContrast = highContrast,
                preferredStrokeAlpha = LOOKAT_LINE_ALPHA,
            ),
            originDot = resolveViewportDualToneStrokeColors(
                strokeColor = accent,
                preferredHalo = preferredHalo,
                alternateHalo = alternateHalo,
                highContrast = highContrast,
                preferredStrokeAlpha = LOOKAT_ORIGIN_DOT_ALPHA,
            ),
        )
        entries[colorArgb] = resolved
        return resolved
    }
}

private const val LOOKAT_TEXT_CACHE_SIZE = 48
private const val LOOKAT_STROKE_CACHE_SIZE = 64
const val LOOKAT_PILL_ALPHA = 0.80f
private const val LOOKAT_RING_ALPHA = 0.85f
private const val LOOKAT_LINE_ALPHA = 0.45f
private const val LOOKAT_ORIGIN_DOT_ALPHA = 0.55f
