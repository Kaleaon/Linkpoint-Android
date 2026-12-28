package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.resolveJoystickIdleKnobFillColor
import app.linkpoint.viewer.ui.resolveStargateRadarTickColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Canonical 7-chevron count shared across Stargate Command radial HUD reticles. */
internal const val STARGATE_CHEVRON_COUNT: Int = 7

private const val STARGATE_ACTIVE_LOCK_ARC_SWEEP_DEG: Float = 26f
private const val STARGATE_ACTIVE_LOCK_HALF_ANGLE_DEG: Double = 7.0

/**
 * Pre-resolved immutable WCAG 2.2 AA contrast-verified color set for the Stargate Command
 * 7-chevron [app.linkpoint.viewer.ui.VirtualTouchJoystick] reticle.
 *
 * Cached via `remember` outside `Canvas` so zero objects are allocated per frame.
 */
@Immutable
internal data class StargateJoystickReticleColors(
    val baseFill: Color,
    val halo: Color,
    val outerBorder: Color,
    val runGuideRing: Color,
    val primaryChevron: Color,
    val secondaryChevron: Color,
    val knobFill: Color,
    val knobBorder: Color,
    val knobAccent: Color,
)

/**
 * Resolves [StargateJoystickReticleColors] by reusing [resolveStargateRadarTickColors] for the
 * opaque halo and 7 peripheral chevron ticks, and enforcing `>= 3.0:1` (standard) or `>= 4.5:1`
 * (high-contrast) contrast across idle, pressed, and run-detent states.
 */
internal fun resolveStargateJoystickReticleColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    baseFill: Color,
    preferredOuterBorder: Color,
    isPressed: Boolean,
    isRunDetent: Boolean,
    highContrast: Boolean = false,
): StargateJoystickReticleColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val primaryChevronSource = if (isRunDetent) colorScheme.tertiary else colorScheme.primary
    val secondaryChevronSource = if (isRunDetent) colorScheme.primary else colorScheme.secondary
    val tickColors = resolveStargateRadarTickColors(
        primary = primaryChevronSource,
        secondary = secondaryChevronSource,
        reticleHalo = extra.reticleHalo,
        highContrast = highContrast,
    )
    val opaqueHalo = tickColors.halo
    val outerBorder = ColorContrast.ensureMinContrast(
        fg = preferredOuterBorder.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val runGuideSource = if (isRunDetent) colorScheme.tertiary else extra.trackOutline
    val runGuideRing = ColorContrast.ensureMinContrast(
        fg = runGuideSource.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val knobFill = when {
        isRunDetent -> colorScheme.tertiaryContainer.copy(alpha = 1f)
        isPressed -> colorScheme.primaryContainer.copy(alpha = 1f)
        else -> resolveJoystickIdleKnobFillColor(colorScheme = colorScheme, look = look)
    }
    val preferredKnobBorder = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> colorScheme.primary
        else -> colorScheme.outline
    }
    val knobBorder = ColorContrast.ensureMinContrast(
        fg = preferredKnobBorder.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val preferredKnobAccent = when {
        isRunDetent -> colorScheme.tertiary
        isPressed -> colorScheme.primary
        else -> colorScheme.onSurfaceVariant
    }
    val knobBackgrounds = if (knobFill.alpha < 1f) {
        listOf(
            knobFill.copy(alpha = 1f),
            ColorContrast.compositeOver(knobFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(knobFill, ColorContrast.WHITE),
        )
    } else {
        listOf(knobFill)
    }
    val knobAccent = ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredKnobAccent.copy(alpha = 1f),
        backgrounds = knobBackgrounds,
        minRatio = chromeFloor,
    )
    return StargateJoystickReticleColors(
        baseFill = baseFill,
        halo = opaqueHalo,
        outerBorder = outerBorder,
        runGuideRing = runGuideRing,
        primaryChevron = tickColors.primaryTick,
        secondaryChevron = tickColors.secondaryTick,
        knobFill = knobFill,
        knobBorder = knobBorder,
        knobAccent = knobAccent,
    )
}

/**
 * Pre-resolved immutable WCAG 2.2 AA contrast-verified color set for the Stargate Command
 * 7-chevron [app.linkpoint.viewer.ui.WorldRadialPieMenuContent] outer perimeter and active-slice
 * chevron lock accent.
 *
 * Cached via `remember` outside `Canvas` so zero objects are allocated per frame.
 */
@Immutable
internal data class StargateRadialPieReticleColors(
    val halo: Color,
    val perimeterRing: Color,
    val primaryChevron: Color,
    val secondaryChevron: Color,
    val activeLockAccent: Color,
)

/**
 * Resolves [StargateRadialPieReticleColors] by reusing [resolveStargateRadarTickColors] for the
 * opaque halo and 7 peripheral chevron ticks, and enforcing `>= 3.0:1` (standard) or `>= 4.5:1`
 * (high-contrast) contrast for the perimeter ring and active-slice lock marker.
 */
internal fun resolveStargateRadialPieReticleColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    preferredPerimeterRing: Color = extra.trackOutline,
    highContrast: Boolean = false,
): StargateRadialPieReticleColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val tickColors = resolveStargateRadarTickColors(
        primary = colorScheme.primary,
        secondary = colorScheme.secondary,
        reticleHalo = extra.reticleHalo,
        highContrast = highContrast,
    )
    val opaqueHalo = tickColors.halo
    val perimeterRing = ColorContrast.ensureMinContrast(
        fg = preferredPerimeterRing.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    val activeLockAccent = ColorContrast.ensureMinContrast(
        fg = colorScheme.tertiary.copy(alpha = 1f),
        bg = opaqueHalo,
        minRatio = chromeFloor,
    )
    return StargateRadialPieReticleColors(
        halo = opaqueHalo,
        perimeterRing = perimeterRing,
        primaryChevron = tickColors.primaryTick,
        secondaryChevron = tickColors.secondaryTick,
        activeLockAccent = activeLockAccent,
    )
}

