package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CYBERPUNK_CHAMFER_CUT_SIZE
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.resolveChamferCutSize

/**
 * WCAG 2.2 AA contrast-verified color set for Stargate Command tactical framing,
 * chevron telemetry accents, and divider rules across both light and dark palettes.
 */
@Immutable
data class StargateTacticalColors(
    val border: Color,
    val chevronActive: Color,
    val chevronIdle: Color,
    val chevronUnengaged: Color,
    val divider: Color,
    val labelColor: Color,
)

/**
 * Computes WCAG 2.2 AA contrast-safe colors for Stargate Command tactical borders,
 * chevron telemetry accents (>= 3.0:1 non-text contrast), and tactical labels (>= 4.5:1 text contrast)
 * against [surfaceBackground].
 */
fun stargateTacticalColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean = false,
): StargateTacticalColors {
    val contrastBackgrounds = when {
        surfaceBackground == Color.Transparent -> listOf(colorScheme.surface.copy(alpha = 1f))

        surfaceBackground.alpha < 1f -> listOf(
            surfaceBackground.copy(alpha = 1f),
            ColorContrast.compositeOver(
                foreground = surfaceBackground,
                background = colorScheme.surface,
            ),
        )

        else -> listOf(surfaceBackground.copy(alpha = 1f))
    }
    val bg = contrastBackgrounds.last()
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    val border = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val chevronActive = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val chevronIdle = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.secondary,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val chevronUnengaged = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outlineVariant,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val divider = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val labelColor = ColorContrast.bestOnColor(
        container = bg,
        preferred = accentColor,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return StargateTacticalColors(
        border = border,
        chevronActive = chevronActive,
        chevronIdle = chevronIdle,
        chevronUnengaged = chevronUnengaged,
        divider = divider,
        labelColor = labelColor,
    )
}

/**
 * Contrast-verified top bracket, bottom bracket, and top-edge chevron notch colors for
 * [stargateTacticalFrame] when a surface has a distinct top header/titlebar background.
 */
@Immutable
data class StargateTacticalFrameColors(
    val topBorderColor: Color,
    val bottomBorderColor: Color,
    val chevronColor: Color,
)

/**
 * Resolves WCAG 2.2 AA (`>= 3.0:1`) colors for [stargateTacticalFrame], contrasting top brackets
 * and chevron notches against [topSurfaceColor] (when provided) and bottom brackets against
 * [containerColor].
 */
fun resolveStargateTacticalFrameColors(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    topSurfaceColor: Color? = null,
    highContrast: Boolean = false,
): StargateTacticalFrameColors {
    val bottomColors = stargateTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = containerColor,
        highContrast = highContrast,
    )
    if (topSurfaceColor == null) {
        return StargateTacticalFrameColors(
            topBorderColor = bottomColors.border,
            bottomBorderColor = bottomColors.border,
            chevronColor = bottomColors.chevronActive,
        )
    }
    val opaqueTopBg = if (topSurfaceColor.alpha < 1f) {
        ColorContrast.compositeOver(
            foreground = topSurfaceColor,
            background = containerColor.copy(alpha = 1f),
        )
    } else {
        topSurfaceColor
    }
    val topColors = stargateTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = opaqueTopBg,
        highContrast = highContrast,
    )
    return StargateTacticalFrameColors(
        topBorderColor = topColors.border,
        bottomBorderColor = bottomColors.border,
        chevronColor = topColors.chevronActive,
    )
}

/**
 * WCAG 2.2 AA contrast-verified color set for Cyberpunk tactical corner ticks,
 * wireframe accents, segmented telemetry bars, dividers, and labels.
 */
@Immutable
data class CyberpunkTacticalColors(
    val border: Color,
    val tick: Color,
    val telemetryActive: Color,
    val telemetryIdle: Color,
    val divider: Color,
    val labelColor: Color,
)

/**
 * Computes WCAG 2.2 AA contrast-safe colors for Cyberpunk tactical borders,
 * corner ticks, telemetry bars, dividers (>= 3.0:1 non-text contrast), and tactical
 * labels (>= 4.5:1 text contrast) against [surfaceBackground].
 */
fun cyberpunkTacticalColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean = false,
): CyberpunkTacticalColors {
    val fallbackSurface = colorScheme.surface.copy(alpha = 1f)
    val contrastBackgrounds = when {
        surfaceBackground == Color.Unspecified ||
            surfaceBackground == Color.Transparent ||
            surfaceBackground.alpha <= 0f -> listOf(fallbackSurface)

        surfaceBackground.alpha < 1f -> listOf(
            surfaceBackground.copy(alpha = 1f),
            ColorContrast.compositeOver(
                foreground = surfaceBackground,
                background = fallbackSurface,
            ),
        )

        else -> listOf(surfaceBackground.copy(alpha = 1f))
    }
    val bg = contrastBackgrounds.last()
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val textFloor = ColorContrast.textFloor(highContrast)
    val border = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val tick = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val telemetryActive = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val telemetryIdle = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.secondary,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val divider = ColorContrast.ensureMinContrastAgainstAll(
        fg = accentColor,
        backgrounds = contrastBackgrounds,
        minRatio = chromeFloor,
    )
    val labelColor = ColorContrast.bestOnColor(
        container = bg,
        preferred = accentColor,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    return CyberpunkTacticalColors(
        border = border,
        tick = tick,
        telemetryActive = telemetryActive,
        telemetryIdle = telemetryIdle,
        divider = divider,
        labelColor = labelColor,
    )
}

/**
 * Contrast-verified top corner tick, bottom corner tick, and top-edge wireframe tick colors for
 * [cyberpunkTacticalFrame] when a surface has a distinct top header/titlebar background.
 */
@Immutable
data class CyberpunkTacticalFrameColors(
    val topBorderColor: Color,
    val bottomBorderColor: Color,
    val tickColor: Color,
)

/**
 * Resolves WCAG 2.2 AA (`>= 3.0:1`, or `>= 4.5:1` in High Contrast) colors for
 * [cyberpunkTacticalFrame], contrasting top corner ticks and top-edge wireframe ticks against
 * [topSurfaceColor] (when provided, composited over the resolved opaque container color when
 * translucent) and bottom corner ticks against [containerColor].
 */
fun resolveCyberpunkTacticalFrameColors(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    topSurfaceColor: Color? = null,
    highContrast: Boolean = false,
): CyberpunkTacticalFrameColors {
    val bottomColors = cyberpunkTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = containerColor,
        highContrast = highContrast,
    )
    if (topSurfaceColor == null || topSurfaceColor == Color.Unspecified) {
        return CyberpunkTacticalFrameColors(
            topBorderColor = bottomColors.border,
            bottomBorderColor = bottomColors.border,
            tickColor = bottomColors.tick,
        )
    }
    val fallbackSurface = colorScheme.surface.copy(alpha = 1f)
    val resolvedOpaqueContainer = when {
        containerColor == Color.Unspecified ||
            containerColor == Color.Transparent ||
            containerColor.alpha <= 0f -> fallbackSurface

        containerColor.alpha < 1f -> ColorContrast.compositeOver(
            foreground = containerColor,
            background = fallbackSurface,
        )

        else -> containerColor.copy(alpha = 1f)
    }
    val opaqueTopBg = when {
        topSurfaceColor == Color.Transparent || topSurfaceColor.alpha <= 0f -> resolvedOpaqueContainer

        topSurfaceColor.alpha < 1f -> ColorContrast.compositeOver(
            foreground = topSurfaceColor,
            background = resolvedOpaqueContainer,
        )

        else -> topSurfaceColor.copy(alpha = 1f)
    }
    val topColors = cyberpunkTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = opaqueTopBg,
        highContrast = highContrast,
    )
    return CyberpunkTacticalFrameColors(
        topBorderColor = topColors.border,
        bottomBorderColor = bottomColors.border,
        tickColor = topColors.tick,
    )
}

/**
 * Draws crisp Cyberpunk chamfered neon corner ticks and optional top-edge wireframe accent
 * ticks around a HUD surface, cockpit container, or profile card without altering layout bounds.
 */
