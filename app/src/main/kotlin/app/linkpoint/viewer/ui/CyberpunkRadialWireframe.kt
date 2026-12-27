package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

internal const val CYBERPUNK_OCTAGON_SIDES: Int = 8
internal const val CYBERPUNK_OCTAGON_START_ANGLE_DEG: Double = 22.5
private const val CYBERPUNK_OCTAGON_STEP_DEG: Double = 45.0

/**
 * Contrast-verified wireframe colors for Cyberpunk radial HUD controls (`WorldRadialPieMenu`,
 * `VirtualTouchJoystick`, and viewport reticles).
 */
@Immutable
internal data class CyberpunkRadialColors(
    val activeFill: Color,
    val activeStroke: Color,
    val activeText: Color,
    val inactiveFill: Color,
    val inactiveStroke: Color,
    val inactiveText: Color,
    val perimeterStroke: Color,
    val haloColor: Color,
)

/**
 * Computes vertex [index] (modulo 8) of an 8-sided 45-degree chamfered octagon centered at
 * [center] with circumradius [radius]. With the default [startAngleDeg] of `22.5`, flat edges
 * align cleanly to the top, bottom, left, and right cardinal faces.
 */
internal fun cyberpunkOctagonVertex(
    center: Offset,
    radius: Float,
    index: Int,
    startAngleDeg: Double = CYBERPUNK_OCTAGON_START_ANGLE_DEG,
): Offset {
    val wrappedIndex = Math.floorMod(index, CYBERPUNK_OCTAGON_SIDES)
    val angleRad = (startAngleDeg + wrappedIndex * CYBERPUNK_OCTAGON_STEP_DEG) * PI / 180.0
    return Offset(
        x = center.x + cos(angleRad).toFloat() * radius,
        y = center.y + sin(angleRad).toFloat() * radius,
    )
}

/**
 * Resets and populates a caller-owned [target] [Path] with an 8-sided chamfered octagon centered
 * at [center] with circumradius [radius], avoiding per-frame [Path] allocations when [target] is
 * remembered across draw passes.
 */
internal fun populateCyberpunkOctagonPath(
    center: Offset,
    radius: Float,
    target: Path,
    startAngleDeg: Double = CYBERPUNK_OCTAGON_START_ANGLE_DEG,
) {
    target.reset()
    val first = cyberpunkOctagonVertex(center, radius, 0, startAngleDeg)
    target.moveTo(first.x, first.y)
    for (i in 1 until CYBERPUNK_OCTAGON_SIDES) {
        val v = cyberpunkOctagonVertex(center, radius, i, startAngleDeg)
        target.lineTo(v.x, v.y)
    }
    target.close()
}

/**
 * Resets and populates a caller-owned [target] [Path] with a faceted radial wedge segment between
 * [innerRadius] and [outerRadius] spanning [startAngleDeg] by [sweepAngleDeg]. For 45-degree
 * slices starting at `-112.5` degrees, each segment forms a crisp trapezoidal facet aligned
 * 1-to-1 with the 8 chamfered octagon perimeter edges.
 */
internal fun populateCyberpunkFacetedSegmentPath(
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    startAngleDeg: Double,
    sweepAngleDeg: Double,
    target: Path,
) {
    target.reset()
    val steps = ceil(abs(sweepAngleDeg) / CYBERPUNK_OCTAGON_STEP_DEG).toInt().coerceAtLeast(1)
    val stepDeg = sweepAngleDeg / steps.toDouble()
    for (i in 0..steps) {
        val rad = (startAngleDeg + i * stepDeg) * PI / 180.0
        val x = center.x + cos(rad).toFloat() * outerRadius
        val y = center.y + sin(rad).toFloat() * outerRadius
        if (i == 0) {
            target.moveTo(x, y)
        } else {
            target.lineTo(x, y)
        }
    }
    for (i in steps downTo 0) {
        val rad = (startAngleDeg + i * stepDeg) * PI / 180.0
        val x = center.x + cos(rad).toFloat() * innerRadius
        val y = center.y + sin(rad).toFloat() * innerRadius
        target.lineTo(x, y)
    }
    target.close()
}

/**
 * Draws a dual-halo wireframe line segment (outer contrasting halo beneath crisp foreground line)
 * with zero per-frame allocations.
 */
internal fun DrawScope.drawCyberpunkDualHaloLine(
    start: Offset,
    end: Offset,
    strokeColor: Color,
    haloColor: Color,
    strokeWidthPx: Float,
    haloPadPx: Float,
    cap: StrokeCap = StrokeCap.Square,
) {
    drawLine(
        color = haloColor,
        start = start,
        end = end,
        strokeWidth = strokeWidthPx + haloPadPx,
        cap = cap,
    )
    drawLine(
        color = strokeColor,
        start = start,
        end = end,
        strokeWidth = strokeWidthPx,
        cap = cap,
    )
}