/**
 * Draws the shared 7-chevron Stargate Command peripheral reticle around [center] at [radius],
 * starting at 12 o'clock (`-90°`) with an emphasized primary top chevron (`i == 0`) and opaque
 * contrasting halos behind every tick. Allocates zero objects per frame inside `Canvas`.
 */
internal fun DrawScope.drawStargatePeripheralChevrons(
    center: Offset,
    radius: Float,
    primaryChevronColor: Color,
    secondaryChevronColor: Color,
    haloColor: Color,
    innerOffsetPx: Float = 6.dp.toPx(),
    outerOffsetPx: Float = 4.dp.toPx(),
    primaryStrokePx: Float = 2.5.dp.toPx(),
    secondaryStrokePx: Float = 1.75.dp.toPx(),
    tickHaloPadPx: Float = 2.dp.toPx(),
) {
    if (radius <= 0f) return
    val tickInner = (radius - innerOffsetPx).coerceAtLeast(4f)
    val tickOuter = radius + outerOffsetPx
    val stepDeg = 360.0 / STARGATE_CHEVRON_COUNT

    for (i in 0 until STARGATE_CHEVRON_COUNT) {
        val angleRad = (-90.0 + i * stepDeg) * PI / 180.0
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val tickStart = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
        val tickEnd = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
        val isPrimary = i == 0
        val tickStrokePx = if (isPrimary) primaryStrokePx else secondaryStrokePx
        drawLine(
            color = haloColor,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx + tickHaloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = if (isPrimary) primaryChevronColor else secondaryChevronColor,
            start = tickStart,
            end = tickEnd,
            strokeWidth = tickStrokePx,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * Draws the Stargate Command 7-chevron gate-ring reticle for `VirtualTouchJoystick`:
 * - High-opacity circular base fill
 * - Dual-ring outer gate perimeter border with opaque contrasting halo
 * - Run-threshold guide ring with opaque contrasting halo
 * - 7 evenly spaced peripheral chevron ticks (top primary chevron emphasized on press/run detent)
 * - Circular thumbstick knob with halo, border, and crisp chevron accent
 *
 * Accepts pre-`remember`ed [Stroke] instances so zero per-frame allocations occur inside `Canvas`.
 */
internal fun DrawScope.drawStargateJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    colors: StargateJoystickReticleColors,
    isPressed: Boolean,
    isRunDetent: Boolean,
    outerHaloStroke: Stroke,
    outerBorderStroke: Stroke,
    runGuideHaloStroke: Stroke,
    runGuideStroke: Stroke,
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

    // Dual-ring outer gate perimeter halo + border
    drawCircle(
        color = colors.halo,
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

    // Inner run-threshold guide ring with opaque halo
    if (runRingRadius > 0f) {
        drawCircle(
            color = colors.halo,
            radius = runRingRadius,
            center = center,
            style = runGuideHaloStroke,
        )
        drawCircle(
            color = colors.runGuideRing,
            radius = runRingRadius,
            center = center,
            style = runGuideStroke,
        )
    }

    // 7 peripheral chevron ticks around the gate ring
    val primaryTickStroke = when {
        isRunDetent -> strokePx * 2.5f
        isPressed -> strokePx * 2.2f
        else -> strokePx * 1.9f
    }
    val secondaryTickStroke = strokePx * 1.4f
    val tickHaloPad = strokePx * 1.8f
    drawStargatePeripheralChevrons(
        center = center,
        radius = outerRadius,
        primaryChevronColor = colors.primaryChevron,
        secondaryChevronColor = colors.secondaryChevron,
        haloColor = colors.halo,
        innerOffsetPx = (outerRadius * 0.14f).coerceAtLeast(strokePx * 3.0f),
        outerOffsetPx = (outerRadius * 0.06f).coerceAtLeast(strokePx * 1.6f),
        primaryStrokePx = primaryTickStroke,
        secondaryStrokePx = secondaryTickStroke,
        tickHaloPadPx = tickHaloPad,
    )

    // Chevron-accented circular thumbstick knob
    if (knobRadius <= 0f) return
    drawCircle(
        color = colors.knobFill,
        radius = knobRadius,
        center = knobCenter,
    )
    drawCircle(
        color = colors.halo,
        radius = knobRadius,
        center = knobCenter,
        style = knobHaloStroke,
    )
    drawCircle(
        color = colors.knobBorder,
        radius = knobRadius,
        center = knobCenter,
        style = knobRingStroke,
    )

    // Upward Stargate chevron accent + center lock pip inside the knob (zero Path allocations)
    val chevronArmX = knobRadius * 0.38f
    val chevronBaseY = knobRadius * 0.16f
    val chevronApexY = knobRadius * 0.28f
    val chevronStroke = if (isRunDetent || isPressed) strokePx * 1.6f else strokePx * 1.3f
    val apex = Offset(knobCenter.x, knobCenter.y - chevronApexY)
    val leftFoot = Offset(knobCenter.x - chevronArmX, knobCenter.y + chevronBaseY)
    val rightFoot = Offset(knobCenter.x + chevronArmX, knobCenter.y + chevronBaseY)
    drawLine(
        color = colors.knobAccent,
        start = leftFoot,
        end = apex,
        strokeWidth = chevronStroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = colors.knobAccent,
        start = apex,
        end = rightFoot,
        strokeWidth = chevronStroke,
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = colors.knobAccent,
        radius = (knobRadius * 0.13f).coerceAtLeast(2f),
        center = Offset(knobCenter.x, knobCenter.y + knobRadius * 0.26f),
    )
}

/**
 * Draws the Stargate Command 7-chevron outer perimeter around [outerRadius] for
 * `WorldRadialPieMenuContent`, plus a contrasting chevron lock accent on the outer edge of the
 * active slice when [activeSliceMidAngleDeg] is non-null.
 *
 * Accepts pre-`remember`ed [Stroke] instances so zero per-frame allocations occur inside `Canvas`.
 */
internal fun DrawScope.drawStargateRadialPiePerimeter(
    center: Offset,
    outerRadius: Float,
    colors: StargateRadialPieReticleColors,
    activeSliceMidAngleDeg: Float?,
    perimeterHaloStroke: Stroke,
    perimeterRingStroke: Stroke,
    activeLockHaloStroke: Stroke,
    activeLockStroke: Stroke,
) {
    if (outerRadius <= 0f) return

    // Dual-ring outer gate perimeter halo + ring
    drawCircle(
        color = colors.halo,
        radius = outerRadius,
        center = center,
        style = perimeterHaloStroke,
    )
    drawCircle(
        color = colors.perimeterRing,
        radius = outerRadius,
        center = center,
        style = perimeterRingStroke,
    )

    // 7 peripheral chevron ticks matching SoundRadarOverlay / PeopleRadarPlotCanvas
    drawStargatePeripheralChevrons(
        center = center,
        radius = outerRadius,
        primaryChevronColor = colors.primaryChevron,
        secondaryChevronColor = colors.secondaryChevron,
        haloColor = colors.halo,
    )

    // Contrasting chevron lock accent on the outer rim of the active slice (clear of slice labels)
    if (activeSliceMidAngleDeg != null) {
        val arcTopLeft = Offset(center.x - outerRadius, center.y - outerRadius)
        val arcSize = Size(outerRadius * 2f, outerRadius * 2f)
        val arcStart = activeSliceMidAngleDeg - STARGATE_ACTIVE_LOCK_ARC_SWEEP_DEG * 0.5f
        drawArc(
            color = colors.halo,
            startAngle = arcStart,
            sweepAngle = STARGATE_ACTIVE_LOCK_ARC_SWEEP_DEG,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = activeLockHaloStroke,
        )
        drawArc(
            color = colors.activeLockAccent,
            startAngle = arcStart,
            sweepAngle = STARGATE_ACTIVE_LOCK_ARC_SWEEP_DEG,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = activeLockStroke,
        )

        // Inward-pointing V-chevron lock marker straddling the outer rim at activeSliceMidAngleDeg
        val midRad = activeSliceMidAngleDeg * PI / 180.0
        val leftRad = (activeSliceMidAngleDeg - STARGATE_ACTIVE_LOCK_HALF_ANGLE_DEG) * PI / 180.0
        val rightRad = (activeSliceMidAngleDeg + STARGATE_ACTIVE_LOCK_HALF_ANGLE_DEG) * PI / 180.0
        val tipRadius = (outerRadius - 2.dp.toPx()).coerceAtLeast(4f)
        val wingRadius = outerRadius + 5.dp.toPx()
        val tip = Offset(
            x = center.x + cos(midRad).toFloat() * tipRadius,
            y = center.y + sin(midRad).toFloat() * tipRadius,
        )
        val leftWing = Offset(
            x = center.x + cos(leftRad).toFloat() * wingRadius,
            y = center.y + sin(leftRad).toFloat() * wingRadius,
        )
        val rightWing = Offset(
            x = center.x + cos(rightRad).toFloat() * wingRadius,
            y = center.y + sin(rightRad).toFloat() * wingRadius,
        )
        val lockStrokePx = 2.5.dp.toPx()
        val lockHaloPadPx = 2.25.dp.toPx()
        drawLine(
            color = colors.halo,
            start = leftWing,
            end = tip,
            strokeWidth = lockStrokePx + lockHaloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = colors.halo,
            start = tip,
            end = rightWing,
            strokeWidth = lockStrokePx + lockHaloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = colors.activeLockAccent,
            start = leftWing,
            end = tip,
            strokeWidth = lockStrokePx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = colors.activeLockAccent,
            start = tip,
            end = rightWing,
            strokeWidth = lockStrokePx,
            cap = StrokeCap.Round,
        )
    }
}
