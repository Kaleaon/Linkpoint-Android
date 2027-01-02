package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.JoystickContrastColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private val SQRT_2: Float = sqrt(2f)

/**
 * Contrast-verified, immutable brass chrome colors for Art Deco (`NavChrome.LEFT_RAIL`) 3D
 * viewport radial wheels, touch joystick, mouselook center reticle, and stylus hover reticle.
 *
 * Every foreground stroke ([outerRule], [innerRule], [cardinalDiamond], [diagonalTick]) and [halo]
 * is opaque and calibrated to meet [ColorContrast.chromeFloor] (`3.0:1` WCAG 2.2 AA standard,
 * `4.5:1` High Contrast) against [halo] and over both pure black and pure white 3D scenes.
 */
@Immutable
data class ArtDecoRadialHudColors(
    val outerRule: Color,
    val innerRule: Color,
    val cardinalDiamond: Color,
    val diagonalTick: Color,
    val halo: Color,
    val metallicStyle: ArtDecoMetallicStyle,
)

/**
 * Pure, JVM-testable resolver for [ArtDecoRadialHudColors] built on [resolveArtDecoMetallicStyle],
 * [resolveViewportDualToneStrokeColors], and [ColorContrast.ensureMinContrast].
 *
 * Honors [reducedMotion] and [highContrast] by disabling metallic gradients via
 * [resolveArtDecoMetallicStyle] and escalating the contrast floor to `4.5:1` in high-contrast mode.
 */
