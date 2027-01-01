package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.ui.components.resolveStargateChevronSegments

data class PipBoyWireframeColors(
    val accent: Color,
    val muted: Color,
    val scanline: Color,
)

fun pipBoyWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): PipBoyWireframeColors {
    val rawAccent = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val resolvedAccent = ColorContrast.ensureMinContrast(
        rawAccent,
        frameBg,
        chromeFloor,
    )
    val resolvedMuted = ColorContrast.ensureMinContrast(
        colorScheme.outlineVariant,
        frameBg,
        chromeFloor,
    )
    return PipBoyWireframeColors(
        accent = resolvedAccent,
        muted = resolvedMuted,
        scanline = resolvedAccent.copy(alpha = 0.25f),
    )
}

/**
 * Returns whether interior CRT scanlines should be drawn in the [NavChrome.PIP_BOY] wireframe.
 * Matches [PipBoyConsoleShell] by suppressing scanlines when CRT effects are disabled or High
 * Contrast mode is active.
 */
fun shouldDrawPipBoyWireframeScanlines(
    crtEnabled: Boolean,
    highContrast: Boolean,
): Boolean = crtEnabled && !highContrast

data class PipBoyWireframeTelemetrySegment(
    val logicalIndex: Int,
    val topLeft: Offset,
    val size: Size,
    val isActive: Boolean,
)

data class PipBoyWireframeGeometry(
    val strokeWidth: Float,
    val scanlineStrokeWidth: Float,
    val telemetrySegments: List<PipBoyWireframeTelemetrySegment>,
    val screenTopLeft: Offset,
    val screenSize: Size,
    val scanlineStartX: Float,
    val scanlineEndX: Float,
    val scanlineYs: List<Float>,
    val tabBarLeft: Float,
    val tabBarRight: Float,
    val tabBarRuleY: Float,
    val activeTabTopLeft: Offset,
    val activeTabSize: Size,
)

/**
 * Computes density-scaled top telemetry segments, middle CRT viewport, and bottom inverted notched
 * tab bar geometry for [NavChrome.PIP_BOY], mirrored horizontally when [isRtl] is true and
 * thickened when [highContrast] is enabled.
 */