/**
 * Draws an 8-sided chamfered octagonal wireframe perimeter with dual-halo strokes using two
 * 8-iteration `drawLine` passes (halo pass first, then crisp foreground pass) with zero [Path]
 * allocations, matching the `SoundRadarOverlay` Cyberpunk octagon pattern.
 */
internal fun DrawScope.drawCyberpunkOctagonWireframe(
    center: Offset,
    radius: Float,
    strokeColor: Color,
    haloColor: Color,
    strokeWidthPx: Float,
    haloPadPx: Float,
    cap: StrokeCap = StrokeCap.Square,
    startAngleDeg: Double = CYBERPUNK_OCTAGON_START_ANGLE_DEG,
) {
    if (radius <= 0f) return
    val haloWidthPx = strokeWidthPx + haloPadPx
    for (i in 0 until CYBERPUNK_OCTAGON_SIDES) {
        val p0 = cyberpunkOctagonVertex(center, radius, i, startAngleDeg)
        val p1 = cyberpunkOctagonVertex(center, radius, i + 1, startAngleDeg)
        drawLine(
            color = haloColor,
            start = p0,
            end = p1,
            strokeWidth = haloWidthPx,
            cap = cap,
        )
    }
    for (i in 0 until CYBERPUNK_OCTAGON_SIDES) {
        val p0 = cyberpunkOctagonVertex(center, radius, i, startAngleDeg)
        val p1 = cyberpunkOctagonVertex(center, radius, i + 1, startAngleDeg)
        drawLine(
            color = strokeColor,
            start = p0,
            end = p1,
            strokeWidth = strokeWidthPx,
            cap = cap,
        )
    }
}

/**
 * The detent itself remains circular: movement uses Euclidean radius, not the octagon's
 * shorter apothem. Keep the surrounding frame and knob faceted without moving the run cue.
 */
internal fun DrawScope.drawCyberpunkCircularRunDetentGuide(
    center: Offset,
    radius: Float,
    strokeColor: Color,
    haloColor: Color,
    strokeWidthPx: Float,
    haloPadPx: Float,
) {
    if (radius <= 0f) return
    drawCircle(
        color = haloColor,
        radius = radius,
        center = center,
        style = Stroke(width = strokeWidthPx + haloPadPx),
    )
    drawCircle(
        color = strokeColor,
        radius = radius,
        center = center,
        style = Stroke(width = strokeWidthPx),
    )
}

/**
 * Draws a crisp 45-degree diamond (rotated square) center dot with an optional contrasting halo
 * using zero [Path] allocations.
 */
internal fun DrawScope.drawCyberpunkDiamondDot(
    center: Offset,
    radius: Float,
    fillColor: Color,
    haloColor: Color? = null,
    haloPadPx: Float = 0f,
) {
    if (radius <= 0f) return
    val side = radius * 1.4142135f
    rotate(degrees = 45f, pivot = center) {
        if (haloColor != null && haloPadPx > 0f) {
            val haloSide = side + haloPadPx * 2f
            drawRect(
                color = haloColor,
                topLeft = Offset(center.x - haloSide * 0.5f, center.y - haloSide * 0.5f),
                size = Size(haloSide, haloSide),
            )
        }
        drawRect(
            color = fillColor,
            topLeft = Offset(center.x - side * 0.5f, center.y - side * 0.5f),
            size = Size(side, side),
        )
    }
}

/**
 * Draws a faceted radial wedge segment into the caller-owned [wedgePath] and strokes its outer
 * facet, inner facet, and leading radial divider with zero per-frame [Path] allocations.
 */