fun Modifier.cyberpunkTacticalFrame(
    borderColor: Color,
    tickColor: Color = borderColor,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    showTopEdgeTicks: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    topBorderColor: Color = borderColor,
): Modifier = cyberpunkCornerTicks(
    color = borderColor,
    cutSize = cutSize,
    armLength = armLength,
    strokeWidth = strokeWidth,
    topColor = topBorderColor,
    cornerRadii = cornerRadii,
).drawWithCache {
    onDrawWithContent {
        drawContent()
        if (!showTopEdgeTicks) return@onDrawWithContent
        val w = size.width
        val h = size.height
        if (w < 64.dp.toPx() || h < 20.dp.toPx()) return@onDrawWithContent

        val sw = strokeWidth.toPx().coerceAtLeast(1f)
        val half = sw / 2f
        val tickW = 8.dp.toPx()
        val tickGap = 4.dp.toPx()
        val tickCount = 3
        val totalW = tickW * tickCount + tickGap * (tickCount - 1)
        val startX = (w - totalW) * 0.5f
        val dropH = 2.dp.toPx()
        for (i in 0 until tickCount) {
            val left = startX + i * (tickW + tickGap)
            val right = left + tickW
            drawLine(
                color = tickColor,
                start = Offset(left, half),
                end = Offset(right, half),
                strokeWidth = sw,
                cap = StrokeCap.Square,
            )
            if (i == 1) {
                val dropY = half + dropH
                drawLine(
                    color = tickColor,
                    start = Offset(left, half),
                    end = Offset(left, dropY),
                    strokeWidth = sw,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = tickColor,
                    start = Offset(right, half),
                    end = Offset(right, dropY),
                    strokeWidth = sw,
                    cap = StrokeCap.Square,
                )
            }
        }
    }
}

/**
 * Convenience overload of [cyberpunkTacticalFrame] that resolves WCAG 2.2 AA tactical border and
 * wireframe tick colors against [containerColor] (and optionally [topSurfaceColor] for top corner
 * ticks and top-edge wireframe ticks) via [resolveCyberpunkTacticalFrameColors].
 */
fun Modifier.cyberpunkTacticalFrameForSurface(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    showTopEdgeTicks: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    highContrast: Boolean = false,
    topSurfaceColor: Color? = null,
): Modifier {
    val frameColors = resolveCyberpunkTacticalFrameColors(
        accentColor = accentColor,
        containerColor = containerColor,
        colorScheme = colorScheme,
        topSurfaceColor = topSurfaceColor,
        highContrast = highContrast,
    )
    return cyberpunkTacticalFrame(
        borderColor = frameColors.bottomBorderColor,
        tickColor = frameColors.tickColor,
        cutSize = cutSize,
        armLength = armLength,
        strokeWidth = strokeWidth,
        showTopEdgeTicks = showTopEdgeTicks,
        cornerRadii = cornerRadii,
        topBorderColor = frameColors.topBorderColor,
    )
}

/**
 * Maps a normalized `[0f, 1f]` telemetry ratio to `[0, segmentCount]` active Cyberpunk segments.
 */
fun resolveCyberpunkTelemetrySegments(
    fraction: Float,
    segmentCount: Int = 8,
): Int {
    if (segmentCount <= 0 || !fraction.isFinite() || fraction <= 0f) return 0
    return kotlin.math.round(fraction.coerceIn(0f, 1f) * segmentCount).toInt().coerceIn(0, segmentCount)
}

/**
 * Maps live frame rate against [targetFps] to a normalized `[0f, 1f]` Cyberpunk telemetry ratio.
 * Unmeasured FPS (`<= 0`) returns `0f`.
 */
fun resolveCyberpunkFpsRatio(
    fps: Int,
    targetFps: Int,
): Float {
    if (fps <= 0) return 0f
    val safeTarget = targetFps.coerceAtLeast(1)
    return (fps.toFloat() / safeTarget.toFloat()).coerceIn(0f, 1f)
}

/**
 * Compact Cyberpunk segmented neon telemetry bar for header and HUD surfaces.
 * Uses [cyberpunkTacticalColors] so active and idle segments satisfy WCAG 2.2 AA non-text
 * contrast (`>= 3.0:1`), respects RTL direction, and renders statically without non-essential motion.
 */