fun computePipBoyWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
    highContrast: Boolean = false,
): PipBoyWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val strokeWidth = resolveHighContrastHairlineWidth(highContrast = highContrast).value * safeDensity
    val scanlineStrokeWidth = 1f * safeDensity
    val padX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val padY = (2f * safeDensity).coerceAtMost(safeHeight * 0.5f)
    val innerLeft = padX
    val innerRight = (safeWidth - padX).coerceAtLeast(innerLeft)
    val innerWidth = (innerRight - innerLeft).coerceAtLeast(0f)
    val availableHeight = (safeHeight - padY * 2f).coerceAtLeast(0f)

    // Top 3 segmented telemetry blocks (matching PipBoyTelemetryStrip at the top of the shell)
    val telemetryTop = padY
    val telemetryHeight = (3f * safeDensity).coerceAtMost(availableHeight)
    val telemetryBottom = telemetryTop + telemetryHeight
    val segGap = (2f * safeDensity).coerceAtMost(innerWidth * 0.5f)
    val segWidth = ((innerWidth - segGap * 2f) / 3f).coerceAtLeast(0f)
    val telemetrySegments = (0..2).map { index ->
        val ltrLeft = innerLeft + index * (segWidth + segGap)
        val segLeft = if (isRtl) {
            (safeWidth - ltrLeft - segWidth).coerceIn(0f, safeWidth)
        } else {
            ltrLeft.coerceIn(0f, safeWidth)
        }
        PipBoyWireframeTelemetrySegment(
            logicalIndex = index,
            topLeft = Offset(segLeft, telemetryTop),
            size = Size(segWidth, telemetryHeight),
            isActive = index == 0,
        )
    }

    // Bottom inverted notched tab bar opening upward into the CRT viewport
    val remainingAfterTelemetry = (availableHeight - telemetryHeight).coerceAtLeast(0f)
    val dockHeight = (5f * safeDensity).coerceAtMost(remainingAfterTelemetry)
    val dockTop = (safeHeight - padY - dockHeight).coerceAtLeast(telemetryBottom)
    val activeTabWidth = (innerWidth * 0.30f).coerceAtLeast(0f)
    val activeTabInset = (2f * safeDensity).coerceAtMost((innerWidth - activeTabWidth).coerceAtLeast(0f))
    val ltrActiveTabLeft = innerLeft + activeTabInset
    val activeTabLeft = if (isRtl) {
        (safeWidth - ltrActiveTabLeft - activeTabWidth).coerceIn(innerLeft, innerRight)
    } else {
        ltrActiveTabLeft.coerceIn(innerLeft, innerRight)
    }

    // Middle CRT screen viewport + interior scanline coordinates
    val spaceBetween = (dockTop - telemetryBottom).coerceAtLeast(0f)
    val verticalGap = (2f * safeDensity).coerceAtMost(spaceBetween * 0.5f)
    val screenTop = telemetryBottom + verticalGap
    val screenHeight = (dockTop - verticalGap - screenTop).coerceAtLeast(0f)
    val scanlineInsetX = (1f * safeDensity).coerceAtMost(innerWidth * 0.5f)
    val scanlineStartX = (innerLeft + scanlineInsetX).coerceIn(innerLeft, innerRight)
    val scanlineEndX = (innerRight - scanlineInsetX).coerceAtLeast(scanlineStartX)
    val scanlineYs = if (screenHeight > 0f) {
        listOf(
            screenTop + screenHeight * 0.36f,
            screenTop + screenHeight * 0.64f,
        )
    } else {
        emptyList()
    }

    return PipBoyWireframeGeometry(
        strokeWidth = strokeWidth,
        scanlineStrokeWidth = scanlineStrokeWidth,
        telemetrySegments = telemetrySegments,
        screenTopLeft = Offset(innerLeft, screenTop),
        screenSize = Size(innerWidth, screenHeight),
        scanlineStartX = scanlineStartX,
        scanlineEndX = scanlineEndX,
        scanlineYs = scanlineYs,
        tabBarLeft = innerLeft,
        tabBarRight = innerRight,
        tabBarRuleY = dockTop,
        activeTabTopLeft = Offset(activeTabLeft, dockTop),
        activeTabSize = Size(activeTabWidth, dockHeight),
    )
}

data class StargateWireframeChevronTrapezoid(
    val logicalIndex: Int,
    val left: Float,
    val width: Float,
    val top: Float,
    val height: Float,
    val tipInset: Float,
) {
    val right: Float
        get() = left + width
}

/**
 * Computes the seven RTL-aware angled chevron trapezoid segments for [NavChrome.STARGATE_COMMAND]
 * inside [LayoutWireframePreview], clamping [StargateWireframeChevronTrapezoid.tipInset] to at
 * most 25% of each segment width so narrow canvases never invert trapezoid paths.
 */
fun computeStargateWireframeChevronTrapezoids(
    widthPx: Float,
    heightPx: Float,
    isRtl: Boolean = false,
    count: Int = 7,
): List<StargateWireframeChevronTrapezoid> {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val horizontalPad = 2f
    val innerWidth = (safeWidth - horizontalPad * 2f).coerceAtLeast(0f)
    val stripTop = 2f
    val stripHeight = minOf(3f, (safeHeight - stripTop).coerceAtLeast(0f))
    if (innerWidth <= 0f || stripHeight <= 0f || count <= 0) return emptyList()
    val segments = resolveStargateChevronSegments(
        totalWidth = innerWidth,
        count = count,
        preferredGapPx = 1f,
        isRtl = isRtl,
    )
    return segments.map { segment ->
        val tipInset = minOf(stripHeight * 0.4f, segment.width * 0.25f).coerceAtLeast(0f)
        StargateWireframeChevronTrapezoid(
            logicalIndex = segment.logicalIndex,
            left = horizontalPad + segment.left,
            width = segment.width,
            top = stripTop,
            height = stripHeight,
            tipInset = tipInset,
        )
    }
}