fun resolveArtDecoRadialHudColors(
    metallic: MetallicEffect?,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    reticleHalo: Color,
    alternateHalo: Color,
    accentOverride: Color? = null,
    isRunDetent: Boolean = false,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): ArtDecoRadialHudColors {
    val fallbackAccent = accentOverride ?: if (isRunDetent) tertiary else primary
    val metallicStyle = resolveArtDecoMetallicStyle(
        metallic = metallic,
        fallbackAccent = fallbackAccent,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val outerBase = when {
        accentOverride != null -> accentOverride
        isRunDetent -> tertiary
        else -> metallicStyle.solidColor
    }.copy(alpha = 1f)
    val outerDual = resolveViewportDualToneStrokeColors(
        strokeColor = outerBase,
        preferredHalo = reticleHalo,
        alternateHalo = alternateHalo,
        highContrast = highContrast,
        preferredHaloAlpha = 1f,
        preferredStrokeAlpha = 1f,
    )
    val halo = outerDual.halo.copy(alpha = 1f)

    fun calibrateOnHalo(candidate: Color): Color = ColorContrast.ensureMinContrast(
        fg = candidate.copy(alpha = 1f),
        bg = halo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)

    val outerRule = calibrateOnHalo(outerDual.stroke)
    val innerCandidate = if (highContrast) {
        outerRule
    } else {
        ColorContrast.compositeOver(metallicStyle.subtleColor, halo)
    }
    val innerRule = calibrateOnHalo(innerCandidate)
    val diamondCandidate = when {
        accentOverride != null -> accentOverride
        isRunDetent -> tertiary
        metallicStyle.useGradient && metallicStyle.gradientStops.size >= 3 -> metallicStyle.gradientStops[2]
        else -> metallicStyle.solidColor
    }
    val cardinalDiamond = calibrateOnHalo(diamondCandidate)
    val diagonalTick = calibrateOnHalo(secondary)

    return ArtDecoRadialHudColors(
        outerRule = outerRule,
        innerRule = innerRule,
        cardinalDiamond = cardinalDiamond,
        diagonalTick = diagonalTick,
        halo = halo,
        metallicStyle = metallicStyle,
    )
}

/**
 * Contrast-verified thumbstick knob colors for Art Deco's `VirtualTouchJoystick`, ensuring the
 * stepped diamond rim and center diamond pip maintain [ColorContrast.chromeFloor] over opaque halos
 * in idle, pressed, and run-detent states.
 */
@Immutable
data class ArtDecoJoystickKnobColors(
    val fill: Color,
    val outerRim: Color,
    val innerRim: Color,
    val rimHalo: Color,
    val diamondAccent: Color,
    val diamondHalo: Color,
)

/**
 * Resolves [ArtDecoJoystickKnobColors] for Art Deco's `VirtualTouchJoystick`.
 *
 * Enforces opaque `1.0f` knob fills and guarantees every brass rim and diamond accent meets
 * [ColorContrast.chromeFloor] over its opaque halo across all palettes.
 */
fun resolveArtDecoJoystickKnobColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    isPressed: Boolean,
    isRunDetent: Boolean,
    reducedMotion: Boolean = false,
    highContrast: Boolean = look.highContrast,
): ArtDecoJoystickKnobColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val metallicStyle = resolveArtDecoMetallicStyle(
        metallic = extra.metallic,
        fallbackAccent = if (isRunDetent) colorScheme.tertiary else colorScheme.primary,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
    )
    val fill = when {
        isRunDetent -> colorScheme.tertiaryContainer.copy(alpha = 1f)
        isPressed -> colorScheme.primaryContainer.copy(alpha = 1f)
        else -> colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    }
    val rawOuterRim = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> metallicStyle.solidColor
        else -> metallicStyle.solidColor
    }.copy(alpha = 1f)
    val rimDual = resolveViewportDualToneStrokeColors(
        strokeColor = rawOuterRim,
        preferredHalo = extra.reticleHalo,
        alternateHalo = colorScheme.surface,
        highContrast = highContrast,
        preferredHaloAlpha = 1f,
        preferredStrokeAlpha = 1f,
    )
    val rimHalo = rimDual.halo.copy(alpha = 1f)
    val outerRim = ColorContrast.ensureMinContrast(
        fg = rimDual.stroke,
        bg = rimHalo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)
    val innerRim = ColorContrast.ensureMinContrast(
        fg = if (highContrast) {
            outerRim
        } else {
            ColorContrast.compositeOver(metallicStyle.subtleColor, rimHalo)
        },
        bg = rimHalo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)

    val rawDiamond = when {
        isRunDetent -> colorScheme.tertiary
        isPressed && metallicStyle.useGradient && metallicStyle.gradientStops.size >= 3 -> metallicStyle.gradientStops[2]
        else -> metallicStyle.solidColor
    }.copy(alpha = 1f)
    val diamondDual = resolveViewportDualToneStrokeColors(
        strokeColor = rawDiamond,
        preferredHalo = extra.reticleHalo,
        alternateHalo = colorScheme.surface,
        highContrast = highContrast,
        preferredHaloAlpha = 1f,
        preferredStrokeAlpha = 1f,
    )
    val diamondHalo = diamondDual.halo.copy(alpha = 1f)
    val diamondAccent = ColorContrast.ensureMinContrast(
        fg = diamondDual.stroke,
        bg = diamondHalo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)

    return ArtDecoJoystickKnobColors(
        fill = fill,
        outerRim = outerRim,
        innerRim = innerRim,
        rimHalo = rimHalo,
        diamondAccent = diamondAccent,
        diamondHalo = diamondHalo,
    )
}

/**
 * Draws a sharp 45-degree geometric Art Deco diamond glyph centered at [center] using rotated
 * `drawRect` calls (zero `Path` or collection allocations).
 */
fun DrawScope.drawArtDecoDiamondGlyph(
    center: Offset,
    halfExtentPx: Float,
    fillColor: Color,
    haloColor: Color = Color.Unspecified,
    haloPadPx: Float = 0f,
) {
    if (halfExtentPx <= 0f) return
    rotate(degrees = 45f, pivot = center) {
        if (haloColor != Color.Unspecified && haloColor.alpha > 0f && haloPadPx > 0f) {
            val haloSide = (halfExtentPx + haloPadPx) * SQRT_2
            drawRect(
                color = haloColor,
                topLeft = Offset(center.x - haloSide * 0.5f, center.y - haloSide * 0.5f),
                size = Size(haloSide, haloSide),
            )
        }
        val side = halfExtentPx * SQRT_2
        drawRect(
            color = fillColor,
            topLeft = Offset(center.x - side * 0.5f, center.y - side * 0.5f),
            size = Size(side, side),
        )
    }
}

