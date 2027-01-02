package app.linkpoint.viewer.ui.components

import android.graphics.RuntimeShader
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy

/**
 * Pure AGSL shader source strings for Android 13+ (API 33+) [RuntimeShader] rendering.
 * Kept as public constants so JVM contract tests can validate shader syntax & uniforms.
 */

fun Modifier.macAquaPinstripe(
    base: Color? = null,
    stripeColor: Color? = null,
): Modifier = this then ThemedMacAquaPinstripeElement(
    base = base,
    stripeColor = stripeColor,
)

internal fun DrawScope.drawMacAquaPinstripe(
    base: Color,
    stripeColor: Color,
) {
    drawRect(color = base)
    val step = 3.dp.toPx().coerceAtLeast(3f)
    var y = 0f
    while (y < size.height) {
        drawLine(
            color = stripeColor.copy(alpha = ColorContrast.MAC_AQUA_PINSTRIPE_ALPHA),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1.dp.toPx().coerceAtLeast(1f),
        )
        y += step
    }
}

private data class ThemedMacAquaPinstripeElement(
    val base: Color? = null,
    val stripeColor: Color? = null,
) : ModifierNodeElement<ThemedMacAquaPinstripeNode>() {

    override fun create(): ThemedMacAquaPinstripeNode = ThemedMacAquaPinstripeNode(
        base = base,
        stripeColor = stripeColor,
    )

    override fun update(node: ThemedMacAquaPinstripeNode) {
        node.base = base
        node.stripeColor = stripeColor
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaPinstripe"
        properties["base"] = base
        properties["stripeColor"] = stripeColor
    }
}

private class ThemedMacAquaPinstripeNode(
    var base: Color?,
    var stripeColor: Color?,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    override fun ContentDrawScope.draw() {
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val policy = MacAquaAccessibilityPolicy.from(
            highContrast = currentValueOf(LocalHighContrastEnabled),
            glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
        )
        val resolvedBase = base ?: cs.surfaceContainerHigh
        if (policy.allowPinstripe) {
            drawMacAquaPinstripe(
                base = resolvedBase,
                stripeColor = stripeColor ?: cs.onSurface,
            )
        } else {
            drawRect(color = resolvedBase.copy(alpha = 1f))
        }
        drawContent()
    }
}

/**
 * Resolved color stops for [drawMacAquaGel]. Extracted as an internal pure-value helper
 * so JVM unit tests can assert exact alpha scaling and reduced-effects fallback without a GPU.
 */
@Immutable
data class MacAquaGelPalette(
    val bodyStops: List<Pair<Float, Color>>,
    val specularStops: List<Color>,
    val bottomBounceStops: List<Color>,
    val flatFillColor: Color?,
)

/**
 * Luminance-safe resolved styling for Mac OS X Aqua liquid-gel capsules, controls, and chrome.
 *
 * Light containers (`relativeLuminance >= 0.45`) are grounded and their specular highlight alpha
 * is attenuated so foreground glyphs and labels maintain [ColorContrast.WCAG_AA_CHROME] or
 * [ColorContrast.WCAG_AA_TEXT] contrast over both [base] and the upper [specularPeakSurface].
 */
@Immutable
data class MacAquaGelStyle(
    val base: Color,
    val highlight: Color,
    val contentColor: Color?,
    val specularPeakSurface: Color,
    val cornerRadius: Dp,
)

/**
 * Computes the worst-case opaque composited surface color at the upper specular crescent peak
 * (`0.46f * baseAlpha * highlightAlpha`) of [macAquaGelColorStops].
 */
fun macAquaGelSpecularPeak(
    base: Color,
    highlight: Color,
    glassEnabled: Boolean = true,
): Color {
    val opaqueBase = base.copy(alpha = 1f)
    if (!glassEnabled) return opaqueBase
    val baseAlpha = base.alpha.coerceIn(0f, 1f)
    val highlightScale = baseAlpha * highlight.alpha.coerceIn(0f, 1f)
    val peakAlpha = (0.46f * highlightScale).coerceIn(0f, 1f)
    return ColorContrast.blend(opaqueBase, highlight.copy(alpha = 1f), peakAlpha)
}

/**
 * Shared luminance-safe resolver for Mac OS X Aqua gel containers (buttons, native controls,
 * segmented tabs, and HUD chips).
 *
 * Grounds light containers (`relativeLuminance >= 0.45`), deepens pressed states, and—when
 * [foreground] is supplied—selects a legible [MacAquaGelStyle.contentColor] via
 * [ColorContrast.bestOnColor] and attenuates [MacAquaGelStyle.highlight] alpha whenever contrast
 * against the upper specular crescent peak drops below [minContrastRatio].
 */
