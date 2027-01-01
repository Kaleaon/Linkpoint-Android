package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.JoystickContrastColors
import app.linkpoint.viewer.ui.resolveStargateRadarTickColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Number of evenly spaced radial chevron ticks around Stargate Command circular HUD reticles,
 * matching `SoundRadarCanvasRenderer` and `RadarPerimeterStyle.STARGATE_CHEVRONS`.
 */
const val STARGATE_CHEVRON_COUNT: Int = 7

/**
 * Contrast-verified colors for Stargate Command 7-chevron radial HUD perimeters and active lock
 * markers. Reuses [resolveStargateRadarTickColors] so every chevron stroke and lock accent meets
 * [ColorContrast.chromeFloor] (`3.0:1` WCAG 2.2 AA standard, `4.5:1` High Contrast) over an opaque
 * halo across all 64 palettes and over both black and white 3D viewport backdrops.
 */
@Immutable
data class StargateRadialChevronColors(
    val primaryChevron: Color,
    val secondaryChevron: Color,
    val chevronHalo: Color,
    val lockAccent: Color,
    val lockHalo: Color,
)

/**
 * Resolves [StargateRadialChevronColors] using [resolveStargateRadarTickColors] so opaque halos
 * and contrast-verified primary, secondary, and active-lock chevron colors are shared across
 * `VirtualTouchJoystick` and `WorldRadialPieMenu`.
 */
fun resolveStargateRadialChevronColors(
    primary: Color,
    secondary: Color,
    tertiary: Color,
    reticleHalo: Color,
    isRunDetent: Boolean = false,
    highContrast: Boolean = false,
): StargateRadialChevronColors {
    val tickColors = resolveStargateRadarTickColors(
        primary = primary,
        secondary = secondary,
        reticleHalo = reticleHalo,
        highContrast = highContrast,
    )
    val lockBase = if (isRunDetent) tertiary else primary
    val lockTickColors = if (isRunDetent) {
        resolveStargateRadarTickColors(
            primary = lockBase,
            secondary = secondary,
            reticleHalo = reticleHalo,
            highContrast = highContrast,
        )
    } else {
        tickColors
    }
    return StargateRadialChevronColors(
        primaryChevron = tickColors.primaryTick,
        secondaryChevron = tickColors.secondaryTick,
        chevronHalo = tickColors.halo,
        lockAccent = lockTickColors.primaryTick,
        lockHalo = lockTickColors.halo,
    )
}

/**
 * Contrast-verified thumbstick knob colors for Stargate Command's `VirtualTouchJoystick`, ensuring
 * the rim and inner chevron glyph maintain [ColorContrast.chromeFloor] over opaque halos in idle,
 * pressed, and run-detent states.
 */
@Immutable
data class StargateJoystickKnobColors(
    val fill: Color,
    val rim: Color,
    val rimHalo: Color,
    val chevronAccent: Color,
    val chevronHalo: Color,
)

/**
 * Resolves [StargateJoystickKnobColors] for Stargate Command's `VirtualTouchJoystick`.
 *
 * Enforces opaque `1.0f` knob fills whenever [ResolvedLook.hudOverlaySurfaceAlpha] is opaque
 * (`>= 1.0f`) or [highContrast] is enabled, and guarantees every rim and chevron stroke meets
 * [ColorContrast.chromeFloor] over its opaque halo.
 */
fun resolveStargateJoystickKnobColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    isPressed: Boolean,
    isRunDetent: Boolean,
    highContrast: Boolean = look.highContrast,
): StargateJoystickKnobColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val fill = when {
        isRunDetent -> colorScheme.tertiaryContainer.copy(alpha = 1f)
        isPressed -> colorScheme.primaryContainer.copy(alpha = 1f)
        else -> colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    }
    val rawRim = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> colorScheme.primary
        else -> colorScheme.secondary
    }
    val rimHalo = ColorContrast.bestOnColor(
        container = rawRim,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)
    val rim = ColorContrast.ensureMinContrast(
        fg = rawRim,
        bg = rimHalo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)
    val rawChevron = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> colorScheme.primary
        else -> colorScheme.primary
    }
    val chevronHalo = ColorContrast.bestOnColor(
        container = rawChevron,
        preferred = extra.reticleHalo,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)
    val chevronAccent = ColorContrast.ensureMinContrast(
        fg = rawChevron,
        bg = chevronHalo,
        minRatio = chromeFloor,
    ).copy(alpha = 1f)
    return StargateJoystickKnobColors(
        fill = fill,
        rim = rim,
        rimHalo = rimHalo,
        chevronAccent = chevronAccent,
        chevronHalo = chevronHalo,
    )
}

/**
 * Draws [STARGATE_CHEVRON_COUNT] (7) evenly spaced radial chevron ticks around [center] at
 * [radius], starting from 12 o'clock (`-90°`), with opaque contrasting halos behind each tick.
 * Allocates no objects per frame inside `Canvas`.
 */