@Composable
fun CyberpunkTelemetryHeaderRule(
    modifier: Modifier = Modifier,
    activeIndex: Int? = null,
    fillFraction: Float? = null,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val tactical = cyberpunkTacticalColors(
        colorScheme = cs,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
    Canvas(modifier = modifier.clipToBounds()) {
        if (segmentCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val capWidth = 2.dp.toPx()
        val gap = 3.dp.toPx()
        // Terminal neon end-caps
        drawRect(
            color = tactical.tick,
            topLeft = Offset.Zero,
            size = Size(capWidth, size.height),
        )
        drawRect(
            color = tactical.tick,
            topLeft = Offset(size.width - capWidth, 0f),
            size = Size(capWidth, size.height),
        )
        val innerStart = capWidth + gap
        val innerWidth = (size.width - (capWidth + gap) * 2f).coerceAtLeast(0f)
        if (innerWidth <= 0f) return@Canvas

        val segments = resolveStargateChevronSegments(
            totalWidth = innerWidth,
            count = segmentCount,
            preferredGapPx = gap,
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas

        val filledSegments = fillFraction?.let {
            resolveCyberpunkTelemetrySegments(fraction = it, segmentCount = segmentCount)
        }
        val clampedActive = activeIndex?.let { ((it % segmentCount) + segmentCount) % segmentCount }
        val idleHeight = (size.height * 0.5f).coerceAtLeast(1.5f)
        val idleTop = (size.height - idleHeight) * 0.5f

        for (segment in segments) {
            val i = segment.logicalIndex
            val isActive = when {
                filledSegments != null -> i < filledSegments
                clampedActive != null -> i == clampedActive
                else -> i == 0
            }
            drawRect(
                color = if (isActive) tactical.telemetryActive else tactical.telemetryIdle,
                topLeft = Offset(innerStart + segment.left, if (isActive) 0f else idleTop),
                size = Size(segment.width, if (isActive) size.height else idleHeight),
            )
        }
    }
}

/**
 * Static, RTL-safe Stargate Command tactical chevron footer divider for modal dialogs.
 * Draws symmetric horizontal tactical arms with angled terminal caps and a centered
 * trapezoidal chevron notch accent using [stargateTacticalColors] so all elements meet
 * WCAG 2.2 AA non-text contrast (`>= 3.0:1` standard, `>= 4.5:1` high contrast).
 */
@Composable
fun StargateTacticalFooterRule(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    highContrast: Boolean = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast,
) {
    val cs = MaterialTheme.colorScheme
    val tactical = stargateTacticalColors(
        colorScheme = cs,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
    val chevronPath = remember { Path() }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clipToBounds(),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas

        val strokeWidth = 1.5.dp.toPx().coerceAtLeast(1f)
        val half = strokeWidth * 0.5f
        val centerY = h * 0.5f
        val capRun = 4.dp.toPx().coerceAtMost(w * 0.08f)
        val armStart = half + capRun
        val armEnd = (w - half - capRun).coerceAtLeast(armStart)

        // Symmetric angled terminal caps at left and right ends
        drawLine(
            color = tactical.divider,
            start = Offset(half, h - half),
            end = Offset(armStart, centerY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Square,
        )
        drawLine(
            color = tactical.divider,
            start = Offset(armEnd, centerY),
            end = Offset(w - half, h - half),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Square,
        )

        if (w >= 64.dp.toPx()) {
            val chevronTopW = 12.dp.toPx()
            val chevronTipInset = 3.dp.toPx()
            val chevronH = (h * 0.65f).coerceAtLeast(3.dp.toPx())
            val chevronTop = (h - chevronH) * 0.5f
            val chevronBottom = chevronTop + chevronH
            val centerX = w * 0.5f
            val chevronLeft = centerX - chevronTopW * 0.5f
            val chevronRight = centerX + chevronTopW * 0.5f
            val armGap = 6.dp.toPx()

            val leftArmEnd = (chevronLeft - armGap).coerceAtLeast(armStart)
            val rightArmStart = (chevronRight + armGap).coerceAtMost(armEnd)

            // Left and right horizontal tactical arms
            if (leftArmEnd > armStart) {
                drawLine(
                    color = tactical.divider,
                    start = Offset(armStart, centerY),
                    end = Offset(leftArmEnd, centerY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Square,
                )
            }
            if (armEnd > rightArmStart) {
                drawLine(
                    color = tactical.divider,
                    start = Offset(rightArmStart, centerY),
                    end = Offset(armEnd, centerY),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Square,
                )
            }

            // Centered chevron notch accent
            chevronPath.rewind()
            chevronPath.moveTo(chevronLeft, chevronTop)
            chevronPath.lineTo(chevronRight, chevronTop)
            chevronPath.lineTo(chevronRight - chevronTipInset, chevronBottom)
            chevronPath.lineTo(chevronLeft + chevronTipInset, chevronBottom)
            chevronPath.close()
            drawPath(path = chevronPath, color = tactical.chevronActive)
        } else {
            drawLine(
                color = tactical.divider,
                start = Offset(armStart, centerY),
                end = Offset(armEnd, centerY),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Square,
            )
        }
    }
}

data class ResolvedStargateCornerChamfers(
    val topLeftPx: Float,
    val topRightPx: Float,
    val bottomLeftPx: Float,
    val bottomRightPx: Float,
)

fun resolveStargateCornerChamfers(
    chamferSize: Dp,
    cornerRadii: SurfaceCornerRadii?,
    layoutDirection: LayoutDirection,
    widthPx: Float,
    heightPx: Float,
    density: Density,
): ResolvedStargateCornerChamfers {
    if (widthPx <= 0f || heightPx <= 0f) {
        return ResolvedStargateCornerChamfers(0f, 0f, 0f, 0f)
    }
    val effectiveRadii = cornerRadii ?: SurfaceCornerRadii.all(chamferSize)
    val maxChamfer = minOf(widthPx, heightPx) * 0.25f
    fun Dp.toClampedChamferPx(): Float {
        if (this <= 0.dp) return 0f
        return with(density) { toPx() }.coerceIn(0f, maxChamfer)
    }
    return ResolvedStargateCornerChamfers(
        topLeftPx = effectiveRadii.topLeft(layoutDirection).toClampedChamferPx(),
        topRightPx = effectiveRadii.topRight(layoutDirection).toClampedChamferPx(),
        bottomLeftPx = effectiveRadii.bottomLeft(layoutDirection).toClampedChamferPx(),
        bottomRightPx = effectiveRadii.bottomRight(layoutDirection).toClampedChamferPx(),
    )
}

/**
 * Draws crisp Stargate Command chamfered tactical corner brackets and optional top-edge
 * chevron telemetry notches around a HUD surface, drawer, chat bar, or split-pane control
 * without altering layout bounds.
 */
fun Modifier.stargateTacticalFrame(
    borderColor: Color,
    chevronColor: Color = borderColor,
    chamferSize: Dp = 7.dp,
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    topBorderColor: Color = borderColor,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithCache {
    val notchPath = Path()
    onDrawWithContent {
        drawContent()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@onDrawWithContent

        val sw = strokeWidth.toPx().coerceAtLeast(1f)
        val half = sw / 2f
        val chamfers = resolveStargateCornerChamfers(
            chamferSize = chamferSize,
            cornerRadii = cornerRadii,
            layoutDirection = layoutDirection,
            widthPx = w,
            heightPx = h,
            density = this,
        )
        val maxArm = minOf(w, h) * 0.35f

        // Top-left chamfered corner bracket
        if (chamfers.topLeftPx > 0f) {
            val chamfer = chamfers.topLeftPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(topBorderColor, Offset(half, half + chamfer), Offset(half + chamfer, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(half + chamfer, half), Offset(half + chamfer + arm, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(half, half + chamfer), Offset(half, half + chamfer + arm), sw, StrokeCap.Square)
        }

        // Top-right chamfered corner bracket
        if (chamfers.topRightPx > 0f) {
            val chamfer = chamfers.topRightPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(topBorderColor, Offset(w - half - chamfer, half), Offset(w - half, half + chamfer), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(w - half - chamfer - arm, half), Offset(w - half - chamfer, half), sw, StrokeCap.Square)
            drawLine(topBorderColor, Offset(w - half, half + chamfer), Offset(w - half, half + chamfer + arm), sw, StrokeCap.Square)
        }

        // Bottom-left chamfered corner bracket
        if (chamfers.bottomLeftPx > 0f) {
            val chamfer = chamfers.bottomLeftPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(borderColor, Offset(half, h - half - chamfer), Offset(half + chamfer, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(half + chamfer, h - half), Offset(half + chamfer + arm, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(half, h - half - chamfer - arm), Offset(half, h - half - chamfer), sw, StrokeCap.Square)
        }

        // Bottom-right chamfered corner bracket
        if (chamfers.bottomRightPx > 0f) {
            val chamfer = chamfers.bottomRightPx
            val arm = (chamfer * 1.4f).coerceAtMost(maxArm)
            drawLine(borderColor, Offset(w - half - chamfer, h - half), Offset(w - half, h - half - chamfer), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(w - half - chamfer - arm, h - half), Offset(w - half - chamfer, h - half), sw, StrokeCap.Square)
            drawLine(borderColor, Offset(w - half, h - half - chamfer - arm), Offset(w - half, h - half - chamfer), sw, StrokeCap.Square)
        }

        // Subtle top-center chevron notch accents when the surface is wide enough
        if (showChevronNotches && w >= 64.dp.toPx() && h >= 20.dp.toPx()) {
            val notchW = 8.dp.toPx()
            val notchH = 2.5.dp.toPx()
            val notchGap = 4.dp.toPx()
            val totalNotchW = notchW * 3f + notchGap * 2f
            val startX = (w - totalNotchW) * 0.5f
            val tip = 2.dp.toPx()
            val notchTop = sw
            for (i in 0 until 3) {
                val left = startX + i * (notchW + notchGap)
                notchPath.rewind()
                notchPath.moveTo(left, notchTop)
                notchPath.lineTo(left + notchW, notchTop)
                notchPath.lineTo(left + notchW - tip, notchTop + notchH)
                notchPath.lineTo(left + tip, notchTop + notchH)
                notchPath.close()
                val alpha = if (i == 1) 1f else 0.72f
                drawPath(path = notchPath, color = chevronColor.copy(alpha = alpha))
            }
        }
    }
}

/**
 * Convenience overload of [stargateTacticalFrame] that resolves WCAG 2.2 AA tactical border and
 * chevron colors against [containerColor] (and optionally [topSurfaceColor] for top brackets and
 * chevron notches) via [resolveStargateTacticalFrameColors].
 */
fun Modifier.stargateTacticalFrameForSurface(
    accentColor: Color,
    containerColor: Color,
    colorScheme: ColorScheme,
    chamferSize: Dp = 8.dp,
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    topSurfaceColor: Color? = null,
    cornerRadii: SurfaceCornerRadii? = null,
    highContrast: Boolean = false,
): Modifier {
    val frameColors = resolveStargateTacticalFrameColors(
        accentColor = accentColor,
        containerColor = containerColor,
        colorScheme = colorScheme,
        topSurfaceColor = topSurfaceColor,
        highContrast = highContrast,
    )
    return stargateTacticalFrame(
        borderColor = frameColors.bottomBorderColor,
        chevronColor = frameColors.chevronColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        topBorderColor = frameColors.topBorderColor,
        cornerRadii = cornerRadii,
    )
}

/**
 * Resolved shared chrome corner-frame dispatch, tactical colors (when Stargate or Cyberpunk is
 * active), and outer `Surface` border policy for persistent bars, dropdowns, and transient
 * snackbars.
 */
@Immutable
data class ChromeSurfaceFramingSpec(
    val surfaceCornerFrame: SurfaceCornerFrame,
    val frameOwnsOuterBorder: Boolean,
    val surfaceBorder: BorderStroke?,
    val stargateTacticalColors: StargateTacticalColors?,
    val chamferSize: Dp,
    val strokeWidth: Dp,
    val showChevronNotches: Boolean,
    val cyberpunkTacticalColors: CyberpunkTacticalColors? = null,
    val showTopEdgeTicks: Boolean = showChevronNotches,
) {
    val isTacticalFrame: Boolean
        get() = surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME ||
            surfaceCornerFrame == SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS

    val dividerColor: Color?
        get() = stargateTacticalColors?.divider ?: cyberpunkTacticalColors?.divider
}

/**
 * Resolves shared chrome corner framing, outer `Surface` border suppression via
 * [resolveChromeSurfaceBorder] (using [LookResolver.toolPanelChromeFor] `frameOwnsOuterBorder` so
 * both [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME] and [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME]
 * suppress colliding flat borders while [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS] preserves its
 * fallback border), and WCAG 2.2 AA tactical colors when Stargate or Cyberpunk is active.
 */
fun resolveChromeSurfaceFramingSpec(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    border: BorderStroke? = null,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    highContrast: Boolean,
): ChromeSurfaceFramingSpec {
    val chrome = LookResolver.toolPanelChromeFor(pack)
    val surfaceCornerFrame = chrome.surfaceCornerFrame
    val resolvedBorder = resolveChromeSurfaceBorder(
        pack = pack,
        border = border,
        glassEnabled = false,
        highContrast = highContrast,
    )
    val stargateTacticalColors = if (surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME) {
        stargateTacticalColors(
            colorScheme = colorScheme,
            accentColor = accentColor,
            surfaceBackground = containerColor,
        )
    } else {
        null
    }
    val cyberpunkTacticalColors = if (surfaceCornerFrame == SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS) {
        cyberpunkTacticalColors(
            colorScheme = colorScheme,
            accentColor = accentColor,
            surfaceBackground = containerColor,
            highContrast = highContrast,
        )
    } else {
        null
    }
    return ChromeSurfaceFramingSpec(
        surfaceCornerFrame = surfaceCornerFrame,
        frameOwnsOuterBorder = chrome.frameOwnsOuterBorder,
        surfaceBorder = resolvedBorder,
        stargateTacticalColors = stargateTacticalColors,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        cyberpunkTacticalColors = cyberpunkTacticalColors,
        showTopEdgeTicks = showTopEdgeTicks,
    )
}

/**
 * Exhaustively applies the active [SurfaceCornerFrame] ornament for shared chrome surfaces
 * (dropdown menus, chat composer, parcel audio bar, and snackbars) with no silent `else`
 * fallthrough.
 */
fun Modifier.chromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    artDecoMetallicStyle: ArtDecoMetallicStyle? = null,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    topSurfaceColor: Color? = null,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    cornerRadii: SurfaceCornerRadii? = null,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
    includePipBoyBrackets: Boolean = false,
    includeCyberpunkCornerTicks: Boolean = false,
    artDecoDrawOuterPerimeter: Boolean = true,
    highContrast: Boolean = false,
): Modifier = when (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame) {
    SurfaceCornerFrame.NONE -> this

    SurfaceCornerFrame.PIP_BOY_BRACKETS -> if (includePipBoyBrackets) {
        pipBoyCornerBrackets(
            color = resolvePipBoyTacticalAccentColor(
                accentColor = accentColor,
                surfaceBackground = containerColor,
                highContrast = highContrast,
            ),
        )
    } else {
        this
    }

    SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> stargateTacticalFrameForSurface(
        accentColor = accentColor,
        containerColor = containerColor,
        colorScheme = colorScheme,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        topSurfaceColor = topSurfaceColor,
        cornerRadii = if (cornerRadii != null || cornerRadius != null || bottomCornerRadius != null) {
            resolveStargateChromeCornerRadii(
                cornerRadii = cornerRadii,
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
            )
        } else {
            null
        },
    )

    SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> if (includeCyberpunkCornerTicks) {
        cyberpunkTacticalFrameForSurface(
            accentColor = accentColor,
            containerColor = containerColor,
            colorScheme = colorScheme,
            cutSize = cornerRadius ?: cyberpunkCutSize,
            showTopEdgeTicks = showTopEdgeTicks,
            cornerRadii = cornerRadii,
            highContrast = highContrast,
            topSurfaceColor = topSurfaceColor,
        )
    } else {
        this
    }

    SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
        val resolvedStyle = artDecoMetallicStyle ?: resolveArtDecoMetallicStyle(
            metallic = null,
            fallbackAccent = accentColor,
            highContrast = highContrast,
            surfaceBackground = containerColor,
        )
        artDecoSteppedFrame(
            style = resolvedStyle,
            drawOuterPerimeter = artDecoDrawOuterPerimeter,
        )
    }
}

/**
 * Composable entry point for [chromeSurfaceFrame] that resolves [ArtDecoMetallicStyle] via
 * [rememberChromeArtDecoMetallicStyle] (honoring metallic tokens, reduced-motion, and
 * high-contrast accessibility state) when [pack] uses [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME].
 */
@Composable
fun Modifier.rememberChromeSurfaceFrame(
    pack: LayoutPack,
    colorScheme: ColorScheme,
    containerColor: Color,
    accentColor: Color = colorScheme.primary,
    chamferSize: Dp = pack.cornerSmall.coerceAtLeast(4.dp),
    strokeWidth: Dp = 1.5.dp,
    showChevronNotches: Boolean = true,
    showTopEdgeTicks: Boolean = showChevronNotches,
    topSurfaceColor: Color? = null,
    cornerRadius: Dp? = null,
    bottomCornerRadius: Dp? = null,
    cornerRadii: SurfaceCornerRadii? = null,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
    includePipBoyBrackets: Boolean = false,
    includeCyberpunkCornerTicks: Boolean = false,
    artDecoDrawOuterPerimeter: Boolean = true,
    highContrast: Boolean = LocalLinkpointLook.current.highContrast,
): Modifier {
    val artDecoMetallicStyle = rememberChromeArtDecoMetallicStyle(
        pack = pack,
        accentColor = accentColor,
        surfaceBackground = containerColor,
        highContrast = highContrast,
    )
    return chromeSurfaceFrame(
        pack = pack,
        colorScheme = colorScheme,
        containerColor = containerColor,
        artDecoMetallicStyle = artDecoMetallicStyle,
        accentColor = accentColor,
        chamferSize = chamferSize,
        strokeWidth = strokeWidth,
        showChevronNotches = showChevronNotches,
        showTopEdgeTicks = showTopEdgeTicks,
        topSurfaceColor = topSurfaceColor,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
        cyberpunkCutSize = cyberpunkCutSize,
        includePipBoyBrackets = includePipBoyBrackets,
        includeCyberpunkCornerTicks = includeCyberpunkCornerTicks,
        artDecoDrawOuterPerimeter = artDecoDrawOuterPerimeter,
        highContrast = highContrast,
    )
}

data class StargateChevronSegmentLayout(
    val logicalIndex: Int,
    val left: Float,
    val width: Float,
) {
    val right: Float
        get() = left + width
}

fun resolveStargateChevronSegments(
    totalWidth: Float,
    count: Int,
    preferredGapPx: Float,
    isRtl: Boolean,
): List<StargateChevronSegmentLayout> {
    if (count <= 0 || totalWidth <= 0f) return emptyList()
    val safePreferredGap = preferredGapPx.coerceAtLeast(0f)
    val gap = if (count > 1) {
        minOf(safePreferredGap, (totalWidth * 0.4f) / (count - 1))
    } else {
        0f
    }
    val segWidth = ((totalWidth - gap * (count - 1)) / count).coerceAtLeast(0f)
    if (segWidth <= 0f) return emptyList()
    return List(count) { logicalIndex ->
        val visualIndex = if (isRtl) (count - 1 - logicalIndex) else logicalIndex
        StargateChevronSegmentLayout(
            logicalIndex = logicalIndex,
            left = visualIndex * (segWidth + gap),
            width = segWidth,
        )
    }
}

class StargateChevronSegmentCache {
    private var cachedWidth: Float = Float.NaN
    private var cachedCount: Int = -1
    private var cachedPreferredGapPx: Float = Float.NaN
    private var cachedIsRtl: Boolean = false
    private var cachedSegments: List<StargateChevronSegmentLayout> = emptyList()

    fun getOrCompute(
        totalWidth: Float,
        count: Int,
        preferredGapPx: Float,
        isRtl: Boolean,
    ): List<StargateChevronSegmentLayout> {
        if (cachedWidth == totalWidth &&
            cachedCount == count &&
            cachedPreferredGapPx == preferredGapPx &&
            cachedIsRtl == isRtl
        ) {
            return cachedSegments
        }
        val computed = resolveStargateChevronSegments(
            totalWidth = totalWidth,
            count = count,
            preferredGapPx = preferredGapPx,
            isRtl = isRtl,
        )
        cachedWidth = totalWidth
        cachedCount = count
        cachedPreferredGapPx = preferredGapPx
        cachedIsRtl = isRtl
        cachedSegments = computed
        return computed
    }
}

/**
 * Shared Stargate Command angled chevron telemetry accent strip matching `DesignPackShells`.
 * Uses [stargateTacticalColors] so active, engaged, and unengaged chevrons satisfy WCAG 2.2 AA contrast.
 */
@Composable
fun StargateChevronTelemetryAccent(
    modifier: Modifier = Modifier,
    activeIndex: Int = 0,
    chevronCount: Int = 7,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val tactical = stargateTacticalColors(
        colorScheme = cs,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
    )
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    Canvas(modifier = modifier.clipToBounds()) {
        if (chevronCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val segments = segmentCache.getOrCompute(
            totalWidth = size.width,
            count = chevronCount,
            preferredGapPx = 4.dp.toPx(),
            isRtl = layoutDirection == LayoutDirection.Rtl,
        )
        if (segments.isEmpty()) return@Canvas
        val clampedActive = ((activeIndex % chevronCount) + chevronCount) % chevronCount
        for (segment in segments) {
            val i = segment.logicalIndex
            val left = segment.left
            val segWidth = segment.width
            val color = when {
                i == clampedActive -> tactical.chevronActive
                i < clampedActive -> tactical.chevronIdle
                else -> tactical.chevronUnengaged
            }
            val tip = 2.5.dp.toPx().coerceAtMost(segWidth * 0.25f)
            chevronPath.rewind()
            chevronPath.moveTo(left + tip, 0f)
            chevronPath.lineTo(left + segWidth - tip, 0f)
            chevronPath.lineTo(left + segWidth, size.height)
            chevronPath.lineTo(left, size.height)
            chevronPath.close()
            drawPath(path = chevronPath, color = color)
        }
    }
}

/**
 * Deterministic pixel geometry for [StargateChevronBadge] so LTR and RTL orientations
 * mirror cleanly without clipping or per-frame allocations.
 */
@Immutable
data class StargateChevronBadgeGeometry(
    val chevronLeft: Float,
    val chevronRight: Float,
    val tipInset: Float,
    val pipLeft: Float?,
    val pipRight: Float?,
)

/**
 * Computes LTR/RTL horizontal coordinates for [StargateChevronBadge]'s angled trapezoid chevron
 * and optional trailing tactical lock pip.
 */
fun resolveStargateChevronBadgeGeometry(
    widthPx: Float,
    heightPx: Float,
    maxTipPx: Float,
    pipGapPx: Float,
    pipWidthPx: Float,
    isRtl: Boolean,
): StargateChevronBadgeGeometry {
    val safeW = widthPx.coerceAtLeast(0f)
    val safeH = heightPx.coerceAtLeast(0f)
    val includePip = safeW >= (pipWidthPx + pipGapPx + 6f) && pipWidthPx > 0f && safeH > 0f
    val chevronWidth = if (includePip) {
        (safeW - pipWidthPx - pipGapPx).coerceAtLeast(safeW * 0.65f)
    } else {
        safeW
    }
    val tip = minOf(
        maxTipPx.coerceAtLeast(0f),
        chevronWidth * 0.25f,
        safeH * 0.45f,
    ).coerceAtLeast(0f)
    return if (isRtl) {
        val chevronRight = safeW
        val chevronLeft = (safeW - chevronWidth).coerceAtLeast(0f)
        val pipRight = if (includePip) (chevronLeft - pipGapPx).coerceAtLeast(0f) else null
        val pipLeft = if (includePip && pipRight != null && pipRight > 0f) {
            (pipRight - pipWidthPx).coerceAtLeast(0f)
        } else {
            null
        }
        StargateChevronBadgeGeometry(
            chevronLeft = chevronLeft,
            chevronRight = chevronRight,
            tipInset = tip,
            pipLeft = pipLeft,
            pipRight = if (pipLeft != null) pipRight else null,
        )
    } else {
        val chevronLeft = 0f
        val chevronRight = chevronWidth.coerceAtMost(safeW)
        val pipLeft = if (includePip) (chevronRight + pipGapPx).coerceAtMost(safeW) else null
        val pipRight = if (includePip && pipLeft != null && pipLeft < safeW) {
            (pipLeft + pipWidthPx).coerceAtMost(safeW)
        } else {
            null
        }
        StargateChevronBadgeGeometry(
            chevronLeft = chevronLeft,
            chevronRight = chevronRight,
            tipInset = tip,
            pipLeft = if (pipRight != null) pipLeft else null,
            pipRight = pipRight,
        )
    }
}

/**
 * Shared Stargate Command angled trapezoid chevron badge matching `StargateChevronStrip` and
 * [StargateChevronTelemetryAccent]. Resolves WCAG 2.2 AA contrast-verified colors via
 * [stargateTacticalColors], respects [layoutDirection] (LTR/RTL), reuses a remembered [Path],
 * and always clears TalkBack semantics as a decorative chrome indicator.
 */
@Composable
fun StargateChevronBadge(
    modifier: Modifier = Modifier,
    width: Dp = 14.dp,
    height: Dp = 8.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surfaceContainerLow,
    highContrast: Boolean = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
    testTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val tactical = remember(cs, accentColor, surfaceBackground, highContrast) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
            highContrast = highContrast,
        )
    }
    val chevronPath = remember { Path() }
    val isRtl = layoutDirection == LayoutDirection.Rtl
    Canvas(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clearAndSetSemantics {}
            .size(width = width, height = height)
            .clipToBounds(),
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val geometry = resolveStargateChevronBadgeGeometry(
            widthPx = size.width,
            heightPx = size.height,
            maxTipPx = 2.5.dp.toPx(),
            pipGapPx = 1.5.dp.toPx(),
            pipWidthPx = 2.dp.toPx(),
            isRtl = isRtl,
        )
        chevronPath.rewind()
        chevronPath.moveTo(geometry.chevronLeft + geometry.tipInset, 0f)
        chevronPath.lineTo(geometry.chevronRight - geometry.tipInset, 0f)
        chevronPath.lineTo(geometry.chevronRight, size.height)
        chevronPath.lineTo(geometry.chevronLeft, size.height)
        chevronPath.close()
        drawPath(path = chevronPath, color = tactical.chevronActive)

        val pipLeft = geometry.pipLeft
        val pipRight = geometry.pipRight
        if (pipLeft != null && pipRight != null && pipRight > pipLeft) {
            val pipHeight = (size.height * 0.55f).coerceAtLeast(1f)
            val pipTop = (size.height - pipHeight) * 0.5f
            drawRect(
                color = tactical.chevronIdle,
                topLeft = Offset(pipLeft, pipTop),
                size = Size(pipRight - pipLeft, pipHeight),
            )
        }
    }
}

/**
 * WCAG 2.2 AA contrast-verified color set for Pip-Boy CRT telemetry framing and segmented
 * phosphor gauges across both dark phosphor and daylight (`pipboy_manual`) palettes.
 */
@Immutable
data class PipBoyTelemetryColors(
    val border: Color,
    val segmentFilled: Color,
    val segmentEmpty: Color,
)

/**
 * Resolves a contrast-verified `TERMINAL_CRT` panel border color starting from
 * `accentColor.copy(alpha = 0.78f)` and clamping against [panelSurface] to at least [chromeFloor].
 */
fun resolveTerminalCrtBorderColor(
    accentColor: Color,
    panelSurface: Color,
    chromeFloor: Double,
): Color = ColorContrast.resolveInteractiveBorderColor(
    borderColor = accentColor.copy(alpha = 0.78f),
    backgrounds = listOf(panelSurface.copy(alpha = 1f)),
    minRatio = chromeFloor,
    clampOpaque = true,
)

/**
 * Computes WCAG 2.2 contrast-verified (`>= 3.0:1` standard, `>= 4.5:1` High Contrast) colors for
 * Pip-Boy CRT borders and segmented phosphor gauges against [surfaceBackground].
 */
fun pipBoyTelemetryColors(
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean,
): PipBoyTelemetryColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val fallbackSurface = colorScheme.surface.copy(alpha = 1f)
    val bg = when {
        surfaceBackground == Color.Unspecified ||
            surfaceBackground == Color.Transparent ||
            surfaceBackground.alpha <= 0f -> fallbackSurface

        surfaceBackground.alpha < 1f -> ColorContrast.compositeOver(surfaceBackground, fallbackSurface)

        else -> surfaceBackground.copy(alpha = 1f)
    }
    val contrastedAccent = ColorContrast.ensureMinContrast(
        fg = accentColor,
        bg = bg,
        minRatio = chromeFloor,
    )
    val isLight = ColorContrast.relativeLuminance(bg) > 0.35
    val segmentEmptySeed = ColorContrast.blend(
        a = bg,
        b = contrastedAccent,
        fraction = if (isLight) 0.68f else 0.45f,
    )
    val contrastedEmpty = ColorContrast.ensureMinContrast(
        fg = segmentEmptySeed,
        bg = bg,
        minRatio = chromeFloor,
    )
    return PipBoyTelemetryColors(
        border = contrastedAccent,
        segmentFilled = contrastedAccent,
        segmentEmpty = contrastedEmpty,
    )
}

/**
 * Maps a normalized `[0f, 1f]` telemetry ratio to `[0, segmentCount]` filled phosphor segments.
 */
fun resolvePipBoyTelemetrySegments(
    fraction: Float,
    segmentCount: Int = 8,
): Int {
    if (segmentCount <= 0 || !fraction.isFinite() || fraction <= 0f) return 0
    return kotlin.math.round(fraction.coerceIn(0f, 1f) * segmentCount).toInt().coerceIn(0, segmentCount)
}

/**
 * Maps live frame rate against [targetFps] to `[0, segmentCount]` filled phosphor segments.
 * Unmeasured FPS (`<= 0`) returns `0` segments so unmeasured telemetry never shows false-positive health.
 */
fun resolvePipBoyFpsGaugeSegments(
    fps: Int,
    targetFps: Int,
    segmentCount: Int = 8,
): Int {
    if (fps <= 0 || segmentCount <= 0) return 0
    val safeTarget = targetFps.coerceAtLeast(1)
    return resolvePipBoyTelemetrySegments(fps.toFloat() / safeTarget.toFloat(), segmentCount)
        .coerceAtLeast(1)
}

/**
 * Shared Pip-Boy CRT segmented phosphor gauge primitive modeled on `PipBoyLinkGaugeCell` and
 * [StargateChevronTelemetryAccent]. Uses [pipBoyTelemetryColors] so both filled and empty
 * segments meet WCAG 2.2 AA non-text contrast (`>= 3.0:1`) across all five Pip-Boy phosphor
 * palettes, rendering empty slots as hollow `1.dp` outlines to stay distinct from filled slots.
 */
@Composable
fun PipBoySegmentedPhosphorGauge(
    filledSegments: Int,
    modifier: Modifier = Modifier,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    segmentGap: Dp = 2.dp,
    segmentTestTagPrefix: String? = null,
) {
    if (segmentCount <= 0) return
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val colors = remember(cs, accentColor, surfaceBackground, highContrast) {
        pipBoyTelemetryColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
            highContrast = highContrast,
        )
    }
    val clampedFilled = filledSegments.coerceIn(0, segmentCount)
    Row(
        modifier = modifier.defaultMinSize(minHeight = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until segmentCount) {
            if (i > 0) {
                Spacer(Modifier.width(segmentGap))
            }
            val filled = i < clampedFilled
            val segModifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (filled) {
                        Modifier.background(colors.segmentFilled)
                    } else {
                        Modifier.themedBorder(width = 1.dp, color = colors.segmentEmpty)
                    },
                )
                .let { base ->
                    if (segmentTestTagPrefix != null) {
                        base.testTag(
                            if (filled) {
                                "${segmentTestTagPrefix}_filled_$i"
                            } else {
                                "${segmentTestTagPrefix}_empty_$i"
                            },
                        )
                    } else {
                        base
                    }
                }
            Box(modifier = segModifier)
        }
    }
}

/**
 * Resolves a WCAG 2.2 contrast-verified Pip-Boy border color (`>= 3.0:1` standard, `>= 4.5:1` High
 * Contrast) for [ThemedTelemetryCard], compositing translucent [containerColor] fills over the
 * opaque backing surface instead of stripping alpha.
 */
fun resolvePipBoyTelemetryCardBorderColor(
    colorScheme: ColorScheme,
    containerColor: Color,
    backdropColor: Color = colorScheme.surface,
    accentColor: Color = colorScheme.primary,
    borderColor: Color? = null,
    highContrast: Boolean,
): Color {
    val fallbackSurface = colorScheme.surface.copy(alpha = 1f)
    val backingSurface = when {
        backdropColor == Color.Unspecified ||
            backdropColor == Color.Transparent ||
            backdropColor.alpha <= 0f -> fallbackSurface

        backdropColor.alpha < 1f -> ColorContrast.compositeOver(backdropColor, fallbackSurface)

        else -> backdropColor.copy(alpha = 1f)
    }
    val effectiveBg = when {
        containerColor == Color.Unspecified ||
            containerColor == Color.Transparent ||
            containerColor.alpha <= 0f -> backingSurface

        containerColor.alpha < 1f -> ColorContrast.compositeOver(containerColor, backingSurface)

        else -> containerColor.copy(alpha = 1f)
    }
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    if (borderColor != null) {
        return ColorContrast.ensureMinContrastAgainstBoth(
            fg = borderColor,
            bg1 = effectiveBg,
            bg2 = backingSurface,
            minRatio = chromeFloor,
        )
    }
    val baseBorder = pipBoyTelemetryColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = effectiveBg,
        highContrast = highContrast,
    ).border
    return if (containerColor != Color.Unspecified && containerColor.alpha < 1f && effectiveBg != backingSurface) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = baseBorder,
            bg1 = effectiveBg,
            bg2 = backingSurface,
            minRatio = chromeFloor,
        )
    } else {
        baseBorder
    }
}

/**
 * WCAG 2.2 AA contrast-verified border and corner-tick color pair for Cyberpunk
 * [ThemedTelemetryCard] containers.
 */
@Immutable
data class CyberpunkTelemetryCardColors(
    val border: Color,
    val tick: Color,
)

/**
 * Resolves WCAG 2.2 contrast-verified Cyberpunk border and corner-tick colors (`>= 3.0:1`
 * standard, `>= 4.5:1` High Contrast) for [ThemedTelemetryCard], compositing translucent
 * [containerColor] fills over the opaque backing surface and clamping both colors against
 * the composited container surface and backing surface.
 */
fun resolveCyberpunkTelemetryCardColors(
    colorScheme: ColorScheme,
    containerColor: Color,
    backdropColor: Color = colorScheme.surface,
    accentColor: Color = colorScheme.primary,
    borderColor: Color? = null,
    highContrast: Boolean,
): CyberpunkTelemetryCardColors {
    val fallbackSurface = colorScheme.surface.copy(alpha = 1f)
    val backingSurface = when {
        backdropColor == Color.Unspecified ||
            backdropColor == Color.Transparent ||
            backdropColor.alpha <= 0f -> fallbackSurface

        backdropColor.alpha < 1f -> ColorContrast.compositeOver(backdropColor, fallbackSurface)

        else -> backdropColor.copy(alpha = 1f)
    }
    val effectiveBg = when {
        containerColor == Color.Unspecified ||
            containerColor == Color.Transparent ||
            containerColor.alpha <= 0f -> backingSurface

        containerColor.alpha < 1f -> ColorContrast.compositeOver(containerColor, backingSurface)

        else -> containerColor.copy(alpha = 1f)
    }
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val tactical = cyberpunkTacticalColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = effectiveBg,
        highContrast = highContrast,
    )
    val resolvedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = borderColor ?: tactical.border,
        bg1 = effectiveBg,
        bg2 = backingSurface,
        minRatio = chromeFloor,
    )
    val resolvedTick = ColorContrast.ensureMinContrastAgainstBoth(
        fg = borderColor ?: tactical.tick,
        bg1 = effectiveBg,
        bg2 = backingSurface,
        minRatio = chromeFloor,
    )
    return CyberpunkTelemetryCardColors(
        border = resolvedBorder,
        tick = resolvedTick,
    )
}