fun resolveMacAquaGelStyle(
    containerColor: Color,
    primary: Color,
    scrim: Color,
    specularHighlight: Color,
    foreground: Color? = null,
    alternateForeground: Color? = null,
    minContrastRatio: Double,
    pressed: Boolean = false,
    cornerRadius: Dp = 999.dp,
    allowSpecular: Boolean = true,
): MacAquaGelStyle {
    val baseAlpha = containerColor.alpha.coerceIn(0f, 1f)
    val opaqueContainer = containerColor.copy(alpha = 1f)
    val opaquePrimary = primary.copy(alpha = 1f)
    val opaqueScrim = scrim.copy(alpha = 1f)
    val containerLuminance = ColorContrast.relativeLuminance(opaqueContainer)
    val isLightContainer = containerLuminance >= 0.45

    val groundedBase = if (isLightContainer) {
        if (opaqueContainer != opaquePrimary && ColorContrast.relativeLuminance(opaquePrimary) < containerLuminance) {
            ColorContrast.blend(opaqueContainer, opaquePrimary, 0.16f)
        } else {
            ColorContrast.blend(opaqueContainer, opaqueScrim, 0.12f)
        }
    } else {
        opaqueContainer
    }
    val pressedBase = if (pressed) {
        ColorContrast.blend(groundedBase, opaqueScrim, if (isLightContainer) 0.10f else 0.18f)
    } else {
        groundedBase
    }
    val resolvedBase = if (baseAlpha < 1f) {
        pressedBase.copy(alpha = baseAlpha)
    } else {
        pressedBase
    }

    val baseHighlightAlpha = if (!allowSpecular) {
        0f
    } else if (isLightContainer) {
        specularHighlight.alpha * 0.50f
    } else {
        specularHighlight.alpha
    }
    val initialHighlightAlpha = (if (pressed) baseHighlightAlpha * 0.60f else baseHighlightAlpha).coerceIn(0f, 1f)

    val resolvedForeground = foreground?.let { preferred ->
        ColorContrast.bestOnColor(
            container = pressedBase,
            preferred = preferred,
            alternate = alternateForeground,
            minRatio = minContrastRatio,
        )
    }

    val resolvedHighlightAlpha = if (allowSpecular && resolvedForeground != null && initialHighlightAlpha > 0f) {
        val initialPeak = macAquaGelSpecularPeak(
            base = resolvedBase,
            highlight = specularHighlight.copy(alpha = initialHighlightAlpha),
        )
        if (ColorContrast.contrastRatio(resolvedForeground, initialPeak) >= minContrastRatio) {
            initialHighlightAlpha
        } else {
            var lo = 0f
            var hi = initialHighlightAlpha
            repeat(16) {
                val mid = (lo + hi) * 0.5f
                val candidatePeak = macAquaGelSpecularPeak(
                    base = resolvedBase,
                    highlight = specularHighlight.copy(alpha = mid),
                )
                if (ColorContrast.contrastRatio(resolvedForeground, candidatePeak) >= minContrastRatio) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            lo
        }
    } else {
        initialHighlightAlpha
    }

    val adjustedHighlight = specularHighlight.copy(alpha = resolvedHighlightAlpha.coerceIn(0f, 1f))
    val peakSurface = macAquaGelSpecularPeak(
        base = resolvedBase,
        highlight = adjustedHighlight,
        glassEnabled = allowSpecular,
    )

    return MacAquaGelStyle(
        base = resolvedBase,
        highlight = adjustedHighlight,
        contentColor = resolvedForeground,
        specularPeakSurface = peakSurface,
        cornerRadius = cornerRadius,
    )
}

fun macAquaGelColorStops(
    base: Color,
    highlight: Color,
    glassEnabled: Boolean,
): MacAquaGelPalette {
    if (!glassEnabled) {
        return MacAquaGelPalette(
            bodyStops = emptyList(),
            specularStops = emptyList(),
            bottomBounceStops = emptyList(),
            flatFillColor = base,
        )
    }
    val baseAlpha = base.alpha.coerceIn(0f, 1f)
    val highlightScale = baseAlpha * highlight.alpha.coerceIn(0f, 1f)
    return MacAquaGelPalette(
        bodyStops = listOf(
            0.0f to base.copy(alpha = baseAlpha * 0.96f),
            0.55f to base,
            1.0f to base.copy(alpha = baseAlpha * 0.88f),
        ),
        specularStops = listOf(
            highlight.copy(alpha = 0.46f * highlightScale),
            highlight.copy(alpha = 0.04f * highlightScale),
        ),
        bottomBounceStops = listOf(
            Color.Transparent,
            highlight.copy(alpha = 0.18f * highlightScale),
        ),
        flatFillColor = null,
    )
}

/**
 * Renders an authentic Mac OS X Aqua liquid-gel capsule fill with top specular crescent
 * and bottom internal caustic sheen, honoring [LocalGlassEffectsEnabled] in the draw phase.
 */
fun Modifier.macAquaGel(
    base: Color,
    highlight: Color,
    cornerRadius: Dp = 999.dp,
): Modifier = this then ThemedMacAquaGelElement(
    tint = base,
    highlight = highlight,
    cornerRadius = cornerRadius,
)

internal fun DrawScope.drawMacAquaGel(
    base: Color,
    highlight: Color,
    cornerRadius: Dp,
    glassEnabled: Boolean = true,
    isChamfered: Boolean = false,
) {
    val r = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
    val palette = macAquaGelColorStops(
        base = base,
        highlight = highlight,
        glassEnabled = glassEnabled,
    )
    val bodyOutline = Outline.Rounded(
        RoundRect(
            left = 0f,
            top = 0f,
            right = size.width,
            bottom = size.height,
            cornerRadius = CornerRadius(r, r),
        ),
    )
    val flatFill = palette.flatFillColor
    if (flatFill != null) {
        if (isChamfered) {
            drawRect(color = flatFill)
        } else {
            drawOutline(
                outline = bodyOutline,
                color = flatFill,
            )
        }
        return
    }
    if (isChamfered) {
        drawRect(brush = Brush.verticalGradient(colorStops = palette.bodyStops.toTypedArray()))
        return
    }
    drawOutline(
        outline = bodyOutline,
        brush = Brush.verticalGradient(
            colorStops = palette.bodyStops.toTypedArray(),
        ),
    )
    // Upper gel crescent highlight
    val insetX = (size.width * 0.08f).coerceAtLeast(3f)
    val capH = (size.height * 0.44f).coerceAtLeast(4f)
    val capTop = 1.5.dp.toPx()
    val capWidth = (size.width - insetX * 2f).coerceAtLeast(0f)
    drawOutline(
        outline = Outline.Rounded(
            RoundRect(
                left = insetX,
                top = capTop,
                right = insetX + capWidth,
                bottom = capTop + capH,
                cornerRadius = CornerRadius(capH * 0.5f, capH * 0.5f),
            ),
        ),
        brush = Brush.verticalGradient(palette.specularStops),
    )
    // Subtle bottom internal light bounce
    drawOutline(
        outline = bodyOutline,
        brush = Brush.verticalGradient(
            palette.bottomBounceStops,
            startY = size.height * 0.6f,
            endY = size.height,
        ),
    )
}

/**
 * Computes the worst-case opaque background surface envelope for a Mac OS X Aqua porcelain
 * Canvas overlay frame, including the grounded base fill, upper porcelain highlight crown,
 * optional [specularPeak], lower luminance falloff, and (when translucent and [glassEnabled]
 * is `true`) composited black and white 3D viewport backdrops.
 */
fun resolveMacAquaPorcelainEnvelope(
    fill: Color,
    highlight: Color,
    shadow: Color,
    specularPeak: Color = fill.copy(alpha = 1f),
    isLight: Boolean,
    glassEnabled: Boolean,
): List<Color> {
    val opaqueBase = fill.copy(alpha = 1f)
    if (!glassEnabled) {
        return listOf(opaqueBase)
    }
    val opaqueHighlight = highlight.copy(alpha = 1f)
    val opaqueShadow = shadow.copy(alpha = 1f)
    val topHighlightAlpha = if (isLight) {
        ColorContrast.AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA
    } else {
        ColorContrast.AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA
    }
    val bottomShadowAlpha = if (isLight) {
        ColorContrast.AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA
    } else {
        ColorContrast.AQUA_PORCELAIN_DARK_SHADOW_ALPHA
    }
    val baseAlpha = fill.alpha.coerceIn(0f, 1f)
    return buildList {
        add(opaqueBase)
        add(specularPeak.copy(alpha = 1f))
        add(ColorContrast.blend(opaqueBase, opaqueHighlight, topHighlightAlpha))
        add(ColorContrast.blend(opaqueBase, opaqueShadow, bottomShadowAlpha))
        if (baseAlpha < 1f) {
            val overBlack = ColorContrast.compositeOver(fill, ColorContrast.BLACK)
            val overWhite = ColorContrast.compositeOver(fill, ColorContrast.WHITE)
            add(overBlack)
            add(overWhite)
            add(ColorContrast.blend(overBlack, opaqueHighlight, topHighlightAlpha))
            add(ColorContrast.blend(overWhite, opaqueHighlight, topHighlightAlpha))
            add(ColorContrast.blend(overBlack, opaqueShadow, bottomShadowAlpha))
            add(ColorContrast.blend(overWhite, opaqueShadow, bottomShadowAlpha))
        }
    }
}

/**
 * Shared `DrawScope` Mac OS X Aqua brushed porcelain frame helper for rounded-rectangle Canvas
 * overlays (hover tooltips, projected world labels, speech/voice bubbles, and off-screen sound
 * radar caption pills).
 *
 * Paints a soft top porcelain highlight crown, gentle bottom luminance falloff, subtle inset
 * hairline rim, and contrast-verified outer border stroke with zero per-frame `Path` allocations
 * when [glassEnabled] is `true`. Collapses to an opaque `1.0f` flat fill (scaled only by
 * [alphaScale]) when [glassEnabled] is `false`.
 */
fun DrawScope.drawMacAquaPorcelainCanvasFrame(
    topLeft: Offset,
    size: Size,
    cornerRadiusPx: Float,
    fillColor: Color,
    highlight: Color,
    shadow: Color,
    borderColor: Color,
    isLight: Boolean,
    glassEnabled: Boolean = true,
    borderWidthPx: Float = 1.dp.toPx(),
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (size.width <= 0f || size.height <= 0f || clampedScale <= 0f) return

    val maxRadiusPx = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    val clampedRadiusPx = cornerRadiusPx.coerceIn(0f, maxRadiusPx)
    val corner = CornerRadius(clampedRadiusPx, clampedRadiusPx)
    val frameOutline = Outline.Rounded(
        RoundRect(
            left = topLeft.x,
            top = topLeft.y,
            right = topLeft.x + size.width,
            bottom = topLeft.y + size.height,
            cornerRadius = corner,
        ),
    )
    val effectiveBorder = if (clampedScale < 1f) {
        borderColor.copy(alpha = borderColor.alpha * clampedScale)
    } else {
        borderColor
    }

    if (!glassEnabled) {
        drawOutline(
            outline = frameOutline,
            color = fillColor.copy(alpha = clampedScale),
        )
        if (drawRim && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
        return
    }

    val effectiveFill = if (clampedScale < 1f) {
        fillColor.copy(alpha = fillColor.alpha * clampedScale)
    } else {
        fillColor
    }
    drawOutline(
        outline = frameOutline,
        color = effectiveFill,
    )

    val topAlpha = (if (isLight) 0.16f else 0.08f) * clampedScale
    val midAlpha = (if (isLight) 0.04f else 0.02f) * clampedScale
    val bottomShadowAlpha = (if (isLight) 0.04f else 0.08f) * clampedScale
    val porcelainBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = topAlpha),
            0.24f to highlight.copy(alpha = midAlpha),
            0.55f to Color.Transparent,
            1.0f to shadow.copy(alpha = bottomShadowAlpha),
        ),
        startY = topLeft.y,
        endY = topLeft.y + size.height,
    )
    drawOutline(
        outline = frameOutline,
        brush = porcelainBrush,
    )

    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (size.width > 2f * insetPx && size.height > 2f * insetPx) {
            val innerRimAlpha = (if (isLight) 0.55f else 0.22f) * clampedScale
            val innerOutline = Outline.Rounded(
                RoundRect(
                    left = topLeft.x + insetPx,
                    top = topLeft.y + insetPx,
                    right = topLeft.x + size.width - insetPx,
                    bottom = topLeft.y + size.height - insetPx,
                    cornerRadius = CornerRadius((clampedRadiusPx - insetPx).coerceAtLeast(0f)),
                ),
            )
            drawOutline(
                outline = innerOutline,
                color = highlight.copy(alpha = innerRimAlpha),
                style = Stroke(width = insetPx),
            )
        }
        if (borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
    }
}