fun DrawScope.drawStargatePeripheralChevronTicks(
    center: Offset,
    radius: Float,
    innerOffsetPx: Float,
    outerOffsetPx: Float,
    primaryChevronColor: Color,
    secondaryChevronColor: Color,
    haloColor: Color,
    primaryStrokePx: Float,
    secondaryStrokePx: Float,
    haloPadPx: Float,
) {
    if (radius <= 0f) return
    val tickInner = (radius - innerOffsetPx).coerceAtLeast(4f)
    val tickOuter = radius + outerOffsetPx
    val stepDeg = 360.0 / STARGATE_CHEVRON_COUNT
    for (i in 0 until STARGATE_CHEVRON_COUNT) {
        val angleRad = (-90.0 + i * stepDeg) * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val start = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
        val end = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
        val strokePx = if (i == 0) primaryStrokePx else secondaryStrokePx
        drawLine(
            color = haloColor,
            start = start,
            end = end,
            strokeWidth = strokePx + haloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = if (i == 0) primaryChevronColor else secondaryChevronColor,
            start = start,
            end = end,
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Draws the Stargate Command 7-chevron gate-ring reticle for `VirtualTouchJoystick`:
 * - Circular base fill and dual-ring outer perimeter border with contrasting halo
 * - Inner run-threshold guide ring with contrasting halo
 * - 7 evenly spaced peripheral chevron ticks around the gate ring (emphasizing the top primary
 *   chevron on press and shifting to [StargateRadialChevronColors.lockAccent] on run detent)
 * - Chevron-accented circular thumbstick knob with halo-backed rim, chevron glyph, and center pip
 *
 * Accepts pre-`remember`ed [Stroke] instances so no per-frame allocations occur inside `Canvas`.
 */
fun DrawScope.drawStargateJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    isPressed: Boolean,
    isRunDetent: Boolean,
    colors: JoystickContrastColors,
    chevronColors: StargateRadialChevronColors,
    knobColors: StargateJoystickKnobColors,
    outerHaloStroke: Stroke,
    outerBorderStroke: Stroke,
    runDetentHaloStroke: Stroke,
    runDetentStroke: Stroke,
    knobHaloStroke: Stroke,
    knobRingStroke: Stroke,
) {
    if (outerRadius <= 0f) return

    // Circular base fill
    drawCircle(
        color = colors.baseFill,
        radius = outerRadius,
        center = center,
    )

    // Dual-ring outer gate-ring perimeter
    drawCircle(
        color = colors.outerHalo,
        radius = outerRadius,
        center = center,
        style = outerHaloStroke,
    )
    drawCircle(
        color = colors.outerBorder,
        radius = outerRadius,
        center = center,
        style = outerBorderStroke,
    )

    // Contrasting inner run-threshold guide ring with halo
    if (runRingRadius > 0f) {
        drawCircle(
            color = colors.guideHalo,
            radius = runRingRadius,
            center = center,
            style = runDetentHaloStroke,
        )
        drawCircle(
            color = colors.runGuideRing,
            radius = runRingRadius,
            center = center,
            style = runDetentStroke,
        )
    }

    // 7 peripheral Stargate chevron ticks around the circular gate ring
    val maxOuterPad = (size.minDimension * 0.5f - outerRadius - strokePx * 1.5f).coerceAtLeast(0f)
    val tickOuterOffset = (strokePx * 2.4f).coerceAtMost(maxOuterPad)
    val tickInnerOffset = (outerRadius * 0.16f).coerceAtLeast(strokePx * 3.5f)
    val primaryTickColor = if (isRunDetent) chevronColors.lockAccent else chevronColors.primaryChevron
    val primaryTickStroke = when {
        isRunDetent -> strokePx * 2.6f
        isPressed -> strokePx * 2.3f
        else -> strokePx * 2.0f
    }
    val secondaryTickStroke = strokePx * 1.45f
    drawStargatePeripheralChevronTicks(
        center = center,
        radius = outerRadius,
        innerOffsetPx = tickInnerOffset,
        outerOffsetPx = tickOuterOffset,
        primaryChevronColor = primaryTickColor,
        secondaryChevronColor = chevronColors.secondaryChevron,
        haloColor = chevronColors.chevronHalo,
        primaryStrokePx = primaryTickStroke,
        secondaryStrokePx = secondaryTickStroke,
        haloPadPx = strokePx * 1.8f,
    )

    // Chevron-accented circular thumbstick knob
    if (knobRadius <= 0f) return
    drawCircle(
        color = knobColors.fill,
        radius = knobRadius,
        center = knobCenter,
    )
    drawCircle(
        color = knobColors.rimHalo,
        radius = knobRadius,
        center = knobCenter,
        style = knobHaloStroke,
    )
    drawCircle(
        color = knobColors.rim,
        radius = knobRadius,
        center = knobCenter,
        style = knobRingStroke,
    )

    // Upward chevron motif + center lock pip inside knob (zero Path allocations)
    val chevronHalfW = knobRadius * 0.36f
    val chevronApexY = knobCenter.y - knobRadius * 0.34f
    val chevronWingY = knobCenter.y + knobRadius * 0.04f
    val chevronStroke = strokePx * (if (isRunDetent || isPressed) 1.65f else 1.35f)
    val chevronHaloStroke = chevronStroke + strokePx * 1.6f
    val apex = Offset(knobCenter.x, chevronApexY)
    val leftWing = Offset(knobCenter.x - chevronHalfW, chevronWingY)
    val rightWing = Offset(knobCenter.x + chevronHalfW, chevronWingY)

    drawLine(
        color = knobColors.chevronHalo,
        start = leftWing,
        end = apex,
        strokeWidth = chevronHaloStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = knobColors.chevronHalo,
        start = apex,
        end = rightWing,
        strokeWidth = chevronHaloStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = knobColors.chevronAccent,
        start = leftWing,
        end = apex,
        strokeWidth = chevronStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = knobColors.chevronAccent,
        start = apex,
        end = rightWing,
        strokeWidth = chevronStroke,
        cap = StrokeCap.Round,
    )

    val pipCenter = Offset(knobCenter.x, knobCenter.y + knobRadius * 0.30f)
    val pipRadius = (knobRadius * 0.14f).coerceAtLeast(2f)
    drawCircle(
        color = knobColors.chevronHalo,
        radius = pipRadius + strokePx * 0.85f,
        center = pipCenter,
    )
    drawCircle(
        color = knobColors.chevronAccent,
        radius = pipRadius,
        center = pipCenter,
    )
}

/**
 * Draws the Stargate Command 7-chevron outer perimeter and active-slice chevron lock marker for
 * `WorldRadialPieMenu` around [outerRadius], keeping all strokes clear of slice labels.
 *
 * Accepts pre-`remember`ed [Stroke] instances so no per-frame allocations occur inside `Canvas`.
 */
fun DrawScope.drawStargateRadialPieChrome(
    center: Offset,
    outerRadius: Float,
    chevronColors: StargateRadialChevronColors,
    perimeterHaloStroke: Stroke,
    perimeterRimStroke: Stroke,
    activeSliceMidAngleDeg: Float? = null,
) {
    if (outerRadius <= 0f) return

    // Dual-ring outer gate-ring perimeter
    drawCircle(
        color = chevronColors.chevronHalo,
        radius = outerRadius,
        center = center,
        style = perimeterHaloStroke,
    )
    drawCircle(
        color = chevronColors.secondaryChevron,
        radius = outerRadius,
        center = center,
        style = perimeterRimStroke,
    )

    // 7 evenly spaced peripheral chevron ticks around outerRadius
    val tickHaloPadPx = 2.dp.toPx()
    drawStargatePeripheralChevronTicks(
        center = center,
        radius = outerRadius,
        innerOffsetPx = 4.dp.toPx(),
        outerOffsetPx = 4.dp.toPx(),
        primaryChevronColor = chevronColors.primaryChevron,
        secondaryChevronColor = chevronColors.secondaryChevron,
        haloColor = chevronColors.chevronHalo,
        primaryStrokePx = 2.5.dp.toPx(),
        secondaryStrokePx = 1.75.dp.toPx(),
        haloPadPx = tickHaloPadPx,
    )

    // Contrasting inward-pointing chevron lock accent on the active slice outer rim
    if (activeSliceMidAngleDeg != null) {
        val angleRad = activeSliceMidAngleDeg * PI / 180.0
        val radialX = cos(angleRad).toFloat()
        val radialY = sin(angleRad).toFloat()
        val tangentX = -radialY
        val tangentY = radialX

        val apexRadius = (outerRadius - 2.dp.toPx()).coerceAtLeast(4f)
        val wingRadius = outerRadius + 5.5.dp.toPx()
        val wingHalfSpan = 6.dp.toPx()

        val apex = Offset(
            x = center.x + radialX * apexRadius,
            y = center.y + radialY * apexRadius,
        )
        val wingBaseX = center.x + radialX * wingRadius
        val wingBaseY = center.y + radialY * wingRadius
        val leftWing = Offset(
            x = wingBaseX - tangentX * wingHalfSpan,
            y = wingBaseY - tangentY * wingHalfSpan,
        )
        val rightWing = Offset(
            x = wingBaseX + tangentX * wingHalfSpan,
            y = wingBaseY + tangentY * wingHalfSpan,
        )

        val lockStrokePx = 2.5.dp.toPx()
        val lockHaloStrokePx = lockStrokePx + 2.25.dp.toPx()
        drawLine(
            color = chevronColors.lockHalo,
            start = leftWing,
            end = apex,
            strokeWidth = lockHaloStrokePx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = chevronColors.lockHalo,
            start = apex,
            end = rightWing,
            strokeWidth = lockHaloStrokePx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = chevronColors.lockAccent,
            start = leftWing,
            end = apex,
            strokeWidth = lockStrokePx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = chevronColors.lockAccent,
            start = apex,
            end = rightWing,
            strokeWidth = lockStrokePx,
            cap = StrokeCap.Round,
        )
    }
}