/**
 * Resolved border and rule-routing configuration for [ThemedTelemetryCard].
 */
@Immutable
data class ThemedTelemetryCardChromeSpec(
    val border: BorderStroke?,
    val useDefaultBorder: Boolean,
    val allowRuleBorderRouting: Boolean,
    val pipBoyBorderColor: Color?,
    val cyberpunkCardColors: CyberpunkTelemetryCardColors?,
    val cyberpunkTickCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
    val cyberpunkTickStrokeWidth: Dp = 1.dp,
)

/**
 * Resolves [ThemedTelemetryCard] border stroke, hairline-rule routing flags, and tactical chrome
 * colors for the active [pack] and [look].
 *
 * When `look.look.card == CardStyle.RULE`, [useBadgeShape] is `false`, [showBorder] is `true`,
 * and neither Pip-Boy nor Cyberpunk is active, this enables `useDefaultBorder` and
 * `allowRuleBorderRouting` so [ThemedSurface] renders top/bottom hairline rules instead of a
 * 4-sided box border.
 */
fun resolveThemedTelemetryCardChromeSpec(
    pack: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    useBadgeShape: Boolean,
    containerColor: Color,
    accentColor: Color,
    borderColor: Color?,
    showBorder: Boolean,
    backdropColor: Color,
    highContrast: Boolean,
): ThemedTelemetryCardChromeSpec {
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isRuleCard = look.look.card == CardStyle.RULE &&
        !useBadgeShape &&
        showBorder &&
        !isPipBoy &&
        !isCyberpunk
    val effectiveHighContrast = highContrast || look.highContrast
    val resolvedBorderWidth = pack.borderWidth.coerceAtLeast(1.dp)
    val cyberpunkTickCutSize = resolveChamferCutSize(
        layout = pack,
        role = if (useBadgeShape) ChamferSurfaceRole.BADGE else ChamferSurfaceRole.CARD,
    )
    val cyberpunkTickStrokeWidth = look.cornerTickStrokeWidth(
        baseWidth = resolvedBorderWidth,
        highContrast = effectiveHighContrast,
    )

    val pipBoyBorderColor = if (isPipBoy) {
        resolvePipBoyTelemetryCardBorderColor(
            colorScheme = colorScheme,
            containerColor = containerColor,
            backdropColor = backdropColor,
            accentColor = accentColor,
            borderColor = borderColor,
            highContrast = look.highContrast,
        )
    } else {
        null
    }

    val cyberpunkCardColors = if (isCyberpunk) {
        resolveCyberpunkTelemetryCardColors(
            colorScheme = colorScheme,
            containerColor = containerColor,
            backdropColor = backdropColor,
            accentColor = accentColor,
            borderColor = borderColor,
            highContrast = highContrast || look.highContrast,
        )
    } else {
        null
    }

    val resolvedBorder = when {
        !showBorder && !isPipBoy && !isCyberpunk -> null

        pipBoyBorderColor != null -> look.borderStroke(
            color = pipBoyBorderColor,
            width = resolvedBorderWidth,
        )

        cyberpunkCardColors != null -> look.borderStroke(
            color = cyberpunkCardColors.border,
            width = resolvedBorderWidth,
        )

        isRuleCard -> borderColor?.let {
            look.borderStroke(
                color = it,
                width = resolvedBorderWidth,
                containerColor = containerColor,
                extraBackgrounds = listOf(backdropColor),
            )
        }

        else -> look.borderStroke(
            color = borderColor ?: colorScheme.outlineVariant,
            width = resolvedBorderWidth,
            containerColor = containerColor,
            extraBackgrounds = listOf(backdropColor),
        )
    }

    return ThemedTelemetryCardChromeSpec(
        border = resolvedBorder,
        useDefaultBorder = isRuleCard,
        allowRuleBorderRouting = isRuleCard,
        pipBoyBorderColor = pipBoyBorderColor,
        cyberpunkCardColors = cyberpunkCardColors,
        cyberpunkTickCutSize = cyberpunkTickCutSize,
        cyberpunkTickStrokeWidth = cyberpunkTickStrokeWidth,
    )
}