/**
 * Shared `DrawScope` Mac OS X Aqua liquid-gel circular orb helper for round HUD controls
 * (touch joystick thumbstick knob and circular gel accents) reusing [macAquaGelColorStops].
 * Collapses to an opaque `1.0f` flat circle fill (scaled only by [alphaScale]) when
 * [glassEnabled] is `false`.
 */
fun DrawScope.drawMacAquaGelOrb(
    center: Offset,
    radius: Float,
    base: Color,
    highlight: Color,
    glassEnabled: Boolean = true,
    borderColor: Color? = null,
    borderWidthPx: Float = 1.dp.toPx(),
    drawBase: Boolean = true,
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (radius <= 0f || clampedScale <= 0f) return

    val effectiveBase = if (!glassEnabled) {
        base.copy(alpha = clampedScale)
    } else if (clampedScale < 1f) {
        base.copy(alpha = base.alpha * clampedScale)
    } else {
        base
    }
    val effectiveBorder = borderColor?.let { rim ->
        if (clampedScale < 1f) rim.copy(alpha = rim.alpha * clampedScale) else rim
    }
    val palette = macAquaGelColorStops(
        base = effectiveBase,
        highlight = highlight,
        glassEnabled = glassEnabled,
    )
    val flatFill = palette.flatFillColor
    if (flatFill != null) {
        if (drawBase) {
            drawCircle(
                color = flatFill,
                radius = radius,
                center = center,
            )
        }
        if (drawRim && effectiveBorder != null && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawCircle(
                color = effectiveBorder,
                radius = radius,
                center = center,
                style = Stroke(width = borderWidthPx),
            )
        }
        return
    }

    if (drawBase) {
        drawCircle(
            brush = Brush.verticalGradient(
                colorStops = palette.bodyStops.toTypedArray(),
                startY = center.y - radius,
                endY = center.y + radius,
            ),
            radius = radius,
            center = center,
        )
    }

    // Upper gel crescent highlight inside the orb
    val crescentWidth = radius * 1.24f
    val crescentHeight = radius * 0.72f
    val crescentTop = center.y - radius + radius * 0.12f
    drawOval(
        brush = Brush.verticalGradient(
            colors = palette.specularStops,
            startY = crescentTop,
            endY = crescentTop + crescentHeight,
        ),
        topLeft = Offset(center.x - crescentWidth * 0.5f, crescentTop),
        size = Size(crescentWidth, crescentHeight),
    )

    // Subtle bottom internal light bounce
    drawCircle(
        brush = Brush.verticalGradient(
            colors = palette.bottomBounceStops,
            startY = center.y + radius * 0.15f,
            endY = center.y + radius,
        ),
        radius = radius,
        center = center,
    )

    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (radius > insetPx * 2f) {
            drawCircle(
                color = highlight.copy(alpha = 0.28f * clampedScale),
                radius = radius - insetPx,
                center = center,
                style = Stroke(width = insetPx),
            )
        }
        if (effectiveBorder != null && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawCircle(
                color = effectiveBorder,
                radius = radius,
                center = center,
                style = Stroke(width = borderWidthPx),
            )
        }
    }
}

