package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook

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
