package app.linkpoint.viewer.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure AGSL shader source strings for Android 13+ (API 33+) [RuntimeShader] rendering.
 * Kept as public constants so JVM contract tests can validate shader syntax & uniforms.
 */

fun Modifier.roundedTactileBevel(
    cornerRadius: Dp = 12.dp,
    bottomCornerRadius: Dp = cornerRadius,
    raised: Boolean = true,
    drawRim: Boolean = true,
    rimColor: Color? = null,
    omitBottomEdgeWhenFlat: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    enabled: Boolean = true,
): Modifier = this then RoundedTactileBevelElement(
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    raised = raised,
    drawRim = drawRim,
    rimColor = rimColor,
    omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
    cornerRadii = cornerRadii,
    enabled = enabled,
)

/**
 * Extracts explicit four-corner radii when [shape] is a [CornerBasedShape] with distinct
 * corners (e.g., top-rounded sheets with `0.dp` bottom corners or side sheets). Returns `null`
 * for symmetric shapes so callers keep their default uniform radius.
 */
fun resolveThemedSurfaceCornerRadii(shape: Shape): SurfaceCornerRadii? {
    if (shape !is CornerBasedShape) return null
    val probeDensity = Density(1f)
    val probeSize = Size(1000f, 1000f)
    val topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    if (topStart == topEnd && topEnd == bottomEnd && bottomEnd == bottomStart) return null
    return SurfaceCornerRadii(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )
}

/**
 * Extracts a uniform corner radius when [shape] is [RectangleShape], [CircleShape], or a
 * symmetric [CornerBasedShape]. Returns `null` for asymmetric [CornerBasedShape] instances
 * (handled by [resolveThemedSurfaceCornerRadii]) or arbitrary custom shapes so callers can fall
 * back to their layout role default.
 */
fun resolveThemedSurfaceUniformCornerRadius(shape: Shape): Dp? {
    if (shape == RectangleShape) return 0.dp
    if (shape == CircleShape) return 999.dp
    if (shape !is CornerBasedShape) return null
    val probeDensity = Density(1f)
    val probeSize = Size(1000f, 1000f)
    val topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    if (topStart != topEnd || topEnd != bottomEnd || bottomEnd != bottomStart) return null
    return topStart
}

/**
 * Applies a Skeuomorph [roundedTactileBevel] whose corner radii are derived from [shape]
 * via [resolveThemedSurfaceCornerRadii] and [resolveThemedSurfaceUniformCornerRadius],
 * falling back to [fallbackCornerRadius] for non-[CornerBasedShape] shapes other than
 * [RectangleShape] and [CircleShape].
 *
 * Optionally clips to [shape] when [clipToShape] is `true` (callers such as text fields
 * pass `clipToShape = false` so floating labels, placeholders, and error messages are not
 * clipped outside the recessed well).
 */
fun Modifier.skeuomorphRoundedBevelForShape(
    shape: Shape,
    fallbackCornerRadius: Dp,
    raised: Boolean = true,
    drawRim: Boolean = true,
    rimColor: Color? = null,
    omitBottomEdgeWhenFlat: Boolean = false,
    clipToShape: Boolean = true,
    enabled: Boolean = true,
): Modifier {
    val resolvedCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val resolvedCornerRadius = resolvedCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: resolveThemedSurfaceUniformCornerRadius(shape)
        ?: fallbackCornerRadius
    val resolvedBottomCornerRadius = resolvedCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: resolvedCornerRadius
    val clippedModifier = if (clipToShape) clip(shape) else this
    return clippedModifier.roundedTactileBevel(
        cornerRadius = resolvedCornerRadius,
        bottomCornerRadius = resolvedBottomCornerRadius,
        raised = raised,
        drawRim = drawRim,
        rimColor = rimColor,
        omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
        cornerRadii = resolvedCornerRadii,
        enabled = enabled,
    )
}