/**
 * Convenience overload for [macAquaGel] with a single [tint] color and semantic specular highlight.
 */
fun Modifier.macAquaGel(
    tint: Color,
    cornerRadius: Dp = 999.dp,
): Modifier = this then ThemedMacAquaGelElement(
    tint = tint,
    highlight = null,
    cornerRadius = cornerRadius,
)

private data class ThemedMacAquaGelElement(
    val tint: Color,
    val highlight: Color?,
    val cornerRadius: Dp,
) : ModifierNodeElement<ThemedMacAquaGelNode>() {

    override fun create(): ThemedMacAquaGelNode = ThemedMacAquaGelNode(
        tint = tint,
        highlight = highlight,
        cornerRadius = cornerRadius,
    )

    override fun update(node: ThemedMacAquaGelNode) {
        node.update(
            tint = tint,
            highlight = highlight,
            cornerRadius = cornerRadius,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaGel"
        properties["tint"] = tint
        if (highlight != null) {
            properties["highlight"] = highlight
        }
        properties["cornerRadius"] = cornerRadius
    }
}

private class ThemedMacAquaGelNode(
    private var tint: Color,
    private var highlight: Color?,
    private var cornerRadius: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    fun update(
        tint: Color,
        highlight: Color?,
        cornerRadius: Dp,
    ) {
        val changed = this.tint != tint ||
            this.highlight != highlight ||
            this.cornerRadius != cornerRadius
        this.tint = tint
        this.highlight = highlight
        this.cornerRadius = cornerRadius
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val resolvedHighlight = highlight ?: currentValueOf(LocalLinkpoint).specularHighlight
        val policy = MacAquaAccessibilityPolicy.from(
            highContrast = currentValueOf(LocalHighContrastEnabled),
            glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
        )
        val effectiveBase = if (policy.forceOpaqueContainer && tint != Color.Transparent) {
            tint.copy(alpha = 1f)
        } else {
            tint
        }
        drawMacAquaGel(
            base = effectiveBase,
            highlight = resolvedHighlight,
            cornerRadius = cornerRadius,
            glassEnabled = policy.allowGelSpecular,
        )
        drawContent()
    }
}

/**
 * Resolved sheen parameters for [Modifier.macAquaPorcelainSurface]. Extracted as a
 * pure-value helper so unit tests can assert luminance-aware crown, falloff, and rim alphas
 * directly against [ColorContrast.aquaPorcelainCompositeEnvelope].
 */
@Immutable
data class MacAquaPorcelainSheenSpec(
    val isLightBackdrop: Boolean,
    val highlightColor: Color,
    val shadowColor: Color,
    val crownHighlightAlpha: Float,
    val midHighlightAlpha: Float,
    val bottomShadowAlpha: Float,
    val topRimAlpha: Float,
)

fun resolveMacAquaPorcelainSheenSpec(
    containerColor: Color,
    fallbackIsLight: Boolean,
    colorScheme: ColorScheme,
    specularHighlight: Color,
): MacAquaPorcelainSheenSpec {
    val isLightBackdrop = if (containerColor != Color.Unspecified && containerColor != Color.Transparent) {
        ColorContrast.isLightSurface(containerColor)
    } else {
        fallbackIsLight
    }
    return MacAquaPorcelainSheenSpec(
        isLightBackdrop = isLightBackdrop,
        highlightColor = ColorContrast.aquaPorcelainHighlightFor(
            colorScheme = colorScheme,
            isLightBackdrop = isLightBackdrop,
            specularHighlight = specularHighlight,
        ),
        shadowColor = colorScheme.scrim,
        crownHighlightAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA
        },
        midHighlightAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_MID_HIGHLIGHT_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_MID_HIGHLIGHT_ALPHA
        },
        bottomShadowAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_SHADOW_ALPHA
        },
        topRimAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_RIM_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_RIM_ALPHA
        },
    )
}

