package app.linkpoint.viewer.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast

private fun liquidGlassCanvasTopSpecularAlpha(isLight: Boolean): Float = if (isLight) 0.18f else 0.06f

/**
 * Include the actual Canvas source-over specular extremes as well as the shared AGSL model.
 * The Canvas gradient is a separate overlay, not a change to the fill shader's RGB/alpha.
 */
internal fun liquidGlassCanvasCompositeEnvelope(
    tint: Color,
    highlight: Color,
    isLight: Boolean,
    refractionStrength: Float,
    accent: Color = highlight,
): List<Color> {
    val plainOverBlack = tint.compositeOver(ColorContrast.BLACK)
    val plainOverWhite = tint.compositeOver(ColorContrast.WHITE)
    val specular = highlight.copy(alpha = liquidGlassCanvasTopSpecularAlpha(isLight))
    return ColorContrast.liquidGlassCompositeEnvelope(tint, highlight, isLight, refractionStrength, accent = accent) +
        listOf(
            plainOverBlack,
            plainOverWhite,
            specular.compositeOver(plainOverBlack),
            specular.compositeOver(plainOverWhite),
        )
}

fun resolveLiquidGlassCanvasTint(
    baseTint: Color,
    alpha: Float,
    highlight: Color,
    isLight: Boolean,
    refractionStrength: Float,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    accent: Color = highlight,
): Color {
    val initial = ColorContrast.resolveLiquidGlassTint(
        baseTint,
        alpha,
        highlight,
        isLight,
        refractionStrength,
        minTextContrast = minTextContrast,
        accent = accent,
    )
    val ink = if (isLight) ColorContrast.BLACK else ColorContrast.WHITE
    fun feasible(tint: Color): Boolean = liquidGlassCanvasCompositeEnvelope(
        tint = tint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
        accent = accent,
    ).all {
        ColorContrast.contrastRatio(ink, it) >= minTextContrast
    }
    if (feasible(initial)) return initial

    // Only deepen/lighten a tint (and, if necessary, raise opacity) when actual Canvas ink
    // would otherwise fall below the established text contrast floor.
    val target = if (isLight) ColorContrast.WHITE else ColorContrast.BLACK
    fun candidate(t: Float, targetAlpha: Float): Color = Color(
        red = initial.red + (target.red - initial.red) * t,
        green = initial.green + (target.green - initial.green) * t,
        blue = initial.blue + (target.blue - initial.blue) * t,
        alpha = initial.alpha + (targetAlpha - initial.alpha) * t,
    )
    val fixedAlpha = if (feasible(candidate(1f, initial.alpha))) {
        initial.alpha
    } else {
        ColorContrast.LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX
    }
    var lo = 0f
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (feasible(candidate(mid, fixedAlpha))) hi = mid else lo = mid
    }
    return candidate(hi, fixedAlpha)
}

/**
 * Reusable per-overlay draw cache for [drawLiquidGlassCanvasFrame], eliminating steady-state
 * per-frame [Stroke], specular [Brush.verticalGradient], and rim-geometry allocations across
 * `Canvas` draw loops with panning `topLeft` positions and mixed label heights.
 */
class LiquidGlassCanvasFrameCache {
    internal val rimGeometry: MutableLiquidGlassCanvasFrameRimGeometry =
        MutableLiquidGlassCanvasFrameRimGeometry()

    private val strokeWidths = FloatArray(STROKE_CACHE_SIZE) { Float.NaN }
    private val strokes = arrayOfNulls<Stroke>(STROKE_CACHE_SIZE)
    private var nextStrokeSlot: Int = 0

    private val specularHeights = FloatArray(SPECULAR_BRUSH_CACHE_SIZE) { Float.NaN }
    private val specularHighlights = LongArray(SPECULAR_BRUSH_CACHE_SIZE)
    private val specularIsLights = BooleanArray(SPECULAR_BRUSH_CACHE_SIZE)
    private val specularAlphaScales = FloatArray(SPECULAR_BRUSH_CACHE_SIZE) { Float.NaN }
    private val specularBrushes = arrayOfNulls<Brush>(SPECULAR_BRUSH_CACHE_SIZE)
    private var nextSpecularSlot: Int = 0

