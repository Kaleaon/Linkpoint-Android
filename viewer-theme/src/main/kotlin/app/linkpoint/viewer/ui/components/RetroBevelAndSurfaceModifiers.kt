package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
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
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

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