/**
 * Renders a Mac OS X Aqua brushed porcelain surface treatment behind child content without
 * replacing the backdrop shader, preserving `ShadowPolicy.ELEVATED` drop shadows and identical
 * rendering across API 26–35 (including when `LocalGlassEffectsEnabled` is `false`).
 *
 * Paints the base fill (when [paintBaseFill] is `true` and [containerColor] is specified and
 * non-transparent), followed by a soft top porcelain highlight, gentle vertical luminance gradient,
 * and subtle inner top hairline rim derived from the active theme tokens and [containerColor]
 * luminance (falling back to `LocalLinkpoint.current.isLight` when [containerColor] is
 * [Color.Unspecified]), all before calling `drawContent()` so foreground text and icons stay
 * crisp and un-veiled.
 */
fun Modifier.macAquaPorcelainSurface(
    cornerRadius: Dp = 14.dp,
    bottomCornerRadius: Dp = cornerRadius,
    cornerRadii: SurfaceCornerRadii? = null,
    containerColor: Color = Color.Unspecified,
    paintBaseFill: Boolean = false,
): Modifier = this then ThemedMacAquaPorcelainSurfaceElement(
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    cornerRadii = cornerRadii,
    containerColor = containerColor,
    paintBaseFill = paintBaseFill,
)

private data class ThemedMacAquaPorcelainSurfaceElement(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val cornerRadii: SurfaceCornerRadii?,
    val containerColor: Color,
    val paintBaseFill: Boolean,
) : ModifierNodeElement<ThemedMacAquaPorcelainSurfaceNode>() {

    override fun create(): ThemedMacAquaPorcelainSurfaceNode = ThemedMacAquaPorcelainSurfaceNode(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
        containerColor = containerColor,
        paintBaseFill = paintBaseFill,
    )

    override fun update(node: ThemedMacAquaPorcelainSurfaceNode) {
        node.update(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            cornerRadii = cornerRadii,
            containerColor = containerColor,
            paintBaseFill = paintBaseFill,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaPorcelainSurface"
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        if (containerColor != Color.Unspecified) {
            properties["containerColor"] = containerColor
        }
        if (paintBaseFill) {
            properties["paintBaseFill"] = true
        }
    }
}

private class ThemedMacAquaPorcelainSurfaceNode(
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
    private var cornerRadii: SurfaceCornerRadii?,
    private var containerColor: Color,
    private var paintBaseFill: Boolean,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedClipPath: Path? = null

    fun update(
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
        cornerRadii: SurfaceCornerRadii?,
        containerColor: Color,
        paintBaseFill: Boolean,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.cornerRadii != cornerRadii ||
            this.containerColor != containerColor ||
            this.paintBaseFill != paintBaseFill
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        this.cornerRadii = cornerRadii
        this.containerColor = containerColor
        this.paintBaseFill = paintBaseFill
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        if (size.width > 0f && size.height > 0f) {
            val policy = MacAquaAccessibilityPolicy.from(
                highContrast = currentValueOf(LocalHighContrastEnabled),
                glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
            )
            val shouldPaintBaseFill = paintBaseFill &&
                containerColor != Color.Unspecified &&
                containerColor != Color.Transparent
            if (shouldPaintBaseFill || policy.allowPorcelainHighlights) {
                val maxRadius = minOf(size.width, size.height) * 0.5f
                val topLeftR = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
                val topRightR = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
                val bottomRightR = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
                val bottomLeftR = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)

                val clipPath = if (
                    cachedClipPath == null ||
                    cachedSize != size ||
                    cachedTopLeftRadiusPx != topLeftR ||
                    cachedTopRightRadiusPx != topRightR ||
                    cachedBottomRightRadiusPx != bottomRightR ||
                    cachedBottomLeftRadiusPx != bottomLeftR
                ) {
                    Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = 0f,
                                top = 0f,
                                right = size.width,
                                bottom = size.height,
                                topLeftCornerRadius = CornerRadius(topLeftR, topLeftR),
                                topRightCornerRadius = CornerRadius(topRightR, topRightR),
                                bottomRightCornerRadius = CornerRadius(bottomRightR, bottomRightR),
                                bottomLeftCornerRadius = CornerRadius(bottomLeftR, bottomLeftR),
                            ),
                        )
                    }.also {
                        cachedClipPath = it
                        cachedSize = size
                        cachedTopLeftRadiusPx = topLeftR
                        cachedTopRightRadiusPx = topRightR
                        cachedBottomRightRadiusPx = bottomRightR
                        cachedBottomLeftRadiusPx = bottomLeftR
                    }
                } else {
                    cachedClipPath!!
                }

                clipPath(clipPath) {
                    if (shouldPaintBaseFill) {
                        val effectiveBase = if (policy.forceOpaqueContainer) {
                            containerColor.copy(alpha = 1f)
                        } else {
                            containerColor
                        }
                        drawRect(color = effectiveBase)
                    }

                    if (policy.allowPorcelainHighlights) {
                        val lp = currentValueOf(LocalLinkpoint)
                        val cs = currentValueOf(LocalLinkpointColorScheme)
                        val sheen = resolveMacAquaPorcelainSheenSpec(
                            containerColor = containerColor,
                            fallbackIsLight = lp.isLight,
                            colorScheme = cs,
                            specularHighlight = lp.specularHighlight,
                        )
                        val highlight = sheen.highlightColor
                        val shadow = sheen.shadowColor

                        // Soft top porcelain highlight (gentle crown, no Frutiger Aero horizon split)
                        val highlightHeight = (size.height * 0.36f).coerceAtLeast(1f)
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to highlight.copy(alpha = sheen.crownHighlightAlpha),
                                    0.65f to highlight.copy(alpha = sheen.midHighlightAlpha),
                                    1.0f to Color.Transparent,
                                ),
                                startY = 0f,
                                endY = highlightHeight,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(size.width, highlightHeight),
                        )

                        // Gentle vertical porcelain luminance falloff toward the lower edge
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.55f to Color.Transparent,
                                    1.0f to shadow.copy(alpha = sheen.bottomShadowAlpha),
                                ),
                            ),
                        )

                        // Subtle inner top hairline rim
                        val rimPx = 1.dp.toPx().coerceAtLeast(1f)
                        drawRect(
                            color = highlight.copy(alpha = sheen.topRimAlpha),
                            topLeft = Offset.Zero,
                            size = Size(size.width, rimPx),
                        )
                    }
                }
            }
        }
        drawContent()
    }
}