/**
 * Shared telemetry card container that resolves [LocalLinkpointLook] shapes (`cardShape` or
 * `badgeShape`), applies [LocalLinkpointLayout.current.borderWidth], routes `CardStyle.RULE`
 * cards (`!useBadgeShape && showBorder`) through [ThemedSurface] hairline rules, adds CRT
 * phosphor corner-bracket framing when `pack.navChrome == NavChrome.PIP_BOY`, and adds
 * contrast-verified wireframe border and corner ticks when `pack.navChrome == NavChrome.CYBERPUNK`.
 */
@Composable
fun ThemedTelemetryCard(
    modifier: Modifier = Modifier,
    useBadgeShape: Boolean = false,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = Color.Unspecified,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    borderColor: Color? = null,
    showBorder: Boolean = true,
    backdropColor: Color = LocalLinkpointLook.current.cardContrastSurface,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val highContrast = rememberHighContrastEnabled()
    val shape = if (useBadgeShape) look.badgeShape else look.cardShape
    val resolvedBorderWidth = pack.borderWidth.coerceAtLeast(1.dp)
    val resolvedContentColor = if (contentColor != Color.Unspecified) contentColor else cs.onSurface
    val chrome = resolveThemedTelemetryCardChromeSpec(
        pack = pack,
        look = look,
        colorScheme = cs,
        useBadgeShape = useBadgeShape,
        containerColor = containerColor,
        accentColor = accentColor,
        borderColor = borderColor,
        showBorder = showBorder,
        backdropColor = backdropColor,
        highContrast = highContrast,
    )

    val surfaceModifier = when {
        chrome.pipBoyBorderColor != null -> modifier.pipBoyCornerBrackets(
            color = chrome.pipBoyBorderColor,
            armLength = 6.dp,
            strokeWidth = resolvedBorderWidth,
        )

        chrome.cyberpunkCardColors != null -> modifier.cyberpunkCornerTicks(
            color = chrome.cyberpunkCardColors.tick,
            cutSize = chrome.cyberpunkTickCutSize,
            armLength = 6.dp,
            strokeWidth = chrome.cyberpunkTickStrokeWidth,
        )

        else -> modifier
    }

    ThemedSurface(
        modifier = surfaceModifier,
        role = if (useBadgeShape) ThemedSurfaceRole.BADGE else ThemedSurfaceRole.CARD,
        shape = shape,
        containerColor = containerColor,
        contentColor = resolvedContentColor,
        border = chrome.border,
        useDefaultBorder = chrome.useDefaultBorder,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
        allowRuleBorderRouting = chrome.allowRuleBorderRouting,
        backdropColor = backdropColor,
        content = content,
    )
}