internal fun DrawScope.drawCyberpunkFacetedRadialSegment(
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    startAngleDeg: Double,
    sweepAngleDeg: Double,
    fillColor: Color,
    borderColor: Color,
    strokeWidthPx: Float,
    wedgePath: Path,
) {
    populateCyberpunkFacetedSegmentPath(
        center = center,
        innerRadius = innerRadius,
        outerRadius = outerRadius,
        startAngleDeg = startAngleDeg,
        sweepAngleDeg = sweepAngleDeg,
        target = wedgePath,
    )
    drawPath(path = wedgePath, color = fillColor)

    val startRad = startAngleDeg * PI / 180.0
    val endRad = (startAngleDeg + sweepAngleDeg) * PI / 180.0
    val outerStart = Offset(
        center.x + cos(startRad).toFloat() * outerRadius,
        center.y + sin(startRad).toFloat() * outerRadius,
    )
    val outerEnd = Offset(
        center.x + cos(endRad).toFloat() * outerRadius,
        center.y + sin(endRad).toFloat() * outerRadius,
    )
    val innerStart = Offset(
        center.x + cos(startRad).toFloat() * innerRadius,
        center.y + sin(startRad).toFloat() * innerRadius,
    )
    val innerEnd = Offset(
        center.x + cos(endRad).toFloat() * innerRadius,
        center.y + sin(endRad).toFloat() * innerRadius,
    )
    drawLine(color = borderColor, start = innerStart, end = outerStart, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
    drawLine(color = borderColor, start = outerStart, end = outerEnd, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
    drawLine(color = borderColor, start = innerStart, end = innerEnd, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
}

/**
 * Draws the outer and inner dual-halo octagonal wireframe perimeters for the Cyberpunk radial pie
 * menu.
 */
internal fun DrawScope.drawCyberpunkRadialPiePerimeters(
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    sliceStrokeWidthPx: Float,
    colors: CyberpunkRadialColors,
) {
    drawCyberpunkOctagonWireframe(
        center = center,
        radius = outerRadius,
        strokeColor = colors.perimeterStroke,
        haloColor = colors.haloColor,
        strokeWidthPx = sliceStrokeWidthPx * 1.6f,
        haloPadPx = sliceStrokeWidthPx * 2.0f,
        cap = StrokeCap.Square,
    )
    drawCyberpunkOctagonWireframe(
        center = center,
        radius = innerRadius,
        strokeColor = colors.inactiveStroke,
        haloColor = colors.haloColor,
        strokeWidthPx = sliceStrokeWidthPx * 1.2f,
        haloPadPx = sliceStrokeWidthPx * 1.4f,
        cap = StrokeCap.Square,
    )
}

/**
 * Resolves contrast-clamped Cyberpunk wireframe colors for radial HUD controls against
 * `hudOverlaySurface`, `primaryContainer`, and composited black and white 3D viewport backdrops.
 *
 * Enforces `3.0:1` chrome / `4.5:1` text in standard Cyberpunk mode and `4.5:1` chrome / `7.0:1`
 * text in high-contrast Cyberpunk mode across every palette in `Palettes.ALL`.
 */
internal fun resolveCyberpunkRadialColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    highContrast: Boolean = false,
): CyberpunkRadialColors {
    val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
    val chromeFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME

    val rawInactiveFill = colorScheme.hudOverlaySurface(look)
    val inactiveFill = ensureReachableCyberpunkFill(rawInactiveFill, highContrast, textFloor)
    val activeFill = ensureReachableCyberpunkFill(colorScheme.primaryContainer, highContrast, textFloor)

    val inactiveBackdrops = listOf(
        inactiveFill.copy(alpha = 1f),
        ColorContrast.compositeOver(inactiveFill, ColorContrast.BLACK),
        ColorContrast.compositeOver(inactiveFill, ColorContrast.WHITE),
    )
    val activeBackdrops = listOf(
        activeFill.copy(alpha = 1f),
        ColorContrast.compositeOver(activeFill, ColorContrast.BLACK),
        ColorContrast.compositeOver(activeFill, ColorContrast.WHITE),
    )

    val activeStroke = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = activeBackdrops,
        minRatio = chromeFloor,
    )
    val inactiveStroke = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.secondary,
        backgrounds = inactiveBackdrops,
        minRatio = chromeFloor,
    )
    val perimeterStroke = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = inactiveBackdrops,
        minRatio = chromeFloor,
    )
    val activeText = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.onPrimaryContainer,
        backgrounds = activeBackdrops,
        minRatio = textFloor,
    )
    val inactiveText = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.onSurface,
        backgrounds = inactiveBackdrops,
        minRatio = textFloor,
    )
    val haloColor = ColorContrast.bestOnColor(
        container = perimeterStroke,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    return CyberpunkRadialColors(
        activeFill = activeFill,
        activeStroke = activeStroke,
        activeText = activeText,
        inactiveFill = inactiveFill,
        inactiveStroke = inactiveStroke,
        inactiveText = inactiveText,
        perimeterStroke = perimeterStroke,
        haloColor = haloColor,
    )
}

/**
 * In high contrast, a mid-luminance fill cannot reach a 7:1 text ratio with any foreground color.
 * Shifts the fill by the minimum blend away from whichever endpoint (black/white) already offers
 * higher contrast so [ColorContrast.ensureMinContrastAgainstAll] can always satisfy [minFloor].
 */
private fun ensureReachableCyberpunkFill(
    fill: Color,
    highContrast: Boolean,
    minFloor: Double,
): Color {
    if (!highContrast) return fill
    val opaque = fill.copy(alpha = 1f)
    val whiteRatio = ColorContrast.contrastRatio(ColorContrast.WHITE, opaque)
    val blackRatio = ColorContrast.contrastRatio(ColorContrast.BLACK, opaque)
    if (maxOf(whiteRatio, blackRatio) >= minFloor) return opaque
    val endpoint = if (whiteRatio >= blackRatio) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) * 0.5f
        val candidate = ColorContrast.blend(opaque, away, mid)
        if (ColorContrast.contrastRatio(endpoint, candidate) >= minFloor) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi)
}