    fun stroke(strokeWidthPx: Float): Stroke {
        for (i in 0 until STROKE_CACHE_SIZE) {
            val cached = strokes[i]
            if (cached != null && strokeWidths[i] == strokeWidthPx) {
                return cached
            }
        }
        val created = Stroke(width = strokeWidthPx)
        val slot = nextStrokeSlot
        strokeWidths[slot] = strokeWidthPx
        strokes[slot] = created
        nextStrokeSlot = (slot + 1) % STROKE_CACHE_SIZE
        return created
    }

    fun specularBrush(
        heightPx: Float,
        highlight: Color,
        isLight: Boolean,
        alphaScale: Float,
    ): Brush {
        val highlightBits = highlight.value.toLong()
        for (i in 0 until SPECULAR_BRUSH_CACHE_SIZE) {
            val cached = specularBrushes[i]
            if (cached != null &&
                specularHeights[i] == heightPx &&
                specularHighlights[i] == highlightBits &&
                specularIsLights[i] == isLight &&
                specularAlphaScales[i] == alphaScale
            ) {
                return cached
            }
        }
        val created = buildLiquidGlassCanvasSpecularBrush(
            heightPx = heightPx,
            highlight = highlight,
            isLight = isLight,
            alphaScale = alphaScale,
        )
        val slot = nextSpecularSlot
        specularHeights[slot] = heightPx
        specularHighlights[slot] = highlightBits
        specularIsLights[slot] = isLight
        specularAlphaScales[slot] = alphaScale
        specularBrushes[slot] = created
        nextSpecularSlot = (slot + 1) % SPECULAR_BRUSH_CACHE_SIZE
        return created
    }

    companion object {
        internal const val STROKE_CACHE_SIZE: Int = 8
        internal const val SPECULAR_BRUSH_CACHE_SIZE: Int = 8
    }
}

private fun buildLiquidGlassCanvasSpecularBrush(
    heightPx: Float,
    highlight: Color,
    isLight: Boolean,
    alphaScale: Float,
): Brush {
    val topSpecularAlpha = liquidGlassCanvasTopSpecularAlpha(isLight) * alphaScale
    val midSpecularAlpha = (if (isLight) 0.04f else 0.015f) * alphaScale
    val bottomCausticAlpha = (if (isLight) 0.06f else 0.03f) * alphaScale
    return Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = topSpecularAlpha),
            0.28f to highlight.copy(alpha = midSpecularAlpha),
            0.62f to Color.Transparent,
            1.0f to highlight.copy(alpha = bottomCausticAlpha),
        ),
        startY = 0f,
        endY = heightPx,
    )
}

/**
 * Shared `DrawScope` Liquid Glass frosted frame helper for rounded-rectangle Canvas overlays
 * (tooltips, projected world labels, speech/voice bubbles, and off-screen sound radar caption pills).
 *
 * Renders the calibrated frosted tint fill, vertical upper specular meniscus + subtle bottom
 * caustic gradient, inner specular highlight stroke, and contrast-verified outer rim stroke with
 * zero `Path` or `RuntimeShader` allocations when [glassEnabled] is `true`. Collapses to an
 * opaque `1.0f` fill (scaled only by [alphaScale] for fade animations) when [glassEnabled] is `false`.
 * Pass a remembered [LiquidGlassCanvasFrameCache] via [drawCache] to eliminate steady-state
 * per-frame [Stroke], [Brush], and rim-geometry allocations.
 */