/**
 * Draws a sharp geometric Art Deco diamond wireframe outline centered at [center] with vertex
 * distance [radiusPx], backed by a contrast halo. Uses 4 `drawLine` calls with `StrokeCap.Square`
 * for zero per-frame allocations.
 */
fun DrawScope.drawArtDecoDiamondOutline(
    center: Offset,
    radiusPx: Float,
    strokeColor: Color,
    haloColor: Color,
    strokeWidthPx: Float,
    haloStrokeWidthPx: Float,
) {
    if (radiusPx <= 0f) return
    val top = Offset(center.x, center.y - radiusPx)
    val right = Offset(center.x + radiusPx, center.y)
    val bottom = Offset(center.x, center.y + radiusPx)
    val left = Offset(center.x - radiusPx, center.y)

    if (haloColor != Color.Unspecified && haloColor.alpha > 0f && haloStrokeWidthPx > 0f) {
        drawLine(haloColor, top, right, strokeWidth = haloStrokeWidthPx, cap = StrokeCap.Square)
        drawLine(haloColor, right, bottom, strokeWidth = haloStrokeWidthPx, cap = StrokeCap.Square)
        drawLine(haloColor, bottom, left, strokeWidth = haloStrokeWidthPx, cap = StrokeCap.Square)
        drawLine(haloColor, left, top, strokeWidth = haloStrokeWidthPx, cap = StrokeCap.Square)
    }
    drawLine(strokeColor, top, right, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
    drawLine(strokeColor, right, bottom, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
    drawLine(strokeColor, bottom, left, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
    drawLine(strokeColor, left, top, strokeWidth = strokeWidthPx, cap = StrokeCap.Square)
}

/**
 * Draws Art Deco stepped brass double-rule outer perimeter chrome and sharp 8-point cardinal
 * diamond + diagonal ticks for `WorldRadialPieMenu` and `GamepadActionWheelOverlay`.
 *
 * Accepts pre-`remember`ed [Stroke] instances so zero allocations occur inside `Canvas`.
 */
fun DrawScope.drawArtDecoRadialDoubleRulePerimeter(
    center: Offset,
    outerRadius: Float,
    colors: ArtDecoRadialHudColors,
    outerHaloStroke: Stroke,
    outerRuleStroke: Stroke,
    innerHaloStroke: Stroke,
    innerRuleStroke: Stroke,
    activeSliceMidAngleDeg: Float? = null,
) {
    if (outerRadius <= 0f) return

    val ruleGapPx = 3.dp.toPx()
    val innerRadius = (outerRadius - ruleGapPx).coerceAtLeast(4f)

    // Stepped double-rule brass perimeter
    drawCircle(
        color = colors.halo,
        radius = outerRadius,
        center = center,
        style = outerHaloStroke,
    )
    drawCircle(
        color = colors.outerRule,
        radius = outerRadius,
        center = center,
        style = outerRuleStroke,
    )
    if (innerRadius < outerRadius - 1f) {
        drawCircle(
            color = colors.halo,
            radius = innerRadius,
            center = center,
            style = innerHaloStroke,
        )
        drawCircle(
            color = colors.innerRule,
            radius = innerRadius,
            center = center,
            style = innerRuleStroke,
        )
    }

    // 4 cardinal diamond ticks + tangent stepped crossbars, plus 4 diagonal brass ticks
    val cardinalInnerOffset = 5.dp.toPx()
    val cardinalOuterOffset = 4.dp.toPx()
    val diagonalInnerOffset = 3.dp.toPx()
    val diagonalOuterOffset = 2.5.dp.toPx()
    val cardinalStrokePx = 1.75.dp.toPx()
    val diagonalStrokePx = 1.25.dp.toPx()
    val haloPadPx = 1.75.dp.toPx()
    val crossbarHalfLenPx = 3.5.dp.toPx()
    val crossbarStrokePx = 1.25.dp.toPx()
    val diamondHalfPx = 2.75.dp.toPx()
    val diamondHaloPadPx = 1.1.dp.toPx()

    for (i in 0 until 8) {
        val angleRad = (-90.0 + i * 45.0) * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val isCardinal = i % 2 == 0
        val innerR = (outerRadius - if (isCardinal) cardinalInnerOffset else diagonalInnerOffset).coerceAtLeast(4f)
        val outerR = outerRadius + if (isCardinal) cardinalOuterOffset else diagonalOuterOffset
        val tickStart = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
        val tickEnd = Offset(center.x + cosA * outerR, center.y + sinA * outerR)
        val tickStrokePx = if (isCardinal) cardinalStrokePx else diagonalStrokePx

        drawLine(
            color = colors.halo,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx + haloPadPx,
            cap = StrokeCap.Butt,
        )
        drawLine(
            color = if (isCardinal) colors.cardinalDiamond else colors.diagonalTick,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx,
            cap = StrokeCap.Butt,
        )

        if (isCardinal) {
            val anchor = Offset(center.x + cosA * outerRadius, center.y + sinA * outerRadius)
            val tangentX = -sinA * crossbarHalfLenPx
            val tangentY = cosA * crossbarHalfLenPx
            val barStart = Offset(anchor.x - tangentX, anchor.y - tangentY)
            val barEnd = Offset(anchor.x + tangentX, anchor.y + tangentY)
            drawLine(
                color = colors.halo,
                start = barStart,
                end = barEnd,
                strokeWidth = crossbarStrokePx + haloPadPx,
                cap = StrokeCap.Butt,
            )
            drawLine(
                color = colors.outerRule,
                start = barStart,
                end = barEnd,
                strokeWidth = crossbarStrokePx,
                cap = StrokeCap.Butt,
            )
            drawArtDecoDiamondGlyph(
                center = anchor,
                halfExtentPx = diamondHalfPx,
                fillColor = colors.cardinalDiamond,
                haloColor = colors.halo,
                haloPadPx = diamondHaloPadPx,
            )
        }
    }

    // Active-slice brass diamond lock marker on the perimeter
    if (activeSliceMidAngleDeg != null) {
        val angleRad = activeSliceMidAngleDeg * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val lockCenter = Offset(center.x + cosA * outerRadius, center.y + sinA * outerRadius)
        drawArtDecoDiamondGlyph(
            center = lockCenter,
            halfExtentPx = 4.dp.toPx(),
            fillColor = colors.cardinalDiamond,
            haloColor = colors.halo,
            haloPadPx = 1.5.dp.toPx(),
        )
    }
}

/**
 * Draws a stepped Art Deco brass diamond reticle shared by `WorldCenterReticleVisual` and
 * `StylusHoverReticleOverlay`:
 * - Optional subtle diamond hover fill when [fillAlpha] > 0
 * - Outer stepped brass diamond outline + recessed inner hairline diamond outline
 * - 4 cardinal brass crosshair ticks
 * - Center brass diamond pip
 *
 * Allocates zero `Path`, `Stroke`, or collection objects per draw pass.
 */
fun DrawScope.drawArtDecoDiamondReticle(
    center: Offset,
    outerRadiusPx: Float,
    colors: ArtDecoRadialHudColors,
    strokeWidthPx: Float,
    haloPadPx: Float,
    tickInnerPx: Float,
    tickOuterPx: Float,
    centerPipHalfExtentPx: Float,
    pipHaloPadPx: Float,
    fillAlpha: Float = 0f,
) {
    if (outerRadiusPx <= 0f) return

    if (fillAlpha > 0f) {
        drawArtDecoDiamondGlyph(
            center = center,
            halfExtentPx = outerRadiusPx,
            fillColor = colors.outerRule.copy(alpha = fillAlpha),
        )
    }

    val haloStrokeWidthPx = strokeWidthPx + haloPadPx
    drawArtDecoDiamondOutline(
        center = center,
        radiusPx = outerRadiusPx,
        strokeColor = colors.outerRule,
        haloColor = colors.halo,
        strokeWidthPx = strokeWidthPx,
        haloStrokeWidthPx = haloStrokeWidthPx,
    )

    val innerRadiusPx = outerRadiusPx * 0.58f
    if (innerRadiusPx >= 3f && innerRadiusPx > centerPipHalfExtentPx + strokeWidthPx * 1.5f) {
        val innerStrokePx = (strokeWidthPx * 0.72f).coerceAtLeast(1f)
        drawArtDecoDiamondOutline(
            center = center,
            radiusPx = innerRadiusPx,
            strokeColor = colors.innerRule,
            haloColor = colors.halo,
            strokeWidthPx = innerStrokePx,
            haloStrokeWidthPx = innerStrokePx + haloPadPx * 0.75f,
        )
    }

    // 4 cardinal brass ticks
    if (tickOuterPx > tickInnerPx) {
        val tickStrokePx = strokeWidthPx
        val tickHaloPx = strokeWidthPx + haloPadPx
        drawLine(colors.halo, Offset(center.x - tickOuterPx, center.y), Offset(center.x - tickInnerPx, center.y), strokeWidth = tickHaloPx, cap = StrokeCap.Square)
        drawLine(colors.halo, Offset(center.x + tickInnerPx, center.y), Offset(center.x + tickOuterPx, center.y), strokeWidth = tickHaloPx, cap = StrokeCap.Square)
        drawLine(colors.halo, Offset(center.x, center.y - tickOuterPx), Offset(center.x, center.y - tickInnerPx), strokeWidth = tickHaloPx, cap = StrokeCap.Square)
        drawLine(colors.halo, Offset(center.x, center.y + tickInnerPx), Offset(center.x, center.y + tickOuterPx), strokeWidth = tickHaloPx, cap = StrokeCap.Square)

        drawLine(colors.cardinalDiamond, Offset(center.x - tickOuterPx, center.y), Offset(center.x - tickInnerPx, center.y), strokeWidth = tickStrokePx, cap = StrokeCap.Square)
        drawLine(colors.cardinalDiamond, Offset(center.x + tickInnerPx, center.y), Offset(center.x + tickOuterPx, center.y), strokeWidth = tickStrokePx, cap = StrokeCap.Square)
        drawLine(colors.cardinalDiamond, Offset(center.x, center.y - tickOuterPx), Offset(center.x, center.y - tickInnerPx), strokeWidth = tickStrokePx, cap = StrokeCap.Square)
        drawLine(colors.cardinalDiamond, Offset(center.x, center.y + tickInnerPx), Offset(center.x, center.y + tickOuterPx), strokeWidth = tickStrokePx, cap = StrokeCap.Square)
    }

    // Center diamond pip
    drawArtDecoDiamondGlyph(
        center = center,
        halfExtentPx = centerPipHalfExtentPx,
        fillColor = colors.cardinalDiamond,
        haloColor = colors.halo,
        haloPadPx = pipHaloPadPx,
    )
}

/**
 * Draws the Art Deco stepped brass reticle for `VirtualTouchJoystick`:
 * - Sharp 0dp-corner square base fill and stepped double-rule brass outer frame aligned with
 *   `resolveJoystickCaptureShape` (`look.buttonShape`), complete with stepped corner L-brackets
 *   and 4 cardinal diamond accents
 * - Physically accurate circular brass run-detent guide ring at [runRingRadius] with contrast halo
 * - Geometric Art Deco diamond thumbstick knob with stepped double-rule brass rim, halo, and
 *   center diamond pip
 *
 * Accepts pre-`remember`ed [Stroke] instances so zero per-frame allocations occur inside `Canvas`.
 */
fun DrawScope.drawArtDecoJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    colors: JoystickContrastColors,
    artDecoColors: ArtDecoRadialHudColors,
    knobColors: ArtDecoJoystickKnobColors,
    outerHaloStroke: Stroke,
    outerBorderStroke: Stroke,
    innerHaloStroke: Stroke,
    innerRuleStroke: Stroke,
    runDetentHaloStroke: Stroke,
    runDetentStroke: Stroke,
) {
    if (outerRadius <= 0f) return

    val frameTopLeft = Offset(center.x - outerRadius, center.y - outerRadius)
    val frameSize = Size(outerRadius * 2f, outerRadius * 2f)

    // Sharp 0dp-corner base fill aligned with resolveJoystickCaptureShape(look)
    drawRect(
        color = colors.baseFill,
        topLeft = frameTopLeft,
        size = frameSize,
    )

    // Outer brass rule + halo
    drawRect(
        color = artDecoColors.halo,
        topLeft = frameTopLeft,
        size = frameSize,
        style = outerHaloStroke,
    )
    drawRect(
        color = artDecoColors.outerRule,
        topLeft = frameTopLeft,
        size = frameSize,
        style = outerBorderStroke,
    )

    // Recessed inner brass hairline rule + halo
    val doubleRuleGapPx = (strokePx * 3.0f).coerceAtLeast(3.dp.toPx())
    val innerHalf = (outerRadius - doubleRuleGapPx).coerceAtLeast(4f)
    if (innerHalf < outerRadius - 1f) {
        val innerTopLeft = Offset(center.x - innerHalf, center.y - innerHalf)
        val innerSize = Size(innerHalf * 2f, innerHalf * 2f)
        drawRect(
            color = artDecoColors.halo,
            topLeft = innerTopLeft,
            size = innerSize,
            style = innerHaloStroke,
        )
        drawRect(
            color = artDecoColors.innerRule,
            topLeft = innerTopLeft,
            size = innerSize,
            style = innerRuleStroke,
        )
    }

    // Stepped Art Deco corner L-brackets at all 4 corners of the sharp frame
    val cornerLen = (outerRadius * 0.24f).coerceAtLeast(6.dp.toPx())
    val bracketStroke = strokePx * 1.9f
    val bracketHalo = bracketStroke + strokePx * 1.8f
    val leftX = center.x - outerRadius
    val rightX = center.x + outerRadius
    val topY = center.y - outerRadius
    val bottomY = center.y + outerRadius

    fun drawCornerBracket(cx: Float, cy: Float, dx: Float, dy: Float) {
        val corner = Offset(cx, cy)
        val hEnd = Offset(cx + dx * cornerLen, cy)
        val vEnd = Offset(cx, cy + dy * cornerLen)
        drawLine(artDecoColors.halo, corner, hEnd, strokeWidth = bracketHalo, cap = StrokeCap.Square)
        drawLine(artDecoColors.halo, corner, vEnd, strokeWidth = bracketHalo, cap = StrokeCap.Square)
        drawLine(artDecoColors.cardinalDiamond, corner, hEnd, strokeWidth = bracketStroke, cap = StrokeCap.Square)
        drawLine(artDecoColors.cardinalDiamond, corner, vEnd, strokeWidth = bracketStroke, cap = StrokeCap.Square)
    }
    drawCornerBracket(leftX, topY, 1f, 1f)
    drawCornerBracket(rightX, topY, -1f, 1f)
    drawCornerBracket(leftX, bottomY, 1f, -1f)
    drawCornerBracket(rightX, bottomY, -1f, -1f)

    // Circular brass run-detent guide ring (matches VirtualJoystickMath radial run threshold)
    if (runRingRadius > 0f) {
        drawCircle(
            color = artDecoColors.halo,
            radius = runRingRadius,
            center = center,
            style = runDetentHaloStroke,
        )
        drawCircle(
            color = artDecoColors.innerRule,
            radius = runRingRadius,
            center = center,
            style = runDetentStroke,
        )
    }

    // 4 cardinal diamond ticks along the stepped brass frame edges
    val diamondHalf = (strokePx * 2.4f).coerceAtLeast(2.75.dp.toPx())
    val diamondHaloPad = strokePx * 1.15f
    val tickInner = outerRadius * 0.72f
    val tickOuter = outerRadius * 0.90f
    val tickWidth = strokePx * 1.5f
    val tickHaloWidth = tickWidth + strokePx * 1.6f

    // North
    drawLine(artDecoColors.halo, Offset(center.x, center.y - tickInner), Offset(center.x, center.y - tickOuter), strokeWidth = tickHaloWidth, cap = StrokeCap.Butt)
    drawLine(artDecoColors.cardinalDiamond, Offset(center.x, center.y - tickInner), Offset(center.x, center.y - tickOuter), strokeWidth = tickWidth, cap = StrokeCap.Butt)
    drawArtDecoDiamondGlyph(Offset(center.x, topY), diamondHalf, artDecoColors.cardinalDiamond, artDecoColors.halo, diamondHaloPad)
    // South
    drawLine(artDecoColors.halo, Offset(center.x, center.y + tickInner), Offset(center.x, center.y + tickOuter), strokeWidth = tickHaloWidth, cap = StrokeCap.Butt)
    drawLine(artDecoColors.cardinalDiamond, Offset(center.x, center.y + tickInner), Offset(center.x, center.y + tickOuter), strokeWidth = tickWidth, cap = StrokeCap.Butt)
    drawArtDecoDiamondGlyph(Offset(center.x, bottomY), diamondHalf, artDecoColors.cardinalDiamond, artDecoColors.halo, diamondHaloPad)
    // West
    drawLine(artDecoColors.halo, Offset(center.x - tickInner, center.y), Offset(center.x - tickOuter, center.y), strokeWidth = tickHaloWidth, cap = StrokeCap.Butt)
    drawLine(artDecoColors.cardinalDiamond, Offset(center.x - tickInner, center.y), Offset(center.x - tickOuter, center.y), strokeWidth = tickWidth, cap = StrokeCap.Butt)
    drawArtDecoDiamondGlyph(Offset(leftX, center.y), diamondHalf, artDecoColors.cardinalDiamond, artDecoColors.halo, diamondHaloPad)
    // East
    drawLine(artDecoColors.halo, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), strokeWidth = tickHaloWidth, cap = StrokeCap.Butt)
    drawLine(artDecoColors.cardinalDiamond, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), strokeWidth = tickWidth, cap = StrokeCap.Butt)
    drawArtDecoDiamondGlyph(Offset(rightX, center.y), diamondHalf, artDecoColors.cardinalDiamond, artDecoColors.halo, diamondHaloPad)

    // Geometric Art Deco diamond thumbstick knob
    if (knobRadius <= 0f) return
    drawArtDecoDiamondGlyph(
        center = knobCenter,
        halfExtentPx = knobRadius,
        fillColor = knobColors.fill,
    )
    val knobStrokePx = strokePx * 1.8f
    val knobHaloPx = knobStrokePx + strokePx * 1.6f
    drawArtDecoDiamondOutline(
        center = knobCenter,
        radiusPx = knobRadius,
        strokeColor = knobColors.outerRim,
        haloColor = knobColors.rimHalo,
        strokeWidthPx = knobStrokePx,
        haloStrokeWidthPx = knobHaloPx,
    )
    val knobInnerRadius = knobRadius * 0.64f
    if (knobInnerRadius >= 3f) {
        val innerKnobStroke = strokePx * 1.0f
        drawArtDecoDiamondOutline(
            center = knobCenter,
            radiusPx = knobInnerRadius,
            strokeColor = knobColors.innerRim,
            haloColor = knobColors.rimHalo,
            strokeWidthPx = innerKnobStroke,
            haloStrokeWidthPx = innerKnobStroke + strokePx * 1.1f,
        )
    }
    drawArtDecoDiamondGlyph(
        center = knobCenter,
        halfExtentPx = (knobRadius * 0.24f).coerceAtLeast(2.5f),
        fillColor = knobColors.diamondAccent,
        haloColor = knobColors.diamondHalo,
        haloPadPx = strokePx * 0.9f,
    )
}