data class PspXmbWireframeColors(
    val wave: Color,
    val activeDot: Color,
    val inactiveDot: Color,
    val dock: Color,
    val activePill: Color,
)

fun pspXmbWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): PspXmbWireframeColors {
    val rawAccent = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueFrameBg = frameBg.copy(alpha = 1f)
    val waveTint = ColorContrast.blend(opaqueFrameBg, rawAccent.copy(alpha = 1f), 0.65f)
    val dockTint = ColorContrast.blend(opaqueFrameBg, colorScheme.outlineVariant.copy(alpha = 1f), 0.55f)
    val resolvedWave = ColorContrast.ensureMinContrast(
        waveTint,
        frameBg,
        chromeFloor,
    )
    val resolvedActiveDot = ColorContrast.ensureMinContrast(
        rawAccent,
        frameBg,
        chromeFloor,
    )
    val resolvedInactiveDot = ColorContrast.ensureMinContrast(
        colorScheme.outlineVariant,
        frameBg,
        chromeFloor,
    )
    val resolvedDock = ColorContrast.ensureMinContrast(
        dockTint,
        frameBg,
        chromeFloor,
    )
    val resolvedActivePill = ColorContrast.ensureMinContrast(
        rawAccent,
        resolvedDock,
        chromeFloor,
    )
    return PspXmbWireframeColors(
        wave = resolvedWave,
        activeDot = resolvedActiveDot,
        inactiveDot = resolvedInactiveDot,
        dock = resolvedDock,
        activePill = resolvedActivePill,
    )
}

data class PspXmbWireframePivotDot(
    val index: Int,
    val center: Offset,
    val radius: Float,
    val isActive: Boolean,
)

data class PspXmbWireframeGeometry(
    val waveStart: Offset,
    val waveControl1: Offset,
    val waveControl2: Offset,
    val waveEnd: Offset,
    val waveStrokeWidth: Float,
    val pivotDots: List<PspXmbWireframePivotDot>,
    val dockTopLeft: Offset,
    val dockSize: Size,
    val dockCornerRadius: CornerRadius,
    val activePillTopLeft: Offset,
    val activePillSize: Size,
    val activePillCornerRadius: CornerRadius,
)

/**
 * Computes density-scaled sine ribbon, 5-dot pivot axis, and bottom crossbar dock wireframe
 * geometry for [NavChrome.PSP_XMB], thickening the wave stroke when [highContrast] is enabled.
 */