data class RoundedTactileBevelElement(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val raised: Boolean,
    val drawRim: Boolean,
    val rimColor: Color?,
    val omitBottomEdgeWhenFlat: Boolean,
    val cornerRadii: SurfaceCornerRadii? = null,
    val enabled: Boolean = true,
) : ModifierNodeElement<RoundedTactileBevelNode>() {

    override fun create(): RoundedTactileBevelNode = RoundedTactileBevelNode(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        raised = raised,
        drawRim = drawRim,
        rimColor = rimColor,
        omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
        cornerRadii = cornerRadii,
        enabled = enabled,
    )

    override fun update(node: RoundedTactileBevelNode) {
        node.update(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            raised = raised,
            drawRim = drawRim,
            rimColor = rimColor,
            omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
            cornerRadii = cornerRadii,
            enabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "roundedTactileBevel"
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["raised"] = raised
        properties["drawRim"] = drawRim
        if (rimColor != null) {
            properties["rimColor"] = rimColor
        }
        properties["omitBottomEdgeWhenFlat"] = omitBottomEdgeWhenFlat
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        properties["enabled"] = enabled
    }
}

class RoundedTactileBevelNode(
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
    private var raised: Boolean,
    private var drawRim: Boolean,
    private var rimColor: Color?,
    private var omitBottomEdgeWhenFlat: Boolean,
    private var cornerRadii: SurfaceCornerRadii? = null,
    private var enabled: Boolean = true,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedRimPx: Float = Float.NaN
    private var cachedSkipBottom: Boolean = false
    private val clipRoundRectPath = Path()
    private val topArcPath = Path()
    private val bottomArcPath = Path()
    private val rimPath = Path()

    fun update(
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
        raised: Boolean,
        drawRim: Boolean,
        rimColor: Color?,
        omitBottomEdgeWhenFlat: Boolean,
        cornerRadii: SurfaceCornerRadii? = null,
        enabled: Boolean = true,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.raised != raised ||
            this.drawRim != drawRim ||
            this.rimColor != rimColor ||
            this.omitBottomEdgeWhenFlat != omitBottomEdgeWhenFlat ||
            this.cornerRadii != cornerRadii ||
            this.enabled != enabled
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        this.raised = raised
        this.drawRim = drawRim
        this.rimColor = rimColor
        this.omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat
        this.cornerRadii = cornerRadii
        this.enabled = enabled
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return

        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val highlight = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
        val shadow = cs.scrim
        val look = currentValueOf(LocalLinkpointLook)
        val highContrast = currentValueOf(LocalHighContrastEnabled) || look.highContrast
        val palette = resolveRoundedTactileBevelPalette(
            isLight = lp.isLight,
            highlight = highlight,
            shadow = shadow,
            raised = raised,
            enabled = enabled,
            highContrast = highContrast,
        )

        val maxRadius = minOf(w, h) * 0.5f
        val topLeftR = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val topRightR = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomRightR = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomLeftR = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
        val rimWidth = if (highContrast) {
            look.controlBorderWidth.coerceAtLeast(2.dp)
        } else {
            1.dp
        }
        val rimPx = rimWidth.toPx().coerceAtLeast(1f)
        val bottomIsFlat = if (cornerRadii != null) {
            cornerRadii!!.bottomStart <= 0.dp && cornerRadii!!.bottomEnd <= 0.dp
        } else {
            bottomCornerRadius <= 0.dp
        }
        val skipBottomEdge = omitBottomEdgeWhenFlat && bottomIsFlat

        if (
            cachedSize != size ||
            cachedTopLeftRadiusPx != topLeftR ||
            cachedTopRightRadiusPx != topRightR ||
            cachedBottomRightRadiusPx != bottomRightR ||
            cachedBottomLeftRadiusPx != bottomLeftR ||
            cachedRimPx != rimPx ||
            cachedSkipBottom != skipBottomEdge
        ) {
            rebuildPaths(
                w = w,
                h = h,
                topLeftR = topLeftR,
                topRightR = topRightR,
                bottomRightR = bottomRightR,
                bottomLeftR = bottomLeftR,
                rimPx = rimPx,
                skipBottomEdge = skipBottomEdge,
            )
            cachedSize = size
            cachedTopLeftRadiusPx = topLeftR
            cachedTopRightRadiusPx = topRightR
            cachedBottomRightRadiusPx = bottomRightR
            cachedBottomLeftRadiusPx = bottomLeftR
            cachedRimPx = rimPx
            cachedSkipBottom = skipBottomEdge
        }

        clipPath(clipRoundRectPath) {
            // Subtle vertical tactile sheen (zero blur, zero AGSL)
            val midStop = if (raised) 0.5f else 0.45f
            val sheenStops = arrayOf(
                0.0f to palette.topSheen,
                midStop to Color.Transparent,
                1.0f to palette.bottomSheen,
            )
            drawRect(brush = Brush.verticalGradient(colorStops = sheenStops))

            // Curved inset top highlight arc (or shadow when recessed)
            drawPath(
                path = topArcPath,
                color = palette.topArc,
                style = Stroke(width = rimPx, cap = StrokeCap.Round),
            )

            // Curved inset bottom shadow arc (or highlight when recessed), omitted on flat-bottom sheets/docks
            if (!skipBottomEdge) {
                drawPath(
                    path = bottomArcPath,
                    color = palette.bottomArc,
                    style = Stroke(width = rimPx, cap = StrokeCap.Round),
                )
            }
        }

        if (drawRim) {
            val resolvedRimColor = resolveRoundedTactileBevelRimColor(
                rimColor = rimColor,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = enabled,
                highContrast = highContrast,
            )
            drawPath(
                path = rimPath,
                color = resolvedRimColor,
                style = Stroke(width = rimPx),
            )
        }
    }

    private fun rebuildPaths(
        w: Float,
        h: Float,
        topLeftR: Float,
        topRightR: Float,
        bottomRightR: Float,
        bottomLeftR: Float,
        rimPx: Float,
        skipBottomEdge: Boolean,
    ) {
        clipRoundRectPath.rewind()
        clipRoundRectPath.addRoundRect(
            RoundRect(
                left = 0f,
                top = 0f,
                right = w,
                bottom = h,
                topLeftCornerRadius = CornerRadius(topLeftR, topLeftR),
                topRightCornerRadius = CornerRadius(topRightR, topRightR),
                bottomRightCornerRadius = CornerRadius(bottomRightR, bottomRightR),
                bottomLeftCornerRadius = CornerRadius(bottomLeftR, bottomLeftR),
            ),
        )

        val inset = rimPx * 1.5f
        val left = inset
        val top = inset
        val right = w - inset
        val bottom = h - inset

        topArcPath.rewind()
        bottomArcPath.rewind()
        if (right > left && bottom > top) {
            val innerMaxR = minOf(right - left, bottom - top) * 0.5f
            val innerTopLeftR = (topLeftR - inset).coerceIn(0f, innerMaxR)
            val innerTopRightR = (topRightR - inset).coerceIn(0f, innerMaxR)
            val innerBottomRightR = (bottomRightR - inset).coerceIn(0f, innerMaxR)
            val innerBottomLeftR = (bottomLeftR - inset).coerceIn(0f, innerMaxR)

            topArcPath.moveTo(left, top + innerTopLeftR)
            if (innerTopLeftR > 0f) {
                topArcPath.arcTo(
                    rect = Rect(left, top, left + innerTopLeftR * 2f, top + innerTopLeftR * 2f),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            topArcPath.lineTo(right - innerTopRightR, top)
            if (innerTopRightR > 0f) {
                topArcPath.arcTo(
                    rect = Rect(right - innerTopRightR * 2f, top, right, top + innerTopRightR * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }

            if (!skipBottomEdge) {
                bottomArcPath.moveTo(right, bottom - innerBottomRightR)
                if (innerBottomRightR > 0f) {
                    bottomArcPath.arcTo(
                        rect = Rect(right - innerBottomRightR * 2f, bottom - innerBottomRightR * 2f, right, bottom),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
                bottomArcPath.lineTo(left + innerBottomLeftR, bottom)
                if (innerBottomLeftR > 0f) {
                    bottomArcPath.arcTo(
                        rect = Rect(left, bottom - innerBottomLeftR * 2f, left + innerBottomLeftR * 2f, bottom),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
            }
        }

        val halfRim = rimPx * 0.5f
        val rLeft = halfRim
        val rTop = halfRim
        val rRight = (w - halfRim).coerceAtLeast(rLeft)
        val rBottom = (h - halfRim).coerceAtLeast(rTop)
        val rimMaxR = minOf(rRight - rLeft, rBottom - rTop) * 0.5f
        val rimTopLeftR = (topLeftR - halfRim).coerceIn(0f, rimMaxR)
        val rimTopRightR = (topRightR - halfRim).coerceIn(0f, rimMaxR)
        val rimBottomRightR = (bottomRightR - halfRim).coerceIn(0f, rimMaxR)
        val rimBottomLeftR = (bottomLeftR - halfRim).coerceIn(0f, rimMaxR)

        rimPath.rewind()
        if (skipBottomEdge) {
            rimPath.moveTo(rLeft, rBottom)
            rimPath.lineTo(rLeft, rTop + rimTopLeftR)
            if (rimTopLeftR > 0f) {
                rimPath.arcTo(
                    rect = Rect(rLeft, rTop, rLeft + rimTopLeftR * 2f, rTop + rimTopLeftR * 2f),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            rimPath.lineTo(rRight - rimTopRightR, rTop)
            if (rimTopRightR > 0f) {
                rimPath.arcTo(
                    rect = Rect(rRight - rimTopRightR * 2f, rTop, rRight, rTop + rimTopRightR * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            rimPath.lineTo(rRight, rBottom)
        } else {
            rimPath.addRoundRect(
                RoundRect(
                    left = rLeft,
                    top = rTop,
                    right = rRight,
                    bottom = rBottom,
                    topLeftCornerRadius = CornerRadius(rimTopLeftR, rimTopLeftR),
                    topRightCornerRadius = CornerRadius(rimTopRightR, rimTopRightR),
                    bottomRightCornerRadius = CornerRadius(rimBottomRightR, rimBottomRightR),
                    bottomLeftCornerRadius = CornerRadius(rimBottomLeftR, rimBottomLeftR),
                ),
            )
        }
    }
}

/**
 * Reusable retro sunken input-well bevel modifier.
 * Draws a sharp-cornered sunken 3D bevel (dark top/left edges, bright bottom/right edges)
 * using the canonical bevel [thickness] (2dp double bevel by default for Retro OS, or
 * 1.25dp single bevel for Winamp Classic).
 */
fun Modifier.sunkenWellBevel(
    thickness: Dp = 2.dp,
    doubleBevel: Boolean = thickness >= 2.dp,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
): Modifier = bevel3DFrame(
    sunken = true,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = doubleBevel,
    strokeWidth = thickness.coerceAtMost(1.5.dp),
)

/**
 * Applies retro (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) sunken input-well
 * styling (sharp corners, `look.inputContainer` background, canonical sunken bevel, inner
 * padding, and optional [testTag]) when [ResolvedLook.retroControlBevel] is enabled; leaves
 * non-bevel themes untouched.
 */
fun Modifier.retroInputWell(
    look: ResolvedLook,
    testTag: String? = null,
): Modifier {
    val retroBevel = look.retroControlBevel
    if (!retroBevel.enabled) return this
    val styled = this
        .clip(RectangleShape)
        .background(look.inputContainer)
        .sunkenWellBevel(
            thickness = retroBevel.thickness,
            doubleBevel = retroBevel.doubleBevel,
        )
        .padding(
            horizontal = look.densityTokens.compactSpacing,
            vertical = look.densityTokens.microSpacing,
        )
    return if (testTag != null) styled.testTag(testTag) else styled
}

fun resolveCircularSunkenBevelStrokeWidth(
    thickness: Dp,
    highContrast: Boolean,
): Dp = resolveBevel3DStrokeWidth(
    baseStrokeWidth = thickness.coerceAtMost(1.5.dp),
    highContrast = highContrast,
)

/**
 * Reusable circular 3D sunken-bevel modifier for Retro OS circular wells (such as Win95 radio
 * indicators). Draws dark top-left arcs (135°..315°) and bright bottom-right arcs (-45°..135°)
 * matching the inset depth and palette of [bevel3DFrame].
 */
fun Modifier.circularSunkenBevel(
    thickness: Dp = 2.dp,
    sunken: Boolean = true,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
): Modifier = this then CircularSunkenBevelElement(
    sunken = sunken,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = thickness >= 2.dp,
    strokeWidth = thickness.coerceAtMost(1.5.dp),
)

private data class CircularSunkenBevelElement(
    val sunken: Boolean,
    val lightEdge: Color?,
    val darkEdge: Color?,
    val innerLight: Color?,
    val innerDark: Color?,
    val doubleBevel: Boolean,
    val strokeWidth: Dp,
) : ModifierNodeElement<CircularSunkenBevelNode>() {

    override fun create(): CircularSunkenBevelNode = CircularSunkenBevelNode(
        sunken = sunken,
        lightEdge = lightEdge,
        darkEdge = darkEdge,
        innerLight = innerLight,
        innerDark = innerDark,
        doubleBevel = doubleBevel,
        strokeWidth = strokeWidth,
    )

    override fun update(node: CircularSunkenBevelNode) {
        node.update(
            sunken = sunken,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
            doubleBevel = doubleBevel,
            strokeWidth = strokeWidth,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "circularSunkenBevel"
        properties["sunken"] = sunken
        properties["lightEdge"] = lightEdge
        properties["darkEdge"] = darkEdge
        properties["innerLight"] = innerLight
        properties["innerDark"] = innerDark
        properties["doubleBevel"] = doubleBevel
        properties["strokeWidth"] = strokeWidth
    }
}

private class CircularSunkenBevelNode(
    private var sunken: Boolean,
    private var lightEdge: Color?,
    private var darkEdge: Color?,
    private var innerLight: Color?,
    private var innerDark: Color?,
    private var doubleBevel: Boolean,
    private var strokeWidth: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    fun update(
        sunken: Boolean,
        lightEdge: Color?,
        darkEdge: Color?,
        innerLight: Color?,
        innerDark: Color?,
        doubleBevel: Boolean,
        strokeWidth: Dp,
    ) {
        val changed = this.sunken != sunken ||
            this.lightEdge != lightEdge ||
            this.darkEdge != darkEdge ||
            this.innerLight != innerLight ||
            this.innerDark != innerDark ||
            this.doubleBevel != doubleBevel ||
            this.strokeWidth != strokeWidth
        this.sunken = sunken
        this.lightEdge = lightEdge
        this.darkEdge = darkEdge
        this.innerLight = innerLight
        this.innerDark = innerDark
        this.doubleBevel = doubleBevel
        this.strokeWidth = strokeWidth
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val look = currentValueOf(LocalLinkpointLook)
        val highContrast = currentValueOf(LocalHighContrastEnabled) || look.highContrast
        if (highContrast && !look.retroControlBevel.enabled) {
            return
        }
        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val resolved = resolveBevel3DColors(
            isLight = lp.isLight,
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
        val diameter = minOf(size.width, size.height)
        val rawStroke = resolveBevel3DStrokeWidth(strokeWidth, highContrast).toPx()
        if (diameter <= 0f || rawStroke <= 0f) return
        val stroke = rawStroke.coerceAtMost(diameter / 2f)
        val topLeftOuter = if (sunken) resolved.outerDark else resolved.outerLight
        val bottomRightOuter = if (sunken) resolved.outerLight else resolved.outerDark
        val topLeftInner = if (sunken) resolved.innerDark else resolved.innerLight
        val bottomRightInner = if (sunken) resolved.innerLight else resolved.innerDark

        val outerInset = stroke / 2f
        val outerSize = Size(
            width = (size.width - stroke).coerceAtLeast(0f),
            height = (size.height - stroke).coerceAtLeast(0f),
        )
        val outerTopLeft = Offset(outerInset, outerInset)
        val arcStroke = Stroke(width = stroke)

        drawArc(
            color = topLeftOuter,
            startAngle = 135f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            style = arcStroke,
        )
        drawArc(
            color = bottomRightOuter,
            startAngle = -45f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            style = arcStroke,
        )

        if (doubleBevel && diameter > stroke * 6f) {
            val o = stroke * 1.15f
            val innerInset = o + stroke / 2f
            val innerSize = Size(
                width = (size.width - innerInset * 2f).coerceAtLeast(0f),
                height = (size.height - innerInset * 2f).coerceAtLeast(0f),
            )
            val innerTopLeft = Offset(innerInset, innerInset)
            drawArc(
                color = topLeftInner,
                startAngle = 135f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = arcStroke,
            )
            drawArc(
                color = bottomRightInner,
                startAngle = -45f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = arcStroke,
            )
        }
    }
}

/**
 * Authentic 45-degree chamfered corner [Shape] used by Stargate Command panels and chips.
 */
@Immutable
data class ChamferedCornerShape(val cut: Dp = 8.dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = minOf(size.width, size.height) * 0.25f
        val cutPx = density.run { cut.toPx() }.coerceAtLeast(0f).coerceAtMost(c)
        val path = Path().apply {
            moveTo(cutPx, 0f)
            lineTo(size.width - cutPx, 0f)
            lineTo(size.width, cutPx)
            lineTo(size.width, size.height - cutPx)
            lineTo(size.width - cutPx, size.height)
            lineTo(cutPx, size.height)
            lineTo(0f, size.height - cutPx)
            lineTo(0f, cutPx)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Draws Vault-Tec Pip-Boy corner L-bracket framing ticks around a panel or dialog.
 */
fun Modifier.pipBoyCornerBrackets(
    color: Color,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
): Modifier = drawWithContent {
    drawContent()
    val len = armLength.toPx().coerceAtMost(minOf(size.width, size.height) * 0.35f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val w = size.width
    val h = size.height
    // Top-left
    drawLine(color, Offset(half, half), Offset(len, half), sw)
    drawLine(color, Offset(half, half), Offset(half, len), sw)
    // Top-right
    drawLine(color, Offset(w - len, half), Offset(w - half, half), sw)
    drawLine(color, Offset(w - half, half), Offset(w - half, len), sw)
    // Bottom-left
    drawLine(color, Offset(half, h - half), Offset(len, h - half), sw)
    drawLine(color, Offset(half, h - len), Offset(half, h - half), sw)
    // Bottom-right
    drawLine(color, Offset(w - len, h - half), Offset(w - half, h - half), sw)
    drawLine(color, Offset(w - half, h - len), Offset(w - half, h - half), sw)
}

data class ResolvedCyberpunkCornerCuts(
    val topLeftPx: Float,
    val topRightPx: Float,
    val bottomLeftPx: Float,
    val bottomRightPx: Float,
)

internal fun resolveCyberpunkCornerCutPx(
    cutDp: Dp,
    maxCutPx: Float,
    density: Density,
): Float {
    if (cutDp <= 0.dp || maxCutPx <= 0f) return 0f
    return with(density) { cutDp.toPx() }.coerceIn(0f, maxCutPx)
}

fun resolveCyberpunkCornerCuts(
    cutSize: Dp,
    cornerRadii: SurfaceCornerRadii?,
    layoutDirection: LayoutDirection,
    widthPx: Float,
    heightPx: Float,
    density: Density,
): ResolvedCyberpunkCornerCuts {
    if (widthPx <= 0f || heightPx <= 0f) {
        return ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f)
    }
    val maxCut = minOf(widthPx, heightPx) * 0.20f
    val effectiveRadii = cornerRadii ?: SurfaceCornerRadii.cyberpunkChamfer(cutSize)
    return ResolvedCyberpunkCornerCuts(
        topLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.topLeft(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        topRightPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.topRight(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        bottomLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.bottomLeft(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
        bottomRightPx = resolveCyberpunkCornerCutPx(
            cutDp = effectiveRadii.bottomRight(layoutDirection),
            maxCutPx = maxCut,
            density = density,
        ),
    )
}

/**
 * Draws Cyberpunk chamfered corner neon accent ticks around a panel, sheet, or dialog.
 * Top-left and top-right ticks use [topColor] (defaulting to [color]) so windows with a distinct
 * titlebar surface can maintain independent contrast across top and bottom zones.
 * When [cornerRadii] is omitted, defaults to the canonical two-corner Cyberpunk chamfer
 * (`topEnd` and `bottomStart` cut at [cutSize], `topStart` and `bottomEnd` flat `0.dp`).
 * Each corner resolves its cut size with [LayoutDirection] awareness and skips flat (`<= 0.dp`)
 * corners.
 */
fun Modifier.cyberpunkCornerTicks(
    color: Color,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    topColor: Color = color,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawWithContent
    val minDim = minOf(w, h)
    val cuts = resolveCyberpunkCornerCuts(
        cutSize = cutSize,
        cornerRadii = cornerRadii,
        layoutDirection = layoutDirection,
        widthPx = w,
        heightPx = h,
        density = this,
    )
    val topLeftCut = cuts.topLeftPx
    val topRightCut = cuts.topRightPx
    val bottomLeftCut = cuts.bottomLeftPx
    val bottomRightCut = cuts.bottomRightPx
    if (topLeftCut <= 0f && topRightCut <= 0f && bottomLeftCut <= 0f && bottomRightCut <= 0f) {
        return@drawWithContent
    }
    val len = armLength.toPx().coerceAtMost(minDim * 0.25f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    // Top-left chamfer + ticks
    if (topLeftCut > 0f) {
        drawLine(topColor, Offset(half, topLeftCut), Offset(topLeftCut, half), sw)
        drawLine(topColor, Offset(topLeftCut, half), Offset(topLeftCut + len, half), sw)
        drawLine(topColor, Offset(half, topLeftCut), Offset(half, topLeftCut + len), sw)
    }
    // Top-right chamfer + ticks
    if (topRightCut > 0f) {
        drawLine(topColor, Offset(w - topRightCut, half), Offset(w - half, topRightCut), sw)
        drawLine(topColor, Offset(w - topRightCut - len, half), Offset(w - topRightCut, half), sw)
        drawLine(topColor, Offset(w - half, topRightCut), Offset(w - half, topRightCut + len), sw)
    }
    // Bottom-left chamfer + ticks
    if (bottomLeftCut > 0f) {
        drawLine(color, Offset(half, h - bottomLeftCut), Offset(bottomLeftCut, h - half), sw)
        drawLine(color, Offset(bottomLeftCut, h - half), Offset(bottomLeftCut + len, h - half), sw)
        drawLine(color, Offset(half, h - bottomLeftCut - len), Offset(half, h - bottomLeftCut), sw)
    }
    // Bottom-right chamfer + ticks
    if (bottomRightCut > 0f) {
        drawLine(color, Offset(w - bottomRightCut, h - half), Offset(w - half, h - bottomRightCut), sw)
        drawLine(color, Offset(w - bottomRightCut - len, h - half), Offset(w - bottomRightCut, h - half), sw)
        drawLine(color, Offset(w - half, h - bottomRightCut - len), Offset(w - half, h - bottomRightCut), sw)
    }
}

fun Modifier.themedLiquidGlass(
    cornerRadius: Dp = 22.dp,
    alpha: Float = 0.80f,
    refractionStrength: Float = 1.0f,
    bottomCornerRadius: Dp = cornerRadius,
    borderColor: Color? = null,
    tintOverride: Color? = null,
    rimWidth: Dp = 1.dp,
    drawRim: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    isLightOverride: Boolean? = null,
): Modifier = this then ThemedLiquidGlassElement(
    cornerRadius = cornerRadius,
    alpha = alpha,
    refractionStrength = refractionStrength,
    bottomCornerRadius = bottomCornerRadius,
    borderColor = borderColor,
    tintOverride = tintOverride,
    rimWidth = rimWidth,
    drawRim = drawRim,
    cornerRadii = cornerRadii,
    isLightOverride = isLightOverride,
)

data class ThemedLiquidGlassElement(
    val cornerRadius: Dp,
    val alpha: Float,
    val refractionStrength: Float,
    val bottomCornerRadius: Dp,
    val borderColor: Color?,
    val tintOverride: Color?,
    val rimWidth: Dp,
    val drawRim: Boolean,
    val cornerRadii: SurfaceCornerRadii?,
    val isLightOverride: Boolean?,
) : ModifierNodeElement<ThemedLiquidGlassNode>() {

    override fun create(): ThemedLiquidGlassNode = ThemedLiquidGlassNode(
        cornerRadius = cornerRadius,
        alpha = alpha,
        refractionStrength = refractionStrength,
        bottomCornerRadius = bottomCornerRadius,
        borderColor = borderColor,
        tintOverride = tintOverride,
        rimWidth = rimWidth,
        drawRim = drawRim,
        cornerRadii = cornerRadii,
        isLightOverride = isLightOverride,
    )

    override fun update(node: ThemedLiquidGlassNode) {
        node.update(
            cornerRadius = cornerRadius,
            alpha = alpha,
            refractionStrength = refractionStrength,
            bottomCornerRadius = bottomCornerRadius,
            borderColor = borderColor,
            tintOverride = tintOverride,
            rimWidth = rimWidth,
            drawRim = drawRim,
            cornerRadii = cornerRadii,
            isLightOverride = isLightOverride,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "themedLiquidGlass"
        properties["cornerRadius"] = cornerRadius
        properties["alpha"] = alpha
        properties["refractionStrength"] = refractionStrength
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["borderColor"] = borderColor
        properties["tintOverride"] = tintOverride
        properties["rimWidth"] = rimWidth
        properties["drawRim"] = drawRim
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        if (isLightOverride != null) {
            properties["isLightOverride"] = isLightOverride
        }
    }
}

class ThemedLiquidGlassNode(
    private var cornerRadius: Dp,
    private var alpha: Float,
    private var refractionStrength: Float,
    private var bottomCornerRadius: Dp,
    private var borderColor: Color?,
    private var tintOverride: Color?,
    private var rimWidth: Dp,
    private var drawRim: Boolean,
    private var cornerRadii: SurfaceCornerRadii?,
    private var isLightOverride: Boolean?,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedAgslShader: RuntimeShader? = null
    private var shaderInitialized: Boolean = false
    private val drawCache = LiquidGlassDrawCache()

    fun update(
        cornerRadius: Dp,
        alpha: Float,
        refractionStrength: Float,
        bottomCornerRadius: Dp,
        borderColor: Color?,
        tintOverride: Color?,
        rimWidth: Dp,
        drawRim: Boolean,
        cornerRadii: SurfaceCornerRadii?,
        isLightOverride: Boolean?,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.alpha != alpha ||
            this.refractionStrength != refractionStrength ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.borderColor != borderColor ||
            this.tintOverride != tintOverride ||
            this.rimWidth != rimWidth ||
            this.drawRim != drawRim ||
            this.cornerRadii != cornerRadii ||
            this.isLightOverride != isLightOverride
        this.cornerRadius = cornerRadius
        this.alpha = alpha
        this.refractionStrength = refractionStrength
        this.bottomCornerRadius = bottomCornerRadius
        this.borderColor = borderColor
        this.tintOverride = tintOverride
        this.rimWidth = rimWidth
        this.drawRim = drawRim
        this.cornerRadii = cornerRadii
        this.isLightOverride = isLightOverride
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val glassEnabled = currentValueOf(LocalGlassEffectsEnabled)
        val resolvedBaseColor = tintOverride ?: cs.surfaceContainerHigh
        val opaqueSurfaceColor = resolvedBaseColor.copy(alpha = 1f)
        val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
        val topLeftRadiusPx = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topRightRadiusPx = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomRightRadiusPx = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomLeftRadiusPx = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topCorner = CornerRadius(topLeftRadiusPx, topLeftRadiusPx)
        val asymmetricPath = drawCache.asymmetricPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )

        val look = currentValueOf(LocalLinkpointLook)
        val highContrast = currentValueOf(LocalHighContrastEnabled) || look.highContrast
        if (!glassEnabled || highContrast) {
            val fallbackWidth = resolveLiquidGlassFallbackRimWidth(
                rimWidth = rimWidth,
                controlBorderWidth = look.controlBorderWidth,
                highContrast = highContrast,
            )
            val fallbackRimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = fallbackWidth.toPx()) else null
            val fallbackAsymmetricRimPath = if (fallbackRimStroke != null && asymmetricPath != null) {
                drawCache.asymmetricRimPath(
                    size = size,
                    topLeftRadiusPx = topLeftRadiusPx,
                    topRightRadiusPx = topRightRadiusPx,
                    bottomRightRadiusPx = bottomRightRadiusPx,
                    bottomLeftRadiusPx = bottomLeftRadiusPx,
                    insetPx = fallbackRimStroke.width / 2f,
                )
            } else {
                null
            }
            val opaqueBorderColor = drawCache.resolvedBorderColor(
                explicitBorderColor = borderColor,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = opaqueSurfaceColor,
                minChromeContrast = maxOf(look.chromeFloor, ColorContrast.chromeFloor(highContrast)),
            )
            drawOpaqueGlassFallback(
                fillColor = opaqueSurfaceColor,
                topCorner = topCorner,
                asymmetricPath = asymmetricPath,
                asymmetricRimPath = fallbackAsymmetricRimPath,
                borderColor = opaqueBorderColor,
                rimStroke = fallbackRimStroke,
            )
            drawContent()
            return
        }

        val rimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = rimWidth.toPx()) else null
        val asymmetricRimPath = if (rimStroke != null && asymmetricPath != null) {
            drawCache.asymmetricRimPath(
                size = size,
                topLeftRadiusPx = topLeftRadiusPx,
                topRightRadiusPx = topRightRadiusPx,
                bottomRightRadiusPx = bottomRightRadiusPx,
                bottomLeftRadiusPx = bottomLeftRadiusPx,
                insetPx = rimStroke.width / 2f,
            )
        } else {
            null
        }
        val lp = currentValueOf(LocalLinkpoint)
        val polarity = resolveLiquidGlassPolarity(
            resolvedBaseColor = resolvedBaseColor,
            isLightOverride = isLightOverride,
            themeIsLight = lp.isLight,
            themeSpecularHighlight = lp.specularHighlight,
            onSurface = cs.onSurface,
        )
        val highlight = polarity.highlight
        val isLight = polarity.isLight
        val tint = drawCache.resolvedLiquidGlassTint(
            baseTint = resolvedBaseColor,
            paletteOverlayEnabled = look.paletteOverlayEnabled,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
            alpha = alpha,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            minTextContrast = look.textFloor,
        )
        val resolvedBorderColor = drawCache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = borderColor,
            outlineVariant = cs.outlineVariant,
            opaqueSurfaceColor = opaqueSurfaceColor,
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            minChromeContrast = look.chromeFloor,
        )

        val (agslShader, shaderBrush) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!shaderInitialized) {
                cachedAgslShader = runCatching { RuntimeShader(LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL) }.getOrNull()
                shaderInitialized = true
            }
            val shader = cachedAgslShader
            val brush = shader?.let { activeShader ->
                drawCache.shaderBrush(shaderKey = activeShader) { ShaderBrush(activeShader) }
            }
            shader to brush
        } else {
            null to null
        }

        val fallbackFillBrush = drawCache.fallbackFillBrush(tint)
        val specularCapBrush = drawCache.specularCapBrush(highlight, isLight)

        drawLiquidGlassSurface(
            agslShader = agslShader,
            shaderBrush = shaderBrush,
            rimStroke = rimStroke,
            tint = tint,
            accent = cs.primary,
            highlight = highlight,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
            topCorner = topCorner,
            asymmetricPath = asymmetricPath,
            asymmetricRimPath = asymmetricRimPath,
            isLight = isLight,
            refractionStrength = refractionStrength,
            borderColor = resolvedBorderColor,
            fallbackFillBrush = fallbackFillBrush,
            specularCapBrush = specularCapBrush,
        )
        drawContent()
    }
}

/**
 * Effective container polarity (`isLight`) and specular `highlight` resolved for a Liquid Glass
 * surface inside [ThemedLiquidGlassNode], `hudSurfaceColors`, and `frostedPanelCompositeEnvelope`.
 */
data class ResolvedLiquidGlassPolarity(
    val isLight: Boolean,
    val highlight: Color,
)

/**
 * Pure, JVM-testable resolver for effective container polarity (`isLight`) and specular
 * `highlight` inside [ThemedLiquidGlassNode.draw].
 *
 * Precedence for [ResolvedLiquidGlassPolarity.isLight]:
 * 1. Explicit [isLightOverride] when non-null.
 * 2. Luminance polarity derived via [ColorContrast.isLightSurface] from [resolvedBaseColor]
 *    whenever [resolvedBaseColor] is neither [Color.Unspecified] nor [Color.Transparent].
 * 3. Global theme polarity [themeIsLight] otherwise.
 *
 * Highlight selection preserves [themeSpecularHighlight] whenever effective `isLight` matches
 * [themeIsLight] (and [themeSpecularHighlight] is non-null and specified), and derives
 * [ColorContrast.defaultLiquidGlassHighlight] for `(onSurface, isLight)` when container polarity
 * inverts from [themeIsLight].
 */
fun resolveLiquidGlassPolarity(
    resolvedBaseColor: Color,
    isLightOverride: Boolean?,
    themeIsLight: Boolean,
    themeSpecularHighlight: Color?,
    onSurface: Color,
): ResolvedLiquidGlassPolarity {
    val effectiveIsLight = when {
        isLightOverride != null -> isLightOverride

        resolvedBaseColor != Color.Unspecified && resolvedBaseColor != Color.Transparent ->
            ColorContrast.isLightSurface(resolvedBaseColor.copy(alpha = 1f))

        else -> themeIsLight
    }
    val effectiveHighlight = if (
        effectiveIsLight == themeIsLight &&
        themeSpecularHighlight != null &&
        themeSpecularHighlight != Color.Unspecified
    ) {
        themeSpecularHighlight
    } else {
        ColorContrast.defaultLiquidGlassHighlight(onSurface, effectiveIsLight)
    }
    return ResolvedLiquidGlassPolarity(
        isLight = effectiveIsLight,
        highlight = effectiveHighlight,
    )
}

/**
 * Resolves the rim border width for opaque/High-Contrast Liquid Glass fallback rendering,
 * enforcing at least `max(controlBorderWidth, 2.dp)` when [highContrast] is active.
 */
fun resolveLiquidGlassFallbackRimWidth(
    rimWidth: Dp,
    controlBorderWidth: Dp,
    highContrast: Boolean,
): Dp = if (highContrast) {
    rimWidth.coerceAtLeast(controlBorderWidth.coerceAtLeast(2.dp))
} else {
    rimWidth
}

data class ThemedOutlinedButtonBorderPolicy(
    val useFrostedRimBorder: Boolean,
    val buttonBorder: BorderStroke?,
    val frostedRimBorderColor: Color,
    val frostedRimBorderWidth: Dp,
)

fun resolveThemedOutlinedButtonBorderPolicy(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    glassEnabled: Boolean,
    callerBorder: BorderStroke? = null,
): ThemedOutlinedButtonBorderPolicy {
    val effectiveCallerBorder = if (isRetroBevel && callerBorder?.brush is SolidColor) {
        null
    } else {
        callerBorder
    }
    val resolvedBorder = effectiveCallerBorder ?: resolveThemedOutlinedButtonBorder(
        enabled = enabled,
        isRetroBevel = isRetroBevel,
        look = look,
        stateTokens = stateTokens,
    )
    val defaultRimColor = if (enabled) {
        look.outlinedButtonBorder
    } else {
        stateTokens.buttonOutlinedDisabledBorderColor
    }
    val isFrostedShader = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        enabled
    val solidBorderColor = (resolvedBorder?.brush as? SolidColor)?.value
    val routeToFrostedRim = isFrostedShader && (resolvedBorder == null || solidBorderColor != null)
    return ThemedOutlinedButtonBorderPolicy(
        useFrostedRimBorder = routeToFrostedRim,
        buttonBorder = if (routeToFrostedRim) null else resolvedBorder,
        frostedRimBorderColor = solidBorderColor ?: defaultRimColor,
        frostedRimBorderWidth = resolvedBorder?.width ?: look.controlBorderWidth,
    )
}

data class FrostedSurfaceTreatmentSpec(
    val tint: Color,
    val highlight: Color,
    val isLight: Boolean,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
    val outline: Color = rimBorderColor,
    val outlineVariant: Color = rimBorderColor,
    val linkpointColors: LinkpointColors? = null,
)

/**
 * Calibrates the semantic foreground tokens on [linkpointColors] (`ok`, `warn`, `info`,
 * `mutedOnSurface`, and `mutedTabOnBackground`) against every stop in [compositeEnvelope] so
 * direct `LocalLinkpoint.current` consumers inside frosted hosts satisfy [minTextContrast].
 */
fun calibrateFrostedLinkpointColors(
    linkpointColors: LinkpointColors,
    compositeEnvelope: List<Color>,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): LinkpointColors {
    if (compositeEnvelope.isEmpty()) return linkpointColors
    val calibratedOk = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.ok,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedWarn = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.warn,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedInfo = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.info,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedOnSurface,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    val calibratedMutedTabOnBackground = ColorContrast.ensureMinContrastAgainstAll(
        fg = linkpointColors.mutedTabOnBackground,
        backgrounds = compositeEnvelope,
        minRatio = minTextContrast,
    )
    return if (
        calibratedOk != linkpointColors.ok ||
        calibratedWarn != linkpointColors.warn ||
        calibratedInfo != linkpointColors.info ||
        calibratedMutedOnSurface != linkpointColors.mutedOnSurface ||
        calibratedMutedTabOnBackground != linkpointColors.mutedTabOnBackground
    ) {
        linkpointColors.copy(
            ok = calibratedOk,
            warn = calibratedWarn,
            info = calibratedInfo,
            mutedOnSurface = calibratedMutedOnSurface,
            mutedTabOnBackground = calibratedMutedTabOnBackground,
        )
    } else {
        linkpointColors
    }
}

/**
 * Pure, JVM-testable resolver for frosted [Modifier.themedSurfaceTreatment] containers.
 * Derives polarity from [resolvedContainer] via [ColorContrast.isLightSurface], applies palette
 * overlays before [ColorContrast.resolveLiquidGlassTint], and calibrates rim, primary content,
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, `error`, `outline`,
 * `outlineVariant`, and optional [linkpointColors] against the full frosted composite envelope.
 */
fun resolveFrostedSurfaceTreatment(
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    rawContentColor: Color = colorScheme.onSurface,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    alpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
    linkpointColors: LinkpointColors? = null,
    highContrast: Boolean = false,
): FrostedSurfaceTreatmentSpec {
    val effectiveTextContrast = maxOf(minTextContrast, ColorContrast.textFloor(highContrast))
    val effectiveChromeContrast = maxOf(minChromeContrast, ColorContrast.chromeFloor(highContrast))
    val opaqueContainer = resolvedContainer.copy(alpha = 1f)
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(opaqueContainer)
    }
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
    val overlaidContainer = applyLiquidGlassOverlayTint(
        tint = opaqueContainer,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidContainer,
        alpha = alpha,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
        minTextContrast = effectiveTextContrast,
    )
    val envelope = listOf(opaqueContainer) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
    )
    return FrostedSurfaceTreatmentSpec(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        compositeEnvelope = envelope,
        rimBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = frostedRimBorderColor,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawContentColor,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        onSurface = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        onSurfaceVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        primary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        secondary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        tertiary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        error = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = effectiveTextContrast,
        ),
        outline = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outline,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        outlineVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = envelope,
            minRatio = effectiveChromeContrast,
        ),
        linkpointColors = linkpointColors?.let { lp ->
            calibrateFrostedLinkpointColors(
                linkpointColors = lp,
                compositeEnvelope = envelope,
                minTextContrast = effectiveTextContrast,
            )
        },
    )
}

@Immutable
data class GlossedSurfaceTreatmentSpec(
    val highlight: Color,
    val compositeEnvelope: List<Color>,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
)

/**
 * Pure, JVM-testable resolver for Frutiger Aero glossed ([SurfaceTreatment.GLOSS]) containers.
 * Builds the full specular gloss composite envelope via [ColorContrast.aeroGlossCompositeEnvelope]
 * (covering both AGSL sRGB `mix()` and Compose Oklab compositing, plus `#000000`/`#FFFFFF`
 * backdrop compositing when [containerAlpha] is below `1f`) and calibrates primary content,
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, and `error` colors to at
 * least [minTextContrast], keeping `error` distinct from `primary` via
 * [ColorContrast.ensureStatusDistinctFromAnchor].
 */
fun resolveGlossedSurfaceTreatment(
    resolvedContainer: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
    rawContentColor: Color = colorScheme.onSurface,
    containerAlpha: Float = resolvedContainer.alpha,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): GlossedSurfaceTreatmentSpec {
    val isFallbackContainer = resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent
    val effectiveContainer = if (isFallbackContainer) {
        colorScheme.surfaceContainerHigh
    } else {
        resolvedContainer
    }
    val effectiveAlpha = if (isFallbackContainer) {
        containerAlpha.takeIf { it > 0f } ?: 1f
    } else {
        containerAlpha
    }
    val envelope = ColorContrast.aeroGlossCompositeEnvelope(
        base = effectiveContainer,
        highlight = specularHighlight,
        alpha = effectiveAlpha,
    )
    val calibratedPrimary = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    val calibratedErrorRaw = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    val calibratedError = ColorContrast.ensureStatusDistinctFromAnchor(
        status = calibratedErrorRaw,
        anchor = calibratedPrimary,
        backgrounds = envelope,
        minRatio = minTextContrast,
    )
    return GlossedSurfaceTreatmentSpec(
        highlight = specularHighlight,
        compositeEnvelope = envelope,
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawContentColor,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurface = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurfaceVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        primary = calibratedPrimary,
        secondary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        tertiary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        error = calibratedError,
    )
}

fun Modifier.themedSurfaceTreatment(
    surfaceTreatment: SurfaceTreatment,
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    cornerRadius: Dp,
    bevelThickness: Dp,
    glassEnabled: Boolean,
    useShaderBackdrop: Boolean,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    frostedRimBorderWidth: Dp = 1.dp,
    glossRimBorderColor: Color? = null,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    isSharpBevel: Boolean = false,
    bottomCornerRadius: Dp = cornerRadius,
    drawRim: Boolean = false,
    cornerRadii: SurfaceCornerRadii? = null,
    doubleBevel: Boolean = bevelThickness >= 2.dp,
    bevelRaised: Boolean = true,
    enabled: Boolean = true,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): Modifier {
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(resolvedContainer)
    }
    val highlightColor = if (isLightBackdrop) colorScheme.surfaceContainerLowest else colorScheme.onSurface
    return when {
        resolvedContainer == Color.Transparent -> this

        surfaceTreatment == SurfaceTreatment.BEVEL && isSharpBevel ->
            bevel3DFrame(
                raised = bevelRaised,
                thickness = bevelThickness,
                doubleBevel = doubleBevel,
                isLightSurface = isLightBackdrop,
            )

        surfaceTreatment == SurfaceTreatment.BEVEL ->
            roundedTactileBevel(
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
                raised = bevelRaised,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
                enabled = enabled,
            )

        surfaceTreatment == SurfaceTreatment.GLOSS && useShaderBackdrop && glassEnabled -> {
            val glossColors = resolveFrutigerAeroGlossColors(colorScheme)
            frutigerAeroGloss(
                base = resolvedContainer,
                accent = glossColors.accent,
                highlight = glossColors.highlight,
                cornerRadius = cornerRadius,
                glassEnabled = true,
                bottomCornerRadius = bottomCornerRadius,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
                minRimRatio = minChromeContrast,
                rimColorOverride = glossRimBorderColor,
            )
        }

        surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val glossHighlight = resolveFrutigerAeroGlossColors(colorScheme).highlight
            val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(resolvedContainer))
            val upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
            val edgeAlpha = (upperPeak * 1.8f).coerceAtMost(0.42f)
            drawWithCache {
                val sheenHeight = size.height * 0.48f
                val sheenBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to glossHighlight.copy(alpha = upperPeak),
                        0.85f to glossHighlight.copy(alpha = upperFloor),
                        1.0f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = sheenHeight,
                )
                val edgePx = 1.dp.toPx()
                val edgeColor = glossHighlight.copy(alpha = edgeAlpha)
                onDrawBehind {
                    drawRect(
                        brush = sheenBrush,
                        topLeft = Offset.Zero,
                        size = Size(size.width, sheenHeight),
                    )
                    drawRect(
                        color = edgeColor,
                        topLeft = Offset.Zero,
                        size = Size(size.width, edgePx),
                    )
                }
            }
        }

        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> macAquaPorcelainSurface(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            cornerRadii = cornerRadii,
            containerColor = resolvedContainer,
        )

        surfaceTreatment == SurfaceTreatment.FROSTED && useShaderBackdrop && glassEnabled -> {
            val frostedSpec = resolveFrostedSurfaceTreatment(
                resolvedContainer = resolvedContainer,
                isLight = isLight,
                colorScheme = colorScheme,
                frostedRimBorderColor = frostedRimBorderColor,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
                minTextContrast = minTextContrast,
                minChromeContrast = minChromeContrast,
            )
            liquidGlassSurface(
                tint = frostedSpec.tint,
                accent = colorScheme.primary,
                highlight = frostedSpec.highlight,
                cornerRadius = cornerRadius,
                isLight = frostedSpec.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                glassEnabled = true,
                borderColor = frostedSpec.rimBorderColor,
                bottomCornerRadius = bottomCornerRadius,
                rimWidth = frostedRimBorderWidth,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled -> drawBehind {
            val edgePx = 1.dp.toPx()
            drawRect(
                color = highlightColor.copy(alpha = 0.16f),
                topLeft = Offset.Zero,
                size = Size(size.width, edgePx),
            )
        }

        else -> this
    }
}

data class WinampEqTelemetry(
    val active: Boolean,
    val levels: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WinampEqTelemetry) return false
        return active == other.active && levels.contentEquals(other.levels)
    }

    override fun hashCode(): Int = 31 * active.hashCode() + levels.contentHashCode()
}

data class WinampEqVerticalGeometry(
    val segmentHeightPx: Float,
    val gapYPx: Float,
    val peakCapHeightPx: Float,
) {
    fun totalHeightPx(segments: Int = WinampEqMath.SEGMENTS): Float {
        val safeSegments = segments.coerceAtLeast(1)
        return safeSegments * segmentHeightPx + (safeSegments - 1) * gapYPx
    }
}

object WinampEqMath {
    const val MIN_BANDS: Int = 3
    const val MAX_BANDS: Int = 16
    const val SEGMENTS: Int = 6
    const val STATIC_PHASE: Float = 0.5f
    const val PEAK_DECAY_PER_FRAME: Float = 0.018f
    private const val MIN_SEGMENT_HEIGHT_PX: Float = 1.5f
    const val PREPARING_STREAM_GAIN: Float = 0.45f
    const val PLAYING_STREAM_GAIN: Float = 1.0f
    private const val NEUTRAL_FPS_FACTOR: Float = 0.75f
    private const val MIN_FPS_FACTOR: Float = 0.55f
    private const val FPS_REFERENCE: Float = 60f

    private val baseWeights = floatArrayOf(0.85f, 0.95f, 0.72f, 0.90f, 0.68f, 0.82f, 0.58f, 0.76f)

    fun clampBandCount(bars: Int): Int = bars.coerceIn(MIN_BANDS, MAX_BANDS)

    fun resolveVerticalGeometry(
        canvasHeightPx: Float,
        preferredGapYPx: Float,
        segments: Int = SEGMENTS,
        minSegmentHeightPx: Float = MIN_SEGMENT_HEIGHT_PX,
    ): WinampEqVerticalGeometry {
        if (!canvasHeightPx.isFinite() || canvasHeightPx <= 0f) {
            return WinampEqVerticalGeometry(segmentHeightPx = 0f, gapYPx = 0f, peakCapHeightPx = 0f)
        }
        val safeSegments = segments.coerceAtLeast(1)
        val gapCount = safeSegments - 1
        val safePreferredGap = if (preferredGapYPx.isFinite()) preferredGapYPx.coerceAtLeast(0f) else 0f
        val safeMinSeg = if (minSegmentHeightPx.isFinite()) minSegmentHeightPx.coerceAtLeast(0f) else 0f
        val gapY = if (gapCount == 0) {
            0f
        } else {
            val maxGapForMinSeg = ((canvasHeightPx - safeSegments * safeMinSeg) / gapCount).coerceAtLeast(0f)
            minOf(safePreferredGap, maxGapForMinSeg)
        }
        val segH = ((canvasHeightPx - gapCount * gapY) / safeSegments).coerceAtLeast(0f)
        val peakCapH = (segH * 0.55f).coerceAtLeast(minOf(safeMinSeg, segH)).coerceAtMost(canvasHeightPx)
        return WinampEqVerticalGeometry(
            segmentHeightPx = segH,
            gapYPx = gapY,
            peakCapHeightPx = peakCapH,
        )
    }

    fun fromLiveTelemetry(
        musicGain: Float,
        mediaGain: Float,
        connectionState: ConnectionState,
        fps: Int?,
        bars: Int,
    ): WinampEqTelemetry {
        val bandCount = clampBandCount(bars)
        if (connectionState != ConnectionState.CONNECTED) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val clampedMusicGain = if (musicGain.isFinite()) musicGain.coerceIn(0f, 1f) else 0f
        val clampedMediaGain = if (mediaGain.isFinite()) mediaGain.coerceIn(0f, 1f) else 0f
        if (clampedMusicGain <= 0f && clampedMediaGain <= 0f) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val fpsFactor = when {
            fps == null || fps <= 0 -> NEUTRAL_FPS_FACTOR
            else -> MIN_FPS_FACTOR + (1f - MIN_FPS_FACTOR) * (fps.coerceIn(0, FPS_REFERENCE.toInt()) / FPS_REFERENCE)
        }
        val levels = FloatArray(bandCount) { bandIndex ->
            val position = if (bandCount <= 1) 0f else bandIndex.toFloat() / (bandCount - 1).toFloat()
            val weight = baseWeights[bandIndex % baseWeights.size]
            val musicBand = clampedMusicGain * (1f - 0.30f * position)
            val mediaBand = clampedMediaGain * (0.70f + 0.30f * position)
            val combined = maxOf(musicBand, mediaBand) + 0.20f * minOf(musicBand, mediaBand)
            sanitizeLevel(combined * weight * fpsFactor)
        }
        return WinampEqTelemetry(active = true, levels = levels)
    }

    fun harmonicMultiplier(bandIndex: Int): Int = 1 + (bandIndex.coerceAtLeast(0) % 3)

    private fun harmonicWave(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val harmonic = harmonicMultiplier(safeBand)
        val phase = tick.toDouble() * harmonic + safeBand * 0.9
        return abs(sin(phase)).toFloat()
    }

    fun syntheticBandLevel(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val weight = baseWeights[safeBand % baseWeights.size]
        val wave = harmonicWave(safeBand, tick)
        return ((0.22f + wave * 0.78f) * weight).coerceIn(0.16f, 1f)
    }

    fun sanitizeLevel(raw: Float): Float = if (raw.isNaN()) 0f else raw.coerceIn(0f, 1f)

    fun resolveBandLevel(
        bandIndex: Int,
        tick: Float,
        levels: FloatArray?,
        animate: Boolean = false,
    ): Float {
        if (levels == null || levels.isEmpty()) {
            return syntheticBandLevel(bandIndex, tick)
        }
        val baseLevel = if (bandIndex in levels.indices) {
            sanitizeLevel(levels[bandIndex])
        } else {
            0f
        }
        if (!animate || baseLevel <= 0f) {
            return baseLevel
        }
        val wave = harmonicWave(bandIndex, tick)
        return sanitizeLevel(baseLevel * (0.22f + wave * 0.78f))
    }

    fun litSegmentCount(level: Float, segments: Int = SEGMENTS): Int {
        val safeSegments = segments.coerceAtLeast(1)
        return (sanitizeLevel(level) * safeSegments).roundToInt().coerceIn(0, safeSegments)
    }

    fun updatePeakHold(
        peaks: FloatArray,
        bandIndex: Int,
        currentLevel: Float,
        animate: Boolean,
        decayStep: Float = PEAK_DECAY_PER_FRAME,
    ): Float {
        val level = sanitizeLevel(currentLevel)
        if (bandIndex !in peaks.indices) return level
        val nextPeak = if (!animate) {
            level
        } else {
            val previous = sanitizeLevel(peaks[bandIndex])
            if (level >= previous) {
                level
            } else {
                (previous - decayStep.coerceAtLeast(0f)).coerceAtLeast(level)
            }
        }
        peaks[bandIndex] = nextPeak
        return nextPeak
    }
}