fun DrawScope.drawLiquidGlassCanvasFrame(
    topLeft: Offset,
    size: Size,
    cornerRadiusPx: Float,
    fillTint: Color,
    highlight: Color,
    borderColor: Color,
    isLight: Boolean,
    glassEnabled: Boolean = true,
    borderWidthPx: Float = 1.dp.toPx(),
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
    drawCache: LiquidGlassCanvasFrameCache? = null,
) {
    if (!topLeft.x.isFinite() || !topLeft.y.isFinite()) return
    if (!size.width.isFinite() || !size.height.isFinite() || size.width <= 0f || size.height <= 0f) return
    if (!alphaScale.isFinite()) return
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (clampedScale <= 0f) return

    val maxRadiusPx = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    val clampedRadiusPx = if (cornerRadiusPx.isFinite()) cornerRadiusPx.coerceIn(0f, maxRadiusPx) else 0f
    val corner = CornerRadius(clampedRadiusPx, clampedRadiusPx)
    val highlightStrokePx = 1.dp.toPx()
    val rimGeometry = if (drawRim) {
        val scratch = drawCache?.rimGeometry ?: MutableLiquidGlassCanvasFrameRimGeometry()
        fillLiquidGlassCanvasFrameRimGeometry(
            out = scratch,
            size = size,
            cornerRadius = corner,
            borderWidthPx = borderWidthPx,
            highlightStrokePx = highlightStrokePx,
        )
        scratch
    } else {
        null
    }
    val effectiveBorder = if (clampedScale < 1f) {
        borderColor.copy(alpha = borderColor.alpha * clampedScale)
    } else {
        borderColor
    }

    // Both modes use the same rounded frame geometry. Only enabled glass
    // contributes the specular fill and inset highlight before the outer rim.
    val effectiveFill = if (!glassEnabled) {
        fillTint.copy(alpha = clampedScale)
    } else if (clampedScale < 1f) {
        fillTint.copy(alpha = fillTint.alpha * clampedScale)
    } else {
        fillTint
    }

    translate(left = topLeft.x, top = topLeft.y) {
        drawGlassRoundRect(
            color = effectiveFill,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )

        if (glassEnabled) {
            val specularBrush = drawCache?.specularBrush(
                heightPx = size.height,
                highlight = highlight,
                isLight = isLight,
                alphaScale = clampedScale,
            ) ?: buildLiquidGlassCanvasSpecularBrush(
                heightPx = size.height,
                highlight = highlight,
                isLight = isLight,
                alphaScale = clampedScale,
            )
            drawGlassRoundRect(
                brush = specularBrush,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
            )

            if (rimGeometry != null && rimGeometry.hasInnerHighlight) {
                val innerStrokeAlpha = (if (isLight) 0.28f else 0.16f) * clampedScale
                val highlightStroke = drawCache?.stroke(highlightStrokePx) ?: Stroke(width = highlightStrokePx)
                drawGlassRoundRect(
                    color = highlight.copy(alpha = innerStrokeAlpha),
                    topLeft = Offset(rimGeometry.innerLeft, rimGeometry.innerTop),
                    size = Size(rimGeometry.innerWidth, rimGeometry.innerHeight),
                    cornerRadius = CornerRadius(rimGeometry.innerCornerRadiusX, rimGeometry.innerCornerRadiusY),
                    style = highlightStroke,
                )
            }
        }
        if (drawRim && borderWidthPx.isFinite() && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            val borderStroke = drawCache?.stroke(borderWidthPx) ?: Stroke(width = borderWidthPx)
            if (rimGeometry != null && rimGeometry.outerInsetPx > 0f) {
                drawGlassRoundRect(
                    color = effectiveBorder,
                    topLeft = Offset(rimGeometry.outerLeft, rimGeometry.outerTop),
                    size = Size(rimGeometry.outerWidth, rimGeometry.outerHeight),
                    cornerRadius = CornerRadius(rimGeometry.outerCornerRadiusX, rimGeometry.outerCornerRadiusY),
                    style = borderStroke,
                )
            } else {
                drawGlassRoundRect(
                    color = effectiveBorder,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = corner,
                    style = borderStroke,
                )
            }
        }
    }
}