fun computePspXmbWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    highContrast: Boolean = false,
): PspXmbWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val waveInsetX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val waveStartX = waveInsetX
    val waveEndX = (safeWidth - waveInsetX).coerceAtLeast(waveStartX)
    val waveStart = Offset(waveStartX, (safeHeight * 0.60f).coerceIn(0f, safeHeight))
    val waveControl1 = Offset(
        (safeWidth * 0.35f).coerceIn(0f, safeWidth),
        (safeHeight * 0.32f).coerceIn(0f, safeHeight),
    )
    val waveControl2 = Offset(
        (safeWidth * 0.65f).coerceIn(0f, safeWidth),
        (safeHeight * 0.78f).coerceIn(0f, safeHeight),
    )
    val waveEnd = Offset(waveEndX, (safeHeight * 0.48f).coerceIn(0f, safeHeight))
    val waveStrokeWidth = (if (highContrast) 3f else 2f) * safeDensity

    val dotInsetX = (7f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val dotSpanX = (safeWidth - dotInsetX * 2f).coerceAtLeast(0f)
    val dotCenterY = (9f * safeDensity).coerceIn(0f, safeHeight)
    val maxDotRadius = minOf(safeWidth, safeHeight) * 0.5f
    val activeDotRadius = (3.2f * safeDensity).coerceAtMost(maxDotRadius)
    val inactiveDotRadius = (2f * safeDensity).coerceAtMost(maxDotRadius)
    val pivotDots = (0..4).map { index ->
        val isActive = index == 2
        val dotX = (dotInsetX + index * (dotSpanX / 4f)).coerceIn(0f, safeWidth)
        PspXmbWireframePivotDot(
            index = index,
            center = Offset(dotX, dotCenterY),
            radius = if (isActive) activeDotRadius else inactiveDotRadius,
            isActive = isActive,
        )
    }

    val dockInsetX = (3f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val dockWidth = (safeWidth - dockInsetX * 2f).coerceAtLeast(0f)
    val dockBottomInset = (2f * safeDensity).coerceAtMost(safeHeight)
    val dockMaxBottom = (safeHeight - dockBottomInset).coerceAtLeast(0f)
    val dockHeight = (5f * safeDensity).coerceAtMost(dockMaxBottom)
    val dockTop = (dockMaxBottom - dockHeight).coerceAtLeast(0f)
    val dockCornerRadius = (3f * safeDensity).let { CornerRadius(it, it) }

    val activePillWidth = (safeWidth * 0.28f).coerceAtMost(dockWidth).coerceAtLeast(0f)
    val activePillHeight = (3f * safeDensity).coerceAtMost(dockHeight).coerceAtLeast(0f)
    val activePillLeft = (dockInsetX + (dockWidth - activePillWidth) * 0.5f)
        .coerceIn(dockInsetX, dockInsetX + dockWidth)
    val activePillTop = (dockTop + (dockHeight - activePillHeight) * 0.5f)
        .coerceIn(dockTop, dockTop + dockHeight)
    val activePillCornerRadius = (2f * safeDensity).let { CornerRadius(it, it) }

    return PspXmbWireframeGeometry(
        waveStart = waveStart,
        waveControl1 = waveControl1,
        waveControl2 = waveControl2,
        waveEnd = waveEnd,
        waveStrokeWidth = waveStrokeWidth,
        pivotDots = pivotDots,
        dockTopLeft = Offset(dockInsetX, dockTop),
        dockSize = Size(dockWidth, dockHeight),
        dockCornerRadius = dockCornerRadius,
        activePillTopLeft = Offset(activePillLeft, activePillTop),
        activePillSize = Size(activePillWidth, activePillHeight),
        activePillCornerRadius = activePillCornerRadius,
    )
}

data class SkeuomorphWireframeColors(
    val header: Color,
    val contentSurface: Color,
    val dock: Color,
    val activeSegment: Color,
    val inactiveSegment: Color,
    val bevelHighlight: Color,
    val bevelShadow: Color,
)

fun skeuomorphWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): SkeuomorphWireframeColors {
    val rawAccent = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueFrameBg = frameBg.copy(alpha = 1f)
    val headerTint = ColorContrast.blend(opaqueFrameBg, colorScheme.outlineVariant.copy(alpha = 1f), 0.70f)
    val dockTint = ColorContrast.blend(opaqueFrameBg, colorScheme.outlineVariant.copy(alpha = 1f), 0.55f)
    val resolvedHeader = ColorContrast.ensureMinContrast(headerTint, frameBg, chromeFloor)
    val resolvedContent = ColorContrast.ensureMinContrast(colorScheme.surfaceVariant, frameBg, chromeFloor)
    val resolvedDock = ColorContrast.ensureMinContrast(dockTint, frameBg, chromeFloor)
    val resolvedActiveSeg = ColorContrast.ensureMinContrast(rawAccent, resolvedDock, chromeFloor)
    val resolvedInactiveSeg = ColorContrast.ensureMinContrast(colorScheme.surfaceVariant, resolvedDock, chromeFloor)
    val resolvedHighlight = ColorContrast.ensureMinContrast(colorScheme.surfaceBright, resolvedHeader, chromeFloor)
    val resolvedShadow = ColorContrast.ensureMinContrast(colorScheme.scrim, resolvedDock, chromeFloor)
    return SkeuomorphWireframeColors(
        header = resolvedHeader,
        contentSurface = resolvedContent,
        dock = resolvedDock,
        activeSegment = resolvedActiveSeg,
        inactiveSegment = resolvedInactiveSeg,
        bevelHighlight = resolvedHighlight,
        bevelShadow = resolvedShadow,
    )
}