/**
 * Authentic Windows 95 / 98 and Winamp Classic chiseled 3D double-bevel border.
 * When [sunken] is false: bright top/left edges, dark bottom/right edges (raised button/window).
 * When [sunken] is true: dark top/left edges, bright bottom/right edges (pressed button / inset well).
 */
fun Modifier.bevel3DFrame(
    sunken: Boolean = false,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
    doubleBevel: Boolean = true,
    strokeWidth: Dp = 1.25.dp,
    cornerRadius: Dp = 0.dp,
    bottomCornerRadius: Dp = cornerRadius,
    isLightSurface: Boolean? = null,
    outerInset: Dp = 0.dp,
): Modifier = this then Bevel3DFrameElement(
    sunken = sunken,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = doubleBevel,
    strokeWidth = strokeWidth,
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    isLightSurface = isLightSurface,
    outerInset = outerInset,
)

data class Bevel3DFrameElement(
    val sunken: Boolean,
    val lightEdge: Color?,
    val darkEdge: Color?,
    val innerLight: Color?,
    val innerDark: Color?,
    val doubleBevel: Boolean,
    val strokeWidth: Dp,
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val isLightSurface: Boolean? = null,
    val outerInset: Dp = 0.dp,
) : ModifierNodeElement<Bevel3DFrameNode>() {

    override fun create(): Bevel3DFrameNode = Bevel3DFrameNode(
        sunken = sunken,
        lightEdge = lightEdge,
        darkEdge = darkEdge,
        innerLight = innerLight,
        innerDark = innerDark,
        doubleBevel = doubleBevel,
        strokeWidth = strokeWidth,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        isLightSurface = isLightSurface,
        outerInset = outerInset,
    )

    override fun update(node: Bevel3DFrameNode) {
        node.update(
            sunken = sunken,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
            doubleBevel = doubleBevel,
            strokeWidth = strokeWidth,
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            isLightSurface = isLightSurface,
            outerInset = outerInset,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "bevel3DFrame"
        properties["sunken"] = sunken
        properties["lightEdge"] = lightEdge
        properties["darkEdge"] = darkEdge
        properties["innerLight"] = innerLight
        properties["innerDark"] = innerDark
        properties["doubleBevel"] = doubleBevel
        properties["strokeWidth"] = strokeWidth
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["isLightSurface"] = isLightSurface
        properties["outerInset"] = outerInset
    }
}

data class ResolvedBevel3DColors(
    val outerLight: Color,
    val outerDark: Color,
    val innerLight: Color,
    val innerDark: Color,
)

fun bevel3DHostSurfaceEnvelope(colorScheme: ColorScheme): List<Color> = listOf(
    colorScheme.background,
    colorScheme.surface,
    colorScheme.surfaceContainerHigh,
    colorScheme.surfaceContainerHighest,
)

fun resolveBevel3DStrokeWidth(
    baseStrokeWidth: Dp,
    highContrast: Boolean,
): Dp = if (highContrast && baseStrokeWidth > 0.dp) {
    baseStrokeWidth.coerceAtLeast(2.dp)
} else {
    baseStrokeWidth
}

fun resolveBevel3DColors(
    isLight: Boolean,
    specularHighlight: Color,
    surfaceBright: Color,
    scrim: Color,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
    hostSurfaces: List<Color> = emptyList(),
    highContrast: Boolean = false,
): ResolvedBevel3DColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    return if (isLight) {
        val rawOuterDark = darkEdge ?: scrim.copy(alpha = 0.58f)
        val calibratedOuterDark = if (darkEdge == null && hostSurfaces.isNotEmpty()) {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = rawOuterDark,
                backgrounds = hostSurfaces,
                minRatio = chromeFloor,
                clampOpaque = true,
            )
        } else {
            rawOuterDark
        }
        ResolvedBevel3DColors(
            outerLight = lightEdge ?: specularHighlight.copy(alpha = 0.72f),
            outerDark = calibratedOuterDark,
            innerLight = innerLight ?: specularHighlight.copy(alpha = 0.34f),
            innerDark = innerDark ?: scrim.copy(alpha = 0.28f),
        )
    } else {
        val rawOuterLight = lightEdge
            ?: ColorContrast.blend(surfaceBright, specularHighlight, 0.35f).copy(alpha = 0.72f)
        val calibratedOuterLight = if (lightEdge == null && hostSurfaces.isNotEmpty()) {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = rawOuterLight,
                backgrounds = hostSurfaces,
                minRatio = chromeFloor,
                clampOpaque = true,
            )
        } else {
            rawOuterLight
        }
        ResolvedBevel3DColors(
            outerLight = calibratedOuterLight,
            outerDark = darkEdge ?: scrim.copy(alpha = 0.92f),
            innerLight = innerLight
                ?: ColorContrast.blend(surfaceBright, specularHighlight, 0.18f).copy(alpha = 0.42f),
            innerDark = innerDark ?: scrim.copy(alpha = 0.56f),
        )
    }
}