/**
 * Returns `true` when high-contrast mode is active for the current composition by reading
 * [LocalHighContrastEnabled.current] provided by [app.linkpoint.viewer.theme.LinkpointTheme]
 * (covering both in-app overrides and live API 34+ `UiModeManager` contrast updates).
 * Falls back safely to `false` outside `LinkpointTheme` or in previews.
 */
@Composable
fun rememberHighContrastEnabled(): Boolean = LocalHighContrastEnabled.current

/**
 * Resolves a separate [ArtDecoMetallicStyle] calibrated against [topSurfaceBackground] (composited
 * over [surfaceBackground] when translucent) whenever the effective top surface differs from
 * [surfaceBackground], or returns `null` when single-surface calibration suffices.
 */
fun resolveArtDecoSteppedFrameTopStyle(
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    reducedMotion: Boolean,
    highContrast: Boolean,
    isFocused: Boolean,
    surfaceBackground: Color,
    topSurfaceBackground: Color?,
): ArtDecoMetallicStyle? {
    val specifiedTop = topSurfaceBackground?.takeIf { it != Color.Unspecified } ?: return null
    val specifiedBody = surfaceBackground.takeIf { it != Color.Unspecified }
    val effectiveTop = if (specifiedBody != null) {
        specifiedTop.compositeOver(specifiedBody)
    } else {
        specifiedTop
    }
    if (effectiveTop == specifiedBody) return null
    return resolveArtDecoMetallicStyle(
        metallic = metallic,
        fallbackAccent = fallbackAccent,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
        isFocused = isFocused,
        surfaceBackground = effectiveTop,
    )
}

