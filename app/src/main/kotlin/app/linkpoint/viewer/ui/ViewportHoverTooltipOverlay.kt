package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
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

    val target by hoveredTargetFlow.collectAsStateWithLifecycle()
    val label = target?.label?.takeIf { it.isNotBlank() } ?: return
    val cursorX = target?.screenX ?: return
    val cursorY = target?.screenY ?: return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = 16)
    val frameStyle = remember(layout, look, cs, lp, glassEnabled) {
        resolveViewportHoverTooltipFrameStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
            extraColors = lp,
            glassEnabled = glassEnabled,
        )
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
                if (borderWidth > 0f) {
                    drawPath(
                        path = framePath,
                        color = frameStyle.borderColor,
                        style = Stroke(width = borderWidth),
                    )
                }
            }

            HudOverlayCornerStyle.SHARP -> {
                drawRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize)
                if (borderWidth > 0f) {
                    drawRect(
                        color = frameStyle.borderColor,
                        topLeft = topLeft,
                        size = pillSize,
                        style = Stroke(width = borderWidth),
                    )
                }
            }

            HudOverlayCornerStyle.ROUNDED -> {
                if (!frameStyle.useAeroGloss && !frameStyle.useFrostedGlass && !frameStyle.useAquaPorcelain) {
                    val radius = CornerRadius(cornerSizePx, cornerSizePx)
                    drawRoundRect(color = frameStyle.fillColor, topLeft = topLeft, size = pillSize, cornerRadius = radius)
                    if (borderWidth > 0f) {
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
)

internal fun resolveViewportHoverTooltipFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): ViewportHoverTooltipFrameStyle = when {
    layout.look.card == CardStyle.CHAMFER -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.CHAMFER,
        fillColor = if (glassEnabled) look.panelSurface else look.panelSurface.copy(alpha = 1f),
        borderColor = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder,
        borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
        cornerSizeDp = layout.cornerSmall.coerceAtLeast(4.dp),
        textColor = look.cardContentColor,
    )

    layout.look.card == CardStyle.BEVEL -> {
        val isSharpBevel = LookResolver.isSharpBevel(layout)
        ViewportHoverTooltipFrameStyle(
            cornerStyle = if (isSharpBevel) HudOverlayCornerStyle.SHARP else HudOverlayCornerStyle.ROUNDED,
            fillColor = look.cardSurface.copy(alpha = 1f),
            borderColor = look.controlBorder,
            borderWidthDp = look.controlBorderWidth,
            cornerSizeDp = if (isSharpBevel) 0.dp else resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
            textColor = look.cardContentColor,
        )
    }

    layout.collapsesToZeroCornerRadius -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.SHARP,
        fillColor = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
        borderColor = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            Color.Transparent
        } else {
            colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = glassEnabled)
        },
        borderWidthDp = if (look.look.card == CardStyle.TONAL) {
            if (look.highContrast) look.controlBorderWidth else 0.dp
        } else {
            1.dp
        },
        cornerSizeDp = 0.dp,
        textColor = colorScheme.onSurface,
    )

    look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
        val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extraColors)
        val fill = resolveFrutigerAeroGlossBase(
            base = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
            glassEnabled = glassEnabled,
        )
        ViewportHoverTooltipFrameStyle(
            cornerStyle = HudOverlayCornerStyle.ROUNDED,
            fillColor = fill,
            borderColor = resolveFrutigerAeroOuterRimColor(fill, aeroColors.accent),
            borderWidthDp = 1.dp,
            cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
            textColor = ColorContrast.bestOnGlossedColor(
                base = fill,
                highlight = aeroColors.highlight,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onPrimaryContainer,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            ),
            useAeroGloss = true,
            aeroAccent = aeroColors.accent,
            aeroHighlight = aeroColors.highlight,
        )
    }

    look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
        val baseFill = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled)
        val tokens = resolveLiquidGlassCanvasTokens(
            baseTint = baseFill,
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = glassEnabled,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
        val textColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = look.liquidGlassForeground,
            backgrounds = tokens.compositeEnvelope,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        ViewportHoverTooltipFrameStyle(
            cornerStyle = HudOverlayCornerStyle.ROUNDED,
            fillColor = tokens.fillTint,
            borderColor = tokens.rimBorderColor,
            borderWidthDp = 1.dp,
            cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
            textColor = textColor,
            useFrostedGlass = glassEnabled,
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
            borderWidthDp = 1.dp,
            cornerSizeDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 8.dp),
            textColor = textColor,
            useAquaPorcelain = true,
            aquaHighlight = porcelainHighlight,
            aquaShadow = colorScheme.scrim,
            aquaIsLight = isLight,
        )
    }

    else -> ViewportHoverTooltipFrameStyle(
        cornerStyle = HudOverlayCornerStyle.ROUNDED,
        fillColor = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
        borderColor = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            Color.Transparent
        } else {
            colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = glassEnabled)
        },
        borderWidthDp = if (look.look.card == CardStyle.TONAL) {
            if (look.highContrast) look.controlBorderWidth else 0.dp
        } else {
            1.dp
        },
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
    val border: BorderStroke?,
)

internal fun resolveMinimapResidentCalloutChrome(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): MinimapResidentCalloutChrome = when {
    layout.look.card == CardStyle.CHAMFER -> MinimapResidentCalloutChrome(
        containerColor = if (glassEnabled) look.panelSurface else look.panelSurface.copy(alpha = 1f),
        border = look.panelBorder ?: look.borderStroke(
            color = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = glassEnabled),
        ),
    )

    look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
        val tokens = resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = glassEnabled,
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

    else -> MinimapResidentCalloutChrome(
        containerColor = colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
        border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            null
        } else {
            look.panelBorder ?: look.borderStroke(
                color = colorScheme.hudOverlayBorderColor(look, minAlpha = 0.65f, glassEnabled = glassEnabled),
            )
        },
    )
}