fun DrawScope.drawMiteredBevelRing(
    width: Float,
    height: Float,
    inset: Float,
    thickness: Float,
    topLeftColor: Color,
    bottomRightColor: Color,
    topLeftPath: Path,
    bottomRightPath: Path,
) {
    val left = inset
    val top = inset
    val right = width - inset
    val bottom = height - inset
    val innerLeft = left + thickness
    val innerTop = top + thickness
    val innerRight = right - thickness
    val innerBottom = bottom - thickness

    // Unified top + left mitered bevel polygon: seamless top-left corner,
    // 45-degree mitered joins at top-right and bottom-left corners.
    topLeftPath.rewind()
    topLeftPath.moveTo(left, bottom)
    topLeftPath.lineTo(left, top)
    topLeftPath.lineTo(right, top)
    topLeftPath.lineTo(innerRight, innerTop)
    topLeftPath.lineTo(innerLeft, innerTop)
    topLeftPath.lineTo(innerLeft, innerBottom)
    topLeftPath.close()
    drawPath(path = topLeftPath, color = topLeftColor)

    // Unified bottom + right mitered bevel polygon: seamless bottom-right corner,
    // 45-degree mitered joins meeting top-left at top-right and bottom-left corners.
    bottomRightPath.rewind()
    bottomRightPath.moveTo(right, top)
    bottomRightPath.lineTo(right, bottom)
    bottomRightPath.lineTo(left, bottom)
    bottomRightPath.lineTo(innerLeft, innerBottom)
    bottomRightPath.lineTo(innerRight, innerBottom)
    bottomRightPath.lineTo(innerRight, innerTop)
    bottomRightPath.close()
    drawPath(path = bottomRightPath, color = bottomRightColor)
}