/**
 * Draws a thin (1-2 dp) Art Deco geometric stepped corner frame with metallic gold hairline
 * highlights around a surface without intruding into content or touch targets.
 *
 * When [topStyle] is non-null and differs from [style], the top outer perimeter, the two top
 * stepped corners, and the vertical side segments within [topZoneHeight] are painted with
 * [topStyle], while the bottom perimeter, bottom stepped corners, and lower vertical side
 * segments use [style].
 */
fun Modifier.artDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    drawOuterPerimeter: Boolean = true,
    topStyle: ArtDecoMetallicStyle? = null,
    topZoneHeight: Dp = 0.dp,
): Modifier = drawWithContent {
    drawContent()
    drawArtDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
        topStyle = topStyle,
        topZoneHeight = topZoneHeight,
    )
}

/**
 * Theme-aware convenience overload for [artDecoSteppedFrame] reading [LocalLinkpoint],
 * [LocalLinkpointMotion], reduced motion, and high-contrast accessibility state.
 *
 * When [topSurfaceBackground] is provided and differs from [surfaceBackground] (after compositing
 * any translucency over [surfaceBackground]), a separate top [ArtDecoMetallicStyle] is calibrated
 * against [topSurfaceBackground] and applied to the top border, top stepped corners, and vertical
 * side segments inside [topZoneHeight].
 */