data class SkeuomorphWireframeGeometry(
    val headerTopLeft: Offset,
    val headerSize: Size,
    val headerCornerRadius: CornerRadius,
    val contentTopLeft: Offset,
    val contentSize: Size,
    val contentCornerRadius: CornerRadius,
    val dockTopLeft: Offset,
    val dockSize: Size,
    val dockCornerRadius: CornerRadius,
    val segmentStartX: Float,
    val segmentTop: Float,
    val segmentWidth: Float,
    val segmentHeight: Float,
    val segmentGap: Float,
    val segmentCornerRadius: CornerRadius,
    val activeSegmentIndex: Int,
    val bevelStrokeWidth: Float,
) {
    fun segmentTopLeft(index: Int): Offset = Offset(
        x = segmentStartX + index * (segmentWidth + segmentGap),
        y = segmentTop,
    )
}

/**
 * Computes density-scaled, RTL-aware wireframe geometry for [NavChrome.SKEUOMORPH].
 */
fun computeSkeuomorphWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
    highContrast: Boolean = false,
): SkeuomorphWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val chromeInsetX = (3f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val chromeWidth = (safeWidth - chromeInsetX * 2f).coerceAtLeast(0f)

    val headerTop = (2.5f * safeDensity).coerceAtMost(safeHeight)
    val headerHeight = (5f * safeDensity).coerceAtMost((safeHeight - headerTop).coerceAtLeast(0f))
    val headerBottom = headerTop + headerHeight
    val headerCorner = (4f * safeDensity).let { CornerRadius(it, it) }

    val dockBottomInset = (2f * safeDensity).coerceAtMost(safeHeight)
    val dockMaxBottom = (safeHeight - dockBottomInset).coerceAtLeast(headerBottom)
    val remainingAfterHeader = (dockMaxBottom - headerBottom).coerceAtLeast(0f)
    val dockHeight = (5.5f * safeDensity).coerceAtMost(remainingAfterHeader)
    val dockTop = (dockMaxBottom - dockHeight).coerceAtLeast(headerBottom)
    val dockCorner = (4f * safeDensity).let { CornerRadius(it, it) }

    val spaceBetween = (dockTop - headerBottom).coerceAtLeast(0f)
    val verticalGap = (2f * safeDensity).coerceAtMost(spaceBetween * 0.5f)
    val contentTop = headerBottom + verticalGap
    val contentHeight = (dockTop - verticalGap - contentTop).coerceAtLeast(0f)
    val contentCorner = (5f * safeDensity).let { CornerRadius(it, it) }

    val segInsetX = (1.5f * safeDensity).coerceAtMost(chromeWidth * 0.5f)
    val segInsetY = (1f * safeDensity).coerceAtMost(dockHeight * 0.5f)
    val segInnerW = (chromeWidth - segInsetX * 2f).coerceAtLeast(0f)
    val segGap = (1.5f * safeDensity).coerceAtMost(segInnerW * 0.5f)
    val segStartX = chromeInsetX + segInsetX
    val segWidth = ((segInnerW - segGap * 2f).coerceAtLeast(0f)) / 3f
    val segTop = dockTop + segInsetY
    val segHeight = (dockHeight - segInsetY * 2f).coerceAtLeast(0f)
    val segCorner = (2f * safeDensity).let { CornerRadius(it, it) }
    val bevelStroke = (if (highContrast) 1.25f else 0.75f) * safeDensity

    return SkeuomorphWireframeGeometry(
        headerTopLeft = Offset(chromeInsetX, headerTop),
        headerSize = Size(chromeWidth, headerHeight),
        headerCornerRadius = headerCorner,
        contentTopLeft = Offset(chromeInsetX, contentTop),
        contentSize = Size(chromeWidth, contentHeight),
        contentCornerRadius = contentCorner,
        dockTopLeft = Offset(chromeInsetX, dockTop),
        dockSize = Size(chromeWidth, dockHeight),
        dockCornerRadius = dockCorner,
        segmentStartX = segStartX,
        segmentTop = segTop,
        segmentWidth = segWidth,
        segmentHeight = segHeight,
        segmentGap = segGap,
        segmentCornerRadius = segCorner,
        activeSegmentIndex = if (isRtl) 2 else 0,
        bevelStrokeWidth = bevelStroke,
    )
}