class Bevel3DFrameNode(
    private var sunken: Boolean,
    private var lightEdge: Color?,
    private var darkEdge: Color?,
    private var innerLight: Color?,
    private var innerDark: Color?,
    private var doubleBevel: Boolean,
    private var strokeWidth: Dp,
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
    private var isLightSurface: Boolean? = null,
    private var outerInset: Dp = 0.dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private val outerTopLeftPath = Path()
    private val outerBottomRightPath = Path()
    private val innerTopLeftPath = Path()
    private val innerBottomRightPath = Path()

    fun update(
        sunken: Boolean,
        lightEdge: Color?,
        darkEdge: Color?,
        innerLight: Color?,
        innerDark: Color?,
        doubleBevel: Boolean,
        strokeWidth: Dp,
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
        isLightSurface: Boolean? = null,
        outerInset: Dp = 0.dp,
    ) {
        val changed = this.sunken != sunken ||
            this.lightEdge != lightEdge ||
            this.darkEdge != darkEdge ||
            this.innerLight != innerLight ||
            this.innerDark != innerDark ||
            this.doubleBevel != doubleBevel ||
            this.strokeWidth != strokeWidth ||
            this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.isLightSurface != isLightSurface ||
            this.outerInset != outerInset
        this.sunken = sunken
        this.lightEdge = lightEdge
        this.darkEdge = darkEdge
        this.innerLight = innerLight
        this.innerDark = innerDark
        this.doubleBevel = doubleBevel
        this.strokeWidth = strokeWidth
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        this.isLightSurface = isLightSurface
        this.outerInset = outerInset
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val w = size.width
        val h = size.height
        val look = currentValueOf(LocalLinkpointLook)
        val highContrast = currentValueOf(LocalHighContrastEnabled) || look.highContrast
        val rawStroke = resolveBevel3DStrokeWidth(strokeWidth, highContrast).toPx()
        if (w <= 0f || h <= 0f || rawStroke <= 0f) return
        val baseInset = outerInset.toPx().coerceAtLeast(0f).coerceAtMost(minOf(w, h) / 2f)
        val availableW = (w - baseInset * 2f).coerceAtLeast(0f)
        val availableH = (h - baseInset * 2f).coerceAtLeast(0f)
        if (availableW <= 0f || availableH <= 0f) return
        val stroke = rawStroke.coerceAtMost(minOf(availableW, availableH) / 2f)

        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val resolved = resolveBevel3DColors(
            isLight = isLightSurface ?: lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
            hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
            highContrast = highContrast,
        )
        val topLeftOuter = if (sunken) resolved.outerDark else resolved.outerLight
        val bottomRightOuter = if (sunken) resolved.outerLight else resolved.outerDark
        val topLeftInner = if (sunken) resolved.innerDark else resolved.innerLight
        val bottomRightInner = if (sunken) resolved.innerLight else resolved.innerDark

        val isSharp = cornerRadius <= 0.dp && bottomCornerRadius <= 0.dp
        if (isSharp) {
            drawMiteredBevelRing(
                width = w,
                height = h,
                inset = baseInset,
                thickness = stroke,
                topLeftColor = topLeftOuter,
                bottomRightColor = bottomRightOuter,
                topLeftPath = outerTopLeftPath,
                bottomRightPath = outerBottomRightPath,
            )

            if (doubleBevel && availableW > stroke * 6f && availableH > stroke * 6f) {
                drawMiteredBevelRing(
                    width = w,
                    height = h,
                    inset = baseInset + stroke,
                    thickness = stroke,
                    topLeftColor = topLeftInner,
                    bottomRightColor = bottomRightInner,
                    topLeftPath = innerTopLeftPath,
                    bottomRightPath = innerBottomRightPath,
                )
            }
        } else {
            val topRadiusPx = cornerRadius.toPx().coerceAtLeast(0f)
            val bottomRadiusPx = bottomCornerRadius.toPx().coerceAtLeast(0f)
            drawRoundedBevelRing(
                width = w,
                height = h,
                inset = baseInset,
                thickness = stroke,
                topRadiusPx = topRadiusPx,
                bottomRadiusPx = bottomRadiusPx,
                topLeftColor = topLeftOuter,
                bottomRightColor = bottomRightOuter,
                topLeftPath = outerTopLeftPath,
                bottomRightPath = outerBottomRightPath,
            )

            if (doubleBevel && availableW > stroke * 6f && availableH > stroke * 6f) {
                drawRoundedBevelRing(
                    width = w,
                    height = h,
                    inset = baseInset + stroke,
                    thickness = stroke,
                    topRadiusPx = topRadiusPx,
                    bottomRadiusPx = bottomRadiusPx,
                    topLeftColor = topLeftInner,
                    bottomRightColor = bottomRightInner,
                    topLeftPath = innerTopLeftPath,
                    bottomRightPath = innerBottomRightPath,
                )
            }
        }
    }

    private fun DrawScope.drawRoundedBevelRing(
        width: Float,
        height: Float,
        inset: Float,
        thickness: Float,
        topRadiusPx: Float,
        bottomRadiusPx: Float,
        topLeftColor: Color,
        bottomRightColor: Color,
        topLeftPath: Path,
        bottomRightPath: Path,
    ) {
        val left = inset
        val top = inset
        val right = width - inset
        val bottom = height - inset
        val ringW = right - left
        val ringH = bottom - top
        if (ringW <= 0f || ringH <= 0f) return

        val maxOuterR = minOf(ringW, ringH) * 0.5f
        val outerTopR = (topRadiusPx - inset).coerceIn(0f, maxOuterR)
        val outerBottomR = (bottomRadiusPx - inset).coerceIn(0f, maxOuterR)
        if (outerTopR <= 0f && outerBottomR <= 0f) {
            drawMiteredBevelRing(
                width = width,
                height = height,
                inset = inset,
                thickness = thickness,
                topLeftColor = topLeftColor,
                bottomRightColor = bottomRightColor,
                topLeftPath = topLeftPath,
                bottomRightPath = bottomRightPath,
            )
            return
        }

        val innerLeft = left + thickness
        val innerTop = top + thickness
        val innerRight = right - thickness
        val innerBottom = bottom - thickness
        val maxInnerR = minOf((innerRight - innerLeft).coerceAtLeast(0f), (innerBottom - innerTop).coerceAtLeast(0f)) * 0.5f
        val innerTopR = (outerTopR - thickness).coerceIn(0f, maxInnerR)
        val innerBottomR = (outerBottomR - thickness).coerceIn(0f, maxInnerR)

        // Top-left rounded bevel half: outer clockwise from bottom-left 135° to top-right 315°,
        // then inner counter-clockwise from 315° back to 135°.
        topLeftPath.rewind()
        if (outerBottomR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(left, bottom - 2f * outerBottomR, left + 2f * outerBottomR, bottom),
                startAngleDegrees = 135f,
                sweepAngleDegrees = 45f,
                forceMoveTo = true,
            )
        } else {
            topLeftPath.moveTo(left, bottom)
        }
        if (outerTopR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(left, top, left + 2f * outerTopR, top + 2f * outerTopR),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            topLeftPath.arcTo(
                rect = Rect(right - 2f * outerTopR, top, right, top + 2f * outerTopR),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 45f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(left, top)
            topLeftPath.lineTo(right, top)
        }
        if (innerTopR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(innerRight - 2f * innerTopR, innerTop, innerRight, innerTop + 2f * innerTopR),
                startAngleDegrees = 315f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
            topLeftPath.arcTo(
                rect = Rect(innerLeft, innerTop, innerLeft + 2f * innerTopR, innerTop + 2f * innerTopR),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(innerRight, innerTop)
            topLeftPath.lineTo(innerLeft, innerTop)
        }
        if (innerBottomR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(innerLeft, innerBottom - 2f * innerBottomR, innerLeft + 2f * innerBottomR, innerBottom),
                startAngleDegrees = 180f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(innerLeft, innerBottom)
        }
        topLeftPath.close()
        drawPath(path = topLeftPath, color = topLeftColor)

        // Bottom-right rounded bevel half: outer clockwise from top-right 315° to bottom-left 135°,
        // then inner counter-clockwise from 135° back to 315°.
        bottomRightPath.rewind()
        if (outerTopR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(right - 2f * outerTopR, top, right, top + 2f * outerTopR),
                startAngleDegrees = 315f,
                sweepAngleDegrees = 45f,
                forceMoveTo = true,
            )
        } else {
            bottomRightPath.moveTo(right, top)
        }
        if (outerBottomR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(right - 2f * outerBottomR, bottom - 2f * outerBottomR, right, bottom),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            bottomRightPath.arcTo(
                rect = Rect(left, bottom - 2f * outerBottomR, left + 2f * outerBottomR, bottom),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 45f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(right, bottom)
            bottomRightPath.lineTo(left, bottom)
        }
        if (innerBottomR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(innerLeft, innerBottom - 2f * innerBottomR, innerLeft + 2f * innerBottomR, innerBottom),
                startAngleDegrees = 135f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
            bottomRightPath.arcTo(
                rect = Rect(innerRight - 2f * innerBottomR, innerBottom - 2f * innerBottomR, innerRight, innerBottom),
                startAngleDegrees = 90f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(innerLeft, innerBottom)
            bottomRightPath.lineTo(innerRight, innerBottom)
        }
        if (innerTopR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(innerRight - 2f * innerTopR, innerTop, innerRight, innerTop + 2f * innerTopR),
                startAngleDegrees = 360f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(innerRight, innerTop)
        }
        bottomRightPath.close()
        drawPath(path = bottomRightPath, color = bottomRightColor)
    }
}

/**
 * Convenience overload for [bevel3DFrame] using [raised] polarity, bevel [thickness],
 * an explicit [doubleBevel] toggle, and optional rounded corner radii.
 */
fun Modifier.bevel3DFrame(
    raised: Boolean,
    thickness: Dp = 1.5.dp,
    doubleBevel: Boolean = false,
    cornerRadius: Dp = 0.dp,
    bottomCornerRadius: Dp = cornerRadius,
    isLightSurface: Boolean? = null,
    outerInset: Dp = 0.dp,
): Modifier = bevel3DFrame(
    sunken = !raised,
    doubleBevel = doubleBevel,
    strokeWidth = thickness,
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    isLightSurface = isLightSurface,
    outerInset = outerInset,
)