@Composable
fun Modifier.artDecoSteppedFrame(
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    isFocused: Boolean = true,
    drawOuterPerimeter: Boolean = true,
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
    topSurfaceBackground: Color? = null,
    topZoneHeight: Dp = 0.dp,
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, isFocused, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
        )
    }
    val topStyle = remember(
        metallic,
        fallbackAccent,
        reducedMotion,
        highContrast,
        isFocused,
        surfaceBackground,
        topSurfaceBackground,
    ) {
        resolveArtDecoSteppedFrameTopStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
            topSurfaceBackground = topSurfaceBackground,
        )
    }
    return artDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
        topStyle = topStyle,
        topZoneHeight = topZoneHeight,
    )
}

private fun DrawScope.drawArtDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp,
    bracketStrokeWidth: Dp,
    stepOuterLength: Dp,
    stepInnerLength: Dp,
    stepInset: Dp,
    drawOuterPerimeter: Boolean = true,
    topStyle: ArtDecoMetallicStyle? = null,
    topZoneHeight: Dp = 0.dp,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return

    val outerPx = outerStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val bracketPx = bracketStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val hasDistinctTopStyle = topStyle != null && topStyle != style
    val splitY = if (hasDistinctTopStyle) topZoneHeight.toPx().coerceIn(0f, h) else 0f
    val bodyBrush = style.strokeBrush(size)
    val topBrush = if (hasDistinctTopStyle) {
        topStyle.strokeBrush(Size(w, splitY.coerceAtLeast(1f)))
    } else {
        bodyBrush
    }

    // 1. Thin outer hairline perimeter using the calibrated perimeter color at full alpha
    if (drawOuterPerimeter) {
        val halfOuter = outerPx / 2f
        val bodyPerimeterColor = style.perimeterColor ?: style.subtleColor
        if (!hasDistinctTopStyle) {
            drawRect(
                color = bodyPerimeterColor,
                topLeft = Offset(halfOuter, halfOuter),
                size = Size((w - outerPx).coerceAtLeast(1f), (h - outerPx).coerceAtLeast(1f)),
                style = Stroke(width = outerPx),
            )
        } else {
            val topPerimeterColor = topStyle.perimeterColor ?: topStyle.subtleColor
            // Top horizontal border
            drawLine(
                color = topPerimeterColor,
                start = Offset(0f, halfOuter),
                end = Offset(w, halfOuter),
                strokeWidth = outerPx,
            )
            // Bottom horizontal border
            drawLine(
                color = bodyPerimeterColor,
                start = Offset(0f, h - halfOuter),
                end = Offset(w, h - halfOuter),
                strokeWidth = outerPx,
            )
            // Vertical side segments inside the titlebar top zone
            val topVerticalEnd = splitY.coerceAtMost(h - outerPx)
            if (topVerticalEnd > outerPx) {
                drawLine(
                    color = topPerimeterColor,
                    start = Offset(halfOuter, outerPx),
                    end = Offset(halfOuter, topVerticalEnd),
                    strokeWidth = outerPx,
                )
                drawLine(
                    color = topPerimeterColor,
                    start = Offset(w - halfOuter, outerPx),
                    end = Offset(w - halfOuter, topVerticalEnd),
                    strokeWidth = outerPx,
                )
            }
            // Lower vertical side segments along the window body
            val bottomVerticalStart = splitY.coerceAtLeast(outerPx)
            if (bottomVerticalStart < h - outerPx) {
                drawLine(
                    color = bodyPerimeterColor,
                    start = Offset(halfOuter, bottomVerticalStart),
                    end = Offset(halfOuter, h - outerPx),
                    strokeWidth = outerPx,
                )
                drawLine(
                    color = bodyPerimeterColor,
                    start = Offset(w - halfOuter, bottomVerticalStart),
                    end = Offset(w - halfOuter, h - outerPx),
                    strokeWidth = outerPx,
                )
            }
        }
    }

    // 2. Stepped geometric L-brackets at all 4 corners (outer + recessed inner tier)
    val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
    val outerLen = stepOuterLength.toPx().coerceAtMost(maxCornerSpan)
    val insetPx = stepInset.toPx().coerceAtMost(maxCornerSpan * 0.45f)
    val innerLen = stepInnerLength.toPx().coerceAtMost((maxCornerSpan - insetPx).coerceAtLeast(0f))
    val halfBracket = bracketPx / 2f

    fun drawCorner(cornerX: Float, cornerY: Float, dirX: Float, dirY: Float, cornerBrush: Brush) {
        val ox = cornerX + dirX * halfBracket
        val oy = cornerY + dirY * halfBracket
        drawLine(
            brush = cornerBrush,
            start = Offset(ox, oy),
            end = Offset(ox + dirX * outerLen, oy),
            strokeWidth = bracketPx,
        )
        drawLine(
            brush = cornerBrush,
            start = Offset(ox, oy),
            end = Offset(ox, oy + dirY * outerLen),
            strokeWidth = bracketPx,
        )
        if (innerLen >= 2f) {
            val ix = ox + dirX * insetPx
            val iy = oy + dirY * insetPx
            drawLine(
                brush = cornerBrush,
                start = Offset(ix, iy),
                end = Offset(ix + dirX * innerLen, iy),
                strokeWidth = outerPx,
            )
            drawLine(
                brush = cornerBrush,
                start = Offset(ix, iy),
                end = Offset(ix, iy + dirY * innerLen),
                strokeWidth = outerPx,
            )
        }
    }

    drawCorner(0f, 0f, 1f, 1f, topBrush)
    drawCorner(w, 0f, -1f, 1f, topBrush)
    drawCorner(0f, h, 1f, -1f, bodyBrush)
    drawCorner(w, h, -1f, -1f, bodyBrush)
}
